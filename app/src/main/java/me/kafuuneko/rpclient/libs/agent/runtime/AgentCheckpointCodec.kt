package me.kafuuneko.rpclient.libs.agent.runtime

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
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecall

/** 从检查点恢复请求、交换及原始来源，人物、预设与脚本使用仓库的实时值。 */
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
                input.provider.id,
                destination(input.provider),
                input.conversation.key,
                input.characterId,
                input.personaId,
                input.replacingMessageId,
                input.request,
                input.drafts,
                input.worldInfoStateJson,
                input.batchId,
                input.remainingSpeakers,
                input.streaming,
                input.groupSchedule,
                plan.prefixMessageCount,
                plan.omittedItems,
                contracts,
                checkpoint.batches,
                checkpoint.pending,
                checkpoint.pendingStepId,
                checkpoint.pendingInstruction,
                plan.externalCandidates.orEmpty(),
                input.vectorRecall,
                input.worldBookMatches,
                input.worldBookNames,
                plan.search?.takeIf { search -> contracts.any { it.name == search.name } },
                plan.memory,
                imageLayout = input.templates.takeIf { it.imageCaptionEnabled }?.let {
                    ImageCaptionTemplates.layoutValues(it.values)
                },
            )
        ).asJsonObject
    }

    /**
     * 用当前会话和模型配置重建检查点，拒绝不匹配的运行快照。
     *
     * @param value 解密后待校验的检查点对象。
     * @param provider 本轮使用的模型服务配置。
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 可继续执行的运行检查点。
     */
    suspend fun decode(
        value: JsonObject,
        provider: LLMProvider,
        conversation: ConversationRef
    ): AgentRuntimeCheckpoint {
        val saved = mJson.fromJson(value, SavedTurn::class.java)
        require(saved.conversation == conversation.key && saved.providerId == provider.id)
        if (!provider.isEnabled || destination(provider) != saved.destination) throw AgentRuntimeException(
            "provider_changed"
        )
        // 当前人物卡和会话覆盖共用普通聊天的宏构造器，群聊脚本按成员顺序加载。
        val character = requireNotNull(mCharacters.getCharacterById(saved.characterId))
        val persona = mPersonas.get(saved.personaId)
        val group =
            (conversation as? ConversationRef.Group)?.let { requireNotNull(mGroups.getSessionById(it.id)) }
        val members = group?.let { mGroups.getMembers(it.id) }.orEmpty()
        val macros = if (group != null) {
            GroupChatMacros(
                group,
                members,
                persona.withOverrides(group.userName, group.userDescription),
                character
            ).forCharacter()
        } else {
            val chat = requireNotNull(mChats.getSessionById(conversation.id))
            val user = persona.withOverrides(chat.userName, chat.userDescription)
            RegexScriptRuntime.macros(
                user.name,
                character.name,
                user.description,
                character.scenario
            )
        }
        // 没有图片排版快照的旧检查点沿用占位符，不能因用户切换预设而改变工具输出。
        val templates = mPresets.getActiveSnapshot()
        val layout = saved.imageLayout.orEmpty()
        val input = AgentTurnInput(
            conversation,
            saved.characterId,
            saved.personaId,
            provider,
            saved.request,
            saved.drafts,
            templates.copy(
                imageCaptionEnabled = saved.imageLayout != null,
                values = templates.values.mapValues { (type, text) -> layout[type.key] ?: text },
            ),
            mRegex.activeScripts(if (group == null) listOf(character) else members.map { it.character }),
            macros,
            saved.world,
            saved.replacingId,
            character.name,
            members.map { it.character.name }.filterNot { it == character.name },
            group?.trimOtherSpeakers ?: true,
            saved.batchId,
            saved.remaining,
            saved.streaming,
            saved.schedule,
            saved.omissions,
            saved.vectorRecall ?: VectorRecall(),
            saved.worldBookMatches.orEmpty(),
            saved.worldBookNames.orEmpty(),
        ).withEffectiveModel()
        val plan = input.turnPlan(saved.prefixCount).copy(
            toolDigests = saved.contracts.associate { it.id to it.digest },
            externalCandidates = saved.externalCandidates.orEmpty(),
            toolNames = saved.contracts.associate { it.name to it.id },
            search = saved.search,
            memory = saved.memory,
        )
        return AgentRuntimeCheckpoint(
            plan,
            saved.batches,
            saved.pending,
            saved.pendingStep,
            saved.pendingInstruction,
        )
    }

    // 续接内容只能发回同一服务和协议，其他模型参数允许实时修改。
    private fun destination(provider: LLMProvider) =
        AgentJson.digest(provider.protocol.name + "/" + provider.baseUrl)
}
