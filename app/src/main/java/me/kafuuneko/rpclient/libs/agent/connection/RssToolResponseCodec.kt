package me.kafuuneko.rpclient.libs.agent.connection

import android.util.Xml
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser

/**
 * 将 RSS 频道转换为 HTTP 工具可映射的 JSON 响应。
 * - 逐个解析 XML 标记，拒绝文档类型声明，只读取条目的直属字段。
 * - 保留空频道的空列表，供通用 JSON Pointer 映射器处理。
 */
internal object RssToolResponseCodec {
    /**
     * 解析订阅源中的频道和条目。
     *
     * @param text 远端返回的订阅源文本。
     * @return 直属频道条目组成的对象，非 RSS 文档返回空值。
     */
    fun decode(text: String): JsonObject? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(StringReader(text.removePrefix("\uFEFF")))
        val items = JsonArray()
        var inChannel = false
        var hasChannel = false
        var item: JsonObject? = null

        // 逐 token 拒绝文档类型，只收集 rss/channel/item 的直属字段。
        while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
            require(parser.depth <= 32) { "RSS nesting limit exceeded" }
            when (parser.eventType) {
                XmlPullParser.DOCDECL -> error("RSS document types are not supported")
                XmlPullParser.START_TAG -> when (parser.depth) {
                    1 -> if (parser.name != "rss") return null
                    2 -> {
                        inChannel = parser.name == "channel"
                        hasChannel = hasChannel || inChannel
                    }

                    3 -> if (inChannel && parser.name == "item") item = JsonObject()
                    4 -> if (parser.name in mItemFields) item?.addProperty(
                        parser.name,
                        parser.nextText()
                    )
                }

                XmlPullParser.END_TAG -> if (parser.depth == 3) {
                    item?.takeUnless { it.size() == 0 }?.let(items::add)
                    item = null
                }
            }
        }
        // 空频道仍然是有效结果，由公共映射器返回空列表。
        require(hasChannel) { "RSS channel is missing" }
        return JsonObject().apply { add("items", items) }
    }

    private val mItemFields = setOf("title", "link", "description")
}
