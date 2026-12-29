package me.kafuuneko.rpclient.libs.agent.tool.base

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig

/**
 * 无调用状态的工具模板，固定参数隔离、可用性检查和业务规划顺序。
 * - 构造期冻结契约与默认值，不调用子类成员。
 * - prepare 不派发副作用，原始入参指纹始终由执行器维护。
 */
abstract class AbstractAgentTool(
    config: EffectiveToolConfig,
    private val mAvailability: ToolAvailability = ToolAvailability.Always,
) : AgentTool {
    final override val definition: AgentToolDefinition = config.definition
    override val discoveryTerms: List<String> = config.discoveryTerms
    private val mDefaults = config.defaults.deepCopy()

    /**
     * 缺配置保留可恢复语义，只有撤权阻止旧结果回放。
     *
     * @return 当前配置是否允许工具参与执行。
     */
    final override suspend fun isEnabled(): Boolean =
        mAvailability.state() != ToolAvailabilityState.Revoked

    /**
     * 缺少凭据等可恢复状态不会占用可调用工具的目录位置。
     *
     * @return 工具是否具备加入本次目录的条件。
     */
    final override suspend fun isReady(): Boolean =
        mAvailability.state() == ToolAvailabilityState.Ready

    /**
     * 为当前调用创建独立计划，避免并发时复用可变参数。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 本次独立动作计划，不修改调用者参数或共享配置。
     */
    final override suspend fun prepare(
        context: ToolExecutionContext,
        arguments: JsonObject
    ): ToolAction {
        // 每次调用独立复制，显式 null 和显式参数均覆盖冻结默认值。
        val effective = mDefaults.deepCopy()
        arguments.entrySet().forEach { (key, value) -> effective.add(key, value.deepCopy()) }
        when (mAvailability.state()) {
            ToolAvailabilityState.Revoked -> throw ToolAuthorizationRevokedException()
            ToolAvailabilityState.NeedsConfiguration -> throw ToolPreparationException(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
            ToolAvailabilityState.Ready -> Unit
        }
        return createAction(context, effective)
    }

    /**
     * 将通过校验的调用封装为可由执行器统一调度的动作。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 延后执行的动作，禁止在此进行外发或持久化写入。
     */
    protected abstract suspend fun createAction(
        context: ToolExecutionContext,
        arguments: JsonObject
    ): ToolAction
}
