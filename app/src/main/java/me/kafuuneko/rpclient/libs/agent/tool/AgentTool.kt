package me.kafuuneko.rpclient.libs.agent.tool

import androidx.annotation.Keep
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolAuthorization
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference

/** 工具副作用决定执行、确认与重试策略，随机读取不能当作确定性只读重算。 */
@Keep
enum class ToolEffect { ReadOnly, NonDeterministicRead, LocalWrite, ExternalWrite }

/** 搜索由工具显式声明，自动模式允许在未指定来源时发送查询。 */
enum class SearchMode { None, Manual, Automatic }

/** 面向模型的稳定工具契约，与 Provider 协议无关。 */
data class AgentToolDefinition(
    override val toolId: String,
    val name: String,
    val contractVersion: Int,
    val description: String,
    val parameters: ToolSchema,
    val effect: ToolEffect,
    val parallelSafe: Boolean = false,
    override val writesMemory: Boolean = false,
    override val external: Boolean = false,
    override val configurationDigest: String = "",
    override val mcpCatalogApproved: Boolean = false,
    /** 仅影响内置工具的声明时机，不写入执行指纹。 */
    val resident: Boolean = true,
) : ToolAuthorization {
    override val isLocalRead: Boolean get() = effect == ToolEffect.ReadOnly && !external
}

/** 写入结果必须区分待正文核验的提案与已持久化事实。 */
enum class ToolWriteDisposition { Proposed, Committed }

/**
 * 工具执行结果，只进入工具交换链及本机检查点。
 * - 分页由处理器生成完整 JSON，执行器超限时拒绝结果，不硬截正文。
 * - 错误码属于内部诊断，上层负责将终止原因映射为本地化资源。
 */
sealed interface ToolResult {
    data class Success(
        val data: JsonObject,
        val writeDisposition: ToolWriteDisposition? = null,
        val truncated: Boolean = false,
        val nextCursor: String? = null,
        /** 可按 UTF-16 位置继续读取的领域文本页起点。 */
        val textOffset: Int? = null,
        val displaySummary: String? = null,
        val nextOffset: Int? = null,
        /** 仅当前运行可用的附件，不进入工具 JSON 或调用账本。 */
        val images: List<LLMImageReference> = emptyList(),
    ) : ToolResult

    data class RecoverableError(
        val code: String,
        val hint: String? = null,
        val httpStatus: Int? = null,
        /** 已收到匹配调用的协议终态，可安全记录为执行失败。 */
        val confirmedTerminal: Boolean = false
    ) : ToolResult

    data class FatalError(val code: String) : ToolResult
    data class AwaitingUser(
        val question: String,
        val options: List<String> = emptyList(),
        val kind: ToolUserRequestKind = ToolUserRequestKind.Input,
        val details: JsonObject = JsonObject(),
    ) : ToolResult
}

/** 外部写入派发后，只有成功或协议明确确认的失败才有确定结果。 */
internal fun ToolResult.isWriteOutcomeUnknown(): Boolean =
    this !is ToolResult.Success && !(this is ToolResult.RecoverableError && confirmedTerminal)

/**
 * 准备阶段与副作用阶段分开，支持结果先落检查点后短事务提交。
 * - 本地写入的 commit 只能访问本地事务数据，禁止网络、文件 IO 或长计算。
 * - 读取和外部请求在事务外执行，随机结果与外部写入未决时禁止自动重试。
 */
sealed interface ToolAction {
    class Read(val execute: suspend () -> ToolResult) : ToolAction
    class ExternalRead(
        val destinationHost: String,
        val parameterSummary: JsonObject,
        val execute: suspend () -> ToolResult,
    ) : ToolAction

    class LocalWrite(
        val result: ToolResult.Success,
        val confirmation: ToolResult.AwaitingUser? = null,
        val stagedProposal: LocalProposal? = null,
        val commit: suspend () -> Unit = {},
    ) : ToolAction

    class ExternalWrite(
        val destinationHost: String,
        val parameterSummary: JsonObject,
        val execute: suspend () -> ToolResult
    ) : ToolAction

    data class AwaitingUser(val result: ToolResult.AwaitingUser) : ToolAction
}

/**
 * 内置、HTTP 和 MCP 工具共享的执行接口。
 * - prepare 仅校验和准备执行计划，不产生副作用或掷骰结果。
 * - 后续新增工具只注册定义和处理器，不在聊天页及协议客户端增加名称分支。
 */
interface AgentTool {
    val definition: AgentToolDefinition

    /** 参与统一搜索的处理器须接受 query，并返回按配置映射的 items。 */
    val searchMode: SearchMode get() = SearchMode.None

    /** 供本地工具发现使用的额外关键词，不直接发给模型。 */
    val discoveryTerms: List<String> get() = emptyList()

    /**
     * 目录只展示已就绪工具，回放仍使用独立的撤权检查。
     *
     * @return 工具是否具备加入本次目录的条件。
     */
    suspend fun isReady(): Boolean = isEnabled()

    /**
     * 全局配置撤权在回放之前同样生效，本地固定工具默认仍由会话策略授权。
     *
     * @return 当前配置是否允许工具参与执行。
     */
    suspend fun isEnabled(): Boolean = true

    /**
     * 根据已校验参数准备动作；写入动作在执行器再次授权后执行。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 通过准备阶段校验的待执行动作。
     */
    suspend fun prepare(context: ToolExecutionContext, arguments: JsonObject): ToolAction
}
