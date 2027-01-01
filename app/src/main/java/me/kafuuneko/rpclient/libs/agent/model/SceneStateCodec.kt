package me.kafuuneko.rpclient.libs.agent.model

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** 用户主动选择的剧情历史操作，恢复目标只在当前会话中解析。 */
sealed interface SceneHistoryAction {
    data object Undo : SceneHistoryAction
    data object Redo : SceneHistoryAction
    data class Restore(val revision: Long) : SceneHistoryAction
}

/** 单项剧情变更；value 为 null 表示删除键，JSON null 不作为剧情值保存。 */
data class SceneStateChange(val path: List<String>, val value: JsonElement?)

/**
 * 半结构化剧情状态的统一格式边界。
 * - 固定地点、时间、属性、物品和目标域，自定义数据限定为轻量分组与类型化值。
 * - 修改按路径应用，禁止替换整个根对象；版本锁由仓库处理。
 * - 显式 JSON 编码无需 Gson 反射及额外 R8 规则。
 */
object SceneStateCodec {
    private val mDomains = setOf(
        "location",
        "time",
        "presentCharacters",
        "relationships",
        "attributes",
        "inventory",
        "goals",
        "custom",
    )

    internal val domainNames = mDomains.joinToString()
    private val mItemFields = setOf("name", "quantity", "notes", "owner", "equipped")
    private val mGoalFields = setOf("title", "status", "notes")

    /** 路径只用于内部定位变更，错误正文不得回显自定义键名或参数值。 */
    private class InvalidField(val path: List<String>, val rule: String) :
        IllegalArgumentException(rule)

    /** 备份恢复与增量写入共用同一套完整快照校验。 */
    fun normalize(raw: String): String = AgentJson.canonical(validatedState(raw))

    private fun validatedState(raw: String): JsonObject {
        val value = AgentJson.parse(raw).asJsonObject
        require(value.keySet().all { it in mDomains }) { "Unknown scene state domain" }
        // 只在最终快照上约束必填字段，同一批可以分步补齐物品或任务。
        value.entrySet().forEach { (domain, field) ->
            val path = listOf(domain)
            when (domain) {
                "location", "time" -> string(field, 500, path)
                "presentCharacters" -> {
                    if (!field.isJsonArray || field.asJsonArray.size() > 100) {
                        throw InvalidField(path, "Use an array of up to 100 names.")
                    }
                    field.asJsonArray.forEach { string(it, 100, path) }
                }

                "attributes", "relationships" -> groups(field, 1, path)
                "custom" -> groups(field, 3, path)
                "inventory" -> records(field, mItemFields, "name", path)
                "goals" -> records(field, mGoalFields, "title", path)
            }
        }
        return value
    }

    /**
     * 在快照副本上应用增量，任一字段非法时整批失败。
     *
     * @param raw 变更前的剧情状态 JSON。
     * @param changes 按顺序应用的剧情状态变更。
     * @return 应用变更并通过校验的剧情状态 JSON。
     */
    fun apply(raw: String, changes: List<SceneStateChange>): String {
        require(changes.size in 1..100) { "Invalid scene change count" }
        val value = validatedState(raw)
        changes.forEachIndexed { index, change ->
            applyChange(value, index, change)
        }
        // 以最终违规字段反查最后一次相关修改，避免把同一域内其他记录误报为错误。
        return try {
            normalize(value.toString())
        } catch (error: InvalidField) {
            val index = changes.indexOfLast { change ->
                val length = minOf(change.path.size, error.path.size)
                change.path.take(length) == error.path.take(length)
            }
            // 新建记录时漏掉必填字段，定位到引入该记录的变更。
            val source = if (index >= 0) index else changes.indexOfFirst {
                it.path.take(2) == error.path.take(2)
            }
            if (source < 0) throw error
            invalidChange(source, "", "${error.path.first()}: ${error.rule}")
        }
    }

    /** 固定字段和层数在查找父对象前校验，防止错误删除路径被当作无变化。 */
    private fun validatePath(index: Int, path: List<String>) {
        // 首段必须精确匹配，不能将未识别的字段静默改写到其他域。
        if (path.size !in 1..5) invalidChange(index, ".path", "Use 1 to 5 keys.")
        if (path.first() !in mDomains) {
            invalidChange(
                index,
                ".path[0]",
                "Unknown root. Use time for in-story time. Allowed: $domainNames."
            )
        }
        val badKey = path.indexOfFirst { !validKey(it) }
        if (badKey >= 0) invalidChange(
            index,
            ".path[$badKey]",
            "Use a nonblank key of up to 100 characters without control characters."
        )

        // 物品和任务的标识由模型指定，只有记录内的字段名受限。
        val domain = path.first()
        val maxKeys = when (domain) {
            "location", "time", "presentCharacters" -> 1
            "custom" -> 5
            else -> 3
        }
        if (path.size > maxKeys) {
            invalidChange(
                index,
                ".path[$maxKeys]",
                "$domain allows at most $maxKeys path elements."
            )
        }
        if (path.size < 3) return
        val fields = when (domain) {
            "inventory" -> mItemFields
            "goals" -> mGoalFields
            else -> return
        }
        if (path[2] !in fields) {
            invalidChange(index, ".path[2]", "$domain fields: ${fields.joinToString()}.")
        }
    }

    private fun applyChange(state: JsonObject, index: Int, change: SceneStateChange) {
        val path = change.path
        validatePath(index, path)
        // 删除不存在的路径时不创建空组，也不把已有标量隐式转成对象。
        var parent = state
        for (position in 0 until path.lastIndex) {
            val key = path[position]
            if (!parent.has(key) && change.value == null) return
            if (!parent.has(key)) parent.add(key, JsonObject())
            if (!parent[key].isJsonObject) {
                invalidChange(
                    index,
                    ".path[$position]",
                    "Cannot nest a key under a scalar or array. Replace the whole value."
                )
            }
            parent = parent.getAsJsonObject(key)
        }
        if (change.value == null) parent.remove(path.last())
        else parent.add(path.last(), change.value.deepCopy())
    }

    /** 索引对应原始 changes 数组，不泄露模型提交的未知字段或正文。 */
    internal fun invalidChange(index: Int, suffix: String, reason: String): Nothing {
        throw ToolPreparationException(
            ToolErrorCode.INVALID_SCENE_CHANGE,
            "changes[$index]$suffix: $reason Keep other valid changes and resend the full batch."
        )
    }

    private fun records(
        value: JsonElement,
        allowed: Set<String>,
        title: String,
        path: List<String>
    ) {
        if (!value.isJsonObject || value.asJsonObject.size() > 100) {
            throw InvalidField(path, "Use an object with up to 100 keyed records.")
        }
        // 不回显动态记录名，仅提示契约中允许的字段。
        value.asJsonObject.entrySet().forEach { (key, item) ->
            val recordPath = path + key
            if (!validKey(key) || !item.isJsonObject) {
                throw InvalidField(recordPath, "Use a valid key and an object containing $title.")
            }
            val record = item.asJsonObject
            val unknown = record.keySet().firstOrNull { it !in allowed }
            if (unknown != null) throw InvalidField(
                recordPath + unknown,
                "Allowed fields: ${allowed.joinToString()}."
            )
            if (!record.has(title)) throw InvalidField(
                recordPath + title,
                "Missing required string $title."
            )
            // 同一条记录可包含多项更新，定位到具体字段后再查原变更下标。
            record.entrySet().forEach { (name, field) ->
                val fieldPath = recordPath + name
                when (name) {
                    "quantity" -> if (!field.isJsonPrimitive || !field.asJsonPrimitive.isNumber || field.asBigDecimal.signum() < 0) {
                        throw InvalidField(fieldPath, "quantity must be a nonnegative number.")
                    }

                    "equipped" -> if (!field.isJsonPrimitive || !field.asJsonPrimitive.isBoolean) {
                        throw InvalidField(fieldPath, "equipped must be a boolean.")
                    }

                    else -> string(field, 500, fieldPath, name)
                }
            }
        }
    }

    private fun groups(value: JsonElement, depth: Int, path: List<String>) {
        if (!value.isJsonObject || value.asJsonObject.size() > 100) {
            throw InvalidField(path, "Use an object with up to 100 fields per group.")
        }
        value.asJsonObject.entrySet().forEach { (key, child) ->
            val childPath = path + key
            if (!validKey(key)) throw InvalidField(
                childPath,
                "Use a nonblank key of up to 100 characters without control characters."
            )
            if (child.isJsonObject) {
                if (depth == 0) throw InvalidField(
                    childPath,
                    "Too many nested objects. Flatten this group."
                )
                groups(child, depth - 1, childPath)
            } else scalar(child, childPath)
        }
    }

    private fun scalar(value: JsonElement, path: List<String>) {
        when {
            value.isJsonArray -> {
                if (value.asJsonArray.size() > 20) throw InvalidField(path, "Use up to 20 tags.")
                value.asJsonArray.forEach { string(it, 80, path) }
            }

            value.isJsonPrimitive && value.asJsonPrimitive.isString -> string(value, 500, path)
            value.isJsonPrimitive && value.asJsonPrimitive.isNumber -> value.asBigDecimal
            value.isJsonPrimitive && value.asJsonPrimitive.isBoolean -> Unit
            else -> throw InvalidField(path, "Use a string, number, boolean or short string array.")
        }
    }

    private fun string(
        value: JsonElement,
        maxLength: Int,
        path: List<String>,
        field: String = "Value"
    ) {
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString || value.asString.length > maxLength) {
            throw InvalidField(path, "$field must be a string of up to $maxLength characters.")
        }
    }

    private fun validKey(value: String) =
        value.isNotBlank() && value.length <= 100 && value.none { it.isISOControl() }
}
