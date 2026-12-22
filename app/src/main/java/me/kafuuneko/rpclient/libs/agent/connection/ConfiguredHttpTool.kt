package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractExternalTool
import me.kafuuneko.rpclient.libs.agent.tool.base.ExternalRequestPlan
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAuthorizationRevokedException
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailability
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/** 配置驱动的 HTTP 工具，不为不同服务商增加子类。 */
class ConfiguredHttpTool(
    private val mTool: ToolDefinition,
    private val mConnection: ToolConnection?,
    private val mInvoker: HttpToolInvoker,
    private val mAvailability: ToolAvailability,
) : AbstractExternalTool(
    EffectiveToolConfig(ToolConfigCodec.definition(tool = mTool, connection = mConnection)),
    mAvailability
) {
    override val discoveryTerms: List<String> get() = listOfNotNull(mConnection?.name)

    override val searchMode = if (mConnection == null) SearchMode.None
    else HttpToolConfigCodec.mapping(mTool.mappingJson).searchMode

    /**
     * 固定确认时使用的目标和参数，网络请求留到派发阶段。
     *
     * @param arguments 此次调用的结构化参数。
     * @param allowPrivateNetworkAccess 当前策略对动态目标的授权。
     * @return 请求计划；派发前再次复核授权，等待期间停用不能绕过检查。
     */
    override suspend fun planRequest(
        arguments: JsonObject,
        allowPrivateNetworkAccess: Boolean
    ): ExternalRequestPlan {
        val plan = mInvoker.plan(
            tool = mTool,
            connection = mConnection,
            arguments = arguments,
            allowPrivateNetworkAccess = allowPrivateNetworkAccess
        )
        // 确认与执行之间可能修改连接，实际派发前再次检查授权。
        return plan.copy(execute = {
            when (mAvailability.state()) {
                ToolAvailabilityState.Revoked -> throw ToolAuthorizationRevokedException()
                ToolAvailabilityState.NeedsConfiguration -> ToolResult.RecoverableError(
                    code = ToolErrorCode.HTTP_NEEDS_CONFIGURATION
                )

                ToolAvailabilityState.Ready -> plan.execute()
            }
        })
    }
}
