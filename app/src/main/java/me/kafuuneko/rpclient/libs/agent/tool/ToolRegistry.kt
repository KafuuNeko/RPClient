package me.kafuuneko.rpclient.libs.agent.tool

import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import com.google.gson.JsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kafuuneko.rpclient.libs.agent.model.AgentJson

/** 单个定义的冻结投影；指纹同时绑定版本、执行性质及参数约束。 */
class RegisteredAgentTool internal constructor(
    val definition: AgentToolDefinition,
    val snapshotJson: String,
    val digest: String,
    internal val handler: AgentTool,
    internal val search: WebSearchPlan? = null,
)

/**
 * 通过依赖注入集合建立稳定工具目录。
 * - 拒绝重复 ID 和非法 Schema，外部工具重名时用稳定别名保留双方。
 * - 对定义中的可变集合深拷贝，防止注册后修改参数契约。
 */
class ToolRegistry(
    private val mBase: List<AgentTool> = emptyList(),
    private val mSource: (suspend () -> List<AgentTool>)? = null,
    private val mConfigurationVersion: (() -> Long)? = null,
) {
    private val mMutex = Mutex()
    private var mPublishedVersion: Long? = null

    @Volatile
    private var mTools: List<RegisteredAgentTool> = register(mBase)

    /** 配置版本变化时发布新的工具目录。 */
    suspend fun refresh() {
        val source = mSource ?: return
        mMutex.withLock {
            val version = mConfigurationVersion?.invoke()
            if (version != null && version == mPublishedVersion) return@withLock
            // 先完整编译，再原子发布；ID 或模型函数名冲突不会静默替换已授权工具。
            mTools = register(mBase + source())
            mPublishedVersion = version
        }
    }

    /** 整库替换时丢弃动态工具，下次刷新重新读取配置。 */
    suspend fun clear() = mMutex.withLock {
        mPublishedVersion = null
        mTools = register(mBase)
    }

    private fun register(tools: List<AgentTool>): List<RegisteredAgentTool> {
        // 同名外部契约同时使用稳定别名，不让注册顺序决定哪种来源可见。
        val counts = tools.groupingBy { it.definition.name }.eachCount()
        val used = counts.keys.toMutableSet()
        val aliases = tools.map { it.definition }
            .filter { it.external && counts.getValue(it.name) > 1 }
            .sortedBy { it.toolId }
            .associate { definition ->
                val stem =
                    definition.name.take(48) + "_" + AgentJson.digest(definition.toolId).take(10)
                val name = generateSequence(0) { it + 1 }
                    .map { if (it == 0) stem else "${stem}_$it" }.first(used::add)
                definition.toolId to name
            }
        // 别名只影响模型契约，处理器、授权及回放都保留原始稳定身份。
        val registered = tools.map { tool ->
            val definition = tool.definition.copy(
                name = aliases[tool.definition.toolId] ?: tool.definition.name,
                parameters = freeze(tool.definition.parameters)
            )
            val json = snapshot(definition)
            RegisteredAgentTool(definition, json, AgentJson.digest(json), tool)
        }
        require(registered.map { it.definition.toolId }
            .distinct().size == registered.size) { "Duplicate tool id" }
        require(registered.map { it.definition.name }
            .distinct().size == registered.size) { "Duplicate tool function name" }
        return registered
    }

    companion object {
        /** 保存配置与注册共用完整快照边界，防止合法草稿在补入运行字段后使目录失效。 */
        internal fun snapshot(definition: AgentToolDefinition): String {
            // 参数树在编码快照时统一校验。
            require(definition.toolId.matches(Regex("^[a-zA-Z0-9_.-]{1,128}$"))) { "Invalid tool id" }
            require(definition.name.matches(Regex("^[a-zA-Z_][a-zA-Z0-9_-]{0,63}$"))) { "Invalid tool function name" }
            require(definition.contractVersion > 0 && definition.parameters.type == ToolSchema.Type.Object) { "Invalid tool contract" }
            require(!definition.parallelSafe || definition.effect == ToolEffect.ReadOnly) { "Only deterministic reads can run in parallel" }
            require(!definition.writesMemory || definition.effect == ToolEffect.LocalWrite) { "Memory writes must be local" }
            // 完整投影参与大小检查，参数树、说明和配置指纹不能分别规避总预算。
            val snapshot = JsonObject().apply {
                addProperty("toolId", definition.toolId)
                addProperty("name", definition.name)
                addProperty("version", definition.contractVersion)
                addProperty("description", definition.description)
                addProperty("effect", definition.effect.name)
                addProperty("parallelSafe", definition.parallelSafe)
                addProperty("writesMemory", definition.writesMemory)
                if (definition.external) addProperty("external", true)
                if (definition.configurationDigest.isNotEmpty()) addProperty(
                    "configurationDigest",
                    definition.configurationDigest
                )
                add("parameters", ToolSchemaCodec.encode(definition.parameters))
            }
            val json = AgentJson.canonical(snapshot)
            require(json.toByteArray(Charsets.UTF_8).size <= ToolSchemaValidator.MAX_ARGUMENT_BYTES) { "Tool definition is too large" }
            return json
        }
    }

    /**
     * 根据客户端稳定 ID 查找已发布工具；动态目录来源需先经 [refresh] 发布。
     *
     * @param toolId 工具的稳定标识，不依赖展示名称。
     * @param digest 用于核对契约版本的摘要。
     * @return 匹配的工具注册项，不存在时为空。
     */
    fun find(toolId: String, digest: String? = null): RegisteredAgentTool? =
        mTools.firstOrNull { it.definition.toolId == toolId && (digest == null || it.digest == digest) }

    /**
     * 保持注册顺序并按会话白名单选择，用于冻结模型请求前缀。
     *
     * @param enabledIds 当前选中的工具标识集合。
     * @return 当前策略下可供模型选择的工具。
     */
    fun available(enabledIds: Set<String>): List<RegisteredAgentTool> =
        available { it.toolId in enabledIds }

    /** 按调用方权限选出工具，保留注册顺序。 */
    internal fun available(accept: (AgentToolDefinition) -> Boolean): List<RegisteredAgentTool> =
        mTools.filter { accept(it.definition) }

    private fun freeze(schema: ToolSchema): ToolSchema = schema.copy(
        properties = schema.properties.mapValues { freeze(it.value) },
        required = schema.required.toSet(),
        items = schema.items?.let(::freeze),
        enumValues = schema.enumValues?.map { it.deepCopy() },
    )
}
