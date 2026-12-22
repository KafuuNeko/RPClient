package me.kafuuneko.rpclient.libs.security

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import me.kafuuneko.rpclient.libs.room.entity.AgentRunCheckpoint

/** 系统可备份聊天主库。检查点只以设备绑定密文入库，并绑定所属运行和调用身份。 */
internal object CheckpointCipher {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val KEY_ALIAS = "rpclient.agent.checkpoint.v1"
    private const val IV_BYTES = 12

    /**
     * 将检查点绑定到所属运行和槽位后加密。
     *
     * @param runId 运行标识。
     * @param slot 检查点用途。
     * @param payload 待保存的检查点内容。
     * @return 可持久化的密文检查点。
     */
    fun seal(runId: String, slot: String, payload: JsonObject): AgentRunCheckpoint {
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Checkpoint too large" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, DeviceKey.get(KEY_ALIAS, true))
        cipher.updateAAD("$runId/$slot".toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == IV_BYTES)
        return AgentRunCheckpoint(
            runId,
            slot,
            cipher.iv + cipher.doFinal(bytes),
            System.currentTimeMillis()
        )
    }

    /**
     * 按原运行和槽位读取检查点，避免混用不同任务的状态。
     *
     * @param runId 运行标识。
     * @param slot 检查点用途。
     * @param bytes 已保存的检查点密文。
     * @return 校验后的检查点内容，读取失败时为空。
     */
    fun open(runId: String, slot: String, bytes: ByteArray): JsonObject? = runCatching {
        require(bytes.size in (IV_BYTES + 16)..(MAX_BYTES + IV_BYTES + 16))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            DeviceKey.get(KEY_ALIAS, false),
            GCMParameterSpec(128, bytes, 0, IV_BYTES)
        )
        cipher.updateAAD("$runId/$slot".toByteArray(Charsets.UTF_8))
        JsonParser.parseString(
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        ).asJsonObject
    }.getOrNull()
}
