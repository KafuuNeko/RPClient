package me.kafuuneko.rpclient.feature.agent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentPromotionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentQuestionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentQuestionKind
import me.kafuuneko.rpclient.feature.agent.model.AgentStepItem
import me.kafuuneko.rpclient.feature.agent.model.AgentStepKind
import me.kafuuneko.rpclient.feature.agent.model.AgentStepStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentTaskItem
import me.kafuuneko.rpclient.feature.agent.model.AgentToolCallItem
import me.kafuuneko.rpclient.feature.agent.model.AgentToolCallStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.agent.model.selectPendingAgentTasks
import me.kafuuneko.rpclient.feature.agent.model.AgentWriteDisposition
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.LocalPageBubbleOpacity
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.PageSurface
import me.kafuuneko.rpclient.ui.widgets.PageSwitch
import me.kafuuneko.rpclient.ui.widgets.SettingsSection
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors

/**
 * 会话独立 Agent 设置分区，沿用单聊/群聊设置页的毛玻璃控件与弹窗交互体系。
 * - 关闭时仅展示紧凑的主开关行，不占据首屏高频操作区。
 * - 开启后可查看和撤销本会话的剧情状态。
 *
 * @param state 当前会话的 Agent 状态树。
 * @param emit 宿主页面的 Agent 意图发送回调。
 */
@Composable
fun AgentSettingsPanel(state: AgentUiState, emit: (AgentUiAction) -> Unit) {
    // Agent 关闭时保留设置入口，剧情操作只在启用后展开。
    SettingsSection(title = stringResource(R.string.agent_title)) {
        AgentSettingsSwitchRow(
            title = stringResource(R.string.agent_enable),
            checked = state.enabled,
            onCheckedChange = { enabled -> emit(AgentUiAction.ToggleEnabled(enabled)) },
        )

        AnimatedVisibility(
            visible = state.enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                )
                AgentSettingsEntryRow(
                    icon = Icons.Rounded.Settings,
                    title = state.policyNameRes?.let { stringResource(it) }
                        ?: state.policyName.ifBlank { stringResource(R.string.agent_policy_default) },
                    value = stringResource(R.string.agent_policy_global),
                    onClick = { emit(AgentUiAction.ManagePolicy) },
                )
                AgentSettingsEntryRow(
                    icon = Icons.Rounded.AutoStories,
                    title = stringResource(R.string.agent_scene_title),
                    value = stringResource(R.string.agent_scene_revision, state.sceneRevision),
                    onClick = { emit(AgentUiAction.OpenSceneDialog) },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.agent_model_capability_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
        }

        state.errorRes?.let { errorRes ->
            Text(
                text = stringResource(errorRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * 在输入栏上方展示待处理和最近一次未绑定消息的异常终态任务。
 * - 生成中的正文与已绑定消息的任务由对应聊天气泡承载。
 *
 * @param state 当前页面持有的展示状态。
 * @param suppressFailedCard 生成中或前台失败弹窗展示期间抑制重复的失败卡片。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
fun AgentPendingTasks(
    state: AgentUiState,
    suppressFailedCard: Boolean = false,
    emit: (AgentUiAction) -> Unit,
) {
    // 同一轮可能有多个待处理调用，面板保留各自的任务身份。
    val tasks = selectPendingAgentTasks(
        state = state,
        suppressFailedCard = suppressFailedCard,
    )
    if (tasks.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tasks.forEach { task ->
            AgentTaskCard(
                task = task,
                state = state,
                emit = emit,
                embeddedInBubble = false,
            )
        }
    }
}

/**
 * 共用气泡内的任务过程卡，展开选择由运行 ID 在页面 UiState 中持有。
 *
 * @param messageId 对应的消息主键。
 * @param state 当前页面持有的展示状态。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
fun AgentMessageTasks(messageId: Long, state: AgentUiState, emit: (AgentUiAction) -> Unit) {
    state.tasksByMessage[messageId].orEmpty().forEach { task ->
        AgentTaskCard(
            task = task,
            state = state,
            emit = emit,
            embeddedInBubble = true,
        )
    }
}

/**
 * 渲染可折叠的 Agent 任务过程卡，视觉样式与消息内思考块保持一致。
 * - 嵌入气泡时继承气泡半透明底色，避免不透明深色块破坏毛玻璃层次。
 * - 仅展示步骤、工具调用状态、用量与思考摘要，不重复拼接最终正文。
 * - 仅在等待用户输入或确认时展示操作区与取消入口，运行中的停止统一由输入栏停止按钮控制。
 *
 * @param task 当前任务摘要。
 * @param state 页面持有的 Agent 状态树。
 * @param emit Agent 交互动作分发回调。
 * @param embeddedInBubble 是否嵌入在消息气泡内部。
 */
@Composable
fun AgentTaskCard(
    task: AgentTaskItem,
    state: AgentUiState,
    embeddedInBubble: Boolean = true,
    emit: (AgentUiAction) -> Unit,
) {
    val expanded = task.id in state.expandedRunIds
    val question = state.question?.takeIf { it.runId == task.id }
    val bubbleOpacity = LocalPageBubbleOpacity.current
    val cardContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AgentTaskCardHeader(
                task = task,
                expanded = expanded,
                onToggle = { emit(AgentUiAction.ToggleTask(task.id)) },
                onDismiss = if (!embeddedInBubble && task.canDismiss) {
                    { emit(AgentUiAction.DismissTask(task.id)) }
                } else {
                    null
                },
            )
            task.reasonRes?.let { reasonRes ->
                Text(
                    text = stringResource(reasonRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                AgentTaskExpandedDetails(task = task)
            }
            // 等待态快捷交互始终可见，用户无需展开步骤列表即可回答或确认。
            if (question != null) {
                AgentQuestionSection(
                    question = question,
                    answerDraft = state.answerDraft,
                    publish = state.publishAnswer,
                    emit = emit,
                )
            } else if (task.waiting) {
                PageOutlinedButton(
                    onClick = { emit(AgentUiAction.Cancel) },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.agent_clear_waiting))
                }
            }
        }
    }

    AgentTaskSurface(task.active, embeddedInBubble, bubbleOpacity, cardContent)
}

/** 任务内嵌与独立摆放时使用相同内容，共用页面透明度。 */
@Composable
private fun AgentTaskSurface(
    active: Boolean,
    embeddedInBubble: Boolean,
    bubbleOpacity: Float,
    content: @Composable () -> Unit,
) {
    // 消息内任务继承气泡的底色，独立展示时增加边框区分于正常消息。
    if (embeddedInBubble) {
        val surfaceAlpha = (if (active) 0.50f else 0.36f) * bubbleOpacity
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = surfaceAlpha),
            content = content,
        )
    } else {
        PageSurface(
            kind = PageSurfaceKind.Bubble,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f * bubbleOpacity),
            border = BorderStroke(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.primary.copy(
                    alpha = 0.35f * bubbleOpacity.coerceAtLeast(
                        0.3f
                    )
                ),
            ),
            content = content,
        )
    }
}

/** 渲染单行折叠头，实时反映当前活跃工具或已完成调用数，可关闭卡片在右侧提供紧凑关闭入口。 */
@Composable
private fun AgentTaskCardHeader(
    task: AgentTaskItem,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    // 先确定当前运行状态及摘要，折叠卡仍需传达等待或失败。
    val summary = agentTaskHeaderSummary(task)
    val isRunning = task.active && !task.waiting
    val titleColor = when {
        isRunning || task.waiting -> MaterialTheme.colorScheme.primary
        task.runState == AgentRunState.Failed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                isRunning -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )

                task.waiting -> Icon(
                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )

                task.runState == AgentRunState.Completed -> Icon(
                    imageVector = if (task.toolCalls > 0) Icons.Rounded.Build else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.size(15.dp),
                )

                else -> Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (task.runState == AgentRunState.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = summary,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(if (expanded) R.string.agent_collapse else R.string.agent_expand),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        // 关闭按钮独立于折叠点击区域，避免折叠态单行卡片增加额外底栏高度和描边视觉负担。
        if (onDismiss != null) {
            val closeLabel = stringResource(R.string.close)
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = closeLabel,
                        onClick = onDismiss,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = closeLabel,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 计算单行折叠摘要：优先展示当前正在执行的工具名称或已完成工具次数。 */
@Composable
private fun agentTaskHeaderSummary(task: AgentTaskItem): String {
    if (task.runState == AgentRunState.Completed) task.steps.flatMap { it.toolCalls }
        .lastOrNull { it.isDiceRoll }?.summary?.let { return it }
    // 活动任务优先报告正在执行的工具，再回退到当前运行阶段。
    if (task.active && !task.waiting) {
        val runningTool = task.steps
            .lastOrNull { it.kind == AgentStepKind.Tools }
            ?.toolCalls
            ?.lastOrNull { it.status == AgentToolCallStatus.Running }
            ?: task.steps.lastOrNull { it.kind == AgentStepKind.Tools && !it.completed }?.toolCalls?.lastOrNull()
        if (runningTool != null) {
            return stringResource(
                R.string.agent_task_running_tool,
                runningTool.label ?: stringResource(runningTool.labelRes),
            )
        }
        if (task.steps.lastOrNull()
                ?.let { it.kind == AgentStepKind.Compaction && !it.completed } == true
        ) {
            return stringResource(R.string.agent_step_compaction)
        }
        return stringResource(
            R.string.agent_task_status,
            stringResource(task.statusRes),
            task.steps.size.coerceAtLeast(1),
        )
    }
    if (task.runState == AgentRunState.Completed) {
        return if (task.toolCalls > 0) {
            pluralStringResource(
                R.plurals.agent_task_completed_tools,
                task.toolCalls,
                task.toolCalls
            )
        } else {
            val requests = task.modelRequests.coerceAtLeast(1)
            pluralStringResource(R.plurals.agent_task_completed_no_tools, requests, requests)
        }
    }
    return stringResource(
        R.string.agent_task_status,
        stringResource(task.statusRes),
        task.steps.size,
    )
}

/** 渲染展开后的用量统计、结构化步骤与工具明细，以及独立的思考过程摘要。 */
@Composable
private fun AgentTaskExpandedDetails(task: AgentTaskItem) {
    // 展开后先提供本次生成的用量，再按执行顺序展示过程。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                R.string.agent_usage,
                task.modelRequests,
                task.toolCalls,
                task.tokens,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
        )
        if (task.steps.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                task.steps.forEach { step ->
                    AgentStepTimelineRows(step = step)
                }
            }
        }
        if (task.reasoning.isNotBlank()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            AgentTaskReasoningSection(
                runId = task.id,
                reasoning = task.reasoning,
                streaming = task.active && !task.waiting,
            )
        }
    }
}

/**
 * 渲染限高独立滚动的思考区，避免流式思考持续撑高外层气泡并引发列表抖动。
 * - 活跃流式阶段锁定固定视口高度，保持步骤时间线与消息位置稳定。
 * - 用户未手动上滑离开底部时在容器内跟随最新内容，手动上滑后暂停跟随以便稳定阅读。
 *
 * @param runId 所属运行的唯一标识，用于隔离不同任务的滚动状态。
 * @param reasoning 当前任务累计的可展示思考文本。
 * @param streaming 当前运行是否正处于活跃生成阶段（非等待、非终态）。
 */
@Composable
private fun AgentTaskReasoningSection(
    runId: String,
    reasoning: String,
    streaming: Boolean,
) {
    val bubbleOpacity = LocalPageBubbleOpacity.current
    val scrollState = remember(runId) { ScrollState(initial = 0) }
    val isDragged by scrollState.interactionSource.collectIsDraggedAsState()
    val bottomTolerancePx = with(LocalDensity.current) {
        AGENT_REASONING_BOTTOM_TOLERANCE.roundToPx()
    }
    var followBottom by remember(runId) { mutableStateOf(streaming) }

    // 活跃阶段按用户拖动位置维护容器内底端跟随，手动上滑后立即停止自动滚动。
    LaunchedEffect(scrollState, streaming, bottomTolerancePx) {
        if (!streaming) {
            followBottom = false
            return@LaunchedEffect
        }
        snapshotFlow {
            Triple(scrollState.value, scrollState.maxValue, isDragged)
        }.collect { (value, maxValue, dragged) ->
            // 首次测量前 ScrollState.maxValue 为 Int.MAX_VALUE，忽略未测量帧避免误判位置。
            if (maxValue == Int.MAX_VALUE) return@collect
            val atBottom = maxValue <= 0 || value >= maxValue - bottomTolerancePx
            if (dragged) {
                followBottom = atBottom
            } else if (atBottom) {
                followBottom = true
            }
        }
    }

    // 仅在容器内部跟随新增思考末尾，避免抢占用户手动滚动或触动外层消息列表。
    LaunchedEffect(streaming, scrollState.maxValue) {
        val maxValue = scrollState.maxValue
        if (!streaming || !followBottom || isDragged || scrollState.isScrollInProgress) {
            return@LaunchedEffect
        }
        if (maxValue in 1 until Int.MAX_VALUE && maxValue > scrollState.value) {
            scrollState.scrollTo(maxValue)
        }
    }

    // 活跃流式期锁定高度避免反复重排，等待与终态改用上限高度兼顾短内容紧凑度。
    val viewportModifier = if (streaming) {
        Modifier
            .fillMaxWidth()
            .height(AGENT_ACTIVE_REASONING_HEIGHT)
    } else {
        Modifier
            .fillMaxWidth()
            .heightIn(max = AGENT_COMPLETED_REASONING_MAX_HEIGHT)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.thought_process),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = viewportModifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f * bubbleOpacity))
                .verticalScroll(scrollState)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = reasoning,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val AGENT_ACTIVE_REASONING_HEIGHT = 140.dp
private val AGENT_COMPLETED_REASONING_MAX_HEIGHT = 180.dp
private val AGENT_REASONING_BOTTOM_TOLERANCE = 4.dp

/** 将单个运行步骤渲染为清晰的时间线项；工具步骤展开展示每个具体工具的名称与结果。 */
@Composable
private fun AgentStepTimelineRows(step: AgentStepItem) {
    // 有调用明细的工具步逐条展示，避免再渲染一行重复的工具步。
    if (step.kind == AgentStepKind.Tools && step.toolCalls.isNotEmpty()) {
        step.toolCalls.forEach { call ->
            AgentToolCallRow(call = call)
        }
        return
    }
    val terminalStatusLabel = when (step.status) {
        AgentStepStatus.Failed -> R.string.agent_state_failed to MaterialTheme.colorScheme.error.copy(
            alpha = 0.85f,
        )

        AgentStepStatus.Cancelled -> R.string.agent_state_cancelled to MaterialTheme.colorScheme.onSurfaceVariant.copy(
            alpha = 0.65f,
        )

        AgentStepStatus.Interrupted -> R.string.agent_state_interrupted to MaterialTheme.colorScheme.onSurfaceVariant.copy(
            alpha = 0.65f,
        )

        AgentStepStatus.Running, AgentStepStatus.Completed -> null
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        when (step.status) {
            AgentStepStatus.Running -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = MaterialTheme.colorScheme.primary,
            )

            AgentStepStatus.Completed -> Icon(
                imageVector = Icons.Rounded.CheckCircleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                modifier = Modifier.size(14.dp),
            )

            AgentStepStatus.Failed -> Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(14.dp),
            )

            AgentStepStatus.Cancelled -> Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                modifier = Modifier.size(14.dp),
            )

            AgentStepStatus.Interrupted -> Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = stringResource(step.kindRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val tokens = step.tokens?.takeIf { it > 0L }
        if (tokens != null) {
            Text(
                text = formatCompactTokens(tokens),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            )
        } else if (terminalStatusLabel != null) {
            Text(
                text = stringResource(terminalStatusLabel.first),
                style = MaterialTheme.typography.labelSmall,
                color = terminalStatusLabel.second,
            )
        }
    }
}

/** 渲染单个工具调用的本地化名称与状态徽标。 */
@Composable
private fun AgentToolCallRow(call: AgentToolCallItem) {
    // 工具执行结束后仍需区分提案是否真正落库。
    val (statusLabelRes, statusColor) = when (call.status) {
        AgentToolCallStatus.Running -> R.string.agent_tool_status_running to MaterialTheme.colorScheme.primary
        AgentToolCallStatus.Failed -> R.string.agent_tool_status_failed to MaterialTheme.colorScheme.error
        AgentToolCallStatus.WaitingForUser -> R.string.agent_tool_status_waiting to MaterialTheme.colorScheme.tertiary
        AgentToolCallStatus.Unknown -> R.string.agent_tool_status_unknown to MaterialTheme.colorScheme.onSurfaceVariant
        AgentToolCallStatus.Cancelled -> R.string.agent_state_cancelled to MaterialTheme.colorScheme.onSurfaceVariant
        AgentToolCallStatus.Expired -> R.string.agent_state_expired to MaterialTheme.colorScheme.onSurfaceVariant
        AgentToolCallStatus.Completed -> when (call.writeDisposition) {
            AgentWriteDisposition.Committed -> R.string.agent_tool_write_committed to MaterialTheme.colorScheme.primary
            AgentWriteDisposition.EvidenceRejected -> R.string.agent_proposal_evidence to MaterialTheme.colorScheme.onSurfaceVariant
            AgentWriteDisposition.PolicyRejected -> R.string.agent_proposal_policy to MaterialTheme.colorScheme.onSurfaceVariant
            AgentWriteDisposition.Conflict -> R.string.agent_proposal_conflict to MaterialTheme.colorScheme.onSurfaceVariant
            AgentWriteDisposition.Discarded -> R.string.agent_proposal_discarded to MaterialTheme.colorScheme.onSurfaceVariant
            AgentWriteDisposition.Proposed -> R.string.agent_tool_write_proposed to MaterialTheme.colorScheme.secondary
            null -> R.string.agent_tool_status_completed to MaterialTheme.colorScheme.primary
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        when (call.status) {
            AgentToolCallStatus.Running -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = statusColor,
            )

            AgentToolCallStatus.Failed -> Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(14.dp),
            )

            AgentToolCallStatus.WaitingForUser, AgentToolCallStatus.Expired -> Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(14.dp),
            )

            AgentToolCallStatus.Unknown -> Icon(
                imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(14.dp),
            )

            AgentToolCallStatus.Cancelled -> Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(14.dp),
            )

            AgentToolCallStatus.Completed -> Icon(
                imageVector = Icons.Rounded.CheckCircleOutline,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = call.label ?: stringResource(call.labelRes),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AppSurface(
            shape = RoundedCornerShape(6.dp),
            color = statusColor.copy(alpha = 0.14f),
        ) {
            Text(
                text = stringResource(statusLabelRes),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
    call.summary?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 渲染等待用户提问或写入确认的快捷交互区。
 *
 * @param question 当前用户需要处理的提问或授权请求。
 * @param answerDraft 用户尚未提交的回答。
 * @param publish 是否将回答发布到群聊。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun AgentQuestionSection(
    question: AgentQuestionItem,
    answerDraft: String,
    publish: Boolean,
    emit: (AgentUiAction) -> Unit,
) {
    // 回答草稿归属当前等待卡，提交时仍需回传原调用标识。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        )
        if (question.kind == AgentQuestionKind.Input) {
            AgentAnswerControls(question, answerDraft, publish, emit)
        } else AgentConfirmationControls(question, emit)
    }
}

@Composable
private fun AgentConfirmationControls(question: AgentQuestionItem, emit: (AgentUiAction) -> Unit) {
    // 按确认类型展示准确标题与说明，区分记忆提升、记忆范围调整、外部写入与不可信内容后的二次外发。
    val titleRes = when {
        question.promotion != null -> R.string.memory_promote
        question.kind == AgentQuestionKind.ExternalWriteConfirmation -> R.string.agent_confirm_external_write
        question.kind == AgentQuestionKind.ExternalReadConfirmation -> R.string.agent_confirm_external_read
        else -> R.string.agent_confirm_write
    }
    val descRes = when {
        question.promotion != null -> R.string.memory_promote_confirm
        question.kind == AgentQuestionKind.ExternalWriteConfirmation -> R.string.agent_confirm_external_write_desc
        question.kind == AgentQuestionKind.ExternalReadConfirmation -> R.string.agent_confirm_external_read_desc
        else -> null
    }
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    descRes?.let { resId ->
        Text(
            text = stringResource(resId),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    AgentConfirmationDetails(question)
    // 拒绝只回传工具结果，取消终止整个等待任务。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageOutlinedButton(
            onClick = {
                emit(
                    AgentUiAction.SubmitAnswer(
                        invocationId = question.invocationId,
                        confirmed = false
                    )
                )
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = stringResource(R.string.agent_decline),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PageButton(
            onClick = { emit(AgentUiAction.SubmitAnswer(question.invocationId, confirmed = true)) },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = stringResource(R.string.confirm),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    PageOutlinedButton(
        onClick = { emit(AgentUiAction.Cancel) },
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(stringResource(R.string.agent_cancel_task))
    }
}

@Composable
private fun AgentConfirmationDetails(question: AgentQuestionItem) {
    val bubbleOpacity = LocalPageBubbleOpacity.current
    // 确认内容来自脱敏投影，无明细时不显示空卡片。
    val hasExternalMeta = question.toolName != null ||
        question.destinationHost != null ||
        question.parameterLines.isNotEmpty()
    if (hasExternalMeta || question.promotion != null || question.details.isNotBlank()) {
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f * bubbleOpacity),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                question.promotion?.let { promotion ->
                    AgentPromotionDetails(promotion = promotion)
                }
                question.toolName?.let { name ->
                    Text(
                        text = stringResource(R.string.agent_confirm_tool_label, name),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                question.destinationHost?.let { host ->
                    Text(
                        text = stringResource(R.string.agent_confirm_host_label, host),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                question.parameterLines.forEach { (key, value) ->
                    Text(
                        text = "$key: $value",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (question.details.isNotBlank()) {
                    Text(
                        text = question.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 渲染记忆提升确认卡的目标受众与引用摘录，完整保留重名标识避免误确认。 */
@Composable
private fun AgentPromotionDetails(promotion: AgentPromotionItem) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 目标角色与适用人设各自成组，避免标签与取值在视觉上粘连。
        AgentPromotionField(
            label = stringResource(R.string.memory_target),
            value = promotion.target,
        )
        AgentPromotionField(
            label = stringResource(R.string.memory_persona),
            value = promotion.persona ?: stringResource(R.string.memory_any_persona),
        )
        // 有摘录或截断说明时用轻分隔线与左竖线引用块承接正文。
        if (promotion.excerpt.isNotBlank() || promotion.truncatedLength != null) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (promotion.excerpt.isNotBlank()) {
                        Text(
                            text = promotion.excerpt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    promotion.truncatedLength?.let { total ->
                        Text(
                            text = stringResource(R.string.memory_excerpt_truncated, total),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
            }
        }
    }
}

/** 提升确认卡内的单条受众字段，弱化标签并突出完整取值。 */
@Composable
private fun AgentPromotionField(
    label: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AgentAnswerControls(
    question: AgentQuestionItem,
    answerDraft: String,
    publish: Boolean,
    emit: (AgentUiAction) -> Unit,
) {
    // 快捷选项与手输进入同一草稿，公开开关仅适用于允许公开的群聊问题。
    Text(
        text = question.question,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    if (question.allowPublishToGroup) {
        AgentSettingsSwitchRow(
            title = stringResource(R.string.agent_publish_answer),
            checked = publish,
            onCheckedChange = { emit(AgentUiAction.ChangePublish(it)) },
        )
    }
    AgentAnswerOptions(question.options, answerDraft, emit)
    PageOutlinedTextField(
        value = answerDraft,
        onValueChange = { value -> emit(AgentUiAction.ChangeAnswer(value)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.agent_answer)) },
        shape = RoundedCornerShape(12.dp),
        maxLines = 4,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageOutlinedButton(
            onClick = { emit(AgentUiAction.Cancel) },
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = stringResource(R.string.cancel),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PageButton(
            enabled = answerDraft.isNotBlank(),
            onClick = {
                val publicAnswer = question.allowPublishToGroup && publish
                emit(
                    AgentUiAction.SubmitAnswer(
                        invocationId = question.invocationId,
                        confirmed = false,
                        publishToGroup = publicAnswer
                    )
                )
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = stringResource(R.string.agent_resume),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 候选回答与自由输入使用同一份草稿，玩家仍要主动提交。
 *
 * @param options 本次提问提供的候选回答。
 * @param answerDraft 用户尚未提交的回答。
 * @param emit 将用户操作交回页面处理的回调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentAnswerOptions(
    options: List<String>,
    answerDraft: String,
    emit: (AgentUiAction) -> Unit
) {
    // 选项和自由输入共用一份回答草稿，切换选项后只保留当前选择。
    if (options.isNotEmpty()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { option ->
                PageFilterChip(
                    selected = answerDraft == option,
                    onClick = { emit(AgentUiAction.ChangeAnswer(option)) },
                    label = { Text(option) },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.75f
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

/** 与设置页统一的毛玻璃开关行，使用 PageSwitch 适配背景透明度。 */
@Composable
private fun AgentSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    // 禁用时同步降低标题对比度，保留当前开关值。
    val titleColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = { onCheckedChange(!checked) })
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = titleColor,
        )
        PageSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

/** 与 SettingsActionRow 外观一致的子配置弹窗入口行，尾部展示摘要标签与箭头。 */
@Composable
private fun AgentSettingsEntryRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
    iconTint: Color = MaterialTheme.colorScheme.primary,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            // 整行提供至少 48dp 的触摸区域，文本较短时也能点击。
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            AppSurface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.60f),
            ) {
                Text(
                    text = value,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 将步骤 Token 估算压缩为紧凑可读文本。 */
private fun formatCompactTokens(tokens: Long): String {
    return if (tokens >= 1000L) {
        val compact = tokens / 1000.0
        String.format(Locale.US, "%.1fk Tk", compact)
    } else {
        "$tokens Tk"
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun AgentTaskCardExpandedPreview() {
    // 使用已完成多步样例核对窄屏的展开信息和工具状态。
    AppTheme(darkTheme = true, dynamicColor = false) {
        val task = AgentTaskItem(
            id = "run-1",
            messageId = 10L,
            statusRes = R.string.agent_state_completed,
            active = false,
            waiting = false,
            modelRequests = 2,
            toolCalls = 2,
            tokens = 14800L,
            steps = listOf(
                AgentStepItem(
                    kindRes = R.string.agent_step_model,
                    status = AgentStepStatus.Completed,
                    kind = AgentStepKind.Model,
                    tokens = 7200L,
                ),
                AgentStepItem(
                    kindRes = R.string.agent_step_tools,
                    status = AgentStepStatus.Completed,
                    kind = AgentStepKind.Tools,
                    toolCalls = listOf(
                        AgentToolCallItem(
                            id = "c1",
                            toolId = "search_memory",
                            labelRes = R.string.agent_tool_search_memory,
                            status = AgentToolCallStatus.Completed,
                        ),
                        AgentToolCallItem(
                            id = "c2",
                            toolId = "upsert_memory",
                            labelRes = R.string.agent_tool_upsert_memory,
                            status = AgentToolCallStatus.Failed,
                        ),
                    ),
                ),
                AgentStepItem(
                    kindRes = R.string.agent_step_model,
                    status = AgentStepStatus.Completed,
                    kind = AgentStepKind.Model,
                    tokens = 7600L,
                ),
            ),
            reasoning = "Check existing memory before answering in character.",
            runState = AgentRunState.Completed,
        )
        Column(modifier = Modifier.padding(12.dp)) {
            AgentTaskCard(
                task = task,
                state = AgentUiState(
                    enabled = true,
                    tasks = listOf(task),
                    expandedRunIds = setOf("run-1"),
                ),
                emit = {},
            )
        }
    }
}
