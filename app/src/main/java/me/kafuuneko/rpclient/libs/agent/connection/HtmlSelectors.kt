package me.kafuuneko.rpclient.libs.agent.connection

import com.google.re2j.Pattern
import org.jsoup.nodes.Document
import org.jsoup.select.Selector

/** 网页读取和持久化规则共用受限 CSS 语法；禁止正则和任意嵌套伪类。 */
internal object HtmlSelectors {
    private const val ATTRIBUTE = """\[[\w-]+(?:[*^$]?=(?:[\w.:-]+|"[\w./:-]+"|'[\w./:-]+'))?]"""
    private const val SIMPLE = """(?:[\w-]+|[.#][\w-]+|$ATTRIBUTE)+"""
    private val mPart = Pattern.compile(SIMPLE)
    private val mFilter = Pattern.compile("""$SIMPLE(?::not\($SIMPLE\))?""")
    private val mField = Regex("""[a-z][a-z0-9_-]{0,47}""")
    private val mSeparator = Regex("""\s*>\s*|\s+""")

    /**
     * 持久化规则额外允许简单排除条件，用于过滤广告等非结果节点。
     *
     * @param selector 待校验的 CSS 选择器。
     * @param allowExclusion 是否接受排除条件。
     * @return 选择器是否属于支持的子集。
     */
    fun valid(selector: String, allowExclusion: Boolean = false): Boolean {
        if (selector.length !in 1..160) return false
        val parts = selector.split(mSeparator)
        val pattern = if (allowExclusion) mFilter else mPart
        if (parts.size > 4 || parts.any { !pattern.matcher(it).matches() }) return false
        return runCatching { Selector.evaluatorOf(selector) }.isSuccess
    }

    /**
     * 禁止读取事件处理器、隐藏表单值与页面凭据属性。
     *
     * @param name 要读取的属性名。
     * @return 是否允许作为公开页面属性提取。
     */
    fun publicAttribute(name: String): Boolean = mField.matches(name) && !name.startsWith("on") &&
        name !in setOf("style", "value", "nonce", "srcdoc")

    /**
     * 保留可见正文和公开元数据。
     *
     * @param document 需要原地清理的网页文档。
     */
    fun clean(document: Document) {
        document.select("script,style,template,noscript,iframe,svg,input,textarea,select,button,[hidden]")
            .remove()
    }
}
