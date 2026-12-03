package me.kafuuneko.rpclient.libs.agent.model

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy

/** 运行配置与备份恢复共用的策略格式约束。 */
object AgentPolicyValidator {
    private val mToolId = Regex("^[a-zA-Z0-9_.-]{1,128}$")

    /** 解析稳定工具 ID 到显式启停状态的映射。 */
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

    /** 合并目录默认状态与策略覆盖；目录外的 HTTP 工具需要显式启用。 */
    fun enabledTools(raw: String, defaultToolIds: Set<String>): Set<String> {
        val overrides = toolOverrides(raw)
        return defaultToolIds.filterTo(linkedSetOf()) { overrides[it] != false }
            .apply { overrides.forEach { (id, enabled) -> if (enabled) add(id) } }
    }

    /** 更新可见工具的启停差异，保留当前无法编辑的工具设置。 */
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
                if (enabled != (id in defaultToolIds)) addProperty(id, enabled)
            }
        }.toString()
    }

    /** 已核准的 MCP 定义按工具稳定 ID 绑定，历史或缺失授权按关闭处理。 */
    fun mcpGrants(policy: AgentPolicy): Map<String, String> =
        AgentJson.parse(policy.mcpGrantsJson, 256 * 1024).asJsonObject.entrySet()
            .associate { (id, value) ->
                require(id.matches(Regex("mcp\\.[a-f0-9]{64}")) && value.asString.matches(Regex("[a-f0-9]{64}")))
                id to value.asString
            }

    /** 校验自定义策略名称。 */
    fun validName(name: String): Boolean =
        name.isNotBlank() && name.length <= AgentPolicy.MAX_NAME_LENGTH

    /** 校验工具覆盖、成本限额和水位。 */
    fun validate(policy: AgentPolicy) {
        toolOverrides(policy.toolOverridesJson)
        mcpGrants(policy)
        validateLimits(policy)
    }

    /** 校验运行限额草稿应用后的有效范围。 */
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
