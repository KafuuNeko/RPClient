package me.kafuuneko.rpclient.libs.agent.tool.catalog

import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec

/**
 * 只读注册目录，排序和冲突检查不依赖 Koin 集合迭代顺序。
 * - 规格同时供策略、编辑器、备份校验和运行工厂使用。
 * - 创建工具时才传入业务服务，校验配置无需实例化工具。
 */
class ToolCatalog(registrations: List<ToolRegistration>) {
    val registrations =
        registrations.sortedWith(compareBy({ it.order }, { it.specification.toolId }))
    val reservedNames: Set<String> =
        this.registrations.map { it.specification.toolId }.filterNot { it == ToolDiscovery.ID }
            .toSet()
    val defaultToolIds: Set<String> =
        this.registrations.filter { it.specification.defaultEnabled }
            .mapTo(linkedSetOf()) { it.specification.toolId }

    init {
        require(this.registrations.distinctBy { it.specification.toolId }.size == this.registrations.size) { "Duplicate tool registration" }
        this.registrations.forEach { ToolRegistry.snapshot(it.specification.definition()) }
    }

    /**
     * 按稳定标识查找已注册的工具规格。
     *
     * @param id 目标工具的稳定标识。
     * @return 指定稳定 ID 的元数据；未知工具不按名称猜测身份。
     */
    fun find(id: String): ToolRegistration? =
        registrations.firstOrNull { it.specification.toolId == id }

    /**
     * 合并允许覆写的字段并校验工具执行配置。
     *
     * @param id 目标工具的稳定标识。
     * @param raw 待解析的原始配置文本。
     * @return 经规格校验的冻结执行配置，展示名不进入执行指纹。
     */
    fun resolve(id: String, raw: String?): EffectiveToolConfig {
        val specification = find(id)?.specification
            ?: throw ToolConfigValidationException(
                ToolErrorCode.INVALID_OVERRIDE,
                "Unknown built-in tool"
            )
        return BuiltinToolOverrideCodec.resolve(specification, raw)
    }

    /**
     * 按已验证配置构造工具，避免复用上次调用的运行状态。
     *
     * @param overrides 按工具标识保存的稀疏覆写。
     * @param services 创建工具所需的领域服务。
     * @return 按稳定顺序构造的配置版本工具集合。
     */
    fun create(overrides: Map<String, String>, services: ToolServices): List<AgentTool> =
        registrations.map { registration ->
            val id = registration.specification.toolId
            registration.factory.create(resolve(id, overrides[id]), services)
        }
}
