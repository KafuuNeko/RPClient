package me.kafuuneko.rpclient.libs.agent.runtime

import android.util.LruCache
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentMaintenanceAccess
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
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
import me.kafuuneko.rpclient.libs.memory.memorySlotIndex
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspectionItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptRetentionPolicy
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.markRegexOmissions
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.prompt.preset.renderReference
import me.kafuuneko.rpclient.libs.prompt.request.DEFAULT_STRICT_PROMPT_PLACEHOLDER
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptFinalizationResult
import me.kafuuneko.rpclient.libs.prompt.request.PromptPostProcessingNames
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldInfoRuntimeState
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.SceneState
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    private data class ProjectionCost(
        val provider: LLMProvider,
        val request: LLMToolGenerationRequest,
        val streaming: Boolean,
        val tokens: Long
    )

    private val mProjectionCosts = ConcurrentHashMap<String, List<ProjectionCost>>()

    /**
     * 释放会话级请求计量缓存，避免后续生成沿用旧请求的开销。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    fun release(conversation: ConversationRef) {
        mProjectionCosts.remove(conversation.key)
    }

    // 按正文估算字节数并设置最小权重，短会话也最多保留最近三十二份。
    private val mInspections = object : LruCache<String, PromptInspection>(8 * 1024 * 1024) {
        /**
         * 正文按每字符两字节估算，另为来源、附件和遗漏记录预留空间。
         *
         * @param key 单聊或群聊的会话键。
         * @param value 该会话最后一次请求的检查快照。
         * @return 正文及附加记录的预估总字节数。
         */
        override fun sizeOf(key: String, value: PromptInspection): Int =
            (value.items.sumOf { it.content.length * 2 + it.sources.size * 64 + 256 } +
                value.omittedItems.size * 128).coerceAtLeast(256 * 1024)
    }

    /**
     * 删除会话时丢弃最后一次请求的检查器快照。
     * @param conversation 已删除的单聊或群聊。
     */
    internal fun clearInspection(conversation: ConversationRef) {
        mInspections.remove(conversation.key)
    }

    /** 整库替换后丢弃旧前缀，检查器不能跨库复用会话 ID。 */
    fun clearInspections() {
        mInspections.evictAll()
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
     * @param projection 经过协议复核的实际发送版本，包含本次决策依据。
     */
    internal fun recordProjection(projection: AgentProjection) {
        val plan = projection.checkpoint.plan
        val request = projection.request
        val projectedTokens = projection.tokens
        val beforeTrimming = projection.beforeTrimming
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        // 缓存与真实发送同源的 Token 统计结果，不暴露原始工具交换链。
        val inspection = PromptInspection(
            model = plan.input.provider.model,
            tokenizerName = tokenizer.name,
            tokenizerStrategy = tokenizer.strategy,
            tokenizerReservePercent = tokenizer.reservePercent,
            contextLimit = plan.input.provider.contextTokens,
            responseReserve = plan.outputLimit,
            promptBudget = plan.input.provider.contextTokens - plan.outputLimit,
            finalTokenCount = projectedTokens.coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt(),
            inputTokensBeforeTrimming = maxOf(
                beforeTrimming,
                projectedTokens
            ).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            items = inspectionItems(plan, request, tokenizer),
            omittedItems = plan.omittedItems + listOfNotNull(projection.omittedGuidance),
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(plan.input.provider.promptPostProcessingMode),
            vectorRecall = plan.input.vectorRecall,
            worldBookMatches = plan.input.worldBookMatches,
            worldBookNames = plan.input.worldBookNames,
            agentBudget = projection.inspection,
            regexErrors = plan.input.regexErrors,
        )
        // 工具交换或历史压缩可能追加裁剪，按最终投影重新标记命中来源。
        val hits = inspection.markRegexOmissions(plan.input.regexExecutions)
        mInspections.put(plan.input.conversation.key, inspection.copy(regexExecutions = hits))
    }

    /** 只组装本轮实际发送的可读内容，保留来源和分项估算。 */
    private fun inspectionItems(
        plan: AgentTurnPlan,
        request: LLMToolGenerationRequest,
        tokenizer: PromptTokenizer,
    ): List<PromptInspectionItem> {
        // 基础请求已经完成协议后处理，发送投影只会继续合并头部连续消息。
        val input = plan.input
        val mergedCount = input.request.messages.size - request.base.messages.size + 1
        val items = request.base.messages.mapIndexed { index, message ->
            val sources = if (index == 0 && mergedCount > 1) {
                input.messageSources.take(mergedCount).flatten().distinct()
            } else {
                input.messageSources.getOrNull(index + mergedCount - 1).orEmpty()
            }.ifEmpty { listOf(PromptSource(PromptSourceKind.Other)) }
            PromptInspectionItem(
                index,
                message.role,
                sources,
                tokenizer.countMessage(message),
                message.content,
                message.images
            )
        }.toMutableList()
        // 计量协议实际声明，避免把本机指纹和执行属性计作模型输入。
        val definitions = ToolWireRequest.declarationText(input.provider.protocol, request.tools)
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
                    index = items.size,
                    role = LLMMessageRole.Assistant,
                    sources = listOf(
                        PromptSource(PromptSourceKind.ToolExchange)
                    ),
                    tokenCount = (tokenizer.countText(content) + tokenizer.countImages(exchange.images)).coerceAtMost(
                        Int.MAX_VALUE.toLong()
                    ).toInt(),
                    content = content,
                    images = exchange.images,
                    imageTokenCounts = exchange.images.map { tokenizer.countImages(listOf(it)) },
                )
            )
        }
        if (request.tailInstruction.isNotBlank()) items.add(
            PromptInspectionItem(
                items.size,
                LLMMessageRole.User,
                listOf(PromptSource(PromptSourceKind.AuxiliaryPrompt)),
                tokenizer.countText(request.tailInstruction),
                request.tailInstruction
            )
        )
        return items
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
        val policy = mRuns.policy()
        val access = AgentMaintenanceAccess(mRuns.enabledTools(policy), policy.memoryReadOnly)
        val instruction =
            templates.renderAgentInstructions(policy, access, input.conversation, scope)
        // 系统前缀仅保留固定指令，动态参考资料在真实历史的深度确定后插入。
        val scene = mScenes.forGeneration(input.conversation, input.replacingMessageId)
        val skippedMemories = mutableListOf<PromptOmittedItem>()
        // 玩家可能在模型看到预览之后、首次提出修改之前保存同号修订，等待恢复也沿用此边界。
        val rollbackRevisionLimit = input.replacingMessageId?.let { mData.latestMemoryRevisionId() }
        val memory = recallMemory(input, token, scope, skippedMemories)
        val prefixSources = mutableListOf<List<PromptSource>>()
        val fixedPrefix = buildList {
            fun appendSystem(content: String?, kind: PromptSourceKind) {
                if (content.isNullOrBlank()) return
                add(LLMMessage(LLMMessageRole.System, content))
                prefixSources.add(listOf(PromptSource(kind)))
            }
            appendSystem(input.provider.systemPrompt, PromptSourceKind.ModelSystemPrompt)
            appendSystem(instruction, PromptSourceKind.AuxiliaryPrompt)
        }
        val state = templates.renderAgentSceneState(scene, canUpdate = access.scene, scope = scope)
        val recap = recallToolHistory(input, token, scope)
        val request = input.request.copy(
            messages = fixedPrefix + input.request.messages,
            routingSessionId = RoutingSessionId.forConversation(if (input.conversation is ConversationRef.Single) "chat:${input.conversation.id}" else "group:${input.conversation.id}"),
            isPromptFinalized = true
        )
        val plan = input.copy(
            request = request,
            messageSources = prefixSources + input.messageSources,
            omittedItems = input.omittedItems + skippedMemories,
        ).turnPlan(fixedPrefix.size)
            .copy(memory = memory, rollbackRevisionLimit = rollbackRevisionLimit)
        if (state == null && memory == null && recap == null) return plan
        val drafts = input.drafts.withAgentContext(state, memory, recap)
        val finalized = finalizeDrafts(plan, drafts)
        return plan.withFinalizedDrafts(finalized)
    }

    /**
     * 从可见正文关联的审计记录中召回工具摘要，清空模板时跳过查询。
     * @param input 本轮基础请求及其预设快照。
     * @param token 读取该会话审计记录的运行令牌。
     * @param scope 本轮角色、人设和群聊宏。
     * @return 预算内可独立裁剪的工具摘要，没有可用结果时返回空值。
     */
    private suspend fun recallToolHistory(
        input: AgentTurnInput,
        token: AgentExecutionToken,
        scope: MacroScope,
    ): PromptMessageDraft? {
        val templates = input.templates
        if (templates.values.getValue(PromptType.AgentToolOutcomes).isBlank()) return null
        val history = mRuns.recentReplyInvocations(
            token, input.characterId, input.personaId, AgentToolHistory.visibleReplyIds(input)
        )
        return AgentToolHistory.draft(
            invocations = history,
            templates = templates,
            scope = scope,
            countTokens = mTokenizers.resolve(input.provider)::countText,
        )
    }

    /**
     * 先复核自动召回开关与全局额度，再按授权和相关性以最终模板计量独立记忆预算。
     *
     * - 超过独立 Token 上限的候选记录来源与估算 Token，供 Prompt 检查器展示。
     * - 触达条数上限时保留提前退出，仅汇总剩余候选条数，避免为诊断额外渲染与计量全部剩余记忆。
     *
     * @param input 本轮冻结的基础请求与预设快照。
     * @param token 当前运行令牌。
     * @param scope 记忆模板展开使用的宏作用域。
     * @param skipped 收集因独立记忆预算被跳过的诊断记录。
     * @return 最终可预注入的记忆块；无可选记忆时返回空。
     */
    private suspend fun recallMemory(
        input: AgentTurnInput,
        token: AgentExecutionToken,
        scope: MacroScope,
        skipped: MutableList<PromptOmittedItem>,
    ): AgentMemoryBlock? {
        // 全局任一额度归零时与普通回复保持一致，直接跳过初始预注入。
        val maxItems = AppModel.memoryRecallMaxItems.coerceAtMost(100)
        val maxTokens = AppModel.memoryRecallMaxTokens.coerceAtMost(32768)
        if (maxItems <= 0 || maxTokens <= 0) return null
        val templates = input.templates
        // 仅在当前会话开启自动召回时预注入记忆；关闭后 Agent 仍可通过工具按需读取。
        val memories = mData.memories(
            context = ToolExecutionContext(
                token,
                0,
                "prepare",
                input.characterId,
                input.personaId
            ),
            requireAutoRecall = true,
        )
        if (memories.isEmpty()) return null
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
        // 外层模板只展开一次，超长条目不会阻止后续较短的条目进入预算。
        val slot = UUID.randomUUID().toString()
        val frame = MemoryPromptRenderer.renderContext(listOf(slot), templates, scope)
        if (frame.isBlank()) return null
        for ((index, entry) in candidates.withIndex()) {
            val fact = entry.fields.content.body
            val visibility = if (entry.ref.table == MemoryTable.Group) {
                if (entry.privateCharacterId == null) " shared" else " private"
            } else ""
            val ref =
                "table=" + entry.ref.table.name + " memoryId=" + entry.ref.id + " kind=" + entry.fields.content.kind + visibility
            val preview =
                if (fact.length <= 400) fact else fact.take(400) + "… (truncated)"
            val item = MemoryPromptRenderer.renderItem(
                "[$ref revision=" + entry.fields.currentRevision + "] " + preview,
                templates,
                scope
            )
            if (item.isBlank()) continue
            val candidate = frame.replace(slot, (items + item).joinToString("\n"))
            // 超过独立 Token 预算时记录条目来源与估算成本，并继续尝试后续较短条目。
            if (tokenizer.countText(candidate) > maxTokens) {
                skipped += PromptOmittedItem(
                    source = PromptSource(
                        kind = PromptSourceKind.Memory,
                        referenceId = entry.ref.id,
                        memoryTable = entry.ref.table.name,
                        revision = entry.fields.currentRevision,
                    ),
                    tokenCount = tokenizer.countText(item),
                    reason = PromptOmissionReason.MemoryBudget,
                )
                continue
            }
            items += item
            // 达到条数上限时提前退出，仅记录剩余未处理候选条数以控制诊断开销。
            if (items.size == maxItems) {
                val remainingCandidates = candidates.size - index - 1
                if (remainingCandidates > 0) {
                    skipped += PromptOmittedItem(
                        source = PromptSource(PromptSourceKind.Memory),
                        tokenCount = 0,
                        reason = PromptOmissionReason.MemoryBudget,
                        omittedCount = remainingCandidates,
                    )
                }
                break
            }
        }
        return if (items.isEmpty()) null else AgentMemoryBlock(frame, slot, items)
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
        // 缓存完整投影，不能把交换、尾部引导或历史占位定义的开销简化成常数。
        val input = plan.input
        val key = input.conversation.key
        val projections = mProjectionCosts[key].orEmpty()
        val normalized = request.copy(runId = null)
        projections.firstOrNull {
            it.provider == input.provider && it.streaming == input.streaming && it.request == normalized
        }?.let { return it.tokens }

        val wire =
            ToolWireRequest.forTokenCount(input.provider.toConfig(), normalized, input.streaming)
        val total = tokenizer.countText(wire).toLong() +
            tokenizer.countImages(request.images)
        val cost = ProjectionCost(input.provider, normalized, input.streaming, total)
        mProjectionCosts[key] = (listOf(cost) + projections).take(PROJECTION_CACHE_SIZE)
        return total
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
        if (original == fitted) return emptyList()
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        return original.results.mapIndexedNotNull { index, result ->
            val kept = fitted.results[index]
            val removed =
                original.resultImages?.get(index).orEmpty() - fitted.resultImages?.get(index)
                    .orEmpty().toSet()
            if (kept == result && removed.isEmpty()) return@mapIndexedNotNull null
            PromptOmittedItem(
                source = PromptSource(PromptSourceKind.Other),
                tokenCount = (tokenizer.countText(result.toString()) -
                    tokenizer.countText(kept.toString()) + tokenizer.countImages(removed)).coerceIn(
                    0L,
                    Int.MAX_VALUE.toLong()
                ).toInt(),
                reason = PromptOmissionReason.ContextBudget,
            )
        }
    }

    /**
     * 为下次模型请求选取授权工具，并按剩余上下文容纳延迟发现的契约。
     * @param plan 当前发言的模型与基础请求。
     * @param policy 选取工具时生效的应用策略。
     * @param history 本轮即将发送的工具交换历史。
     * @param limit 扣除回复与后续交换预留后的输入上限。
     * @param canDiscover 剩余请求和调用次数是否允许先发现再执行。
     * @param costHistory 回收旧页后的计量副本，不能用于提取候选名称。
     * @return 绑定已选契约指纹的发言计划。
     */
    suspend fun selectTools(
        plan: AgentTurnPlan,
        policy: AgentPolicy,
        history: List<LLMToolExchange>,
        limit: Int = plan.window - EXCHANGE_RESERVE,
        canDiscover: Boolean = true,
        costHistory: () -> List<LLMToolExchange> = { history },
    ): AgentTurnPlan {
        val permissions = mRuns.toolPermissions(policy)
        val readyMcp =
            if (plan.externalCandidates == null) mMcp.prepare(permissions::allows) else emptySet()
        mRegistry.refresh()
        val authorized = mRegistry.available(permissions::allows)
        // 首次请求冻结全部外部工具指纹，发现和恢复时不接纳同名替换的契约。
        val frozen = if (plan.externalCandidates != null) plan else plan.copy(
            externalCandidates = authorized.filter {
                val def = it.definition
                def.external && (!def.isMcp || def.toolId in readyMcp)
            }
                .associate { it.definition.toolId to it.digest }
        )
        val catalog = ToolDiscovery.catalog(authorized, frozen.externalCandidates.orEmpty())
        // 目录试排保留近况，允许旧历史和低相关记忆为外部工具让位。
        val indexed =
            frozen.copy(builtinIndex = ToolDiscovery.builtinIndex(catalog.map { it.definition }))
        val floor by lazy { requiredPlan(indexed, keepRecent = true) }
        val measured by lazy(costHistory)
        val selected = ToolDiscovery.select(catalog, history, canDiscover) { tools ->
            val candidate = floor.withTools(tools)
            val projected =
                measured.mapLatest { ToolDiscovery.offeredResults(it, candidate.toolNames.keys) }
            inputTokens(candidate, request(candidate).copy(exchanges = projected)) <= limit
        }
        return indexed.withTools(selected)
    }

    /** 请求的名称与指纹取自同一组已选契约，供执行与恢复校验。 */
    private fun AgentTurnPlan.withTools(tools: List<RegisteredAgentTool>): AgentTurnPlan = copy(
        toolDigests = tools.associate { it.definition.toolId to it.digest },
        toolNames = tools.associate { it.definition.name to it.definition.toolId },
        search = tools.firstNotNullOfOrNull { it.search },
    )

    /**
     * 用请求发出时的指纹定位处理器，保证已返回的工具调用使用原契约。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param choice 收尾时不加载工具实现，协议所需的历史占位由编码器添加。
     * @return 与本轮选择一致的模型请求。
     */
    fun request(
        plan: AgentTurnPlan,
        choice: LLMToolChoice = LLMToolChoice.Auto
    ): LLMToolGenerationRequest {
        val tools =
            if (choice == LLMToolChoice.None) emptyList() else plan.toolDigests.map { (id, digest) ->
                val base = mRegistry.find(id, digest)?.definition
                    ?: throw AgentRuntimeException(ToolErrorCode.TOOL_CONTRACT_CHANGED)
                plan.search?.takeIf { it.sources.first().id == id }?.definition(base)
                    ?: ToolDiscovery.withIndex(base, plan.builtinIndex)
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
            choice = choice,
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

        fun eligible(draft: PromptMessageDraft) =
            draft.canDrop && draft.images.isEmpty() && draft.unavailableImages.isEmpty()
        // 跳过开头不可摘要的图片或必留消息，仍允许压缩其后的连续旧文本。
        return histories.dropLast(RECENT_HISTORY_SIZE).dropWhile { !eligible(it) }
            .takeWhile(::eligible)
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
                detail = COMPACTION_SOURCE,
                referenceId = boundary
            ),
            PromptRetentionPolicy.HISTORY,
            true
        )
        // 只替换候选对应的原草稿；相同正文或重复引用不能误删其他位置的消息。
        var cursor = 0
        val drafts = buildList {
            for (draft in input.drafts) {
                if (draft === candidates.getOrNull(cursor)) {
                    if (cursor == 0) add(summaryDraft)
                    cursor++
                } else add(draft)
            }
        }
        val tokenizer = mTokenizers.resolve(input.provider)
        val omissions = candidates.flatMap { draft ->
            val tokens = tokenizer.countText(draft.content)
            draft.sources.map { source ->
                PromptOmittedItem(source, tokens, PromptOmissionReason.ContextBudget)
            }
        }
        val finalized = finalizeDrafts(plan, drafts)
        return plan.withFinalizedDrafts(finalized).copy(
            omittedItems = finalized.inspection.omittedItems + omissions
        )
    }

    /** 只为试算最低成本构建，实际裁剪仍交给最终化器记录遗漏。 */
    internal fun requiredPlan(plan: AgentTurnPlan, keepRecent: Boolean = false): AgentTurnPlan {
        val base = plan.withMemoryCount(0)
        val drafts = base.input.drafts
        val recent = if (keepRecent) drafts.filter {
            it.sources.any { source -> source.kind == PromptSourceKind.ChatHistory }
        }.takeLast(RECENT_HISTORY_SIZE) else emptyList()
        val required = drafts.filter { draft -> !draft.canDrop || recent.any { it === draft } }
        if (required.size == drafts.size) return base
        return base.withFinalizedDrafts(finalizeDrafts(base, required))
    }

    /** 按条缩减召回草稿，重新计量协议合并后的消息，不重跑世界书或宏。 */
    private fun AgentTurnPlan.withMemoryCount(count: Int): AgentTurnPlan {
        val original = memory ?: return this
        val reduced = if (count == 0) null else original.copy(items = original.items.take(count))
        val drafts = input.drafts.mapNotNull { draft ->
            if (draft.source.kind == PromptSourceKind.Memory) reduced?.let { draft.copy(content = it.content) }
            else draft
        }
        // 只记录被移除的条目和模板占用，历史与状态仍沿用原有来源和保留策略。
        val tokenizer = mTokenizers.resolve(input.provider)
        val omission = PromptOmittedItem(
            PromptSource(PromptSourceKind.Memory),
            (tokenizer.countText(original.content) - tokenizer.countText(reduced?.content.orEmpty())).coerceAtLeast(
                0
            ),
            PromptOmissionReason.ContextBudget
        )
        val base = copy(memory = reduced, omittedItems = omittedItems + omission)
        return base.withFinalizedDrafts(finalizeDrafts(base, drafts))
    }

    /**
     * 只针对这一轮的实际发送版本释放空间。
     * @param plan 冻结的草稿与工具目录。
     * @param limit 本次输入上限，已扣除输出和策略预留。
     * @param cost 包含交换、工具选择与协议包装的完整输入计量。
     * @return 尽力保留高优先级草稿的计划，调用方再判断硬上限。
     */
    internal fun fitDrafts(
        plan: AgentTurnPlan,
        limit: Int,
        cost: (AgentTurnPlan) -> Long
    ): AgentTurnPlan {
        if (cost(plan) <= limit) return plan
        var base = plan.withMemoryCount(0)
        // 仅缩减记忆就足够时，二分查找可保留的最高排名前缀。
        if (plan.memory != null && cost(base) <= limit) {
            var low = 0
            var high = plan.memory.items.size
            while (high - low > 1) {
                val middle = (low + high) / 2
                if (cost(plan.withMemoryCount(middle)) <= limit) low = middle else high = middle
            }
            return plan.withMemoryCount(low)
        }
        // 以实际协议差额修正消息预算。每次重试都从同一份草稿计算，避免重复记录遗漏。
        val input = base.input
        val tokenizer = mTokenizers.resolve(input.provider)
        var allowance =
            tokenizer.countMessages(input.request.messages.drop(base.prefixMessageCount))
        val original = base
        while (base.input.drafts.any { it.canDrop }) {
            val excess = cost(base) - limit
            if (excess <= 0) break
            allowance = (allowance - excess).coerceAtLeast(1).toInt()
            val finalized = try {
                finalizeDrafts(original, input.drafts, allowance)
            } catch (error: PromptBudgetExceededException) {
                return original.withFinalizedDrafts(
                    finalizeDrafts(
                        original,
                        input.drafts,
                        error.requiredTokens
                    )
                )
            }
            base = original.withFinalizedDrafts(finalized)
            if (allowance == 1) break
            allowance = minOf(allowance, finalized.inspection.finalTokenCount)
        }
        return base
    }

    /** 保持独立系统前缀，草稿重新最终化时同步来源和世界书保留范围。 */
    private fun AgentTurnPlan.withFinalizedDrafts(finalized: PromptFinalizationResult): AgentTurnPlan {
        val prefix = input.request.messages.take(prefixMessageCount)
        return copy(
            input = input.copy(
                request = input.request.copy(messages = prefix + finalized.request.messages),
                messageSources = input.messageSources.take(prefixMessageCount) + finalized.inspection.items.map { it.sources },
                worldInfoStateJson = input.retainedWorldInfo(finalized.retainedDrafts),
                drafts = finalized.retainedDrafts,
            ),
            omittedItems = finalized.inspection.omittedItems,
        )
    }

    private fun finalizeDrafts(
        plan: AgentTurnPlan,
        drafts: List<PromptMessageDraft>,
        messageBudget: Int = Int.MAX_VALUE - plan.outputLimit,
    ): PromptFinalizationResult {
        val input = plan.input
        return mFinalizer.finalize(
            drafts = drafts,
            // 模型系统提示词已计入固定前缀，历史草稿的预算只承担剩余消息。
            provider = input.provider.copy(systemPrompt = ""),
            model = input.provider.model,
            options = input.request.options,
            includeReasoningInContent = input.request.includeReasoningInContent,
            captureReasoning = input.request.captureReasoning,
            maxContextTokens = messageBudget + plan.outputLimit,
            maxResponseTokens = plan.outputLimit,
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

/**
 * 按本轮快照选择剧情模板，读取既有剧情不依赖写入权限或主动维护开关。
 * @param scene 已应用重生成回退边界的剧情快照。
 * @param canUpdate 当前策略是否允许初始化空剧情。
 * @param scope 本轮角色和人设宏，修订号只在剧情模板中可见。
 * @return 剧情参考块，无需提示或模板清空时返回空值。
 */
internal fun PromptTemplateSnapshot.renderAgentSceneState(
    scene: SceneState,
    canUpdate: Boolean,
    scope: MacroScope,
): String? {
    val type = when {
        scene.stateJson != "{}" -> PromptType.AgentSceneState
        canUpdate -> PromptType.AgentEmptySceneState
        else -> return null
    }
    val local = scope.withValues(mapOf("revision" to MacroValue.Literal(scene.revision.toString())))
    return renderReference(type, local, scene.stateJson).takeIf(String::isNotBlank)
}

/**
 * 复用普通记忆插槽，保留历史、深度注入项和历史后指令的相对顺序。
 * @param scene 当前剧情快照。
 * @param memory 已完成权限过滤的召回项。
 * @param recap 上轮可公开的工具摘要。
 * @return 在后处理前加入动态资料的草稿。
 */
internal fun List<PromptMessageDraft>.withAgentContext(
    scene: String?,
    memory: AgentMemoryBlock?,
    recap: PromptMessageDraft?,
): List<PromptMessageDraft> {
    val insertion = memorySlotIndex()
    fun reference(content: String, kind: PromptSourceKind) = PromptMessageDraft(
        role = LLMMessageRole.System,
        content = content,
        source = PromptSource(kind),
        retentionPriority = PromptRetentionPolicy.HISTORY,
        canDrop = false,
    )
    // 记忆由预算器按条缩减，避免整块丢弃后仍持有失效的召回快照。
    return buildList {
        addAll(this@withAgentContext.take(insertion))
        scene?.let { add(reference(it, PromptSourceKind.SceneState)) }
        memory?.let { add(reference(it.content, PromptSourceKind.Memory)) }
        recap?.let { add(it) }
        addAll(this@withAgentContext.drop(insertion))
    }
}

/**
 * 在本轮固定前缀中按权限加入维护指令，不改变已有剧情快照和记忆召回的可见性。
 *
 * @param policy 本轮开始时选中的策略。
 * @param access 当前策略允许的写入操作。
 * @param conversation 用于判断是否追加群聊约束的会话。
 * @param scope 本轮角色和人设宏。
 * @return 已展开宏并跳过空模板的 Agent 指令。
 */
internal fun PromptTemplateSnapshot.renderAgentInstructions(
    policy: AgentPolicy,
    access: AgentMaintenanceAccess,
    conversation: ConversationRef,
    scope: MacroScope,
): String = listOfNotNull(
    agentInstruction,
    agentToolGuidance,
    agentProactiveSceneState.takeIf { policy.proactiveSceneState && access.scene },
    agentProactiveMemory.takeIf { policy.proactiveMemory && access.memory },
    agentGroupInstruction.takeIf { conversation is ConversationRef.Group },
).map { promptMacroExpander.expand(it, scope).text }
    .filter(String::isNotBlank)
    .joinToString("\n\n")

/** 保留最近几个候选即可复用目录试算、草稿裁剪和最终复核的结果。 */
private const val PROJECTION_CACHE_SIZE = 4

/** 本轮摘要的来源标记与持久化的会话摘要分开。 */
internal const val COMPACTION_SOURCE = "agent_compaction"

/** 正常上下文为下一次工具交换保留的输入空间。 */
internal const val MIN_EXCHANGE_TOKENS = 256

/** 延续严格小于输入上限的约束，正文收尾无需此余量。 */
internal const val EXCHANGE_RESERVE = MIN_EXCHANGE_TOKENS + 1

/** 目录试算与临时摘要共享同一段近期原文。 */
private const val RECENT_HISTORY_SIZE = 2

/** 估算页长后用真实投影校核，完整编码次数不随页长增长。 */
internal fun fitToolExchange(
    exchange: LLMToolExchange,
    budget: Int,
    countText: (String) -> Int,
    canReduce: (Int) -> Boolean = { true },
    cost: (LLMToolExchange) -> Long,
): LLMToolExchange {
    if (cost(exchange) <= budget) return exchange

    val tooLarge =
        ToolResultCodec.encode(ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE))
    val results = exchange.results.toMutableList()
    fun candidate(limit: Int) = exchange.copy(results = results.mapIndexed { index, result ->
        if (!canReduce(index)) return@mapIndexed result
        val text = ToolResultCodec.textPageContent(result)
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
            canReduce(it) && !ToolResultCodec.isTextPage(results[it]) && ToolResultCodec.isSuccess(
                results[it]
            )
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
    val texts = results.mapIndexedNotNull { index, result ->
        if (canReduce(index)) ToolResultCodec.textPageContent(result) else null
    }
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

private val WORLD_INFO_STATE_GSON = Gson()

/** 仅撤销本轮被额外预算裁掉的条目，先前楼层进入冷却的其他条目继续保留。 */
private fun AgentTurnInput.retainedWorldInfo(kept: List<PromptMessageDraft>): String {
    fun ids(rows: List<PromptMessageDraft>) =
        rows.flatMap { it.sources }.filter { it.kind == PromptSourceKind.WorldInfo }
            .mapNotNull { it.referenceId }.toSet()

    val removed = ids(drafts) - ids(kept)
    if (removed.isEmpty() || worldInfoStateJson.isBlank()) return worldInfoStateJson
    return WorldInfoRuntimeState.fromJson(worldInfoStateJson, WORLD_INFO_STATE_GSON)
        .discardCurrentTurnEntries(removed)
        .toJson(WORLD_INFO_STATE_GSON)
}
