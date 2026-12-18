package me.kafuuneko.rpclient.libs.prompt.request

import me.kafuuneko.rpclient.libs.memory.MemoryPromptInput
import me.kafuuneko.rpclient.libs.memory.NormalMemoryPromptComposer
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.messageWithBlocks
import me.kafuuneko.rpclient.libs.llm.modelSystemMessage
import me.kafuuneko.rpclient.libs.llm.withModelSystemMessage
import me.kafuuneko.rpclient.libs.prompt.PromptLocalImageResolver
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspectionItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspectionSegment
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.requireAvailable
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy

/** 最终可发送请求及其同源检查报告。 */
data class PromptFinalizationResult(
    /** 经过业务层组装、准备提交给模型服务的请求。 */
    val request: LLMGenerationRequest,
    /** 与实际请求一致、供 Prompt 检查器展示的构建明细。 */
    val inspection: PromptInspection,
    /** 已保留的有序原始草稿，供可选记忆重计量使用，不从检查器重建。 */
    val retainedDrafts: List<PromptMessageDraft> = emptyList(),
)

/**
 * 不可丢弃的 Prompt 内容本身已超过输入预算。
 *
 * 此时继续静默裁剪会破坏角色设定，因此终止构建并由界面提示用户调整上下文。
 */
class PromptBudgetExceededException(
    val requiredTokens: Int,
    val promptBudget: Int
) : IllegalStateException(
    "Prompt requires $requiredTokens tokens, but only $promptBudget input tokens are available. " +
        "Shorten required prompt content or ignored-budget World Info, or increase the context limit."
)

/**
 * Prompt 流水线的最终化阶段。
 *
 * 无后处理且 Tokenizer 支持增量统计时会缓存逐条 Token 数并只排序一次；其余情况因
 * 合并、占位符或自定义统计可能在移除后改变结果，继续逐轮精确后处理和复算。成功时生成标记为
 * [LLMGenerationRequest.isPromptFinalized] 的请求，防止 Repository 重复改写。
 */
class PromptRequestFinalizer(
    private val mTokenizerResolver: PromptTokenizerResolver = PromptTokenizerRegistry()
) {
    /**
     * 选择与当前模型和预算计算口径一致的编码器。
     * @param provider 当前模型配置，没有配置时使用默认策略。
     * @return 用于预算选择及检查报告的编码器。
     */
    fun tokenizerFor(provider: LLMProvider?): PromptTokenizer {
        return mTokenizerResolver.resolve(provider)
    }

    /**
     * 将消息草稿收敛为不超过上下文预算的最终请求。
     *
     * 核心步骤：
     * - 校验上下文上限与回复 Token 预留的合法性；
     * - 过滤空消息，并根据后处理模式选择缓存增量裁剪或逐轮精确复算；
     * - 若满足预算则封装并返回 [PromptFinalizationResult] 及详细检查报告；
     * - 若超额则按保留优先级（[PromptMessageDraft.retentionPriority]）最低者淘汰一条非必需消息并重新计算；
     * - 若所有可丢弃消息均淘汰后依然超限，则抛出 [PromptBudgetExceededException]。
     *
     * @param drafts 带有内容来源与优先级的候选消息。
     * @param provider 本次请求的模型配置，用于协议、系统指令和请求大小统计。
     * @param model 本次发送使用的模型标识。
     * @param options 传给模型服务的生成参数。
     * @param includeReasoningInContent 是否将推理内容并入生成正文。
     * @param captureReasoning 是否单独捕获推理内容。
     * @param maxContextTokens 模型可用的总上下文。
     * @param maxResponseTokens 此次请求的回复预留额度。
     * @param postProcessingMode 模型要求的消息后处理模式。
     * @param strictPromptPlaceholder 协议要求首条用户输入而原稿没有用户输入时使用的占位内容。
     * @param postProcessingNames 合并消息时使用的发言者名称。
     * @param preOmittedItems 上游预算阶段已经淘汰的内容。
     * @param tokenizer 本轮裁剪和检查器共用的编码器。
     * @return 最终请求及其裁剪明细。
     * @throws PromptBudgetExceededException 不可丢弃的输入超过可用预算。
     */
    fun finalize(
        drafts: List<PromptMessageDraft>,
        provider: LLMProvider?,
        model: String?,
        options: LLMGenerationOptions,
        includeReasoningInContent: Boolean,
        captureReasoning: Boolean = includeReasoningInContent,
        maxContextTokens: Int,
        maxResponseTokens: Int,
        postProcessingMode: PromptPostProcessingMode,
        strictPromptPlaceholder: String,
        postProcessingNames: PromptPostProcessingNames = PromptPostProcessingNames(),
        preOmittedItems: List<PromptOmittedItem> = emptyList(),
        normalMemory: MemoryPromptInput? = null,
        tokenizer: PromptTokenizer = tokenizerFor(provider?.let {
            it.copy(
                model = model?.takeIf(
                    String::isNotBlank
                ) ?: it.model
            )
        }),
    ): PromptFinalizationResult {
        // 基线只构建一次，普通记忆只复用已经保留的草稿重新计量。
        val calculate: (List<PromptMessageDraft>) -> PromptFinalizationResult = { input ->
            finalizeBaseline(
                drafts = input,
                provider = provider,
                model = model,
                options = options,
                includeReasoningInContent = includeReasoningInContent,
                captureReasoning = captureReasoning,
                maxContextTokens = maxContextTokens,
                maxResponseTokens = maxResponseTokens,
                postProcessingMode = postProcessingMode,
                strictPromptPlaceholder = strictPromptPlaceholder,
                postProcessingNames = postProcessingNames,
                preOmittedItems = preOmittedItems,
                tokenizer = tokenizer,
            )
        }
        val baseline = calculate(drafts)
        return NormalMemoryPromptComposer.compose(baseline, normalMemory, tokenizer, calculate)
    }

    /** 保留原预算淘汰算法；记忆重计量时调用方已保护全部基线草稿。 */
    private fun finalizeBaseline(
        drafts: List<PromptMessageDraft>,
        provider: LLMProvider?,
        model: String?,
        options: LLMGenerationOptions,
        includeReasoningInContent: Boolean,
        captureReasoning: Boolean = includeReasoningInContent,
        maxContextTokens: Int,
        maxResponseTokens: Int,
        postProcessingMode: PromptPostProcessingMode,
        strictPromptPlaceholder: String,
        postProcessingNames: PromptPostProcessingNames = PromptPostProcessingNames(),
        preOmittedItems: List<PromptOmittedItem> = emptyList(),
        tokenizer: PromptTokenizer = tokenizerFor(provider?.let {
            it.copy(
                model = model?.takeIf(
                    String::isNotBlank
                ) ?: it.model
            )
        }),
    ): PromptFinalizationResult {
        // 计算扣除回复预留后的输入 Prompt 预算
        val promptBudget = maxContextTokens - maxResponseTokens
        require(maxContextTokens > 0) { "Context token limit must be greater than zero." }
        require(maxResponseTokens > 0) { "Response token reserve must be greater than zero." }
        require(promptBudget > 0) {
            "Response token reserve must be smaller than the context token limit."
        }

        // 模型级指令作为固定开销，按发送端的角色与顺序参与 Token 统计。
        val environment = PromptFinalizationEnvironment(
            tokenizer = tokenizer,
            model = model,
            options = options,
            includeReasoningInContent = includeReasoningInContent,
            captureReasoning = captureReasoning,
            maxContextTokens = maxContextTokens,
            maxResponseTokens = maxResponseTokens,
            promptBudget = promptBudget,
            postProcessingMode = postProcessingMode,
            modelSystemMessage = provider?.systemPrompt.modelSystemMessage(),
        )
        val filteredDrafts =
            drafts.filter { it.content.isNotBlank() || it.images.isNotEmpty() || it.unavailableImages.isNotEmpty() }
        val omitted = preOmittedItems.toMutableList()
        val canFinalizeIncrementally = postProcessingMode == PromptPostProcessingMode.None
            && environment.tokenizer.supportsIncrementalMessageCounting
            && filteredDrafts.none { it.images.isNotEmpty() || it.unavailableImages.isNotEmpty() }
            && (provider == null
            || provider.protocol == LLMProviderProtocol.OpenAICompatible
            || provider.protocol == LLMProviderProtocol.OpenAIResponses)
        if (canFinalizeIncrementally) {
            return finalizeWithoutPostProcessing(
                drafts = filteredDrafts,
                omitted = omitted,
                environment = environment,
            )
        }
        return finalizeWithPostProcessing(
            drafts = filteredDrafts,
            omitted = omitted,
            environment = environment,
            protocol = provider?.protocol,
            patchJson = provider?.requestBodyPatchJson.orEmpty(),
            strictPromptPlaceholder = strictPromptPlaceholder,
            postProcessingNames = postProcessingNames,
        )
    }

    /**
     * 按实际协议逐轮重建消息，直到上下文与多模态请求资源均符合上限。
     *
     * 合并和协议占位符会改变裁剪后的消息结构，必须使用重建后的完整消息统计。
     */
    private fun finalizeWithPostProcessing(
        drafts: List<PromptMessageDraft>,
        omitted: MutableList<PromptOmittedItem>,
        environment: PromptFinalizationEnvironment,
        protocol: LLMProviderProtocol?,
        patchJson: String,
        strictPromptPlaceholder: String,
        postProcessingNames: PromptPostProcessingNames,
    ): PromptFinalizationResult {
        val kept = drafts.toMutableList()
        var inputTokensBeforeTrimming: Int? = null

        // 模型级指令与发送端一样在后处理完成后前置，避免改变单条用户等模式的内容结构。
        while (true) {
            val processed = normalizeProtocolMessages(
                messages = kept.postProcess(
                    mode = environment.postProcessingMode,
                    strictPromptPlaceholder = strictPromptPlaceholder,
                    names = postProcessingNames,
                ),
                protocol = protocol,
            )
            val messages = processed.map { messageWithBlocks(it.role, it.blocks) }
            val outgoingMessages = messages.withModelSystemMessage(environment.modelSystemMessage)
            val unavailable = processed.flatMap { it.unavailableImages }
            val finalTokenCount = (environment.tokenizer.countMessages(outgoingMessages).toLong() +
                environment.tokenizer.countUnavailableImages(unavailable.size)).toTokenInt()
            val untrimmedTokens = inputTokensBeforeTrimming ?: finalTokenCount
            inputTokensBeforeTrimming = untrimmedTokens

            // 多模态请求需要同时给序列化后的正文和附件留出发送空间。
            val imageCount = messages.sumOf { it.images.size } + unavailable.size
            val reason = when {
                imageCount > MessageImagePolicy.MAX_IMAGES_PER_REQUEST -> PromptOmissionReason.ImageCount
                imageCount > 0 && estimateImageRequestBytes(
                    messages = outgoingMessages,
                    unavailableCount = unavailable.size,
                    patchJson = patchJson,
                ) > MessageImagePolicy.MAX_REQUEST_BYTES -> PromptOmissionReason.RequestBytes

                else -> PromptOmissionReason.ContextBudget
            }
            if (finalTokenCount <= environment.promptBudget && reason == PromptOmissionReason.ContextBudget) {
                unavailable.requireAvailable()
                return createFinalizationResult(
                    retainedDrafts = kept.toList(),
                    processed = processed,
                    messages = messages,
                    finalTokenCount = finalTokenCount,
                    inputTokensBeforeTrimming = untrimmedTokens,
                    omitted = omitted,
                    environment = environment,
                )
            }

            // 超出预算：查找优先级最低的可丢弃消息
            val removable = kept.withIndex()
                .filter { it.value.canDrop }
                .minWithOrNull(
                    comparator = compareBy<IndexedValue<PromptMessageDraft>> { it.value.retentionPriority }
                        .thenBy { it.index },
                )
            // 无可丢弃消息，终止并抛出异常
            if (removable == null) {
                if (reason == PromptOmissionReason.ImageCount) throw ImageRequestException(
                    ImageRequestFailure.TooMany
                )
                if (reason == PromptOmissionReason.RequestBytes) throw ImageRequestException(
                    ImageRequestFailure.TooLarge
                )
                throw PromptBudgetExceededException(finalTokenCount, environment.promptBudget)
            }
            // 移除消息并记录遗漏明细
            val removed = kept.removeAt(removable.index)
            val removedText = PromptLocalImageResolver.resolve(
                content = removed.content,
                images = removed.images,
            ).text
            removed.sources.forEach { source ->
                omitted += PromptOmittedItem(
                    source = source,
                    tokenCount = (environment.tokenizer.countText(removedText).toLong() +
                        environment.tokenizer.countImages(removed.images) +
                        environment.tokenizer.countUnavailableImages(removed.unavailableImages.size)).toTokenInt(),
                    reason = reason,
                )
            }
        }
    }

    /**
     * 在消息结构不会被后处理改写时，缓存逐条 Token 数并按原有优先级顺序裁剪。
     *
     * 移除顺序仍然由保留优先级和原始位置共同决定；最终请求、检查项和遗漏项的顺序
     * 与逐轮实现保持一致。
     */
    private fun finalizeWithoutPostProcessing(
        drafts: List<PromptMessageDraft>,
        omitted: MutableList<PromptOmittedItem>,
        environment: PromptFinalizationEnvironment,
    ): PromptFinalizationResult {
        // 普通消息各计一次，模型级指令始终保留在固定开销中；无附件消息中的失效本地图片引用仍替换为占位符。
        val countedDrafts = drafts.mapIndexed { index, draft ->
            val resolvedContent = PromptLocalImageResolver.replaceLocalImagesWithPlaceholders(
                content = draft.content,
                imageHashes = emptyList(),
            )
            val message = LLMMessage(draft.role, resolvedContent)
            CountedPromptDraft(
                index = index,
                draft = draft,
                message = message,
                messageTokenCount = environment.tokenizer.countMessage(message),
                contentTokenCount = environment.tokenizer.countText(resolvedContent),
            )
        }
        // 只有消息列表非空才计入模板开销，单独保留模型级指令时也需要这笔开销。
        val tokenizer = environment.tokenizer
        val systemMessage = environment.modelSystemMessage
        val first = countedDrafts.firstOrNull()
        val fixedTokens = systemMessage?.let { tokenizer.countMessages(listOf(it)).toLong() } ?: 0L
        val primerWithoutSystem = if (systemMessage == null && first != null) {
            tokenizer.countMessages(listOf(first.message)) - first.messageTokenCount
        } else 0
        var remainingCount = countedDrafts.size
        var currentTokenCount = fixedTokens + primerWithoutSystem +
            countedDrafts.sumOf { it.messageTokenCount.toLong() }
        val inputTokensBeforeTrimming = currentTokenCount.toTokenInt()
        val removedIndexes = BooleanArray(countedDrafts.size)
        val removalOrder = countedDrafts
            .filter { it.draft.canDrop }
            .sortedWith(
                comparator = compareBy<CountedPromptDraft> { it.draft.retentionPriority }
                    .thenBy { it.index },
            )
        // 按与旧实现相同的顺序淘汰，并在首次满足预算时一次性构建结果
        var removalIndex = 0
        while (currentTokenCount > environment.promptBudget) {
            val removed = removalOrder.getOrNull(removalIndex)
                ?: throw PromptBudgetExceededException(
                    requiredTokens = currentTokenCount.toTokenInt(),
                    promptBudget = environment.promptBudget,
                )
            removalIndex += 1
            removedIndexes[removed.index] = true
            remainingCount -= 1
            currentTokenCount = if (remainingCount == 0) {
                fixedTokens
            } else {
                currentTokenCount - removed.messageTokenCount
            }
            removed.draft.sources.forEach { source ->
                omitted += PromptOmittedItem(
                    source = source,
                    tokenCount = removed.contentTokenCount,
                    reason = PromptOmissionReason.ContextBudget,
                )
            }
        }
        val retained = countedDrafts.filterNot { removedIndexes[it.index] }
        val processed = retained.map { countedPromptDraft ->
            TrackedPromptMessage(
                role = countedPromptDraft.draft.role,
                content = countedPromptDraft.message.content,
                sources = countedPromptDraft.draft.sources,
            )
        }
        return createFinalizationResult(
            retainedDrafts = retained.map { it.draft },
            processed = processed,
            messages = retained.map { it.message },
            finalTokenCount = currentTokenCount.toTokenInt(),
            inputTokensBeforeTrimming = inputTokensBeforeTrimming,
            omitted = omitted,
            environment = environment,
            itemTokenCounts = retained.map { it.messageTokenCount },
            singleSegmentTokenCounts = retained.map { it.contentTokenCount },
        )
    }

    /** 使用统一数据源创建最终请求与 Prompt 检查报告。 */
    private fun createFinalizationResult(
        retainedDrafts: List<PromptMessageDraft>,
        processed: List<TrackedPromptMessage>,
        messages: List<LLMMessage>,
        finalTokenCount: Int,
        inputTokensBeforeTrimming: Int,
        omitted: List<PromptOmittedItem>,
        environment: PromptFinalizationEnvironment,
        itemTokenCounts: List<Int>? = null,
        singleSegmentTokenCounts: List<Int>? = null,
    ): PromptFinalizationResult {
        // 请求交由统一发送入口前置模型级指令，检查器按该入口实际使用的顺序展示。
        val systemMessage = environment.modelSystemMessage
        val items = buildList {
            if (systemMessage != null) {
                add(
                    element = PromptInspectionItem(
                        index = 1,
                        role = systemMessage.role,
                        sources = listOf(PromptSource(PromptSourceKind.ModelSystemPrompt)),
                        tokenCount = environment.tokenizer.countMessage(systemMessage),
                        content = systemMessage.content,
                    ),
                )
            }
            // 增量路径复用缓存，逐轮重算路径只在裁剪成功后构建检查明细。
            processed.forEachIndexed { index, message ->
                add(
                    element = PromptInspectionItem(
                        index = size + 1,
                        role = message.role,
                        sources = message.sources.distinct(),
                        tokenCount = itemTokenCounts?.get(index)
                            ?: environment.tokenizer.countMessage(messages[index]),
                        content = message.content,
                        images = messages[index].images,
                        imageTokenCounts = messages[index].images.map { image ->
                            environment.tokenizer.countImages(listOf(image))
                        },
                        segments = buildInspectionSegments(
                            message = message,
                            tokenizer = environment.tokenizer,
                            cachedSingleSegmentTokenCount = singleSegmentTokenCounts?.get(index),
                        ),
                    ),
                )
            }
        }
        return PromptFinalizationResult(
            retainedDrafts = retainedDrafts,
            request = LLMGenerationRequest(
                messages = messages,
                model = environment.model,
                options = environment.options,
                includeReasoningInContent = environment.includeReasoningInContent,
                captureReasoning = environment.captureReasoning,
                isPromptFinalized = true,
            ),
            inspection = PromptInspection(
                model = environment.model.orEmpty(),
                tokenizerName = environment.tokenizer.name,
                tokenizerStrategy = environment.tokenizer.strategyForMessages(
                    messages.withModelSystemMessage(systemMessage)
                ),
                tokenizerReservePercent = environment.tokenizer.reservePercent,
                postProcessingMode = environment.postProcessingMode,
                contextLimit = environment.maxContextTokens,
                responseReserve = environment.maxResponseTokens,
                promptBudget = environment.promptBudget,
                finalTokenCount = finalTokenCount,
                items = items,
                omittedItems = omitted,
                inputTokensBeforeTrimming = inputTokensBeforeTrimming,
            ),
        )
    }

    /** 为检查器生成最终消息对应的来源分段快照与估算 Token 数。 */
    private fun buildInspectionSegments(
        message: TrackedPromptMessage,
        tokenizer: PromptTokenizer,
        cachedSingleSegmentTokenCount: Int?,
    ): List<PromptInspectionSegment> {
        val segments = message.segments
        if (segments.isEmpty()) return emptyList()
        // 增量单段路径直接复用已缓存的正文计数，合并多段后按各自正文精确复算
        return segments.mapIndexed { index, segment ->
            val tokenCount =
                if (index == 0 && segments.size == 1 && cachedSingleSegmentTokenCount != null) {
                    cachedSingleSegmentTokenCount
                } else {
                    tokenizer.countText(segment.content)
                }
            PromptInspectionSegment(
                sources = segment.sources.distinct(),
                content = segment.content,
                tokenCount = tokenCount,
            )
        }
    }

    /** 内部扩展：将草稿列表执行带来源追踪的消息后处理，并按正文引用原位展开本条消息图片块。 */
    private fun List<PromptMessageDraft>.postProcess(
        mode: PromptPostProcessingMode,
        strictPromptPlaceholder: String,
        names: PromptPostProcessingNames,
    ): List<TrackedPromptMessage> {
        return postProcessTrackedMessages(
            messages = map { draft ->
                val resolved = PromptLocalImageResolver.resolve(
                    content = draft.content,
                    images = draft.images,
                )
                TrackedPromptMessage(
                    role = draft.role,
                    content = resolved.text,
                    sources = draft.sources,
                    unavailableImages = draft.unavailableImages,
                    blocks = resolved.blocks,
                )
            },
            mode = mode,
            strictPromptPlaceholder = strictPromptPlaceholder,
            names = names,
        )
    }
}

/** 单条未后处理草稿及其一次性 Token 统计结果。 */
private data class CountedPromptDraft(
    /** 空消息过滤后的稳定位置。 */
    val index: Int,
    /** 尚未执行后处理的原始草稿。 */
    val draft: PromptMessageDraft,
    /** 草稿对应的模型消息。 */
    val message: LLMMessage,
    /** 包含角色与模板开销的整条消息 Token 数。 */
    val messageTokenCount: Int,
    /** 遗漏检查项展示使用的纯正文 Token 数。 */
    val contentTokenCount: Int
)

/** 一次最终化过程共享的模型配置、预算和 Tokenizer。 */
private data class PromptFinalizationEnvironment(
    /** 当前模型配置解析出的 Tokenizer。 */
    val tokenizer: PromptTokenizer,
    /** 实际提交给服务的模型名称。 */
    val model: String?,
    /** 实际提交给服务的生成参数。 */
    val options: LLMGenerationOptions,
    /** 是否把推理内容合并到正文。 */
    val includeReasoningInContent: Boolean,
    /** 是否单独捕获推理内容。 */
    val captureReasoning: Boolean,
    /** 模型配置的完整上下文上限。 */
    val maxContextTokens: Int,
    /** 为模型回复保留的 Token 数。 */
    val maxResponseTokens: Int,
    /** 扣除回复预留后的 Prompt 可用预算。 */
    val promptBudget: Int,
    /** 本次最终化使用的消息后处理模式。 */
    val postProcessingMode: PromptPostProcessingMode,
    /** 在统一发送入口加入的模型级系统指令。 */
    val modelSystemMessage: LLMMessage?,
)
