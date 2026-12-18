package me.kafuuneko.rpclient.libs.agent.connection

import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailability
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/** 配置就绪状态的单一解析入口，页面与执行工具共享连接及凭据判定。 */
class ToolConfigurationStatus(
    private val mConfigurations: ToolConfigRepository,
    private val mCredentials: ToolCredentialRepository,
) {
    /**
     * 核对目标和凭据是否齐备，避免为每个绑定工具重复读密钥。
     *
     * @param connection 工具绑定的连接，未绑定时为空。
     * @return 连接与凭据的非敏感就绪投影，每次解析只探测一次 Keystore。
     */
    suspend fun connectionState(connection: ToolConnection?): ToolConnectionReadiness {
        val config =
            connection?.let { runCatching { HttpToolConfigCodec.connection(it.configJson) }.getOrNull() }
        val hasCredential = config?.credentialRef?.let { mCredentials.read(it) != null } == true
        val missing =
            config == null || config.url.isBlank() || (config.authMode != ToolAuthMode.None && !hasCredential)
        return ToolConnectionReadiness(
            configuration = config,
            hasCredential = hasCredential,
            needsConfiguration = missing
        )
    }

    /**
     * 判断连接是否需要用户补全配置。
     *
     * @param connection 工具绑定的连接，未绑定时为空。
     * @return 连接是否缺少有效目标或必需凭据。
     */
    suspend fun connectionNeedsConfiguration(connection: ToolConnection?): Boolean =
        connectionState(connection).needsConfiguration

    /**
     * 根据工具类型决定是否需要补全连接配置。
     *
     * @param tool 需要核验配置的工具定义。
     * @param connection 工具绑定的连接，未绑定时为空。
     * @return 该工具是否尚未具备完整可用的连接；网页读取无需绑定。
     */
    suspend fun needsConfiguration(tool: ToolDefinition, connection: ToolConnection?): Boolean =
        needsConfiguration(
            kind = tool.kind,
            connectionEnabled = connection?.enabled == true,
            connectionMissing = connectionNeedsConfiguration(connection)
        )

    /**
     * 根据工具类型决定是否需要补全连接配置。
     *
     * @param kind 工具类型。
     * @param connectionEnabled 绑定连接的全局启用状态。
     * @param connectionMissing 是否缺少所需的连接配置。
     * @return 已解析连接投影对应的工具就绪状态，列表批量展示无需重复访问凭据。
     */
    fun needsConfiguration(
        kind: String,
        connectionEnabled: Boolean,
        connectionMissing: Boolean
    ): Boolean =
        kind != HttpToolKind.ReadUrl && (!connectionEnabled || connectionMissing)

    /**
     * 为执行阶段提供可重新检查的工具状态。
     *
     * @param tool 需要核验配置的工具定义。
     * @param connection 工具绑定的连接，未绑定时为空。
     * @return 对冻结身份实时复核撤权及缺配置的组合策略。
     */
    fun availability(tool: ToolDefinition, connection: ToolConnection?): ToolAvailability =
        ToolAvailability {
            when {
                !mConfigurations.permitted(tool, connection) -> ToolAvailabilityState.Revoked
                needsConfiguration(
                    tool = tool,
                    connection = connection
                ) -> ToolAvailabilityState.NeedsConfiguration

                else -> ToolAvailabilityState.Ready
            }
        }
}

/** 配置就绪投影只保留凭据存在性，不持有凭据正文。 */
data class ToolConnectionReadiness(
    val configuration: HttpToolConnection?,
    val hasCredential: Boolean,
    val needsConfiguration: Boolean,
)
