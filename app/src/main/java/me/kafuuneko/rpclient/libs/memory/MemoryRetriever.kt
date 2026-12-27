package me.kafuuneko.rpclient.libs.memory

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.utils.stripThinkBlocks

/** 事实只展开一次；预算重试复用文本，来源身份只供本地检查器使用。 */
data class MemoryPromptItem(val ref: MemoryRef, val revision: Long, val text: String)

/** 本次请求冻结的参考块格式、候选顺序、独立预算与读取失败诊断。 */
data class MemoryPromptInput(
    val items: List<MemoryPromptItem>,
    val templates: PromptTemplateSnapshot,
    val scope: MacroScope,
    val maxItems: Int,
    val maxTokens: Int,
    val omittedItems: List<PromptOmittedItem> = emptyList(),
)

/**
 * 普通回复的本地只读召回。
 * - SQL 权限过滤后再按词项、重要度和稳定 ID 排序。
 * - 本地读取限时，失败返回检查器诊断，外部协程取消照常传播。
 */
class MemoryRetriever(private val mRepository: MemoryRepository) {
    /**
     * 选择并展开当前角色的通用记忆，不进行提取、维护或模型调用。
     *
     * @param target 当前单聊或群聊
     * @param speakerId 实际发言角色
     * @param personaId 解析后的实际人设
     * @param texts 当前触发正文及最近至多两条可见正文
     * @param templates 本轮冻结的全局预设
     * @param characterName 当前角色名称
     * @param userName 当前人设名称
     * @param groupNames 当前群成员名称，仅用于模板展开
     * @param excludedMessageId 重生成排除的来源
     * @param maxItems 用户配置的条数上限
     * @param maxTokens 用户配置的独立 Token 上限
     * @return 可选参考数据；无权限或无条目时为空，超时及错误只携带检查器诊断
     */
    suspend fun prepare(
        target: MemoryTarget,
        speakerId: Long,
        personaId: Long,
        texts: List<String>,
        templates: PromptTemplateSnapshot,
        characterName: String,
        userName: String,
        groupNames: List<String> = emptyList(),
        excludedMessageId: Long = 0,
        maxItems: Int = 6,
        maxTokens: Int = 512,
    ): MemoryPromptInput? {
        if (maxItems <= 0 || maxTokens <= 0) return null
        // 冻结本轮范围字面量和独立预算，失败诊断不携带异常原文或数据库信息。
        val scope = MacroScope(
            mapOf(
                "char" to MacroValue.Literal(characterName),
                "user" to MacroValue.Literal(userName),
                "group" to MacroValue.Literal(groupNames.joinToString(", ")),
            ),
        )
        val input = MemoryPromptInput(
            items = emptyList(),
            templates = templates,
            scope = scope,
            maxItems = maxItems.coerceAtMost(100),
            maxTokens = maxTokens.coerceAtMost(32768),
        )
        return prepareWithFallback(input) {
            withContext(Dispatchers.IO) {
                // 在一次读事务中复核自动召回开关、实际读者与会话继承策略。
                val candidates = mRepository.recallCandidates(
                    requireAutoRecall = true,
                    target = target,
                    speakerId = speakerId,
                    personaId = personaId,
                    excludedMessageId = excludedMessageId,
                )
                // 排序和模板展开同属限时读取过程，逐条协作检查取消。
                val coroutine = currentCoroutineContext()
                val items = rank(candidates, texts) { coroutine.ensureActive() }
                    .mapNotNull { entry ->
                        coroutine.ensureActive()
                        val text = MemoryPromptRenderer.renderItem(
                            fact = entry.fields.content.body,
                            snapshot = templates,
                            scope = scope,
                        )
                        text.takeIf(String::isNotBlank)?.let { rendered ->
                            MemoryPromptItem(
                                ref = entry.ref,
                                revision = entry.fields.currentRevision,
                                text = rendered,
                            )
                        }
                    }
                coroutine.ensureActive()
                items
            }
        }
    }

    companion object {
        /**
         * 在普通召回的 250ms 限额内读取，失败时保留无记忆请求及脱敏诊断。
         *
         * @param input 本轮冻结的模板、作用域和预算
         * @param loadItems 授权读取、排序及展开过程
         * @return 可用候选或失败诊断；正常读取但无候选时为空
         */
        internal suspend fun prepareWithFallback(
            input: MemoryPromptInput,
            loadItems: suspend () -> List<MemoryPromptItem>,
        ): MemoryPromptInput? {
            // 只吸收本次限时读取的超时与普通错误，调用方取消必须继续传播。
            val prepared = try {
                withTimeoutOrNull(250) { input.copy(items = loadItems()) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                null
            }
            // 无候选是正常结果，不能误报为读取失败。
            if (prepared != null) {
                return prepared.takeIf { it.items.isNotEmpty() || it.omittedItems.isNotEmpty() }
            }
            return input.copy(
                items = emptyList(),
                omittedItems = input.omittedItems + PromptOmittedItem(
                    source = PromptSource(PromptSourceKind.Memory),
                    tokenCount = 0,
                    reason = PromptOmissionReason.MemoryUnavailable,
                ),
            )
        }

        /**
         * 对授权候选进行确定性排序，无有效词项时仅召回置顶条目。
         *
         * @param entries 已通过作用域与证据校验的候选记忆列表
         * @param texts 参与词项匹配的近期对话正文集合
         * @param checkActive 排序前执行的协作取消检查回调
         * @return 按置顶、长度平滑相关性、重要度与稳定 ID 排好序的候选列表
         */
        fun rank(
            entries: List<MemoryEntry>,
            texts: List<String>,
            checkActive: () -> Unit = {},
        ): List<MemoryEntry> {
            val query = texts.takeLast(3).flatMap { terms(it.stripThinkBlocks()) }.toSet()
            // 只统计本轮授权候选中的文档频率，私有库的词频不会影响其他发言者。
            val documents = entries.associateWith {
                checkActive()
                terms(it.fields.content.body)
            }
            val counts = mutableMapOf<String, Int>()
            documents.values.forEach { words ->
                words.filter { it in query }.forEach { counts[it] = counts.getOrDefault(it, 0) + 1 }
            }
            val weights = query.associateWith { term ->
                val rarity = 1.0 + ln((1.0 + entries.size) / (1.0 + counts.getOrDefault(term, 0)))
                if (term.codePointCount(0, term.length) == 1) 0.35 * rarity else rarity
            }
            val now = System.currentTimeMillis()
            // 正文或真实主体需先命中；重要度与近况只能调整已命中事实的顺序。
            return documents.map { (entry, words) ->
                checkActive()
                val bodyHits = words.sumOf { weights[it] ?: 0.0 }
                val subjectHits = if (entry.fields.subjectKey == "self") 0.0
                else terms(entry.fields.subjectKey).sumOf { weights[it] ?: 0.0 }
                val relevance =
                    (bodyHits + 2.0 * subjectHits) / sqrt(words.size.coerceAtLeast(1).toDouble())
                val ageDays = (now - entry.fields.updatedAt).coerceAtLeast(0) / 86_400_000.0
                val boost =
                    1.0 + 0.2 * entry.fields.content.importance / 100 + 0.1 / (1 + ageDays / 30)
                entry to relevance * boost
            }
                .filter { (entry, score) -> entry.fields.content.pinned || score > 0 }
                .sortedWith(
                    compareByDescending<Pair<MemoryEntry, Double>> { it.first.fields.content.pinned }
                        .thenByDescending { it.second }
                        .thenByDescending { it.first.fields.content.importance }
                        .thenBy { it.first.ref.id },
                )
                .map { it.first }
        }

        private const val COMMON_CJK_WORDS = "的了是在我你他她它着过吗呢吧啊和与也都就还"

        /** 判断码点是否属于中日韩文字脚本，避免 Android 低版本 ICU4C 不支持 Java 正则 `\p{IsScript}` 前缀。 */
        private fun isCjkScript(codePoint: Int): Boolean =
            when (Character.UnicodeScript.of(codePoint)) {
                Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA,
                Character.UnicodeScript.HANGUL -> true

                else -> false
            }

        /** 与 Unicode `\p{L}\p{N}` 等价的字母数字判定，跨桌面 JVM 与 Android 全版本行为一致。 */
        private fun isWordCodePoint(codePoint: Int): Boolean =
            when (Character.getType(codePoint).toByte()) {
                Character.UPPERCASE_LETTER,
                Character.LOWERCASE_LETTER,
                Character.TITLECASE_LETTER,
                Character.MODIFIER_LETTER,
                Character.OTHER_LETTER,
                Character.DECIMAL_DIGIT_NUMBER,
                Character.LETTER_NUMBER,
                Character.OTHER_NUMBER -> true

                else -> false
            }

        /** 中日韩片段保留相邻双字及低权重实词单字，按码点切分以支持扩展汉字。 */
        internal fun terms(text: String): Set<String> {
            val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            return buildSet {
                val cjkRun = mutableListOf<String>()
                val wordRun = StringBuilder()

                // 产出当前连续中日韩片段的实词单字与相邻双字组合。
                fun flushCjk() {
                    if (cjkRun.isEmpty()) return
                    addAll(cjkRun.filterNot { it in COMMON_CJK_WORDS })
                    addAll(cjkRun.zipWithNext { left, right -> left + right })
                    cjkRun.clear()
                }

                // 产出长度大于 1 的非中日韩词项，过滤拉丁单字符噪声。
                fun flushWord() {
                    if (wordRun.length > 1) add(wordRun.toString())
                    wordRun.clear()
                }

                // 逐码点切分中日韩与普通字母数字片段，确保边界不粘连且支持扩展汉字。
                normalized.codePoints().forEach { codePoint ->
                    when {
                        isCjkScript(codePoint) -> {
                            flushWord()
                            cjkRun.add(String(Character.toChars(codePoint)))
                        }

                        isWordCodePoint(codePoint) -> {
                            flushCjk()
                            wordRun.appendCodePoint(codePoint)
                        }

                        else -> {
                            flushCjk()
                            flushWord()
                        }
                    }
                }
                flushCjk()
                flushWord()
            }
        }
    }
}
