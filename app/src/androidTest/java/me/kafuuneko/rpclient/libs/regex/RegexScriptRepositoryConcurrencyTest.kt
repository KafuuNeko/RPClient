package me.kafuuneko.rpclient.libs.regex

import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.Story
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RegexScriptRepositoryConcurrencyTest {
    private lateinit var mDatabase: AppDatabase
    private lateinit var mRepository: RegexScriptRepository
    private lateinit var mCharacterRepository: CharacterRepository

    /** 在同一内存库中建立角色和正则仓库，覆盖共享绑定的事务行为。 */
    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        mDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val gson = Gson()
        // 角色卡读写与脚本导入共用编码规则，保证两条路径识别同一组脚本。
        val codec = RegexScriptCodec(gson)
        mCharacterRepository = CharacterRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mGson = gson,
            mRegexCodec = codec,
            mImages = MessageImageRepository(
                mDatabase = mDatabase,
                mFiles = FileRepository(
                    mContext = context,
                    mAppDatabase = mDatabase,
                ),
            ),
        )
        mRepository = RegexScriptRepository(
            mContext = context,
            mGson = gson,
            mAppDatabase = mDatabase,
            mCodec = codec,
        )
    }

    /** 关闭当前用例独占的内存库。 */
    @After
    fun tearDown() {
        mDatabase.close()
    }

    /** 并发修改脚本时保留各次已提交的更新。 */
    @Test
    fun concurrentMutations_keepEveryCommittedUpdate() = runBlocking {
        val target = RegexScriptTarget(groupId = 0)

        // 所有协程向同一组追加，检验并发读改写是否遗漏已提交的脚本。
        coroutineScope {
            (0 until 40).map { index ->
                async(Dispatchers.Default) {
                    mRepository.updateScripts(target) { current ->
                        current + script("script-$index")
                    }
                }
            }.awaitAll()
        }

        val scripts = mRepository.getScripts(target)
        assertEquals(40, scripts.size)
        assertEquals(
            (0 until 40).map { value -> "script-$value" }.toSet(),
            scripts.map { regexScript -> regexScript.id }.toSet(),
        )
    }

    /** 导入冲突按提交时最新的脚本列表解决。 */
    @Test
    fun importConflict_isResolvedAgainstLatestListAtCommitTime() = runBlocking {
        val target = RegexScriptTarget(groupId = 0)
        val imported = script("shared-id").copy(scriptName = "Imported")
        val existing = mRepository.updateScripts(target) { listOf(script(imported.id)) }.single()

        // 直接追加同名标识，让仓库在提交时为新行消歧，不能改写已有行。
        val committed = mRepository.updateScripts(target) { it + imported }
        assertEquals(2, committed.size)
        assertEquals(existing, committed.first())
        assertEquals(imported.scriptName, committed.last().scriptName)
        assertEquals(committed, mRepository.getScripts(target))
        assertNotEquals(committed[0].id, committed[1].id)
    }

    /** 修改角色脚本时保留角色卡中的其他扩展字段。 */
    @Test
    fun characterMutation_preservesUnrelatedExtensions() = runBlocking {
        val characterId = mDatabase.getCharacterDao().insertOrReplace(
            data = Character(
                name = "Character",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
                extensionsJson = "{\"vendor_extension\":{\"enabled\":true}}",
            ),
        )
        // 先按编辑器路径为角色绑定普通组，再验证组内容更新不改写扩展。
        val groupId = mRepository.create("Embedded")
        val settings = mRepository.settings(RegexDestination(RegexOwnerType.Character, characterId))
        mRepository.save(settings, listOf(groupId), enabled = false)
        val target = RegexScriptTarget(groupId)

        mRepository.updateScripts(target) { current -> current + script("embedded") }

        val character = mDatabase.getCharacterDao().getCharacterById(characterId)
        assertTrue(character?.extensionsJson.orEmpty().contains("vendor_extension"))
        assertEquals(
            listOf("embedded"),
            mRepository.getScripts(target).map { regexScript -> regexScript.id })
    }

    /** 保存角色时提取正则脚本，删除角色时级联清理其专属数据。 */
    @Test
    fun characterSave_extractsRegexAndDeleteCascadesOwnedState() = runBlocking {
        val characterId = mCharacterRepository.saveCharacter(
            character = Character(
                name = "Character",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
                extensionsJson = """
                    {
                      "vendor":{"kept":true},
                      "regex_scripts":[{
                        "id":"embedded",
                        "scriptName":"Embedded",
                        "findRegex":"x",
                        "replaceString":"y",
                        "placement":[2]
                      }]
                    }
                """.trimIndent(),
            ),
        )
        val settings = mRepository.settings(RegexDestination(RegexOwnerType.Character, characterId))
        mRepository.save(settings, settings.ids, enabled = true)

        val stored = requireNotNull(mCharacterRepository.getCharacterById(characterId))
        assertTrue(stored.extensionsJson.contains("vendor"))
        assertTrue(!stored.extensionsJson.contains("regex_scripts"))
        assertEquals(
            listOf("embedded"),
            mRepository.characterScripts(characterId)
                .map { regexScript -> regexScript.id },
        )

        // 本地复制得到独立条目，原角色授权不会随之复制。
        val copyId = mCharacterRepository.saveCharacter(stored.copy(id = 0))
        val copy = requireNotNull(mCharacterRepository.getCharacterById(copyId))
        assertTrue(copy.regexGroupId != null && copy.regexGroupId != stored.regexGroupId)
        assertTrue(!mDatabase.getRegexScriptDao().isCharacterAuthorized(copyId))
        val entries = mRepository.characterScripts(copyId)
        assertEquals("embedded", entries.single().id)
        assertTrue(
            entries.single().rowId != mDatabase.getRegexScriptDao().getCharacterScripts(characterId)
                .single().rowId
        )
        mCharacterRepository.deleteCharactersWithSessions(
            listOf(characterId),
            chatsConfirmed = true,
            lorebookId = null
        )

        assertEquals(
            emptyList<RegexScript>(),
            mRepository.characterScripts(characterId),
        )
        assertTrue(!mDatabase.getRegexScriptDao().isCharacterAuthorized(characterId))
    }

    /** 不同成员的规则、显式选择与角色权限互相隔离，删除组精确清理正整数引用。 */
    @Test
    fun speakerAuthorizationSharingAndGroupDeletionAreAtomic() = runBlocking {
        fun card() = Character(
            name = "Alice", avatar = "", characterTags = "[]", description = "", personality = "",
            scenario = "", firstMessages = "", examplesOfDialogue = "", postHistoryInstructions = ""
        )

        val a = mCharacterRepository.saveCharacter(card())
        val b = mCharacterRepository.saveCharacter(card())
        val group = mDatabase.getGroupChatSessionDao()
            .insertOrReplace(GroupChatSession(title = "g", createTime = 0, latestTime = 0))
        mDatabase.getGroupChatMemberDao().insertOrIgnoreAll(
            listOf(
                GroupChatMember(group, a, 1, true),
                GroupChatMember(group, b, 0)
            )
        )
        val ids = (1..10).map { mRepository.create("same", listOf(script("s$it"))) }
        val first = ids.first()
        val last = ids.last()
        suspend fun bind(id: Long, key: Long, allow: Boolean) {
            val settings = mRepository.settings(RegexDestination(RegexOwnerType.Character, id))
            mRepository.save(settings, listOf(key), allow)
        }
        bind(a, first, true)
        bind(b, last, true)
        assertEquals(first, mRepository.group(group, a).single().groupId)
        assertEquals(last, mRepository.group(group, b).single().groupId)
        assertTrue(mRepository.group(group, null).isEmpty())
        val stale = mRepository.group(group, a)

        // 显式选择不传播角色授权，使用同名组按 ID 去重。
        val settings = mRepository.settings(RegexDestination(RegexOwnerType.Group, group))
        mRepository.save(settings, listOf(last, first), true)
        assertEquals(listOf(first, last), mRepository.group(group, a).map { it.groupId })
        bind(a, last, false)
        assertFalse(mDatabase.hasRegexAccess(stale))
        assertTrue(mDatabase.getRegexScriptDao().isCharacterAuthorized(b))
        assertEquals(listOf(last, first), mRepository.group(group, a).map { it.groupId })
        val story = mDatabase.getStoryDao()
            .insertOrReplace(Story(title = "story", createTime = 0, latestTime = 0))
        val target = RegexDestination(RegexOwnerType.Story, story)
        val original = mRepository.settings(target)
        mRepository.save(original, listOf(first, last), true)
        val shared = mRepository.catalog().single { it.id == last }
        assertEquals(2, shared.characters)
        assertEquals(2, shared.selections)
        assertEquals(4, shared.references)
        mRepository.delete(mRepository.catalog().single { it.id == first })
        assertEquals(listOf(last), mRepository.settings(target).ids)
        assertEquals(listOf(last), mRepository.settings(settings.target).ids)
        assertTrue(runCatching { mRepository.save(original, listOf(last), true) }.isFailure)
        mRepository.delete(mRepository.catalog().single { it.id == last })
        assertFalse(mDatabase.getRegexScriptDao().isCharacterAuthorized(b))
        assertNull(mCharacterRepository.getCharacterById(a)?.regexGroupId)
        assertTrue(mRepository.group(group, b).isEmpty())
    }

    /** 编辑与导入并发时，旧表单既不能覆盖新增条目，也不能复活已删除的组。 */
    @Test
    fun staleEditAndMissingDestinationCannotOverwriteEntries() = runBlocking {
        val id = mRepository.create("g", listOf(script("dup")))
        val target = RegexScriptTarget(id)
        val old = mRepository.getScripts(target)
        val added = mRepository.updateScripts(target) { it + script("dup") }
        assertNotEquals(added.first().id, added.last().id)
        assertEquals(old.first().rowId, added.first().rowId)
        // 快照冲突需要重新加载，不能误报为可直接重试的存储错误。
        val stale = runCatching { mRepository.updateScripts(target, old) { emptyList() } }
        assertTrue(stale.exceptionOrNull() is RegexConflictException)
        assertEquals(added, mRepository.getScripts(target))
        mRepository.delete(mRepository.catalog().single { it.id == id })
        // 目标已删除时同样不能继续提交，更不能回退到全局。
        val missing = runCatching { mRepository.updateScripts(target) { it + script("bad") } }
        assertTrue(missing.exceptionOrNull() is RegexConflictException)
        assertTrue(mDatabase.getRegexScriptDao().getGlobalScripts().isEmpty())
    }

    private fun script(id: String) = RegexScript(
        id = id,
        scriptName = id,
        findRegex = "x",
        replaceString = "y",
        placement = listOf(RegexPlacement.AiResponse.value),
    )

}
