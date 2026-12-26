package me.kafuuneko.rpclient.libs.regex

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.dao.RegexSelectionRow
import me.kafuuneko.rpclient.libs.room.entity.RegexCharacterAuthorization

/** 宿主、目标组或条目快照已过期，调用方须重新读取后再提交。 */
internal class RegexConflictException : IllegalStateException("Regex data changed or unavailable")

/**
 * Regex 脚本和角色授权的统一 Room 仓库。
 *
 * - 在事务内解析普通组绑定、角色授权与手选顺序。
 * - 旧数据由 Application 初始化阶段统一迁移，此处不再回退读取 Kotpref 或角色扩展 JSON。
 */
class RegexScriptRepository(
    private val mContext: Context,
    private val mGson: Gson,
    private val mAppDatabase: AppDatabase,
    private val mCodec: RegexScriptCodec
) {
    private val mRegexDao = mAppDatabase.getRegexScriptDao()

    /** 将明确的快照冲突与数据库写入失败区分开，避免用户对过期数据反复提交。 */
    private fun ensureCurrent(matches: Boolean) {
        if (!matches) throw RegexConflictException()
    }

    /**
     * 解析实际写入目标，宿主消失时绝不回退到全局。
     *
     * @param target 脚本所属作用域及宿主。
     * @param create 仅写入时允许给未绑定的角色或预设建组。
     * @return 全局组、普通组的主键或未找到时的空值。
     */
    private suspend fun groupId(target: RegexScriptTarget, create: Boolean = false): Long? {
        // 显式全局和手选组不依赖角色、预设绑定。
        return when (target.scope) {
            RegexScriptScope.Global -> 0L
            RegexScriptScope.Manual -> mRegexDao.group(requireNotNull(target.groupId))?.id
            RegexScriptScope.Preset -> {
                val id = target.presetId ?: return null
                val preset = mAppDatabase.getPromptPresetDao().getPreset(id) ?: return null
                if (!create || preset.regexGroupId != null) return preset.regexGroupId
                // 新绑定必须推进预设修订，旧编辑窗口不能覆盖这次写入。
                val group =
                    mRegexDao.createGroup(preset.name.ifBlank { "#$id" }, emptyList(), mGson)
                ensureCurrent(mRegexDao.bindPreset(id, group, delta = 1) == 1)
                group
            }

            RegexScriptScope.Character -> {
                val id = target.characterId ?: return null
                val actor = mAppDatabase.getCharacterDao().getCharacterById(id) ?: return null
                if (!create || actor.regexGroupId != null) return actor.regexGroupId
                // 创建角色组不会自动取得执行授权。
                val group = mRegexDao.createGroup(actor.name.ifBlank { "#$id" }, emptyList(), mGson)
                mRegexDao.revokeCharacterAuthorization(id)
                ensureCurrent(mRegexDao.bindCharacter(id, group) == 1)
                group
            }
        }
    }

    /**
     * 读取组内有序条目。
     *
     * @param target 目标作用域及宿主。
     * @return 按执行顺序排列的脚本，未绑定时为空。
     */
    suspend fun getScripts(target: RegexScriptTarget): List<RegexScript> =
        mAppDatabase.withTransaction {
            groupId(target)?.let { read(it) }.orEmpty()
        }

    private suspend fun read(id: Long) = mRegexDao.entries(listOf(id)).map { it.toDomain() }

    /**
     * 在同一事务中校验快照、变换有序脚本并保留已有条目的本地行号。
     *
     * @param target 脚本写入目标。
     * @param expected 编辑器打开时的有序快照，追加导入时可省略。
     * @param transform 基于数据库最新脚本的同步变换。
     * @return 写入后包含本地行号的脚本列表。
     * @throws RegexConflictException 目标已删除或其他编辑者先提交了改动。
     */
    suspend fun updateScripts(
        target: RegexScriptTarget, expected: List<RegexScript>? = null,
        transform: (List<RegexScript>) -> List<RegexScript>
    ): List<RegexScript> = mAppDatabase.withTransaction {
        // 先核对目标与快照，避免删除后的空组被当成新建目标。
        val id = groupId(target, create = true) ?: run {
            ensureCurrent(expected == null && target.groupId == null)
            return@withTransaction emptyList()
        }
        val old = read(id)
        ensureCurrent(expected == null || expected == old)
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

    /**
     * 在一个事务内跨组复制或移动有序条目，目标改变时撤销整个操作。
     *
     * @param source 原条目所属组。
     * @param destination 接收副本的目标组。
     * @param expected 源组的编辑快照。
     * @param selected 已选条目的本地行号。
     * @param move 是否在写入副本后移除原条目。
     * @throws RegexConflictException 目标不可用或源组快照已过期。
     */
    suspend fun transfer(
        source: RegexScriptTarget, destination: RegexScriptTarget,
        expected: List<RegexScript>, selected: Set<Long>, move: Boolean
    ) = mAppDatabase.withTransaction {
        // 两端必须仍然存在，且源组内容不能被其他窗口更新过。
        val sourceId = groupId(source) ?: throw RegexConflictException()
        val destinationId = groupId(destination) ?: throw RegexConflictException()
        ensureCurrent(sourceId != destinationId && read(sourceId) == expected)
        val copies = expected.filter { it.rowId in selected }.map { it.copy(rowId = 0) }
        ensureCurrent(copies.size == selected.size)
        // 先追加新行，再在同一事务内移除原行。
        updateScripts(destination) { it + copies }
        if (move) {
            updateScripts(source, expected) { list -> list.filterNot { it.rowId in selected } }
        }
    }

    /**
     * 按当前角色独立保存执行授权。
     *
     * @param characterId 角色卡主键。
     * @param authorized 是否允许执行角色绑定的脚本。
     * @throws IllegalStateException 授权时角色不存在或未绑定正则组。
     */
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

    /**
     * 查询角色卡授权。
     *
     * @param characterId 角色卡主键。
     * @return 该角色是否已获得脚本执行授权。
     */
    suspend fun isCharacterAuthorized(characterId: Long) =
        mRegexDao.isCharacterAuthorized(characterId)

    /**
     * 独立组导入和手动创建共用事务。
     *
     * @param name 新建的组名。
     * @param scripts 按执行顺序写入的初始脚本。
     * @return 新建组的主键。
     * @throws IllegalArgumentException 组名为空白。
     */
    suspend fun create(name: String, scripts: List<RegexScript> = emptyList()): Long =
        mAppDatabase.withTransaction {
            require(name.isNotBlank())
            mRegexDao.createGroup(name, scripts, mGson)
        }

    /**
     * 复制不携带任何授权或引用。
     *
     * @param id 待复制的源组主键。
     * @param name 副本名称。
     * @return 副本的组主键。
     * @throws IllegalArgumentException 副本名称为空白。
     */
    suspend fun duplicate(id: Long, name: String): Long = mAppDatabase.withTransaction {
        require(name.isNotBlank())
        mRegexDao.cloneGroup(id, name)
    }

    /** 分页读取附加组，避免加载完整聊天记录或依赖 SQLite JSON 扩展。 */
    private suspend fun visitSelections(visit: suspend (List<Long>, suspend (String) -> Unit) -> Unit) {
        // 按主键游标分页，写回当前行不会跳过后续待检查的宿主。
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
        // 三类宿主共用相同的有序列表编码。
        scan(mRegexDao::readChatIds, mRegexDao::writeChatIds)
        scan(mRegexDao::readGroupIds, mRegexDao::writeGroupIds)
        scan(mRegexDao::readStoryIds, mRegexDao::writeStoryIds)
    }

    /**
     * 导出前只查询选中角色所携带的组，不加载聊天引用。
     *
     * @param characterIds 本次导出的角色主键。
     * @return 这些角色绑定的去重组信息。
     */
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

    /**
     * 汇总各组的条目、绑定和手选引用数量。
     *
     * @return 全局组在前、普通组按目录顺序排列的快照。
     */
    suspend fun catalog(): List<RegexGroupInfo> = mAppDatabase.withTransaction {
        // 直接绑定按宿主计数，手选引用还需要解析各会话和故事的有序列表。
        val counts = mRegexDao.sizes().associate { it.groupId to it.size }
        val characters = mRegexDao.boundCharacters().groupingBy { it.regexGroupId }.eachCount()
        val presets = mRegexDao.boundPresets().groupingBy { it.regexGroupId }.eachCount()
        val selections = mutableMapOf<Long, Int>()
        visitSelections { ids, _ ->
            ids.forEach { id -> selections[id] = selections.getOrDefault(id, 0) + 1 }
        }
        // 全局组不占普通组表中的行，也不能作为宿主绑定目标。
        val global = RegexGroupInfo(id = 0, name = "", revision = 0, size = counts[0L] ?: 0)
        listOf(global) + mRegexDao.groups().map { group ->
            RegexGroupInfo(
                id = group.id,
                name = group.name,
                revision = group.revision,
                size = counts[group.id] ?: 0,
                characters = characters[group.id] ?: 0,
                presets = presets[group.id] ?: 0,
                selections = selections[group.id] ?: 0,
            )
        }
    }

    /**
     * 重命名时拒绝旧窗口覆盖新名称。
     *
     * @param info 编辑前的组快照。
     * @param name 新组名。
     */
    suspend fun rename(info: RegexGroupInfo, name: String) = mAppDatabase.withTransaction {
        val row = mRegexDao.group(info.id) ?: throw RegexConflictException()
        ensureCurrent(row.revision == info.revision)
        require(name.isNotBlank())
        mRegexDao.updateGroup(row.copy(name = name.trim(), revision = row.revision + 1))
    }

    /**
     * 管理页调整顺序不影响会话的运行顺序。
     *
     * @param ids 按新目录顺序排列的全部普通组主键。
     */
    suspend fun reorder(ids: List<Long>) = mAppDatabase.withTransaction {
        val groups = mRegexDao.groups().associateBy { it.id }
        ensureCurrent(ids.size == groups.size && ids.toSet() == groups.keys)
        ids.forEachIndexed { index, id ->
            val row = groups.getValue(id)
            if (row.sortOrder != index) mRegexDao.updateGroup(row.copy(sortOrder = index))
        }
    }

    /**
     * 外键只负责解除指针，删除前同步修复授权、附加列表与乐观锁。
     *
     * @param info 用户确认删除时看到的组及引用快照。
     */
    suspend fun delete(info: RegexGroupInfo) = mAppDatabase.withTransaction {
        val id = info.id
        require(id > 0)
        ensureCurrent(catalog().firstOrNull { it.id == id } == info)
        mRegexDao.boundCharacters().filter { it.regexGroupId == id }
            .forEach { mRegexDao.touchStories(it.id) }
        mRegexDao.revokeGroup(id)
        mRegexDao.touchPresets(id)
        visitSelections { ids, write -> if (id in ids) write(RegexGroupIds.encode(ids - id)) }
        mRegexDao.clear(id)
        mRegexDao.deleteGroup(id)
    }

    /**
     * 读取真实绑定和手选列表，调用方只在确认时提交草稿。
     *
     * @param target 需要读取绑定的宿主。
     * @param presetId 获取自动生效来源时使用的预设。
     * @return 含角色授权、手选顺序及乐观锁信息的设置快照。
     * @throws RegexConflictException 被编辑的宿主已删除。
     */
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
                    val row = mAppDatabase.getChatSessionDao().getSessionById(id)
                        ?: throw RegexConflictException()
                    json = row.enabledRegexGroupIds
                    ownerName = row.title
                    listOf(row.characterId)
                }

                RegexOwnerType.Group -> {
                    val row = mAppDatabase.getGroupChatSessionDao().getSessionById(id)
                        ?: throw RegexConflictException()
                    json = row.enabledRegexGroupIds
                    ownerName = row.title
                    mAppDatabase.getGroupChatMemberDao().getMembers(id).map { it.characterId }
                }

                RegexOwnerType.Story -> {
                    val row =
                        mAppDatabase.getStoryDao().getStory(id) ?: throw RegexConflictException()
                    json = row.enabledRegexGroupIds
                    enabled = row.regexEnabled
                    revision = row.revision
                    ownerName = row.title
                    mAppDatabase.getStoryCharacterDao().getByStoryId(id).map { it.characterId }
                }
            }
            // 直接编辑角色或预设时，目标必须仍然存在。
            val selectedPreset = if (target.type == RegexOwnerType.Preset) id else presetId
            val preset = selectedPreset?.takeIf { it > 0 }
                ?.let { mAppDatabase.getPromptPresetDao().getPreset(it) }
            val characters = bindings(actors)
            val ids = when (target.type) {
                RegexOwnerType.Character -> {
                    val actor = characters.singleOrNull() ?: throw RegexConflictException()
                    enabled = actor.authorized
                    ownerName = actor.name
                    listOfNotNull(actor.groupId)
                }

                RegexOwnerType.Preset -> {
                    if (preset == null) throw RegexConflictException()
                    revision = preset.revision
                    ownerName = preset.name
                    listOfNotNull(preset.regexGroupId)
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
                    RegexBinding(
                        id = it.id,
                        name = it.name,
                        groupId = it.regexGroupId,
                        authorized = true
                    )
                },
                damaged = ids == null,
                ownerName = ownerName,
            )
        }

    /**
     * 绑定与授权一起提交，换绑默认关闭，必须由用户重新选中授权。
     *
     * @param original 编辑前的设置快照。
     * @param ids 用户确认的有序组主键。
     * @param enabled 角色授权或故事正则开关。
     * @throws RegexConflictException 宿主、授权或所选组已变化。
     */
    suspend fun save(original: RegexSettings, ids: List<Long>, enabled: Boolean) =
        mAppDatabase.withTransaction {
            val target = original.target
            val id = target.id
            // 宿主和所有被选中的组都要在同一事务内复核。
            ensureCurrent(settings(target) == original)
            val json = RegexGroupIds.encode(ids)
            val distinctIds = ids.distinct()
            ensureCurrent(distinctIds.isEmpty() || mRegexDao.groups(distinctIds).size == distinctIds.size)
            // 角色和预设仅持有一条可空指针；会话更新不能覆盖其他设置。
            val group = ids.singleOrNull()
            when (target.type) {
                RegexOwnerType.Character -> {
                    require(ids.size <= 1)
                    ensureCurrent(mRegexDao.bindCharacter(id, group) == 1)
                    setCharacterAuthorized(id, enabled && group != null)
                }

                RegexOwnerType.Preset -> {
                    require(ids.size <= 1)
                    ensureCurrent(mRegexDao.bindPreset(id, group, delta = 1) == 1)
                }

                RegexOwnerType.Chat -> ensureCurrent(mRegexDao.writeChatIds(id, json) == 1)
                RegexOwnerType.Group -> ensureCurrent(mRegexDao.writeGroupIds(id, json) == 1)
                RegexOwnerType.Story -> ensureCurrent(
                    mRegexDao.saveStory(
                        id = id,
                        ids = json,
                        enabled = enabled,
                        revision = original.revision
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

    /**
     * 为已读出的历史窗口补充展示正则。会话在两次读取之间被删除时整页作废。
     * @param type 历史窗口对应的会话类型。
     * @param id 会话主键。
     * @return 当前展示快照。宿主已删除时返回空，不能用空规则展示旧正文。
     */
    internal suspend fun displaySnapshotOrNull(type: RegexOwnerType, id: Long): RegexSnapshot? =
        try {
            snapshot(type, id)
        } catch (_: RegexConflictException) {
            null
        }

    /**
     * 为完整请求或一页历史建立快照，常规执行不扫描其他会话。
     *
     * @param type 正则设置所属的宿主类型。
     * @param id 宿主主键。
     * @param presetId 本次请求使用的预设主键。
     * @return 同一事务内读取的脚本来源和执行规则。
     * @throws RegexConflictException 目标宿主已不存在。
     */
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

    /**
     * 按页面尚未保存的草稿构建生效链快照，供设置页调试器即时预览。
     *
     * @param settings 打开页面时加载的宿主设置。
     * @param chosen 草稿中手动选择的有序组主键。
     * @param enabled 故事草稿的正则总开关。
     * @return 应用草稿选择后的预览快照。
     */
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

    /**
     * 读取宿主设置页所需的轻量正则摘要，避免各页面重复拼装查询。
     *
     * @param target 设置摘要所属的宿主。
     * @param presetId 本轮自动应用的预设。
     * @return 单一绑定或多来源组计数。
     */
    suspend fun summary(
        target: RegexDestination,
        presetId: Long? = AppModel.activePromptPresetId,
    ): RegexHostSummary = mAppDatabase.withTransaction {
        // 无法读取宿主时显示空摘要，避免混入其他组的统计。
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
        val globalCount = if ((sizes[0L] ?: 0) > 0) 1 else 0
        RegexHostSummary(
            enabled = setting.enabled,
            autoGroupCount = setting.automaticGroupIds.size + globalCount,
            manualGroupCount = setting.ids.size,
        )
    }

    /**
     * 从文档 URI 读取建议的正则组名称，自动去掉 `.json` 扩展名。
     *
     * @param uri 用户选中的脚本文档地址。
     * @return 去掉扩展名的建议组名，无法确定时返回 null。
     */
    fun readImportDisplayName(uri: Uri): String? {
        // 优先读取文档显示名，提供方不支持查询时回退到路径末段。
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
        // 仅移除常见的 JSON 扩展名，空名称交给建组表单处理。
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

    /**
     * 单聊以会话当前绑定的角色为准。
     *
     * @param id 单聊会话主键。
     * @param presetId 本轮生效的预设主键。
     * @return 会话角色及公共来源共同生效的脚本链。
     * @throws RegexConflictException 单聊会话已删除。
     */
    suspend fun chat(
        id: Long,
        presetId: Long? = AppModel.activePromptPresetId
    ): List<ScopedRegexScript> {
        val snapshot = snapshot(RegexOwnerType.Chat, id, presetId)
        return snapshot.forSpeaker(snapshot.characters.keys.singleOrNull())
    }

    /**
     * 群聊用户输入、代写与经典摘要传入空发言者。
     *
     * @param id 群聊会话主键。
     * @param speakerId 发言成员的角色主键，无指定角色时传空。
     * @param presetId 本轮生效的预设主键。
     * @return 当前发言者可用的群聊脚本链。
     * @throws RegexConflictException 群聊会话已删除。
     */
    suspend fun group(id: Long, speakerId: Long?, presetId: Long? = AppModel.activePromptPresetId) =
        snapshot(RegexOwnerType.Group, id, presetId).forSpeaker(speakerId)

    /** 导出带缩进的 SillyTavern 兼容脚本 JSON。 */
    fun exportScripts(scripts: List<RegexScript>): String =
        mCodec.toJson(scripts = scripts, pretty = true)

    /**
     * 从文档 URI 读取并区分脚本、误选的预设与非法文件。
     *
     * @param uri 用户选中的导入文档地址。
     * @return 脚本数据或文件格式判定结果。
     * @throws IllegalStateException 文档提供方未返回输入流。
     */
    fun importResultFromUri(uri: Uri): RegexImportResult {
        val json = mContext.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Cannot read regex script file")
        return mCodec.parseImport(json)
    }

    /**
     * 将脚本写入用户选择的文档 URI。
     *
     * @param uri 用户指定的导出文档地址。
     * @param scripts 按导出顺序排列的脚本。
     * @param single 是否将唯一脚本写为对象，关闭时写为数组。
     * @throws IllegalStateException 文档提供方未返回输出流。
     */
    fun exportToUri(uri: Uri, scripts: List<RegexScript>, single: Boolean = false) {
        mContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.write(if (single) mCodec.toObject(scripts.single()) else exportScripts(scripts))
        } ?: error("Cannot open regex script export destination")
    }

}
