package me.kafuuneko.rpclient.libs.agent.model

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SCENE_UPDATE_OPERATION
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy

/** 编辑草稿和请求构建共用写入条件，临时禁用工具时保留用户的维护偏好。 */
internal class AgentMaintenanceAccess(enabledToolIds: Set<String>, memoryReadOnly: Boolean) {
    val scene = SCENE_UPDATE_OPERATION in enabledToolIds
    val memory = !memoryReadOnly && MemoryOperation.Upsert.id in enabledToolIds
}

/** 运行配置与备份恢复共用的策略格式约束。 */
object AgentPolicyValidator {
    private val mToolId = Regex("^[a-zA-Z0-9_.-]{1,128}$")

    /**
     * 解析稳定工具 ID 到显式启停状态的映射。
     *
     * @param raw 待解析的原始配置文本。
     * @return 按工具标识索引的显式开关。
     */
    fun toolOverrides(raw: String): Map<String, Boolean> {
        val value = AgentJson.parse(raw)
        require(value.isJsonObject && value.asJsonObject.size() <= 1000) { "Invalid tool overrides" }
        return value.asJsonObject.entrySet().associate { (id, enabled) ->
            require(id.matches(mToolId) && enabled.isJsonPrimitive && enabled.asJsonPrimitive.isBoolean) {
                "Invalid tool override"
            }
            id to enabled.asBoolean
        }
    }

    /**
     * 返回已知的内置默认项和显式启用项；运行时外部目录由 [AgentToolPermissions] 逐项判断。
     *
     * @param raw 待解析的原始配置文本。
     * @param defaultToolIds 默认授权的工具标识集合。
     * @return 合并默认值和策略覆写后启用的工具标识。
     */
    fun enabledTools(raw: String, defaultToolIds: Set<String>): Set<String> {
        val overrides = toolOverrides(raw)
        return defaultToolIds.filterTo(linkedSetOf()) { overrides[it] != false }
            .apply { overrides.forEach { (id, enabled) -> if (enabled) add(id) } }
    }

    /**
     * 更新可见工具的启停差异，保留当前无法编辑的工具设置。
     *
     * @param raw 待解析的原始配置文本。
     * @param visibleIds 本次编辑可见的工具标识集合。
     * @param enabledIds 当前选中的工具标识集合。
     * @param defaultToolIds 默认授权的工具标识集合。
     * @return 保留不可见工具设置的稀疏覆写 JSON。
     */
    fun updateToolOverrides(
        raw: String,
        visibleIds: Set<String>,
        enabledIds: Set<String>,
        defaultToolIds: Set<String>,
    ): String {
        val overrides = toolOverrides(raw).filterKeys { it !in visibleIds }
        return JsonObject().apply {
            overrides.forEach(::addProperty)
            visibleIds.forEach { id ->
                val enabled = id in enabledIds
                if (enabled != defaultToolEnabled(id, defaultToolIds)) addProperty(id, enabled)
            }
        }.toString()
    }

    /** 外部工具在连接具备调用资格后默认可供策略选用。 */
    internal fun defaultToolEnabled(id: String, defaultToolIds: Set<String>): Boolean =
        id in defaultToolIds || id.startsWith("http.") || id.startsWith("mcp.")

    /**
     * 读取这套策略中单独核准的 MCP 工具定义指纹。
     *
     * @param policy 待核验的运行策略。
     * @return 策略中保存的 MCP 工具授权摘要。
     */
    fun mcpGrants(policy: AgentPolicy): Map<String, String> =
        AgentJson.parse(policy.mcpGrantsJson, 256 * 1024).asJsonObject.entrySet()
            .associate { (id, value) ->
                require(id.matches(Regex("mcp\\.[a-f0-9]{64}")) && value.asString.matches(Regex("[a-f0-9]{64}")))
                id to value.asString
            }

    /**
     * 校验自定义策略名称。
     *
     * @param name 策略显示名称。
     * @return 名称是否满足策略存储限制。
     */
    fun validName(name: String): Boolean =
        name.isNotBlank() && name.length <= AgentPolicy.MAX_NAME_LENGTH

    /**
     * 校验工具覆盖、成本限额和水位。
     *
     * @param policy 待核验的运行策略。
     */
    fun validate(policy: AgentPolicy) {
        toolOverrides(policy.toolOverridesJson)
        mcpGrants(policy)
        validateLimits(policy)
    }

    /**
     * 校验运行限额草稿应用后的有效范围。
     *
     * @param policy 待核验的运行策略。
     */
    fun validateLimits(policy: AgentPolicy) {
        require(
            AgentPolicyLimits.Rounds.accepts(policy.maxToolRounds.toLong()) &&
                AgentPolicyLimits.Calls.accepts(policy.maxToolCalls.toLong()) &&
                AgentPolicyLimits.Requests.accepts(policy.maxModelRequests.toLong()) &&
                AgentPolicyLimits.Tokens.accepts(policy.maxTotalTokens) &&
                AgentPolicyLimits.Seconds.accepts(policy.maxActiveMillis) &&
                AgentPolicyLimits.ToolSeconds.accepts(policy.toolTimeoutMillis) &&
                AgentPolicyLimits.GroupRequests.accepts(policy.maxGroupModelRequests.toLong()) &&
                AgentPolicyLimits.GroupTokens.accepts(policy.maxGroupTotalTokens) &&
                AgentPolicyLimits.AutoBatches.accepts(policy.maxAutoBatches.toLong()) &&
                AgentPolicyLimits.GroupSeconds.accepts(policy.maxGroupActiveMillis) &&
                AgentPolicyLimits.Watermark.accepts(policy.compactionWatermarkPercent.toLong())
        ) { "Invalid agent limits" }
    }
}

/** 将同一套策略覆盖与 MCP 核准规则用于页面、目录曝光和实际派发。 */
internal class AgentToolPermissions(
    policy: AgentPolicy,
    private val mDefaultToolIds: Set<String>,
) {
    private val mMemoryReadOnly = policy.memoryReadOnly
    private val mOverrides = AgentPolicyValidator.toolOverrides(policy.toolOverridesJson)
    private val mMcpGrants = AgentPolicyValidator.mcpGrants(policy)

    /**
     * 检查策略内工具的有效开关。
     *
     * @param id 工具稳定标识。
     * @return 工具在当前策略中的开关状态。
     */
    fun isEnabled(id: String): Boolean =
        mOverrides[id] ?: AgentPolicyValidator.defaultToolEnabled(id, mDefaultToolIds)

    /**
     * 区分显式启用与继承默认状态。
     *
     * @param id 工具稳定标识。
     * @return 用户在这套策略中显式启用过该工具。
     */
    fun isExplicitlyEnabled(id: String): Boolean =
        mOverrides[id] == true || (mOverrides[id] != false && id in mMcpGrants)

    /**
     * 按当前契约摘要复核用户核准。
     *
     * @param tool 待核对的工具授权信息。
     * @return 当前定义已有服务器启用时的核准，或有匹配的策略级核准。
     */
    fun isReviewed(tool: ToolAuthorization): Boolean =
        !tool.isMcp || tool.mcpCatalogApproved ||
            mMcpGrants[tool.toolId] == tool.configurationDigest

    /**
     * 合并策略开关与工具核准要求。
     *
     * @param tool 本次调用的工具授权信息。
     * @return 既有策略权限，也有当前契约的核准。
     */
    fun allows(tool: ToolAuthorization): Boolean = isEnabled(tool.toolId) && isReviewed(tool) &&
        !(mMemoryReadOnly && tool.writesMemory)
}
