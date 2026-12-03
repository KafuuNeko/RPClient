package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

/** 将 DuckDuckGo 无 JavaScript 结果页规范为与 RSS 相同的搜索条目。 */
internal object DuckDuckGoHtmlResponseCodec {
    private val mBaseUrl = "https://html.duckduckgo.com/html/".toHttpUrl()

    /** @return 自然搜索条目，其他 HTML 页面返回空值。 */
    fun decode(html: String): JsonObject? {
        val document = Jsoup.parse(html)
        if (document.selectFirst("form#challenge-form[action*=duckduckgo.com/anomaly.js]") != null) {
            throw ToolHttpException(ToolErrorCode.HTTP_RATE_LIMITED)
        }
        val results = document.selectFirst("#links.results") ?: return null
        if (document.selectFirst("form.header__form[action=/html/]") == null) return null

        // 仅提取自然搜索结果，避免将广告与页面导航交给模型。
        val items = JsonArray()
        for (result in results.select(".result.web-result:not(.result--ad)")) {
            val anchor = result.selectFirst("a.result__a[href]") ?: continue
            val link = resultUrl(anchor.attr("href")) ?: continue
            val title = anchor.text()
            if (title.isBlank()) continue
            items.add(JsonObject().apply {
                addProperty("title", title)
                addProperty("link", link)
                result.selectFirst(".result__snippet")
                    ?.let { addProperty("description", it.text()) }
            })
        }
        return JsonObject().apply { add("items", items) }
    }

    private fun resultUrl(href: String): String? {
        val url = mBaseUrl.resolve(href) ?: return null
        // 解包结果链接而不发起跳转请求，避免返回 DuckDuckGo 的跟踪参数。
        val destination =
            if (url.host in setOf("duckduckgo.com", mBaseUrl.host) && url.encodedPath == "/l/") {
                url.queryParameter("uddg")?.toHttpUrlOrNull() ?: return null
            } else {
                url
            }
        return destination.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
    }
}
