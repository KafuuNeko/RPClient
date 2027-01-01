package me.kafuuneko.rpclient.libs.agent.runtime

import kotlinx.coroutines.Deferred
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.chat.BuiltGenerationRequest
import me.kafuuneko.rpclient.libs.chat.ChatSummaryGenerator
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.entity.UserPersona

/**
 * 单聊 Agent 的生成入口。
 * - 在回复被接受时取得会话租约，Prompt 准备和提交共用应用作用域。
 * - 普通角色回复、重生成和续写按各自的提示词构建请求，共用工具执行流程。
 */
class ChatAgentRuntime(
    private val mManager: AgentRunManager,
    private val mSummaries: ChatSummaryGenerator,
) {
    /**
     * 使用本次操作的快照启动角色回复。
     * @param sessionId 当前单聊会话。
     * @param mode 普通角色回复、重生成或续写。
     * @param replacingMessageId 原位重试或重生成的目标。
     * @param templates 发送时选定的模板，重试时可重新读取。
     * @param persona 随用户输入固定的人设。
     * @return 已取得会话租约的任务。
     */
    internal suspend fun start(
        sessionId: Long,
        mode: PromptGenerationMode,
        replacingMessageId: Long?,
        templates: PromptTemplateSnapshot?,
        persona: UserPersona?,
        newUserMessageId: Long? = null,
    ): Deferred<BuiltGenerationRequest> {
        val conversation = ConversationRef.Single(sessionId)
        val streaming = AppModel.streamEnabled
        return mManager.startConversation(conversation) {
            // 构建与执行均由同一租约持有，离页只会取消调用方对结果的等待。
            val built = mSummaries.prepareReply(
                newUserMessageId = newUserMessageId,
                sessionId = sessionId,
                generationMode = mode,
                excludedMessageId = replacingMessageId,
                templates = templates,
                persona = persona,
            )
            mManager.runTurn(
                AgentTurnInput(
                    conversation = conversation,
                    characterId = built.characterId,
                    personaId = built.persona.id,
                    provider = built.provider,
                    request = built.request,
                    drafts = built.retainedDrafts,
                    omittedItems = built.inspection.omittedItems,
                    regexExecutions = built.inspection.regexExecutions,
                    regexErrors = built.inspection.regexErrors,
                    vectorRecall = built.inspection.vectorRecall,
                    worldBookMatches = built.inspection.worldBookMatches,
                    worldBookNames = built.inspection.worldBookNames,
                    // 模型级提示词由 Agent 单独注入，基础检查器可能比请求多一条前缀。
                    messageSources = built.inspection.items.takeLast(built.request.messages.size)
                        .map { it.sources },
                    templates = built.templates,
                    scripts = built.regex.scripts,
                    macros = built.regex.macros,
                    worldInfoStateJson = built.worldInfoStateJson,
                    replacingMessageId = replacingMessageId,
                    isContinuation = mode == PromptGenerationMode.Continue,
                    streaming = streaming,
                )
            )
            built
        }
    }

    /**
     * 仅重试已回答问题后的模型正文，沿用同一会话的执行互斥和提交校验。
     * @param sessionId 失败弹窗所属单聊。
     * @param retry 已完成工具交换的恢复快照。
     * @return 已取得会话租约的回复任务。
     */
    internal suspend fun retryAnswer(
        sessionId: Long,
        retry: AgentReplyRetry,
    ): Deferred<AgentTurnInput> {
        val conversation = ConversationRef.Single(sessionId)
        return mManager.startConversation(conversation) {
            mManager.retryReply(conversation, retry).input
        }
    }

    /**
     * 接受当前等待卡的回答，在同一运行中继续生成。
     * @param chatId 提交回答的会话。
     * @param answer 普通问题的答案。
     * @param confirmed 玩家对授权请求的决定。
     * @param invocationId 玩家操作的等待卡身份。
     * @return 已取得会话租约的恢复任务。
     */
    internal suspend fun startResume(
        chatId: Long,
        answer: String,
        confirmed: Boolean,
        invocationId: String,
    ): Deferred<AgentTurnInput> {
        val conversation = ConversationRef.Single(chatId)
        return mManager.startConversation(conversation) {
            mManager.resumeTurn(conversation, answer, confirmed, false, invocationId).input
        }
    }
}
