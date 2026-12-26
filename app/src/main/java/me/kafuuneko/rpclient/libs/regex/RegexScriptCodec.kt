package me.kafuuneko.rpclient.libs.regex

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader

/**
 * SillyTavern Regex 脚本 JSON 编解码器。
 *
 * 解析时保存完整原始对象，序列化时只覆盖当前模型认识的字段，从而保留第三方扩展字段。
 */
class RegexScriptCodec(
    private val mGson: Gson
) {
    /**
     * 从角色扩展中提取 Regex 脚本，并返回移除已识别字段后的扩展 JSON。
     *
     * 无法解析的扩展保持原样，避免迁移或角色编辑误删第三方数据。
     */
    fun extractFromCharacterExtensions(json: String): RegexExtensionsExtraction {
        val extensions = runCatching {
            JsonParser.parseString(json).asJsonObject.deepCopy()
        }.getOrNull() ?: return RegexExtensionsExtraction(
            scripts = emptyList(),
            extensionsJson = json,
            hadRegexScripts = false,
        )
        val regexElement = extensions.remove(REGEX_SCRIPTS_KEY)
        val scripts = regexElement
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray?.let(::validScripts)
            .orEmpty()
        // 损坏字段按未提供处理，不能把解析失败误认为显式解绑。
        if (regexElement != null && (!regexElement.isJsonArray || (scripts.isEmpty() && regexElement.asJsonArray.size() > 0))) {
            return RegexExtensionsExtraction(
                scripts = emptyList(),
                extensionsJson = json,
                hadRegexScripts = false
            )
        }
        return RegexExtensionsExtraction(
            scripts = scripts,
            extensionsJson = mGson.toJson(extensions),
            hadRegexScripts = regexElement != null,
        )
    }

    /** 将 Room 中的角色脚本临时注入扩展 JSON，供角色卡导出使用。 */
    fun injectIntoCharacterExtensions(
        json: String,
        scripts: List<RegexScript>,
    ): String {
        val extensions = runCatching {
            JsonParser.parseString(json).asJsonObject.deepCopy()
        }.getOrDefault(JsonObject())
        extensions.add(
            REGEX_SCRIPTS_KEY,
            JsonParser.parseString(toJson(scripts)).asJsonArray,
        )
        return mGson.toJson(extensions)
    }

    /**
     * 外部文件必须有有效查找式，包装数组优先于同级脚本字段。
     *
     * @param json 待导入的 JSON 文本。
     * @return 解析后的脚本或用于提示用户的格式判定结果。
     */
    fun parseImport(json: String): RegexImportResult {
        val root = strictJson(json) ?: return RegexImportResult.InvalidFormat
        val obj = root.takeIf { it.isJsonObject }?.asJsonObject
        if (obj?.isSillyTavernPreset() == true) return RegexImportResult.SillyTavernPresetDetected
        if (obj?.has("spec") == true && obj.has("data")) return RegexImportResult.InvalidFormat
        // 跳过空包装，但保留实际选中数组里的无效计数。
        val arrays = listOfNotNull(
            root.takeIf { it.isJsonArray }?.asJsonArray,
            obj?.array(REGEX_SCRIPTS_KEY), obj?.get("extensions")?.takeIf { it.isJsonObject }
                ?.asJsonObject?.array(REGEX_SCRIPTS_KEY))
        for (array in arrays) {
            val valid = validScripts(array)
            if (valid.isNotEmpty()) return RegexImportResult.Success(
                valid,
                array.size() - valid.size
            )
        }
        return parseExternalScript(root)?.let { RegexImportResult.Success(listOf(it)) }
            ?: RegexImportResult.InvalidFormat
    }

    /**
     * 单条导出使用酒馆对象，组导出仍为数组。
     *
     * @param script 待导出的单条脚本。
     * @return 带缩进的脚本 JSON 对象文本。
     */
    fun toObject(script: RegexScript): String =
        mGson.newBuilder().setPrettyPrinting().create().toJson(script.toJsonObject())

    /** 预设内的坏条目不应阻塞其余脚本。 */
    internal fun validScripts(array: JsonArray): List<RegexScript> =
        array.mapNotNull(::parseExternalScript)

    private fun parseExternalScript(element: JsonElement): RegexScript? {
        val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val find = obj["findRegex"] ?: return null
        if (!find.isJsonPrimitive || !find.asJsonPrimitive.isString || find.asString.isBlank()) return null
        val placement = obj["placement"]
        if (placement != null && !placement.isJsonNull && !placement.isJsonArray) return null
        return runCatching { obj.toScript() }.getOrNull()
    }

    /** 历史角色卡和备份数组保留旧字段容错，单条对象仍需通过脚本校验。 */
    fun parseList(json: String): List<RegexScript> {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
        if (!root.isJsonArray) return listOfNotNull(parseExternalScript(root))
        return root.asJsonArray.mapNotNull { element ->
            runCatching { element.asJsonObject.toScript() }.getOrNull()
        }
    }

    /** 将脚本列表导出为 SillyTavern 兼容数组，可选人类可读格式。 */
    fun toJson(scripts: List<RegexScript>, pretty: Boolean = false): String {
        val array = JsonArray()
        scripts.forEach { array.add(it.toJsonObject()) }
        return if (pretty) {
            mGson
                .newBuilder()
                .setPrettyPrinting()
                .create()
                .toJson(array)
        } else {
            mGson.toJson(array)
        }
    }

    /** 将 JSON 对象映射为领域模型，并保存原对象供后续无损导出。 */
    private fun JsonObject.toScript(): RegexScript {
        return RegexScript(
            id = optString("id"),
            scriptName = optString("scriptName"),
            findRegex = optString("findRegex"),
            replaceString = optString("replaceString"),
            trimStrings = optStringArray("trimStrings"),
            placement = optIntArray("placement"),
            disabled = optBoolean("disabled"),
            markdownOnly = optBoolean("markdownOnly"),
            promptOnly = optBoolean("promptOnly"),
            runOnEdit = optBoolean("runOnEdit"),
            substituteRegex = optInt("substituteRegex", RegexFindMacroMode.Disabled.value),
            minDepth = optNullableInt("minDepth"),
            maxDepth = optNullableInt("maxDepth"),
            rawJson = mGson.toJson(this),
        )
    }

    /** 在原始 JSON 上覆盖已知字段，避免编辑后丢失未知扩展。 */
    private fun RegexScript.toJsonObject(): JsonObject {
        val output = runCatching {
            JsonParser.parseString(rawJson).asJsonObject.deepCopy()
        }.getOrDefault(JsonObject())
        // 外部文件可能带入与本地关联同名的字段，独立导出不传播这些标识或权限。
        listOf(
            "rowId",
            "groupId",
            "regexGroupId",
            "characterId",
            "presetId",
            "authorized"
        ).forEach { output.remove(it) }
        output.addProperty("id", id)
        output.addProperty("scriptName", scriptName)
        output.addProperty("findRegex", findRegex)
        output.addProperty("replaceString", replaceString)
        output.add("trimStrings", JsonArray().apply { trimStrings.forEach(::add) })
        output.add("placement", JsonArray().apply { placement.forEach(::add) })
        output.addProperty("disabled", disabled)
        output.addProperty("markdownOnly", markdownOnly)
        output.addProperty("promptOnly", promptOnly)
        output.addProperty("runOnEdit", runOnEdit)
        output.addProperty("substituteRegex", substituteRegex)
        if (minDepth == null) output.add("minDepth", null) else output.addProperty(
            "minDepth",
            minDepth
        )
        if (maxDepth == null) output.add("maxDepth", null) else output.addProperty(
            "maxDepth",
            maxDepth
        )
        return output
    }

    private fun JsonObject.optString(name: String): String =
        get(name)?.takeIf { !it.isJsonNull }?.asString.orEmpty()

    private fun JsonObject.optBoolean(name: String): Boolean =
        runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asBoolean }.getOrNull()
            ?: false

    private fun JsonObject.optInt(name: String, default: Int): Int =
        runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asInt }.getOrNull()
            ?: default

    private fun JsonObject.optNullableInt(name: String): Int? =
        runCatching { get(name)?.takeIf { element -> !element.isJsonNull }?.asInt }.getOrNull()

    private fun JsonObject.optStringArray(name: String): List<String> =
        runCatching {
            getAsJsonArray(name).mapNotNull { element -> element.takeIf { value -> !value.isJsonNull }?.asString }
        }.getOrDefault(emptyList())

    private fun JsonObject.optIntArray(name: String): List<Int> =
        runCatching {
            getAsJsonArray(name).mapNotNull { element ->
                runCatching { element.takeIf { value -> !value.isJsonNull }?.asInt }.getOrNull()
            }
        }.getOrDefault(emptyList())

    private companion object {
        const val REGEX_SCRIPTS_KEY = "regex_scripts"
    }
}

/** 角色扩展 Regex 字段的提取结果。 */
data class RegexExtensionsExtraction(
    /** 当前页面或流程可使用的正则脚本列表。 */
    val scripts: List<RegexScript>,
    /** 用于兼容第三方格式的扩展字段 JSON。 */
    val extensionsJson: String,
    /** 角色卡扩展中是否包含正则脚本字段。 */
    val hadRegexScripts: Boolean
)

/** 外部文件的分类结果，成功时保证至少有一条合法脚本。 */
sealed interface RegexImportResult {
    data class Success(val scripts: List<RegexScript>, val invalid: Int = 0) : RegexImportResult
    data object SillyTavernPresetDetected : RegexImportResult
    data object InvalidFormat : RegexImportResult
}

/** 外部脚本与预设共用严格的单文档边界，避免宽松解析接受非 JSON 片段。 */
internal fun strictJson(json: String): JsonElement? = runCatching {
    JsonReader(StringReader(json)).use { reader ->
        reader.strictness = Strictness.STRICT
        JsonParser.parseReader(reader).takeIf { reader.peek() == JsonToken.END_DOCUMENT }
    }
}.getOrNull()

/** 仅接受真实数组，忽略类型不匹配的可选扩展。 */
internal fun JsonObject.array(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

/** 预设和脚本入口使用相同的格式特征，避免互相误导。 */
internal fun JsonObject.isSillyTavernPreset(): Boolean {
    val prompts = array("prompts") ?: return false
    return array("prompt_order") != null || prompts.any {
        it.isJsonObject && it.asJsonObject["identifier"]?.let { id ->
            id.isJsonPrimitive && id.asJsonPrimitive.isString
        } == true
    }
}
