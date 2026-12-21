package me.kafuuneko.rpclient.libs.groupchat

import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.defaults.DefaultNames
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.modelSystemMessage
import me.kafuuneko.rpclient.libs.llm.withModelSystemMessage
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionLayout
import me.kafuuneko.rpclient.libs.prompt.model.UnavailablePromptImage
import me.kafuuneko.rpclient.libs.prompt.model.requireAvailable
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.toTokenInt
import me.kafuuneko.rpclient.libs.prompt.summary.RawSummaryHistoryMessage
import me.kafuuneko.rpclient.libs.prompt.summary.buildRawSummaryMessages
import me.kafuuneko.rpclient.libs.prompt.summary.countSummaryTokens
import me.kafuuneko.rpclient.libs.prompt.summary.selectSummaryPrefix
import me.kafuuneko.rpclient.libs.prompt.summary.summaryCandidates
import me.kafuuneko.rpclient.libs.prompt.summary.summaryPromptBudget
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider

/** 群聊总结请求和其实际覆盖的连续消息。 */
data class GroupChatSummaryBuildResult(
    /** 经过业务层组装、准备提交给模型服务的请求。 */
    val request: LLMGenerationRequest,
    /** 按当前规则选入 Prompt 的历史消息。 */
    val selectedMessages: List<GroupChatMessage>
)

/** 构建群聊增量摘要请求，并按最终请求 Token 数确定覆盖边界。 */
class GroupChatSummaryPromptBuilder(
    private val mRequestFinalizer: PromptRequestFinalizer = PromptRequestFinalizer()
) {
    /**
     * 使用已有摘要和候选消息构建群聊摘要请求。
     *
     * @param session 提供用户身份默认值的群聊快照。
     * @param memberNames 本轮素材涉及的成员名。
     * @param existingSummary 已有的累计摘要。
     * @param messages 按时间排序的候选历史窗口。
     * @param provider 冻结了摘要输出预算的模型配置。
     * @param messageImages 候选消息关联的已准备图片。
     * @param unavailableImages 用于预算探测与失败提示的不可用候选附件。
     * @param templates 本轮冻结的摘要指令和素材格式。
     * @param userName 用于历史署名的本轮用户身份。
     * @param includeLastMessage 候选窗口已在数据层选定时，保留窗口中的末条消息。
     * @return 摘要请求和它能覆盖的连续历史。
     */
    fun buildWithSelection(
        session: GroupChatSession,
        memberNames: List<String>,
        existingSummary: String,
        messages: List<GroupChatMessage>,
        provider: LLMProvider,
        imageCaptions: Map<Long, ImageCaptionLayout> = emptyMap(),
        messageImages: Map<Long, List<LLMImageReference>> = emptyMap(),
        unavailableImages: Map<Long, List<UnavailablePromptImage>> = emptyMap(),
        templates: PromptTemplateSnapshot = PromptTemplateSnapshot.defaults(),
        userName: String = session.userName ?: DefaultNames.USER,
        includeLastMessage: Boolean = false,
    ): GroupChatSummaryBuildResult {
        // 摘要先按模型预算选择历史，再使用同一身份渲染请求与检查信息。
        val responseTokens = provider.maxTokens
        val promptBudget = summaryPromptBudget(provider.contextTokens, responseTokens)
        val limited = messages.summaryCandidates(
            maxMessages = AppModel.summaryMaxMessagesPerRequest,
            includeLastMessage = includeLastMessage,
        )
        val safeExistingSummary = existingSummary.summarySafeContent()
        val sanitized = limited.map { message ->
            val content = message.content.summarySafeContent()
            val layout = imageCaptions[message.id]
            message.copy(
                content = layout?.render(content, message.speakerName(userName)) ?: content
            )
        }
        val tokenizer = mRequestFinalizer.tokenizerFor(provider)
        val modelInstruction = provider.systemPrompt.modelSystemMessage()
        fun render(prefix: List<GroupChatMessage>) = renderRequestMessages(
            templates = templates,
            userName = userName,
            memberNames = memberNames,
            existingSummary = safeExistingSummary,
            messages = prefix,
            messageImages = messageImages,
        )

        // 用实际发送的指令和素材统计最长可用前缀，后续批次仍从未覆盖的消息开始。
        val selected = selectSummaryPrefix(limited, promptBudget) { prefix ->
            countSummaryTokens(
                tokenizer = tokenizer,
                messages = render(sanitized.subList(fromIndex = 0, toIndex = prefix.size))
                    .withModelSystemMessage(modelInstruction),
                budget = promptBudget,
                unavailableCount = prefix.sumOf { message -> unavailableImages[message.id].orEmpty().size },
            )
        }
        if (limited.isNotEmpty() && selected.isEmpty()) {
            val requestMessages =
                render(listOf(sanitized.first())).withModelSystemMessage(modelInstruction)
            throw PromptBudgetExceededException(
                requiredTokens = (tokenizer.countMessages(requestMessages).toLong() +
                    tokenizer.countUnavailableImages(unavailableImages[limited.first().id].orEmpty().size)).toTokenInt(),
                promptBudget = promptBudget,
            )
        }
        // 摘要只提交选中的任务和素材，模型指令由发送入口前置一次。
        selected.flatMap { unavailableImages[it.id].orEmpty() }.requireAvailable()
        return GroupChatSummaryBuildResult(
            request = LLMGenerationRequest(
                messages = render(sanitized.take(selected.size)),
                model = provider.model,
                options = LLMGenerationOptions(
                    temperature = provider.temperature,
                    maxTokens = responseTokens,
                    topP = provider.topP,
                ),
                isPromptFinalized = true,
            ),
            selectedMessages = selected,
        )
    }

    /** 渲染群聊摘要使用的 system 指令和 user 原始素材。 */
    private fun renderRequestMessages(
        templates: PromptTemplateSnapshot,
        userName: String,
        memberNames: List<String>,
        existingSummary: String,
        messages: List<GroupChatMessage>,
        messageImages: Map<Long, List<LLMImageReference>>,
    ): List<LLMMessage> {
        // 摘要任务独立于图文素材，旧摘要与历史不在指令中重复展开。
        val instruction = renderGroupMacros(
            templates.groupSummarizePrompt,
            mapOf(
                "user" to userName,
                "group" to memberNames.joinToString(", "),
                "summary" to "",
                "history" to "",
                "words" to AppModel.summaryWordsLimit.toString(),
            ),
        )
        // 保留发送时的成员署名及图文顺序。
        val history = messages.map { message ->
            RawSummaryHistoryMessage(
                speakerName = message.speakerName(userName),
                content = message.content,
                images = messageImages[message.id].orEmpty(),
            )
        }
        return buildRawSummaryMessages(
            templates = templates,
            instruction = instruction,
            existingSummary = existingSummary,
            history = history,
        )
    }
}
