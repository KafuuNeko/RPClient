package me.kafuuneko.rpclient.libs.agent.model

import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates

/** 授权存储只依赖稳定身份和副作用分类。 */
interface ToolAuthorization {
    val configurationDigest: String get() = ""
    val mcpCatalogApproved: Boolean get() = false
    val toolId: String
    val isMcp: Boolean get() = toolId.startsWith("mcp.")
    val writesMemory: Boolean
    val external: Boolean
    val isLocalRead: Boolean
}

/** 由客户端注入身份，不允许模型参数覆盖会话、人设及角色归属。 */
data class ToolExecutionContext(
    val token: AgentExecutionToken,
    val stepId: Long,
    val invocationId: String,
    val characterId: Long,
    val personaId: Long,
    val externalCandidates: Map<String, String> = emptyMap(),
    val imageTemplates: ImageCaptionTemplates? = null,
    val allowPrivateNetworkAccess: Boolean = false,
    val includeThinkInContext: Boolean = false,
    /** 派发时取单工具超时和本批剩余主动时间的较小值。 */
    val availableMillis: Long = Long.MAX_VALUE,
)

/** 确认与普通提问分别处理，不能把 ask_user 的回答当作外部写入授权。 */
enum class ToolUserRequestKind { Input, ExternalReadConfirmation, ExternalWriteConfirmation, LocalWriteConfirmation }

/** 参数或领域版本变化属于可恢复错误，不应把运行标记为未知副作用。 */
class ToolPreparationException(val code: String, val hint: String? = null) :
    IllegalArgumentException("Tool preparation failed: $code")
