package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.prompt.model.markRegexOmissions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.macro.MacroExpansion
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.prompt.macro.PromptMacroResolver
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander
import me.kafuuneko.rpclient.libs.prompt.model.PromptImagePreparation
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.model.PromptBuildContext
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptRetentionPolicy
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.usesCharacterReplyTask
import me.kafuuneko.rpclient.libs.prompt.preset.PromptPreferences
import me.kafuuneko.rpclient.libs.prompt.request.DEFAULT_STRICT_PROMPT_PLACEHOLDER
import me.kafuuneko.rpclient.libs.prompt.request.PromptPostProcessingNames
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookActivationResult
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookActivator
import me.kafuuneko.rpclient.libs.prompt.worldbook.filterEntries
import me.kafuuneko.rpclient.libs.prompt.worldbook.filterForExampleBehavior
import me.kafuuneko.rpclient.libs.prompt.worldbook.fitWorldInfoToBudget
import me.kafuuneko.rpclient.libs.prompt.worldbook.mapEntryContent
import me.kafuuneko.rpclient.libs.prompt.worldbook.resolveWorldInfoBudget
import me.kafuuneko.rpclient.libs.prompt.worldbook.retainStateEntries
import me.kafuuneko.rpclient.libs.regex.RegexExecutionError
import me.kafuuneko.rpclient.libs.regex.RegexExecutionHit
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexMessageSource
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.utils.stripThinkBlocks

/**
 * 单角色聊天 Prompt 构建器。
 *
 * 核心架构与职责：
 * - 宏变量展开：支持 {{char}}、{{user}}、{{persona}}、{{scenario}} 等占位符的动态替换。
 * - 世界书（Lorebook）激活与插入：扫描聊天历史与上下文触发词，按设定位置（before/after character、At Depth、AN 等）注入。
 * - 正则表达式管线（Regex Script）：在 Prompt 组装阶段对输入、AI 历史与世界书条目执行预处理。
 * - 多分区上下文组装：按 SillyTavern 思想组装固定系统区、示例对话区、深度注入项与聊天历史。
 * - 上下文预算与协议适配：统一交由 [PromptRequestFinalizer] 进行 Token 预算裁剪与格式后处理。
 */
class ChatPromptBuilder(
    private val mPreferences: PromptPreferences,
    private val mMacroResolver: PromptMacroResolver,
    private val mHistoryBuilder: FormattedHistoryBuilder,
    private val mWorldBookActivator: WorldBookActivator,
    private val mRegexRuntime: RegexScriptRuntime = RegexScriptRuntime(mEngine = RegexScriptEngine()),
    private val mRequestFinalizer: PromptRequestFinalizer = PromptRequestFinalizer(),
    private val mExampleDialogueBehaviorProvider: ExampleDialogueBehaviorProvider =
        ExampleDialogueBehaviorProvider { ExampleDialogueBehavior.default },
    private val mRegexProcessor: RegexMessageProcessor = RegexMessageProcessor(mRegexRuntime)
) {
    /**
     * Agent 复用普通构建的宏、正则和世界书结果，并取得只读来源草稿。
     *
     * @param context 已解析的会话、角色和历史素材。
     * @param preferences 本次构建使用的提示词偏好快照。
     * @return 保留草稿来源和裁剪信息的提示词构建结果。
     */
    fun buildAgentDraft(
        context: PromptBuildContext,
        preferences: PromptPreferences = mPreferences
    ): PromptBuildResult = buildWithMetadata(context, preferences)

    /** 使用调用方捕获的偏好构建请求，测试可复用构造时的固定配置。 */
    fun build(
        context: PromptBuildContext,
        preferences: PromptPreferences = mPreferences
    ): LLMGenerationRequest =
        buildWithMetadata(context, preferences).request

    /**
     * 每次构建创建独立会话，Classic 摘要始终排除推理块。
     * @param context 本轮只读上下文。
     * @param preferences 已捕获的预设与偏好。
     * @return 最终请求、检查信息及未持久化的世界书计算结果。
     */
    fun buildWithMetadata(
        context: PromptBuildContext,
        preferences: PromptPreferences = mPreferences
    ): PromptBuildResult = createSession(context, preferences).buildWithMetadata()

    /**
     * 固定一次请求的历史与世界书抽选，供识图协调器逐次更新图片并重新计量预算。
     *
     * @param context 本轮发言者和历史快照。
     * @param preferences 本轮预设与偏好。
     * @return 仅供当前请求顺序调用的构建函数。
     */
    internal fun prepareImageBuild(
        context: PromptBuildContext,
        preferences: PromptPreferences = mPreferences,
    ): (PromptImagePreparation) -> PromptBuildResult =
        createSession(context, preferences)::buildWithMetadata

    /**
     * 在摘要清理后冻结扫描输入，每个发言者单独创建会话。
     *
     * @param context 当前请求的原始上下文。
     * @param preferences 已捕获的预设与偏好。
     * @return 本轮专用的构建会话。
     */
    private fun createSession(
        context: PromptBuildContext,
        preferences: PromptPreferences,
    ): ChatPromptBuildSession {
        // 摘要的历史和扫描素材统一去除推理，不能受普通聊天的思考链开关影响。
        val safeContext = if (context.summaryInstruction == null) context else context.copy(
            summary = context.summary.summarySafeContent(),
            messages = context.messages.map { it.copy(content = it.content.summarySafeContent()) },
        )
        // 构建会话不跨请求共享状态，摘要调用方不提交计算出的世界书时序。
        return ChatPromptBuildSession(
            mContext = safeContext,
            mPreferences = preferences,
            mMacroResolver = mMacroResolver,
            mHistoryBuilder = mHistoryBuilder,
            mWorldBookActivator = mWorldBookActivator,
            mRegexRuntime = mRegexRuntime,
            mRequestFinalizer = mRequestFinalizer,
            mExampleDialogueBehaviorProvider = mExampleDialogueBehaviorProvider,
            mRegexProcessor = mRegexProcessor,
        )
    }
}

/** 一次构建的只读依赖与提示词快照，不跨请求复用。 */
private class ChatPromptBuildSession(
    private val mContext: PromptBuildContext,
    private val mPreferences: PromptPreferences,
    private val mMacroResolver: PromptMacroResolver,
    private val mHistoryBuilder: FormattedHistoryBuilder,
    private val mWorldBookActivator: WorldBookActivator,
    private val mRegexRuntime: RegexScriptRuntime = RegexScriptRuntime(mEngine = RegexScriptEngine()),
    private val mRequestFinalizer: PromptRequestFinalizer = PromptRequestFinalizer(),
    private val mExampleDialogueBehaviorProvider: ExampleDialogueBehaviorProvider =
        ExampleDialogueBehaviorProvider { ExampleDialogueBehavior.default },
    private val mRegexProcessor: RegexMessageProcessor = RegexMessageProcessor(mRegexRuntime)
) {
    private lateinit var mMacroScope: MacroScope
    private var mCaptionDependencies = emptyMap<String, Set<Long>>()
    private lateinit var mOutletEntries: Map<String, List<LorebookEntry>>
    private val mHasWorldInfoSlot = promptMacroExpander.references(mPreferences.worldInfoFormat)
        .any { it.name == "0" }

    // 扫描只依赖固定的正文和角色。仅缓存原始激活，预算和时序仍由本次实际保留项决定。
    private val mRawWorldInfo by lazy { mWorldBookActivator.activateStructured(mContext) }

    /**
     * 在同一份世界书激活结果上重建宏、历史和预算，逐次更新检查信息。
     *
     * @param images 本轮候选图片与描述，直接构建时沿用原上下文。
     * @return 最终请求、检查信息与尚未提交的世界书时序。
     */
    fun buildWithMetadata(images: PromptImagePreparation? = null): PromptBuildResult {
        val context = if (images == null) mContext else mContext.copy(
            imageCaptions = images.captions,
            messageImages = images.references,
            unavailableImages = images.unavailable,
        )
        val exampleBehavior = mExampleDialogueBehaviorProvider.current()
        // 扣除回复预留，再由统一预算函数归一化并应用世界书上限
        val worldBudget = resolveWorldInfoBudget(
            promptTokenBudget = context.maxContextTokens - context.maxResponseTokens,
            contextPercent = mPreferences.worldInfoBudgetPercent,
            tokenBudgetCap = mPreferences.worldInfoBudgetCap,
        )
        val tokenizer = mRequestFinalizer.tokenizerFor(context.provider)
        val regexHits = mutableListOf<RegexExecutionHit>()
        val regexErrors = mutableListOf<RegexExecutionError>()
        // 构造供 Regex 脚本运行环境使用的宏变量映射字典
        val regexMacros = RegexScriptRuntime.macros(
            userName = context.userName,
            characterName = context.character.name,
            userDescription = context.userDescription,
            scenario = context.character.scenario,
        )
        val rawWorldInfo = mRawWorldInfo
        // 对激活的世界书条目内容执行 Prompt 阶段 Regex 替换
        val activatedWorldInfo = rawWorldInfo
            .mapEntryContent { entry ->
                val result = mRegexProcessor.applyWorldInfo(
                    depth = entry.depth.takeIf { entry.position == LorebookEntry.POSITION_AT_DEPTH },
                    input = entry.content,
                    scripts = context.regexScripts,
                    macros = regexMacros,
                )
                regexHits += result.hits.map { it.copy(referenceId = entry.id) }
                regexErrors += result.errors
                entry.copy(content = result.text)
            }
            .filterForExampleBehavior(exampleBehavior)
        // 根据 Token 预算筛选保留的世界书条目（溢出条目被标记为裁剪）
        val worldSelection = fitWorldInfoToBudget(
            result = activatedWorldInfo,
            globalTokenBudget = worldBudget,
            lorebooks = context.candidateLorebooks,
            tokenizer = tokenizer,
        )
        val worldInfo = worldSelection.result
        // 将 outlet 位置的世界书条目按 order 降序聚合为占位字典
        mOutletEntries = worldInfo.outletEntries
        val outlets = mOutletEntries.mapValues { (_, entries) ->
            entries.sortedByDescending { entry -> entry.order }
                .joinToString("\n") { entry -> entry.content }
        }
        // 构建固定系统消息区段与示例对话片段
        val fixedMessages = buildFixedMessages(context, worldInfo)
        val inChatPieces = buildInChatPieces(context, worldInfo)
        val examplePieces = buildExamplePieces(context, worldInfo, exampleBehavior)
        // 清洗历史消息推理块，并执行用户输入/AI 输出的 Prompt 阶段 Regex 处理
        val imageMessageIds =
            context.messageImages.keys + context.unavailableImages.keys + context.imageCaptions.keys
        val sanitizedMessages = context.messages.sanitizeThinkBlocks(imageMessageIds)
        val historyMessages =
            sanitizedMessages.mapIndexed { index, message ->
                // 深度必须按过滤空思考消息后的实际上下文序列计算，避免最新消息深度偏移导致 maxDepth 失效。
                val depth = sanitizedMessages.lastIndex - index
                val result = when (message.source) {
                    ChatMessage.Source.User -> mRegexProcessor.applyPrompt(
                        input = message.content,
                        source = RegexMessageSource.User,
                        scripts = context.regexScripts,
                        macros = regexMacros,
                        depth = depth,
                    )

                    ChatMessage.Source.Char -> mRegexProcessor.applyPrompt(
                        input = message.content,
                        source = RegexMessageSource.Character,
                        scripts = context.regexScripts,
                        macros = regexMacros,
                        depth = depth,
                    )

                    ChatMessage.Source.System,
                    ChatMessage.Source.Summary -> null
                }
                if (result == null) {
                    message
                } else {
                    regexHits += result.hits.map { it.copy(referenceId = message.id) }
                    regexErrors += result.errors
                    message.copy(content = result.text)
                }
            }.map { message ->
                val layout = context.imageCaptions[message.id] ?: return@map message
                val speaker = mHistoryBuilder.speakerName(
                    message.source,
                    context.userName,
                    context.character.name
                )
                message.copy(content = layout.render(message.content, speaker))
            }
        // 组装格式化历史文本供 {{history}} 宏使用
        val historyText = mHistoryBuilder.build(
            messages = historyMessages,
            userName = context.userName,
            characterName = context.character.name,
            imageCounts = (context.messageImages.keys + context.unavailableImages.keys).associateWith { id ->
                context.messageImages[id].orEmpty().size + context.unavailableImages[id].orEmpty().size
            },
            messageImageHashes = context.messageImages.mapValues { (_, references) ->
                PromptLocalImageResolver.hashesByPosition(references)
            },
        )
        // 历史原消息被裁剪后，保留的宏仍可能引用它。只替换带描述的消息，其他宏沿用原文。
        mCaptionDependencies = emptyMap()
        val macroContext = if (context.imageCaptions.isEmpty()) context else {
            val rendered =
                historyMessages.filter { it.id in context.imageCaptions }.associateBy { it.id }
            val messages = context.messages.map { rendered[it.id] ?: it }
            mCaptionDependencies = mapOf(
                "history" to rendered.keys,
                "lastmessage" to setOfNotNull(messages.lastOrNull()?.id),
                "lastusermessage" to setOfNotNull(messages.lastOrNull { it.source == ChatMessage.Source.User }?.id),
                "lastcharmessage" to setOfNotNull(messages.lastOrNull { it.source == ChatMessage.Source.Char }?.id),
            )
            context.copy(messages = messages)
        }
        mMacroScope = mMacroResolver.scope(macroContext, historyText, outlets)
        // 组装合并了 At Depth 注入项的聊天历史草稿列表
        val chatMessages = buildChatMessages(
            historyMessages = historyMessages,
            context = context,
            inChatPieces = inChatPieces,
        ).toMutableList()
        // 若处于 Continue 续写模式，提取最后一条 AI 回复以便后续单独处理
        val continueTarget = if (context.generationMode == PromptGenerationMode.Continue) {
            val targetIndex = chatMessages.indexOfLast { draft ->
                draft.source.kind == PromptSourceKind.ChatHistory
                    && draft.role == LLMMessageRole.Assistant
            }
            if (targetIndex >= 0) chatMessages.removeAt(targetIndex) else null
        } else {
            null
        }

        // 按分区顺序串联所有消息草稿
        val rawDrafts = buildList {
            // 历史前固定消息
            fixedMessages.beforeHistory.forEach { piece ->
                add(piece.resolve().copy(beforeMemorySlot = true))
            }
            // 示例对话块
            examplePieces.forEach { piece ->
                add(piece.resolve().copy(beforeMemorySlot = true))
            }
            // 新对话分隔提示词
            buildNewChatPiece(context)?.let { add(it.copy(beforeMemorySlot = true)) }
            // 聊天历史与深度注入项
            addAll(chatMessages)
            // 历史后固定指令（Post-history instructions）
            fixedMessages.afterHistory.forEach { piece ->
                add(piece.resolve())
            }
            // 续写目标消息（若有）
            continueTarget?.let(::add)
            // 尾部任务控制指令（如 Continue/Impersonate 提示）
            buildGenerationControlPiece(context)?.let { piece ->
                add(piece.resolve())
            }
            buildUserWritingDraft(context)?.let(::add)
        }
        // 若生成草稿为空，使用兜底提示词
        val fallbackDrafts = rawDrafts.ifEmpty {
            listOf(
                element = PromptMessageDraft(
                    role = fallbackRole(context),
                    content = fallbackPrompt(context),
                    source = PromptSource(fallbackSourceKind(context)),
                    retentionPriority = PRIORITY_ESSENTIAL,
                    canDrop = false,
                ),
            )
        }
        // 确保末尾轮次符合模型角色的协议要求（如以 user 轮次收尾触发回复）
        val drafts = ensureTerminalCharacterReplyTurn(
            drafts = fallbackDrafts,
            context = context,
        )
        // 调用 Finalizer 执行协议后处理、Token 预算裁剪与占位符替换
        val finalized = mRequestFinalizer.finalize(
            drafts = drafts,
            provider = context.provider,
            model = context.provider?.model,
            options = LLMGenerationOptions(
                temperature = context.provider?.temperature,
                maxTokens = context.maxResponseTokens,
                topP = context.provider?.topP,
            ),
            includeReasoningInContent = context.userWritingDraft == null,
            captureReasoning = true,
            maxContextTokens = context.maxContextTokens,
            maxResponseTokens = context.maxResponseTokens,
            postProcessingMode = readPostProcessingMode(context.provider),
            strictPromptPlaceholder = DEFAULT_STRICT_PROMPT_PLACEHOLDER,
            postProcessingNames = PromptPostProcessingNames(
                userName = context.userName,
                characterName = context.character.name,
            ),
            preOmittedItems = worldSelection.omittedItems,
            tokenizer = tokenizer,
            normalMemory = context.normalMemory.takeIf { context.generationMode.usesCharacterReplyTask() && context.summaryInstruction == null && context.userWritingDraft == null },
        )
        // 没有任何可用历史时拒绝推进摘要位置，避免仅凭指令或旧摘要覆盖新范围。
        if (context.summaryInstruction != null) {
            require(finalized.inspection.items.any { item ->
                item.sources.any { it.kind == PromptSourceKind.ChatHistory }
            }) { "No chat history fits in classic summary context" }
        }
        // 组装检查器元数据，仅为本轮涉及的世界书条目记录名称供检查器直观展示。
        val trackedWorldBookIds = context.vectorRecall.scores.keys + rawWorldInfo.matches.keys
        val worldBookNames = context.candidateLorebookEntries
            .asSequence()
            .filter { it.id in trackedWorldBookIds && it.name.isNotBlank() }
            .associate { it.id to it.name }
        val inspection = finalized.inspection.copy(
            vectorRecall = context.vectorRecall,
            worldBookMatches = rawWorldInfo.matches,
            worldBookNames = worldBookNames,
            regexExecutions = finalized.inspection.markRegexOmissions(regexHits),
            regexErrors = regexErrors,
        )
        val selectedWorldInfoIds = worldInfo.activatedEntries.map { it.id }.toSet()
        // 计算世界书时序推进后的下一状态
        val stateResult = mWorldBookActivator.resolveNextState(
            result = rawWorldInfo
                .filterEntries(selectedWorldInfoIds)
                .retainStateEntries(inspection),
        )
        return PromptBuildResult(
            request = finalized.request,
            retainedDrafts = finalized.retainedDrafts,
            worldInfoStateJson = stateResult.nextStateJson,
            inspection = inspection,
        )
    }

    /**
     * 构建聊天历史外侧的固定 Prompt 区段。
     *
     * 角色回复专用的主提示和 PHI 不进入 Continue/Impersonate，避免特殊任务与“生成下一条
     * 角色回复”的约束同时出现。
     *
     * @param context 聊天构建上下文
     * @param worldInfo 激活的世界书集合
     * @return 包含 beforeHistory 与 afterHistory 的分区对象
     */
    private fun buildFixedMessages(
        context: PromptBuildContext,
        worldInfo: WorldBookActivationResult,
    ): PromptSections {
        val beforeHistory = mutableListOf<PromptPiece>()
        val summaryPosition = readSummaryInjectionPosition().let { position ->
            if (context.summaryInstruction != null && position == SummaryInjectionPosition.None) {
                SummaryInjectionPosition.BeforeMain
            } else position
        }
        // 摘要注入：位于主提示词之前
        if (summaryPosition == SummaryInjectionPosition.BeforeMain) {
            buildSummaryPiece(context)?.let { beforeHistory += it }
        }
        // 主提示词描述的是“让角色生成下一条回复”这一任务，只能用于普通回复和重新生成。
        // 扮演用户或续写时继续注入角色卡覆盖提示，会让同一请求同时出现两个互斥目标。
        if (context.generationMode.usesCharacterReplyTask()) {
            beforeHistory += PromptPiece(
                role = LLMMessageRole.System,
                content = readCharacterMainPrompt(context),
                original = mPreferences.mainPrompt,
                source = PromptSource(PromptSourceKind.MainPrompt),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = false,
            )
        }
        // 摘要注入：位于主提示词之后
        if (summaryPosition == SummaryInjectionPosition.AfterMain) {
            buildSummaryPiece(context)?.let { beforeHistory += it }
        }
        // 插入 beforeCharacter 世界书条目
        worldInfo.beforeCharacter.forEach { entry ->
            beforeHistory += PromptPiece(
                role = LLMMessageRole.System,
                content = formatWorldInfo(entry.content),
                templates = if (mHasWorldInfoSlot) mapOf("0" to entry.content) else emptyMap(),
                source = PromptSource(
                    kind = PromptSourceKind.WorldInfo,
                    detail = entry.name,
                    referenceId = entry.id
                ),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = !entry.ignoreBudget,
            )
        }
        // 插入用户设定、角色定义、性格与场景
        beforeHistory += PromptPiece.required(
            role = LLMMessageRole.System,
            content = applyFormat(
                mPreferences.userPersonaFormat,
                "{{persona}}",
                context.userDescription
            ),
            sourceKind = PromptSourceKind.UserPersona,
        )
        beforeHistory += PromptPiece.required(
            role = LLMMessageRole.System,
            content = applyFormat(
                template = mPreferences.descriptionFormat,
                marker = "{{description}}",
                content = context.character.description,
            ),
            sourceKind = PromptSourceKind.CharacterDescription,
        )
        beforeHistory += PromptPiece.required(
            role = LLMMessageRole.System,
            content = formatPersonality(context.character.personality),
            sourceKind = PromptSourceKind.CharacterPersonality,
        )
        beforeHistory += PromptPiece.required(
            role = LLMMessageRole.System,
            content = formatScenario(context.character.scenario),
            sourceKind = PromptSourceKind.Scenario,
        )
        // 插入辅助提示词（低保留优先级）
        beforeHistory += PromptPiece(
            role = LLMMessageRole.System,
            content = mPreferences.auxiliaryPrompt,
            source = PromptSource(PromptSourceKind.AuxiliaryPrompt),
            retentionPriority = PRIORITY_AUXILIARY,
            canDrop = true,
        )
        // 插入 afterCharacter 世界书条目
        worldInfo.afterCharacter.forEach { entry ->
            beforeHistory += PromptPiece(
                role = LLMMessageRole.System,
                content = formatWorldInfo(entry.content),
                templates = if (mHasWorldInfoSlot) mapOf("0" to entry.content) else emptyMap(),
                source = PromptSource(
                    kind = PromptSourceKind.WorldInfo,
                    detail = entry.name,
                    referenceId = entry.id
                ),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = !entry.ignoreBudget,
            )
        }

        // 组装历史消息之后的固定指令区段
        val afterHistory = buildList {
            // PHI 与主提示词共同约束“下一条角色回复”，特殊生成模式必须由自己的任务提示接管。
            if (context.generationMode.usesCharacterReplyTask()) {
                add(
                    element = PromptPiece.required(
                        role = LLMMessageRole.User,
                        content = readCharacterPostHistoryInstructions(context),
                        sourceKind = PromptSourceKind.PostHistoryInstructions,
                        original = mPreferences.postHistoryInstructions,
                    ),
                )
            }
        }

        return PromptSections(
            beforeHistory = beforeHistory.filter { it.content.isNotBlank() },
            afterHistory = afterHistory.filter { it.content.isNotBlank() },
        )
    }

    /**
     * 收集按 depth 插入历史内部的摘要、作者注释、角色注释和世界书条目。
     *
     * 这里只保留相对深度和稳定排序键，实际索引必须等当前用户消息加入历史后再计算。
     *
     * @param context 聊天构建上下文
     * @param worldInfo 激活的世界书集合
     * @return 待按深度插入历史的片段列表
     */
    private fun buildInChatPieces(
        context: PromptBuildContext,
        worldInfo: WorldBookActivationResult,
    ): List<InChatPromptPiece> {
        val pieces = mutableListOf<InChatPromptPiece>()
        // 注入群聊/单聊内嵌摘要（InChat 模式）
        if (readSummaryInjectionPosition() == SummaryInjectionPosition.InChat) {
            buildSummaryPiece(context)?.let { piece ->
                pieces += InChatPromptPiece(
                    role = readSummaryInjectionRole().toMessageRole(),
                    content = piece.content,
                    source = piece.source,
                    retentionPriority = PRIORITY_ESSENTIAL,
                    canDrop = false,
                    depth = readSummaryInjectionDepth(),
                    order = SUMMARY_ORDER,
                    tieBreaker = Long.MIN_VALUE,
                )
            }
        }
        // 注入 AN Top 世界书条目
        worldInfo.anTop.forEachIndexed { index, entry ->
            pieces += InChatPromptPiece(
                role = LLMMessageRole.System,
                content = entry.content,
                source = PromptSource(
                    kind = PromptSourceKind.WorldInfo,
                    detail = entry.name,
                    referenceId = entry.id
                ),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = !entry.ignoreBudget,
                depth = USER_NOTE_DEPTH,
                order = AN_TOP_ORDER,
                tieBreaker = index.toLong(),
            )
        }
        // 注入当前会话的作者注释（User Note）
        context.session.userNote.takeIf { it.isNotBlank() }?.let { text ->
            pieces += InChatPromptPiece(
                role = LLMMessageRole.System,
                content = text,
                source = PromptSource(PromptSourceKind.UserNote),
                retentionPriority = PRIORITY_USER_NOTE,
                canDrop = true,
                depth = USER_NOTE_DEPTH,
                order = USER_NOTE_ORDER,
                tieBreaker = Long.MIN_VALUE,
            )
        }
        // 注入 AN Bottom 世界书条目
        worldInfo.anBottom.forEachIndexed { index, entry ->
            pieces += InChatPromptPiece(
                role = LLMMessageRole.System,
                content = entry.content,
                source = PromptSource(
                    kind = PromptSourceKind.WorldInfo,
                    detail = entry.name,
                    referenceId = entry.id
                ),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = !entry.ignoreBudget,
                depth = USER_NOTE_DEPTH,
                order = AN_BOTTOM_ORDER,
                tieBreaker = index.toLong(),
            )
        }
        // Character Note 通常直接约束角色输出，在扮演用户和续写时与本轮任务存在同类冲突。
        if (context.generationMode.usesCharacterReplyTask()) {
            context.character.depthPromptPrompt.takeIf { it.isNotBlank() }?.let { text ->
                pieces += InChatPromptPiece(
                    role = context.character.depthPromptRole.toMessageRole(),
                    content = text,
                    source = PromptSource(PromptSourceKind.CharacterNote),
                    retentionPriority = PRIORITY_CHARACTER_NOTE,
                    canDrop = true,
                    depth = context.character.depthPromptDepth.coerceAtLeast(0),
                    order = CHARACTER_NOTE_ORDER,
                    tieBreaker = Long.MIN_VALUE + 1,
                )
            }
        }
        // 注入 At Depth 泛型深度世界书分组条目
        worldInfo.depthEntries.forEach { group ->
            val sources = group.entries.map { entry ->
                PromptSource(
                    kind = PromptSourceKind.WorldInfo,
                    detail = entry.name,
                    referenceId = entry.id
                )
            }
            val first = group.entries.firstOrNull() ?: return@forEach
            pieces += InChatPromptPiece(
                role = group.role,
                content = group.entries.joinToString("\n") { entry -> entry.content },
                source = sources.first(),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = group.entries.none { entry -> entry.ignoreBudget },
                depth = group.depth.coerceAtLeast(0),
                order = first.order,
                tieBreaker = first.id,
                sources = sources,
            )
        }
        return pieces
    }

    /**
     * 将示例对话和示例位置世界书条目转换为可独立裁剪的消息块。
     *
     * 无法识别发言者格式的块以 system 原文保留，防止第三方角色卡示例在导入后静默丢失。
     *
     * @param context 聊天构建上下文
     * @param worldInfo 激活的世界书集合
     * @param behavior 示例对话保留策略枚举
     * @return 示例对话消息片段列表
     */
    private fun buildExamplePieces(
        context: PromptBuildContext,
        worldInfo: WorldBookActivationResult,
        behavior: ExampleDialogueBehavior,
    ): List<PromptPiece> {
        if (behavior == ExampleDialogueBehavior.Disabled) return emptyList()
        val retentionPriority = PromptRetentionPolicy.examplePriority(behavior)
        // 示例对话以 <START> 分块，每个块作为独立的上下文预算单元。
        val blocks = buildList {
            worldInfo.exampleBefore.forEach { entry -> add(entry.content) }
            // 会话开关仅控制角色卡示例，示例位置世界书继续遵循全局策略。
            if (context.session.includeCharacterExamples) {
                addAll(parseExampleBlocks(context.character.examplesOfDialogue))
            }
            worldInfo.exampleAfter.forEach { entry -> add(entry.content) }
        }
        return blocks
            .filter { it.isNotBlank() }
            .flatMap { block ->
                buildList {
                    val marker = mPreferences.newExampleChatPrompt
                    if (marker.isNotBlank()) {
                        add(
                            element = PromptPiece(
                                role = LLMMessageRole.System,
                                content = marker,
                                source = PromptSource(PromptSourceKind.ExampleDialogue),
                                retentionPriority = retentionPriority,
                                canDrop = true,
                            ),
                        )
                    }
                    val parsed = parseExampleMessages(
                        block = block,
                        userName = context.userName,
                        characterName = context.character.name,
                    )
                    if (parsed.isEmpty()) {
                        add(
                            element = PromptPiece(
                                role = LLMMessageRole.System,
                                content = block,
                                source = PromptSource(PromptSourceKind.ExampleDialogue),
                                retentionPriority = retentionPriority,
                                canDrop = true,
                            ),
                        )
                    } else {
                        parsed.forEach { message ->
                            add(
                                element = PromptPiece(
                                    role = message.role,
                                    content = message.content,
                                    source = PromptSource(PromptSourceKind.ExampleDialogue),
                                    retentionPriority = retentionPriority,
                                    canDrop = true,
                                ),
                            )
                        }
                    }
                }
            }
    }

    /**
     * 构建新聊天标记（New Chat Marker）消息草稿。
     *
     * @param context 聊天构建上下文
     * @return 若存在新聊天提示词则返回草稿，否则返回 null
     */
    private fun buildNewChatPiece(
        context: PromptBuildContext,
    ): PromptMessageDraft? {
        if (context.messages.isEmpty() && context.currentUserMessage.isNullOrBlank()) return null
        val marker = mPreferences.newChatPrompt
        if (marker.isBlank()) return null
        return PromptPiece(
            role = LLMMessageRole.System,
            content = marker,
            source = PromptSource(PromptSourceKind.NewChatMarker),
            retentionPriority = PRIORITY_NEW_CHAT,
            canDrop = true,
        )
            .resolve()
    }

    /**
     * 组装真实聊天历史，并把所有 depth 注入项插入最终相对位置。
     *
     * 同一插入点先按世界书 order、再按稳定 tieBreaker 排序；最后一条真实历史不可裁剪，
     * 以维持当前生成任务与用户最近输入的一致性。
     *
     * @param historyMessages 已做正则替换的历史消息列表
     * @param context 聊天构建上下文
     * @param inChatPieces 待深度注入的片段列表
     * @return 组装完成的消息草稿列表
     */
    private fun buildChatMessages(
        historyMessages: List<ChatMessage>,
        context: PromptBuildContext,
        inChatPieces: List<InChatPromptPiece>,
    ): List<PromptMessageDraft> {
        val lastHistoryIndex = historyMessages.lastIndex
        val latestUserId = historyMessages.lastOrNull { it.source == ChatMessage.Source.User }?.id
        // 映射历史消息草稿，除最后一条外均允许在超出预算时被裁剪
        val chatMessages = historyMessages.mapIndexed { index, message ->
            val hasImages =
                message.id in context.imageCaptions || !context.messageImages[message.id].isNullOrEmpty()
                    || !context.unavailableImages[message.id].isNullOrEmpty()
            val protectsUserImages = hasImages && message.id == latestUserId
            message.toPromptDraft(
                retentionPriority = PromptRetentionPolicy.HISTORY,
                canDrop = index != lastHistoryIndex && !protectsUserImages,
            ).copy(
                images = context.messageImages[message.id].orEmpty(),
                unavailableImages = context.unavailableImages[message.id].orEmpty(),
            )
        }.toMutableList()
        // 若存在当前用户正在输入的消息，执行正则替换并作为末尾 User 消息加入
        context.currentUserMessage?.takeIf { it.isNotBlank() }?.let { textValue ->
            val regexResult = mRegexProcessor.applyPrompt(
                input = textValue,
                source = RegexMessageSource.User,
                scripts = context.regexScripts,
                macros = RegexScriptRuntime.macros(
                    userName = context.userName,
                    characterName = context.character.name,
                    userDescription = context.userDescription,
                    scenario = context.character.scenario,
                ),
                depth = 0,
            )
            val expanded = resolve(regexResult.text, textValue)
            val source = PromptSource(PromptSourceKind.ChatHistory, "Current user message")
            chatMessages += PromptMessageDraft(
                role = LLMMessageRole.User,
                content = expanded.text,
                source = source,
                sources = listOf(source) + expanded.outletSources(),
                captionDependencies = expanded.captionDependencies(),
                retentionPriority = PRIORITY_ESSENTIAL,
                canDrop = false,
            )
        }
        if (chatMessages.isEmpty() || inChatPieces.isEmpty()) return chatMessages

        // 计算所有深度注入项在当前消息列表中的目标索引并分组排序
        val injections = inChatPieces
            .mapNotNull { piece ->
                val resolved = piece.resolve()
                if (resolved.content.isBlank()) null else piece.insertionIndex(chatMessages) to (piece to resolved)
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, pieces) ->
                pieces.sortedWith(
                    comparator = compareBy<Pair<InChatPromptPiece, PromptMessageDraft>> { pair ->
                        pair.first.order
                    }.thenBy { pair -> pair.first.tieBreaker },
                )
                    .map { pair -> pair.second }
            }

        // 将注入项插入聊天历史对应相对位置
        return buildList {
            for (index in 0..chatMessages.size) {
                injections[index]?.let { items -> addAll(items) }
                if (index < chatMessages.size) add(chatMessages[index])
            }
        }
    }

    /**
     * 计算深度注入项在消息列表中的插入下标。
     *
     * depth=0 表示追加到聊天末尾；depth=1 表示插入到最后一条消息之前，以此类推。
     */
    private fun InChatPromptPiece.insertionIndex(chatMessages: List<PromptMessageDraft>): Int {
        return (chatMessages.size - depth).coerceIn(
            minimumValue = 0,
            maximumValue = chatMessages.size
        )
    }

    /**
     * 构建位于完整聊天上下文末尾的生成任务提示。
     *
     * Impersonate 与 Continue 使用 user 角色，确保严格要求用户末尾轮次的模型
     * 不会把控制指令提升到开头，也不会因最后一条是 system 而返回空结果。
     *
     * @param context 聊天构建上下文
     * @return 控制指令 PromptPiece，普通模式返回 null
     */
    private fun buildGenerationControlPiece(context: PromptBuildContext): PromptPiece? {
        // Classic 复用普通上下文，但最终任务必须明确要求生成摘要。
        context.summaryInstruction?.let { instruction ->
            return PromptPiece.required(
                role = LLMMessageRole.User,
                content = instruction,
                sourceKind = PromptSourceKind.SummaryTask,
            )
        }
        return when (context.generationMode) {
            PromptGenerationMode.Normal,
            PromptGenerationMode.Regenerate -> null

            PromptGenerationMode.Continue -> PromptPiece.required(
                role = LLMMessageRole.User,
                content = mPreferences.continueNudgePrompt,
                sourceKind = PromptSourceKind.ContinueNudge,
            )

            PromptGenerationMode.Impersonate -> PromptPiece.required(
                role = LLMMessageRole.User,
                content = mPreferences.impersonationPrompt,
                sourceKind = PromptSourceKind.ImpersonationNudge,
            )
        }?.takeIf { it.content.isNotBlank() }
    }

    /**
     * 根据本轮预设快照追加输入框续写任务，让检查器和预算器追踪该必需区段。
     *
     * 按草稿宏分段解析模板后再插入原文，避免原文或其他宏展开结果被二次解析。
     * 模板省略草稿宏时把原文附在末尾，显式清空模板不会重新注入默认指令。
     * @param context 本次只读生成上下文。
     * @return 仅输入框代写模式存在的末尾任务消息。
     */
    private fun buildUserWritingDraft(
        context: PromptBuildContext,
    ): PromptMessageDraft? {
        val originalDraft = context.userWritingDraft ?: return null
        require(context.generationMode == PromptGenerationMode.Impersonate) { "User writing requires impersonation mode" }
        val template = mPreferences.userWritingPrompt
        return buildUserWritingPrompt(template, originalDraft) { part ->
            resolve(part, template).text
        }
    }

    /**
     * 普通生成应由 user 轮次触发。
     *
     * PHI、depth=0 世界书或仅有角色开场白时，请求可能以 system/assistant 结束；
     * 此处追加最小任务提示，兼容要求由 user 轮次触发生成的模型和协议实现。
     *
     * @param drafts 原始构建消息草稿列表
     * @param context 聊天构建上下文
     * @return 确保以合法触发轮次收尾的消息草稿列表
     */
    private fun ensureTerminalCharacterReplyTurn(
        drafts: List<PromptMessageDraft>,
        context: PromptBuildContext,
    ): List<PromptMessageDraft> {
        if (context.summaryInstruction != null) return drafts
        if (!context.generationMode.usesCharacterReplyTask()) return drafts
        if (drafts.lastOrNull()?.role == LLMMessageRole.User) return drafts
        val nudge = resolveCharacterReplyNudge(mPreferences.characterReplyNudgePrompt, mMacroScope)
        val source = PromptSource(PromptSourceKind.CharacterReplyNudge)
        return drafts + PromptMessageDraft(
            role = LLMMessageRole.User,
            content = nudge.text.trim(),
            source = source,
            sources = listOf(source) + nudge.outletSources(),
            captionDependencies = nudge.captionDependencies(),
            retentionPriority = PRIORITY_ESSENTIAL,
            canDrop = false,
        )
    }

    /** 特殊模式即使上下文为空，也不能回退到要求角色回复的主提示词。 */
    private fun fallbackPrompt(context: PromptBuildContext): String {
        return when (context.generationMode) {
            PromptGenerationMode.Normal,
            PromptGenerationMode.Regenerate -> mPreferences.mainPrompt

            PromptGenerationMode.Continue -> mPreferences.continueNudgePrompt
            PromptGenerationMode.Impersonate -> mPreferences.impersonationPrompt
        }
    }

    /** 获取兜底提示词的消息角色。 */
    private fun fallbackRole(context: PromptBuildContext): LLMMessageRole {
        return if (context.generationMode.usesCharacterReplyTask()) {
            LLMMessageRole.System
        } else {
            LLMMessageRole.User
        }
    }

    /** 获取兜底提示词的来源类型枚举。 */
    private fun fallbackSourceKind(context: PromptBuildContext): PromptSourceKind {
        return when (context.generationMode) {
            PromptGenerationMode.Normal,
            PromptGenerationMode.Regenerate -> PromptSourceKind.MainPrompt

            PromptGenerationMode.Continue -> PromptSourceKind.ContinueNudge
            PromptGenerationMode.Impersonate -> PromptSourceKind.ImpersonationNudge
        }
    }

    /** 将固定消息片段解析宏变量后转换为消息草稿。 */
    private fun PromptPiece.resolve(): PromptMessageDraft {
        val resolved = resolve(content, original, templates)
        return PromptMessageDraft(
            role = role,
            content = resolved.text.trim(),
            source = source,
            sources = listOf(source) + resolved.outletSources(),
            captionDependencies = resolved.captionDependencies(),
            retentionPriority = retentionPriority,
            canDrop = canDrop,
        )
    }

    /** 将深度注入片段解析宏变量后转换为消息草稿。 */
    private fun InChatPromptPiece.resolve(): PromptMessageDraft {
        val resolved = resolve(content)
        return PromptMessageDraft(
            role = role,
            content = resolved.text.trim(),
            source = source,
            retentionPriority = retentionPriority,
            canDrop = canDrop,
            sources = sources + resolved.outletSources(),
            captionDependencies = resolved.captionDependencies(),
        )
    }

    /** 只计入实际使用的宏，避免为未展开或已裁剪的片段发送图片。 */
    private fun MacroExpansion.captionDependencies(): Set<Long> {
        if (mCaptionDependencies.isEmpty()) return emptySet()
        return bindings.flatMapTo(mutableSetOf()) { mCaptionDependencies[it.reference.name].orEmpty() }
    }

    /** 将实际求值的插槽绑定到最终消息上，避免只凭激活状态推断已发送。 */
    private fun MacroExpansion.outletSources(): List<PromptSource> {
        if (mOutletEntries.isEmpty()) return emptyList()
        return bindings.filter { it.reference.name == "outlet" }
            .flatMap { mOutletEntries[it.reference.argument].orEmpty() }
            .filter { it.content.isNotBlank() }
            .map { PromptSource(PromptSourceKind.WorldInfo, it.name, it.id) }
            .distinct()
    }

    /** 调用宏解析器执行占位符替换。 */
    private fun resolve(
        text: String,
        original: String = text,
        templates: Map<String, String> = emptyMap(),
    ): MacroExpansion {
        val values = templates.mapValues { MacroValue.Template(it.value, mMacroScope) } +
            ("original" to MacroValue.Template(original))
        return promptMacroExpander.expand(text, mMacroScope.withValues(values))
    }

    /** 将数据库聊天消息实体转换为 Prompt 消息草稿对象。 */
    private fun ChatMessage.toPromptDraft(
        retentionPriority: Int,
        canDrop: Boolean,
    ): PromptMessageDraft {
        val role = when (source) {
            ChatMessage.Source.User -> LLMMessageRole.User
            ChatMessage.Source.Char -> LLMMessageRole.Assistant
            ChatMessage.Source.System -> LLMMessageRole.System
            ChatMessage.Source.Summary -> error("Summary snapshots must not be added to chat history")
        }
        return PromptMessageDraft(
            role = role,
            content = content,
            source = PromptSource(
                kind = PromptSourceKind.ChatHistory,
                detail = "Message #$id",
                referenceId = id
            ),
            retentionPriority = retentionPriority,
            canDrop = canDrop,
        )
    }

    /**
     * 过滤历史消息中的 `<think>...</think>` 推理标签块。
     *
     * 已保存的推理块只用于 UI 展示；默认不再带回后续上下文，避免模型复读或继承旧思路。
     */
    private fun List<ChatMessage>.sanitizeThinkBlocks(imageMessageIds: Set<Long>): List<ChatMessage> {
        if (mPreferences.includeThinkInContext) return this
        return mapNotNull { message ->
            val cleaned = message.content.stripThinkBlocks().trim()
            when {
                cleaned.isBlank() && message.id !in imageMessageIds -> null
                cleaned == message.content -> message
                else -> message.copy(content = cleaned)
            }
        }
    }

    /** 获取当前 Provider 配置的 Prompt 后处理模式。 */
    private fun readPostProcessingMode(provider: LLMProvider?): PromptPostProcessingMode {
        val ordinal = provider?.promptPostProcessingMode
            ?: PromptPostProcessingMode.None.ordinal
        return PromptPostProcessingMode.fromOrdinal(ordinal)
    }

    /** 读取摘要注入位置配置。 */
    private fun readSummaryInjectionPosition(): SummaryInjectionPosition {
        return SummaryInjectionPosition.fromPersistedValue(mPreferences.summaryInjectionPosition)
    }

    /** 读取摘要在 InChat 模式下的注入深度。 */
    private fun readSummaryInjectionDepth(): Int {
        return mPreferences.summaryInjectionDepth.coerceAtLeast(0)
    }

    /** 读取摘要注入使用的消息角色。 */
    private fun readSummaryInjectionRole(): SummaryInjectionRole {
        return SummaryInjectionRole.fromPersistedValue(mPreferences.summaryInjectionRole)
    }

    /** 根据模板与当前摘要内容构建摘要消息片段。 */
    private fun buildSummaryPiece(context: PromptBuildContext): PromptPiece? {
        if (context.summary.isBlank()) return null
        val template = mPreferences.summaryInjectionTemplate
        val hasSummary = promptMacroExpander.references(template).any { it.name == "summary" }
        val content = if (hasSummary) template else "$template\n{{summary}}"
        return PromptPiece.required(
            role = LLMMessageRole.System,
            content = content,
            sourceKind = PromptSourceKind.Summary,
        )
    }

    /** 格式化世界书条目内容。 */
    private fun formatWorldInfo(content: String): String {
        return if (content.isBlank() || !mHasWorldInfoSlot) content else mPreferences.worldInfoFormat
    }

    /** 格式化场景描述文本。 */
    private fun formatScenario(content: String): String {
        return applyFormat(mPreferences.scenarioFormat, "{{scenario}}", content)
    }

    /** 格式化性格描述文本。 */
    private fun formatPersonality(content: String): String {
        return applyFormat(mPreferences.personalityFormat, "{{personality}}", content)
    }

    /** 通用模板占位符替换辅助函数。 */
    private fun applyFormat(template: String, marker: String, content: String): String {
        if (content.isBlank()) return content
        if (template.isBlank()) return content
        val slot = promptMacroExpander.references(marker).single()
        return if (promptMacroExpander.references(template)
                .any { it == slot }
        ) template else content
    }

    /** 读取并解析角色卡特定覆盖或全局的主提示词。 */
    private fun readCharacterMainPrompt(context: PromptBuildContext): String {
        return context.character.systemPrompt.trim().ifBlank { mPreferences.mainPrompt }
    }

    /** 读取角色卡覆盖或全局的历史后指令，原始预设在求值时作为模板绑定。 */
    private fun readCharacterPostHistoryInstructions(context: PromptBuildContext): String {
        return context.character.postHistoryInstructions.trim()
            .ifBlank { mPreferences.postHistoryInstructions }
    }

    /** 包含历史前与历史后固定系统消息的分区容器。 */
    private data class PromptSections(
        /** 插入聊天历史之前的 Prompt 内容列表。 */
        val beforeHistory: List<PromptPiece>,
        /** 插入聊天历史之后的 Prompt 内容列表。 */
        val afterHistory: List<PromptPiece>
    )

    /** 尚未执行最终宏展开的固定消息片段。 */
    private data class PromptPiece(
        /** 当前对象在业务流程中承担的角色。 */
        val role: LLMMessageRole,
        /** 当前对象承载的正文内容。 */
        val content: String,
        /** 产生当前数据的来源。 */
        val source: PromptSource,
        /** Prompt 超出预算时保留当前内容的优先级。 */
        val retentionPriority: Int,
        /** Prompt 超出预算时是否允许移除当前内容。 */
        val canDrop: Boolean,
        /** 宏展开或后处理前保留的原始 Prompt 内容。 */
        val original: String = content,
        /** 格式槽中的模板正文，在原会话作用域内求值。 */
        val templates: Map<String, String> = emptyMap(),
    ) {
        companion object {
            /** 创建不可裁剪的核心必需片段。 */
            fun required(
                role: LLMMessageRole,
                content: String,
                sourceKind: PromptSourceKind,
                original: String = content,
            ): PromptPiece {
                return PromptPiece(
                    role = role,
                    content = content,
                    source = PromptSource(sourceKind),
                    retentionPriority = PRIORITY_ESSENTIAL,
                    canDrop = false,
                    original = original,
                )
            }
        }
    }

    /** 包含深度排序元数据的历史内部注入片段。 */
    private data class InChatPromptPiece(
        /** 当前对象在业务流程中承担的角色。 */
        val role: LLMMessageRole,
        /** 当前对象承载的正文内容。 */
        val content: String,
        /** 产生当前数据的来源。 */
        val source: PromptSource,
        /** Prompt 超出预算时保留当前内容的优先级。 */
        val retentionPriority: Int,
        /** Prompt 超出预算时是否允许移除当前内容。 */
        val canDrop: Boolean,
        /** 当前内容相对聊天末尾的插入或扫描深度。 */
        val depth: Int,
        /** 当前对象在同类数据中的排序值。 */
        val order: Int,
        /** 业务优先级相同时用于保持稳定顺序的次级排序值。 */
        val tieBreaker: Long,
        /** 当前 Prompt 项合并后保留的原始来源列表。 */
        val sources: List<PromptSource> = listOf(source)
    )

    private companion object {
        /** 辅助提示词（Auxiliary Prompt）的上下文保留优先级。 */
        const val PRIORITY_AUXILIARY = 20

        /** 新对话标记提示词（New Chat Marker）的上下文保留优先级。 */
        const val PRIORITY_NEW_CHAT = 30

        /** 用户便签（User Note / AN）的上下文保留优先级。 */
        const val PRIORITY_USER_NOTE = 300

        /** 角色深度提示（Character Note / Depth Prompt）的上下文保留优先级。 */
        const val PRIORITY_CHARACTER_NOTE = 310

        /** 核心关键内容（如预算内世界书、摘要等）的上下文保留优先级。 */
        const val PRIORITY_ESSENTIAL = 1_000

        /** 用户便签（User Note / AN）默认插入的聊天历史深度（倒数第 4 条）。 */
        const val USER_NOTE_DEPTH = 4

        /** 摘要在同一深度插入时的内部排序序号（极小值保证排在最前）。 */
        const val SUMMARY_ORDER = Int.MIN_VALUE

        /** AN Top 世界书条目在同一深度插入时的内部排序序号。 */
        const val AN_TOP_ORDER = Int.MIN_VALUE + 1

        /** 用户便签在同一深度插入时的内部排序序号。 */
        const val USER_NOTE_ORDER = Int.MIN_VALUE + 2

        /** AN Bottom 世界书条目在同一深度插入时的内部排序序号。 */
        const val AN_BOTTOM_ORDER = Int.MIN_VALUE + 3

        /** 角色深度提示在同一深度插入时的内部排序序号。 */
        const val CHARACTER_NOTE_ORDER = Int.MIN_VALUE + 4
    }
}

/** 单聊 Prompt 构建结果及需要回写会话的运行时元数据。 */
data class PromptBuildResult(
    /** 实际提交给模型的请求。 */
    val request: LLMGenerationRequest,
    /** 本次构建后的世界书 timed effects 状态，需要由会话持久化。 */
    val worldInfoStateJson: String,
    /** 宏展开、后处理和最终预算完成后的可解释 Prompt 明细。 */
    val inspection: PromptInspection,
    /** 最终化前保留来源的只读草稿，Agent 在此基础上加入工具预算。 */
    @Transient val retainedDrafts: List<PromptMessageDraft> = emptyList()
)

/** 将世界书条目设定的角色 Int 值映射为大模型消息角色枚举。 */
private fun Int.toMessageRole(): LLMMessageRole {
    return when (this) {
        LorebookEntry.ROLE_USER -> LLMMessageRole.User
        LorebookEntry.ROLE_ASSISTANT -> LLMMessageRole.Assistant
        else -> LLMMessageRole.System
    }
}

/** 解析示例对话原始字符串为按 `<START>` 划分的消息块列表。 */
private fun parseExampleBlocks(examples: String): List<String> {
    if (examples.isBlank() || examples.trim() == "<START>") return emptyList()
    val normalized = if (examples.trimStart().startsWith(prefix = "<START>", ignoreCase = true)) {
        examples.trim()
    } else {
        "<START>\n${examples.trim()}"
    }
    return normalized
        .split(Regex("<START>", RegexOption.IGNORE_CASE))
        .drop(1)
        .map { "<START>\n${it.trim()}" }
        .filter { it.trim() != "<START>" }
}
