package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAuthorizationRevokedException
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation
import me.kafuuneko.rpclient.libs.room.repository.AgentAuthorizationException
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import kotlin.time.Duration.Companion.milliseconds

/** 未派发的调用仍须逐一向模型返回可配对的结果。 */
internal val activeTimeLimitResult = ToolResult.RecoverableError(
    code = ToolErrorCode.ACTIVE_TIME_LIMIT,
    hint = "Active time budget reached. Summarize available findings and provide the final reply now."
)

/** 一轮内的客户端调用序号不使用模型 callId，定义版本与指纹来自冻结请求。 */
data class ToolCallRequest(
    val stepId: Long,
    val ordinal: Int,
    val toolId: String,
    val contractVersion: Int,
    val definitionDigest: String,
    val argumentsJson: String,
    val remoteCallId: String? = null,
    val independent: Boolean = false,
    val externalCandidates: Map<String, String> = emptyMap(),
    val imageTemplates: ImageCaptionTemplates? = null,
    val search: WebSearchPlan? = null,
    val includeThinkInContext: Boolean = false,
)

/**
 * 所有工具共用的强校验与执行入口。
 * - 调用前复核身份、工具白名单、记忆写入模式和参数 Schema。
 * - 结果先发布检查点，本地写入与完成标记在一个短事务提交。
 * - 最多两个独立确定性读取并发，其余动作保持模型原序。
 */
class ToolExecutor(
    private val mRegistry: ToolRegistry,
    private val mRuns: AgentRunRepository,
) {
    /**
     * 按序执行本轮调用；等待用户或致命错误后不再派发后续动作。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param calls 本轮按原始顺序排列的调用。
     * @param remainingMillis 本批剩余主动时长，耗尽后只允许回放和恢复已登记的调用。
     * @param beforeExternalWrite 仅在新写入派发前，使用已完成的结果复核收尾预算。
     * @return 与原调用顺序对应的执行结果。
     */
    suspend fun executeBatch(
        token: AgentExecutionToken,
        calls: List<ToolCallRequest>,
        remainingMillis: () -> Long = { Long.MAX_VALUE },
        beforeExternalWrite: suspend (List<ToolResult>) -> Unit = {},
    ): List<ToolResult> = coroutineScope {
        require(calls.map { it.ordinal }
            .distinct().size == calls.size) { "Duplicate invocation ordinal" }
        // 等待恢复时必须保留原调用身份，包括聚合搜索已尝试的来源及刚获确认的写入。
        val persisted =
            mRuns.invocations(token.runId).mapTo(hashSetOf()) { it.stepId to it.ordinal }

        fun skip(call: ToolCallRequest): Boolean {
            if (remainingMillis() > 0L) return false
            val count = call.search?.sources?.size ?: 1
            return (call.ordinal until call.ordinal + count).none { (call.stepId to it) in persisted }
        }

        val results = mutableListOf<ToolResult>()
        suspend fun dispatch(call: ToolCallRequest) =
            execute(token, call, ::skip, remainingMillis) {
                beforeExternalWrite(results)
            }

        var index = 0
        // 只合并相邻、明确声明独立的确定性读取，不将写入越过前序调用调度。
        while (index < calls.size) {
            val first = calls[index]
            if (skip(first)) {
                results += activeTimeLimitResult
                index++
                continue
            }
            val second = calls.getOrNull(index + 1)
            // 只剩一次额度时按模型顺序领取，后续调用仍可回放或返回限额结果。
            val parallel = second != null && canParallel(first) && canParallel(second) &&
                requireNotNull(mRuns.get(token.runId)).toolCalls + 2 <= mRuns.policy().maxToolCalls &&
                !skip(second)
            val count = if (parallel) 2 else 1
            val batch = calls.subList(index, index + count)
                .map { call -> async { dispatch(call) } }
                .awaitAll()
            results += batch
            if (batch.any { it is ToolResult.AwaitingUser || it is ToolResult.FatalError }) break
            index += count
        }
        results
    }

    /**
     * 执行或回放一个调用，任何取消都向结构化协程上抛。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param call 当前待执行的工具调用。
     * @return 已处理授权及重复派发的调用结果。
     */
    suspend fun execute(token: AgentExecutionToken, call: ToolCallRequest): ToolResult =
        execute(token, call) {}

    /**
     * 校验工具调用并记录派发结果。
     * - 重试复核参数和工具定义，派发后无法确认的写入保留未知状态。
     * - 取消时先完成本地记录收尾，再向上层传递取消信号。
     * @param token 当前运行的执行凭证。
     * @param call 模型给出的工具请求。
     * @param remainingMillis 包含同批前序调用耗时的实时余量。
     * @param shouldSkip 聚合搜索切换来源时也按实际序号检查新派发资格。
     * @param beforeExternalWrite 实际派发外部写入前的确认步骤。
     * @return 本次调用的成功、可恢复错误或终止结果。
     */
    private suspend fun execute(
        token: AgentExecutionToken,
        call: ToolCallRequest,
        shouldSkip: (ToolCallRequest) -> Boolean = { false },
        remainingMillis: () -> Long = { Long.MAX_VALUE },
        beforeExternalWrite: suspend () -> Unit
    ): ToolResult {
        mRegistry.refresh()
        val tool = mRegistry.find(toolId = call.toolId, digest = call.definitionDigest)
        if (tool == null) {
            // 已向模型公布的工具可能在等待响应时被停用，允许模型改用其他工具继续回答。
            return when {
                mRegistry.find(call.toolId) != null -> ToolResult.FatalError(ToolErrorCode.TOOL_CONTRACT_CHANGED)
                call.definitionDigest.isNotEmpty() -> ToolResult.RecoverableError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
                else -> ToolResult.RecoverableError(ToolErrorCode.UNKNOWN_TOOL)
            }
        }
        call.search?.let { plan ->
            return plan.execute(
                call = call,
                base = tool.definition,
                allowPrivateNetworkAccess = mRuns.policy().allowPrivateNetworkAccess
            ) { attempt ->
                // 某个来源执行期间可能已用完时间，不再自动请求下一个新来源。
                if (shouldSkip(attempt)) activeTimeLimitResult
                else execute(token, attempt, shouldSkip, remainingMillis, beforeExternalWrite)
            }
        }
        if (!tool.handler.isEnabled()) return ToolResult.FatalError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
        if (tool.definition.contractVersion != call.contractVersion) return ToolResult.FatalError(
            code = ToolErrorCode.TOOL_CONTRACT_CHANGED
        )
        if (call.ordinal < 0) return ToolResult.FatalError(ToolErrorCode.INVALID_INVOCATION_ORDINAL)
        val arguments = try {
            ToolInputParser.parse(raw = call.argumentsJson, schema = tool.definition.parameters)
        } catch (error: ToolPreparationException) {
            return ToolResult.RecoverableError(code = error.code, hint = error.hint)
        }
        val invocationId = AgentJson.digest("${token.runId}/${call.stepId}/${call.ordinal}")
        var dispatched = false
        try {
            // 首次派发持久化客户端身份，重试始终复核同一参数与定义指纹。
            val claim = try {
                mRuns.claimInvocation(
                    token = token, invocation = ToolInvocation(
                        id = invocationId,
                        runId = token.runId,
                        stepId = call.stepId,
                        ordinal = call.ordinal,
                        remoteCallId = call.remoteCallId,
                        toolId = call.toolId,
                        contractVersion = call.contractVersion,
                        definitionDigest = tool.digest,
                        argumentsDigest = AgentJson.digest(AgentJson.canonical(arguments)),
                        createdAt = System.currentTimeMillis(),
                    ), definition = tool.definition
                )
            } catch (error: ToolPreparationException) {
                return ToolResult.RecoverableError(code = error.code, hint = error.hint)
            }
            if (claim.invocation.state != ToolInvocationState.Prepared) return replay(claim.invocation)
            val result = withTimeoutOrNull(claim.policy.toolTimeoutMillis.milliseconds) {
                executePrepared(
                    token = token,
                    tool = tool,
                    invocation = claim.invocation,
                    arguments = arguments,
                    context = claim.context.copy(
                        availableMillis = minOf(
                            claim.policy.toolTimeoutMillis,
                            remainingMillis().coerceAtLeast(0L)
                        ),
                        externalCandidates = call.externalCandidates,
                        imageTemplates = call.imageTemplates,
                        includeThinkInContext = call.includeThinkInContext,
                        allowPrivateNetworkAccess = claim.policy.allowPrivateNetworkAccess,
                    ),
                    skipExternalConfirmation = claim.policy.skipExternalConfirmation,
                    beforeExternalWrite = beforeExternalWrite,
                ) {
                    dispatched = true
                }
            }
            if (result == null && dispatched) mRuns.markUnknown(invocationId)
            return result ?: ToolResult.FatalError(ToolErrorCode.TOOL_TIMEOUT)
        } catch (error: CancellationException) {
            // 取消之后仍完成少量本地状态收尾，不吞掉上层取消信号。
            if (dispatched) withContext(NonCancellable) { mRuns.markUnknown(invocationId) }
            throw error
        } catch (error: AgentCostLimitException) {
            throw error
        } catch (error: PromptBudgetExceededException) {
            throw error
        } catch (_: ToolAuthorizationRevokedException) {
            if (dispatched) mRuns.markUnknown(invocationId)
            return ToolResult.FatalError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
        } catch (_: AgentAuthorizationException) {
            if (dispatched) mRuns.markUnknown(invocationId)
            return ToolResult.FatalError(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED)
        } catch (_: Exception) {
            if (dispatched) mRuns.markUnknown(invocationId)
            return ToolResult.FatalError(ToolErrorCode.TOOL_EXECUTION_FAILED)
        }
    }

    /**
     * 在事务外准备与执行，只有本地 commit 进入持久化短事务。
     * @param skipExternalConfirmation 本次调用领取执行权时的联网确认策略。
     */
    private suspend fun executePrepared(
        token: AgentExecutionToken,
        tool: RegisteredAgentTool,
        invocation: ToolInvocation,
        arguments: JsonObject,
        context: ToolExecutionContext,
        skipExternalConfirmation: Boolean,
        beforeExternalWrite: suspend () -> Unit,
        onDispatched: () -> Unit,
    ): ToolResult {
        val action = try {
            tool.handler.prepare(context = context, arguments = arguments)
        } catch (error: ToolPreparationException) {
            // 准备失败也发布确定结果，恢复不能因后续状态变更把旧错误重新执行成写入。
            if (!tool.definition.isLocalRead) {
                mRuns.dispatchInvocation(
                    token = token,
                    invocationId = invocation.id,
                    definition = tool.definition
                )
                onDispatched()
            }
            return saveResult(
                token = token,
                tool = tool,
                invocation = invocation,
                result = ToolResult.RecoverableError(code = error.code, hint = error.hint)
            )
        }
        validateAction(definition = tool.definition, action = action)
        // 策略免确认直接走派发流程，单次确认记录只由玩家操作写入。
        val externalConfirmation = when {
            skipExternalConfirmation || invocation.confirmationGranted -> null
            action is ToolAction.ExternalWrite -> Triple(
                first = action.destinationHost,
                second = action.parameterSummary,
                third = ToolUserRequestKind.ExternalWriteConfirmation
            )

            action is ToolAction.ExternalRead && mRuns.get(token.runId)?.untrustedExternalOutput == true ->
                Triple(
                    first = action.destinationHost,
                    second = action.parameterSummary,
                    third = ToolUserRequestKind.ExternalReadConfirmation
                )

            else -> null
        }
        if (externalConfirmation != null) {
            val request = ToolResult.AwaitingUser(
                question = "",
                kind = externalConfirmation.third,
                details = JsonObject().apply {
                    addProperty("toolName", tool.definition.name)
                    addProperty("destinationHost", externalConfirmation.first)
                    add("parameters", confirmationSummary(externalConfirmation.second))
                },
            )
            return saveResult(token = token, tool = tool, invocation = invocation, result = request)
        }
        if (action is ToolAction.LocalWrite && action.confirmation != null && !invocation.confirmationGranted) {
            return saveResult(
                token = token,
                tool = tool,
                invocation = invocation,
                result = action.confirmation
            )
        }
        if (action is ToolAction.AwaitingUser) return saveResult(
            token = token,
            tool = tool,
            invocation = invocation,
            result = action.result
        )
        // 用户确认后可能换过策略。回放和拒绝不经过此处，也不会产生第二次写入。
        if (action is ToolAction.ExternalWrite) beforeExternalWrite()
        if (!tool.definition.isLocalRead) {
            mRuns.dispatchInvocation(
                token = token,
                invocationId = invocation.id,
                definition = tool.definition,
                externalWrite = action is ToolAction.ExternalWrite,
            )
            onDispatched()
        }
        val result = when (action) {
            is ToolAction.Read -> action.execute()
            is ToolAction.ExternalRead -> action.execute()
            is ToolAction.ExternalWrite -> action.execute()
            is ToolAction.LocalWrite -> action.result
            is ToolAction.AwaitingUser -> error("Unexpected waiting action")
        }
        if (action is ToolAction.ExternalWrite && result !is ToolResult.Success &&
            !(result is ToolResult.RecoverableError && result.confirmedTerminal)
        ) {
            // 请求已发出后的失败无法证明远端没有提交，终止并保留 UnknownOutcome，禁止自动重发。
            mRuns.markUnknown(invocation.id)
            return ToolResult.FatalError(ToolErrorCode.TOOL_OUTCOME_UNKNOWN)
        }
        val commit = (action as? ToolAction.LocalWrite)?.commit ?: {}
        return saveResult(
            token = token,
            tool = tool,
            invocation = invocation,
            result = result,
            stagedProposal = (action as? ToolAction.LocalWrite)?.stagedProposal,
            commit = commit
        )
    }

    private suspend fun replay(invocation: ToolInvocation): ToolResult {
        // 未决派发或结果未知调用禁止重算，直接终止以防止重复副作用。
        if (invocation.state in setOf(
                ToolInvocationState.Dispatching,
                ToolInvocationState.UnknownOutcome
            )
        ) return ToolResult.FatalError(ToolErrorCode.TOOL_OUTCOME_UNKNOWN)
        // 读取并校验检查点载荷与指纹，解码已固定的工具结果。
        val payload = mRuns.readCheckpoint(runId = invocation.runId, slot = invocation.id)
            ?: return ToolResult.FatalError(ToolErrorCode.TOOL_CHECKPOINT_MISSING)
        return runCatching {
            when (val result = ToolResultCodec.decode(payload.getAsJsonObject("result"))) {
                is ToolResult.Success -> result.copy(displaySummary = invocation.displaySummary)
                else -> result
            }
        }.getOrElse {
            ToolResult.FatalError(
                code = ToolErrorCode.TOOL_CHECKPOINT_INVALID
            )
        }
    }

    /**
     * 在结果通过容量检查后保存调用状态及关联的本地变更。
     * @param token 当前运行的执行凭证。
     * @param tool 本次调用对应的工具定义。
     * @param invocation 已登记的调用记录。
     * @param result 工具执行得到的原始结果。
     * @param stagedProposal 等待核验的写入提案。
     * @param commit 结果可接受时才执行的本地提交操作。
     * @return 通过容量检查后的实际结果。
     */
    private suspend fun saveResult(
        token: AgentExecutionToken,
        tool: RegisteredAgentTool,
        invocation: ToolInvocation,
        result: ToolResult,
        stagedProposal: JsonObject? = null,
        commit: suspend () -> Unit = {},
    ): ToolResult {
        // 写入结果超限时不能执行 commit，避免界面报错但实际已悄悄修改数据。
        val encoded = runCatching { ToolResultCodec.encode(result) }.getOrNull()
        require(encoded != null || tool.definition.effect != ToolEffect.LocalWrite) { "Local write result is too large" }
        // 远端已成功时只省略超限载荷，不能把本地编码失败反馈成可再次执行的错误。
        val accepted = when {
            encoded != null -> result
            result is ToolResult.Success && tool.definition.effect == ToolEffect.ExternalWrite ->
                ToolResult.Success(data = JsonObject(), truncated = true)

            else -> ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE)
        }
        val payload = JsonObject().apply {
            stagedProposal?.let { add("proposal", it) }
            addProperty("writesMemory", tool.definition.writesMemory)
            add("result", encoded ?: ToolResultCodec.encode(accepted))
        }
        val state = when (accepted) {
            is ToolResult.Success -> ToolInvocationState.Completed
            is ToolResult.AwaitingUser -> ToolInvocationState.AwaitingUser
            else -> ToolInvocationState.Failed
        }
        mRuns.completeInvocation(
            token = token,
            invocationId = invocation.id,
            definition = tool.definition,
            payload = payload,
            state = state,
            writeDisposition = (accepted as? ToolResult.Success)?.writeDisposition?.name,
            displaySummary = (accepted as? ToolResult.Success)?.displaySummary,
            awaitingKind = (accepted as? ToolResult.AwaitingUser)?.kind?.name,
            commit = commit,
        )
        return accepted
    }

    private fun validateAction(definition: AgentToolDefinition, action: ToolAction) {
        val valid = when (action) {
            is ToolAction.Read -> definition.effect in setOf(
                ToolEffect.ReadOnly,
                ToolEffect.NonDeterministicRead
            )

            is ToolAction.ExternalRead -> definition.effect == ToolEffect.ReadOnly && definition.external

            is ToolAction.LocalWrite -> definition.effect == ToolEffect.LocalWrite && action.result.writeDisposition != null
            is ToolAction.ExternalWrite -> definition.effect == ToolEffect.ExternalWrite
            is ToolAction.AwaitingUser -> true
        }
        check(valid) { "Tool action does not match declared effect" }
    }

    /** 确认卡只显示有界摘要，字符串参数保持原文避免二次引号转义。 */
    private fun confirmationSummary(arguments: JsonObject): JsonObject = JsonObject().apply {
        arguments.entrySet().take(20).forEach { (name, value) ->
            val preview = if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                value.asString
            } else {
                value.toString()
            }
            addProperty(name.take(100), preview.take(250))
        }
    }

    private fun canParallel(call: ToolCallRequest): Boolean = call.independent &&
        mRegistry.find(
            toolId = call.toolId,
            digest = call.definitionDigest
        )?.definition?.let { it.effect == ToolEffect.ReadOnly && it.parallelSafe } == true
}
