package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 工具调用检查点的信封边界，运行快照与加密仍由原有组件负责。
 * - 回放、确认和最终提交只解码各自需要的内容。
 * - 拒绝记录可以只有结果，待提交的写入必须有明确的记忆授权标志。
 */
internal object ToolInvocationCheckpointCodec {
    /**
     * 封装已通过容量校验的结果，保留既有检查点键名。
     * @param encodedResult 已编码的实际工具结果。
     * @param writesMemory 调用时冻结的记忆写入标志，拒绝记录可省略。
     * @param proposal 等待确认或最终提交的提案。
     * @return 可交给检查点仓库保存的独立快照。
     * @throws IllegalArgumentException 提案缺少写入标志。
     */
    fun encode(
        encodedResult: JsonObject,
        writesMemory: Boolean? = null,
        proposal: LocalProposal? = null,
    ): JsonObject {
        require(proposal == null || writesMemory != null) { "Missing proposal write flag" }
        return jsonObject(
            "proposal" to proposal?.let(LocalProposalCodec::encode),
            "writesMemory" to writesMemory,
            "result" to encodedResult,
        )
    }

    private fun resultOrNull(payload: JsonObject): JsonObject? =
        payload["result"]?.takeIf { it.isJsonObject }?.asJsonObject

    /**
     * 回放工具调用或恢复等待卡片，不要求旧的纯结果记录包含提案元数据。
     * @param payload 解密后的调用检查点。
     * @return 可向模型回放或交给界面展示的结果。
     * @throws IllegalArgumentException 检查点缺少结果对象。
     */
    fun decodeResult(payload: JsonObject): ToolResult =
        ToolResultCodec.decode(requireNotNull(resultOrNull(payload)) { "Missing tool result" })

    /**
     * 只有原调用明确保存的布尔标志才能用于最终写入的只读策略复核。
     * @param payload 解密后的调用检查点。
     * @return 冻结的记忆写入标志。
     * @throws IllegalArgumentException 缺少标志或类型不正确。
     */
    fun writesMemory(payload: JsonObject): Boolean {
        val flag = payload["writesMemory"]
        require(flag != null && flag.isJsonPrimitive && flag.asJsonPrimitive.isBoolean) {
            "Invalid proposal write flag"
        }
        return flag.asBoolean
    }

    /**
     * 确认恢复和最终提交使用同一提案解码规则，缺失时不允许重算。
     * @param payload 解密后的调用检查点。
     * @return 原调用待提交的领域提案。
     * @throws IllegalArgumentException 检查点缺少提案对象。
     */
    fun decodeProposal(payload: JsonObject): LocalProposal {
        val raw = payload["proposal"]
        require(raw != null && raw.isJsonObject) { "Missing invocation proposal" }
        return LocalProposalCodec.decode(raw.asJsonObject)
    }

    /**
     * 读取失败调用的诊断码，供仓库记录恢复确认时发生的冲突。
     * @param payload 解密后的调用检查点。
     * @return 稳定的工具错误码，无诊断时为空。
     */
    fun errorCode(payload: JsonObject): String? =
        resultOrNull(payload)?.let(ToolResultCodec::errorCode)

    /**
     * 拒绝只能结束当前工具，携带任何提案字段的载荷均不能作为拒绝回执。
     * @param payload 解密后的调用检查点。
     * @return 是否为不含提案的用户拒绝回执。
     */
    fun isDeclined(payload: JsonObject): Boolean {
        val result = resultOrNull(payload) ?: return false
        return !payload.has("proposal") && ToolResultCodec.isRecoverableError(
            result,
            ToolErrorCode.USER_DECLINED
        )
    }

    /**
     * 仅替换提问结果，保留检查点中的调用标志与扩展字段。
     * @param payload 等待回答的原始信封。
     * @param answer 最终采用的回答正文。
     * @param published 本条回答是否同步公开至群聊。
     * @return 包含成功回执的检查点副本。
     */
    fun withAnswer(payload: JsonObject, answer: String, published: Boolean): JsonObject {
        val data = jsonObject("answer" to answer, "published" to true.takeIf { published })
        val encoded = ToolResultCodec.encode(ToolResult.Success(data))
        return payload.deepCopy().apply { add("result", encoded) }
    }
}
