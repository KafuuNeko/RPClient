package me.kafuuneko.rpclient.libs.media

import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownParser
import me.kafuuneko.rpclient.utils.forEachImage
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Markdown 图片语法解析后的受控目标地址。
 *
 * - 将本地仓库哈希引用与在线 HTTP(S) 图片地址明确区分，避免 UI 直接接触私有路径或任意 URI Scheme。
 * - 不支持的协议（如 file://、content://、相对路径）在解析阶段即被拒绝。
 */
sealed interface MarkdownImageTarget {
    /**
     * 指向当前消息附件的 64 位小写 SHA-256 内容哈希。
     *
     * @property sha256 已规范化为小写的 64 位十六进制 SHA-256 摘要。
     */
    data class LocalHash(val sha256: String) : MarkdownImageTarget

    /**
     * 可通过网络异步加载的 HTTP 或 HTTPS 在线图片地址。
     *
     * @property url 经校验的完整 HTTP(S) URL。
     */
    data class RemoteUrl(val url: String) : MarkdownImageTarget
}

/**
 * Markdown 图片引用 URI 的解析与格式化工具。
 *
 * - 本地仓库图片统一采用标准自定义 Scheme：`rpclient://image/<sha256>`。
 * - 在线图片接受标准 `http://` 与 `https://` 地址。
 */
object MarkdownImageUri {
    private const val LOCAL_SCHEME = "rpclient"
    private const val LOCAL_HOST = "image"
    private val mLocalPrefixRegex =
        Regex("""^rpclient://image/([0-9a-fA-F]{64})$""", RegexOption.IGNORE_CASE)
    private val mLocalInlineUriRegex =
        Regex("""rpclient://image/([0-9a-fA-F]{64})""", RegexOption.IGNORE_CASE)
    private val mSha256Regex = Regex("""^[0-9a-f]{64}$""")

    /**
     * 解析 Markdown 图片目标字符串。
     *
     * - 自动剥离首尾空白及 CommonMark 尖括号包裹（`<...>`）；
     * - 仅接受 `rpclient://image/<64位hex>` 与有效 `http://` / `https://` URL；
     * - 拒绝 `file://`、`content://`、路径穿越及格式损坏的目标。
     *
     * @param rawDestination Markdown 图片语法括号中提取的目标地址。
     * @return 受控目标对象；协议不受支持或格式无效时返回 null。
     */
    fun parse(rawDestination: String): MarkdownImageTarget? {
        val cleaned = unwrapDestination(rawDestination)
        if (cleaned.isEmpty()) return null
        // 优先匹配应用私有的本地哈希图片协议，避免误入网络请求链路。
        val localMatch = mLocalPrefixRegex.matchEntire(cleaned)
        if (localMatch != null) {
            return MarkdownImageTarget.LocalHash(sha256 = localMatch.groupValues[1].lowercase())
        }
        // 仅允许合法的 HTTP(S) 在线图片地址，排除 file://、content:// 等本地路径方案。
        val httpUrl = cleaned.toHttpUrlOrNull() ?: return null
        if (httpUrl.scheme != "http" && httpUrl.scheme != "https") return null
        return MarkdownImageTarget.RemoteUrl(url = httpUrl.toString())
    }

    /**
     * 将 64 位 SHA-256 哈希格式化为标准本地图片 URI。
     *
     * @param sha256 文件内容的 SHA-256 哈希。
     * @return 规范化的 `rpclient://image/<sha256>` 地址；哈希无效时返回 null。
     */
    fun formatLocalHash(sha256: String): String? {
        val normalized = sha256.trim().lowercase()
        if (!mSha256Regex.matches(normalized)) return null
        return "$LOCAL_SCHEME://$LOCAL_HOST/$normalized"
    }

    /**
     * 将已解析的图片目标格式化为可直接粘贴使用的 Markdown 图片语法。
     *
     * @param target 图片目标（本地哈希或在线 URL）。
     * @param alt 可选的替代描述文本。
     * @return 标准 Markdown 图片语法 `![alt](uri)`。
     */
    fun formatMarkdown(target: MarkdownImageTarget, alt: String = ""): String {
        val destination = when (target) {
            is MarkdownImageTarget.LocalHash -> "$LOCAL_SCHEME://$LOCAL_HOST/${target.sha256}"
            is MarkdownImageTarget.RemoteUrl -> target.url
        }
        // 先保护原有反斜杠，避免末尾反斜杠吞掉分隔符或重复转义后续插入的符号。
        val safeAlt = alt.replace("\\", "\\\\")
            .replace("[", "\\[")
            .replace("]", "\\]")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
        val safeDestination = destination.replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")
        return "![$safeAlt]($safeDestination)"
    }

    /**
     * 校验字符串是否为合法的 64 位小写 SHA-256 十六进制哈希。
     *
     * @param hash 待校验的图片内容哈希。
     * @return 是否为支持的哈希格式。
     */
    fun isValidSha256(hash: String): Boolean = mSha256Regex.matches(hash)

    /**
     * 按附件顺序为单条消息建立 `sha256 -> uuid` 索引，限定正文仅能引用本条消息自身的图片。
     *
     * - 仅纳入存在于 [imageUuids] 中的附件，忽略无有效 64 位哈希的条目；
     * - 同一消息包含多张相同内容附件时保留排在最前的 UUID，确保点击预览与顺序稳定。
     *
     * @param imageUuids 当前消息拥有的有序附件 UUID 列表。
     * @param imageHashes 附件 UUID 到内容 SHA-256 哈希的映射。
     * @return 规范化为小写键的 `sha256 -> uuid` 映射表。
     */
    fun indexMessageLocalImages(
        imageUuids: List<String>,
        imageHashes: Map<String, String>,
    ): Map<String, String> {
        if (imageUuids.isEmpty() || imageHashes.isEmpty()) return emptyMap()
        return buildMap {
            imageUuids.forEach { uuid ->
                val normalized = imageHashes[uuid]?.trim()?.lowercase() ?: return@forEach
                if (mSha256Regex.matches(normalized)) {
                    putIfAbsent(normalized, uuid)
                }
            }
        }
    }

    /**
     * 将正文中的草稿本地图片哈希引用改写为压缩提交后的最终入库哈希。
     *
     * - 发送或保存编辑时若启用压缩，新增图片的最终 SHA-256 与选图暂存阶段的原始哈希不同；
     * - 仅替换出现在映射表中的 `rpclient://image/<hash>` 引用，不触动其他正文与外部 URL。
     *
     * @param content 原始输入或编辑正文。
     * @param hashReplacements 暂存原始哈希到最终入库哈希的映射（均为 64 位小写十六进制）。
     * @return 替换完成后的正文。
     */
    fun rewriteLocalHashes(content: String, hashReplacements: Map<String, String>): String {
        if (content.isEmpty() || hashReplacements.isEmpty()) return content
        return mLocalInlineUriRegex.replace(content) { match ->
            val oldHash = match.groupValues[1].lowercase()
            val newHash = hashReplacements[oldHash] ?: return@replace match.value
            "$LOCAL_SCHEME://$LOCAL_HOST/$newHash"
        }
    }

    /**
     * 从消息正文片段中提取实际会被 Markdown 渲染的本地图片 SHA-256 哈希集合。
     *
     * - 仅收集正文片段（忽略思考块与代码块中的字面语法），用于非编辑态隐藏顶部重复附件。
     *
     * @param parts 消息按正文与思考块拆分后的展示片段。
     * @return 正文已引用的 64 位小写 SHA-256 哈希集合。
     */
    fun extractReferencedLocalHashes(parts: List<MessageContentPart>): Set<String> {
        val result = linkedSetOf<String>()
        parts.forEach { part ->
            if (part is MessageContentPart.Text && part.content.isNotBlank()) {
                collectReferencedLocalHashes(markdown = part.content, target = result)
            }
        }
        return result
    }

    /** 解析单段 Markdown 文本并将块级与行内图片中的本地哈希收集到目标集合。 */
    internal fun extractReferencedLocalHashes(markdown: String): Set<String> {
        if (markdown.isBlank()) return emptySet()
        val result = linkedSetOf<String>()
        collectReferencedLocalHashes(markdown = markdown, target = result)
        return result
    }

    private fun collectReferencedLocalHashes(markdown: String, target: MutableSet<String>) {
        // 代码块内的字面文本不会渲染成图片，不应触发顶部附件隐藏。
        collectBlockHashes(MarkdownParser.parseBlocks(markdown), target)
    }

    private fun collectBlockHashes(blocks: List<MarkdownBlock>, target: MutableSet<String>) {
        // 收起时仍保留标题和子块的图片归属，防止附件区重复展示。
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Details -> {
                    collectInlineHashes(MarkdownParser.parseInline(block.summary), target)
                    collectBlockHashes(block.children, target)
                }

                is MarkdownBlock.Image -> recordLocalHash(block.destination, target)
                is MarkdownBlock.Paragraph -> collectInlineHashes(
                    MarkdownParser.parseInline(block.content),
                    target
                )

                is MarkdownBlock.Heading -> collectInlineHashes(
                    MarkdownParser.parseInline(block.content),
                    target
                )

                is MarkdownBlock.Quote -> collectInlineHashes(
                    MarkdownParser.parseInline(block.content),
                    target
                )

                is MarkdownBlock.ListBlock -> block.items.forEach { item ->
                    collectInlineHashes(MarkdownParser.parseInline(item.content), target)
                }

                // 超出网格容量的表格只显示替代文字，原图仍应保留在附件区。
                is MarkdownBlock.Table -> if (block.rendersGrid) {
                    block.allRows.forEach { row ->
                        row.forEach { cell ->
                            if ("![" in cell) collectInlineHashes(
                                MarkdownParser.parseInline(cell),
                                target
                            )
                        }
                    }
                }

                is MarkdownBlock.Code, MarkdownBlock.Divider -> Unit
            }
        }
    }

    private fun collectInlineHashes(parts: List<MarkdownInline>, target: MutableSet<String>) {
        parts.forEachImage { recordLocalHash(it.destination, target) }
    }

    private fun recordLocalHash(destination: String, target: MutableSet<String>) {
        val parsed = parse(destination)
        if (parsed is MarkdownImageTarget.LocalHash) {
            target += parsed.sha256
        }
    }

    private fun unwrapDestination(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('<') && trimmed.endsWith('>')) {
            return trimmed.substring(1, trimmed.length - 1).trim()
        }
        return trimmed
    }
}
