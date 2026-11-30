package me.kafuuneko.rpclient.libs.agent.runtime

import java.util.concurrent.ConcurrentHashMap
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.llm.RoutingSessionId
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.memory.MemoryPromptRenderer
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspectionItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.request.DEFAULT_STRICT_PROMPT_PLACEHOLDER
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

    /** 恢复前保护检查点引用的工具版本，缺失旧版本仍明确拒绝续跑。 */
    fun retainTools(runId: String, digests: Collection<String>) = mRegistry.retain(runId, digests)

    /** 运行终止后释放内存中的指纹保留记录。 */
    fun releaseTools(runId: String) = mRegistry.release(runId)

    /** 整库替换后丢弃旧工具处理器及检查器引用。 */
    suspend fun clearTools() = mRegistry.clear()

    /** 返回最近的 Agent 发送投影，原始交换链不进入页面状态。 */
    fun inspection(conversation: ConversationRef): PromptInspection? =
        mInspections[conversation.key]

    /** 检查器与 HTTP 共用最终编码计数，同时仅显示基础前缀和客户端 Schema。 */
    fun recordProjection(
        plan: AgentTurnPlan,
        projection: LLMToolGenerationRequest = request(plan)
    ) {
        val request = projection
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        // 按消息粒度计量基础前缀，标注剧情状态来源供检查器区分。
        val items = request.base.messages.mapIndexed { index, message ->
            val source =
                if (message.content.startsWith("[Scene state]")) PromptSource(PromptSourceKind.SceneState) else PromptSource(
                    PromptSourceKind.Other
                )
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
            omittedItems = emptyList(),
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
                ?.let { LLMMessage(LLMMessageRole.System, "[Scene state]\n$it") })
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
        ).filterNot { hasMemory && it.ref.table == MemoryTable.Character }.take(6)
        val memoryText = MemoryPromptRenderer.renderContext(memories.map {
            MemoryPromptRenderer.renderItem(
                it.fields.content.body.take(300), templates, scope
            )
        }, templates, scope)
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

    /** 按发送协议的真实投影缩小本轮文本页，为收尾指令和模型输出保留空间。 */
    fun fitResultPages(
        plan: AgentTurnPlan,
        history: List<LLMToolExchange>,
        exchange: LLMToolExchange
    ): LLMToolExchange {
        if (exchange.results.none { it.has("textOffset") }) return exchange
        val budget = plan.input.provider.contextTokens - plan.input.provider.maxTokens
        val base = request(plan)
        fun cost(candidate: LLMToolExchange): Long {
            val request = base.copy(exchanges = history + candidate)
            return maxOf(
                inputTokens(
                    plan,
                    request.copy(
                        choice = LLMToolChoice.None,
                        tailInstruction = plan.finalizeInstruction
                    )
                ),
                inputTokens(plan, request.copy(tailInstruction = plan.errorInstruction))
            )
        }
        if (cost(exchange) <= budget) return exchange

        // 缩小同批所有文本页直到能完整回填，来源、调用记录和非分页结果保持原样。
        fun limited(limit: Int) = exchange.copy(results = exchange.results.map { result ->
            ToolResultCodec.limitTextPage(result, limit)
        })

        val minimum = limited(0)
        val fixedCost = cost(minimum)
        if (fixedCost >= budget) return minimum
        // 超长页占用可用空间的一部分，后续按游标读取时仍能容纳另一条调用及其结果。
        val target = budget - (budget - fixedCost) / 3
        var low = 0
        var high = exchange.results.maxOfOrNull {
            it.getAsJsonObject("data")?.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.length
                ?: 0
        } ?: 0
        while (low < high) {
            val middle = low + (high - low + 1) / 2
            if (cost(limited(middle)) <= target) low = middle else high = middle - 1
        }
        return limited(low)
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
        return plan.copy(toolDigests = tools.associate { it.definition.toolId to it.digest })
    }

    /** 用请求发出时的指纹定位处理器，保证已返回的工具调用使用原契约。 */
    fun request(plan: AgentTurnPlan): LLMToolGenerationRequest {
        val tools = plan.toolDigests.map { (id, digest) ->
            mRegistry.find(id, digest)?.definition
                ?: throw AgentRuntimeException(ToolErrorCode.TOOL_CONTRACT_CHANGED)
        }
        return LLMToolGenerationRequest(plan.input.request, tools, systemPromptApplied = true)
    }

    /** 只压缩来源明确的旧聊天历史，活动工具交换和最新用户输入始终保留。 */
    fun compactionCandidates(input: AgentTurnInput): List<PromptMessageDraft> {
        val histories =
            input.drafts.filter { draft -> draft.sources.all { it.kind == PromptSourceKind.ChatHistory } }
        return histories.dropLast(2).takeWhile { it.canDrop && it.images.isEmpty() }
    }

    /** 替换实际处理过的历史，不推进普通摘要边界，也不删除未处理的消息。 */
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
        val overhead =
            inputTokens(plan, request(plan).copy(base = input.request.copy(messages = prefix)))
        val finalized = mFinalizer.finalize(
            drafts = drafts,
            provider = input.provider,
            model = input.provider.model,
            options = input.request.options,
            includeReasoningInContent = false,
            captureReasoning = true,
            maxContextTokens = (input.provider.contextTokens - overhead).toInt(),
            maxResponseTokens = input.provider.maxTokens,
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(input.provider.promptPostProcessingMode),
            strictPromptPlaceholder = DEFAULT_STRICT_PROMPT_PLACEHOLDER
        )
        return plan.copy(
            input = input.copy(request = input.request.copy(messages = prefix + finalized.request.messages)),
            compactionCoveredMessageId = boundary
        )
    }

    companion object {
        /** 密钥仅参与不可逆指纹，检查点不会存储可重用的认证信息。 */
        fun providerDigest(provider: LLMProvider): String = AgentJson.digest(provider.toString())
    }
}
