package me.kafuuneko.rpclient.libs.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.media.ImageCaptionCoordinator
import me.kafuuneko.rpclient.libs.media.retainedHistoryIds
import me.kafuuneko.rpclient.libs.memory.MemoryRetriever
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.ChatPromptBuilder
import me.kafuuneko.rpclient.libs.prompt.PromptBuildResult
import me.kafuuneko.rpclient.libs.prompt.model.PromptBuildContext
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.usesCharacterReplyTask
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.worldbook.toWorldBookGenerationType
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatPromptHistoryContext
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecallService
import me.kafuuneko.rpclient.libs.vector.VectorRecallTurn

/**
 * 单聊生成请求的领域入口。
 * - 普通生成、摘要与 Agent 共用历史选择、世界书、图片和正则快照。
 * - 仅依赖持久化配置和调用方传入的快照，页面退出后仍可构建请求。
 */
class ChatReplyPreparer(
    private val mPromptPresets: PromptPresetRepository,
    private val mChatRepository: ChatRepository,
    private val mCharacterRepository: CharacterRepository,
    private val mPersonas: UserPersonaRepository,
    private val mLorebookRepository: LorebookRepository,
    private val mProviderSelectionResolver: LLMProviderSelectionResolver,
    private val mRegexRepository: RegexScriptRepository,
    private val mCaptions: ImageCaptionCoordinator,
    private val mMemoryRetriever: MemoryRetriever,
    private val mVectorRecall: VectorRecallService,
    private val mChatPromptBuilder: ChatPromptBuilder,
) {
    /**
     * 收集单聊 Prompt 所需的完整上下文数据并交给 [ChatPromptBuilder] 构建大模型请求。
     *
     * 特殊边界处理：
     * 如果正在执行重生成（Regenerate），且待替换的消息恰好是当前最新摘要的覆盖边界（coveredMessageId），
     * 则需要回退一版摘要重新取上下文，避免请求中包含由待替换消息所生成的旧摘要内容。
     *
     * @param sessionId 会话 ID
     * @param generationMode 生成模式（Normal, Regenerate, Continue, Impersonate）
     * @param excludedMessageId 需要从 Prompt 历史中排除的消息 ID（如重生成时的待替换消息）
     * @param historyOverride Classic 摘要已经校验的近期图文快照。
     * @param providerOverride 摘要专用模型与回复预留；普通生成时自动解析角色模型。
     * @param summaryInstruction Classic 摘要的末尾任务模板。
     * @param templates 本次操作使用的模板快照。
     * @param userWritingDraft 扮演用户时参考的草稿。
     * @param personaOverride 发送或摘要开始时捕获的有效身份，省略时在构建前读取。
     * @param keepLatestMessage 续写或回复待回答消息时保留末条原文。
     * @param sessionOverride 手动摘要预览使用的表单配置；普通回复读取数据库。
     * @param summaryOverride 回复前候选摘要的临时正文与覆盖边界。
     * @param generationData 回复前试算复用的会话、角色、有效身份与模型快照。
     * @return 构建完成的生成请求数据包装对象
     */
    internal suspend fun prepare(
        sessionId: Long,
        generationMode: PromptGenerationMode = PromptGenerationMode.Normal,
        excludedMessageId: Long? = null,
        templates: PromptTemplateSnapshot? = null,
        userWritingDraft: String? = null,
        historyOverride: ChatPromptHistoryContext? = null,
        providerOverride: LLMProvider? = null,
        summaryInstruction: String? = null,
        personaOverride: UserPersona? = null,
        keepLatestMessage: Boolean = false,
        sessionOverride: ChatSession? = null,
        summaryOverride: SummaryVersion? = null,
        vectorTurn: VectorRecallTurn? = null,
        generationData: ChatGenerationData? = null,
        newUserMessageId: Long? = null,
        onPreparedHistory: ((List<MessageWithImages>) -> Unit)? = null,
    ): BuiltGenerationRequest {
        val promptTemplates = templates ?: mPromptPresets.getActiveSnapshot()
        // 候选摘要和原始请求复用同一份模型与身份，仅摘要和历史窗口随试算变化。
        val (session, persona, character, provider) = generationData ?: loadGenerationData(
            sessionId = sessionId,
            personaOverride = personaOverride,
            providerOverride = providerOverride,
            sessionOverride = sessionOverride,
        )
        val generationHistory = historyOverride ?: mChatRepository.getPromptHistoryContext(
            sessionId = sessionId,
            excludedMessageId = excludedMessageId,
            maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
            keepLatestMessage = keepLatestMessage,
            summaryOverride = summaryOverride,
        )
        // 收集并过滤当前会话已启用的世界书条目与递归扫描设置
        val enabledIds = mChatRepository.getSessionLorebookEntryIds(session).toSet()
        val books = mLorebookRepository.getAllLorebooksWithEntries()
        val lorebookEntries = books.flatMap { it.entries }.filter { it.id in enabledIds }
        val activeLorebookIds = lorebookEntries.map { it.lorebookId }.toSet()
        val activeLorebooks =
            books.map { it.lorebook }.filter { it.id in activeLorebookIds }.associateBy { it.id }
        val recursiveLorebookIds = activeLorebooks.values
            .filter { it.recursiveScanning }
            .map { it.id }
            .toSet()
        // 组装 PromptBuildContext 并调用 Prompt 构建器
        val creatorNotes = mChatRepository.getSessionCreatorNotes(session)
        val regexScripts = mRegexRepository.activeScripts(listOf(character))
        val recallMemory = !session.agentEnabled && session.recallMemoryInNormalChat &&
            generationMode.usesCharacterReplyTask() && summaryInstruction == null && userWritingDraft == null
        val normalMemory = if (recallMemory) recall(
            sessionId,
            character,
            persona,
            promptTemplates,
            generationHistory.messages,
            excludedMessageId
        ) else null

        // 直接投影重生成已经排除旧回复的历史，摘要和草稿永不进入查询。
        val vectorRecall = mVectorRecall.recall(
            books = activeLorebooks,
            turn = vectorTurn.takeIf { summaryInstruction == null && userWritingDraft == null },
            entries = lorebookEntries,
            type = generationMode.toWorldBookGenerationType(),
            includeThinkInContext = promptTemplates.includeThinkInContext,
        ) {
            generationHistory.messages.mapNotNull {
                when (it.source) {
                    ChatMessage.Source.User.name, ChatMessage.Source.Char.name -> it.content
                    else -> null
                }
            }
        }
        // 历史补齐只重新计量请求，不重复召回世界书、记忆或更换预设。
        val prepared = mCaptions.prepare(
            messages = generationHistory.messages,
            provider = provider,
            templates = promptTemplates,
            newUserMessageId = newUserMessageId,
            selected = { result: PromptBuildResult -> result.retainedDrafts.retainedHistoryIds() },
        ) { imageReferences ->
            withContext(Dispatchers.Default) {
                mChatPromptBuilder.buildWithMetadata(
                    preferences = promptTemplates,
                    context = PromptBuildContext(
                        normalMemory = normalMemory,
                        vectorRecall = vectorRecall,
                        userName = persona.name,
                        userDescription = persona.description,
                        character = character,
                        session = session.copy(creatorNotes = creatorNotes),
                        summary = generationHistory.summary,
                        // Builder 的正文输入也由同一图文快照投影，不再持有另一份数据库消息列表。
                        messages = generationHistory.messages.map { it.toPromptMessage(sessionId) },
                        imageCaptions = imageReferences.captions,
                        messageImages = imageReferences.references,
                        unavailableImages = imageReferences.unavailable,
                        currentUserMessage = null,
                        totalMessageCount = generationHistory.totalMessageCount,
                        candidateLorebookEntries = lorebookEntries,
                        candidateLorebooks = activeLorebooks,
                        recursiveScanningLorebookIds = recursiveLorebookIds,
                        provider = provider,
                        maxContextTokens = provider.contextTokens,
                        maxResponseTokens = provider.maxTokens,
                        generationMode = generationMode,
                        userWritingDraft = userWritingDraft,
                        summaryInstruction = summaryInstruction,
                        regexScripts = regexScripts,
                        isReplayingTurn = excludedMessageId != null ||
                            generationMode == PromptGenerationMode.Regenerate,
                    ),
                )
            }
        }
        onPreparedHistory?.invoke(prepared.messages)
        return prepared.result.withReplyContext(
            character,
            persona,
            provider,
            promptTemplates,
            regexScripts
        )
    }

    /**
     * 固定本轮回复的会话、角色、身份和模型配置。
     * @param sessionId 当前会话 ID。
     * @param personaOverride 上游已捕获的身份。
     * @param providerOverride 摘要或调用方指定的模型。
     * @param sessionOverride 已捕获的会话或未保存的手动摘要配置。
     * @return 用于构建请求和候选摘要试算的快照。
     */
    internal suspend fun loadGenerationData(
        sessionId: Long,
        personaOverride: UserPersona? = null,
        providerOverride: LLMProvider? = null,
        sessionOverride: ChatSession? = null,
    ): ChatGenerationData {
        // 在构建请求前统一解析会话身份，后续试算复用同一角色与人设。
        val session = sessionOverride ?: mChatRepository.getSessionById(sessionId)
        ?: error("Chat session does not exist")
        val character = mCharacterRepository.getCharacterById(session.characterId)
            ?: error("Character does not exist")
        return ChatGenerationData(
            session = session,
            persona = personaOverride ?: mPersonas.resolve(session),
            character = character,
            provider = providerOverride ?: mProviderSelectionResolver.requireCharacterProvider(
                character
            ),
        )
    }

    /**
     * 将构建结果与本轮人设、模型及正则环境绑定，后续提交复用同一快照。
     *
     * @param character 本轮发言的角色快照。
     * @param persona 构建请求时解析的实际用户人设。
     * @param provider 本轮使用的模型服务配置。
     * @param templates 本轮选定的提示词模板快照。
     * @param regexScripts 生成前冻结的正则脚本集合。
     */
    private fun PromptBuildResult.withReplyContext(
        character: Character,
        persona: UserPersona,
        provider: LLMProvider,
        templates: PromptTemplateSnapshot,
        regexScripts: List<ScopedRegexScript>,
    ) = BuiltGenerationRequest(
        // 将请求与其来源草稿和正则上下文一起冻结，供工具轮次复用。
        characterId = character.id,
        retainedDrafts = retainedDrafts,
        persona = persona,
        regex = GenerationRegexContext(
            scripts = regexScripts,
            macros = RegexScriptRuntime.macros(
                userName = persona.name,
                characterName = character.name,
                userDescription = persona.description,
                scenario = character.scenario,
            ),
        ),
        templates = templates,
        provider = provider,
        request = request,
        inspection = inspection,
        worldInfoStateJson = worldInfoStateJson,
    )

    /**
     * 使用当前用户触发语句和最近两条消息召回本轮已授权的普通记忆。
     *
     * @param sessionId 当前会话的主键。
     * @param character 本轮发言的角色快照。
     * @param persona 构建请求时解析的实际用户人设。
     * @param templates 本轮选定的提示词模板快照。
     * @param messages 用于确定当前对话主题的历史消息。
     * @param excludedMessageId 重生成时要排除的消息主键。
     */
    private suspend fun recall(
        sessionId: Long,
        character: Character,
        persona: UserPersona,
        templates: PromptTemplateSnapshot,
        messages: List<MessageWithImages>,
        excludedMessageId: Long?,
    ) = mMemoryRetriever.prepare(
        // 将正在替换的楼层传入召回范围，防止旧回复的记忆影响重生成。
        target = MemoryTarget.Chat(sessionId),
        speakerId = character.id,
        personaId = persona.id,
        texts = listOfNotNull(messages.lastOrNull { it.source == ChatMessage.Source.User.name }?.content) +
            messages.takeLast(2).map { it.content },
        templates = templates,
        characterName = character.name,
        userName = persona.name,
        excludedMessageId = excludedMessageId ?: 0,
        maxItems = AppModel.normalMemoryMaxItems,
        maxTokens = AppModel.normalMemoryMaxTokens,
    )

    /** 与附件共用同一条事务快照，以原始消息 ID 保留预算来源及世界书楼层。 */
    private fun MessageWithImages.toPromptMessage(sessionId: Long) = ChatMessage(
        id = key.messageId,
        sessionId = sessionId,
        createTime = createTime,
        source = ChatMessage.Source.valueOf(source),
        content = content,
        coveredMessageId = coveredMessageId,
    )
}
