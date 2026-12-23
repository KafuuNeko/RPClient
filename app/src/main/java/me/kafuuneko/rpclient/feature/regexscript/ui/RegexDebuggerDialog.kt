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
    val options = debugger.options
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

            // 群聊链路调试支持切换模拟发言者（用户输入或指定群成员）。
            if (state.group == null && state.settings?.target?.type == RegexOwnerType.Group) {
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
                        val duplicateActors = remember(state.settings.characters) {
                            state.settings.characters
                                .groupingBy { it.name }
                                .eachCount()
                                .filterValues { it > 1 }
                                .keys
                        }
                        state.settings.characters.forEach { actor ->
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PageOutlinedTextField(
                            value = options.depth,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeDebuggerOptions(
                                        options.copy(depth = value),
                                    ),
                                )
                            },
                            label = { Text(stringResource(R.string.entry_depth)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                        PageOutlinedTextField(
                            value = options.user,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeDebuggerOptions(
                                        options.copy(user = value),
                                    ),
                                )
                            },
                            label = { Text("{{user}}") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PageOutlinedTextField(
                            value = options.character,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeDebuggerOptions(
                                        options.copy(character = value),
                                    ),
                                )
                            },
                            label = { Text("{{char}}") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                        PageOutlinedTextField(
                            value = options.group,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeDebuggerOptions(
                                        options.copy(group = value),
                                    ),
                                )
                            },
                            label = { Text("{{group}}") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                    }
                }
            }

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

@Composable
private fun DebuggerNoticeBanner(text: String) {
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
    var expanded by remember(index, step.scriptName, step.outputAfter) { mutableStateOf(false) }
    val (statusLabel, containerColor, contentColor) = stepStatusAppearance(step)
    val groupLabel = if (step.groupId == 0L) {
        stringResource(R.string.regex_scope_global)
    } else if (step.groupName in duplicateNames) {
        "${step.groupName} #${step.groupId}"
    } else {
        step.groupName.ifBlank { "#${step.groupId}" }
    }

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
    }
}

@Composable
private fun stepStatusAppearance(
    step: RegexDebugStep,
): Triple<String, Color, Color> {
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

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun RegexDebuggerDialogPreview() {
    AppTheme(dynamicColor = false) {
        RegexDebuggerDialog(
            state = RegexScriptUiState.Normal(),
            debugger = RegexDebuggerState(
                input = "<think>draft</think>Hello",
                result = RegexDebugResult(
                    finalText = "Hello",
                    changed = true,
                    steps = listOf(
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
