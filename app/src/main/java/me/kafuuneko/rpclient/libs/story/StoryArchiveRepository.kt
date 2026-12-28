package me.kafuuneko.rpclient.libs.story

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import java.io.BufferedWriter
import java.io.FilterInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.chat.ChatCharacterMatcher
import me.kafuuneko.rpclient.libs.defaults.DefaultNames
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.dao.getRuntimeEntriesByIdsChunked
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.entity.Story
import me.kafuuneko.rpclient.libs.room.entity.StoryChapter
import me.kafuuneko.rpclient.libs.room.entity.StoryCharacter
import me.kafuuneko.rpclient.libs.room.entity.StoryLorebookEntry
import me.kafuuneko.rpclient.libs.room.entity.StoryVolume
import me.kafuuneko.rpclient.libs.room.model.StoryChapterOverview

/**
 * 故事文本与 `.rpstory.json` 的 URI 读写和事务导入入口。
 * - 流式导出章节，导入草稿与用户确认后的持久化分离。
 * - 复用归档关联匹配规则，在同一事务中保存故事、章节与选择关系。
 */
class StoryArchiveRepository(
    private val mContext: Context,
    private val mAppDatabase: AppDatabase,
    private val mCodec: StoryArchiveCodec
) {
    private val mStoryDao = mAppDatabase.getStoryDao()
    private val mStoryVolumeDao = mAppDatabase.getStoryVolumeDao()
    private val mStoryChapterDao = mAppDatabase.getStoryChapterDao()
    private val mStoryCharacterDao = mAppDatabase.getStoryCharacterDao()
    private val mStoryLorebookEntryDao = mAppDatabase.getStoryLorebookEntryDao()
    private val mCharacterDao = mAppDatabase.getCharacterDao()
    private val mLorebookDao = mAppDatabase.getLorebookDao()
    private val mLorebookEntryDao = mAppDatabase.getLorebookEntryDao()

    /**
     * 按章节顺序写出可读文本，避免先把整部长篇小说拼成第二份巨大字符串。
     */
    suspend fun exportTextToUri(
        storyId: Long,
        uri: Uri,
        markdown: Boolean,
    ) = withContext(Dispatchers.IO) {
        val plan = mAppDatabase.withTransaction { buildTextExportPlan(storyId) }
        mContext.contentResolver.openOutputStream(uri)
            ?.bufferedWriter(Charsets.UTF_8)
            ?.use { writer -> writeTextExport(writer, plan, markdown) }
            ?: error("Cannot open story export destination")
    }

    /**
     * 将故事、章节与关联提示的同一份快照写为 UTF-8 归档。
     * @param storyId 待导出的故事 ID。
     * @param uri 目标文档。
     */
    suspend fun exportArchiveToUri(storyId: Long, uri: Uri) = withContext(Dispatchers.IO) {
        val archive = mAppDatabase.withTransaction { buildArchive(storyId) }
        mContext.contentResolver.openOutputStream(uri)
            ?.bufferedWriter(Charsets.UTF_8)
            ?.use { writer -> mCodec.encode(archive, writer) }
            ?: error("Cannot open story export destination")
    }

    /**
     * 将 UTF-8 文本读作单章，确认导入前不写入数据库。
     * @param uri 源文档。
     * @return 用于导入预览的草稿。
     * @throws IllegalArgumentException 文件超过 16 MiB。
     */
    suspend fun readTextImportFromUri(uri: Uri): StoryImportDraft = withContext(Dispatchers.IO) {
        val content = openLimitedInput(uri).reader(Charsets.UTF_8)
            .use { inputStreamReader -> inputStreamReader.readText() }
        StoryImportDraft(
            title = resolveDisplayTitle(uri),
            ungroupedChapters = listOf(
                ArchivedChapter(
                    title = DefaultNames.STORY_CHAPTER,
                    content = content
                )
            ),
            type = StoryImportType.Text,
        )
    }

    /**
     * 读取单项故事归档，保留用户人设开关及名称提示供导入确认页选择。
     * @param uri 用户选择的归档来源。
     * @return 尚未绑定本机人设 ID 的导入草稿。
     */
    suspend fun readArchiveImportFromUri(uri: Uri): StoryImportDraft = withContext(Dispatchers.IO) {
        val archive = openLimitedInput(uri).reader(Charsets.UTF_8).use(mCodec::decode)
        StoryImportDraft(
            title = archive.story.title,
            memory = archive.story.memory,
            summary = archive.story.summary,
            authorNote = archive.story.authorNote,
            includeUserPersona = archive.story.includeUserPersona,
            personaNameHint = archive.story.personaNameHint,
            ungroupedChapters = archive.story.ungroupedChapters,
            volumes = archive.story.volumes,
            characterHints = archive.characterHints,
            lorebookHints = archive.lorebookHints,
            type = StoryImportType.Archive,
        )
    }

    /** 仅在用户确认后创建整个故事聚合；任何关联校验或写入失败都会回滚。 */
    suspend fun saveImport(
        draft: StoryImportDraft,
        title: String,
        userPersonaId: Long? = null
    ): Long =
        withContext(Dispatchers.IO) {
            val normalizedTitle = title.trim()
            require(normalizedTitle.isNotEmpty()) { "Story title cannot be blank" }
            require(draft.chapterCount > 0) { "Story must contain at least one chapter" }
            mAppDatabase.withTransaction {
                // 读取现有角色与世界书条目进行指纹/名称关联匹配
                val characters = mCharacterDao.getAllCharacters()
                val lorebooks = mLorebookDao.getRuntimeBooks()
                val lorebookIds = lorebooks.mapTo(mutableSetOf()) { lorebook -> lorebook.id }
                val entries = mLorebookEntryDao.getRuntimeEntries()
                    .filter { entry -> entry.lorebookId in lorebookIds }
                val matchedCharacters = matchCharacters(draft.characterHints, characters)
                val matchedEntries = matchLorebookEntries(
                    hints = draft.lorebookHints,
                    entries = entries,
                    lorebooks = lorebooks,
                )
                // 写入故事主体记录
                val now = System.currentTimeMillis()
                val personas = mAppDatabase.getUserPersonaDao()
                val selected =
                    userPersonaId ?: if (draft.includeUserPersona) personas.active().id else -1L
                if (selected != -1L) personas.get(selected)
                val storyId = mStoryDao.insertOrReplace(
                    data = Story(
                        title = normalizedTitle,
                        memory = draft.memory,
                        summary = draft.summary,
                        authorNote = draft.authorNote,
                        userPersonaId = selected,
                        createTime = now,
                        latestTime = now,
                    ),
                )
                // 写入未分卷章节
                draft.ungroupedChapters.forEachIndexed { index, chapter ->
                    insertChapter(
                        storyId = storyId,
                        volumeId = null,
                        chapter = chapter,
                        sortOrder = index,
                        now = now
                    )
                }
                // 写入分卷及其所包含章节
                draft.volumes.forEachIndexed { volumeIndex, archivedVolume ->
                    val volumeId = mStoryVolumeDao.insert(
                        data = StoryVolume(
                            storyId = storyId,
                            title = requireTitle(archivedVolume.title),
                            sortOrder = volumeIndex,
                        ),
                    )
                    archivedVolume.chapters.forEachIndexed { chapterIndex, chapter ->
                        insertChapter(storyId, volumeId, chapter, chapterIndex, now)
                    }
                }
                // 写入关联匹配成功的角色卡引用
                val storyCharacters = matchedCharacters.mapIndexed { index, (characterId, hint) ->
                    StoryCharacter(
                        storyId = storyId,
                        characterId = characterId,
                        sortOrder = index,
                        activationMode = when (hint.activationMode) {
                            StoryArchiveCodec.MODE_PRIMARY -> StoryCharacter.ACTIVATION_PRIMARY
                            StoryArchiveCodec.MODE_ALWAYS -> StoryCharacter.ACTIVATION_ALWAYS
                            else -> StoryCharacter.ACTIVATION_AUTO
                        },
                    )
                }
                if (storyCharacters.isNotEmpty()) mStoryCharacterDao.insertAll(storyCharacters)
                // 写入关联匹配成功的世界书条目引用
                val storyLorebookEntries = matchedEntries.map { entryId ->
                    StoryLorebookEntry(storyId = storyId, lorebookEntryId = entryId)
                }
                if (storyLorebookEntries.isNotEmpty()) {
                    mStoryLorebookEntryDao.insertAll(storyLorebookEntries)
                }
                storyId
            }
        }

    private suspend fun buildTextExportPlan(storyId: Long): TextExportPlan {
        val story = requireNotNull(mStoryDao.getStory(storyId)) { "Story not found" }
        return TextExportPlan(
            storyTitle = story.title,
            volumes = mStoryVolumeDao.getByStoryId(storyId),
            chapters = mStoryChapterDao.getOverviewsByStoryId(storyId),
        )
    }

    private suspend fun writeTextExport(
        writer: BufferedWriter,
        plan: TextExportPlan,
        markdown: Boolean,
    ) {
        // 输出故事总标题
        withContext(Dispatchers.IO) {
            if (markdown) {
                writer.write("# ${plan.storyTitle}\n")
            } else {
                writer.write(plan.storyTitle)
            }
            writer.write("\n\n")
        }
        // 依次输出未分卷章节
        val ungrouped = plan.chapters.filter { it.volumeId == null }
        ungrouped.forEach { chapter ->
            writeChapter(writer = writer, overview = chapter, headingLevel = 2, markdown = markdown)
        }
        // 依次输出各分卷及其包含章节
        plan.volumes.forEach { volume ->
            if (markdown) {
                writer.write("## ${volume.title}\n\n")
            } else {
                writer.write("== ${volume.title} ==\n\n")
            }
            plan.chapters.filter { storyChapterOverview -> storyChapterOverview.volumeId == volume.id }
                .forEach { chapter ->
                    writeChapter(
                        writer = writer,
                        overview = chapter,
                        headingLevel = 3,
                        markdown = markdown
                    )
                }
        }
    }

    private suspend fun writeChapter(
        writer: BufferedWriter,
        overview: StoryChapterOverview,
        headingLevel: Int,
        markdown: Boolean,
    ) {
        val chapter = requireNotNull(mStoryChapterDao.getById(overview.id)) {
            "Story chapter disappeared during export"
        }
        withContext(Dispatchers.IO) {
            if (markdown) {
                writer.write("${"#".repeat(headingLevel)} ${chapter.title}\n\n")
            } else {
                writer.write("-- ${chapter.title} --\n\n")
            }
            writer.write(chapter.content)
            writer.write("\n\n")
        }
    }

    private suspend fun buildArchive(storyId: Long): StoryArchive {
        // 读取故事元数据、分卷和章节列表
        val story = requireNotNull(mStoryDao.getStory(storyId)) { "Story not found" }
        val volumes = mStoryVolumeDao.getByStoryId(storyId)
        val chapters = mStoryChapterDao.getByStoryId(storyId)
        // 读取关联角色列表并生成指纹提示
        val relations = mStoryCharacterDao.getByStoryId(storyId)
        val characters = relations.mapNotNull { relation ->
            mCharacterDao.getCharacterById(relation.characterId)
                ?.let { character -> relation to character }
        }
        // 故事归档只记录书名、条目名与正文指纹，无需读取完整世界书归档。
        val lorebooks = mLorebookDao.getRuntimeBooks().associateBy { it.id }
        val selectedRelations = mStoryLorebookEntryDao.getByStoryId(storyId)
        val selectedEntriesById = if (selectedRelations.isEmpty()) {
            emptyMap()
        } else {
            mLorebookEntryDao
                .getRuntimeEntriesByIdsChunked(selectedRelations.map { it.lorebookEntryId })
                .associateBy { it.id }
        }
        val selectedEntries = selectedRelations.mapNotNull { relation ->
            selectedEntriesById[relation.lorebookEntryId]?.let { entry ->
                relation to entry
            }
        }
        // 组装归档对象
        return StoryArchive(
            story = ArchivedStory(
                title = story.title,
                memory = story.memory,
                summary = story.summary,
                authorNote = story.authorNote,
                includeUserPersona = story.userPersonaId > 0,
                personaNameHint = if (story.userPersonaId > 0) mAppDatabase.getUserPersonaDao()
                    .get(story.userPersonaId).name else null,
                ungroupedChapters = chapters.filter { it.volumeId == null }.map { chapter ->
                    ArchivedChapter(
                        title = chapter.title,
                        content = chapter.content,
                        continuationGuidance = chapter.continuationGuidance,
                    )
                },
                volumes = volumes.map { volume ->
                    ArchivedVolume(
                        title = volume.title,
                        chapters = chapters.filter { chapter -> chapter.volumeId == volume.id }
                            .map { chapter ->
                                ArchivedChapter(
                                    title = chapter.title,
                                    content = chapter.content,
                                    continuationGuidance = chapter.continuationGuidance,
                                )
                            },
                    )
                },
            ),
            characterHints = characters.map { (relation, character) ->
                StoryCharacterHint(
                    name = character.name,
                    fingerprint = ChatCharacterMatcher.fingerprintOf(character),
                    activationMode = when (relation.activationMode) {
                        StoryCharacter.ACTIVATION_PRIMARY -> StoryArchiveCodec.MODE_PRIMARY
                        StoryCharacter.ACTIVATION_ALWAYS -> StoryArchiveCodec.MODE_ALWAYS
                        else -> StoryArchiveCodec.MODE_AUTO
                    },
                )
            },
            lorebookHints = selectedEntries.map { (_, entry) ->
                StoryLorebookHint(
                    lorebookName = lorebooks[entry.lorebookId]?.name.orEmpty(),
                    entryName = entry.name,
                    fingerprint = fingerprintOf(entry),
                )
            },
        )
    }

    private suspend fun insertChapter(
        storyId: Long,
        volumeId: Long?,
        chapter: ArchivedChapter,
        sortOrder: Int,
        now: Long,
    ) {
        mStoryChapterDao.insert(
            data = StoryChapter(
                storyId = storyId,
                volumeId = volumeId,
                title = requireTitle(chapter.title),
                content = chapter.content,
                continuationGuidance = chapter.continuationGuidance,
                sortOrder = sortOrder,
                createTime = now,
                latestTime = now,
            ),
        )
    }

    /** 按提示顺序匹配角色并去重，同一角色最多保留一个激活配置。 */
    private fun matchCharacters(
        hints: List<StoryCharacterHint>,
        characters: List<Character>,
    ): List<Pair<Long, StoryCharacterHint>> {
        if (hints.isEmpty()) return emptyList()
        val selected = mutableSetOf<Long>()
        val matcher = StoryArchiveMatcher(characters = characters)
        return hints.mapNotNull { hint ->
            val match = matcher.matchCharacter(hint)
            match?.takeIf { character -> selected.add(character.id) }?.id?.let { id -> id to hint }
        }
    }

    /** 使用共享指纹与书名规则匹配条目，按提示顺序保留唯一选择。 */
    private fun matchLorebookEntries(
        hints: List<StoryLorebookHint>,
        entries: List<LorebookEntry>,
        lorebooks: List<Lorebook>,
    ): List<Long> {
        if (hints.isEmpty()) return emptyList()
        val selectedEntryIds = mutableSetOf<Long>()
        val matcher = StoryArchiveMatcher(entries = entries, lorebooks = lorebooks)
        return hints.mapNotNull { hint ->
            val match = matcher.matchLorebookEntry(hint)
            match?.takeIf { entry -> selectedEntryIds.add(entry.id) }?.id
        }
    }

    private fun fingerprintOf(entry: LorebookEntry): String = storyTextHash(entry.content)

    private fun openLimitedInput(uri: Uri): InputStream {
        val input = mContext.contentResolver.openInputStream(uri)
            ?: error("Cannot read story import")
        return SizeLimitedInputStream(input, MAX_IMPORT_BYTES.toLong())
    }

    private fun resolveDisplayTitle(uri: Uri): String {
        val displayName = runCatching {
            mContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
        }.getOrNull()
        return displayName
            ?.removeSuffix(".rpstory.json")
            ?.removeSuffix(".markdown")
            ?.removeSuffix(".md")
            ?.removeSuffix(".txt")
            ?.takeIf(String::isNotBlank)
            ?: DefaultNames.IMPORTED_STORY
    }

    private fun requireTitle(value: String): String {
        return value.trim()
            .also { require(it.isNotEmpty()) { "Story structure title cannot be blank" } }
    }

    private data class TextExportPlan(
        /** 参与 Prompt 构建或导入预览的故事标题。 */
        val storyTitle: String,
        /** 当前故事包含的卷结构列表。 */
        val volumes: List<StoryVolume>,
        /** 当前故事或卷包含的章节列表。 */
        val chapters: List<StoryChapterOverview>
    )

    private class SizeLimitedInputStream(
        input: InputStream,
        private val mMaxBytes: Long
    ) : FilterInputStream(input) {
        private var mTotalBytes = 0L

        override fun read(): Int = super.read().also { if (it >= 0) record(count = 1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return super.read(buffer, offset, length).also { if (it > 0) record(it) }
        }

        private fun record(count: Int) {
            mTotalBytes += count
            require(mTotalBytes <= mMaxBytes) { "Story import is too large" }
        }
    }

    private companion object {
        /** 故事文件导入大小上限（16MB）。 */
        const val MAX_IMPORT_BYTES = 16 * 1024 * 1024
    }
}
