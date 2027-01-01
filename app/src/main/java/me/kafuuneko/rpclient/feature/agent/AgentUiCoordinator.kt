package me.kafuuneko.rpclient.feature.agent

import androidx.annotation.StringRes
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import kotlinx.coroutines.flow.first
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentDialogState
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneChange
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneConfirmation
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneDomain
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRevisionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRow
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneSection
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneHistoryAction
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.runtime.AgentApplicationScope
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.runtime.MAX_AGENT_ANSWER_LENGTH
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexMessageSource
import me.kafuuneko.rpclient.libs.room.entity.AgentRun
import me.kafuuneko.rpclient.libs.room.entity.EXTERNAL_WRITE_DISPATCHED
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository

private const val SCENE_HISTORY_PAGE_SIZE = 5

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
    private val mApplication: AgentApplicationScope,
    private val mMcp: McpRepository,
    private val mToolConfigurations: ToolConfigRepository,
    catalog: ToolCatalog = BuiltinToolRegistrations.catalog,
    private val mPresenter: AgentTaskPresenter = AgentTaskPresenter(mRuns, mProgress, catalog),
) {
    private val mPrettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    /**
     * 观察独立于日志的运行元数据，界面只订阅低频步骤和成本变化。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    fun observe(conversation: ConversationRef) = mRuns.observe(conversation)

    /**
     * 判断发起新操作前是否需要先处理已有运行。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 当前会话是否仍有运行占用历史，包括等待玩家回答的运行。
     */
    suspend fun hasActiveRun(conversation: ConversationRef): Boolean =
        mApplication.isRunning(conversation) || mRuns.active(conversation) != null

    /** 观察包括群成员切换在内的应用任务状态，等待玩家时执行任务已释放。 */
    internal fun running(conversation: ConversationRef) = mApplication.running(conversation)

    /**
     * 流式预览只更新内存模型，不为每片正文重新读取 Room。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    fun progress(conversation: ConversationRef) = mProgress.observe(conversation)

    /**
     * 只合并当前任务的实时正文与思考摘要，已完成任务不回填重复正文。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param state 当前页面持有的展示状态。
     * @param processor 用于气泡展示阶段的正则处理器。
     * @return 合并当前运行进度后的面板状态。
     */
    fun withProgress(
        conversation: ConversationRef,
        state: AgentUiState,
        processor: RegexMessageProcessor
    ): AgentUiState {
        // 没有实时快照的历史任务沿用已提交内容，避免重绘时清空正文。
        return state.copy(
            running = mApplication.isRunning(conversation),
            tasks = state.tasks.map { task ->
                val progress = mProgress.get(conversation, task.id) ?: return@map task
                task.copy(
                    replacingMessageId = progress.replacingMessageId,
                    liveText = when {
                        !task.active -> ""
                        progress.text.isEmpty() || progress.scripts.isEmpty() -> progress.text
                        !AppModel.streamRegexEnabled -> progress.text
                        else -> processor.applyDisplay(
                            progress.text,
                            RegexMessageSource.Character,
                            progress.scripts,
                            progress.macros,
                            depth = 0
                        )
                    },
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
     * @param runs 观察回调已取得的运行列表，独立刷新时再读取。
     * @param settings 是否一并加载设置页所需的剧情状态。
     * @return 更新后的完整 Agent 状态树。
     */
    suspend fun load(
        conversation: ConversationRef,
        previous: AgentUiState,
        settings: Boolean = previous.settingsLoaded,
        runs: List<AgentRun>? = null,
    ): AgentUiState {
        val enabled = when (conversation) {
            is ConversationRef.Single -> mChats.getSessionById(conversation.id)?.agentEnabled
            is ConversationRef.Group -> mGroups.getSessionById(conversation.id)?.agentEnabled
        } ?: return AgentUiState()
        // 读取运行摘要，并将每个步骤关联到具体工具调用状态。
        val currentRuns = runs ?: mRuns.observe(conversation).first()
        if (!enabled && currentRuns.isEmpty()) return AgentUiState(settingsLoaded = settings)
        val labels = if (currentRuns.isEmpty()) emptyMap() else toolDisplayNames()
        val tasks = mPresenter.tasks(conversation, currentRuns, labels)
        // 仅当存在等待态运行时读取本机挂起问题或确认摘要，并区分记忆提升与外部联网确认。
        val waiting = if (currentRuns.any { it.state == AgentRunState.WaitingForUser }) {
            mManager().waiting(conversation)
        } else {
            null
        }
        val question =
            waiting?.let {
                mPresenter.toQuestionItem(
                    it.runId,
                    it.invocationId,
                    it.result,
                    it.allowPublishToGroup
                )
            }
        val base = previous.copy(
            enabled = enabled,
            settingsLoaded = settings || previous.settingsLoaded,
            tasks = tasks,
            question = question,
            publishAnswer = previous.question == question && question?.allowPublishToGroup == true && previous.publishAnswer,
            answerDraft = previous.answerDraft.takeIf { previous.question == question }.orEmpty(),
        )
        if (!settings || !enabled) return base
        return loadSettings(conversation, base)
    }

    /** 有任务卡时才读取工具配置并组装显示名称。 */
    private suspend fun toolDisplayNames(): Map<String, String> {
        // 读取内置覆写显示名与已配置 HTTP 工具名，用于任务卡。
        val overrideDisplayNames = mToolConfigurations.overrides().mapNotNull { entry ->
            val label = runCatching {
                BuiltinToolOverrideCodec.decode(entry.configJson).displayName
            }.getOrNull()?.takeIf(String::isNotBlank)
            label?.let { entry.toolId to it }
        }.toMap()
        val configuredTools = mToolConfigurations.tools()
        val remote = mMcp.tools(includeDisabled = true)
            .associate { it.definition.toolId to (it.row.name + " · " + it.contract.name) }
        return remote + overrideDisplayNames + configuredTools.associate { tool ->
            "http.${tool.id}" to tool.name
        }
    }

    /** 从同一批修订生成快照和操作状态，避免并发提交时混用两个版本。 */
    private suspend fun loadSettings(
        conversation: ConversationRef,
        base: AgentUiState,
        loadMore: Boolean = false,
    ): AgentUiState {
        val policy = mRuns.policy()
        val revisions = mScenes.revisions(conversation)
        val latest = revisions.lastOrNull()
        val current = latest?.stateJson ?: "{}"
        // 只解析新增的一页，修订改变后丢弃旧差异并重新定位到最新一页。
        val sameRevision = latest?.revision == base.sceneRevision
        val loaded = base.sceneHistory.takeIf { loadMore && sameRevision }.orEmpty()
        val count = if (!loadMore && sameRevision) {
            maxOf(SCENE_HISTORY_PAGE_SIZE, base.sceneHistory.size)
        } else SCENE_HISTORY_PAGE_SIZE
        val indices = revisions.indices.reversed().drop(loaded.size).take(count)
        val history = loaded + indices.map { index ->
            val revision = revisions[index]
            val previousJson = revisions.getOrNull(index - 1)?.stateJson ?: "{}"
            AgentSceneRevisionItem(
                revision = revision.revision,
                changes = sceneDifference(previousJson, revision.stateJson),
                canRestore = revision.stateJson != current,
            )
        }
        // 目标可能已超出保留窗口，不能只依据修订号判断按钮是否可用。
        return base.copy(
            settingsLoaded = true,
            policyName = policy.name,
            policyNameRes = R.string.agent_policy_default.takeIf { policy.id < 0 },
            sceneSections = sceneSections(current),
            sceneFormatted = formatSceneJson(current),
            sceneRevision = latest?.revision ?: 0,
            canUndoScene = mScenes.historyTarget(revisions, SceneHistoryAction.Undo) != null,
            canRedoScene = mScenes.historyTarget(revisions, SceneHistoryAction.Redo) != null,
            sceneHistory = history,
            hasMoreSceneHistory = history.size < revisions.size,
        )
    }

    /**
     * 不涉及持久化的展开、弹窗打开关闭与草稿变更；返回空表示需要执行领域操作。
     *
     * @param state 当前页面持有的展示状态。
     * @param action 用户在任务面板选择的操作。
     * @return 可在本地完成的状态更新，需异步处理时为空。
     */
    fun local(state: AgentUiState, action: AgentUiAction): AgentUiState? {
        // 仅处理纯内存态弹窗切换、草稿编辑与任务折叠，持久化动作交由 update 执行。
        return when (action) {
            AgentUiAction.OpenSceneDialog -> state.copy(
                dialog = AgentDialogState.Scene(),
                errorRes = null
            )

            AgentUiAction.DismissSceneConfirmation -> {
                if (state.dialog !is AgentDialogState.Scene) return state
                state.copy(dialog = AgentDialogState.Scene())
            }

            AgentUiAction.DismissSettingsDialog -> state.copy(
                dialog = AgentDialogState.None,
                errorRes = null
            )

            is AgentUiAction.ToggleTask -> state.copy(
                expandedRunIds = if (action.runId in state.expandedRunIds) {
                    state.expandedRunIds - action.runId
                } else {
                    state.expandedRunIds + action.runId
                },
            )

            is AgentUiAction.ChangePublish -> state.copy(publishAnswer = action.enabled && state.question?.allowPublishToGroup == true)
            is AgentUiAction.ChangeAnswer -> state.copy(
                answerDraft = action.value.take(
                    MAX_AGENT_ANSWER_LENGTH
                )
            )

            else -> null
        }
    }

    /**
     * 保存会话开关、切换剧情修订、关闭错误任务卡或停止 Agent 运行，并刷新面板。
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
            val waitingRunId = state.tasks.firstOrNull { it.waiting && it.messageId == null }?.id
            mManager().stop(conversation)
            val cancelled = dismissCleanCancelledWaiting(
                conversation = conversation,
                state = state,
                runId = waitingRunId,
            )
            load(conversation, cancelled)
        }

        is AgentUiAction.DismissTask -> {
            if (state.tasks.none { it.id == action.runId && it.canDismiss }) {
                state
            } else {
                // 数据库变更尚未传到界面时，用关闭标记阻止旧任务卡再次显示。
                mRuns.dismissOrphanRuns(conversation)
                val dismissed = state.copy(
                    dismissedRunIds = state.dismissedRunIds + action.runId,
                    expandedRunIds = state.expandedRunIds - action.runId,
                )
                load(conversation, dismissed)
            }
        }

        AgentUiAction.LoadMoreSceneHistory -> {
            if (state.dialog is AgentDialogState.Scene && state.hasMoreSceneHistory) {
                loadSettings(conversation, state, loadMore = true)
            } else state
        }

        is AgentUiAction.ChangeScene -> requestSceneChange(conversation, state, action)
        AgentUiAction.ConfirmSceneChange -> {
            val pending = (state.dialog as? AgentDialogState.Scene)?.confirmation
            if (pending == null) state else commitSceneChange(conversation, state, pending)
        }

        is AgentUiAction.ToggleEnabled -> {
            mRuns.setEnabled(conversation, action.enabled)
            if (!action.enabled) stopActive(conversation)
            load(
                conversation,
                state.copy(dialog = AgentDialogState.None, errorRes = null),
                settings = true
            )
        }

        else -> state
    }

    /** 普通撤销与重做直接提交，恢复指定版本或取消等待任务前先展示本次实际差异。 */
    private suspend fun requestSceneChange(
        conversation: ConversationRef,
        state: AgentUiState,
        request: AgentUiAction.ChangeScene,
    ): AgentUiState {
        val dialog = state.dialog as? AgentDialogState.Scene ?: return state
        if (dialog.confirmation != null || request.expectedRevision != state.sceneRevision) return state
        val action = request.action
        val pending = AgentSceneConfirmation(
            action = action,
            expectedRevision = request.expectedRevision,
            waitingInvocationId = state.question?.invocationId,
            changes = emptyList(),
        )
        if (pending.waitingInvocationId == null && action !is SceneHistoryAction.Restore) {
            return commitSceneChange(conversation, state, pending)
        }

        // 对比当前快照和目标快照，历史卡片上的差异基线是另一份修订。
        val history = mScenes.revisions(conversation)
        val target = mScenes.historyTarget(history, action)
        if (target == null || history.last().revision != request.expectedRevision) {
            return refreshScene(conversation, state, committed = false)
        }
        val changes = sceneDifference(history.last().stateJson, target.stateJson)
        return state.copy(
            dialog = AgentDialogState.Scene(confirmation = pending.copy(changes = changes)),
        )
    }

    /** 只在确认时提交，冲突不会提前停止正在生成或等待的任务。 */
    private suspend fun commitSceneChange(
        conversation: ConversationRef,
        state: AgentUiState,
        pending: AgentSceneConfirmation,
    ): AgentUiState {
        val committed = mManager().commitSceneWhenIdle(conversation) {
            mScenes.changeHistory(
                conversation = conversation,
                expectedRevision = pending.expectedRevision,
                action = pending.action,
                confirmedInvocationId = pending.waitingInvocationId,
            )
        }
        return refreshScene(conversation, state, committed)
    }

    /** 更新任务卡和剧情快照，清除已消费或过期的确认。 */
    private suspend fun refreshScene(
        conversation: ConversationRef,
        state: AgentUiState,
        committed: Boolean,
    ): AgentUiState {
        val error = R.string.agent_scene_history_conflict.takeUnless { committed }
        return load(
            conversation = conversation,
            previous = state.copy(dialog = AgentDialogState.Scene(error = error)),
            settings = true,
        )
    }

    /**
     * 停止当前会话的应用任务或挂起等待。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 是否实际停止了活动任务。
     */
    suspend fun stopActive(conversation: ConversationRef): Boolean =
        hasActiveRun(conversation) && mManager().stop(conversation)

    /**
     * 在内存中同步标记最近一次未绑定正文且无工具调用的失败任务为已关闭，避免关闭前台错误弹窗时闪出重复卡片。
     *
     * @param state 当前页面持有的 Agent 展示状态。
     * @return 若最新任务满足收起条件则返回追加关闭标记后的状态，否则返回原状态。
     */
    fun markZeroToolFailureDismissedLocally(state: AgentUiState): AgentUiState {
        val latest = state.tasks.firstOrNull() ?: return state
        val shouldDismiss = latest.messageId == null
            && latest.runState == AgentRunState.Failed
            && latest.toolCalls == 0
        if (!shouldDismiss) return state
        return state.copy(
            dismissedRunIds = state.dismissedRunIds + latest.id,
            expandedRunIds = state.expandedRunIds - latest.id,
        )
    }

    /**
     * 持久化清理已被前台失败弹窗承接且无工具调用的孤儿失败运行，避免用户重进页面后再次看到重复卡片。
     * - 仅当最新运行未绑定正文、处于失败态且没有工具调用时触发。
     * - 同时清理同会话更早的未绑定正文的终态异常运行及其调用记录，避免旧卡重新出现。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    suspend fun dismissHandledZeroToolFailure(conversation: ConversationRef) {
        val latest = mRuns.observe(conversation).first().firstOrNull() ?: return
        val shouldDismiss = latest.messageId == null
            && latest.state == AgentRunState.Failed
            && latest.toolCalls == 0
        if (!shouldDismiss) return
        mRuns.dismissOrphanRuns(conversation)
    }

    /**
     * 用户在等待卡主动取消时，若未产生已提交写入或未知结果的外部调用，则一键清理孤儿运行。
     *
     * @param conversation 当前单聊或群聊身份引用。
     * @param state 取消操作触发时的面板状态。
     * @param runId 取消前处于等待态的运行标识。
     * @return 若已清理则更新内存关闭标记后的状态，否则返回原状态。
     */
    private suspend fun dismissCleanCancelledWaiting(
        conversation: ConversationRef,
        state: AgentUiState,
        runId: String?,
    ): AgentUiState {
        if (runId == null) return state
        val run = mRuns.get(runId) ?: return state
        if (run.messageId != null || run.state != AgentRunState.Cancelled) return state
        // 核对持久化调用记录，存在外部不确定结果或已提交写入时保留卡片供用户确认。
        val invocations = mRuns.invocations(runId)
        val hasImportantSideEffect = invocations.any { invocation ->
            invocation.state == ToolInvocationState.UnknownOutcome
                || invocation.writeDisposition == EXTERNAL_WRITE_DISPATCHED
                || invocation.proposalOutcome == ProposalOutcome.Applied.name
        }
        if (hasImportantSideEffect) return state
        mRuns.dismissOrphanRuns(conversation)
        return state.copy(
            dismissedRunIds = state.dismissedRunIds + runId,
            expandedRunIds = state.expandedRunIds - runId,
        )
    }

    /** 发送新消息可以舍弃等待中的问题，正在执行的任务保持会话独占。 */
    internal suspend fun replaceWaiting(conversation: ConversationRef) {
        if (hasActiveRun(conversation)) mManager().replaceWaiting(conversation)
    }

    /** 将紧凑 JSON 剧情状态格式化为易读多行文本，空对象返回空串以便展示空态。 */
    private fun formatSceneJson(raw: String): String {
        val parsed = runCatching { AgentJson.parse(raw).asJsonObject }.getOrNull() ?: return ""
        if (parsed.size() == 0) return ""
        return mPrettyGson.toJson(parsed)
    }

    /** 固定栏目顺序与条目身份，修订对比可沿用相同的展示结构。 */
    private fun sceneSections(raw: String): List<AgentSceneSection> = runCatching {
        // 剧情展示只读取快照，损坏的快照按空栏目处理。
        val state = AgentJson.parse(raw).asJsonObject
        val domains = listOf(
            SceneDomainSpec("location", R.string.agent_location, AgentSceneDomain.Location),
            SceneDomainSpec("time", R.string.agent_time, AgentSceneDomain.Time),
            SceneDomainSpec(
                key = "presentCharacters",
                titleRes = R.string.agent_present_characters,
                domain = AgentSceneDomain.PresentCharacters,
            ),
            SceneDomainSpec(
                key = "relationships",
                titleRes = R.string.agent_relationships,
                domain = AgentSceneDomain.Relationships,
            ),
            SceneDomainSpec("inventory", R.string.agent_inventory, AgentSceneDomain.Inventory),
            SceneDomainSpec("goals", R.string.agent_goals, AgentSceneDomain.Goals),
            SceneDomainSpec("attributes", R.string.agent_attributes, AgentSceneDomain.Attributes),
            SceneDomainSpec("custom", R.string.agent_custom, AgentSceneDomain.Custom),
        )
        // 地点与时间置顶，物品和目标保留各自的名称、数量或状态，其余领域按键值展开。
        domains.mapNotNull { spec ->
            val value = state[spec.key] ?: return@mapNotNull null
            val rows = runCatching {
                when (spec.domain) {
                    AgentSceneDomain.Location, AgentSceneDomain.Time -> listOf(
                        AgentSceneRow(
                            key = spec.key,
                            title = value.asString,
                        ),
                    ).filter { row -> row.title.isNotBlank() }

                    AgentSceneDomain.PresentCharacters -> value.asJsonArray.map { entry ->
                        AgentSceneRow(
                            key = entry.asString,
                            title = entry.asString,
                        )
                    }

                    AgentSceneDomain.Inventory, AgentSceneDomain.Goals -> value.asJsonObject.entrySet()
                        .map { (id, item) ->
                            val record = item.asJsonObject
                            fun field(name: String) = record[name]?.takeIf { it.isJsonPrimitive }
                            AgentSceneRow(
                                key = id,
                                title = (field("name") ?: field("title"))?.asString ?: id,
                                badge = field("quantity")?.let { quantity -> "×" + quantity.asString }
                                    ?: field("status")?.asString.orEmpty(),
                                notes = field("notes")?.asString.orEmpty(),
                                owner = field("owner")?.asString,
                                equipped = field("equipped")?.asJsonPrimitive?.takeIf { it.isBoolean }?.asBoolean,
                            )
                        }

                    AgentSceneDomain.Relationships,
                    AgentSceneDomain.Attributes,
                    AgentSceneDomain.Custom -> sceneFields(value, emptyList())
                }
            }.getOrElse {
                // 保留此栏原始值供玩家核对，其他栏仍按结构化字段展示。
                listOf(AgentSceneRow(key = spec.key, title = value.toString()))
            }
            rows.takeIf { it.isNotEmpty() }?.let { nonEmptyRows ->
                AgentSceneSection(
                    titleRes = spec.titleRes,
                    rows = nonEmptyRows,
                    domain = spec.domain,
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun sceneFields(value: JsonElement, path: List<String>): List<AgentSceneRow> {
        if (value.isJsonObject) return value.asJsonObject.entrySet()
            .flatMap { (name, child) -> sceneFields(child, path + name) }
        val text =
            if (value.isJsonArray) value.asJsonArray.joinToString(" · ") { it.asString } else value.asString
        return listOf(
            AgentSceneRow(
                key = path.joinToString("/") { segment ->
                    segment.replace("~", "~0").replace("/", "~1")
                },
                title = path.joinToString(" › "),
                badge = text,
            ),
        )
    }

    /** 逐条比较领域记录，避免背包单项变更淹没在整份快照中。 */
    private fun sceneDifference(previous: String, current: String): List<AgentSceneChange> {
        // 以领域语义与条目键作为唯一身份，保证展示与撤销前后差异可精确对应。
        fun rows(raw: String) = sceneSections(raw).flatMap { section ->
            section.rows.map { row ->
                SceneRowIdentity(
                    titleRes = section.titleRes,
                    domain = section.domain,
                    key = row.key,
                ) to row
            }
        }.toMap()

        val before = rows(previous)
        val after = rows(current)
        return (before.keys + after.keys)
            .filter { identity -> before[identity] != after[identity] }
            .map { identity ->
                AgentSceneChange(
                    domain = identity.titleRes,
                    before = before[identity],
                    after = after[identity],
                    domainKind = identity.domain,
                )
            }
    }

    /** 描述单个固定剧情领域的序列化键、展示标题与结构分类。 */
    private data class SceneDomainSpec(
        val key: String,
        @param:StringRes val titleRes: Int,
        val domain: AgentSceneDomain,
    )

    /** 标识同一剧情条目在修订对比中的归属领域与稳定键。 */
    private data class SceneRowIdentity(
        @param:StringRes val titleRes: Int,
        val domain: AgentSceneDomain,
        val key: String,
    )

}
