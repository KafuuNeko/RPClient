package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonObject
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.requireConfig
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
import me.kafuuneko.rpclient.libs.agent.tool.isWriteOutcomeUnknown
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/** HTTP 工具工厂与手工测试入口，不再装配内置工具或解释内置覆写。 */
class HttpAgentTools(
    private val mConfigurations: ToolConfigRepository,
    private val mInvoker: HttpToolInvoker,
    private val mStatus: ToolConfigurationStatus,
) {
    /**
     * 为同一配置快照建立工具实例，避免跨版本混用连接。
     *
     * @param tools 当前工具定义集合。
     * @param connections 工具可绑定的连接快照。
     * @return 冻结外部工具集合，配置目录负责与本地工具合成及冲突检查。
     */
    fun create(tools: List<ToolDefinition>, connections: List<ToolConnection>): List<AgentTool> {
        // 在同一版本内匹配工具与连接，随后按工具类型选择执行器。
        val indexed = connections.associateBy { it.id }
        return tools.filter { it.enabled }.map { tool ->
            val connection = tool.connectionId?.let(indexed::get)
            val availability = mStatus.availability(tool = tool, connection = connection)
            when (tool.kind) {
                HttpToolKind.ReadUrl -> ConfiguredHttpTool(
                    mTool = tool,
                    mConnection = null,
                    mInvoker = mInvoker,
                    mAvailability = availability
                )

                HttpToolKind.Http -> ConfiguredHttpTool(
                    mTool = tool,
                    mConnection = connection,
                    mInvoker = mInvoker,
                    mAvailability = availability
                )

                else -> throw ToolConfigValidationException(
                    code = ToolErrorCode.INVALID_TOOL,
                    message = "Unknown HTTP tool kind"
                )
            }
        }
    }

    /**
     * 使用实际连接验证工具映射，调用不进入聊天历史。
     *
     * @param id 目标工具的稳定标识。
     * @param arguments 此次调用的结构化参数。
     * @param expectedDigest 打开弹窗时确认的工具及连接配置指纹。
     * @param allowPrivateNetworkAccess 手动测试沿用当前策略的动态地址权限。
     * @return 用户明确触发的有界测试结果，不创建或伪造聊天运行身份。
     */
    suspend fun test(
        id: String,
        arguments: JsonObject,
        expectedDigest: String,
        allowPrivateNetworkAccess: Boolean = false
    ): ToolResult {
        val (tool, connection) = mConfigurations.savedTool(id)
            ?: throw ToolConfigValidationException(
                code = ToolErrorCode.TOOL_CONTRACT_CHANGED,
                message = "Tool is missing"
            )
        return executeTest(
            tool = tool,
            connection = connection,
            arguments = arguments,
            allowPrivateNetworkAccess = allowPrivateNetworkAccess,
            expectedDigest = expectedDigest,
        )
    }

    /**
     * 用已确认的连接试运行尚未保存的 HTTP 工具，不注册工具或开启自动搜索。
     *
     * @param draft 待验证的工具草稿。
     * @param connectionDigest 用户确认时的连接摘要。
     * @param arguments 预览调用的实际参数。
     * @param allowPrivateNetworkAccess 用户是否允许访问本地网络。
     * @return 按正式提取规则生成的预览结果。
     */
    suspend fun preview(
        draft: ToolDefinition,
        connectionDigest: String,
        arguments: JsonObject,
        allowPrivateNetworkAccess: Boolean
    ): ToolResult {
        val (tool, connection) = mConfigurations.validateTool(draft)
        requireConfig(
            condition = tool.kind == HttpToolKind.Http && tool.enabled && connection?.enabled == true &&
                AgentJson.digest(connection.configJson) == connectionDigest,
            code = ToolErrorCode.MISSING_CONNECTION, message = "Preview connection changed"
        )
        return executeTest(
            tool = tool,
            connection = connection,
            arguments = arguments,
            allowPrivateNetworkAccess = allowPrivateNetworkAccess,
            expectedDigest = null,
        )
    }

    /** 已保存工具复核当前授权；草稿没有运行身份，仅允许本次显式确认的连接。 */
    private suspend fun executeTest(
        tool: ToolDefinition, connection: ToolConnection?, arguments: JsonObject,
        allowPrivateNetworkAccess: Boolean, expectedDigest: String?
    ): ToolResult {
        // 保存后的工具以弹窗展示的完整配置为准，草稿已在预览入口校验连接。
        val definition = ToolConfigCodec.definition(tool = tool, connection = connection)
        if (expectedDigest != null) requireConfig(
            condition = definition.configurationDigest == expectedDigest,
            code = ToolErrorCode.TOOL_CONTRACT_CHANGED,
            message = "Tool test configuration changed"
        )
        // 与执行器共用原始参数解析，测试也不能绕过 Schema 或实时撤权。
        val parsed = try {
            ToolInputParser.parse(
                raw = arguments.toString(),
                schema = definition.parameters
            )
        } catch (_: ToolPreparationException) {
            throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_TEST_ARGUMENTS,
                message = "Invalid test arguments"
            )
        }
        // 请求发出前再次核对连接，防止确认后发生换绑或撤权。
        val status = when {
            expectedDigest != null -> mStatus.availability(tool = tool, connection = connection)
                .state()

            mStatus.needsConfiguration(tool, connection) -> ToolAvailabilityState.NeedsConfiguration
            connection == null || mConfigurations.connection(connection.id) != connection ||
                mConfigurations.tool(tool.id)?.enabled == false -> ToolAvailabilityState.Revoked

            else -> ToolAvailabilityState.Ready
        }
        return when (status) {
            ToolAvailabilityState.Revoked -> ToolResult.FatalError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
            ToolAvailabilityState.NeedsConfiguration -> ToolResult.RecoverableError(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
            ToolAvailabilityState.Ready -> try {
                val request = mInvoker.plan(
                    tool = tool,
                    connection = connection,
                    arguments = parsed,
                    allowPrivateNetworkAccess = allowPrivateNetworkAccess
                )
                // 草稿和已保存工具都以实际派发为界，发送前的校验失败仍保留具体原因。
                val dispatch = HttpWriteDispatch()
                val result = withContext(dispatch) { request.execute() }
                if (dispatch.started.get() && result.isWriteOutcomeUnknown()) {
                    ToolResult.RecoverableError(
                        code = ToolErrorCode.TOOL_OUTCOME_UNKNOWN,
                        httpStatus = (result as? ToolResult.RecoverableError)?.httpStatus,
                    )
                } else result
            } catch (error: ToolPreparationException) {
                ToolResult.RecoverableError(code = error.code, hint = error.hint)
            }
        }
    }
}
