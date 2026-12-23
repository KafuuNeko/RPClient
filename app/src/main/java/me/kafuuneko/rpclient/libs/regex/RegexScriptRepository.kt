package me.kafuuneko.rpclient.libs.regex

import me.kafuuneko.rpclient.libs.room.dao.RegexSelectionRow
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.RegexCharacterAuthorization

/**
 * Regex 脚本和角色授权的统一 Room 仓库。
 *
 * - 在事务内解析普通组绑定、角色授权与手选顺序。
 * 旧数据由 Application 初始化阶段统一迁移，此处不再回退读取 Kotpref 或角色扩展 JSON。
 */
class RegexScriptRepository(
    private val mContext: Context,
    private val mGson: Gson,
    private val mAppDatabase: AppDatabase,
    private val mCodec: RegexScriptCodec
) {
    private val mRegexDao = mAppDatabase.getRegexScriptDao()

    /** 目标消失时绝不改写全局。仅显式向未绑定的角色或预设新增条目时创建组。 */
    private suspend fun groupId(target: RegexScriptTarget, create: Boolean = false): Long? {
        val actor = target.characterId?.let { mAppDatabase.getCharacterDao().getCharacterById(it) }
        val preset = target.presetId?.let { mAppDatabase.getPromptPresetDao().getPreset(it) }
        return when (target.scope) {
            RegexScriptScope.Global -> 0L
            RegexScriptScope.Manual -> mRegexDao.group(requireNotNull(target.groupId))?.id
            RegexScriptScope.Preset -> preset?.let {
                it.regexGroupId ?: if (create) {
                    val id =
                        mRegexDao.createGroup(it.name.ifBlank { "#" + it.id }, emptyList(), mGson)
                    mRegexDao.bindPreset(it.id, id, delta = 1)
                    id
                } else null
            }

            RegexScriptScope.Character -> actor?.let {
                it.regexGroupId ?: if (create) {
                    val id =
                        mRegexDao.createGroup(it.name.ifBlank { "#" + it.id }, emptyList(), mGson)
                    mRegexDao.revokeCharacterAuthorization(it.id)
                    mRegexDao.bindCharacter(it.id, id)
                    id
                } else null
            }
        }
    }

    /** 读取组内有序条目。 */
    suspend fun getScripts(target: RegexScriptTarget): List<RegexScript> =
        mAppDatabase.withTransaction {
            groupId(target)?.let { read(it) }.orEmpty()
        }

    private suspend fun read(id: Long) = mRegexDao.entries(listOf(id)).map { it.toDomain() }

    /** 用本地行号保留已有条目身份。外部 ID 只对本次新增的条目做冲突修复。 */
    suspend fun updateScripts(
        target: RegexScriptTarget, expected: List<RegexScript>? = null,
        transform: (List<RegexScript>) -> List<RegexScript>
    ): List<RegexScript> = mAppDatabase.withTransaction {
        val id = groupId(target, create = true) ?: run {
            check(expected == null && target.groupId == null)
            return@withTransaction emptyList()
        }
        val old = read(id)
        check(expected == null || expected == old)
        val next = transform(old)
        if (next == old) return@withTransaction old

        // 保留旧行号；不接受跨组传入的行号。Room 事务串行化读改写。
        val keys = old.mapTo(mutableSetOf()) { it.rowId }
        val reserved = next.filter { it.rowId != 0L }.mapTo(mutableSetOf()) { it.id }
        val rows = next.mapIndexed { index, script ->
            val value = if (script.rowId == 0L) {
                listOf(script).normalizeRegexScriptIds(reserved).single()
            } else {
                check(keys.remove(script.rowId))
                script
            }
            value.toEntity(id, index, mGson)
        }
        mRegexDao.clear(id)
        mRegexDao.insertScripts(rows)
        mRegexDao.touch(id)
        read(id)
    }

    /** 在一个事务内跨组复制或移动有序条目，目标改变时撤销整个操作。 */
    suspend fun transfer(
        source: RegexScriptTarget, destination: RegexScriptTarget,
        expected: List<RegexScript>, selected: Set<Long>, move: Boolean
    ) = mAppDatabase.withTransaction {
        check(groupId(source) != groupId(destination) && groupId(destination) != null)
        check(getScripts(source) == expected)
        val copies = expected.filter { it.rowId in selected }.map { it.copy(rowId = 0) }
        check(copies.size == selected.size)
        updateScripts(destination) { it + copies }
        if (move) updateScripts(
            source,
            expected
        ) { list -> list.filterNot { it.rowId in selected } }
    }

    /** 按当前角色独立保存执行授权。 */
    suspend fun setCharacterAuthorized(characterId: Long, authorized: Boolean) =
        mAppDatabase.withTransaction {
            if (authorized) {
                check(
                    mAppDatabase.getCharacterDao()
                        .getCharacterById(characterId)?.regexGroupId != null
                )
                mRegexDao.authorizeCharacter(RegexCharacterAuthorization(characterId))
            } else mRegexDao.revokeCharacterAuthorization(characterId)
            mRegexDao.touchStories(characterId)
        }

    /** 查询角色卡授权。 */
    suspend fun isCharacterAuthorized(characterId: Long) =
        mRegexDao.isCharacterAuthorized(characterId)

    /** 独立组导入和手动创建共用事务。 */
    suspend fun create(name: String, scripts: List<RegexScript> = emptyList()): Long =
        mAppDatabase.withTransaction {
            require(name.isNotBlank())
            mRegexDao.createGroup(name, scripts, mGson)
        }

    /** 复制不携带任何授权或引用。 */
    suspend fun duplicate(id: Long, name: String): Long = mAppDatabase.withTransaction {
        require(name.isNotBlank())
        mRegexDao.cloneGroup(id, name)
    }

    /** 分页读取附加组，避免加载完整聊天记录或依赖 SQLite JSON 扩展。 */
    private suspend fun visitSelections(visit: suspend (List<Long>, suspend (String) -> Unit) -> Unit) {
        suspend fun scan(
            read: suspend (Long) -> List<RegexSelectionRow>,
            write: suspend (Long, String) -> Int
        ) {
            var after = Long.MIN_VALUE
            while (true) {
                val rows = read(after)
                if (rows.isEmpty()) return
                for (row in rows) {
                    val ids = RegexGroupIds.parse(row.enabledRegexGroupIds) ?: continue
                    visit(ids) { check(write(row.id, it) == 1) }
                }
                after = rows.last().id
            }
        }
        scan(mRegexDao::readChatIds, mRegexDao::writeChatIds)
        scan(mRegexDao::readGroupIds, mRegexDao::writeGroupIds)
        scan(mRegexDao::readStoryIds, mRegexDao::writeStoryIds)
    }

    /** 导出前只查询选中角色所携带的组，不加载聊天引用。 */
    suspend fun exportGroups(characterIds: List<Long>): List<RegexGroupInfo> =
        mAppDatabase.withTransaction {
            val ids = characterIds.chunked(500).flatMap { mRegexDao.characters(it) }
                .mapNotNull { it.regexGroupId }.distinct()
            if (ids.isEmpty()) return@withTransaction emptyList()
            val sizes = mRegexDao.sizes().associate { it.groupId to it.size }
            ids.chunked(500).flatMap { mRegexDao.groups(it) }.map {
                RegexGroupInfo(it.id, it.name, it.revision, sizes[it.id] ?: 0)
            }
        }

    /** 管理页一次汇总所有组及引用数量。 */
    suspend fun catalog(): List<RegexGroupInfo> = mAppDatabase.withTransaction {
        val counts = mRegexDao.sizes().associate { it.groupId to it.size }
        val characters = mRegexDao.boundCharacters().groupingBy { it.regexGroupId }.eachCount()
        val presets = mRegexDao.boundPresets().groupingBy { it.regexGroupId }.eachCount()
        val selections = mutableMapOf<Long, Int>()
        visitSelections { ids, _ ->
            ids.forEach { id -> selections[id] = selections.getOrDefault(id, 0) + 1 }
        }
        listOf(RegexGroupInfo(0, "", 0, counts[0L] ?: 0)) + mRegexDao.groups().map {
            RegexGroupInfo(
                it.id, it.name, it.revision, counts[it.id] ?: 0,
                characters[it.id] ?: 0, presets[it.id] ?: 0, selections[it.id] ?: 0
            )
        }
    }

    /** 重命名时拒绝旧窗口覆盖新名称。 */
    suspend fun rename(info: RegexGroupInfo, name: String) = mAppDatabase.withTransaction {
        val row = requireNotNull(mRegexDao.group(info.id))
        check(row.revision == info.revision && name.isNotBlank())
        mRegexDao.updateGroup(row.copy(name = name.trim(), revision = row.revision + 1))
    }

    /** 管理页调整顺序不影响会话的运行顺序。 */
    suspend fun reorder(ids: List<Long>) = mAppDatabase.withTransaction {
        val groups = mRegexDao.groups().associateBy { it.id }
        require(ids.size == groups.size && ids.toSet() == groups.keys)
        ids.forEachIndexed { index, id ->
            val row = groups.getValue(id)
            if (row.sortOrder != index) mRegexDao.updateGroup(row.copy(sortOrder = index))
        }
    }

    /** 外键只负责解除指针，删除前同步修复授权、附加列表与乐观锁。 */
    suspend fun delete(info: RegexGroupInfo) = mAppDatabase.withTransaction {
        val id = info.id
        check(id > 0 && catalog().firstOrNull { it.id == id } == info)
        mRegexDao.boundCharacters().filter { it.regexGroupId == id }
            .forEach { mRegexDao.touchStories(it.id) }
        mRegexDao.revokeGroup(id)
        mRegexDao.touchPresets(id)
        visitSelections { ids, write -> if (id in ids) write(RegexGroupIds.encode(ids - id)) }
        mRegexDao.clear(id)
        mRegexDao.deleteGroup(id)
    }

    /** 读取真实绑定和手选列表，调用方只在确认时提交草稿。 */
    suspend fun settings(
        target: RegexDestination,
        presetId: Long? = AppModel.activePromptPresetId
    ): RegexSettings =
        mAppDatabase.withTransaction {
            var json = "[]"
            var revision = 0L
            var enabled = true
            var ownerName = ""
            val id = target.id
            // 群聊和故事此处只加载候选，实际事件还需要筛选。
            val actors = when (target.type) {
                RegexOwnerType.Character -> listOf(id)
                RegexOwnerType.Preset -> emptyList()
                RegexOwnerType.Chat -> {
                    val row = requireNotNull(mAppDatabase.getChatSessionDao().getSessionById(id))
                    json = row.enabledRegexGroupIds
                    ownerName = row.title
                    listOf(row.characterId)
                }

                RegexOwnerType.Group -> {
                    val row = requireNotNull(
                        mAppDatabase.getGroupChatSessionDao().getSessionById(id)
                    )
                    json = row.enabledRegexGroupIds
                    ownerName = row.title
                    mAppDatabase.getGroupChatMemberDao().getMembers(id).map { it.characterId }
                }

                RegexOwnerType.Story -> {
                    val row = requireNotNull(mAppDatabase.getStoryDao().getStory(id))
                    json = row.enabledRegexGroupIds
                    enabled = row.regexEnabled
                    revision = row.revision
                    ownerName = row.title
                    mAppDatabase.getStoryCharacterDao().getByStoryId(id).map { it.characterId }
                }
            }
            val selectedPreset = if (target.type == RegexOwnerType.Preset) id else presetId
            val preset = selectedPreset?.takeIf { it > 0 }
                ?.let { mAppDatabase.getPromptPresetDao().getPreset(it) }
            val characters = bindings(actors)
            val ids = when (target.type) {
                RegexOwnerType.Character -> listOfNotNull(characters.single().groupId).also {
                    enabled = characters.single().authorized
                    ownerName = characters.single().name
                }

                RegexOwnerType.Preset -> listOfNotNull(requireNotNull(preset).regexGroupId).also {
                    revision = preset.revision
                    ownerName = preset.name
                }

                else -> RegexGroupIds.parse(json)
            }
            if (target.type == RegexOwnerType.Chat && ownerName.isBlank()) {
                ownerName = characters.firstOrNull()?.name.orEmpty()
            }
            RegexSettings(
                target = target,
                ids = ids.orEmpty(),
                enabled = enabled,
                revision = revision,
                characters = characters,
                preset = preset?.let {
                    RegexBinding(it.id, it.name, it.regexGroupId, true)
                },
                damaged = ids == null,
                ownerName = ownerName,
            )
        }

    /** 绑定与授权一起提交，换绑默认关闭，必须由用户重新选中授权。 */
    suspend fun save(original: RegexSettings, ids: List<Long>, enabled: Boolean) =
        mAppDatabase.withTransaction {
            val target = original.target
            val id = target.id
            check(settings(target) == original)
            val json = RegexGroupIds.encode(ids)
            check(ids.isEmpty() || mRegexDao.groups(ids.distinct()).size == ids.distinct().size)
            // 角色和预设仅持有一条可空指针；会话更新不能覆盖其他设置。
            val group = ids.singleOrNull()
            when (target.type) {
                RegexOwnerType.Character -> {
                    require(ids.size <= 1)
                    check(mRegexDao.bindCharacter(id, group) == 1)
                    setCharacterAuthorized(id, enabled && group != null)
                }

                RegexOwnerType.Preset -> {
                    require(ids.size <= 1)
                    check(mRegexDao.bindPreset(id, group, delta = 1) == 1)
                }

                RegexOwnerType.Chat -> check(mRegexDao.writeChatIds(id, json) == 1)
                RegexOwnerType.Group -> check(mRegexDao.writeGroupIds(id, json) == 1)
                RegexOwnerType.Story -> check(
                    mRegexDao.saveStory(
                        id,
                        json,
                        enabled,
                        original.revision
                    ) == 1
                )
            }
        }

    private suspend fun bindings(ids: List<Long>): List<RegexBinding> {
        if (ids.isEmpty()) return emptyList()
        val owners = mRegexDao.characters(ids).associateBy { it.id }
        val authorized = mRegexDao.getAuthorizedCharacterIds(ids).toSet()
        return ids.mapNotNull { owners[it] }
            .map { RegexBinding(it.id, it.name, it.regexGroupId, it.id in authorized) }
    }

    /** 为完整请求或一页历史建立快照，常规执行不扫描其他会话。 */
    suspend fun snapshot(
        type: RegexOwnerType,
        id: Long,
        presetId: Long? = AppModel.activePromptPresetId
    ): RegexSnapshot =
        mAppDatabase.withTransaction {
            val setting = settings(RegexDestination(type, id), presetId)
            if (type == RegexOwnerType.Story && !setting.enabled) return@withTransaction RegexSnapshot()
            load(setting.characters, setting.preset, setting.ids)
        }

    /** 按页面尚未保存的草稿构建生效链快照，供设置页调试器即时预览。 */
    suspend fun previewSnapshot(
        settings: RegexSettings,
        chosen: List<Long>,
        enabled: Boolean,
    ): RegexSnapshot = mAppDatabase.withTransaction {
        if (settings.target.type == RegexOwnerType.Story && !enabled) {
            return@withTransaction RegexSnapshot()
        }
        val manual = when (settings.target.type) {
            RegexOwnerType.Chat, RegexOwnerType.Group, RegexOwnerType.Story -> chosen
            else -> emptyList()
        }
        load(settings.characters, settings.preset, manual)
    }

    /** 读取宿主设置页所需的轻量正则摘要，避免各页面重复拼装查询。 */
    suspend fun summary(
        target: RegexDestination,
        presetId: Long? = AppModel.activePromptPresetId,
    ): RegexHostSummary = mAppDatabase.withTransaction {
        val setting = runCatching { settings(target, presetId) }.getOrNull()
            ?: return@withTransaction RegexHostSummary()
        val sizes = mRegexDao.sizes().associate { it.groupId to it.size }
        val single = target.type == RegexOwnerType.Character || target.type == RegexOwnerType.Preset
        if (single) {
            val groupId = setting.ids.singleOrNull()
            val group = groupId?.let { mRegexDao.group(it) }
            return@withTransaction RegexHostSummary(
                boundGroupName = group?.name,
                boundGroupSize = groupId?.let { sizes[it] ?: 0 } ?: 0,
                enabled = setting.enabled,
            )
        }
        // 自动来源仅计入实际存在规则或明确绑定的组，避免空全局组误导用户。
        val autoIds = linkedSetOf<Long>()
        if ((sizes[0L] ?: 0) > 0) autoIds += 0L
        setting.preset?.groupId?.let { autoIds += it }
        setting.characters.filter { it.authorized }.mapNotNull { it.groupId }
            .forEach { autoIds += it }
        RegexHostSummary(
            enabled = setting.enabled,
            autoGroupCount = autoIds.size,
            manualGroupCount = setting.ids.size,
        )
    }

    /** 从文档 URI 读取建议的正则组名称，自动去掉 `.json` 扩展名。 */
    fun readImportDisplayName(uri: Uri): String? {
        val raw = runCatching {
            mContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) cursor.getString(column) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
        return raw
            ?.substringAfterLast('/')
            ?.removeSuffix(".json")
            ?.removeSuffix(".JSON")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private suspend fun load(
        actors: List<RegexBinding>,
        preset: RegexBinding?,
        ids: List<Long>
    ): RegexSnapshot {
        val groups = (actors.filter { it.authorized }.mapNotNull { it.groupId } + listOfNotNull(
            preset?.groupId
        ) + ids).distinct()
        val names = if (groups.isEmpty()) emptyMap() else mRegexDao.groups(groups)
            .associate { it.id to it.name }
        val entries =
            mRegexDao.entries(names.keys.toList() + 0L).groupBy({ it.groupId }, { it.toDomain() })
        return RegexSnapshot(preset, actors.associateBy { it.id }, ids, names, entries)
    }

    /** 单聊以会话当前绑定的角色为准。 */
    suspend fun chat(
        id: Long,
        presetId: Long? = AppModel.activePromptPresetId
    ): List<ScopedRegexScript> {
        val snapshot = snapshot(RegexOwnerType.Chat, id, presetId)
        return snapshot.forSpeaker(snapshot.characters.keys.singleOrNull())
    }

    /** 群聊用户输入、代写与经典摘要传入空发言者。 */
    suspend fun group(id: Long, speakerId: Long?, presetId: Long? = AppModel.activePromptPresetId) =
        snapshot(RegexOwnerType.Group, id, presetId).forSpeaker(speakerId)

    /** 导出带缩进的 SillyTavern 兼容脚本 JSON。 */
    fun exportScripts(scripts: List<RegexScript>): String =
        mCodec.toJson(scripts = scripts, pretty = true)

    /** 从文档 URI 读取并区分脚本、误选的预设与非法文件。 */
    fun importResultFromUri(uri: Uri): RegexImportResult {
        val json = mContext.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Cannot read regex script file")
        return mCodec.parseImport(json)
    }

    /** 将脚本写入用户选择的文档 URI。 */
    fun exportToUri(uri: Uri, scripts: List<RegexScript>, single: Boolean = false) {
        mContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.write(if (single) mCodec.toObject(scripts.single()) else exportScripts(scripts))
        } ?: error("Cannot open regex script export destination")
    }

}
