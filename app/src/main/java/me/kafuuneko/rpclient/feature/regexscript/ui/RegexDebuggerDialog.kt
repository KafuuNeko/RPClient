package me.kafuuneko.rpclient.feature.regexscript.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugResult
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugStep
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugStepStatus
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebuggerState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexTestOptions
import me.kafuuneko.rpclient.libs.regex.RegexBinding
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.RegexSkip
import me.kafuuneko.rpclient.libs.regex.RegexSource
import me.kafuuneko.rpclient.ui.dialog.AppDialogWindow
import me.kafuuneko.rpclient.ui.dialog.DialogPanelSurface
import me.kafuuneko.rpclient.ui.dialog.dialogControlColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.PageSwitch
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground

/**
 * 按需打开的全屏正则链路调试器弹窗。
 *
 * - 平时不占据列表底部空间，由组内页或会话设置页顶栏按需唤起；
 * - 会话设置页中直接基于当前未保存草稿预览生效链，消除先保存退出才能测试的割裂感；
 * - 最终输出正文与逐条规则追踪列表完全分离展示，避免混排在同一文本框中。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RegexDebuggerDialog(
    state: RegexScriptUiState.Normal,
    debugger: RegexDebuggerState,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    // 区分独立组和宿主草稿，避免用户把未保存的测试配置当成当前配置。
    val isGroupTest = state.group != null
    val subtitle = when {
        isGroupTest -> state.group.displayLabel(state.duplicateGroupNames)
        state.hasUnsavedSettingsChanges -> stringResource(R.string.regex_debugger_draft_chain)
        else -> stringResource(R.string.regex_chain)
    }

    AppDialogWindow(
        onDismissRequest = { emit(RegexScriptUiIntent.CloseDebugger) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        windowInset = 12.dp,
    ) {
        DialogPanelSurface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                DebuggerHeader(
                    title = stringResource(R.string.regex_debugger_title),
                    subtitle = subtitle,
                    onClose = { emit(RegexScriptUiIntent.CloseDebugger) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                // 输入与逐条结果共用滚动区域，让长链路按需组合。
                RpLazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "controls") {
                        DebuggerInputPanel(
                            state = state,
                            debugger = debugger,
                            emit = emit,
                        )
                    }

                    // 尚未运行时不显示空结果提示。
                    val result = debugger.result
                    if (result != null) {
                        result.noticeResId?.let { noticeRes ->
                            item(key = "notice") {
                                DebuggerNoticeBanner(text = stringResource(noticeRes))
                            }
                        }
                        item(key = "final_output") {
                            DebuggerFinalOutputCard(
                                result = result,
                                onCopy = { emit(RegexScriptUiIntent.CopyDebuggerOutput) },
                            )
                        }
                        item(key = "steps_header") {
                            Text(
                                text = stringResource(
                                    R.string.regex_debugger_steps_title,
                                    result.steps.size,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (result.steps.isEmpty()) {
                            item(key = "steps_empty") {
                                Text(
                                    text = stringResource(R.string.regex_debugger_no_scripts),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = result.steps,
                                key = { index, step -> "$index-${step.groupId}-${step.scriptName}" },
                            ) { index, step ->
                                DebuggerStepCard(
                                    index = index + 1,
                                    step = step,
                                    duplicateNames = state.duplicateGroupNames,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 显示当前调试范围，允许用户直接退出调试。 */
@Composable
private fun DebuggerHeader(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(
                    color = dialogControlColor(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Science,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        // 副标题说明测试范围，长组名只占用中间的剩余宽度。
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 关闭入口独立于标题区域，避免长名称挤掉操作按钮。
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.close),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebuggerInputPanel(
    state: RegexScriptUiState.Normal,
    debugger: RegexDebuggerState,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    // 输入保留在调试草稿中，切换测试场景时不改写原文。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpScrollableOutlinedTextField(
                value = debugger.input,
                onValueChange = { value -> emit(RegexScriptUiIntent.ChangeDebuggerInput(value)) },
                label = { Text(stringResource(R.string.regex_test_input)) },
                placeholder = { Text(stringResource(R.string.regex_live_test_placeholder)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6,
            )

            // 公共输入隐藏发言者选择，切回角色相关阶段时保留之前选中的成员。
            if (debugger.usesGroupSpeaker && state.group == null &&
                state.settings?.target?.type == RegexOwnerType.Group
            ) {
                DebuggerSpeakers(
                    actors = state.settings.characters,
                    options = debugger.options,
                    emit = emit,
                )
            }

            DebuggerStage(debugger = debugger, emit = emit)

            DebuggerAdvancedOptions(debugger = debugger, emit = emit)

            PageButton(
                onClick = { emit(RegexScriptUiIntent.RunDebugger) },
                enabled = !debugger.isRunning,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (debugger.isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.regex_run_test))
            }
        }
    }
}

/** 选择模拟发言者，空选择只执行公共规则。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebuggerSpeakers(
    actors: List<RegexBinding>,
    options: RegexTestOptions,
    emit: (RegexScriptUiIntent) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.regex_debugger_speaker),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppFilterChip(
                selected = options.speaker == null,
                onClick = {
                    emit(
                        RegexScriptUiIntent.ChangeDebuggerOptions(
                            options.copy(speaker = null),
                        ),
                    )
                },
                label = stringResource(R.string.regex_placement_user),
            )
            // 成员同名时用主键区分，仍按原成员顺序展示。
            val duplicateActors = remember(actors) {
                actors
                    .groupingBy { it.name }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys
            }
            actors.forEach { actor ->
                val label = if (actor.name in duplicateActors) {
                    "${actor.name} #${actor.id}"
                } else {
                    actor.name
                }
                AppFilterChip(
                    selected = options.speaker == actor.id,
                    onClick = {
                        emit(
                            RegexScriptUiIntent.ChangeDebuggerOptions(
                                options.copy(speaker = actor.id),
                            ),
                        )
                    },
                    label = label,
                )
            }
        }
    }
}

/** 选择规则的作用位置和执行阶段。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebuggerStage(debugger: RegexDebuggerState, emit: (RegexScriptUiIntent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.regex_placements),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ACTIVE_REGEX_PLACEMENTS.forEach { placement ->
                AppFilterChip(
                    selected = debugger.placement == placement,
                    onClick = {
                        emit(RegexScriptUiIntent.SelectDebuggerPlacement(placement))
                    },
                    label = placement.label(),
                )
            }
        }
    }
    // 阶段与位置分别选择，切换时保留另一项。
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.regex_execution_mode),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RegexExecutionMode.entries.forEach { mode ->
                AppFilterChip(
                    selected = debugger.mode == mode,
                    onClick = { emit(RegexScriptUiIntent.SelectDebuggerMode(mode)) },
                    label = mode.label(),
                )
            }
        }
    }
}

/** 折叠低频使用的模拟上下文，保留上次填写的值。 */
@Composable
private fun DebuggerAdvancedOptions(
    debugger: RegexDebuggerState,
    emit: (RegexScriptUiIntent) -> Unit
) {
    // 深度、编辑态与示例宏收进折叠区，确保首屏核心操作紧凑。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { emit(RegexScriptUiIntent.ToggleDebuggerAdvanced) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.regex_debugger_context_toggle),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Icon(
            imageVector = if (debugger.advancedExpanded) {
                Icons.Rounded.ExpandLess
            } else {
                Icons.Rounded.ExpandMore
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
    }

    AnimatedVisibility(visible = debugger.advancedExpanded) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 所有变更都合并回同一份上下文草稿。
            DebuggerContextFields(options = debugger.options, emit = emit)
        }
    }
}

/** 在副本上模拟编辑、深度和宏上下文。 */
@Composable
private fun DebuggerContextFields(options: RegexTestOptions, emit: (RegexScriptUiIntent) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.regex_run_on_edit),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        PageSwitch(
            checked = options.editing,
            onCheckedChange = { editing ->
                emit(
                    RegexScriptUiIntent.ChangeDebuggerOptions(
                        options.copy(editing = editing),
                    ),
                )
            },
        )
    }
    // 深度只接受数字键盘，示例宏保留自由文本输入。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DebuggerContextField(
            modifier = Modifier.weight(1f),
            value = options.depth,
            label = stringResource(R.string.entry_depth),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            onValueChange = { emit(RegexScriptUiIntent.ChangeDebuggerOptions(options.copy(depth = it))) },
        )
        DebuggerContextField(
            modifier = Modifier.weight(1f),
            value = options.user,
            label = "{{user}}",
            onValueChange = { emit(RegexScriptUiIntent.ChangeDebuggerOptions(options.copy(user = it))) },
        )
    }
    // 角色和群聊宏来自测试者输入，不随发言者选择自动改写。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DebuggerContextField(
            modifier = Modifier.weight(1f),
            value = options.character,
            label = "{{char}}",
            onValueChange = { emit(RegexScriptUiIntent.ChangeDebuggerOptions(options.copy(character = it))) },
        )
        DebuggerContextField(
            modifier = Modifier.weight(1f),
            value = options.group,
            label = "{{group}}",
            onValueChange = { emit(RegexScriptUiIntent.ChangeDebuggerOptions(options.copy(group = it))) },
        )
    }
}

/** 统一上下文字段的单行输入与标签背景。 */
@Composable
private fun DebuggerContextField(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onValueChange: (String) -> Unit
) {
    // 标签需要在输入框背景上留出缺口，背景和边框共用圆角。
    val shape = RoundedCornerShape(10.dp)
    PageOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = keyboardOptions,
        shape = shape,
        modifier = modifier.generalContentBackground(shape, hasLabel = true),
    )
}

/** 提示当前场景对脚本生效范围的限制。 */
@Composable
private fun DebuggerNoticeBanner(text: String) {
    // 将当前场景的执行限制与下方的匹配结果分开展示。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            // 提示需要保留完整语义，窄屏下允许正文换行。
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 独立呈现调试器最终输出正文，带变化状态胶囊与一键复制按钮。 */
@Composable
private fun DebuggerFinalOutputCard(
    result: RegexDebugResult,
    onCopy: () -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (result.changed) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 是否发生替换与结果是否为空互相独立。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.regex_debugger_final_output),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                AppSurface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (result.changed) {
                        AccentEmeraldColor.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (result.changed) R.string.regex_changed else R.string.regex_unchanged,
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (result.changed) {
                            AccentEmeraldColor
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.copy),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // 空输出需要明确提示，避免被误认为还没有运行测试。
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ) {
                if (result.finalText.isEmpty()) {
                    Text(
                        text = stringResource(R.string.regex_test_empty_result),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = result.finalText,
                        modifier = Modifier.padding(12.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** 逐条规则的结构化追踪卡片，支持点击展开查看该步后的中间文本。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebuggerStepCard(
    index: Int,
    step: RegexDebugStep,
    duplicateNames: Set<String>,
) {
    // 展开状态跟随当前步骤，切换测试结果时不沿用其他脚本的详情。
    var expanded by remember(index, step.scriptName, step.outputAfter) { mutableStateOf(false) }
    val (statusLabel, containerColor, contentColor) = stepStatusAppearance(step)

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (step.status == RegexDebugStepStatus.Changed) {
                AccentEmeraldColor.copy(alpha = 0.40f)
            } else if (step.status == RegexDebugStepStatus.Error) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "$index.",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = step.scriptName.ifBlank { stringResource(R.string.regex_unnamed) },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AppSurface(
                    shape = RoundedCornerShape(8.dp),
                    color = containerColor,
                ) {
                    Text(
                        text = statusLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                    )
                }
            }

            DebuggerStepDetails(
                step = step,
                expanded = expanded,
                duplicateNames = duplicateNames,
            )
        }
    }
}

/** 展示来源与耗时，按需展开该步骤的输出。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DebuggerStepDetails(
    step: RegexDebugStep,
    expanded: Boolean,
    duplicateNames: Set<String>
) {
    val groupLabel = if (step.groupId == 0L) {
        stringResource(R.string.regex_scope_global)
    } else if (step.groupName in duplicateNames) {
        "${step.groupName} #${step.groupId}"
    } else {
        step.groupName.ifBlank { "#${step.groupId}" }
    }
    // 展示所有生效来源，同组去重后仍能追溯各处绑定。
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RpMetaPill(text = groupLabel)
        step.sources.forEach { source ->
            sourceLabel(source)?.let { label -> RpMetaPill(text = label) }
        }
        RpMetaPill(text = "${step.elapsedMicros} µs")
    }

    // 仅展开时组合中间文本，避免长链路同时渲染所有副本。
    AnimatedVisibility(visible = expanded) {
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
        ) {
            Text(
                text = step.outputAfter.ifEmpty {
                    stringResource(R.string.regex_test_empty_result)
                },
                modifier = Modifier.padding(10.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                fontStyle = if (step.outputAfter.isEmpty()) FontStyle.Italic else FontStyle.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 按执行状态返回用于步骤标记的文案、背景色和前景色。 */
@Composable
private fun stepStatusAppearance(
    step: RegexDebugStep,
): Triple<String, Color, Color> {
    // 区分命中但内容未变与实际替换，方便判断规则是否有作用。
    return when (step.status) {
        RegexDebugStepStatus.Changed -> Triple(
            stringResource(R.string.regex_changed),
            AccentEmeraldColor.copy(alpha = 0.16f),
            AccentEmeraldColor,
        )

        RegexDebugStepStatus.Matched -> Triple(
            stringResource(R.string.regex_matched),
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            MaterialTheme.colorScheme.primary,
        )

        RegexDebugStepStatus.NoMatch -> Triple(
            stringResource(R.string.regex_no_match),
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )

        RegexDebugStepStatus.Error -> Triple(
            stringResource(R.string.regex_execution_invalid),
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
            MaterialTheme.colorScheme.error,
        )

        // 跳过时优先呈现具体筛选条件，区别于表达式没有命中。
        RegexDebugStepStatus.Skipped -> {
            val reasonRes = when (step.skipReason) {
                RegexSkip.Disabled -> R.string.disabled
                RegexSkip.Pattern -> R.string.regex_pattern_invalid
                RegexSkip.Placement -> R.string.regex_placements
                RegexSkip.Depth -> R.string.entry_depth
                RegexSkip.Edit -> R.string.regex_run_on_edit
                RegexSkip.Stage -> R.string.regex_execution_mode
                null -> R.string.disabled
            }
            Triple(
                stringResource(R.string.regex_debugger_skipped, stringResource(reasonRes)),
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun sourceLabel(source: RegexSource): String? = when (source.scope) {
    RegexScriptScope.Global -> null
    RegexScriptScope.Preset -> stringResource(R.string.preset)
    RegexScriptScope.Character -> stringResource(R.string.regex_scope_character)
    RegexScriptScope.Manual -> stringResource(R.string.regex_manual_short)
}

/** 预览调试结果中推理块与正文的显示效果。 */
@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun RegexDebuggerDialogPreview() {
    AppTheme(dynamicColor = false) {
        // 使用带推理块的合成输入，检查原文和最终正文的对照。
        RegexDebuggerDialog(
            state = RegexScriptUiState.Normal(),
            debugger = RegexDebuggerState(
                input = "<think>draft</think>Hello",
                result = RegexDebugResult(
                    finalText = "Hello",
                    changed = true,
                    steps = listOf(
                        // 提供一条发生替换的全局规则，覆盖步骤状态和来源展示。
                        RegexDebugStep(
                            groupId = 0L,
                            groupName = "",
                            sources = listOf(RegexSource(RegexScriptScope.Global, 0L)),
                            scriptName = "Hide think",
                            status = RegexDebugStepStatus.Changed,
                            elapsedMicros = 42L,
                            outputAfter = "Hello",
                        ),
                    ),
                ),
            ),
            emit = {},
        )
    }
}
