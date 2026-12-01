package me.kafuuneko.rpclient.libs.agent.runtime

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.model.AgentJson

/**
 * noBackupFilesDir 中的本机恢复载荷。
 * - 同目录原子替换发布完整文件，读取时用 Room 保存的指纹核对原始字节。
 * - 文件名来自客户端键的摘要，不接受载荷路径；正文不写日志。
 * - JSON 使用显式字段编码，不依赖 R8 下的反射属性名。
 */
class FileAgentCheckpointStore(private val mRoot: File) : AgentCheckpointStore {
    private val mMutex = Mutex()

    /** 持久化载荷后返回指纹，供 Room 事务保存引用。 */
    override suspend fun write(key: String, payload: JsonObject): String =
        withContext(Dispatchers.IO) {
            require(key.isNotBlank() && key.length <= 256) { "Invalid checkpoint key" }
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_BYTES) { "Checkpoint payload is too large" }
            val digest = AgentJson.digest(bytes)
            // 同一实例串行发布，临时文件在任何失败下均可清理。
            mMutex.withLock {
                check(mRoot.isDirectory || mRoot.mkdirs()) { "Cannot create checkpoint directory" }
                val temporary = File(mRoot, "${UUID.randomUUID()}.tmp")
                try {
                    temporary.writeBytes(bytes)
                    Files.move(
                        temporary.toPath(),
                        file(key).toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } finally {
                    temporary.delete()
                }
            }
            digest
        }

    /** 对损坏或被替换的本机文件安全失败，绝不按缺失结果重新执行副作用。 */
    override suspend fun read(key: String, expectedDigest: String): JsonObject? =
        withContext(Dispatchers.IO) {
            mMutex.withLock {
                val file = file(key)
                if (!file.isFile || file.length() > MAX_BYTES) return@withLock null
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withLock null
                if (bytes.size > MAX_BYTES || AgentJson.digest(bytes) != expectedDigest) return@withLock null
                // 指纹匹配后才解码本机写入的载荷。
                runCatching {
                    JsonParser.parseString(bytes.decodeToString()).asJsonObject
                }.getOrNull()
            }
        }

    /** 只删除哈希命名的受管文件。 */
    override suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        mMutex.withLock { Files.deleteIfExists(file(key).toPath()); Unit }
    }

    /** 冷启动删除孤立结果与崩溃临时文件，文件名由可信客户端键派生。 */
    override suspend fun prune(retainedKeys: Set<String>) = withContext(Dispatchers.IO) {
        val retained = retainedKeys.map { file(it).name }.toSet()
        mMutex.withLock {
            mRoot.listFiles()?.forEach { if (it.isFile && it.name !in retained) it.delete() }
            Unit
        }
    }

    /** 恢复后清理整个专用目录，包括崩溃遗留的临时文件。 */
    override suspend fun clear() = withContext(Dispatchers.IO) {
        mMutex.withLock {
            mRoot.listFiles()?.forEach { if (it.isFile) it.delete() }
            Unit
        }
    }

    private fun file(key: String) = File(mRoot, "${AgentJson.digest(key)}.json")

    companion object {
        private const val MAX_BYTES = 8 * 1024 * 1024
    }
}
