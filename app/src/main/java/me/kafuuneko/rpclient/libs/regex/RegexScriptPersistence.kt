package me.kafuuneko.rpclient.libs.regex

import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.RegexGroup
import com.google.gson.Gson
import com.google.gson.JsonParser
import me.kafuuneko.rpclient.libs.room.dao.RegexScriptDao
import me.kafuuneko.rpclient.libs.room.entity.RegexScriptEntity
import java.util.UUID

/** 将兼容外部格式的领域模型映射为 Room 实体。 */
internal fun RegexScript.toEntity(
    groupId: Long,
    sortOrder: Int,
    gson: Gson,
): RegexScriptEntity {
    return RegexScriptEntity(
        rowId = rowId,
        groupId = groupId,
        scriptId = id,
        sortOrder = sortOrder,
        scriptName = scriptName,
        findRegex = findRegex,
        replaceString = replaceString,
        trimStringsJson = gson.toJson(trimStrings),
        placementJson = gson.toJson(placement),
        disabled = disabled,
        markdownOnly = markdownOnly,
        promptOnly = promptOnly,
        runOnEdit = runOnEdit,
        substituteRegex = substituteRegex,
        minDepth = minDepth,
        maxDepth = maxDepth,
        rawJson = rawJson,
    )
}

/** 将 Room 实体恢复为 Regex 执行和导出使用的领域模型。 */
internal fun RegexScriptEntity.toDomain(): RegexScript {
    return RegexScript(
        id = scriptId,
        rowId = rowId,
        scriptName = scriptName,
        findRegex = findRegex,
        replaceString = replaceString,
        trimStrings = trimStringsJson.parseStringList(),
        placement = placementJson.parseIntList(),
        disabled = disabled,
        markdownOnly = markdownOnly,
        promptOnly = promptOnly,
        runOnEdit = runOnEdit,
        substituteRegex = substituteRegex,
        minDepth = minDepth,
        maxDepth = maxDepth,
        rawJson = rawJson,
    )
}

/**
 * 修复同一持久化目标中的空白或重复外部 ID。
 *
 * 只用于新增条目，旧条目依靠本地行号区分。
 */
internal fun List<RegexScript>.normalizeRegexScriptIds(
    reservedIds: MutableSet<String> = mutableSetOf(),
    createId: () -> String = { UUID.randomUUID().toString() },
): List<RegexScript> {
    return map { script ->
        if (script.id.isBlank() || !reservedIds.add(script.id)) {
            var generated = createId()
            while (generated.isBlank() || !reservedIds.add(generated)) {
                generated = createId()
            }
            script.copy(id = generated)
        } else {
            script
        }
    }
}

private fun String.parseStringList(): List<String> {
    return runCatching {
        JsonParser.parseString(this).asJsonArray.mapNotNull { element ->
            element.takeIf { element -> !element.isJsonNull }?.asString
        }
    }.getOrDefault(emptyList())
}

private fun String.parseIntList(): List<Int> {
    return runCatching {
        JsonParser.parseString(this).asJsonArray.mapNotNull { element ->
            runCatching { element.takeIf { element -> !element.isJsonNull }?.asInt }.getOrNull()
        }
    }.getOrDefault(emptyList())
}

/** 调用者持有事务。新组总是追加到管理列表末尾。 */
internal suspend fun RegexScriptDao.createGroup(
    name: String,
    scripts: List<RegexScript>,
    gson: Gson
): Long {
    require(name.isNotBlank())
    val id = insertGroup(
        RegexGroup(
            name = name.trim(),
            sortOrder = (groups().lastOrNull()?.sortOrder ?: -1) + 1
        )
    )
    insertScripts(scripts.normalizeRegexScriptIds().mapIndexed { index, script ->
        script.copy(rowId = 0).toEntity(id, index, gson)
    })
    return id
}

/** 复制只改变本地主键，保留排序、原始 JSON 和外部 ID。 */
internal suspend fun RegexScriptDao.cloneGroup(sourceId: Long, name: String): Long {
    if (group(sourceId) == null) throw RegexConflictException()
    val id = insertGroup(
        RegexGroup(
            name = name.trim().ifEmpty { "#$sourceId" },
            sortOrder = (groups().lastOrNull()?.sortOrder ?: -1) + 1
        )
    )
    insertScripts(entries(listOf(sourceId)).map { it.copy(rowId = 0, groupId = id) })
    return id
}

/**
 * 在提交消息的事务内复核快照使用的绑定。编辑条目和切换活动预设留到下轮，
 * 删除组、解绑或撤销角色授权则不允许继续提交已过期的结果。
 */
internal suspend fun AppDatabase.hasRegexAccess(scripts: List<ScopedRegexScript>): Boolean {
    val dao = getRegexScriptDao()
    // 全局组没有外部绑定，普通组按本地主键一次校验存续状态。
    val groups = scripts.distinctBy { it.groupId }.filter { it.groupId > 0 }
    if (groups.isEmpty()) return true
    if (dao.groups(groups.map { it.groupId }).size != groups.size) return false
    // 同一组可能来自多个授权来源，去重后仍须逐个复核绑定。
    for (group in groups) {
        for (source in group.sources) {
            val id = source.ownerId
            when (source.scope) {
                RegexScriptScope.Character -> if (!dao.isCharacterAuthorized(id) ||
                    dao.characters(listOf(id)).singleOrNull()?.regexGroupId != group.groupId
                ) return false

                RegexScriptScope.Preset -> if (getPromptPresetDao().getPreset(id)?.regexGroupId != group.groupId) return false
                else -> Unit
            }
        }
    }
    return true
}
