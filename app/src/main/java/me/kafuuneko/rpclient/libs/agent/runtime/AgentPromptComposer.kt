package me.kafuuneko.rpclient.libs.agent.runtime

import java.util.concurrent.ConcurrentHashMap
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.llm.RoutingSessionId
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.messageWithBlocks
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.memory.MemoryPromptRenderer
import me.kafuuneko.rpclient.libs.memory.MemoryRetriever
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspectionItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.request.DEFAULT_STRICT_PROMPT_PLACEHOLDER
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptFinalizationResult
import me.kafuuneko.rpclient.libs.prompt.request.PromptPostProcessingNames
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository

/**
 * Agent 初次最终化与完整发送投影的唯一入口。
 * - 世界书及 Prompt Regex 只复用输入草稿，不在工具循环里重新激活。
 * - 系统指令和工具 Schema 先计量，后续交换段只向冻结前缀尾部追加。
 */
class AgentPromptComposer(
    private val mRuns: AgentRunRepository,
    private val mRegistry: ToolRegistry,
    private val mScenes: SceneStateRepository,
    private val mData: AgentLocalDataRepository,
    private val mTokenizers: PromptTokenizerRegistry,
    private val mFinalizer: PromptRequestFinalizer,
) {
    private val mInspections = ConcurrentHashMap<String, PromptInspection>()

    /** 整库替换后丢弃旧前缀，检查器不能跨库复用会话 ID。 */
    fun clearInspections() {
        mInspections.clear()
    }

    /** 等待恢复及新运行开始前重新读取配置，用冻结指纹定位对应版本。 */
    suspend fun refreshTools() = mRegistry.refresh()

    /** 回答或确认之前核对实际调用的现行契约，避免内存中保留的旧处理器越过配置变更。 */
    suspend fun validatePending(checkpoint: AgentRuntimeCheckpoint, token: AgentExecutionToken) {
        val plan = checkpoint.plan
        checkpoint.pending?.calls.orEmpty().mapNotNull { plan.toolNames[it.name] }.distinct()
            .forEach { id ->
                val current = mRegistry.find(id)
                    ?: throw AgentRuntimeException(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
                if (current.digest != plan.toolDigests[id]) throw AgentRuntimeException(
                    ToolErrorCode.TOOL_CONTRACT_CHANGED
                )
                mRuns.authorizeTool(token, current.definition)
            }
    }

    /** 恢复前保护检查点引用的工具版本，缺失旧版本仍明确拒绝续跑。 */
    fun retainTools(runId: String, digests: Collection<String>) = mRegistry.retain(runId, digests)

    /** 运行终止后释放内存中的指纹保留记录。 */
    fun releaseTools(runId: String) = mRegistry.release(runId)

    /** 整库替换后丢弃旧工具处理器及检查器引用。 */
    suspend fun clearTools() = mRegistry.clear()

    /** 返回最近的 Agent 发送投影，原始交换链不进入页面状态。 */
    fun inspection(conversation: ConversationRef): PromptInspection? =
        mInspections[conversation.key]

    /**
     * 为检查器保存最终发送投影的计量与遗漏明细。
     *
     * @param plan 当前轮次的预算、来源与工具指纹。
     * @param projection 实际发送的工具请求。
     */
    fun recordProjection(
        plan: AgentTurnPlan,
        projection: LLMToolGenerationRequest = request(plan)
    ) {
        val request = projection
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        // 按消息粒度计量基础前缀，标注剧情状态来源供检查器区分。
        val items = request.base.messages.mapIndexed { index, message ->
            val hasScene =
                message.content.startsWith("[Scene state") || message.content.contains("\n\n[Scene state (revision=")
            val source =
                PromptSource(if (hasScene) PromptSourceKind.SceneState else PromptSourceKind.Other)
            PromptInspectionItem(
                index,
                message.role,
                listOf(source),
                tokenizer.countMessage(message),
                message.content,
                message.images
            )
        }.toMutableList()
        // 按冻结指纹拼接本轮暴露给模型的工具契约快照。
        val definitions =
            request.tools.joinToString("\n") {
                mRegistry.find(
                    it.toolId,
                    plan.toolDigests[it.toolId]
                )?.snapshotJson.orEmpty()
            }
        if (definitions.isNotEmpty()) items.add(
            PromptInspectionItem(
                items.size,
                LLMMessageRole.System,
                listOf(PromptSource(PromptSourceKind.Other)),
                tokenizer.countText(definitions),
                definitions
            )
        )
        // 缓存与真实发送同源的 Token 统计结果，不暴露原始工具交换链。
        mInspections[plan.input.conversation.key] = PromptInspection(
            plan.input.provider.model,
            tokenizer.name,
            tokenizer.strategy,
            contextLimit = plan.input.provider.contextTokens,
            responseReserve = plan.input.provider.maxTokens,
            promptBudget = plan.input.provider.contextTokens - plan.input.provider.maxTokens,
            finalTokenCount = inputTokens(plan, request).coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt(),
            items = items,
            omittedItems = plan.omittedItems,
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(plan.input.provider.promptPostProcessingMode)
        )
    }

    /**
     * 用生成入口已捕获的活动预设组装 Agent 提示词，并冻结可用工具定义。
     *
     * @param input 本轮基础请求及其预设快照。
     * @param token 本轮运行令牌。
     * @return 工具循环与恢复流程共用的运行计划。
     */
    suspend fun prepare(
        input: AgentTurnInput,
        token: AgentExecutionToken
    ): AgentTurnPlan {
        // 复用基础请求的快照，避免预设切换导致同一轮使用不同来源的模板。
        val templates = input.templates
        val scope = MacroScope(input.macros.mapValues { MacroValue.Literal(it.value) })
        val render: (String) -> String = { text -> promptMacroExpander.expand(text, scope).text }
        val instruction = listOf(
            templates.agentInstruction, templates.agentToolGuidance,
            templates.agentGroupInstruction.takeIf { input.conversation is ConversationRef.Group }
                .orEmpty()
        ).map(render).filter(String::isNotBlank).joinToString("\n\n")
        // 组装固定系统前缀、当前剧情状态与去重后的可见记忆上下文。
        val scene = mScenes.forGeneration(input.conversation, input.replacingMessageId)
        val prefix = listOfNotNull(
            input.provider.systemPrompt.takeIf(String::isNotBlank)
                ?.let { LLMMessage(LLMMessageRole.System, it) },
            instruction.takeIf(String::isNotBlank)?.let { LLMMessage(LLMMessageRole.System, it) },
            scene.stateJson.takeIf { it != "{}" }
                ?.let {
                    LLMMessage(
                        LLMMessageRole.System,
                        "[Scene state (revision=${scene.revision})]\n$it"
                    )
                })
        val memoryText = recallMemory(input, token, scope)
        val fixedPrefix = prefix + listOfNotNull(
            memoryText.takeIf(String::isNotBlank)?.let { LLMMessage(LLMMessageRole.System, it) })
        val request = input.request.copy(
            messages = fixedPrefix + input.request.messages,
            includeReasoningInContent = false,
            routingSessionId = RoutingSessionId.forConversation(if (input.conversation is ConversationRef.Single) "chat:${input.conversation.id}" else "group:${input.conversation.id}"),
            isPromptFinalized = true
        )
        return AgentTurnPlan(
            input.copy(request = request),
            providerDigest(input.provider),
            emptyMap(),
            render(templates.agentFinalize),
            render(templates.agentToolErrorGuidance),
            render(if (input.conversation is ConversationRef.Single) templates.summarizePrompt else templates.groupSummarizePrompt) + "\n\n" + render(
                templates.agentCompactionGuidance
            ),
            prefixMessageCount = fixedPrefix.size
        )
    }

    /** 先按授权和相关性召回，再以最终模板计量独立记忆预算。 */
    private suspend fun recallMemory(
        input: AgentTurnInput,
        token: AgentExecutionToken,
        scope: MacroScope
    ): String {
        val templates = input.templates
        // 普通召回已注入角色记忆时，只补本会话的数据。
        val hasMemory =
            input.drafts.any { draft -> draft.sources.any { it.kind == PromptSourceKind.Memory } }
        val memories = mData.memories(
            ToolExecutionContext(
                token,
                0,
                "prepare",
                input.characterId,
                input.personaId
            )
        ).filterNot { hasMemory && it.ref.table == MemoryTable.Character }
        val recentTexts = input.drafts.filter { draft ->
            draft.sources.any { it.kind == PromptSourceKind.ChatHistory }
        }.takeLast(3).map { it.content }.ifEmpty {
            input.request.messages.filter { it.role == LLMMessageRole.User || it.role == LLMMessageRole.Assistant }
                .takeLast(3).map { it.content }
        }
        val ranked = MemoryRetriever.rank(memories, recentTexts)
        val candidates =
            (ranked + memories.filter { it.ref.table != MemoryTable.Character }).distinctBy { it.ref }
        val items = mutableListOf<String>()
        val tokenizer = mTokenizers.resolve(input.provider)
        val maxItems = AppModel.normalMemoryMaxItems.coerceIn(1, 20)
        val maxTokens = AppModel.normalMemoryMaxTokens.coerceIn(128, 4096)
        // 用最终模板计量，过长条目可跳过，后面的短条目仍有机会装入。
        for (entry in candidates) {
            val item = MemoryPromptRenderer.renderItem(
                entry.fields.content.body.take(400),
                templates,
                scope
            )
            if (item.isNotBlank() && tokenizer.countText(
                    MemoryPromptRenderer.renderContext(
                        items + item,
                        templates,
                        scope
                    )
                ) <= maxTokens
            ) items += item
            if (items.size == maxItems) break
        }
        return MemoryPromptRenderer.renderContext(items, templates, scope)
    }

    /** 输入和输出预留使用与 HTTP 相同的编码投影；图片只计资源 Token，不计 Base64。 */
    fun inputTokens(plan: AgentTurnPlan, request: LLMToolGenerationRequest): Long {
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        return tokenizer.countText(
            ToolWireRequest.encode(
                plan.input.provider.toConfig(),
                request,
                plan.input.streaming
            ) { it.uuid }).toLong() +
            tokenizer.countImages(request.base.messages.flatMap { it.images })
    }

    /**
     * 使用真实协议投影为下一次请求预留收尾空间。
     *
     * @param plan 当前工具契约及模型设置。
     * @param history 已进入历史的完整交换。
     * @param exchange 待追加的调用及其结果。
     * @return 配对完整的交换。裁剪至下限后仍超额时，由运行层检查请求预算。
     */
    internal fun fitResultPages(
        plan: AgentTurnPlan,
        history: List<LLMToolExchange>,
        exchange: LLMToolExchange
    ): LLMToolExchange {
        val budget = plan.input.provider.contextTokens - plan.input.provider.maxTokens
        val base = request(plan)
        fun cost(candidate: LLMToolExchange): Long {
            val request = base.copy(exchanges = history + candidate)
            val finalizeCost = inputTokens(
                plan,
                request.copy(
                    choice = LLMToolChoice.None,
                    tailInstruction = plan.finalizeInstruction
                )
            )
            if (candidate.results.all { it["kind"]?.asString == "success" }) return finalizeCost
            return maxOf(
                finalizeCost,
                inputTokens(plan, request.copy(tailInstruction = plan.errorInstruction)),
            )
        }
        return fitToolExchange(
            exchange,
            budget,
            mTokenizers.resolve(plan.input.provider)::countText,
            ::cost
        )
    }

    /**
     * 为缩减后的交换生成省略记录，检查器只显示本地统计信息。
     *
     * @param plan 当前模型设置。
     * @param original 裁剪前的完整工具结果。
     * @param fitted 裁剪后用于构建模型请求的交换。
     * @return 每项被缩减的结果的 Token 差值。
     */
    internal fun resultOmissions(
        plan: AgentTurnPlan,
        original: LLMToolExchange,
        fitted: LLMToolExchange,
    ): List<PromptOmittedItem> {
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        return original.results.mapIndexedNotNull { index, result ->
            val kept = fitted.results[index]
            if (kept == result) return@mapIndexedNotNull null
            PromptOmittedItem(
                source = PromptSource(PromptSourceKind.Other),
                tokenCount = (tokenizer.countText(result.toString()) -
                    tokenizer.countText(kept.toString())).coerceAtLeast(0),
                reason = PromptOmissionReason.ContextBudget,
            )
        }
    }

    /** 按最新应用策略选取下次模型请求的工具，并保留本次请求的契约指纹。 */
    suspend fun selectTools(
        plan: AgentTurnPlan,
        runId: String,
        policy: AgentPolicy
    ): AgentTurnPlan {
        mRegistry.refresh()
        val tools = mRegistry.retainAvailable(runId, mRuns.enabledTools(policy))
            .filterNot { policy.memoryReadOnly && it.definition.writesMemory }
        return plan.copy(
            toolDigests = tools.associate { it.definition.toolId to it.digest },
            toolNames = tools.associate { it.definition.name to it.definition.toolId })
    }

    /** 用请求发出时的指纹定位处理器，保证已返回的工具调用使用原契约。 */
    fun request(plan: AgentTurnPlan): LLMToolGenerationRequest {
        val tools = plan.toolDigests.map { (id, digest) ->
            mRegistry.find(id, digest)?.definition
                ?: throw AgentRuntimeException(ToolErrorCode.TOOL_CONTRACT_CHANGED)
        }
        // 仅在发送投影合并前缀，检查点中的分段索引继续用于压缩与恢复。
        val base = plan.input.request
        val messages = applyPrefixPostProcessing(
            base.messages, plan.prefixMessageCount,
            PromptPostProcessingMode.fromOrdinal(plan.input.provider.promptPostProcessingMode)
        )
        return LLMToolGenerationRequest(
            base.copy(messages = messages),
            tools,
            systemPromptApplied = true
        )
    }

    /** 只压缩来源明确的旧聊天历史，活动工具交换和最新用户输入始终保留。 */
    fun compactionCandidates(input: AgentTurnInput): List<PromptMessageDraft> {
        val histories =
            input.drafts.filter { draft -> draft.sources.all { it.kind == PromptSourceKind.ChatHistory } }
        return histories.dropLast(2).takeWhile { it.canDrop && it.images.isEmpty() }
    }

    /**
     * 将已处理的旧历史替换为 Agent 本轮摘要。
     *
     * @param plan 待压缩的运行计划。
     * @param candidates 本次摘要实际处理的连续历史草稿。
     * @param summary 模型生成的摘要。
     * @return 带压缩边界和省略项的运行计划。
     */
    fun compact(
        plan: AgentTurnPlan,
        candidates: List<PromptMessageDraft>,
        summary: String
    ): AgentTurnPlan {
        val input = plan.input
        val boundary =
            candidates.flatMap { it.sources }.mapNotNull { it.referenceId }.maxOrNull() ?: 0
        val summaryDraft = PromptMessageDraft(
            LLMMessageRole.System,
            summary,
            PromptSource(PromptSourceKind.Summary, referenceId = boundary),
            100,
            false
        )
        val drafts = input.drafts.toMutableList()
        val first = drafts.indexOf(candidates.first())
        if (first < 0) return plan
        drafts.removeAll(candidates.toSet())
        drafts.add(first.coerceAtMost(drafts.size), summaryDraft)
        // 重新最终化只处理已冻结草稿，不重新扫描世界书或运行 Prompt Regex。
        val prefix = input.request.messages.take(plan.prefixMessageCount)
        val finalized = finalizeDrafts(plan, drafts, 0)
        val tokenizer = mTokenizers.resolve(input.provider)
        return plan.copy(
            input = input.copy(
                request = input.request.copy(messages = prefix + finalized.request.messages),
                drafts = finalized.retainedDrafts
            ),
            compactionCoveredMessageId = boundary,
            omittedItems = finalized.inspection.omittedItems + candidates.flatMap { draft ->
                val tokens = tokenizer.countText(draft.content)
                draft.sources.map { source ->
                    PromptOmittedItem(source, tokens, PromptOmissionReason.ContextBudget)
                }
            },
        )
    }

    /** 按真实协议开销重排冻结草稿，保护最新输入和首轮工具交换余量。 */
    fun reserveExchange(plan: AgentTurnPlan, reserve: Int): AgentTurnPlan {
        val input = plan.input
        val budget = input.provider.contextTokens - input.provider.maxTokens
        if (input.drafts.none { it.canDrop } || inputTokens(
                plan,
                request(plan)
            ) + reserve < budget) return plan
        val prefix = input.request.messages.take(plan.prefixMessageCount)
        var allowance = reserve + 1
        // 最终化器按消息计量，实际协议包装较大时使用实测差额再裁剪。
        while (true) {
            var requiredOnly = false
            val finalized = try {
                finalizeDrafts(plan, input.drafts, allowance)
            } catch (error: PromptBudgetExceededException) {
                // 必留草稿超过软预留时保留正文收尾机会，硬预算仍由真实协议投影检查。
                requiredOnly = true
                finalizeDrafts(
                    plan,
                    input.drafts,
                    allowance,
                    minimumInputBudget = error.requiredTokens
                )
            }
            val fitted = plan.copy(
                input = input.copy(
                    request = input.request.copy(messages = prefix + finalized.request.messages),
                    drafts = finalized.retainedDrafts,
                ), omittedItems = finalized.inspection.omittedItems
            )
            val excess = inputTokens(fitted, request(fitted)) + reserve + 1 - budget
            if (requiredOnly || excess <= 0 || finalized.retainedDrafts.none { it.canDrop }) return fitted
            allowance += excess.toInt()
        }
    }

    private fun finalizeDrafts(
        plan: AgentTurnPlan,
        drafts: List<PromptMessageDraft>,
        reserve: Int,
        minimumInputBudget: Int = 1,
    ): PromptFinalizationResult {
        val input = plan.input
        // 前缀单独投影也使用同一后处理模式，保留实际角色包装开销。
        val prefix = input.request.messages.take(plan.prefixMessageCount)
        val prefixPlan =
            plan.copy(input = input.copy(request = input.request.copy(messages = prefix)))
        val overhead = inputTokens(prefixPlan, request(prefixPlan))
        return mFinalizer.finalize(
            drafts = drafts,
            provider = input.provider,
            model = input.provider.model,
            options = input.request.options,
            includeReasoningInContent = false,
            captureReasoning = true,
            maxContextTokens = (input.provider.contextTokens - overhead - reserve).toInt()
                .coerceAtLeast(input.provider.maxTokens + minimumInputBudget),
            maxResponseTokens = input.provider.maxTokens,
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(input.provider.promptPostProcessingMode),
            strictPromptPlaceholder = DEFAULT_STRICT_PROMPT_PLACEHOLDER,
            postProcessingNames = PromptPostProcessingNames(
                userName = input.macros["user"].orEmpty(),
                characterName = input.macros["char"].orEmpty(),
                groupNames = if (input.conversation is ConversationRef.Group) input.otherSpeakerNames + input.speakerName else emptyList(),
            ),
            preOmittedItems = plan.omittedItems,
        )
    }

    companion object {
        /** 密钥仅参与不可逆指纹，检查点不会存储可重用的认证信息。 */
        fun providerDigest(provider: LLMProvider): String = AgentJson.digest(provider.toString())
    }
}

/**
 * 在协议投影时合并冻结的系统前缀，压缩和恢复继续使用原分段索引。
 * @param messages 已拼入 Agent 前缀的最终化历史。
 * @param prefixCount 独立注入的系统消息条数。
 * @param mode 当前模型的消息后处理模式。
 * @return 同时供计量、检查器与发送使用的消息。
 */
internal fun applyPrefixPostProcessing(
    messages: List<LLMMessage>,
    prefixCount: Int,
    mode: PromptPostProcessingMode,
): List<LLMMessage> {
    if (mode == PromptPostProcessingMode.None) return messages
    if (mode != PromptPostProcessingMode.SingleUserMessage) {
        val leading = messages.takeWhile { it.role == LLMMessageRole.System && it.images.isEmpty() }
        if (leading.size < 2) return messages
        val system =
            LLMMessage(LLMMessageRole.System, leading.joinToString("\n\n") { it.content })
        return listOf(system) + messages.drop(leading.size)
    }
    if (prefixCount == 0) return messages
    val prefix = messages.take(prefixCount).joinToString("\n\n") { it.content }
    val rest = messages.drop(prefixCount)
    val first = rest.firstOrNull()
    if (first?.role != LLMMessageRole.User) return listOf(
        LLMMessage(
            LLMMessageRole.User,
            prefix
        )
    ) + rest

    // 图文混排必须沿用原块次序，纯文本同时更新可读正文。
    val combined = messageWithBlocks(
        LLMMessageRole.User,
        listOf(LLMContentBlock.Text(prefix)) + first.contentBlocks
    )
    return listOf(combined) + rest.drop(1)
}

/** 正常上下文为下一次工具交换保留的输入空间。 */
internal const val MIN_EXCHANGE_TOKENS = 256

/** 估算页长后用真实投影校核，完整编码次数不随页长增长。 */
internal fun fitToolExchange(
    exchange: LLMToolExchange,
    budget: Int,
    countText: (String) -> Int,
    cost: (LLMToolExchange) -> Long,
): LLMToolExchange {
    if (cost(exchange) <= budget) return exchange

    val tooLarge =
        ToolResultCodec.encode(ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE))
    val results = exchange.results.toMutableList()
    fun candidate(limit: Int) = exchange.copy(results = results.map { result ->
        val text = result.get("textOffset")?.let { result.getAsJsonObject("data")["text"].asString }
        if (text.isNullOrEmpty() || text.length <= limit) result
        else if (limit == 0) tooLarge
        else ToolResultCodec.limitTextPage(
            result,
            limit.coerceAtLeast(Character.charCount(text.codePointAt(0)))
        )
    })

    // 文本页先缩至下限；结构化结果仍超额时才用明确的错误替代。
    var minimum = candidate(0)
    var fixedCost = cost(minimum)
    if (fixedCost > budget) {
        val structured = results.indices.filter {
            !results[it].has("textOffset") && results[it]["kind"]?.asString == "success"
        }.sortedByDescending { results[it].toString().length }
        var needed = fixedCost - budget
        for (index in structured) {
            needed -= countText(results[index].toString()) - countText(tooLarge.toString())
            results[index] = tooLarge
            if (needed <= 0) break
        }
        if (structured.isEmpty()) return minimum
        minimum = candidate(0)
        fixedCost = cost(minimum)
        if (fixedCost > budget) {
            structured.forEach { results[it] = tooLarge }
            // 运行层用不带引导的真实交换判定硬预算，必要时省略过长的收尾指令。
            return candidate(0)
        }
    }
    val texts =
        results.filter { it.has("textOffset") }.map { it.getAsJsonObject("data")["text"].asString }
    val maxLength = texts.maxOfOrNull { it.length } ?: return minimum
    if (maxLength == 0) return minimum

    // 首个完整字符对应的结果包含真实游标和包装，可据此估算每页固定增量。
    val first = candidate(1)
    val pageOverhead = first.results.zip(minimum.results).sumOf { (page, empty) ->
        if (page == empty) 0L else (countText(page.toString()) - countText(empty.toString())).toLong()
    }
    val available = budget - fixedCost
    // 宽裕时留出下一次续页调用的空间；紧预算优先保住当前各页的有效前缀。
    val pageBudget = maxOf(available * 2 / 3, minOf(available, MIN_EXCHANGE_TOKENS.toLong()))
    var low = 1
    var high = maxLength
    while (low < high) {
        val middle = low + (high - low + 1) / 2
        val estimate = pageOverhead + texts.sumOf { countText(it.take(middle)).toLong() }
        if (estimate <= pageBudget) low = middle else high = middle - 1
    }

    // 比例回缩严格递减，最后一次实测最小正页，避免舍弃仍能推进的游标。
    repeat(4) { attempt ->
        val fitted = if (low == 1) first else candidate(low)
        val actual = cost(fitted)
        if (actual <= fixedCost + pageBudget || (low == 1 && actual <= budget)) return fitted
        if (low == 1) {
            // 多页的包装可能无法同时容纳，尽量保留开销最小的一页。
            val index = first.results.indices.filter { first.results[it] != minimum.results[it] }
                .minByOrNull { countText(first.results[it].toString()) - countText(minimum.results[it].toString()) }
                ?: return minimum
            val single = minimum.copy(
                results = minimum.results.toMutableList()
                    .apply { this[index] = first.results[index] })
            return if (single != first && cost(single) <= budget) single else minimum
        }
        low = if (attempt >= 2) 1 else (low * pageBudget / (actual - fixedCost) * 9 / 10).toInt()
            .coerceIn(1, low - 1)
    }
    return minimum
}
