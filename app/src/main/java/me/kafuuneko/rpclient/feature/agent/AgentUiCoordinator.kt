package me.kafuuneko.rpclient.feature.agent

import com.google.gson.GsonBuilder
import kotlinx.coroutines.flow.first
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRevisionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.ToolConfigRepository

/**
 * 两种聊天页面共用的 Agent 状态映射及设置操作，不持有页面或 Compose 状态。
 * - 本地展开态、回答草稿与设置子弹窗状态均由宿主 UiState 保留。
 * - 流式正文预览仅供给活动气泡正文，已完成任务只保留步骤、工具调用与思考摘要，避免重复展示正文。
 * - 会话开关先保存并撤权，再停止活动任务，旧表单不会恢复运行资格。
 */
class AgentUiCoordinator(
    private val mRuns: AgentRunRepository,
    private val mManager: () -> AgentRunManager,
    private val mChats: ChatRepository,
    private val mGroups: GroupChatRepository,
    private val mScenes: SceneStateRepository,
    private val mProgress: AgentProgressStore,
    private val mToolConfigurations: ToolConfigRepository? = null,
    catalog: ToolCatalog = BuiltinToolRegistrations.catalog,
    private val mPresenter: AgentTaskPresenter = AgentTaskPresenter(mRuns, mProgress, catalog),
) {
    private val mPrettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    /** 返回群聊批次成本约束供外层调度使用。 */
    suspend fun policy() = mRuns.policy()

    /** 观察独立于日志的运行元数据，界面只订阅低频步骤和成本变化。 */
    fun observe(conversation: ConversationRef) = mRuns.observe(conversation)

    /** 流式预览只更新内存模型，不为每片正文重新读取 Room。 */
    fun progress(conversation: ConversationRef) = mProgress.observe(conversation)

    /** 只合并当前任务的实时正文与思考摘要，已完成任务不回填重复正文。 */
    fun withProgress(conversation: ConversationRef, state: AgentUiState): AgentUiState {
        return state.copy(
            tasks = state.tasks.map { task ->
                val progress = mProgress.get(conversation, task.id) ?: return@map task
                task.copy(
                    liveText = if (task.active) progress.text else "",
                    reasoning = progress.reasoning,
                )
            },
        )
    }

    /**
     * 从会话开关、步骤和工具调用摘要构建面板，保留页面展开态及尚未提交的输入草稿。
     *
     * @param conversation 当前单聊或群聊身份引用。
     * @param previous 页面已持有的 Agent 状态快照。
     * @param settings 是否一并加载设置页所需的剧情状态。
     * @return 更新后的完整 Agent 状态树。
     */
    suspend fun load(
        conversation: ConversationRef,
        previous: AgentUiState,
        settings: Boolean = previous.settingsLoaded,
    ): AgentUiState {
        val enabled = when (conversation) {
            is ConversationRef.Single -> mChats.getSessionById(conversation.id)?.agentEnabled
            is ConversationRef.Group -> mGroups.getSessionById(conversation.id)?.agentEnabled
        } ?: return AgentUiState()
        // 读取内置覆写显示名与已配置 HTTP 工具名，用于任务卡。
        val overrideDisplayNames = mToolConfigurations?.overrides().orEmpty().mapNotNull { entry ->
            val label = runCatching {
                ToolConfigCodec.parse(entry.configJson)["displayName"]?.asString
            }.getOrNull()?.takeIf(String::isNotBlank)
            label?.let { entry.toolId to it }
        }.toMap()
        val configuredTools = mToolConfigurations?.tools().orEmpty()
        val customToolLabels = overrideDisplayNames + configuredTools.associate { tool ->
            "http.${tool.id}" to tool.name
        }
        // 读取运行摘要，并将每个步骤关联到具体工具调用状态。
        val runs = mRuns.observe(conversation).first()
        val tasks = mPresenter.tasks(conversation, runs, customToolLabels)
        // 仅当存在等待态运行时读取本机挂起问题或确认摘要，并区分记忆提升与外部联网确认。
        val waiting = if (runs.any { it.state == AgentRunState.WaitingForUser }) {
            mManager().waiting(conversation)
        } else {
            null
        }
        val activeRunId = runs.firstOrNull { !it.state.isTerminal }?.id
        val question = waiting?.takeIf { activeRunId != null }?.let { result ->
            mPresenter.toQuestionItem(requireNotNull(activeRunId), result)
        }
        val base = previous.copy(
            enabled = enabled,
            tasks = tasks,
            question = question,
        )
        if (!settings) return base
        return loadSettings(conversation, base)
    }

    /** @return 附带当前剧情快照及最近修订的设置状态。 */
    private suspend fun loadSettings(
        conversation: ConversationRef,
        base: AgentUiState
    ): AgentUiState {
        // 每项差异以同一会话的前一份完整快照为基线。
        val scene = mScenes.get(conversation)
        val revisions = mScenes.revisions(conversation)
        val history = revisions.takeLast(5).map { revision ->
            val previousJson =
                revisions.lastOrNull { it.revision < revision.revision }?.stateJson ?: "{}"
            AgentSceneRevisionItem(
                revision = revision.revision,
                difference = sceneDifference(previousJson, revision.stateJson),
            )
        }.reversed()
        return base.copy(
            settingsLoaded = true,
            sceneFormatted = formatSceneJson(scene.stateJson),
            sceneRevision = scene.revision,
            canUndoScene = scene.revision > 0,
            sceneHistory = history,
        )
    }

    /** 不涉及持久化的展开、弹窗打开关闭与草稿变更；返回空表示需要执行领域操作。 */
    fun local(state: AgentUiState, action: AgentUiAction): AgentUiState? {
        // 仅处理纯内存态弹窗切换、草稿编辑与任务折叠，持久化动作交由 update 执行。
        return when (action) {
            AgentUiAction.OpenSceneDialog -> state.copy(showScene = true, errorRes = null)
            AgentUiAction.DismissSettingsDialog -> state.copy(showScene = false, errorRes = null)

            is AgentUiAction.ToggleTask -> state.copy(
                expandedRunIds = if (action.runId in state.expandedRunIds) {
                    state.expandedRunIds - action.runId
                } else {
                    state.expandedRunIds + action.runId
                },
            )

            is AgentUiAction.ChangeAnswer -> state.copy(answerDraft = action.value.take(4000))

            else -> null
        }
    }

    /**
     * 保存会话开关、撤销剧情修订或停止 Agent 运行，并刷新面板。
     *
     * @param conversation 当前会话引用。
     * @param state 触发操作时的 Agent 状态。
     * @param action 待执行的持久化或运行控制动作。
     * @return 更新后的 Agent 状态。
     */
    suspend fun update(
        conversation: ConversationRef,
        state: AgentUiState,
        action: AgentUiAction,
    ): AgentUiState = when (action) {
        AgentUiAction.Cancel -> {
            mManager().stop(conversation)
            load(conversation, state)
        }

        AgentUiAction.UndoScene -> undoScene(conversation, state)
        is AgentUiAction.ToggleEnabled -> {
            mRuns.setEnabled(conversation, action.enabled)
            mManager().stop(conversation)
            load(conversation, state.copy(showScene = false, errorRes = null), settings = true)
        }

        else -> state
    }

    /** 将当前会话恢复到上一份剧情快照，保留撤销对应的新修订。 */
    private suspend fun undoScene(
        conversation: ConversationRef,
        state: AgentUiState
    ): AgentUiState {
        // 先中止当前会话的活动运行，避免撤销期间并发写入冲突。
        mManager().stop(conversation)
        val revisions = mScenes.revisions(conversation)
        val current = mScenes.get(conversation)
        if (revisions.isEmpty()) return state
        // 计算回退到上一修订所需的键级差异，并以当前修订号执行乐观更新。
        val next = AgentJson.parse(
            revisions.getOrNull(revisions.lastIndex - 1)?.stateJson ?: "{}",
        ).asJsonObject
        val old = AgentJson.parse(current.stateJson).asJsonObject
        val changes = (old.keySet() + next.keySet()).map { key ->
            SceneStateChange(listOf(key), next[key])
        }
        mScenes.update(
            conversation = conversation,
            expectedRevision = current.revision,
            changes = changes,
            effectiveAfterMessageId = revisions.last().effectiveAfterMessageId,
        )
        return load(conversation, state, settings = true)
    }

    /** 新输入只取消确实存在的 Agent 占有者，普通路径无需初始化工具运行器。 */
    suspend fun stopActive(conversation: ConversationRef) {
        if (mRuns.active(conversation) != null) mManager().stop(conversation)
    }

    /** 页面离开时保留等待任务，普通页面无需创建运行器。 */
    suspend fun leaveActive(conversation: ConversationRef) {
        if (mRuns.active(conversation) != null) mManager().leave(conversation)
    }

    /** 将紧凑 JSON 剧情状态格式化为易读多行文本，空对象返回空串以便展示空态。 */
    private fun formatSceneJson(raw: String): String {
        val parsed = runCatching { AgentJson.parse(raw).asJsonObject }.getOrNull() ?: return ""
        if (parsed.size() == 0) return ""
        return mPrettyGson.toJson(parsed)
    }

    /** 快照按核心域显示前后差异，保留自定义键及 JSON 值的实际类型。 */
    private fun sceneDifference(previous: String, current: String): String {
        val before = AgentJson.parse(previous).asJsonObject
        val after = AgentJson.parse(current).asJsonObject
        return (before.keySet() + after.keySet())
            .filter { before[it] != after[it] }
            .joinToString("\n") { key ->
                "$key: ${before[key] ?: "∅"} → ${after[key] ?: "∅"}"
            }
    }

}
