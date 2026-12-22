package me.kafuuneko.rpclient.libs.agent.connection

import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.requireConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Selector
import java.net.URLDecoder

/** 每个结果节点独立提取字段。空字段选择器引用结果自身，空属性名表示可见文本。 */
data class HtmlExtraction(
    val item: String,
    val fields: Map<String, HtmlField>,
    val empty: String = "",
    val challenge: String = "",
)

data class HtmlField(
    val selector: String = "",
    val attribute: String = "",
    val transforms: List<FieldTransform> = emptyList(),
)

/** 按声明顺序转换字符串。带参数操作只消费常量，不执行脚本或发起请求。 */
@Keep
enum class FieldOperation(val takesArgument: Boolean = false) {
    Trim, ResolveUrl, QueryParam(true), Unwrap(true), UrlDecode, StripHtml, Fallback(true)
}

data class FieldTransform(val op: FieldOperation, val argument: String = "")

/**
 * 解析受限的 HTML 映射，直接生成 HTTP 工具的列表投影。
 * - 保存、导入和派发使用相同的规则校验。
 * - 按最终响应路径解析相对链接，不接受页面声明的跨站 base。
 */
internal object HtmlExtractionCodec {
    private val mParam = Regex("""[\w.-]{1,64}""")

    /**
     * 对所有嵌套节点拒绝未知字段和类型转换。
     *
     * @param value 待解析的 HTML 提取配置。
     * @return 校验后的列表与字段提取规则。
     */
    fun decode(value: JsonObject): HtmlExtraction {
        // 每个字段独立限制转换链长度，避免导入配置造成无界的重复解析。
        val selectors = setOf("item", "empty", "challenge")
        checkKeys(value, selectors + "fields")
        ToolConfigValues.validate(value = value, strings = selectors, objects = setOf("fields"))
        val fields = value.getAsJsonObject("fields")
        require(fields.size() in 1..32)
        val rules = fields.entrySet().associate { (name, raw) ->
            require(name.isNotBlank() && name.length <= 64)
            val field = raw.asJsonObject
            checkKeys(field, setOf("selector", "attribute", "transforms"))
            ToolConfigValues.validate(
                value = field,
                strings = setOf("selector", "attribute"),
                arrays = setOf("transforms")
            )
            val attribute = field["attribute"]?.asString.orEmpty()
            require(attribute.isEmpty() || HtmlSelectors.publicAttribute(attribute))
            val steps = field.getAsJsonArray("transforms")
            require(steps == null || steps.size() <= 8)
            name to HtmlField(
                selector = selector(field, "selector"),
                attribute = attribute,
                transforms = steps?.map { transform(it.asJsonObject) }.orEmpty()
            )
        }
        // 空结果和验证页必须由独立标志识别，避免结构失效时返回空列表。
        return HtmlExtraction(
            item = selector(value, "item", required = true),
            fields = rules,
            empty = selector(value, "empty"),
            challenge = selector(value, "challenge")
        )
    }

    private fun checkKeys(value: JsonObject, allowed: Set<String>) {
        require(allowed.containsAll(value.keySet()))
    }

    private fun selector(value: JsonObject, key: String, required: Boolean = false): String {
        val css = value[key]?.asString.orEmpty()
        requireConfig(
            condition = (!required && css.isEmpty()) || HtmlSelectors.valid(
                css,
                allowExclusion = true
            ),
            code = ToolErrorCode.INVALID_SELECTOR, message = "Invalid CSS selector"
        )
        return css
    }

    private fun transform(value: JsonObject): FieldTransform {
        val keys = setOf("op", "argument")
        checkKeys(value, keys)
        ToolConfigValues.validate(value = value, strings = keys)
        val op = FieldOperation.valueOf(value["op"].asString)
        val argument = value["argument"]?.asString.orEmpty()
        require(argument.length <= 256 && if (op.takesArgument) argument.isNotBlank() else argument.isEmpty())
        if (op == FieldOperation.QueryParam) require(mParam.matches(argument))
        if (op == FieldOperation.Unwrap) {
            val wrapper = requireNotNull(argument.toHttpUrlOrNull())
            require(wrapper.username.isEmpty() && wrapper.password.isEmpty() && wrapper.fragment == null)
            require(mParam.matches(wrapper.query.orEmpty()))
        }
        return FieldTransform(op, argument)
    }

    /**
     * 导出有序的转换步骤，省略未声明的可选规则。
     *
     * @param rules 已验证的 HTML 提取规则。
     * @return 可导出的结构化配置。
     */
    fun encode(rules: HtmlExtraction): JsonObject = JsonObject().apply {
        addProperty("item", rules.item)
        if (rules.empty.isNotEmpty()) addProperty("empty", rules.empty)
        if (rules.challenge.isNotEmpty()) addProperty("challenge", rules.challenge)
        // 只持久化声明式数据，字段名直接作为最终输出键。
        val fields = JsonObject()
        rules.fields.forEach { (key, field) ->
            fields.add(key, JsonObject().apply {
                if (field.selector.isNotEmpty()) addProperty("selector", field.selector)
                if (field.attribute.isNotEmpty()) addProperty("attribute", field.attribute)
                if (field.transforms.isNotEmpty()) add("transforms", JsonArray().apply {
                    field.transforms.forEach { step ->
                        add(JsonObject().apply {
                            addProperty("op", step.op.name)
                            if (step.argument.isNotEmpty()) addProperty("argument", step.argument)
                        })
                    }
                })
            })
        }
        add("fields", fields)
    }

    /**
     * 按声明的 HTML 规则提取完整记录。
     *
     * @param payload 远端返回的网页内容。
     * @param rules 列表定位与字段转换规则。
     * @param search 是否按搜索结果处理页面状态。
     * @return 只包含声明字段的列表，供通用分页器按完整记录切片。
     */
    fun extract(payload: ToolHttpPayload, rules: HtmlExtraction, search: Boolean): JsonArray {
        val document = Jsoup.parse(payload.text)
        if (rules.challenge.isNotEmpty() && document.selectFirst(rules.challenge) != null) {
            throw ToolHttpException(ToolErrorCode.HTTP_RATE_LIMITED)
        }
        HtmlSelectors.clean(document)
        val base = payload.finalUrl?.toHttpUrlOrNull()
        val result = JsonArray()
        val selectors = rules.fields.mapValues { (_, f) ->
            f.selector.takeIf(String::isNotEmpty)?.let(Selector::evaluatorOf)
        }
        // 限制宽泛选择器和嵌套节点引发的结果放大。未匹配页面不得当作空结果。
        var remaining = HttpToolConnection.MAX_RESPONSE_BYTES
        val rows = document.selectStream(rules.item).iterator()
        if (!rows.hasNext() && rules.empty.isNotEmpty() && document.selectFirst(rules.empty) != null) return result
        var count = 0
        for (row in rows) {
            if (++count > 1024) throw ToolHttpException(ToolErrorCode.HTTP_RESPONSE_TOO_LARGE)
            val record = JsonObject()
            for ((name, field) in rules.fields) {
                val selector = selectors[name]
                val node = if (selector == null) row else row.selectFirst(selector)
                val value = extractField(node, field, base) ?: continue
                remaining -= name.length + value.length
                if (remaining < 0) throw ToolHttpException(ToolErrorCode.HTTP_RESPONSE_TOO_LARGE)
                record.addProperty(name, value)
            }
            // 链接提取失败时跳过整条，防止只剩标题的广告或占位项占用分页预算。
            if (record.size() > 0 && (!search || record.has("url"))) result.add(record)
        }
        if (result.isEmpty) throw ToolHttpException(ToolErrorCode.HTTP_MAPPING_MISSING)
        return result
    }

    /** 单字段缺失或解码失败不会破坏其他结果，后续回退操作仍可提供默认值。 */
    private fun extractField(node: Element?, field: HtmlField, base: HttpUrl?): String? {
        var value =
            if (field.attribute.isEmpty()) node?.text().orEmpty() else node?.attr(field.attribute)
                .orEmpty()
        for ((op, argument) in field.transforms) {
            if (value.isBlank() && op != FieldOperation.Fallback) continue
            // OkHttp 已对查询参数解码，避免对目标链接中的编码字符再次解码。
            value = when (op) {
                FieldOperation.Trim -> value.trim()
                FieldOperation.ResolveUrl -> safeUrl(
                    base?.resolve(value) ?: value.toHttpUrlOrNull()
                )

                FieldOperation.QueryParam -> value.toHttpUrlOrNull()?.queryParameter(argument)
                    .orEmpty()

                FieldOperation.Unwrap -> unwrap(value, argument)
                FieldOperation.UrlDecode -> try {
                    URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
                } catch (_: IllegalArgumentException) {
                    ""
                }

                FieldOperation.StripHtml -> Jsoup.parseBodyFragment(value).text()
                FieldOperation.Fallback -> value.ifBlank { argument }
            }
        }
        return value.takeIf { it.isNotBlank() }
    }

    /** 仅解包同源、同路径的指定跳转地址，普通链接及同名参数保持原样。 */
    private fun unwrap(value: String, argument: String): String {
        val url = value.toHttpUrlOrNull() ?: return ""
        val wrapper = argument.toHttpUrlOrNull() ?: return ""
        if (url.scheme != wrapper.scheme || url.host != wrapper.host || url.port != wrapper.port ||
            url.encodedPath != wrapper.encodedPath
        ) return value
        return safeUrl(url.queryParameter(wrapper.query.orEmpty())?.toHttpUrlOrNull())
    }

    private fun safeUrl(url: HttpUrl?): String =
        url?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString().orEmpty()
}
