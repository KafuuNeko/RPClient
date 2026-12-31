package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** 摘要截断不能把代理对拆成两个无效字符。 */
internal fun String.webExcerpt(limit: Int): String =
    take(if (getOrNull(limit)?.isLowSurrogate() == true) limit - 1 else limit)

/**
 * 只读静态网页查询。
 * - 限制选择器语法与属性范围，不执行脚本或为子资源发起请求。
 * - 在本地按文字及字段筛选，输出完整、可续读的短页。
 */
internal class WebPageReader private constructor(
    private val mSelector: String,
    private val mFields: List<String>?,
    private val mFind: String,
    private val mOffset: Int,
    val allowPrivateNetworkAccess: Boolean,
) {
    val metadataOnly: Boolean get() = mFields?.isEmpty() == true

    companion object {
        private val mUrlFields = setOf(
            "src",
            "href",
            "poster",
            "cite",
            "data-src",
            "data-original",
            "data-url",
            "data-href",
            "action"
        )
        private val mMetaUrl =
            Regex("""(?i)(og:(image|video|audio|url)(:url|:secure_url)?|twitter:(image|player)(:src)?)""")

        /**
         * 校验可移植的 CSS 子集，同时拒绝隐藏表单值和事件属性。
         *
         * @param arguments 模型提供的读取选项。
         * @param allowPrivateNetworkAccess 当前工具是否获准访问局域网。
         * @return 通过校验的页面读取计划。
         */
        fun parse(
            arguments: JsonObject,
            allowPrivateNetworkAccess: Boolean = false
        ): WebPageReader {
            // 历史模板及允许额外属性的契约也不能把非字符串隐式转换为读取参数。
            fun JsonElement.isText() = isJsonPrimitive && asJsonPrimitive.isString
            fun JsonElement.isNonBlankText() = isText() && asString.isNotBlank()

            // 空选择器与空搜索词等价于省略选项，地址和字段名仍须有实际内容。
            val invalidText = arguments["url"]?.isNonBlankText() == false ||
                listOf("select", "find").any { arguments[it]?.isText() == false }
            val invalidFields = arguments["fields"]?.let { value ->
                // 空数组是既有的元数据探测指令，数组本身与各元素都不能是 JSON null。
                !value.isJsonArray || value.asJsonArray.any { !it.isNonBlankText() }
            } == true
            if (invalidText || invalidFields) throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
            val selector = arguments["select"]?.asString?.trim().orEmpty()
            val fields =
                arguments["fields"]?.asJsonArray?.map { it.asString.lowercase() }?.distinct()
            val find = arguments["find"]?.asString?.trim().orEmpty()
            // 只接受短的简单选择器及后代、子代关系，不放行伪类、正则和嵌套选择器。
            if (selector.isNotEmpty()) {
                if (!HtmlSelectors.valid(selector)) {
                    throw ToolPreparationException(
                        code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                        hint = "Use simple CSS tags, classes, attributes or descendants."
                    )
                }
            }
            if (fields != null && (fields.size > 8 || fields.any {
                    !HtmlSelectors.publicAttribute(it)
                })) {
                throw ToolPreparationException(
                    code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                    hint = "Use url alone for images. For HTML, use select with text or public attributes."
                )
            }
            return WebPageReader(
                mSelector = selector,
                mFields = fields,
                mFind = find,
                mOffset = arguments.intArgument("page_offset") ?: 0,
                allowPrivateNetworkAccess = allowPrivateNetworkAccess
            )
        }
    }

    /**
     * 优先返回资源元数据，正文与元素投影共享同一份响应。
     *
     * @param payload 已获取的资源内容。
     * @param session 当前回合共享的网页请求会话。
     * @param html 用于提取网页内容的解析器。
     * @return 符合当前读取方式和分页预算的结果。
     */
    fun render(
        payload: ToolHttpPayload,
        session: WebToolSession,
        html: HtmlTextExtractor
    ): ToolResult {
        val data = jsonObject(
            "untrusted" to true, "status" to payload.status, "type" to payload.contentType.take(96),
            "finalUrl" to payload.finalUrl, "bytes" to payload.contentLength,
        )
        if (!metadataOnly && payload.status !in 200..299) {
            val code = when (payload.status) {
                401, 403 -> ToolErrorCode.HTTP_AUTH_REQUIRED
                429 -> ToolErrorCode.HTTP_RATE_LIMITED
                else -> ToolErrorCode.HTTP_STATUS_ERROR
            }
            return ToolResult.RecoverableError(code = code, httpStatus = payload.status)
        }
        // 响应类型在请求后才能确定。图片直链不需要 HTML 选择器，空字段数组仍只探测元数据。
        if (!metadataOnly && !mFields.isNullOrEmpty() && mSelector.isEmpty() &&
            !payload.contentType.startsWith("image/")
        ) {
            return ToolResult.RecoverableError(
                code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                hint = "Use url alone to read content. HTML fields require select."
            )
        }
        if (payload.metadataOnly || metadataOnly) return session.metadata(data)
        // 普通正文不重复传输请求中的长地址，提取到的链接已解析为绝对地址。
        data.remove("finalUrl")
        if (payload.contentType !in setOf("text/html", "application/xhtml+xml")) {
            if (mSelector.isNotEmpty()) return ToolResult.RecoverableError(ToolErrorCode.HTTP_UNSUPPORTED_CONTENT)
            return session.text(metadata = data, text = findText(payload.text), offset = mOffset)
        }
        val document = Jsoup.parse(payload.text, payload.finalUrl.orEmpty())
        document.title().takeIf { it.isNotBlank() }
            ?.let { data.addProperty("title", it.webExcerpt(80)) }
        // 元数据选择器需要 head；可执行节点、表单和隐藏内容不进入结果。
        val scripts = document.getElementsByTag("script").isNotEmpty()
        HtmlSelectors.clean(document)
        val body = document.body()
        if (scripts && body.text().length < 80) data.addProperty("mayRequireJS", true)
        if (mSelector.isNotEmpty()) return select(
            document = document,
            session = session,
            data = data
        )
        // 就地保留短链接，长地址可通过选择器完整读取。
        body.select("a[href]").take(8).forEach { link ->
            resolve(node = link, value = link.attr("href"))?.takeIf { it.length <= 120 }
                ?.let { link.appendText(" <$it>") }
        }
        return session.text(
            metadata = data,
            text = findText(html.extract(body.html())),
            offset = mOffset
        )
    }

    private fun select(document: Document, session: WebToolSession, data: JsonObject): ToolResult {
        val fields = mFields ?: listOf("text")
        val matches = try {
            document.select(mSelector)
        } catch (_: IllegalArgumentException) {
            return ToolResult.RecoverableError(
                code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                hint = "Invalid CSS selector"
            )
        }
        // 字段名只传一次。按投影结果筛选后再应用偏移，避免漏行或重复行。
        data.add("fields", jsonArray(fields.map(::JsonPrimitive)))
        if (matches.isEmpty()) {
            // 选择器未命中时返回少量标签线索，避免模型反复请求完整页面。
            val tags = document.body().getAllElements().asSequence().map { it.tagName() }
                .filter { it.length <= 16 }.distinct().take(12)
            data.addProperty("tags", tags.joinToString(" "))
        }
        val rows = matches.asSequence().map { node ->
            fields.map { field -> extract(node = node, field = field) }
        }.filter { row ->
            row.any {
                it.isNotBlank() && it.contains(
                    other = mFind,
                    ignoreCase = true
                )
            }
        }
            .drop(mOffset).map { row -> JsonArray().apply { row.forEach { add(it) } } }
        return session.rows(metadata = data, rows = rows, offset = mOffset)
    }

    private fun extract(node: Element, field: String): String {
        if (field == "text") return node.text()
        val value = node.attr(field).trim()
        if (value.isEmpty()) return ""
        if (field in mUrlFields || field == "content" && mMetaUrl.matches(
                node.attr("property").ifEmpty { node.attr("name") }
            )
        ) return resolve(node = node, value = value).orEmpty()
        if (field != "srcset" && field != "data-srcset") return value
        // 候选 URL 中允许逗号，描述符与下一候选之间才是分隔符。
        val candidates = mutableListOf<String>()
        var index = 0
        while (index < value.length) {
            while (index < value.length && (value[index].isWhitespace() || value[index] == ',')) index++
            val start = index
            while (index < value.length && !value[index].isWhitespace()) index++
            val raw = value.substring(start, index)
            val end = if (raw.endsWith(',')) index else value.indexOf(',', index).takeIf { it >= 0 }
                ?: value.length
            val descriptor = value.substring(index, end).trim()
            resolve(
                node = node,
                value = raw.trimEnd(',')
            )?.let { candidates += "$it $descriptor".trimEnd() }
            index = end
        }
        return candidates.joinToString(", ")
    }

    private fun resolve(node: Element, value: String): String? {
        if (value.isBlank()) return null
        val url = node.baseUri().toHttpUrlOrNull()?.resolve(value) ?: value.toHttpUrlOrNull()
        ?: return null
        if (!ToolNetworkPolicy.acceptsLink(
                url = url,
                allowPrivate = allowPrivateNetworkAccess
            )
        ) return null
        return url.toString()
    }

    /** 取命中位置附近的上下文，合并相邻窗口以免重复消耗预算。 */
    private fun findText(text: String): String {
        if (mFind.isEmpty()) return text
        return buildString {
            var end = 0
            while (end < text.length) {
                val hit = text.indexOf(string = mFind, startIndex = end, ignoreCase = true)
                if (hit < 0) break
                var start = maxOf(end, hit - 140)
                if (text[start].isLowSurrogate()) start--
                if (start > end && isNotEmpty()) append("\n…\n")
                end = minOf(text.length, hit + mFind.length + 140)
                if (text.getOrNull(end)?.isLowSurrogate() == true) end++
                append(text, start, end)
            }
        }
    }
}
