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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RegexScriptRepositoryConcurrencyTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RegexScriptRepository
    private lateinit var characterRepository: CharacterRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val gson = Gson()
        val codec = RegexScriptCodec(gson)
        characterRepository = CharacterRepository(
            mAppDatabase = database,
            mMemory = MemoryRepository(database),
            mGson = gson,
            mRegexCodec = codec,
            mImages = MessageImageRepository(
                mDatabase = database,
                mFiles = FileRepository(
                    mContext = context,
                    mAppDatabase = database,
                ),
            ),
        )
        repository = RegexScriptRepository(
            mContext = context,
            mGson = gson,
            mAppDatabase = database,
            mCodec = codec,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun concurrentMutations_keepEveryCommittedUpdate() = runBlocking {
        val target = RegexScriptTarget(RegexScriptScope.Global)

        coroutineScope {
            (0 until 40).map { index ->
                async(Dispatchers.Default) {
                    repository.updateScripts(target) { current ->
                        current + script("script-$index")
                    }
                }
            }.awaitAll()
        }

        val scripts = repository.getScripts(target)
        assertEquals(40, scripts.size)
        assertEquals(
            (0 until 40).map { value -> "script-$value" }.toSet(),
            scripts.map { regexScript -> regexScript.id }.toSet(),
        )
    }

    @Test
    fun importConflict_isResolvedAgainstLatestListAtCommitTime() = runBlocking {
        val target = RegexScriptTarget(RegexScriptScope.Global)
        repository.updateScripts(target) { listOf(script("shared-id")) }
        val imported = script("shared-id")

        val committed = repository.updateScripts(target) { current ->
            val existingIds = current.map { regexScript -> regexScript.id }.toMutableSet()
            val normalized = if (!existingIds.add(imported.id)) {
                imported.copy(id = UUID.randomUUID().toString())
            } else {
                imported
            }
            current + normalized
        }

        assertEquals(2, committed.size)
        assertNotEquals(committed[0].id, committed[1].id)
    }

    @Test
    fun characterMutation_preservesUnrelatedExtensions() = runBlocking {
        val characterId = database.getCharacterDao().insertOrReplace(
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
        val target = RegexScriptTarget(RegexScriptScope.Character, characterId)

        repository.updateScripts(target) { current -> current + script("embedded") }

        val character = database.getCharacterDao().getCharacterById(characterId)
        assertTrue(character?.extensionsJson.orEmpty().contains("vendor_extension"))
        assertEquals(
            listOf("embedded"),
            repository.getScripts(target).map { regexScript -> regexScript.id })
    }

    @Test
    fun characterSave_extractsRegexAndDeleteCascadesOwnedState() = runBlocking {
        val characterId = characterRepository.saveCharacter(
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
        repository.setCharacterAuthorized(characterId = characterId, authorized = true)

        val stored = requireNotNull(characterRepository.getCharacterById(characterId))
        assertTrue(stored.extensionsJson.contains("vendor"))
        assertTrue(!stored.extensionsJson.contains("regex_scripts"))
        assertEquals(
            listOf("embedded"),
            repository.getScripts(
                target = RegexScriptTarget(
                    RegexScriptScope.Character,
                    characterId
                )
            )
                .map { regexScript -> regexScript.id },
        )

        // 本地复制得到独立条目，原角色授权不会随之复制。
        val copyId = characterRepository.saveCharacter(stored.copy(id = 0))
        val copy = requireNotNull(characterRepository.getCharacterById(copyId))
        assertTrue(copy.regexGroupId != null && copy.regexGroupId != stored.regexGroupId)
        assertTrue(!repository.isCharacterAuthorized(copyId))
        val entries = repository.getScripts(RegexScriptTarget(RegexScriptScope.Character, copyId))
        assertEquals("embedded", entries.single().id)
        assertTrue(
            entries.single().rowId != database.getRegexScriptDao().getCharacterScripts(characterId)
                .single().rowId
        )
        characterRepository.deleteCharacter(characterId)

        assertEquals(
            emptyList<RegexScript>(),
            repository.getScripts(
                target = RegexScriptTarget(
                    RegexScriptScope.Character,
                    characterId
                )
            ),
        )
        assertTrue(!repository.isCharacterAuthorized(characterId))
    }

    /** 不同成员的规则、显式选择与角色权限互相隔离，删除组精确清理正整数引用。 */
    @Test
    fun speakerAuthorizationSharingAndGroupDeletionAreAtomic() = runBlocking {
        fun card() = Character(
            name = "Alice", avatar = "", characterTags = "[]", description = "", personality = "",
            scenario = "", firstMessages = "", examplesOfDialogue = "", postHistoryInstructions = ""
        )

        val a = characterRepository.saveCharacter(card())
        val b = characterRepository.saveCharacter(card())
        val group = database.getGroupChatSessionDao()
            .insertOrReplace(GroupChatSession(title = "g", createTime = 0, latestTime = 0))
        database.getGroupChatMemberDao().insertOrIgnoreAll(
            listOf(
                GroupChatMember(group, a, 1, true),
                GroupChatMember(group, b, 0)
            )
        )
        val ids = (1..10).map { repository.create("same", listOf(script("s$it"))) }
        val first = ids.first()
        val last = ids.last()
        suspend fun bind(id: Long, key: Long, allow: Boolean) {
            val settings = repository.settings(RegexDestination(RegexOwnerType.Character, id))
            repository.save(settings, listOf(key), allow)
        }
        bind(a, first, true)
        bind(b, last, true)
        assertEquals(first, repository.group(group, a).single().groupId)
        assertEquals(last, repository.group(group, b).single().groupId)
        assertTrue(repository.group(group, null).isEmpty())
        val stale = repository.group(group, a)

        // 显式选择不传播角色授权，使用同名组按 ID 去重。
        val settings = repository.settings(RegexDestination(RegexOwnerType.Group, group))
        repository.save(settings, listOf(last, first), true)
        assertEquals(listOf(first, last), repository.group(group, a).map { it.groupId })
        bind(a, last, false)
        assertFalse(database.hasRegexAccess(stale))
        assertTrue(repository.isCharacterAuthorized(b))
        assertEquals(listOf(last, first), repository.group(group, a).map { it.groupId })
        val story = database.getStoryDao()
            .insertOrReplace(Story(title = "story", createTime = 0, latestTime = 0))
        val target = RegexDestination(RegexOwnerType.Story, story)
        val original = repository.settings(target)
        repository.save(original, listOf(first, last), true)
        val shared = repository.catalog().single { it.id == last }
        assertEquals(2, shared.characters)
        assertEquals(2, shared.selections)
        assertEquals(4, shared.references)
        repository.delete(repository.catalog().single { it.id == first })
        assertEquals(listOf(last), repository.settings(target).ids)
        assertEquals(listOf(last), repository.settings(settings.target).ids)
        assertTrue(runCatching { repository.save(original, listOf(last), true) }.isFailure)
        repository.delete(repository.catalog().single { it.id == last })
        assertFalse(repository.isCharacterAuthorized(b))
        assertNull(characterRepository.getCharacterById(a)?.regexGroupId)
        assertTrue(repository.group(group, b).isEmpty())
    }

    /** 编辑与导入并发时，旧表单既不能覆盖新增条目，也不能复活已删除的组。 */
    @Test
    fun staleEditAndMissingDestinationCannotOverwriteEntries() = runBlocking {
        val id = repository.create("g", listOf(script("dup")))
        val target = RegexScriptTarget(RegexScriptScope.Manual, groupId = id)
        val old = repository.getScripts(target)
        val added = repository.updateScripts(target) { it + script("dup") }
        assertNotEquals(added.first().id, added.last().id)
        assertEquals(old.first().rowId, added.first().rowId)
        // 快照冲突需要重新加载，不能误报为可直接重试的存储错误。
        val stale = runCatching { repository.updateScripts(target, old) { emptyList() } }
        assertTrue(stale.exceptionOrNull() is RegexConflictException)
        assertEquals(added, repository.getScripts(target))
        repository.delete(repository.catalog().single { it.id == id })
        // 目标已删除时同样不能继续提交，更不能回退到全局。
        val missing = runCatching { repository.updateScripts(target) { it + script("bad") } }
        assertTrue(missing.exceptionOrNull() is RegexConflictException)
        assertTrue(database.getRegexScriptDao().getGlobalScripts().isEmpty())
    }

    private fun script(id: String) = RegexScript(
        id = id,
        scriptName = id,
        findRegex = "x",
        replaceString = "y",
        placement = listOf(RegexPlacement.AiResponse.value),
    )

}
