package me.kafuuneko.rpclient.libs.backup

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.extractArchive
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.sha256
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.vector.VectorIndexManager
import org.json.JSONObject

/**
 * 旧版 SQLite 快照的只读兼容入口。
 * - 导出统一使用 PortableBackupRepository，不再维护重复的旧格式写入逻辑。
 * - 完成结构校验后复用可移植格式的回滚替换流程。
 */
class BackupArchiveRepository(
    private val mContext: Context,
    private val mDatabase: AppDatabase,
    private val mAgentLifecycle: AgentDataLifecycle? = null,
    private val mVectorIndex: VectorIndexManager? = null,
) {
    companion object {
        private const val FORMAT = "rpclient-backup"
        private const val VERSION = 1
        private const val DATABASE_NAME = "primary.sqlite"
    }

    /** 先校验并暂存归档，再替换当前文件；替换失败时使用回滚快照。 */
    suspend fun restoreArchive(source: Uri) = withContext(Dispatchers.IO) {
        val stageRoot = File(mContext.cacheDir, "backup-restore-" + System.nanoTime())
        val rollbackRoot = File(mContext.cacheDir, "backup-rollback-" + System.nanoTime())
        stageRoot.mkdirs()
        try {
            // 旧格式复用路径穿越、重复条目和解压大小校验。
            extractArchive(mContext, source, stageRoot)
            val manifestFile = File(stageRoot, "manifest.json")
            require(manifestFile.isFile) { "This ZIP is missing manifest.json." }
            val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
            require(manifest.optString("format") == FORMAT) { "This is not an RPClient backup." }
            require(manifest.optInt("version", -1) == VERSION) {
                "Unsupported backup format version: " + manifest.optInt("version", -1)
            }

            val stagedDatabase = File(stageRoot, "database/$DATABASE_NAME")
            require(stagedDatabase.isFile) { "The archive is missing database/$DATABASE_NAME." }
            require(
                value = stagedDatabase.inputStream().use { inputStream ->
                    val header = ByteArray(16)
                    inputStream.read(header) == 16
                        && String(header, Charsets.US_ASCII) == "SQLite format 3\u0000"
                },
            ) { "The backup database is not a valid SQLite database." }
            require(
                sha256(stagedDatabase).equals(
                    other = manifest.optString("databaseSha256"),
                    ignoreCase = true
                )
            ) {
                "The database checksum does not match manifest.json."
            }

            val stagedPrefs = File(stageRoot, "settings/shared_prefs")
            val stagedRepository = File(stageRoot, "files/repository")
            // 旧导出器不写空目录条目；缺省目录按旧协议恢复为空目录。
            stagedPrefs.mkdirs()
            BackupDatabaseValidator.preparePrimaryForRestore(mContext, stagedDatabase, stagedPrefs)
            stagedRepository.mkdirs()
            mVectorIndex?.beforeRestore()
            finishRestoreAfterIndexStop(mAgentLifecycle) {
                BackupDataReplacer.replace(
                    rollback = rollbackRoot,
                    replacements = listOf(
                        BackupReplacement(
                            source = stagedDatabase,
                            target = mContext.getDatabasePath(DATABASE_NAME),
                            isDatabase = true,
                        ),
                        BackupReplacement(stagedPrefs, File(mContext.dataDir, "shared_prefs")),
                        BackupReplacement(
                            stagedRepository,
                            mContext.getDir("repository", Context.MODE_PRIVATE)
                        ),
                    ),
                ) { mDatabase.close() }
            }
        } finally {
            stageRoot.deleteRecursively()
        }
    }

}

/**
 * 索引成功停机后，完整执行 Agent 停机、替库和本地清理，任一环节失败都不能恢复页面读写。
 * @param lifecycle 管理运行和本地检查点的生命周期。
 * @param replace 包括准备回滚目录和关闭数据库在内的替换操作。
 * @throws BackupRestoreException 停机后的非取消异常，保留原始原因供报告分类。
 */
internal suspend fun finishRestoreAfterIndexStop(
    lifecycle: AgentDataLifecycle?,
    replace: () -> Unit,
): Unit = withContext(NonCancellable) {
    try {
        lifecycle?.beforeRestore()
        replace()
        lifecycle?.afterRestore()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // 替换器已报告的回滚状态必须原样保留。
        if (error is BackupRestoreException && error.restartRequired) throw error
        throw BackupRestoreException(
            message = "Restore interrupted after shutdown",
            restartRequired = true,
            cause = error,
        )
    }
}

/** 恢复过程的停机错误，调用方必须按标志重启以重建连接和后台服务。 */
class BackupRestoreException(
    message: String,
    val restartRequired: Boolean,
    cause: Throwable? = null
) : IllegalStateException(message, cause)
