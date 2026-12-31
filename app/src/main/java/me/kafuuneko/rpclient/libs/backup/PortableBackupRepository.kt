package me.kafuuneko.rpclient.libs.backup

import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.VERSION_4
import android.content.Context
import android.net.Uri
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.Gson
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.copyDirectory
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.copyFile
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.extractArchive
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.validateChecksums
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFiles.writeText
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.BUFFER_SIZE
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.FORMAT
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.LEGACY_VERSION
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.PRIMARY_DB
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.VERSION
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.VERSION_3
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseCodec.collectTableRows
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseCodec.readLegacyRows
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseCodec.reconstructDatabase
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseCodec.schemaJson
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseCodec.tableNames
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.vector.VectorIndexManager
import org.json.JSONObject

/**
 * 按功能组织可移植备份，在 JSON/JSONL 中保存完整 Room 数据行，
 * 使关系与文件引用可以重建，而无需依赖原始 SQLite 文件。
 */
class PortableBackupRepository(
    private val mContext: Context,
    private val mDatabase: AppDatabase,
    private val mLegacyRepository: BackupArchiveRepository,
    private val mGson: Gson = Gson(),
    private val mAgentLifecycle: AgentDataLifecycle? = null,
    private val mVectorIndex: VectorIndexManager? = null,
) {

    /**
     * 导出当前业务数据、设置和附件；完整 ZIP 按明文协议保存凭据。
     * @param destination 用户通过系统选择器创建的 ZIP 文档。
     * @param report 接收阶段日志与警告，供页面展示技术详情。
     */
    suspend fun exportArchive(destination: Uri, report: BackupReport = BackupReport()) =
        withContext(Dispatchers.IO) {
            report.info("Backup started (portable format v$VERSION_4)")
            val stage = File(mContext.cacheDir, "portable-export-" + System.nanoTime())
            val tempZip = File(mContext.cacheDir, "portable-export-" + System.nanoTime() + ".zip")
            try {
                check(stage.mkdirs()) { "Could not create temporary backup workspace." }
                // 业务行与附件在同一主库快照中导出，避免引用与物理文件错位。
                val primaryDb = mDatabase.openHelper.writableDatabase
                val primaryTables = tableNames(primaryDb)
                primaryDb.beginTransaction()
                try {
                    writeText(
                        File(stage, "app-data/database-schema.json"),
                        schemaJson(primaryDb).toString(2)
                    )
                    BackupV3Writer(
                        primaryDb, primaryTables, stage,
                        mContext.getDir("repository", Context.MODE_PRIVATE), mGson, report
                    ).writeAll()
                    exportAttachments(primaryDb, primaryTables, stage, report)
                    primaryDb.setTransactionSuccessful()
                } finally {
                    primaryDb.endTransaction()
                }

                // 偏好保持原始 XML（保留类型），私有文件保持原样；它们没有菜单级导入格式。
                copyDirectory(File(mContext.dataDir, "shared_prefs"), File(stage, "shared-prefs"))
                copyDirectory(mContext.filesDir, File(stage, "private-files"))
                report.info("preferences and private files copied")

                writeManifest(stage)
                report.info("Packing ZIP")
                writeArchive(stage, tempZip)
                copyToDestination(tempZip, destination)
                report.info("Backup finished")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (error is BackupOperationException) throw error
                throw BackupOperationException(report.statusMessage(error, "Backup"), error)
            } finally {
                stage.deleteRecursively()
                tempZip.delete()
            }
        }

    /** 可编辑归档的清单只描述格式，不再记录校验和：用户可以直接编辑、删除或新增归档内的文件。 */
    private fun writeManifest(stage: File) {
        val manifest = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION_4)
            .put("createdAt", System.currentTimeMillis())
            .put("appPackage", mContext.packageName)
            .put("encrypted", false)
            .put("restoreMode", "full-replacement")
            .put(
                "notes",
                "Edit files in place: characters/ (Character Card V2), worldbooks/ (SillyTavern lorebook), " +
                    "stories/ (.rpstory.json), chats/ (SillyTavern JSONL). These files can also be imported by the matching menu. " +
                    "Only non-empty regex script files (regex/global-scripts.json or files under regex/groups/) can be imported separately. " +
                    "Empty groups, regex/groups.json and regex/bindings.json require a full restore. " +
                    "The rpclient_backup key keeps local database ids. " +
                    "Unencrypted backup. May contain API keys. Request logs stay on the device."
            )
        writeText(File(stage, "manifest.json"), manifest.toString(2))
    }

    /** 逐文件写入 ZIP，避免一次性将整个归档加载到堆内存。 */
    private fun writeArchive(stage: File, target: File) {
        // 目录条目显式写入，以保留空的设置和附件目录。
        target.outputStream().use { raw ->
            ZipOutputStream(raw.buffered()).use { zip ->
                stage.walkTopDown().drop(1).forEach { file ->
                    val path = file.relativeTo(stage).invariantSeparatorsPath
                    if (file.isDirectory) {
                        zip.putNextEntry(ZipEntry(path.trimEnd('/') + "/"))
                        zip.closeEntry()
                    } else {
                        zip.putNextEntry(ZipEntry(path))
                        FileInputStream(file).use { it.copyTo(zip, BUFFER_SIZE) }
                        zip.closeEntry()
                    }
                }
            }
        }
    }

    /** 打包成功后再打开目标；目标写入阶段仍可能因 IO 失败而留下不完整文件。 */
    private fun copyToDestination(source: File, destination: Uri) {
        val output = mContext.contentResolver.openOutputStream(destination, "wt")
            ?: error("Could not open the selected destination.")
        output.use { out -> FileInputStream(source).use { it.copyTo(out, BUFFER_SIZE) } }
    }

    /**
     * 校验并恢复可移植或兼容旧版归档；成功后调用方必须重启应用。
     * @param source 用户确认恢复的 ZIP 文档。
     * @throws BackupRestoreException 索引停机后的失败，携带重启和回滚状态。
     */
    suspend fun restoreArchive(source: Uri, report: BackupReport = BackupReport()) =
        withContext(Dispatchers.IO) {
            val stage = File(mContext.cacheDir, "portable-restore-" + System.nanoTime())
            val rollback = File(mContext.cacheDir, "portable-rollback-" + System.nanoTime())
            check(stage.mkdirs()) { "Could not create temporary restore workspace." }
            try {
                report.info("Extracting ZIP")
                extractArchive(mContext, source, stage)
                val manifestFile = File(stage, "manifest.json")
                require(manifestFile.isFile) { "This ZIP is missing manifest.json." }
                val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
                // 格式识别后交给对应解码器，各版本均只恢复业务数据。
                if (manifest.optString("format") == "rpclient-backup") {
                    report.info("Format: rpclient-backup (legacy)")
                    mLegacyRepository.restoreArchive(source)
                    return@withContext
                }
                require(manifest.optString("format") == FORMAT) { "This is not an RPClient portable data backup." }
                val version = manifest.optInt("version", -1)
                report.info("Format: $FORMAT, version $version")
                if (version == VERSION_3 || version == VERSION_4) {
                    restoreDocuments(stage, rollback, report, version)
                    return@withContext
                }
                require(version == VERSION || version == LEGACY_VERSION) {
                    "Unsupported portable backup version: " + version
                }
                validateChecksums(
                    stage, manifest.optJSONObject("files")
                        ?: error("The manifest does not list archive files.")
                )

                if (version == LEGACY_VERSION && File(
                        stage,
                        "database/primary/schema.json"
                    ).isFile
                ) {
                    val legacyPrimary = File(stage, "database/primary")
                    val stagedPrimary = File(stage, PRIMARY_DB)
                    reconstructDatabase(
                        JSONObject(File(legacyPrimary, "schema.json").readText(Charsets.UTF_8)),
                        readLegacyRows(legacyPrimary), stagedPrimary
                    )
                    replaceLiveData(
                        rollback, stagedPrimary,
                        File(stage, "settings/shared_prefs"),
                        File(stage, "attachments/repository"),
                        File(stage, "app-files"), report
                    )
                    return@withContext
                }

                require(version == VERSION) { "Legacy archive layout is incomplete." }
                val primarySchemaFile = File(stage, "app-data/database-schema.json")
                require(primarySchemaFile.isFile) { "The primary database schema is missing." }
                val stagedPrimary = File(stage, PRIMARY_DB)
                reconstructDatabase(
                    JSONObject(primarySchemaFile.readText(Charsets.UTF_8)),
                    collectTableRows(stage),
                    stagedPrimary
                )
                replaceLiveData(
                    rollback, stagedPrimary,
                    File(stage, "app-data/shared-prefs"),
                    File(stage, "attachments/other-files"),
                    File(stage, "app-data/private-files"), report
                )
            } finally {
                stage.deleteRecursively()
            }
        }

    /** 恢复 v3 和 v4 时以功能文档为准，读取后重建数据库并移除缺少父记录的行。 */
    private suspend fun restoreDocuments(
        stage: File,
        rollback: File,
        report: BackupReport,
        version: Int
    ) {
        val primarySchemaFile = File(stage, "app-data/database-schema.json")
        require(primarySchemaFile.isFile) { "app-data/database-schema.json is missing." }
        val primarySchema = JSONObject(primarySchemaFile.readText(Charsets.UTF_8))
        val hasPersonas = primarySchema.getJSONArray("objects").objects().any {
            it.optString("type") == "table" && it.optString("name") == "user_personas"
        }
        require((version == VERSION_4) == (primarySchema.getInt("userVersion") >= 7))
        val reader = BackupV3Reader(stage, mGson, report, hasPersonas, version == VERSION_4)
        val primaryRows = reader.readPrimary()
        // 先写归档自己的表结构，旧库随后从保留的原始 JSON 恢复策略。
        if (primarySchema.getInt("userVersion") < 7) {
            primaryRows["lorebook_entries"]?.forEach { it.remove("vectorized") }
            primaryRows["lorebooks"]?.forEach {
                it.remove("vectorEnabled")
                it.remove("vectorThreshold")
                it.remove("vectorLimit")
            }
        }
        val stagedPrimary = File(stage, PRIMARY_DB)
        report.info("Rebuilding primary database")
        reconstructDatabase(
            primarySchema, primaryRows, stagedPrimary
        ) { report.warn(it) }
        // 用户可能删光某个目录；空目录在 ZIP 中不一定保留。
        val prefs = File(stage, "shared-prefs").apply { mkdirs() }
        val attachments = File(stage, "attachments").apply { mkdirs() }
        val privateFiles = File(stage, "private-files").apply { mkdirs() }
        report.info("Validating primary database and replacing current data")
        replaceLiveData(
            rollback,
            stagedPrimary,
            prefs,
            attachments,
            privateFiles,
            report
        )
        report.info("Data replaced; restart required")
    }

    /** 附件按哈希保存一份；文件索引引用的附件缺失时只警告，不让整个备份失败。 */
    private fun exportAttachments(
        db: SupportSQLiteDatabase,
        tables: List<String>,
        root: File,
        report: BackupReport
    ) {
        val repository = mContext.getDir("repository", Context.MODE_PRIVATE)
        val target = File(root, "attachments").apply { mkdirs() }
        val hashPattern = Regex("[0-9a-fA-F]{64}")
        // 附件内容只按哈希复制一份，索引异常另行记录而不改写源数据。
        var copied = 0
        repository.listFiles().orEmpty().filter { it.isFile && it.name.matches(hashPattern) }
            .forEach {
                copyFile(it, File(target, it.name))
                copied += 1
            }
        if ("files" in tables) {
            BackupDatabaseCodec.forEachRow(db, "files") { row ->
                val hash = row.optString("hash")
                if (!hash.matches(hashPattern)) {
                    report.warn("files row " + row.optString("uuid") + " has an invalid hash")
                } else if (!File(repository, hash).isFile) {
                    report.warn("files row " + row.optString("uuid") + " references a missing attachment " + hash)
                }
            }
        }
        report.info("attachments: $copied")
    }

    /** 校验并替换业务数据。请求日志始终保留在本机，恢复过程不打开或替换日志库。 */
    private suspend fun replaceLiveData(
        rollback: File,
        stagedPrimary: File,
        stagedPrefs: File,
        stagedRepository: File,
        stagedFiles: File,
        report: BackupReport,
    ) {
        require(stagedPrefs.isDirectory) { "Backup preference files are missing." }
        require(stagedRepository.isDirectory) { "Backup attachments are missing." }
        require(stagedFiles.isDirectory) { "Backup app-private files are missing." }
        // 先在暂存库执行正常迁移；不兼容的新版本不能进入覆盖流程。
        BackupDatabaseValidator.preparePrimaryForRestore(
            mContext,
            stagedPrimary,
            stagedPrefs,
            report
        )
        mVectorIndex?.beforeRestore()
        finishRestoreAfterIndexStop(mAgentLifecycle) {
            BackupDataReplacer.replace(
                rollback, listOf(
                    BackupReplacement(
                        stagedPrimary,
                        mContext.getDatabasePath(PRIMARY_DB),
                        isDatabase = true
                    ),
                    BackupReplacement(stagedPrefs, File(mContext.dataDir, "shared_prefs")),
                    BackupReplacement(
                        stagedRepository,
                        mContext.getDir("repository", Context.MODE_PRIVATE)
                    ),
                    BackupReplacement(stagedFiles, mContext.filesDir)
                )
            ) {
                mDatabase.close()
            }
        }
    }
}
