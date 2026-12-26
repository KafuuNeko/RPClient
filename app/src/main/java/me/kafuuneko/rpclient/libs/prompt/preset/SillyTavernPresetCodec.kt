package me.kafuuneko.rpclient.libs.prompt.preset

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.memory.MemoryPromptRenderer
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.regex.RegexImportResult
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.regex.array
import me.kafuuneko.rpclient.libs.regex.isSillyTavernPreset
import me.kafuuneko.rpclient.libs.regex.strictJson
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry

enum class ImportedPresetFormat { RpClient, SillyTavern, RegexScript, Unknown }
enum class SillyTavernImportStrategy { MergeIntoPreset, ExtractToWorldBook }
enum class RelativeZone { BeforeCharacter, AfterCharacter, AfterHistory, AtDepth }

data class SillyTavernCustomPromptModule(
    val identifier: String,
    val name: String,
    val content: String,
    val role: String,
    val enabled: Boolean,
    val injectionPosition: Int,
    val injectionDepth: Int,
    val injectionOrder: Int,
    val relativeZone: RelativeZone,
)

data class SillyTavernImportOptions(
    val name: String,
    val strategy: SillyTavernImportStrategy,
    val importRegex: Boolean,
    val worldBookName: String,
)

data class SillyTavernImportResult(val presetId: Long, val lorebookId: Long?, val regexCount: Int)

/** 预览与最终转换共用同一份有序内容，避免再次访问外部文档。 */
data class ParsedSillyTavernPreset(
    val name: String,
    val standard: Map<PromptType, String>,
    val modules: List<SillyTavernCustomPromptModule>,
    val regexScripts: List<RegexScript>,
) {
    /**
     * 生成相对默认值的稀疏覆盖项。
     * @param strategy 决定扩展模块是否进入固定槽位。
     * @return 按目标提示词槽位归并的覆盖文本。
     */
    fun overrides(strategy: SillyTavernImportStrategy): Map<PromptType, String> {
        val values = standard.toMutableMap()
        if (strategy == SillyTavernImportStrategy.MergeIntoPreset) {
            // 角色前后都落入主提示，保留模块相对顺序。
            val (main, post) = modules.filter { it.enabled }.partition {
                it.relativeZone == RelativeZone.BeforeCharacter || it.relativeZone == RelativeZone.AfterCharacter
            }
            fun merge(type: PromptType, items: List<SillyTavernCustomPromptModule>) {
                if (items.isEmpty()) return
                values[type] =
                    (listOfNotNull(standard[type]) + items.map { it.content }).joinToString("\n\n")
            }
            merge(PromptType.Main, main)
            // 历史之后相当于深度为零，较深的模块远离回复。
            merge(
                PromptType.PostHistory, post.sortedWith(
                    compareByDescending<SillyTavernCustomPromptModule> {
                        if (it.relativeZone == RelativeZone.AtDepth) it.injectionDepth.coerceAtLeast(
                            0
                        ) else 0
                    }.thenBy { it.injectionOrder }
                ))
        }
        return values.filter { (type, text) -> text != type.defaultValue }
    }

    /**
     * 保留全部模块及其开关，历史后的相对位置转为深度零。
     * @param lorebookId 事务中新建的配套世界书标识。
     * @return 按模块编排顺序生成的世界书条目。
     */
    fun worldBookEntries(lorebookId: Long): List<LorebookEntry> =
        modules.mapIndexed { index, module ->
            // 相对位置按编排顺序，固定深度才使用原注入权重。
            val atDepth = module.relativeZone == RelativeZone.AtDepth
            LorebookEntry(
                lorebookId = lorebookId,
                name = module.name.ifBlank { module.identifier },
                content = module.content,
                keywords = "[]",
                secondaryKeywords = "[]",
                category = "[]",
                constant = true,
                ignoreBudget = true,
                disabled = !module.enabled,
                depth = if (atDepth) module.injectionDepth.coerceAtLeast(0) else 0,
                order = if (atDepth) module.injectionOrder else index,
                // 未知消息角色按系统指令处理。
                role = when (module.role.lowercase()) {
                    "user" -> LorebookEntry.ROLE_USER
                    "assistant" -> LorebookEntry.ROLE_ASSISTANT
                    else -> LorebookEntry.ROLE_SYSTEM
                },
                position = when (module.relativeZone) {
                    RelativeZone.BeforeCharacter -> LorebookEntry.POSITION_BEFORE
                    RelativeZone.AfterCharacter -> LorebookEntry.POSITION_AFTER
                    RelativeZone.AtDepth, RelativeZone.AfterHistory -> LorebookEntry.POSITION_AT_DEPTH
                },
            )
        }
}

/**
 * SillyTavern Chat Completion 预设的纯领域解析器。
 * - 识别外部格式，按全局编排表确定开关与相对锚点。
 * - 仅解析可映射的提示和脚本，不执行宏或扩展代码。
 */
class SillyTavernPresetCodec(private val mRegexCodec: RegexScriptCodec) {
    private val mSlots = mapOf(
        "main" to PromptType.Main,
        "nsfw" to PromptType.Auxiliary,
        "jailbreak" to PromptType.PostHistory
    )
    private val mFields = mapOf(
        "impersonation_prompt" to PromptType.Impersonation,
        "new_chat_prompt" to PromptType.NewChat,
        "new_group_chat_prompt" to PromptType.NewGroupChat,
        "new_example_chat_prompt" to PromptType.NewExampleChat,
        "continue_nudge_prompt" to PromptType.ContinueNudge,
        "group_nudge_prompt" to PromptType.GroupNudge,
        "wi_format" to PromptType.WorldInfoFormat,
        "scenario_format" to PromptType.ScenarioFormat,
        "personality_format" to PromptType.PersonalityFormat,
    )

    /**
     * 预设特征优先于内嵌脚本，原生文件仍交由严格的版本化解码器校验。
     *
     * @param json 待识别的预设文件内容。
     * @return 匹配的格式，无法识别时返回 Unknown。
     */
    fun detectFormat(json: String): ImportedPresetFormat {
        val root = strictJson(json) ?: return ImportedPresetFormat.Unknown
        val obj = root.takeIf { it.isJsonObject }?.asJsonObject
        return when {
            obj?.text("format") == "rpclient.prompt-preset" -> ImportedPresetFormat.RpClient
            obj?.isSillyTavernPreset() == true -> ImportedPresetFormat.SillyTavern
            mRegexCodec.parseImport(json) is RegexImportResult.Success -> ImportedPresetFormat.RegexScript
            else -> ImportedPresetFormat.Unknown
        }
    }

    /**
     * 解析标准槽位、扩展模块和有效的配套脚本。
     * @param json 已通过文件大小及编码检查的正文。
     * @param fallbackName 缺少名称时采用的文档基础名。
     * @return 两种策略共享的预览快照。
     */
    fun parse(json: String, fallbackName: String): ParsedSillyTavernPreset {
        val root = requireNotNull(strictJson(json)?.asJsonObject) { "Invalid preset document" }
        require(root.isSillyTavernPreset()) { "Invalid SillyTavern preset" }
        // 锚点可能没有正文，必须先定位再过滤。
        val prompts = orderedPrompts(root)
        val characterMarkers = setOf("charDescription", "charPersonality", "scenario")
        val character = prompts.indexOfFirst { it.id in characterMarkers }
        val history = prompts.indexOfFirst { it.id == "chatHistory" }
        val standard = mutableMapOf<PromptType, String>()
        val modules = mutableListOf<SillyTavernCustomPromptModule>()
        prompts.forEachIndexed { index, prompt ->
            val obj = prompt.source
            val content = obj.text("content")
            if (obj.flag("marker") == true || content.isBlank()) return@forEachIndexed
            val slot = mSlots[prompt.id]
            if (slot != null) {
                if (prompt.enabled) standard[slot] = content
                return@forEachIndexed
            }
            // 固定深度优先于相对位置；ST 省略深度时默认深度为 4，缺失锚点时保守归入主提示。
            val position = obj.number("injection_position", 0)
            val defaultDepth = if (position == 1) DEFAULT_INJECTION_DEPTH else 0
            modules += SillyTavernCustomPromptModule(
                identifier = prompt.id,
                name = obj.text("name"),
                content = content,
                role = obj.text("role"),
                enabled = prompt.enabled,
                injectionPosition = position,
                injectionDepth = obj.number("injection_depth", defaultDepth),
                injectionOrder = obj.number("injection_order", 100),
                relativeZone = when {
                    position == 1 -> RelativeZone.AtDepth
                    history >= 0 && index > history -> RelativeZone.AfterHistory
                    character >= 0 && index > character -> RelativeZone.AfterCharacter
                    else -> RelativeZone.BeforeCharacter
                },
            )
        }
        // 辅助字段逐条校验，损坏的可选项不影响其余内容。
        mFields.forEach { (key, type) ->
            val value = root.text(key)
            if (value.isBlank() || value == type.defaultValue) return@forEach
            if (ImageCaptionTemplates.valid(type, value) &&
                runCatching { MemoryPromptRenderer.validate(type, value) }.isSuccess
            ) {
                standard[type] = value
            }
        }
        val scripts = root["extensions"]?.takeIf { it.isJsonObject }?.asJsonObject
            ?.array("regex_scripts")?.let(mRegexCodec::validScripts).orEmpty()
        val name = root.text("name").trim().ifBlank {
            fallbackName.trim().replace(Regex("(?i)\\.json$"), "").trim()
        }
        return ParsedSillyTavernPreset(name, standard, modules, scripts)
    }

    private data class OrderedPrompt(val id: String, val source: JsonObject, val enabled: Boolean)

    /** 优先使用全局编排；编排缺席时才默认启用未标记的正文。 */
    private fun orderedPrompts(root: JsonObject): List<OrderedPrompt> {
        val sources =
            root.array("prompts").objects().associateBy { it.text("identifier") }.toMutableMap()
        sources.remove("")
        // 只考虑带有有效数组的候选表，兼容数字和字符串形式的角色标识。
        val orders = root.array("prompt_order").objects().filter { it.array("order") != null }
        val selected = orders.firstOrNull { it.number("character_id", 0) == 100001 }
            ?: orders.firstOrNull { it.number("character_id", 0) == 100000 }
            ?: orders.lastOrNull()
        return buildList {
            selected?.array("order").objects().forEach { entry ->
                val id = entry.text("identifier")
                val source = sources.remove(id) ?: return@forEach
                add(
                    OrderedPrompt(
                        id,
                        source,
                        entry.flag("enabled") ?: source.flag("enabled") ?: false
                    )
                )
            }
            // 剩余草稿按原数组顺序追加，避免误启用未编排的指令。
            sources.forEach { (id, source) ->
                add(
                    OrderedPrompt(
                        id,
                        source,
                        source.flag("enabled") ?: (root.array("prompt_order") == null)
                    )
                )
            }
        }
    }

    private fun JsonArray?.objects() =
        this?.mapNotNull { it.takeIf { item -> item.isJsonObject }?.asJsonObject }.orEmpty()

    private fun JsonObject.text(key: String) =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()

    private fun JsonObject.flag(key: String) =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toBooleanStrictOrNull()

    private fun JsonObject.number(key: String, fallback: Int): Int {
        val raw = get(key)?.takeIf { it.isJsonPrimitive }?.asString ?: return fallback
        raw.toIntOrNull()?.let { return it }
        // 兼容脚本序列化为整数浮点的值（如 100001.0、4.0），拒绝有损小数。
        val decimal = raw.toBigDecimalOrNull() ?: return fallback
        return runCatching { decimal.intValueExact() }.getOrDefault(fallback)
    }

    private companion object {
        const val DEFAULT_INJECTION_DEPTH = 4
    }
}
