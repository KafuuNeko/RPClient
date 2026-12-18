package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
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
     * @param allowPrivateNetworkAccess 手动测试沿用当前策略的动态地址权限。
     * @return 用户明确触发的有界测试结果，不创建或伪造聊天运行身份。
     */
    suspend fun test(
        id: String,
        arguments: JsonObject,
        allowPrivateNetworkAccess: Boolean = false
    ): ToolResult {
        val tool = mConfigurations.tool(id)
            ?: throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_TOOL,
                message = "Tool is missing"
            )
        val connection = tool.connectionId?.let { mConfigurations.connection(it) }
        // 与执行器共用原始参数解析，测试也不能绕过 Schema 或实时撤权。
        val parsed = try {
            ToolInputParser.parse(
                raw = arguments.toString(),
                schema = ToolConfigCodec.definition(tool = tool, connection = connection).parameters
            )
        } catch (_: ToolPreparationException) {
            throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_TEST_ARGUMENTS,
                message = "Invalid test arguments"
            )
        }
        return when (mStatus.availability(tool = tool, connection = connection).state()) {
            ToolAvailabilityState.Revoked -> ToolResult.FatalError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
            ToolAvailabilityState.NeedsConfiguration -> ToolResult.RecoverableError(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
            ToolAvailabilityState.Ready -> try {
                mInvoker.plan(
                    tool = tool,
                    connection = connection,
                    arguments = parsed,
                    allowPrivateNetworkAccess = allowPrivateNetworkAccess
                ).execute()
            } catch (error: ToolPreparationException) {
                ToolResult.RecoverableError(code = error.code, hint = error.hint)
            }
        }
    }
}
