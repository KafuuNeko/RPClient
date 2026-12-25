package me.kafuuneko.rpclient.libs.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import me.kafuuneko.rpclient.libs.llm.adapter.mergeWith
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.outputForEstimate
import me.kafuuneko.rpclient.libs.llm.model.LLMUsage
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.prompt.model.PromptTokenizerStrategy
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.room.entity.LLMTokenUsageRecord
import me.kafuuneko.rpclient.libs.room.entity.LLMTokenUsageSource
import me.kafuuneko.rpclient.libs.room.repository.LLMTokenUsageRepository
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 为协议客户端补充成功请求 Token 用量持久化的装饰器。
 *
 * - 配置允许时优先采用服务端上报值，本地 Tokenizer 只补齐缺失的输入或输出侧。
 * - 配置关闭时忽略全部服务端用量，输入与输出统一由本地 Tokenizer 估算。
 * - 流式响应只在上游正常结束后写入，异常与用户取消不会产生记录。
 * - 持久化异常会被隔离，不能把一次已成功的模型请求改写为失败。
 */
internal class LLMTokenUsageTrackingClient(
    private val mDelegate: LLMClient,
    private val mProvider: LLMProviderConfig,
    private val mRepository: LLMTokenUsageRepository,
    private val mTokenizerRegistry: PromptTokenizerRegistry
) : LLMClient {
    /**
     * 工具用量包含 Schema、原生续接和系统指令，并关联本地运行。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 通过协议终态校验的完整工具回合。
     */
    override suspend fun generateToolTurn(request: LLMToolGenerationRequest): LLMToolTurn {
        val start = System.nanoTime()
        val turn = mDelegate.generateToolTurn(request)
        saveToolUsage(request, turn, false, start)
        return turn
    }

    /**
     * 只有正常消费完整流后才保存用量，取消不制造成功记录。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 本轮的增量预览与最终结果事件流。
     */
    override fun streamToolTurn(request: LLMToolGenerationRequest): Flow<LLMToolStreamEvent> =
        flow {
            val start = System.nanoTime()
            var turn: LLMToolTurn? = null
            mDelegate.streamToolTurn(request).collect { event ->
                if (event is LLMToolStreamEvent.Finished) turn = event.turn
                emit(event)
            }
            turn?.let { saveToolUsage(request, it, true, start) }
        }

    /**
     * 沿用本地估算的输出口径，工具声明、历史续接和图片只计入请求侧。
     * @param request 真正发送的请求。
     * @param turn 已完成的模型轮次。
     * @param streaming 本次是否为流式请求。
     * @param start 发起请求时的单调时钟读数。
     */
    private suspend fun saveToolUsage(
        request: LLMToolGenerationRequest,
        turn: LLMToolTurn,
        streaming: Boolean,
        start: Long
    ) {
        // 仅在缺失服务端输入用量时惰性计算请求投影与本地分词，且整个统计过程纳入异常隔离。
        trySaveRecord(
            request = request.base,
            effectiveModel = turn.model,
            isStreaming = streaming,
            outputText = turn.outputForEstimate(),
            usage = turn.usage,
            startNanos = start,
            inputEstimate = { tokenizer ->
                val projection = ToolWireRequest.forTokenCount(mProvider, request, streaming)
                tokenizer.countText(projection).toLong() + tokenizer.countImages(request.images)
            },
            runId = request.runId
        )
    }

    /** 执行非流式生成，并在模型服务成功返回后保存一条用量记录。 */
    override suspend fun generate(request: LLMGenerationRequest): LLMGenerationResponse {
        val startNanos = System.nanoTime()
        val response = mDelegate.generate(request)
        val outputText = if (request.includeReasoningInContent) {
            response.content
        } else {
            joinOutput(response.reasoningContent, response.content)
        }
        // 统计落库是附加能力，失败时保留原始成功响应
        trySaveRecord(
            request = request,
            effectiveModel = response.model,
            isStreaming = false,
            outputText = outputText,
            usage = response.usage,
            startNanos = startNanos,
        )
        return response
    }

    /** 收集流式正文、推理与最终用量，并在响应流正常关闭后保存记录。 */
    override fun streamGenerate(request: LLMGenerationRequest): Flow<LLMStreamEvent> = flow {
        val startNanos = System.nanoTime()
        val content = StringBuilder()
        val reasoning = StringBuilder()
        var usage: LLMUsage? = null
        var effectiveModel = request.model ?: mProvider.model
        // 只有完整收集上游流才能到达落库节点，取消和异常会自然跳过
        mDelegate.streamGenerate(request).collect { event ->
            when (event) {
                is LLMStreamEvent.Delta -> content.append(event.content)
                is LLMStreamEvent.ReasoningDelta -> reasoning.append(event.content)
                is LLMStreamEvent.Finished -> {
                    usage = usage.mergeWith(event.usage)
                    effectiveModel =
                        event.model?.takeIf { text -> text.isNotBlank() } ?: effectiveModel
                }

                LLMStreamEvent.Connected -> Unit
            }
            emit(event)
        }
        // 推理已并入正文时不再重复拼接，避免本地估算重复计数
        val outputText = if (request.includeReasoningInContent) {
            content.toString()
        } else {
            joinOutput(reasoning.toString(), content.toString())
        }
        trySaveRecord(
            request = request,
            effectiveModel = effectiveModel,
            isStreaming = true,
            outputText = outputText,
            usage = usage,
            startNanos = startNanos,
        )
    }

    /** 解析 Host、按配置选择用量来源并尽力持久化脱敏记录。 */
    private suspend fun trySaveRecord(
        request: LLMGenerationRequest,
        effectiveModel: String,
        isStreaming: Boolean,
        outputText: String,
        usage: LLMUsage?,
        startNanos: Long,
        inputEstimate: ((PromptTokenizer) -> Long)? = null,
        runId: String? = null,
    ) {
        // 估算与落库统一在隔离边界内执行，仅对外传播协程取消而不改写已成功的模型响应。
        runCatching {
            val tokenizer =
                mTokenizerRegistry.resolveForUsage(mProvider.copy(model = request.model?.takeIf { it.isNotBlank() }
                    ?: mProvider.model))
            // 关闭服务端用量后不混用响应中的任何计数，确保两侧来源均为本地估算
            val acceptedUsage = usage.takeIf { mProvider.useServerReportedUsage }
            val reportedInput = acceptedUsage.reportedInputTokens()
            val reportedOutput = acceptedUsage.reportedOutputTokens()
            val input = reportedInput?.toLong()
                ?: inputEstimate?.invoke(tokenizer)
                ?: tokenizer.countMessages(request.messages).toLong()
            val output = reportedOutput?.toLong()
                ?: tokenizer.countText(outputText).toLong()
            val endpoint = mProvider.baseUrl.toHttpUrlOrNull()
            val hasEstimate = reportedInput == null || reportedOutput == null
            // 只记录 endpoint 的 Host 与端口，不保留路径、查询参数和可能的鉴权信息
            val record = LLMTokenUsageRecord(
                agentRunId = runId,
                providerId = mProvider.providerId?.takeIf { it != 0L },
                providerName = mProvider.name,
                providerType = mProvider.providerType,
                protocol = mProvider.protocol,
                apiHost = endpoint?.host.orEmpty(),
                apiPort = endpoint?.port ?: UNKNOWN_PORT,
                requestedModel = request.model ?: mProvider.model,
                effectiveModel = effectiveModel.ifBlank { request.model ?: mProvider.model },
                isStreaming = isStreaming,
                inputTokens = input,
                outputTokens = output,
                inputTokenSource = reportedInput.toSource(tokenizer.strategyForMessages(request.messages)),
                outputTokenSource = reportedOutput.toSource(tokenizer.strategy),
                cachedInputTokens = acceptedUsage?.cachedPromptTokens?.coerceAtLeast(0)?.toLong(),
                cacheCreationInputTokens = acceptedUsage?.cacheCreationPromptTokens?.coerceAtLeast(0)
                    ?.toLong(),
                reasoningTokens = acceptedUsage?.reasoningTokens?.coerceAtLeast(0)?.toLong(),
                tokenizerName = tokenizer.name.takeIf { hasEstimate },
                durationMs = ((System.nanoTime() - startNanos) / NANOS_PER_MILLISECOND)
                    .coerceAtLeast(0L),
            )
            mRepository.saveRecord(record)
        }.onFailure { error ->
            if (error is CancellationException) throw error
        }
    }

    private fun LLMUsage?.reportedInputTokens(): Int? {
        this ?: return null
        promptTokens?.let { return it.coerceAtLeast(0) }
        val total = totalTokens ?: return null
        val output = completionTokens ?: return null
        return (total - output).coerceAtLeast(0)
    }

    private fun LLMUsage?.reportedOutputTokens(): Int? {
        this ?: return null
        completionTokens?.let { return it.coerceAtLeast(0) }
        val total = totalTokens ?: return null
        val input = promptTokens ?: return null
        return (total - input).coerceAtLeast(0)
    }

    private fun Int?.toSource(strategy: PromptTokenizerStrategy): LLMTokenUsageSource {
        if (this != null) return LLMTokenUsageSource.ProviderReported
        return when (strategy) {
            PromptTokenizerStrategy.ModelAware -> LLMTokenUsageSource.ModelAwareEstimate
            PromptTokenizerStrategy.Estimated,
            PromptTokenizerStrategy.Conservative -> LLMTokenUsageSource.ProxyEstimate
        }
    }

    private fun joinOutput(reasoning: String, content: String): String {
        return listOf(reasoning, content).filter { it.isNotBlank() }.joinToString("\n")
    }

    private companion object {
        const val UNKNOWN_PORT = -1
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
