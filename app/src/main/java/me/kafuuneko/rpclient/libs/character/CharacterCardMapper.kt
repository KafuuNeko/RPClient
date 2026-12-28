package me.kafuuneko.rpclient.libs.character

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.utils.toJsonString

/**
 * Tavern 角色卡 JSON 与本地实体之间的兼容映射器。
 *
 * 支持 V1/V2 导入，导出统一生成 V2；第三方 extensions 和世界书原始字段
 * 会尽可能保留，避免一次导入导出破坏本项目尚未支持的配置。
 */
class CharacterCardMapper(
    private val mGson: Gson,
    private val mRegexCodec: RegexScriptCodec = RegexScriptCodec(mGson)
) {
    /**
     * 解析 Tavern 生态角色卡 JSON。
     *
     * V2 卡片使用根节点 data；旧 V1 卡片直接把角色字段放在根节点。
     * 未识别的 extensions 会原样保存，确保导入再导出时不破坏第三方工具字段。
     */
    fun parseCharacter(
        json: String,
        avatar: String = "",
        characterLorebookId: Long = 0L
    ): CharacterCardImport {
        val root = JsonParser.parseString(json).asJsonObject
        return parseCharacter(root, avatar, characterLorebookId)
    }

    /** ZIP 可能夹带清单和世界书。显式卡片格式或旧版角色字段才能作为批量导入候选。 */
    internal fun parseArchiveCharacter(root: JsonObject): CharacterCardImport {
        val data = root.optJsonObject("data")
        val fields = data ?: root
        val named = fields.hasString("name") || (data == null && fields.hasString("char_name"))
        // 明示格式优先；无格式标记时需有角色字段，另兼容仅含名称与描述的精简旧卡。
        val recognized = if (root.has("spec")) {
            data != null && root.optString("spec") in ARCHIVE_CARD_SPECS
        } else {
            val minimalCard =
                fields.size() == 2 && fields.hasString("name") && fields.hasString("description")
            !fields.has("entries") && (minimalCard || ARCHIVE_CHARACTER_FIELDS.any {
                fields.hasString(
                    it
                )
            })
        }
        require(named && recognized) { "Not a character card" }
        return parseCharacter(root, avatar = "", characterLorebookId = 0L)
    }

    private fun JsonObject.hasString(key: String): Boolean =
        get(key)?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } == true

    private fun parseCharacter(
        root: JsonObject,
        avatar: String,
        characterLorebookId: Long
    ): CharacterCardImport {
        val data = root.optJsonObject("data")
        // 新版扩展内的正则另行落库，旧版根字段继续使用其历史别名。
        return if (data != null) {
            val character = data.toCharacter(avatar, characterLorebookId)
            val regexExtraction =
                mRegexCodec.extractFromCharacterExtensions(character.extensionsJson)
            CharacterCardImport(
                character = character.copy(extensionsJson = regexExtraction.extensionsJson),
                embeddedLorebook = data.optJsonObject("character_book")?.toLorebookImport(),
                regexScripts = regexExtraction.scripts,
            )
        } else {
            CharacterCardImport(
                character = root.toV1Character(avatar, characterLorebookId),
                embeddedLorebook = null,
                regexScripts = emptyList(),
            )
        }
    }

    /** 将本地角色及其可选绑定世界书导出为 Character Card V2 JSON。 */
    fun toV2Json(
        character: Character,
        lorebook: Lorebook? = null,
        entries: List<LorebookEntry> = emptyList(),
        regexScripts: List<RegexScript> = emptyList(),
    ): String {
        // 组装 V2 规范中的 data 节点基础字段
        val data = JsonObject()
        data.addProperty("name", character.name)
        data.addProperty("description", character.description)
        data.addProperty("personality", character.personality)
        data.addProperty("scenario", character.scenario)
        data.addProperty(
            "first_mes",
            character
                .getFirstMessageList()
                .firstOrNull()
                .orEmpty(),
        )
        data.addProperty("mes_example", character.examplesOfDialogue)
        data.addProperty("creator_notes", character.creatorNotes)
        data.addProperty("system_prompt", character.systemPrompt)
        data.addProperty("post_history_instructions", character.postHistoryInstructions)
        data.add("alternate_greetings", parseArrayOrEmpty(character.alternateGreetings))
        data.add("tags", parseArrayOrEmpty(character.characterTags))
        data.addProperty("creator", character.creator)
        data.addProperty("character_version", character.characterVersion)

        // 注入角色作用域正则脚本与 Depth Prompt 扩展属性
        val extensionsWithRegex = mRegexCodec.injectIntoCharacterExtensions(
            json = character.extensionsJson,
            scripts = regexScripts,
        )
        data.add(
            "extensions",
            parseObjectOrEmpty(extensionsWithRegex).withDepthPrompt(character),
        )

        // 嵌入绑定的专属世界书（若存在）
        if (lorebook != null) {
            data.add("character_book", lorebook.toCharacterBook(entries))
        }

        // 包装根节点 spec 与 spec_version
        val root = JsonObject()
        root.addProperty("spec", "chara_card_v2")
        root.addProperty("spec_version", "2.0")
        root.add("data", data)
        return mGson.toJson(root)
    }

    /** 将 V2 data 节点解析映射为本地 Character 实体。 */
    private fun JsonObject.toCharacter(
        avatar: String,
        characterLorebookId: Long,
    ): Character {
        val extensions = optJsonObject("extensions") ?: JsonObject()
        val depthPrompt = extensions.optJsonObject("depth_prompt") ?: JsonObject()
        val firstMes = optString("first_mes")
        val alternates = getAsJsonArray("alternate_greetings")?.toStringList().orEmpty()
        return Character(
            name = optString("name"),
            avatar = avatar,
            characterTags = mGson.toJsonString(getAsJsonArray("tags")?.toStringList().orEmpty()),
            description = optString("description"),
            creatorNotes = optString("creator_notes"),
            personality = optString("personality"),
            scenario = optString("scenario"),
            firstMessages = listOf(firstMes).filter { it.isNotBlank() }.joinToString("<START>"),
            examplesOfDialogue = optString("mes_example"),
            postHistoryInstructions = optString("post_history_instructions"),
            systemPrompt = optString("system_prompt"),
            creator = optString("creator"),
            characterVersion = optString("character_version"),
            alternateGreetings = mGson.toJsonString(alternates),
            extensionsJson = mGson.toJson(extensions),
            depthPromptPrompt = depthPrompt.optString("prompt"),
            depthPromptDepth = depthPrompt.optInt(name = "depth", default = 4),
            depthPromptRole = depthPrompt.optRole("role"),
            characterLorebookId = characterLorebookId,
        )
    }

    /** 将旧版 V1 根节点格式解析映射为本地 Character 实体。 */
    private fun JsonObject.toV1Character(
        avatar: String,
        characterLorebookId: Long,
    ): Character {
        return Character(
            name = optString("name").ifBlank { optString("char_name") },
            avatar = avatar,
            characterTags = mGson.toJsonString(getAsJsonArray("tags")?.toStringList().orEmpty()),
            description = optString("description").ifBlank { optString("char_persona") },
            creatorNotes = optString("creatorcomment").ifBlank { optString("creator_notes") },
            personality = optString("personality"),
            scenario = optString("scenario").ifBlank { optString("world_scenario") },
            firstMessages = optString("first_mes").ifBlank { optString("char_greeting") },
            examplesOfDialogue = optString("mes_example").ifBlank { optString("example_dialogue") },
            postHistoryInstructions = "",
            creator = optString("creator"),
            characterLorebookId = characterLorebookId,
        )
    }

    /** 将嵌入的 character_book 节点解析为独立的世界书导入模型。 */
    private fun JsonObject.toLorebookImport(): CharacterBookImport {
        val name = optString("name")
        val lorebook = Lorebook(
            name = name,
            description = optString("description"),
            scanDepth = optInt(name = "scan_depth", default = 2),
            tokenBudget = optInt(name = "token_budget", default = 0),
            recursiveScanning = optBoolean(name = "recursive_scanning", default = false),
            extensionsJson = mGson.toJson(optJsonObject("extensions") ?: JsonObject()),
        )
        val entries = getAsJsonArray("entries")?.mapIndexed { index, element ->
            val entry = element.asJsonObject
            entry.toLorebookEntry(index)
        }.orEmpty()
        return CharacterBookImport(lorebook, entries)
    }

    /** 将单条 JSON 条目映射为本地 LorebookEntry 实体。 */
    private fun JsonObject.toLorebookEntry(index: Int): LorebookEntry {
        val extensions = optJsonObject("extensions") ?: JsonObject()
        // 优先从 extensions 读取 SillyTavern 高级特性字段
        val constant = optBoolean(name = "constant", default = false)
        return LorebookEntry(
            lorebookId = 0L,
            name = optString("name").ifBlank { optString("comment") },
            keywords = mGson.toJsonString(getAsJsonArray("keys")?.toStringList().orEmpty()),
            secondaryKeywords = mGson.toJsonString(
                getAsJsonArray("secondary_keys")?.toStringList().orEmpty()
            ),
            constant = constant,
            vectorized = !constant && vectorStrategy(extensions, embedded = true),
            order = optInt("insertion_order", optInt("priority", index)),
            depth = extensions.optInt(name = "depth", default = 4),
            category = "[]",
            content = optString("content"),
            disabled = !optBoolean(name = "enabled", default = true),
            position = extensions.optInt("position", optPosition()),
            role = extensions.optRole("role"),
            probability = extensions.optInt(name = "probability", default = 100),
            ignoreBudget = extensions.optBoolean(name = "ignore_budget", default = false),
            scanDepth = extensions.optNullableInt("scan_depth"),
            selectiveLogic = extensions.optInt("selectiveLogic", LorebookEntry.LOGIC_AND_ANY),
            matchWholeWords = extensions.optNullableBoolean("match_whole_words"),
            caseSensitive = if (has("case_sensitive")) optBoolean(
                name = "case_sensitive",
                default = false
            ) else extensions.optNullableBoolean("case_sensitive"),
            useGroupScoring = extensions.optBoolean(name = "use_group_scoring", default = false),
            group = extensions.optString("group"),
            groupOverride = extensions.optBoolean(name = "group_override", default = false),
            groupWeight = extensions.optNullableInt("group_weight"),
            preventRecursion = extensions.optBoolean(name = "prevent_recursion", default = false),
            delayUntilRecursion = extensions.optBoolean(
                name = "delay_until_recursion",
                default = false
            ),
            sticky = extensions.optNullableInt("sticky"),
            cooldown = extensions.optNullableInt("cooldown"),
            delay = extensions.optNullableInt("delay"),
            outletName = extensions.optString("outlet_name"),
            triggers = mGson.toJsonString(
                extensions.getAsJsonArray("triggers")?.toStringList().orEmpty()
            ),
            matchPersonaDescription = extensions.optBoolean(
                name = "match_persona_description",
                default = false
            ),
            matchCharacterDescription = extensions.optBoolean(
                name = "match_character_description",
                default = false
            ),
            matchCharacterPersonality = extensions.optBoolean(
                name = "match_character_personality",
                default = false
            ),
            matchCharacterDepthPrompt = extensions.optBoolean(
                name = "match_character_depth_prompt",
                default = false
            ),
            matchScenario = extensions.optBoolean(name = "match_scenario", default = false),
            matchCreatorNotes = extensions.optBoolean(
                name = "match_creator_notes",
                default = false
            ),
            extensionsJson = mGson.toJson(extensions),
            rawJson = mGson.toJson(this),
        )
    }

    /** 将世界书实体转换为 V2 character_book 节点。 */
    private fun Lorebook.toCharacterBook(entries: List<LorebookEntry>): JsonObject {
        val book = JsonObject()
        book.addProperty("name", name)
        book.addProperty("description", description)
        book.addProperty("scan_depth", scanDepth)
        // 0 是本地“跟随全局”哨兵值，导出时省略以免第三方客户端将其解释成零预算。
        if (tokenBudget > 0) book.addProperty("token_budget", tokenBudget)
        book.addProperty("recursive_scanning", recursiveScanning)
        book.add("extensions", parseObjectOrEmpty(extensionsJson))
        val array = JsonArray()
        entries.forEach { array.add(it.toCharacterBookEntry()) }
        book.add("entries", array)
        return book
    }

    /** 将世界书条目实体转换为 character_book.entries 节点元素。 */
    private fun LorebookEntry.toCharacterBookEntry(): JsonObject {
        val entry = parseObjectOrEmpty(rawJson)
        entry.remove("vectorized")
        entry.remove("case_sensitive")
        entry.add("keys", parseArrayOrEmpty(keywords))
        entry.addProperty("content", content)
        entry.add("extensions", toExtensions())
        entry.addProperty("enabled", !disabled)
        entry.addProperty("insertion_order", order)
        caseSensitive?.let { entry.addProperty("case_sensitive", it) }
        entry.addProperty("name", name)
        entry.addProperty("priority", order)
        entry.addProperty("id", id)
        entry.addProperty("comment", name)
        entry.addProperty("selective", getSecondaryKeywordList().isNotEmpty())
        entry.add("secondary_keys", parseArrayOrEmpty(secondaryKeywords))
        entry.syncKeywordAlias(alias = "key", current = "keys")
        entry.syncKeywordAlias(alias = "keysecondary", current = "secondary_keys")
        entry.addProperty("constant", constant)
        entry.addProperty(
            "position",
            if (position == LorebookEntry.POSITION_BEFORE) "before_char" else "after_char"
        )
        return entry
    }

    /** 将条目的全量高级属性序列化为 extensions 节点。 */
    private fun LorebookEntry.toExtensions(): JsonObject {
        val extensions = parseObjectOrEmpty(extensionsJson)
        // 在保留原 extensions 的基础上覆盖当前 App 已支持的字段，避免导出旧值。
        extensions.addProperty("vectorized", vectorized && !constant)
        extensions.addProperty("position", position)
        extensions.addProperty("depth", depth)
        extensions.addProperty("role", role)
        extensions.addProperty("probability", probability)
        extensions.addProperty("ignore_budget", ignoreBudget)
        extensions.addProperty("selectiveLogic", selectiveLogic)
        // 显式清空已支持字段，不能从历史 extensions 中重新带回旧值。
        extensions.addProperty("scan_depth", scanDepth)
        extensions.addProperty("match_whole_words", matchWholeWords)
        extensions.addProperty("case_sensitive", caseSensitive)
        extensions.addProperty("use_group_scoring", useGroupScoring)
        extensions.addProperty("group", group)
        extensions.addProperty("group_override", groupOverride)
        extensions.addProperty("group_weight", groupWeight)
        extensions.addProperty("prevent_recursion", preventRecursion)
        extensions.addProperty("delay_until_recursion", delayUntilRecursion)
        extensions.addProperty("sticky", sticky)
        extensions.addProperty("cooldown", cooldown)
        extensions.addProperty("delay", delay)
        extensions.addProperty("outlet_name", outletName)
        extensions.add("triggers", parseArrayOrEmpty(triggers))
        extensions.addProperty("match_character_description", matchCharacterDescription)
        extensions.addProperty("match_persona_description", matchPersonaDescription)
        extensions.addProperty("match_character_personality", matchCharacterPersonality)
        extensions.addProperty("match_character_depth_prompt", matchCharacterDepthPrompt)
        extensions.addProperty("match_scenario", matchScenario)
        extensions.addProperty("match_creator_notes", matchCreatorNotes)
        return extensions
    }

    private fun JsonObject.withDepthPrompt(character: Character): JsonObject {
        val depthPrompt = optJsonObject("depth_prompt") ?: JsonObject()
        depthPrompt.addProperty("prompt", character.depthPromptPrompt)
        depthPrompt.addProperty("depth", character.depthPromptDepth)
        depthPrompt.addProperty(
            "role",
            when (character.depthPromptRole) {
                LorebookEntry.ROLE_USER -> "user"
                LorebookEntry.ROLE_ASSISTANT -> "assistant"
                else -> "system"
            },
        )
        add("depth_prompt", depthPrompt)
        return this
    }

    private fun JsonObject.optPosition(): Int {
        return when (optString("position")) {
            "before_char" -> LorebookEntry.POSITION_BEFORE
            "after_char" -> LorebookEntry.POSITION_AFTER
            else -> LorebookEntry.POSITION_AFTER
        }
    }

    private fun JsonObject.optRole(name: String): Int {
        return when (val value = get(name)?.takeIf { !it.isJsonNull }) {
            null -> LorebookEntry.ROLE_SYSTEM
            else -> when {
                value.isJsonPrimitive && value.asJsonPrimitive.isNumber -> value.asInt.coerceIn(
                    minimumValue = 0,
                    maximumValue = 2,
                )

                value.asString.equals(other = "user", ignoreCase = true) -> LorebookEntry.ROLE_USER
                value.asString.equals(
                    other = "assistant",
                    ignoreCase = true
                ) -> LorebookEntry.ROLE_ASSISTANT

                else -> LorebookEntry.ROLE_SYSTEM
            }
        }
    }

    private fun JsonObject.optJsonObject(name: String): JsonObject? {
        val element = get(name) ?: return null
        return if (element.isJsonNull) null else element.asJsonObject
    }

    private fun JsonObject.optString(name: String): String {
        return get(name)?.takeIf { !it.isJsonNull }?.asString.orEmpty()
    }

    private fun JsonObject.optInt(name: String, default: Int): Int {
        return runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asInt }.getOrNull()
            ?: default
    }

    private fun JsonObject.optNullableInt(name: String): Int? {
        return runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asInt }.getOrNull()
    }

    private fun JsonObject.optBoolean(name: String, default: Boolean): Boolean {
        return runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asBoolean }.getOrNull()
            ?: default
    }

    private fun JsonObject.optNullableBoolean(name: String): Boolean? {
        return runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asBoolean }.getOrNull()
    }

    private fun JsonArray.toStringList(): List<String> {
        return mapNotNull { element -> element.takeIf { element -> !element.isJsonNull }?.asString }
    }

    private fun parseArrayOrEmpty(json: String): JsonArray {
        return runCatching { JsonParser.parseString(json).asJsonArray }.getOrDefault(JsonArray())
    }

    private fun parseObjectOrEmpty(json: String): JsonObject {
        return runCatching { JsonParser.parseString(json).asJsonObject }.getOrDefault(JsonObject())
    }

    private companion object {
        val ARCHIVE_CARD_SPECS = setOf("chara_card_v2", "chara_card_v3")
        val ARCHIVE_CHARACTER_FIELDS = setOf(
            "char_name", "personality", "scenario", "first_mes", "mes_example",
            "char_persona", "world_scenario", "char_greeting", "example_dialogue"
        )
    }
}

/** 角色卡导入的聚合结果，嵌入世界书尚未写入数据库。 */
data class CharacterCardImport(
    /** 当前状态或操作关联的角色数据。 */
    val character: Character,
    /** 角色卡中内嵌的世界书数据。 */
    val embeddedLorebook: CharacterBookImport?,
    /** 当前对象关联或允许执行的正则脚本列表。 */
    val regexScripts: List<RegexScript> = emptyList()
)

/** 从角色卡或独立文件解析出的、尚未持久化的世界书数据。 */
data class CharacterBookImport(
    /** 当前流程处理的世界书数据。 */
    val lorebook: Lorebook,
    /** 当前分组、请求或结果包含的条目列表。 */
    val entries: List<LorebookEntry>
)
