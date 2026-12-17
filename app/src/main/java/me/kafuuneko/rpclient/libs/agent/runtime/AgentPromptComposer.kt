package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import com.google.gson.JsonParser
import java.util.concurrent.ConcurrentHashMap
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.RegisteredAgentTool
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.llm.RoutingSessionId
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.messageWithBlocks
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
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository

/**
 * Agent 初次最终化与完整发送投影的唯一入口。
 * - 世界书及 Prompt Regex 只复用输入草稿，不在工具循环里重新激活。
 * - 系统指令和工具 Schema 先计量，后续交换段只向冻结前缀尾部追加。
 */
class AgentPromptComposer(
    private val mMcp: McpRepository,
    private val mRuns: AgentRunRepository,
    private val mRegistry: ToolRegistry,
    private val mScenes: SceneStateRepository,
    private val mData: AgentLocalDataRepository,
    private val mTokenizers: PromptTokenizerRegistry,
    private val mFinalizer: PromptRequestFinalizer,
) {
    private data class PrefixCost(
        val provider: LLMProvider,
        val request: LLMToolGenerationRequest,
        val streaming: Boolean,
        val tokens: Long
    )

    private val mPrefixCosts = ConcurrentHashMap<String, List<PrefixCost>>()

    /**
     * 释放会话级前缀计量缓存，避免后续生成沿用旧请求的开销。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    fun release(conversation: ConversationRef) {
        mPrefixCosts.remove(conversation.key)
    }

    private val mInspections = ConcurrentHashMap<String, PromptInspection>()

    /**
     * 删除会话时丢弃最后一次请求的检查器快照。
     * @param conversation 已删除的单聊或群聊。
     */
    internal fun clearInspection(conversation: ConversationRef) {
        mInspections.remove(conversation.key)
    }

    /** 整库替换后丢弃旧前缀，检查器不能跨库复用会话 ID。 */
    fun clearInspections() {
        mInspections.clear()
    }

    /** 等待恢复及新运行开始前重新读取配置，用冻结指纹定位对应版本。 */
    suspend fun refreshTools() = mRegistry.refresh()

    /**
     * 回答或确认之前核对待执行工具的现行契约和授权。
     *
     * @param checkpoint 等待或恢复时使用的运行快照。
     * @param token 绑定会话与运行版本的执行令牌。
     */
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

    /** 整库替换后丢弃旧工具处理器及检查器引用。 */
    suspend fun clearTools() = mRegistry.clear()

    /**
     * 返回最近的 Agent 发送投影，原始交换链不进入页面状态。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 最近一次请求的检查信息，尚未生成时为空。
     */
    fun inspection(conversation: ConversationRef): PromptInspection? =
        mInspections[conversation.key]

    /**
     * 为检查器保存最终发送投影的计量与遗漏明细。
     *
     * @param plan 当前轮次的预算、来源与工具指纹。
     * @param projection 实际发送的工具请求。
     * @param projectedTokens 当前请求的预估输入量。
     */
    fun recordProjection(
        plan: AgentTurnPlan,
        projection: LLMToolGenerationRequest = request(plan),
        projectedTokens: Long = inputTokens(plan, projection),
    ) {
        val request = projection
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        // 按消息粒度计量基础前缀，标注剧情状态来源供检查器区分。
        val items = request.base.messages.mapIndexed { index, message ->
            val hasScene =
                message.content.startsWith("[Scene state") || message.content.contains("\n\n[Scene state (revision=")
            val sources = plan.input.drafts.filter {
                it.content.isNotEmpty() && message.content.contains(it.content) || it.images.any { image -> image in message.images }
            }.flatMap { it.sources }.distinct().toMutableList()
            if (hasScene) sources.add(PromptSource(PromptSourceKind.SceneState))
            if (sources.isEmpty()) sources.add(PromptSource(PromptSourceKind.Other))
            PromptInspectionItem(
                index,
                message.role,
                sources,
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
        request.exchanges.forEach { exchange ->
            // 检查器只展示已发送的可读工具交换，签名和加密推理不进入展示文本。
            val callText = exchange.turn.calls.joinToString("\n") { it.name + " " + it.arguments }
            val content = (listOf(exchange.instructionBefore, exchange.turn.content, callText) +
                exchange.results.map { it.toString() }).filter(String::isNotBlank)
                .joinToString("\n")
            items.add(
                PromptInspectionItem(
                    items.size,
                    LLMMessageRole.Assistant,
                    listOf(PromptSource(PromptSourceKind.Other, "Tool exchange")),
                    tokenizer.countText(content),
                    content
                )
            )
        }
        // 缓存与真实发送同源的 Token 统计结果，不暴露原始工具交换链。
        mInspections[plan.input.conversation.key] = PromptInspection(
            plan.input.provider.model,
            tokenizer.name,
            tokenizer.strategy,
            contextLimit = plan.input.provider.contextTokens,
            responseReserve = plan.input.provider.maxTokens,
            promptBudget = plan.input.provider.contextTokens - plan.input.provider.maxTokens,
            finalTokenCount = projectedTokens.coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt(),
            items = items,
            omittedItems = plan.omittedItems,
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(plan.input.provider.promptPostProcessingMode),
            vectorRecall = plan.input.vectorRecall,
            worldBookMatches = plan.input.worldBookMatches,
            worldBookNames = plan.input.worldBookNames,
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
            scene.stateJson.takeIf { it != "{}" || "update_scene_state" in mRuns.enabledTools(mRuns.policy()) }
                ?.let {
                    LLMMessage(
                        LLMMessageRole.System,
                        if (it == "{}") "[Scene state (revision=${scene.revision}, empty)]" else "[Scene state (revision=${scene.revision})]\n$it"
                    )
                })
        val memoryText = recallMemory(input, token, scope)
        val fixedPrefix = prefix + listOfNotNull(
            memoryText.takeIf(String::isNotBlank)?.let { LLMMessage(LLMMessageRole.System, it) })
        // 工具历史只使用已关联正文的审计数据，作为可独立裁剪的额外历史草稿。
        val history = mRuns.recentReplyInvocations(
            token, input.characterId, input.personaId, AgentToolHistory.visibleReplyIds(input)
        )
        val recap = AgentToolHistory.draft(history, mTokenizers.resolve(input.provider)::countText)
        val request = input.request.copy(
            messages = fixedPrefix + input.request.messages,
            routingSessionId = RoutingSessionId.forConversation(if (input.conversation is ConversationRef.Single) "chat:${input.conversation.id}" else "group:${input.conversation.id}"),
            isPromptFinalized = true
        )
        val plan = input.copy(request = request).turnPlan(fixedPrefix.size)
        if (recap == null) return plan
        val finalized = finalizeDrafts(plan, listOf(recap) + input.drafts, reserve = 0)
        return plan.withFinalizedDrafts(finalized)
    }

    /** 先按授权和相关性召回，再以最终模板计量独立记忆预算。 */
    private suspend fun recallMemory(
        input: AgentTurnInput,
        token: AgentExecutionToken,
        scope: MacroScope
    ): String {
        val templates = input.templates
        val memories = mData.memories(
            ToolExecutionContext(
                token,
                0,
                "prepare",
                input.characterId,
                input.personaId
            )
        )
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
            val fact = entry.fields.content.body
            val visibility = if (entry.ref.table == MemoryTable.Group) {
                if (entry.privateCharacterId == null) " shared" else " private"
            } else ""
            val ref =
                "table=" + entry.ref.table.name + " memoryId=" + entry.ref.id + " kind=" + entry.fields.content.kind + visibility
            val preview =
                if (fact.length <= 400) fact else fact.take(400) + "… (truncated, use read_memory $ref)"
            val item = MemoryPromptRenderer.renderItem(
                "[$ref revision=" + entry.fields.currentRevision + "] " + preview,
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

    /**
     * 输入和输出预留使用与 HTTP 相同的编码投影；图片只计资源 Token，不计 Base64。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param request 本轮需要发送的工具请求。
     * @return 按当前模型协议估算的输入 Token 总数。
     */
    fun inputTokens(plan: AgentTurnPlan, request: LLMToolGenerationRequest): Long {
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        // 包装、模型补丁和图片随前缀一次计量，工具轮仅追加可见的调用、结果和尾部指令。
        val base = request.copy(exchanges = emptyList(), tailInstruction = "", runId = "")
        val key = plan.input.conversation.key
        val cached = mPrefixCosts[key].orEmpty()
        val prefix =
            cached.firstOrNull { it.provider == plan.input.provider && it.streaming == plan.input.streaming && it.request == base }?.tokens
                ?: run {
                    val wire = ToolWireRequest.encode(
                        plan.input.provider.toConfig(),
                        base,
                        plan.input.streaming
                    ) { it.uuid }
                    val total = tokenizer.countText(wire)
                        .toLong() + tokenizer.countImages(base.base.messages.flatMap { it.images })
                    mPrefixCosts[key] = (listOf(
                        PrefixCost(
                            plan.input.provider,
                            base,
                            plan.input.streaming,
                            total
                        )
                    ) + cached).take(4)
                    total
                }
        val exchanges = request.exchanges.sumOf { exchange ->
            val turn = exchange.turn
            // 原生续接中的签名或加密推理不属于可见输出，按消息包装预留固定成本。
            16L + tokenizer.countText(turn.content) + tokenizer.countText(turn.reasoning) +
                tokenizer.countText(exchange.instructionBefore) + turn.calls.sumOf {
                8L + tokenizer.countText(
                    it.name
                ) + tokenizer.countText(it.arguments)
            } +
                exchange.results.sumOf { 8L + tokenizer.countText(it.toString()) }
        }
        return prefix + exchanges + tokenizer.countText(request.tailInstruction)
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
        // 估算时为最终回复和错误收尾留出空间，裁剪只作用于结果页。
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
        // 比较裁剪前后的同序结果，未变化的工具页不产生省略记录。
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

    /**
     * 为下次模型请求选取授权工具，并按剩余上下文容纳延迟发现的契约。
     * @param plan 当前发言的模型与基础请求。
     * @param policy 选取工具时生效的应用策略。
     * @param history 本轮即将发送的工具交换历史。
     * @return 绑定已选契约指纹的发言计划。
     */
    suspend fun selectTools(
        plan: AgentTurnPlan,
        policy: AgentPolicy,
        history: List<LLMToolExchange>,
    ): AgentTurnPlan {
        val permissions = mRuns.toolPermissions(policy)
        val ready = plan.mcpCandidates?.keys ?: mMcp.prepare(permissions::allows)
        mRegistry.refresh()
        val authorized = mRegistry.available(permissions::allows).filter { tool ->
            val def = tool.definition
            (!policy.memoryReadOnly || !def.writesMemory) && (!def.toolId.startsWith("mcp.") ||
                (def.toolId in ready &&
                    (plan.mcpCandidates == null || plan.mcpCandidates[def.toolId] == tool.digest)))
        }
        // 在首次请求时冻结全部 MCP 候选，包括尚未通过发现器激活的工具。
        val frozen = if (plan.mcpCandidates != null) plan else plan.copy(
            mcpCandidates =
                authorized.filter { it.definition.toolId.startsWith("mcp.") }
                    .associate { it.definition.toolId to it.digest })
        val tools = ToolDiscovery.select(authorized, history)
        if (tools.none {
                it.definition.toolId == ToolDiscovery.ID || it.definition.toolId.startsWith(
                    "mcp."
                )
            } || tools.none { it.definition.external }) {
            return frozen.withTools(tools)
        }
        // 按命中次序核算实际协议开销。跳过大契约后，保留后续候选使用剩余预算的机会。
        var accepted = tools.filterNot { it.definition.external }
        val budget = plan.input.provider.contextTokens - plan.input.provider.maxTokens
        for (tool in tools.filter { it.definition.external }) {
            val candidate = frozen.withTools(accepted + tool)
            val projection = request(candidate).copy(exchanges = history)
            if (inputTokens(candidate, projection) + MIN_EXCHANGE_TOKENS < budget) accepted =
                accepted + tool
        }
        return frozen.withTools(accepted)
    }

    /** 请求的名称与指纹取自同一组已选契约，供执行与恢复校验。 */
    private fun AgentTurnPlan.withTools(tools: List<RegisteredAgentTool>): AgentTurnPlan = copy(
        toolDigests = tools.associate { it.definition.toolId to it.digest },
        toolNames = tools.associate { it.definition.name to it.definition.toolId },
    )

    /**
     * 用请求发出时的指纹定位处理器，保证已返回的工具调用使用原契约。
     *
     * @param plan 当前轮冻结的执行计划。
     * @return 含工具目录及交换记录的模型请求。
     */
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

    /**
     * 只压缩来源明确的旧聊天历史，活动工具交换和最新用户输入始终保留。
     *
     * @param input 本次生成的上下文与模型快照。
     * @return 本轮可参与历史压缩的提示词草稿。
     */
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
            PromptSource(
                PromptSourceKind.Summary,
                detail = "agent_compaction",
                referenceId = boundary
            ),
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
                worldInfoStateJson = input.retainedWorldInfo(finalized.retainedDrafts),
                drafts = finalized.retainedDrafts
            ),
            omittedItems = finalized.inspection.omittedItems + candidates.flatMap { draft ->
                val tokens = tokenizer.countText(draft.content)
                draft.sources.map { source ->
                    PromptOmittedItem(source, tokens, PromptOmissionReason.ContextBudget)
                }
            },
        )
    }

    /**
     * 按真实协议开销重排冻结草稿，保护最新输入和首轮工具交换余量。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param reserve 需要为后续协议交换预留的空间。
     * @return 为工具交换预留空间后的执行计划。
     */
    fun reserveExchange(plan: AgentTurnPlan, reserve: Int): AgentTurnPlan {
        val input = plan.input
        val budget = input.provider.contextTokens - input.provider.maxTokens
        if (input.drafts.none { it.canDrop } || inputTokens(
                plan,
                request(plan)
            ) + reserve < budget) return plan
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
            val fitted = plan.withFinalizedDrafts(finalized)
            val excess = inputTokens(fitted, request(fitted)) + reserve + 1 - budget
            if (requiredOnly || excess <= 0 || finalized.retainedDrafts.none { it.canDrop }) return fitted
            allowance += excess.toInt()
        }
    }

    /** 保持独立系统前缀，草稿重新最终化时同步来源和世界书保留范围。 */
    private fun AgentTurnPlan.withFinalizedDrafts(finalized: PromptFinalizationResult): AgentTurnPlan {
        val prefix = input.request.messages.take(prefixMessageCount)
        return copy(
            input = input.copy(
                request = input.request.copy(messages = prefix + finalized.request.messages),
                worldInfoStateJson = input.retainedWorldInfo(finalized.retainedDrafts),
                drafts = finalized.retainedDrafts,
            ),
            omittedItems = finalized.inspection.omittedItems,
        )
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
            // 模型系统提示词已计入固定前缀，历史草稿的预算只承担剩余消息。
            provider = input.provider.copy(systemPrompt = ""),
            model = input.provider.model,
            options = input.request.options,
            includeReasoningInContent = input.request.includeReasoningInContent,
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
    val pageTokens = texts.sumOf { countText(it).toLong() }.coerceAtLeast(1)
    var low = (maxLength * (pageBudget - pageOverhead).coerceAtLeast(0) / pageTokens).coerceIn(
        1L,
        maxLength.toLong()
    ).toInt()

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

/** 初次运行和冷恢复共用当前模板的收尾、失败和摘要指引。 */
internal fun AgentTurnInput.turnPlan(prefixCount: Int): AgentTurnPlan {
    val scope = MacroScope(macros.mapValues { MacroValue.Literal(it.value) })
    fun render(text: String) = promptMacroExpander.expand(text, scope).text
    val summary =
        if (conversation is ConversationRef.Single) templates.summarizePrompt else templates.groupSummarizePrompt
    return AgentTurnPlan(
        this,
        emptyMap(),
        render(templates.agentFinalize),
        render(templates.agentToolErrorGuidance),
        render(summary) + "\n\n" + render(templates.agentCompactionGuidance),
        prefixMessageCount = prefixCount
    )
}

/** 仅撤销本轮被额外预算裁掉的条目，先前楼层进入冷却的其他条目继续保留。 */
private fun AgentTurnInput.retainedWorldInfo(kept: List<PromptMessageDraft>): String {
    fun ids(rows: List<PromptMessageDraft>) =
        rows.flatMap { it.sources }.filter { it.kind == PromptSourceKind.WorldInfo }
            .mapNotNull { it.referenceId }.toSet()

    val removed = ids(drafts) - ids(kept)
    if (removed.isEmpty()) return worldInfoStateJson
    val state = JsonParser.parseString(worldInfoStateJson).asJsonObject
    // 黏性条目沿用旧触发时刻；仅撤回本轮新触发的倒计时。
    val floor = state["lastMessageCount"]?.asInt
    state.getAsJsonObject("entries")?.let { entries ->
        removed.map(Long::toString).forEach { key ->
            if (entries.getAsJsonObject(key)
                    ?.get("activatedAt")?.asInt == floor
            ) entries.remove(key)
        }
    }
    return state.toString()
}
