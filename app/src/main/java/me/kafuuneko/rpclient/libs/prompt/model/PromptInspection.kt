package me.kafuuneko.rpclient.libs.prompt.model

import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookMatch
import me.kafuuneko.rpclient.libs.regex.RegexExecutionError
import me.kafuuneko.rpclient.libs.regex.RegexExecutionHit
import me.kafuuneko.rpclient.libs.vector.VectorRecall

/** Prompt 内容来源，用于检查器展示、预算裁剪记录和领域对象追踪。 */
enum class PromptSourceKind {
    MainPrompt,

    ModelSystemPrompt,

    Memory,

    SceneState,

    WorldInfo,

    UserPersona,

    CharacterDescription,

    CharacterPersonality,

    Scenario,

    Summary,

    SummaryTask,

    AuxiliaryPrompt,

    ExampleDialogue,

    NewChatMarker,

    ChatHistory,

    UserNote,

    CharacterNote,

    PostHistoryInstructions,

    CharacterReplyNudge,

    ContinueNudge,

    ImpersonationNudge,

    GroupIdentity,

    CharacterCard,

    GroupNudge,

    StoryMainPrompt,

    StoryMemory,

    StorySummary,

    StoryAuthorNote,

    StoryCharacter,

    StoryDocumentContext,

    StoryContinuationGuidance,

    StoryTask,

    PostProcessing,

    ToolExchange,

    Other
}

/**
 * 一段 Prompt 的领域来源。
 *
 * [referenceId] 用于在后处理合并消息后仍能追踪世界书等实体，
 * [detail] 仅用于人类可读的名称或补充说明。
 */
data class PromptSource(
    /** 当前 Prompt 来源或推理文本的细分类型。 */
    val kind: PromptSourceKind,
    /** 用于解释当前状态的详细信息。 */
    val detail: String = "",
    /** 领域对象的稳定 ID，用于在后处理和预算裁剪后追踪来源。 */
    val referenceId: Long? = null,
    /** 记忆来源使用表类别及修订区分相同本地主键，只供本地检查。 */
    val memoryTable: String? = null,
    val revision: Long? = null
)

/** Prompt 内容未进入最终请求的原因。 */
enum class PromptOmissionReason {
    ContextBudget,

    WorldInfoBudget,

    MemoryBudget,

    MemoryUnavailable,

    ImageCount,

    RequestBytes
}

/** 一项被预算器移除的内容及其估算成本。 */
data class PromptOmittedItem(
    /** 产生当前数据的来源。 */
    val source: PromptSource,
    /** 当前文本或 Prompt 项估算得到的 Token 数。 */
    val tokenCount: Int,
    /** 当前状态或取舍产生的原因。 */
    val reason: PromptOmissionReason,
    /** 未逐条展开计量的额外超限候选条数，大于零时检查器优先展示条数而非 Token。 */
    val omittedCount: Int = 0,
)

/** Token 统计的可信度策略。 */
enum class PromptTokenizerStrategy {
    /** 根据模型选择已知编码器，统计结果更接近模型服务的实际值。 */
    ModelAware,

    /** 使用其他离线 BPE 作为代理，并应用模型配置的估算预留率。 */
    Estimated,

    /** 预留给将来可证明不会低估的统计实现。 */
    Conservative
}

/**
 * 合并后的最终消息中对应的单个原始来源分段。
 *
 * 用于 Prompt 检查器按来源拆解长消息正文并展示单段估算 Token，
 * 不影响实际提交给模型的完整消息内容。
 */
data class PromptInspectionSegment(
    /** 当前分段对应的原始来源列表；单个草稿通常只含一项，同深度世界书分组可能包含多项。 */
    val sources: List<PromptSource>,
    /** 当前分段在最终消息中的文本内容（单条用户模式等场景会保留实际发送前缀）。 */
    val content: String,
    /** 当前分段正文的估算 Token 数（不含外层消息角色模板开销）。 */
    val tokenCount: Int
)

/** 最终请求中一条消息的检查快照。 */
data class PromptInspectionItem(
    /** 当前对象在所属有序集合中的位置。 */
    val index: Int,
    /** 当前对象在业务流程中承担的角色。 */
    val role: LLMMessageRole,
    /** 当前 Prompt 项合并后保留的原始来源列表。 */
    val sources: List<PromptSource>,
    /** 当前文本或 Prompt 项估算得到的 Token 数。 */
    val tokenCount: Int,
    /** 当前对象承载的正文内容。 */
    val content: String,
    val images: List<LLMImageReference> = emptyList(),
    /** 与 images 同序，本次模型的图片估值，不属于资源固有信息。 */
    val imageTokenCounts: List<Long> = emptyList(),
    /** 当前最终消息合并前保留的来源分段列表，供检查器按来源拆解阅读。 */
    val segments: List<PromptInspectionSegment> = emptyList()
)

/** 只记录实际发送时的工具决策，不携带原生续接或授权信息。 */
enum class AgentRequestDecision {
    Tools, NoTools, RepeatedReads, ToolLimit, TimeLimit, RunLimit, GroupLimit, ContextLimit
}

/** 预算诊断保留请求前的可用额度，细项和遗漏沿用消息来源记录。 */
data class AgentBudgetInspection(
    val decision: AgentRequestDecision,
    val inputLimit: Int,
    val remainingRequests: Int,
    val remainingTokens: Long,
    val clientToolCount: Int,
    val filteredMatches: Int,
)

/**
 * Prompt 构建检查报告。
 *
 * 同时保留最终消息、预算移除项和 Regex 执行记录，供调试界面解释
 * “模型实际收到了什么”以及“哪些内容为什么没有发送”。
 */
data class PromptInspection(
    /** 当前配置或请求使用的模型名称。 */
    val model: String,
    /** 本次估算实际使用的 Tokenizer 名称。 */
    val tokenizerName: String,
    /** 本次 Token 统计采用的估算策略。 */
    val tokenizerStrategy: PromptTokenizerStrategy,
    /** 本地 Token 代理估算额外应用的安全预留率。 */
    val tokenizerReservePercent: Int = 0,
    /** Prompt 提交前采用的后处理模式。 */
    val postProcessingMode: PromptPostProcessingMode,
    /** 本次 Prompt 可使用的模型上下文总上限。 */
    val contextLimit: Int,
    /** Prompt 构建为模型回复预留的 Token 数。 */
    val responseReserve: Int,
    /** 本次 Prompt 构建可使用的 Token 预算。 */
    val promptBudget: Int,
    /** 最终 Prompt 在全部处理完成后的 Token 数。 */
    val finalTokenCount: Int,
    /** 当前状态包含的列表项。 */
    val items: List<PromptInspectionItem>,
    /** 因预算、空内容或业务规则未进入最终 Prompt 的项目。 */
    val omittedItems: List<PromptOmittedItem>,
    /** 本次 Prompt 构建实际执行的正则脚本记录。 */
    val regexExecutions: List<RegexExecutionHit> = emptyList(),
    /** 本次 Prompt 构建收集的正则脚本错误。 */
    val regexErrors: List<RegexExecutionError> = emptyList(),
    /** 裁剪前的输入 Token 估算，含模型级系统指令。 */
    val inputTokensBeforeTrimming: Int = finalTokenCount,
    val vectorRecall: VectorRecall = VectorRecall(),
    val worldBookMatches: Map<Long, WorldBookMatch> = emptyMap(),
    val worldBookNames: Map<Long, String> = emptyMap(),
    val agentBudget: AgentBudgetInspection? = null,
) {
    /**
     * 同一条目可能有多个来源，任一最终消息保留该来源都视为已发送，并优先展示可读条目名。
     *
     * @return 包含召回与实际发送状态的检查行。
     */
    fun vectorRows(): List<VectorInspectionRow> {
        val sourceNames = mutableMapOf<Long, String>()
        val included = buildSet {
            items.forEach { item ->
                item.sources.forEach { source ->
                    if (source.kind == PromptSourceKind.WorldInfo) {
                        source.referenceId?.let { id ->
                            add(id)
                            if (source.detail.isNotBlank()) sourceNames.putIfAbsent(
                                id,
                                source.detail
                            )
                        }
                    }
                }
            }
        }
        val omitted = buildSet {
            omittedItems.forEach { omittedItem ->
                val source = omittedItem.source
                if (source.kind == PromptSourceKind.WorldInfo) {
                    source.referenceId?.let { id ->
                        add(id)
                        if (source.detail.isNotBlank()) sourceNames.putIfAbsent(id, source.detail)
                    }
                }
            }
        }
        // 语义命中项置顶并按相似度降序，非语义条目按 ID 升序稳定排列。
        return (vectorRecall.scores.keys + worldBookMatches.keys)
            .map { id ->
                VectorInspectionRow(
                    id = id,
                    name = worldBookNames[id].orEmpty().ifBlank { sourceNames[id].orEmpty() },
                    score = vectorRecall.scores[id],
                    match = worldBookMatches[id],
                    included = id in included,
                    omitted = id !in included && id in omitted,
                )
            }
            .sortedWith(
                compareByDescending<VectorInspectionRow> { it.score != null }
                    .thenByDescending { it.score ?: Double.NEGATIVE_INFINITY }
                    .thenBy { it.id },
            )
    }

    /** 汇总逐条遗漏与条数上限汇总遗漏的总条数，供检查器标题与页签徽标统一使用。 */
    val omittedCount: Int
        get() = omittedItems.sumOf { item -> if (item.omittedCount > 0) item.omittedCount else 1 }

    val hasOmissions: Boolean
        get() = omittedCount > 0
}

/** 由已记录的来源投影出的状态，检查时不访问索引或网络。 */
data class VectorInspectionRow(
    val id: Long,
    val score: Double?,
    val match: WorldBookMatch?,
    val included: Boolean,
    val omitted: Boolean,
    val name: String = "",
)

/**
 * 尚未执行后处理与预算裁剪的消息草稿。
 *
 * [retentionPriority] 与 [canDrop] 共同决定预算不足时的移除顺序。
 */
data class PromptMessageDraft(
    /** 当前对象在业务流程中承担的角色。 */
    val role: LLMMessageRole,
    /** 当前对象承载的正文内容。 */
    val content: String,
    /** 产生当前数据的来源。 */
    val source: PromptSource,
    /** 数值越小越早从整体 Prompt 中移除。 */
    val retentionPriority: Int,
    /** 核心设定不可静默移除；空间不足时由预算器阻止请求。 */
    val canDrop: Boolean,
    /** 合并消息包含的全部领域来源；未合并消息默认只包含 [source]。 */
    val sources: List<PromptSource> = listOf(source),
    val images: List<LLMImageReference> = emptyList(),
    val unavailableImages: List<UnavailablePromptImage> = emptyList(),
    /** 最终化前记录的历史插槽边界，不改变后处理或原保留优先级。 */
    val beforeMemorySlot: Boolean = false,
    /** 仅用于构建期识别宏所引用的历史图片，工具续跑不再请求识图。 */
    @Transient val captionDependencies: Set<Long> = emptySet(),
)

/** 预算裁剪发生在规则匹配之后。按来源类型区分恰好同号的消息与世界书条目。 */
internal fun PromptInspection.markRegexOmissions(
    hits: List<RegexExecutionHit>,
    story: Boolean = false
): List<RegexExecutionHit> {
    if (omittedItems.isEmpty() || hits.isEmpty()) return hits
    val omitted = omittedItems.map { it.source.kind to it.source.referenceId }.toSet()
    return hits.map { hit ->
        val kind = when {
            hit.placement == RegexPlacement.WorldInfo -> PromptSourceKind.WorldInfo
            story -> PromptSourceKind.StoryDocumentContext
            else -> PromptSourceKind.ChatHistory
        }
        if (hit.referenceId != null && (kind to hit.referenceId) in omitted) hit.copy(omitted = true) else hit
    }
}
