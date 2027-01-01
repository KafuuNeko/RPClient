package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.tool.exactLongOrNull
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.groupchat.GroupChatMacros
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository

/**
 * Agent 等待与重试的检查点编解码器。
 * - 保留实际发送的消息、来源与已完成的工具交换。
 * - 恢复时核对服务目标并从仓库读取当前人设、预设与脚本。
 */
class AgentCheckpointCodec(
    private val mPresets: PromptPresetRepository,
    private val mRegex: RegexScriptRepository,
    private val mCharacters: CharacterRepository,
    private val mPersonas: UserPersonaRepository,
    private val mGroups: GroupChatRepository,
    private val mChats: ChatRepository,
) {
    private val mJson = GsonBuilder().registerTypeAdapter(
        LLMContentBlock::class.java,
        JsonDeserializer<LLMContentBlock> { json, _, context ->
            val type = if (json.asJsonObject.has("reference")) LLMContentBlock.Image::class.java
            else LLMContentBlock.Text::class.java
            context.deserialize(json, type)
        }
    ).create()

    /**
     * 冻结运行计划和待执行调用的契约，便于恢复时核验。
     *
     * @param checkpoint 等待或恢复时使用的运行快照。
     * @return 绑定执行计划和待处理调用的检查点对象。
     */
    fun encode(checkpoint: AgentRuntimeCheckpoint): JsonObject {
        val plan = checkpoint.plan
        val input = plan.input
        // 同批尚未执行的调用也要绑定原契约，以免等待期间同名工具被替换。
        val contracts =
            checkpoint.pending?.calls.orEmpty().map { it.name }.distinct().mapNotNull { name ->
                plan.toolNames[name]?.let { id ->
                    PendingContract(
                        name,
                        id,
                        plan.toolDigests.getValue(id)
                    )
                }
            }
        return mJson.toJsonTree(
            SavedTurn(
                regexDigest = digest(input.templates.presetId, input.scripts),
                providerId = input.provider.id,
                destination = destination(input.provider),
                conversation = input.conversation.key,
                characterId = input.characterId,
                personaId = input.personaId,
                replacingId = input.replacingMessageId,
                isContinuation = input.isContinuation,
                request = input.request,
                drafts = input.drafts,
                world = input.worldInfoStateJson,
                batchId = input.batchId,
                remaining = input.remainingSpeakers,
                streaming = input.streaming,
                schedule = input.groupSchedule,
                prefixCount = plan.prefixMessageCount,
                omissions = plan.omittedItems,
                contracts = contracts,
                batches = checkpoint.batches,
                pending = checkpoint.pending,
                pendingStep = checkpoint.pendingStepId,
                pendingInstruction = checkpoint.pendingInstruction,
                externalCandidates = plan.externalCandidates.orEmpty(),
                vectorRecall = input.vectorRecall,
                worldBookMatches = input.worldBookMatches,
                worldBookNames = input.worldBookNames,
                search = plan.search?.takeIf { search -> contracts.any { it.name == search.name } },
                memory = plan.memory,
                rollbackRevisionLimit = plan.rollbackRevisionLimit,
                messageSources = input.messageSources,
                regexExecutions = input.regexExecutions,
                regexErrors = input.regexErrors,
                includeThinkInContext = input.templates.includeThinkInContext,
                imageLayout = input.templates.takeIf { it.imageCaptionEnabled }?.let {
                    ImageCaptionTemplates.layoutValues(it.values)
                },
            )
        ).asJsonObject
    }

    /**
     * 读取运行检查点中绑定的服务商主键，避免上层直接按字符串键解析快照。
     *
     * @param value 解密后的检查点载荷。
     * @return 本轮冻结的模型服务商主键。
     * @throws IllegalArgumentException 服务商主键缺失或无法精确还原。
     */
    fun providerId(value: JsonObject): Long =
        requireNotNull(value["providerId"]?.exactLongOrNull()) { "Invalid checkpoint provider ID" }

    /**
     * 等待卡只需要知道当前是否正在重生成，无需为此加载完整会话。
     * @param value 解密后的运行快照。
     * @return 是否指定替换目标，异常目标也不能授权公开回答。
     */
    fun isReplacingMessage(value: JsonObject): Boolean = value.has("replacingId")

    /**
     * 用当前会话和模型配置重建检查点，拒绝不匹配的运行快照。
     *
     * @param value 解密后待校验的检查点对象。
     * @param provider 本轮使用的模型服务配置。
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 可继续执行的运行检查点。
     * @throws IllegalArgumentException 路由主键损坏或不属于当前服务商与会话。
     * @throws AgentRuntimeException 服务目标或脚本配置已改变。
     */
    suspend fun decode(
        value: JsonObject,
        provider: LLMProvider,
        conversation: ConversationRef
    ): AgentRuntimeCheckpoint {
        // 先核验影响路由和公开回答权限的主键，避免反序列化时截断。
        require(providerId(value) == provider.id) { "Checkpoint provider mismatch" }
        if (isReplacingMessage(value)) {
            require(value["replacingId"].exactLongOrNull() != null) { "Invalid replacement message ID" }
        }
        val saved = mJson.fromJson(value, SavedTurn::class.java)
        require(saved.conversation == conversation.key) { "Checkpoint conversation mismatch" }
        if (!provider.isEnabled || destination(provider) != saved.destination) {
            throw AgentRuntimeException("provider_changed")
        }
        // 路由通过校验后才允许访问本地会话数据，并继续已冻结的调用批次。
        return AgentRuntimeCheckpoint(
            plan = restorePlan(saved, provider, conversation),
            batches = saved.batches,
            pending = saved.pending,
            pendingStepId = saved.pendingStep,
            pendingInstruction = saved.pendingInstruction,
        )
    }

    /**
     * 重建发言者宏和脚本上下文，保留等待前实际发送的内容与工具契约。
     * @param saved 已核实归属的运行快照。
     * @param provider 服务目标未改变的当前模型配置。
     * @param conversation 等待续跑的单聊或群聊。
     * @return 已恢复生成输入与工具范围的执行计划。
     * @throws AgentRuntimeException 当前脚本与本轮冻结的规则不一致。
     */
    private suspend fun restorePlan(
        saved: SavedTurn,
        provider: LLMProvider,
        conversation: ConversationRef,
    ): AgentTurnPlan {
        // 当前人物卡和会话覆盖共用普通聊天的宏构造器，群聊只恢复当前发言者的角色组。
        val character =
            requireNotNull(mCharacters.getCharacterById(saved.characterId)) { "Missing character" }
        val persona = mPersonas.get(saved.personaId)
        val group = (conversation as? ConversationRef.Group)?.let {
            requireNotNull(mGroups.getSessionById(it.id)) { "Missing group session" }
        }
        val members = group?.let { mGroups.getMembers(it.id) }.orEmpty()
        // 公开回答沿用群聊公共宏，角色输出仍显式绑定本次发言人。
        val groupMacros = group?.let {
            check(members.any { it.character.id == character.id }) { "Missing group speaker" }
            GroupChatMacros(
                group,
                members,
                persona.withOverrides(group.userName, group.userDescription),
            )
        }
        val macros = groupMacros?.forCharacter(character) ?: run {
            val chat =
                requireNotNull(mChats.getSessionById(conversation.id)) { "Missing chat session" }
            check(chat.characterId == character.id) { "Chat character mismatch" }
            val user = persona.withOverrides(chat.userName, chat.userDescription)
            RegexScriptRuntime.macros(
                user.name,
                character.name,
                user.description,
                character.scenario
            )
        }
        // 图片说明关闭时保留占位符，恢复时不能因用户切换预设而改变工具输出。
        val templates = mPresets.getActiveSnapshot()
        val scripts = if (group == null) mRegex.chat(conversation.id, templates.presetId)
        else mRegex.group(conversation.id, character.id, templates.presetId)
        val currentDigest = digest(templates.presetId, scripts)
        if (saved.regexDigest != currentDigest) throw AgentRuntimeException("regex_changed")
        val layout = saved.imageLayout.orEmpty()
        val input = AgentTurnInput(
            conversation = conversation,
            characterId = saved.characterId,
            personaId = saved.personaId,
            provider = provider,
            request = saved.request,
            // Gson 反序列化跳过 @Transient 字段会留下 JVM null，显式重置避免集合哈希空指针。
            drafts = saved.drafts.map { draft -> draft.copy(captionDependencies = emptySet()) },
            templates = templates.copy(
                // 等待期间可能切换偏好，工具读取历史时仍沿用本轮的思考块设置。
                includeThinkInContext = saved.includeThinkInContext,
                imageCaptionEnabled = saved.imageLayout != null,
                values = templates.values.mapValues { (type, text) -> layout[type.key] ?: text },
            ),
            scripts = scripts,
            macros = macros,
            worldInfoStateJson = saved.world,
            replacingMessageId = saved.replacingId,
            isContinuation = saved.isContinuation,
            speakerName = character.name,
            otherSpeakerNames = members.map { it.character.name }
                .filterNot { it == character.name },
            trimOtherSpeakers = group?.trimOtherSpeakers ?: true,
            batchId = saved.batchId,
            remainingSpeakers = saved.remaining,
            streaming = saved.streaming,
            groupSchedule = saved.schedule,
            omittedItems = saved.omissions,
            vectorRecall = saved.vectorRecall,
            worldBookMatches = saved.worldBookMatches,
            worldBookNames = saved.worldBookNames,
            messageSources = saved.messageSources,
            regexExecutions = saved.regexExecutions,
            regexErrors = saved.regexErrors,
        ).withEffectiveModel()
        return input.turnPlan(saved.prefixCount).copy(
            toolDigests = saved.contracts.associate { it.id to it.digest },
            externalCandidates = saved.externalCandidates,
            toolNames = saved.contracts.associate { it.name to it.id },
            search = saved.search,
            memory = saved.memory,
            rollbackRevisionLimit = saved.rollbackRevisionLimit,
            publicAnswerMacros = groupMacros?.forCharacter(),
        )
    }

    // 外部脚本 ID 可以重复，同时校验本地行、有效来源和规则内容。
    private fun digest(preset: Long, scripts: List<ScopedRegexScript>) =
        AgentJson.digest(mJson.toJson(listOf(preset, scripts.map { it.script.rowId }, scripts)))

    // 续接内容只能发回同一服务和协议，其他模型参数允许实时修改。
    private fun destination(provider: LLMProvider) =
        AgentJson.digest(provider.protocol.name + "/" + provider.baseUrl)
}
