package me.kafuuneko.rpclient.libs.agent.tool.builtin.scene

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.longArgument
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SimpleLocalProposalHandler
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SCENE_UPDATE_OPERATION
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SceneUpdateProposal
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.utils.jsonObject

/** 叠加本轮待提交剧情提案后的强类型只读预览快照。 */
data class ScenePreviewState(
    val revision: Long,
    val state: JsonObject,
    val proposed: Boolean,
) {
    /** 转换为完整剧情预览 JSON 对象。 */
    fun toSnapshotJson(): JsonObject = jsonObject(
        "revision" to revision,
        "state" to state,
        "proposed" to proposed,
    )

    /**
     * 未指定偏移时优先返回完整对象，超出工具协议上限后改用稳定键序的文本页。
     *
     * @param offset 续读偏移，显式零也请求分页。
     * @return 带修订号与提案状态的完整快照或文本页。
     */
    fun toToolResult(offset: Int?): ToolResult.Success {
        if (offset == null) {
            val whole = ToolResult.Success(toSnapshotJson())
            try {
                ToolResultCodec.encode(whole)
                return whole
            } catch (_: IllegalArgumentException) {
                // 复用编码器的字符和字节限制，避免自行估算漏算 JSON 转义。
            }
        }
        val page = textPage(
            text = AgentJson.canonical(state),
            offset = offset ?: 0,
            idName = "revision",
            id = revision,
        )
        page.data.addProperty("proposed", proposed)
        return page
    }
}

/** 剧情变更的准备、预览与提案提交服务，保持逐字证据和乐观修订约束。 */
class SceneStateService(
    private val mData: AgentLocalDataRepository,
    private val mScenes: SceneStateRepository,
) : SimpleLocalProposalHandler() {
    override val operations = setOf(OPERATION)

    /**
     * 场景读取叠加本次尚未提交的增量，并明确标记预览状态。
     *
     * @param context 本次调用的授权上下文。
     * @return 当前运行可见的强类型剧情状态快照。
     */
    suspend fun scene(context: ToolExecutionContext): ScenePreviewState {
        val state =
            mScenes.forGeneration(context.token.conversation, context.token.replacingMessageId)
        val proposals = mData.proposals(context.token.runId)
            .filterIsInstance<SceneUpdateProposal>()
        var json = state.stateJson
        proposals.forEach { proposal -> json = SceneStateCodec.apply(json, proposal.changes) }
        return ScenePreviewState(
            revision = state.revision + proposals.size,
            state = AgentJson.parse(json).asJsonObject,
            proposed = proposals.isNotEmpty(),
        )
    }

    /**
     * 将领域变更与实际提交分开，保留用户确认的机会。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 已验证的强类型剧情提案，不在准备阶段修改持久化状态。
     */
    suspend fun planChange(context: ToolExecutionContext, arguments: JsonObject): LocalChangePlan {
        // 先核验证据，再使用叠加视图检查依赖的修订与路径约束。
        val sourceMessageId = arguments.longArgument("sourceMessageId") ?: 0L
        val requestedRevision = arguments.longArgument("expectedRevision")
        val evidenceQuote =
            arguments["evidence"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        val evidence = mData.bindEvidence(context, sourceMessageId)
        val state = scene(context)
        val expectedRevision = requestedRevision ?: state.revision
        if (state.revision != expectedRevision) {
            throw ToolPreparationException(
                ToolErrorCode.SCENE_REVISION_CONFLICT,
                "expectedRevision is stale. Check get_scene_state and reapply only changes still needed."
            )
        }
        val edits = try {
            LocalProposalCodec.parseSceneChanges(arguments.getAsJsonArray("changes"))
                .also { SceneStateCodec.apply(state.state.toString(), it) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: ToolPreparationException) {
            throw error
        } catch (_: JsonParseException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_SCENE_CHANGE, SCENE_CHANGE_HINT)
        } catch (_: IOException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_SCENE_CHANGE, SCENE_CHANGE_HINT)
        } catch (_: IllegalArgumentException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_SCENE_CHANGE, SCENE_CHANGE_HINT)
        } catch (_: IllegalStateException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_SCENE_CHANGE, SCENE_CHANGE_HINT)
        }
        val proposal = SceneUpdateProposal(
            proposalId = context.invocationId,
            expectedRevision = expectedRevision,
            changes = edits,
            evidenceQuote = evidenceQuote,
            evidence = evidence,
        )
        val result = ToolResult.Success(
            data = jsonObject(
                "staged" to true,
                "nextRevision" to state.revision + 1L,
                "changedDomains" to JsonArray().apply {
                    edits.map { it.path.first() }.distinct().forEach(::add)
                },
            ),
            writeDisposition = ToolWriteDisposition.Proposed,
            displaySummary = edits.joinToString(" · ") { change ->
                val value = change.value
                val suffix = when {
                    value == null -> " → ∅"
                    value.isJsonPrimitive -> " → " + value.asString.take(48)
                    else -> ""
                }
                change.path.joinToString(".") + suffix
            }.take(240),
        )
        return LocalChangePlan(result = result, stagedProposal = proposal)
    }

    /**
     * 在回复提交事务中验证剧情乐观修订并写入增量。
     *
     * @param context 本次调用的授权上下文。
     * @param proposal 尚待核验的强类型本地变更提案。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 前序修订满足时提交成功，否则返回 false。
     */
    override suspend fun commit(
        context: ToolExecutionContext,
        proposal: LocalProposal,
        finalMessageId: Long,
    ): Boolean {
        val sceneProposal = proposal as? SceneUpdateProposal
            ?: error("Unexpected proposal type for scene commit")
        // 前序提案被拒绝后，不能将依赖它的后续增量强行应用到旧状态。
        if (mScenes.get(context.token.conversation).revision != sceneProposal.expectedRevision) {
            return false
        }
        mScenes.applyAgentProposal(
            conversation = context.token.conversation,
            expectedRevision = sceneProposal.expectedRevision,
            changes = sceneProposal.changes,
            boundary = finalMessageId,
        )
        return true
    }

    companion object {
        private const val SCENE_CHANGE_HINT =
            "Check the resulting scene size and nesting limits. No changes were applied."
        const val OPERATION = SCENE_UPDATE_OPERATION
    }
}
