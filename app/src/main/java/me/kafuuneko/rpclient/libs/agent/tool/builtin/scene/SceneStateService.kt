package me.kafuuneko.rpclient.libs.agent.tool.builtin.scene

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalHandler
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 未指定偏移时优先返回完整对象，超出工具协议上限后改用稳定键序的文本页。
 * @param offset 续读偏移，显式零也请求分页。
 * @return 带修订号与提案状态的完整快照或文本页。
 */
internal fun JsonObject.sceneResult(offset: Int?): ToolResult.Success {
    if (offset == null) {
        val whole = ToolResult.Success(this)
        try {
            ToolResultCodec.encode(whole)
            return whole
        } catch (_: IllegalArgumentException) {
            // 复用编码器的字符和字节限制，避免自行估算漏算 JSON 转义。
        }
    }
    val page = textPage(
        text = AgentJson.canonical(get("state")),
        offset = offset ?: 0,
        idName = "revision",
        id = get("revision").asLong,
    )
    page.data.addProperty("proposed", get("proposed").asBoolean)
    return page
}

/** 剧情变更的准备、预览与提案提交服务，保持逐字证据和乐观修订约束。 */
class SceneStateService(
    private val mData: AgentLocalDataRepository,
    private val mScenes: SceneStateRepository
) : LocalProposalHandler {
    override val operations = setOf(OPERATION)

    /**
     * 场景读取叠加本次尚未提交的增量，并明确标记预览状态。
     *
     * @param context 本次调用的授权上下文。
     * @return 当前运行可见的剧情状态对象。
     */
    suspend fun scene(context: ToolExecutionContext): JsonObject {
        val state =
            mScenes.forGeneration(context.token.conversation, context.token.replacingMessageId)
        val proposals =
            mData.proposals(context.token.runId).filter { it["operation"].asString == OPERATION }
        var json = state.stateJson
        proposals.forEach { json = SceneStateCodec.apply(json, changes(it)) }
        return jsonObject(
            "revision" to state.revision + proposals.size,
            "state" to AgentJson.parse(json),
            "proposed" to proposals.isNotEmpty()
        )
    }


    /**
     * 将领域变更与实际提交分开，保留用户确认的机会。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 已验证的剧情提案，不在准备阶段修改持久化状态。
     */
    suspend fun planChange(context: ToolExecutionContext, arguments: JsonObject): LocalChangePlan {
        val proposal = arguments.deepCopy().apply {
            addProperty("operation", OPERATION)
            addProperty("proposalId", context.invocationId)
        }
        // 先核验证据，再使用叠加视图检查依赖的修订与路径约束。
        mData.bindEvidence(context, proposal)
        val state = scene(context)
        if (!proposal.has("expectedRevision")) proposal.add("expectedRevision", state["revision"])
        if (state["revision"].asLong != proposal["expectedRevision"].asLong) {
            throw ToolPreparationException(ToolErrorCode.SCENE_REVISION_CONFLICT)
        }
        val edits = try {
            changes(proposal).also { SceneStateCodec.apply(state["state"].toString(), it) }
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
        val result = ToolResult.Success(
            jsonObject(
                "staged" to true, "nextRevision" to state["revision"].asLong + 1,
                "changedDomains" to JsonArray().apply {
                    edits.map { it.path.first() }.distinct().forEach(::add)
                }),
            ToolWriteDisposition.Proposed,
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
        return LocalChangePlan(result, stagedProposal = proposal)
    }

    /**
     * 在回复提交事务中验证提案的来源和写入条件。
     *
     * @param context 本次调用的授权上下文。
     * @param proposal 尚待核验的本地变更提案。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 证据及前序修订均满足时提交成功，否则跳过不受正文支持的提案。
     */
    override suspend fun commit(
        context: ToolExecutionContext,
        proposal: JsonObject,
        finalMessageId: Long
    ): Boolean {
        val expected = proposal["expectedRevision"].asLong
        // 前序提案被拒绝后，不能将依赖它的后续增量强行应用到旧状态。
        if (mScenes.get(context.token.conversation).revision != expected) return false
        mScenes.applyAgentProposal(
            context.token.conversation,
            expected,
            changes(proposal),
            finalMessageId
        )
        return true
    }

    /** 解析类型化路径及 JSON 字面量，再交给领域 Codec 验证半结构化约束。 */
    private fun changes(proposal: JsonObject): List<SceneStateChange> =
        proposal.getAsJsonArray("changes").map { element ->
            val change = element.asJsonObject
            require(!(change.has("value") && change.has("value_json"))) { "Conflicting scene values" }
            SceneStateChange(
                change.getAsJsonArray("path").map { it.asString },
                if (change.has("value")) change["value"].takeUnless { it.isJsonNull } else change["value_json"]?.takeUnless { it.isJsonNull }?.asString?.let {
                    AgentJson.parse(it)
                })
        }


    companion object {
        private const val SCENE_CHANGE_HINT =
            "Check location/time strings, presentCharacters names, relationships, inventory {name, quantity?, owner?, equipped?, notes?}, goals {title, status?, notes?} and nesting limits."
        const val OPERATION = "update_scene_state"
    }
}
