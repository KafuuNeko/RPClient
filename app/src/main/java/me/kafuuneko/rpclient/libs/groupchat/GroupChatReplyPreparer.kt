package me.kafuuneko.rpclient.libs.groupchat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.media.ImageCaptionCoordinator
import me.kafuuneko.rpclient.libs.media.retainedHistoryIds
import me.kafuuneko.rpclient.libs.memory.MemoryRetriever
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.repository.GroupChatData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecallService
import me.kafuuneko.rpclient.libs.vector.VectorRecallTurn

/**
 * 群聊角色回复和代写共用的请求准备器。
 * - 从提交后的历史构建当前发言，确保后一位发言者读取上一位角色的完整输出。
 * - 同一份请求携带模型配置、世界书快照与正则环境，可脱离页面交给 Agent 执行。
 */
class GroupChatReplyPreparer(
    private val mGroupChatRepository: GroupChatRepository,
    private val mProviderSelectionResolver: LLMProviderSelectionResolver,
    private val mImageCapabilities: ImageInputCapabilityResolver,
    private val mLorebookRepository: LorebookRepository,
    private val mRegexRepository: RegexScriptRepository,
    private val mCaptions: ImageCaptionCoordinator,
    private val mMemoryRetriever: MemoryRetriever,
    private val mVectorRecall: VectorRecallService,
    private val mPromptBuilder: GroupChatPromptBuilder,
) {
    /** 批次开始前核对受保护的触发图片，普通历史图片仍使用各成员实际发送的投影。 */
    internal suspend fun requireImages(
        sessionId: Long,
        speakers: List<GroupChatMemberData>,
        triggerUserMessageId: Long?,
    ) {
        if (AppModel.imageCaptionEnabled) return
        val id = triggerUserMessageId ?: return
        val message = mGroupChatRepository.getMessageById(id)
        if (message?.sessionId != sessionId) throw ImageRequestException(ImageRequestFailure.Missing)
        val attachments = mGroupChatRepository.getMessagesWithImages(listOf(id))
        if (attachments.none { it.images.isNotEmpty() }) return
        for (speaker in speakers) {
            val provider = mProviderSelectionResolver.requireCharacterProvider(speaker.character)
            mImageCapabilities.requireImages(provider.toConfig())
        }
    }

    /**
     * 在同一份历史和预设上构建群聊请求，角色回复及用户代写共用预算、世界书和图片处理。
     * @param contextMember 选取提供角色卡及模型配置的成员，和最终消息作者相互独立。
     * @param userWritingDraft 仅输入框模式携带未发送原文。
     * @param providerOverride 对同一成员试算候选摘要时复用的回复模型。
     * @param summaryOverride 回复前候选摘要的临时正文与覆盖边界。
     */
    internal suspend fun prepare(
        sessionId: Long,
        templates: PromptTemplateSnapshot,
        generationMode: GroupChatGenerationMode,
        persona: UserPersona? = null,
        triggerUserMessageId: Long? = null,
        replacingReply: GroupChatMessage? = null,
        userWritingDraft: String? = null,
        publishedMessageIds: List<Long> = emptyList(),
        providerOverride: LLMProvider? = null,
        summaryOverride: SummaryVersion? = null,
        vectorTurn: VectorRecallTurn? = null,
        contextMember: (List<GroupChatMemberData>) -> GroupChatMemberData,
    ): PreparedGroupRequest = withContext(Dispatchers.IO) {
        // 普通接话和续写依赖末条原始图文，即使没有新的触发消息。
        val isReplyWithoutNewMessage = generationMode == GroupChatGenerationMode.Normal &&
            triggerUserMessageId == null
        val needsLatestMessage = generationMode == GroupChatGenerationMode.Continue ||
            isReplyWithoutNewMessage
        // 加载群聊快照、模型提供商与世界书上下文
        val promptData = mGroupChatRepository.getGroupChatPromptData(
            batchPersona = persona,
            replacingReply = replacingReply,
            sessionId = sessionId,
            maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
            protectedUserMessageId = triggerUserMessageId,
            publishedMessageIds = publishedMessageIds,
            keepLatestMessage = needsLatestMessage,
            summaryOverride = summaryOverride,
        ) ?: error("Group chat no longer exists")
        val data = promptData.data
        val speaker = contextMember(data.members)
        val provider = providerOverride ?: mProviderSelectionResolver.requireCharacterProvider(
            speaker.character
        )
        val lorebookContext = loadLorebookContext(data, speaker)
        val scripts = mRegexRepository.activeScripts(data.members.map { it.character })
        val normalMemory =
            if (!data.session.agentEnabled && data.session.recallMemoryInNormalChat &&
                generationMode in setOf(
                    GroupChatGenerationMode.Normal,
                    GroupChatGenerationMode.Regenerate
                ) && userWritingDraft == null
            ) {
                mMemoryRetriever.prepare(
                    target = MemoryTarget.Group(sessionId),
                    speakerId = speaker.character.id,
                    personaId = data.persona.id,
                    texts = listOfNotNull(data.messages.lastOrNull { it.source == GroupChatMessage.Source.User }?.content) + data.messages.takeLast(
                        2
                    ).map { it.content },
                    templates = templates,
                    characterName = speaker.character.name,
                    userName = data.persona.name,
                    groupNames = data.members.map { it.character.name },
                    excludedMessageId = replacingReply?.id ?: 0,
                    maxItems = AppModel.normalMemoryMaxItems,
                    maxTokens = AppModel.normalMemoryMaxTokens,
                )
            } else null

        // 每位发言者独立使用已提交的群聊快照和自身可见的世界书范围。
        val vectorRecall = mVectorRecall.recall(
            books = lorebookContext.lorebooks,
            turn = vectorTurn.takeIf { userWritingDraft == null },
            entries = lorebookContext.entries,
            type = generationMode.worldBookType(),
            includeThinkInContext = templates.includeThinkInContext,
        ) {
            data.messages.mapNotNull {
                when (it.source) {
                    GroupChatMessage.Source.User, GroupChatMessage.Source.Character -> it.content
                    else -> null
                }
            }
        }
        // 构建多角色群聊 Prompt 请求
        // 历史补齐只重新计量请求，不重复召回世界书、记忆或更换预设。
        val prepared = mCaptions.prepare(
            messages = promptData.messageImages,
            provider = provider,
            templates = templates,
            newUserMessageId = triggerUserMessageId,
            selected = { result: GroupChatPromptBuildResult -> result.retainedDrafts.retainedHistoryIds() },
        ) { imageReferences ->
            withContext(Dispatchers.Default) {
                mPromptBuilder.buildWithMetadata(
                    preferences = templates,
                    context = GroupChatPromptContext(
                        normalMemory = normalMemory,
                        vectorRecall = vectorRecall,
                        persona = data.persona,
                        session = data.session,
                        members = data.members,
                        speaker = speaker.character,
                        messages = data.messages,
                        imageCaptions = imageReferences.captions,
                        messageImages = imageReferences.references,
                        unavailableImages = imageReferences.unavailable,
                        protectedUserMessageId = triggerUserMessageId,
                        publishedMessageIds = publishedMessageIds,
                        totalMessageCount = promptData.totalMessageCount,
                        summary = data.summary?.content.orEmpty(),
                        candidateLorebookEntries = lorebookContext.entries,
                        candidateLorebooks = lorebookContext.lorebooks,
                        recursiveScanningLorebookIds = lorebookContext.recursiveLorebookIds,
                        provider = provider,
                        generationMode = generationMode,
                        regexScripts = scripts,
                        userWritingDraft = userWritingDraft,
                        isReplayingTurn = replacingReply != null ||
                            generationMode == GroupChatGenerationMode.Regenerate,
                    ),
                )
            }
        }
        val buildResult = prepared.result
        PreparedGroupRequest(
            data,
            provider,
            scripts,
            buildResult,
            macros = data.macroContext(speaker.character).forCharacter()
        )
    }

    /**
     * 聚合群聊本轮生成所需的世界书上下文。
     *
     * 规则策略：
     * - 提取当前群聊会话中手动勾选启用的条目 ID；
     * - 依据角色卡模式（Join 合并卡模式提取所有未静音角色的世界书，Single 模式仅提取当前发言者的世界书）；
     * - 收集所有相关世界书及其条目，并计算支持递归扫描的世界书 ID 集合。
     *
     * @param data 群聊聚合数据快照
     * @param speaker 当前发言角色
     * @return 组装完成的世界书上下文 [GroupLorebookContext]
     */
    internal suspend fun loadLorebookContext(
        data: GroupChatData,
        speaker: GroupChatMemberData,
    ): GroupLorebookContext {
        // 提取会话勾选的条目 ID
        val selectedEntryIds = mGroupChatRepository
            .getSessionLorebookEntryIds(data.session)
            .toSet()
        // 根据角色卡模式确定参与世界书匹配的成员集合
        val cardMembers = data.session.cardMembers(data.members, speaker.character)
        val characterLorebookIds = cardMembers
            .map { it.character.characterLorebookId }
            .filter { it > 0L }
            .toSet()
        // 批量读取全部世界书及条目，再过滤当前会话需要的资源。
        val lorebooksWithEntries = mLorebookRepository.getAllLorebooksWithEntries()
        val lorebooks = lorebooksWithEntries.map { it.lorebook }
        val allEntries = lorebooksWithEntries.flatMap { it.entries }
        val entries = allEntries.filter { entry ->
            entry.id in selectedEntryIds || entry.lorebookId in characterLorebookIds
        }
        val activeLorebookIds = entries.map { it.lorebookId }.toSet()
        val activeLorebooks = lorebooks
            .filter { it.id in activeLorebookIds }
            .associateBy { it.id }
        // 组装返回上下文
        return GroupLorebookContext(
            entries = entries,
            lorebooks = activeLorebooks,
            recursiveLorebookIds = activeLorebooks.values
                .filter { it.recursiveScanning }
                .map { it.id }
                .toSet(),
        )
    }

}
