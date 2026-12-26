package me.kafuuneko.rpclient.libs.regex

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.Strictness

/** 只接受正整数 JSON，不允许宽松转换产生意外授权。 */
object RegexGroupIds {
    private val mJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    /**
     * 损坏的选择返回 null，便于设置页提示并让调用方跳过整个数组。
     *
     * @param json 宿主保存的组主键数组。
     * @return 按选择顺序解析的组主键，数组损坏时返回 null。
     */
    fun parse(json: String): List<Long>? = runCatching {
        mJson.fromJson(json, JsonArray::class.java).map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isNumber)
            it.asString.toLong().also { id -> require(id > 0) }
        }.distinct()
    }.getOrNull()

    /**
     * 写入前保留首次出现的顺序。
     *
     * @param ids 按执行顺序排列的组主键。
     * @return 去重后的 JSON 数组文本。
     * @throws IllegalArgumentException 列表中存在非正主键。
     */
    fun encode(ids: List<Long>): String {
        require(ids.all { it > 0 })
        return ids.distinct().joinToString(",", "[", "]")
    }
}

/** 设置页只传入目标类型和本地主键。 */
enum class RegexOwnerType { Character, Preset, Chat, Group, Story }

data class RegexDestination(val type: RegexOwnerType, val id: Long)

/** 同一个共享组可以同时由多个来源引入。 */
data class RegexSource(val scope: RegexScriptScope, val ownerId: Long)

data class RegexGroupInfo(
    val id: Long,
    val name: String,
    val revision: Long,
    val size: Int,
    val characters: Int = 0,
    val presets: Int = 0,
    val selections: Int = 0
) {
    val references: Int get() = characters + presets + selections
}

data class RegexBinding(val id: Long, val name: String, val groupId: Long?, val authorized: Boolean)

data class RegexSettings(
    val target: RegexDestination,
    val ids: List<Long>,
    val enabled: Boolean,
    val revision: Long,
    val characters: List<RegexBinding>,
    val preset: RegexBinding?,
    val damaged: Boolean = false,
    val ownerName: String = "",
) {
    /** 各宿主可能自动启用的普通组，未授权角色仍显示绑定但不参与去重。 */
    val automaticGroupIds: Set<Long>
        get() = buildSet {
            preset?.groupId?.let(::add)
            characters.forEach { actor ->
                if (actor.authorized) actor.groupId?.let(::add)
            }
        }
}

/** 宿主设置页展示用的轻量正则配置摘要。 */
data class RegexHostSummary(
    /** 角色或预设已绑定的正则组名称；未绑定或会话类目标为空。 */
    val boundGroupName: String? = null,
    /** 绑定组内的规则数量。 */
    val boundGroupSize: Int = 0,
    /** 角色是否已获执行授权，或故事正则总开关是否开启。 */
    val enabled: Boolean = true,
    /** 会话类目标当前生效的自动来源组数（不含空的全局组）。 */
    val autoGroupCount: Int = 0,
    /** 会话类目标手动启用的附加组数。 */
    val manualGroupCount: Int = 0,
)

/** 分离候选组的批量读取与实际选择，历史页与故事激活不重复访问数据库。 */
data class RegexSnapshot(
    val preset: RegexBinding? = null,
    val characters: Map<Long, RegexBinding> = emptyMap(),
    val manual: List<Long> = emptyList(),
    val names: Map<Long, String> = emptyMap(),
    val entries: Map<Long, List<RegexScript>> = emptyMap(),
) {
    /**
     * 群聊每次只接受一个角色 ID，未知作者自然回落到公共链。
     *
     * @param id 发言角色主键，用户或无特定作者时传空。
     * @return 当前发言者可执行的有序脚本链。
     */
    fun forSpeaker(id: Long?): List<ScopedRegexScript> = resolve(listOfNotNull(id))

    /**
     * 过滤未授权来源后再去重，手动授权与角色授权相互独立。
     *
     * @param activeIds 本次参与正则解析的角色主键。
     * @return 按来源顺序去重并保留授权信息的脚本链。
     */
    fun resolve(activeIds: List<Long>): List<ScopedRegexScript> {
        val sources = linkedMapOf<Long, MutableList<RegexSource>>()
        fun add(group: Long?, scope: RegexScriptScope, id: Long) {
            if (group == null) return
            if (scope != RegexScriptScope.Global && (group <= 0 || group !in names)) return
            sources.getOrPut(group) { mutableListOf() }.add(RegexSource(scope, id))
        }
        add(0, RegexScriptScope.Global, 0)
        preset?.let { add(it.groupId, RegexScriptScope.Preset, it.id) }
        activeIds.distinct().mapNotNull(characters::get).filter { it.authorized }.forEach {
            add(it.groupId, RegexScriptScope.Character, it.id)
        }
        manual.distinct().forEach { add(it, RegexScriptScope.Manual, it) }

        // 同组的全部有效来源保留给检查点和测试器，执行顺序以首次出现为准。
        return sources.flatMap { (group, owners) ->
            val (scope, id) = owners.first()
            entries[group].orEmpty().mapIndexed { index, script ->
                ScopedRegexScript(
                    script,
                    scope,
                    id.toString(),
                    names[group].orEmpty(),
                    index,
                    group,
                    owners.toList()
                )
            }
        }
    }
}
