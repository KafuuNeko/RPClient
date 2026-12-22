package me.kafuuneko.rpclient.libs.agent.connection

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.requireConfig
import me.kafuuneko.rpclient.libs.security.DeviceKey

/**
 * HTTP 工具凭据的本机存储边界。
 * - Keystore 生成随机 IV 的 AES-GCM 密钥，引用作为 AAD 防止密文调包。
 * - 密文保存在应用本机目录，完整恢复后可通过原引用继续使用同一安装中的凭据。
 */
class ToolCredentialRepository private constructor(private val mDirectory: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "tool_credentials"))

    private val mMutex = Mutex()

    /**
     * 保存新凭据并返回随机引用；不覆盖旧引用以免改变等待确认的请求。
     *
     * @param secret 仅用于本机加密或请求认证的凭据正文。
     * @return 新建的随机引用。
     */
    suspend fun save(secret: String): String = withContext(Dispatchers.IO) {
        requireConfig(
            secret.isNotBlank() && secret.toByteArray().size <= 8192 && '\r' !in secret && '\n' !in secret,
            ToolErrorCode.INVALID_CREDENTIAL,
            "Invalid tool credential",
        )
        mMutex.withLock {
            val reference = UUID.randomUUID().toString()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, DeviceKey.get(KEY_ALIAS, create = true))
            cipher.updateAAD(reference.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
            // 完整密文原子替换，进程退出不能留下半个可见凭据。
            check(mDirectory.isDirectory || mDirectory.mkdirs()) { "Cannot create credential store" }
            val target = AtomicFile(file(reference))
            val output = target.startWrite()
            try {
                output.write(byteArrayOf(1, cipher.iv.size.toByte()))
                output.write(cipher.iv)
                output.write(encrypted)
                target.finishWrite(output)
            } catch (error: Exception) {
                target.failWrite(output)
                throw error
            }
            reference
        }
    }

    /**
     * 读取失败只返回缺失态，调用方不能退回无认证发送。
     *
     * @param reference 本机随机凭据引用。
     * @return 凭据正文，缺失或校验失败时为空。
     */
    suspend fun read(reference: String): String? = withContext(Dispatchers.IO) {
        mMutex.withLock {
            runCatching {
                val target = AtomicFile(file(reference))
                if (!target.baseFile.exists()) return@withLock null
                require(target.baseFile.length() <= 16_384) { "Invalid credential size" }
                val bytes = target.readFully()
                require(bytes.size >= 30 && bytes[0].toInt() == 1 && bytes[1].toInt() == 12) { "Invalid credential envelope" }
                // 同设备恢复沿用现有密钥和密文。重装或换机后若缺失密钥，读取时不生成替代密钥。
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    DeviceKey.get(KEY_ALIAS, create = false),
                    GCMParameterSpec(128, bytes.copyOfRange(2, 14))
                )
                cipher.updateAAD(reference.toByteArray(Charsets.UTF_8))
                String(cipher.doFinal(bytes.copyOfRange(14, bytes.size)), Charsets.UTF_8)
            }.getOrNull()
        }
    }

    /**
     * 删除本机引用及其原子写入备份。
     *
     * @param reference 本机随机凭据引用。
     */
    suspend fun delete(reference: String) = withContext(Dispatchers.IO) {
        mMutex.withLock { AtomicFile(file(reference)).delete() }
    }

    /**
     * 清理不再被任何连接引用的孤立凭据密文文件。
     *
     * @param activeReferences 当前权威连接仍在使用的凭据引用集合。
     */
    suspend fun prune(activeReferences: Set<String>) = withContext(Dispatchers.IO) {
        mMutex.withLock {
            val files = mDirectory.listFiles().orEmpty()
            // 仅删除符合 UUID 命名的孤立密文，避免误删临时或外部文件。
            files.filter { it.isFile && it.name.matches(Regex("[0-9a-f-]{36}")) && it.name !in activeReferences }
                .forEach { AtomicFile(it).delete() }
        }
    }

    private fun file(reference: String): File {
        require(reference.matches(Regex("[0-9a-f-]{36}"))) { "Invalid credential reference" }
        return File(mDirectory, reference)
    }

    companion object {
        /**
         * MCP 密文使用独立目录，HTTP 凭据清理不会删除 MCP 修订。
         *
         * @param context 用于定位本机加密存储的应用上下文。
         */
        fun forMcp(context: Context) =
            ToolCredentialRepository(File(context.noBackupFilesDir, "mcp_credentials"))

        private const val KEY_ALIAS = "rpclient.http.tools.v1"
    }
}
