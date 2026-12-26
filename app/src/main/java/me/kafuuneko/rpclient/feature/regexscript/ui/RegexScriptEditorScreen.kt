package me.kafuuneko.rpclient.feature.regexscript.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.model.REGEX_REPLACE_MACROS
import me.kafuuneko.rpclient.feature.regexscript.model.RegexPatternFormat
import me.kafuuneko.rpclient.feature.regexscript.model.RegexPatternTemplate
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptEditorState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexSingleTestState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexSingleTestStatus
import me.kafuuneko.rpclient.libs.regex.RegexFindMacroMode
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.PageSwitch
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMacroActionBar
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState

/** 编辑器中可供用户新选的有效作用位置，隐藏已废弃的旧版 Markdown 显示位置。 */
internal val ACTIVE_REGEX_PLACEMENTS: List<RegexPlacement> = listOf(
    RegexPlacement.AiResponse,
    RegexPlacement.UserInput,
    RegexPlacement.WorldInfo,
    RegexPlacement.Reasoning,
    RegexPlacement.SlashCommand,
)

/**
 * 全屏正则脚本编辑器。
 *
 * - 对标世界书条目编辑页，提供宽敞的移动端表单与顶栏快捷测试开关；
 * - 内置单条规则实时测试抽屉，修改查找/替换/修剪表达式即时刷新结果，无需落库；
 * - 提供 Flags 快捷切换胶囊、常用正则模板助手与替换宏插入栏。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RegexScriptEditorScreen(
    editor: RegexScriptEditorState,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    val draft = editor.draft
    val validation = editor.validation
    val activeFlags = remember(draft.findRegex) { RegexPatternFormat.parseFlags(draft.findRegex) }
    var trimExpanded by rememberSaveable(draft.id) { mutableStateOf(draft.trimStrings.isNotBlank()) }
    var advancedExpanded by rememberSaveable(draft.id) {
        mutableStateOf(
            draft.runOnEdit ||
                draft.substituteRegex != RegexFindMacroMode.Disabled.value ||
                draft.minDepth.isNotBlank() ||
                draft.maxDepth.isNotBlank(),
        )
    }
    // 语法错误始终即时提示，空白必填提示在点击保存后再统一标红。
    val visibleNameError = if (editor.showRequiredErrors) validation.nameError else null
    val visibleFindError = when {
        draft.findRegex.isNotBlank() -> validation.findRegexError
        editor.showRequiredErrors -> validation.findRegexError
        else -> null
    }
    val visiblePlacementError = if (editor.showRequiredErrors) validation.placementError else null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = stringResource(
                if (editor.isCreate) R.string.regex_create else R.string.regex_editor_title,
            ),
            onBack = { emit(RegexScriptUiIntent.Back) },
            actions = {
                IconButton(onClick = { emit(RegexScriptUiIntent.ToggleEditorTest) }) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = stringResource(R.string.regex_live_test),
                        tint = if (editor.test.expanded) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                TextButton(onClick = { emit(RegexScriptUiIntent.SaveDraft) }) {
                    Text(stringResource(R.string.save))
                }
            },
        )
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 12.dp,
                end = 18.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 实时单规则测试面板按需在顶部展开，紧邻下方表达式便于边改边看结果。
            item(key = "live_test") {
                AnimatedVisibility(
                    visible = editor.test.expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    SingleScriptLiveTestCard(test = editor.test, emit = emit)
                }
            }

            item(key = "pattern_panel") {
                PatternAndReplacementPanel(
                    draft = draft,
                    activeFlags = activeFlags,
                    nameError = visibleNameError,
                    findError = visibleFindError,
                    trimExpanded = trimExpanded,
                    onToggleTrim = { trimExpanded = !trimExpanded },
                    emit = emit,
                )
            }

            item(key = "scope_panel") {
                PlacementAndModePanel(
                    draft = draft,
                    placementError = visiblePlacementError,
                    emit = emit,
                )
            }

            item(key = "advanced_panel") {
                AdvancedOptionsPanel(
                    draft = draft,
                    depthError = validation.depthError,
                    expanded = advancedExpanded,
                    onToggleExpanded = { advancedExpanded = !advancedExpanded },
                    emit = emit,
                )
            }
        }
    }
}

/** 编辑器顶部内嵌的单条规则实时沙盒测试卡片。 */
@Composable
private fun SingleScriptLiveTestCard(
    test: RegexSingleTestState,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.regex_live_test),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                SingleTestStatusPill(status = test.status)
            }

            RpScrollableOutlinedTextField(
                value = test.input,
                onValueChange = { value -> emit(RegexScriptUiIntent.ChangeEditorTestInput(value)) },
                label = { Text(stringResource(R.string.regex_test_input)) },
                placeholder = { Text(stringResource(R.string.regex_live_test_placeholder)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 5,
            )

            // 仅在输入非空时展示输出预览区，明确区分空结果与未命中。
            if (test.input.isNotEmpty()) {
                AppSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.regex_live_test_output),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (test.status == RegexSingleTestStatus.EmptyResult) {
                            Text(
                                text = stringResource(R.string.regex_test_empty_result),
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (test.status == RegexSingleTestStatus.InvalidPattern) {
                            Text(
                                text = stringResource(R.string.regex_pattern_invalid),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Text(
                                text = test.output,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // 模拟宏默认折叠，减少普通规则测试时的视觉负担。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { emit(RegexScriptUiIntent.ToggleEditorTestMacros) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.regex_test_macros_toggle),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (test.showMacros) {
                        Icons.Rounded.ExpandLess
                    } else {
                        Icons.Rounded.ExpandMore
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(visible = test.showMacros) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PageOutlinedTextField(
                            value = test.userMacro,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeEditorTestMacros(
                                        user = value,
                                        character = test.charMacro,
                                        group = test.groupMacro,
                                    ),
                                )
                            },
                            label = { Text("{{user}}") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    shape = RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                        PageOutlinedTextField(
                            value = test.charMacro,
                            onValueChange = { value ->
                                emit(
                                    RegexScriptUiIntent.ChangeEditorTestMacros(
                                        user = test.userMacro,
                                        character = value,
                                        group = test.groupMacro,
                                    ),
                                )
                            },
                            label = { Text("{{char}}") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .generalContentBackground(
                                    shape = RoundedCornerShape(10.dp),
                                    hasLabel = true
                                ),
                        )
                    }
                    PageOutlinedTextField(
                        value = test.groupMacro,
                        onValueChange = { value ->
                            emit(
                                RegexScriptUiIntent.ChangeEditorTestMacros(
                                    user = test.userMacro,
                                    character = test.charMacro,
                                    group = value,
                                ),
                            )
                        },
                        label = { Text("{{group}}") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .generalContentBackground(RoundedCornerShape(10.dp), hasLabel = true),
                    )
                }
            }
        }
    }
}

/** 根据单条规则实时试跑结果渲染语义配色胶囊。 */
@Composable
private fun SingleTestStatusPill(status: RegexSingleTestStatus) {
    // 尚未测试时不显示结果，避免与未命中混淆。
    if (status == RegexSingleTestStatus.Idle) return
    val (labelRes, containerColor, contentColor) = when (status) {
        RegexSingleTestStatus.Changed, RegexSingleTestStatus.EmptyResult -> Triple(
            R.string.regex_changed,
            AccentEmeraldColor.copy(alpha = 0.16f),
            AccentEmeraldColor,
        )

        RegexSingleTestStatus.MatchedUnchanged -> Triple(
            R.string.regex_matched,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.70f),
            MaterialTheme.colorScheme.primary,
        )

        RegexSingleTestStatus.NoMatch -> Triple(
            R.string.regex_no_match,
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.70f),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )

        RegexSingleTestStatus.InvalidPattern -> Triple(
            R.string.regex_invalid,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
            MaterialTheme.colorScheme.error,
        )

        RegexSingleTestStatus.Idle -> return
    }
    // 同一状态的文字和颜色同时更新，不能只靠颜色区分命中与变化。
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        Text(
            text = stringResource(labelRes),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
        )
    }
}

/** 基本信息、查找正则（含 Flags 与模板助手）、替换文本（含宏插入栏）与可折叠 Trim Out。 */
@Composable
private fun PatternAndReplacementPanel(
    draft: RegexScriptDraft,
    activeFlags: Set<Char>,
    nameError: String?,
    findError: String?,
    trimExpanded: Boolean,
    onToggleTrim: () -> Unit,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    val replaceFieldState = rememberBoundTextFieldState(
        value = draft.replaceString,
        onValueChange = { text ->
            emit(RegexScriptUiIntent.UpdateDraft(draft.copy(replaceString = text)))
        },
    )

    RpPanel {
        RpSectionHeader(
            title = stringResource(R.string.regex_section_expressions),
            action = stringResource(R.string.regex_helper_templates),
            onAction = { emit(RegexScriptUiIntent.OpenTemplatePicker) },
        )

        PageOutlinedTextField(
            value = draft.scriptName,
            onValueChange = { text ->
                emit(RegexScriptUiIntent.UpdateDraft(draft.copy(scriptName = text)))
            },
            label = { Text(stringResource(R.string.regex_script_name)) },
            singleLine = true,
            isError = nameError != null,
            supportingText = nameError?.let { error -> { Text(error) } },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(RoundedCornerShape(12.dp), hasLabel = true),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.regex_enabled),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            PageSwitch(
                checked = !draft.disabled,
                onCheckedChange = { enabled ->
                    emit(RegexScriptUiIntent.UpdateDraft(draft.copy(disabled = !enabled)))
                },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RpScrollableOutlinedTextField(
                value = draft.findRegex,
                onValueChange = { text ->
                    emit(RegexScriptUiIntent.UpdateDraft(draft.copy(findRegex = text)))
                },
                label = { Text(stringResource(R.string.regex_find_regex)) },
                isError = findError != null,
                supportingText = findError?.let { error -> { Text(error) } },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 6,
            )
            RegexFlagsActionBar(
                activeFlags = activeFlags,
                enabled = draft.findRegex.isNotBlank(),
                onToggleFlag = { flag -> emit(RegexScriptUiIntent.ToggleDraftFlag(flag)) },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RpScrollableOutlinedTextField(
                state = replaceFieldState,
                label = { Text(stringResource(R.string.regex_replace_string)) },
                placeholder = { Text(stringResource(R.string.regex_replace_placeholder)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp),
                minLines = 2,
                maxLines = 6,
            )
            RpMacroActionBar(
                macros = REGEX_REPLACE_MACROS,
                onInsertMacro = { macro ->
                    val currentText = replaceFieldState.text.toString()
                    val selection = replaceFieldState.selection
                    val start = selection.min.coerceIn(0, currentText.length)
                    val end = selection.max.coerceIn(0, currentText.length)
                    replaceFieldState.edit {
                        replace(start, end, macro)
                        this.selection = TextRange(start + macro.length)
                    }
                },
            )
        }

        // Trim Out 对多数规则为空，默认折叠保持表单清爽。
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleTrim)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.regex_trim_strings),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                imageVector = if (trimExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = trimExpanded) {
            RpScrollableOutlinedTextField(
                value = draft.trimStrings,
                onValueChange = { text ->
                    emit(RegexScriptUiIntent.UpdateDraft(draft.copy(trimStrings = text)))
                },
                placeholder = { Text(stringResource(R.string.regex_trim_placeholder)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 5,
            )
        }
    }
}

/** 紧贴查找正则下方的单行修饰符快捷开关栏，与下方宏插入栏保持统一节奏与透明壁纸可见度。 */
@Composable
private fun RegexFlagsActionBar(
    activeFlags: Set<Char>,
    enabled: Boolean,
    onToggleFlag: (Char) -> Unit,
) {
    val flagsLabel = stringResource(R.string.regex_flags_label)
    // 横向滚动容纳全部修饰符，窄屏上仍可逐个操作。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = flagsLabel }
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 按钮沿用解析器定义的顺序，选中状态从当前表达式读取。
        RegexPatternFormat.QUICK_FLAGS.forEach { flag ->
            AppFilterChip(
                selected = flag in activeFlags,
                enabled = enabled,
                onClick = { onToggleFlag(flag) },
                label = flagChipLabel(flag),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                role = Role.Checkbox,
            )
        }
    }
}

/** 作用位置（隐藏已废弃旧位置）与四选一白话执行模式卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlacementAndModePanel(
    draft: RegexScriptDraft,
    placementError: String?,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    RpPanel {
        RpSectionHeader(title = stringResource(R.string.regex_placements))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ACTIVE_REGEX_PLACEMENTS.forEach { placement ->
                val selected = placement.value in draft.placements
                AppFilterChip(
                    selected = selected,
                    onClick = {
                        val next = draft.placements.toMutableSet()
                        if (!next.add(placement.value)) next.remove(placement.value)
                        emit(RegexScriptUiIntent.UpdateDraft(draft.copy(placements = next)))
                    },
                    label = placement.label(),
                )
            }
        }
        // 仅当打开包含历史旧版显示位置的脚本时展示可移除提示，杜绝新手误选。
        if (draft.hasLegacyDisplayPlacement) {
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                border = BorderStroke(
                    width = 0.8.dp,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.regex_legacy_placement_notice),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(
                        onClick = {
                            val next = draft.placements - RegexPlacement.MarkdownDisplay.value
                            emit(RegexScriptUiIntent.UpdateDraft(draft.copy(placements = next)))
                        },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.picker_remove_selection),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        if (placementError != null) {
            Text(
                text = placementError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

        RpSectionHeader(title = stringResource(R.string.regex_execution_mode))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EXECUTION_MODE_OPTIONS.forEach { option ->
                val selected = draft.markdownOnly == option.markdownOnly &&
                    draft.promptOnly == option.promptOnly
                ExecutionModeOptionCard(
                    title = stringResource(option.titleRes),
                    description = stringResource(option.descRes),
                    selected = selected,
                    onClick = {
                        emit(
                            RegexScriptUiIntent.UpdateDraft(
                                draft.copy(
                                    markdownOnly = option.markdownOnly,
                                    promptOnly = option.promptOnly,
                                ),
                            ),
                        )
                    },
                )
            }
        }

        // 勾选了世界书却未开启出站 Prompt 模式时主动提示生效条件。
        if (RegexPlacement.WorldInfo.value in draft.placements && !draft.promptOnly) {
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
                        text = stringResource(R.string.regex_world_info_prompt_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 带一句话说明的可点击执行模式单选卡片。 */
@Composable
private fun ExecutionModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // 整张卡片作为单选目标，避免描述区域形成点击空隙。
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 单选标记只反映父级选中状态，选择动作统一由卡片处理。
            RadioButton(selected = selected, onClick = null)
            Spacer(modifier = Modifier.width(8.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 高级设置区：编辑触发开关、查找宏替换模式与深度范围。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedOptionsPanel(
    draft: RegexScriptDraft,
    depthError: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    emit: (RegexScriptUiIntent) -> Unit,
) {
    RpPanel {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.regex_section_advanced),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.collapse else R.string.expand,
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 折叠只影响显示，编辑中的选项继续保存在草稿中。
        AnimatedVisibility(visible = expanded || depthError != null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 编辑触发是附加条件，单独展示以免与执行阶段混淆。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.regex_run_on_edit),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(R.string.regex_run_on_edit_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    PageSwitch(
                        checked = draft.runOnEdit,
                        onCheckedChange = { enabled ->
                            emit(RegexScriptUiIntent.UpdateDraft(draft.copy(runOnEdit = enabled)))
                        },
                    )
                }

                FindMacroOptions(draft = draft, emit = emit)

                ScriptDepthFields(draft = draft, depthError = depthError, emit = emit)
            }
        }
    }
}

/** 选择查找表达式中的宏展开方式。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindMacroOptions(draft: RegexScriptDraft, emit: (RegexScriptUiIntent) -> Unit) {
    // 查找宏模式互斥，切换时保留表达式和其他选项。
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.regex_find_macro_mode),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RegexFindMacroMode.entries.forEach { mode ->
                AppFilterChip(
                    selected = draft.substituteRegex == mode.value,
                    onClick = {
                        emit(
                            RegexScriptUiIntent.UpdateDraft(
                                draft.copy(substituteRegex = mode.value),
                            ),
                        )
                    },
                    label = stringResource(
                        when (mode) {
                            RegexFindMacroMode.Disabled -> R.string.disabled
                            RegexFindMacroMode.Raw -> R.string.regex_macro_raw
                            RegexFindMacroMode.Escaped -> R.string.regex_macro_escaped
                        },
                    ),
                )
            }
        }
    }
}

/** 编辑可选的消息深度范围。 */
@Composable
private fun ScriptDepthFields(
    draft: RegexScriptDraft,
    depthError: String?,
    emit: (RegexScriptUiIntent) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // 上下界共享范围校验，输入中的不完整数字仍保留原文。
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PageOutlinedTextField(
                value = draft.minDepth,
                onValueChange = { text ->
                    emit(RegexScriptUiIntent.UpdateDraft(draft.copy(minDepth = text)))
                },
                label = { Text(stringResource(R.string.regex_min_depth)) },
                placeholder = { Text(stringResource(R.string.regex_depth_unlimited)) },
                singleLine = true,
                isError = depthError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .generalContentBackground(
                        shape = RoundedCornerShape(10.dp),
                        hasLabel = true,
                    ),
            )
            PageOutlinedTextField(
                value = draft.maxDepth,
                onValueChange = { text ->
                    emit(RegexScriptUiIntent.UpdateDraft(draft.copy(maxDepth = text)))
                },
                label = { Text(stringResource(R.string.regex_max_depth)) },
                placeholder = { Text(stringResource(R.string.regex_depth_unlimited)) },
                singleLine = true,
                isError = depthError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .generalContentBackground(
                        shape = RoundedCornerShape(10.dp),
                        hasLabel = true,
                    ),
            )
        }
        Text(
            // 错误与正常说明共用同一区域，避免同时显示矛盾的提示。
            text = depthError ?: stringResource(R.string.regex_depth_hint),
            style = MaterialTheme.typography.bodySmall,
            color = if (depthError != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** 借鉴 Tavo 的常用正则助手弹窗，一键填充高频角色扮演清洗与折叠模板。 */
@Composable
internal fun RegexTemplatePickerDialog(
    onSelect: (RegexPatternTemplate) -> Unit,
    onDismissRequest: () -> Unit,
) {
    // 关闭选择器不改动当前脚本，选择模板才交给编辑器处理。
    AppDialogScaffold(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.regex_helper_templates),
        subtitle = stringResource(R.string.regex_helper_templates_subtitle),
        badgeIcon = Icons.Rounded.AutoFixHigh,
        badgeTone = DialogBadgeTone.Primary,
        compactHeader = true,
        confirmText = stringResource(R.string.close),
        dismissText = null,
        onConfirm = onDismissRequest,
        scrollableContent = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RegexPatternFormat.TEMPLATES.forEach { template ->
                AppSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(template) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(template.titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(template.descriptionRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        // 单独展示表达式，便于应用前核对模板的匹配范围。
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = template.findRegex,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun flagChipLabel(flag: Char): String = when (flag) {
    'g' -> stringResource(R.string.regex_flag_global)
    'i' -> stringResource(R.string.regex_flag_ignore_case)
    'm' -> stringResource(R.string.regex_flag_multiline)
    's' -> stringResource(R.string.regex_flag_dot_all)
    else -> flag.toString()
}

private data class ExecutionModeOption(
    val markdownOnly: Boolean,
    val promptOnly: Boolean,
    val titleRes: Int,
    val descRes: Int,
)

private val EXECUTION_MODE_OPTIONS = listOf(
    ExecutionModeOption(
        markdownOnly = true,
        promptOnly = false,
        titleRes = R.string.regex_markdown_only,
        descRes = R.string.regex_mode_display_desc,
    ),
    ExecutionModeOption(
        markdownOnly = false,
        promptOnly = true,
        titleRes = R.string.regex_prompt_only,
        descRes = R.string.regex_mode_prompt_desc,
    ),
    ExecutionModeOption(
        markdownOnly = true,
        promptOnly = true,
        titleRes = R.string.regex_both,
        descRes = R.string.regex_mode_both_desc,
    ),
    ExecutionModeOption(
        markdownOnly = false,
        promptOnly = false,
        titleRes = R.string.regex_source,
        descRes = R.string.regex_mode_source_desc,
    ),
)

/** 预览仅在 Markdown 阶段隐藏推理块的脚本草稿。 */
@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun RegexScriptEditorScreenPreview() {
    AppTheme(dynamicColor = false) {
        // 用带修饰符的表达式检查按钮与草稿的对应关系。
        val sample = RegexScriptDraft(
            id = "preview",
            scriptName = "Hide thinking",
            findRegex = "/<think>[\\s\\S]*?<\\/think>/gi",
            replaceString = "",
            placements = setOf(RegexPlacement.AiResponse.value),
            markdownOnly = true,
        )
        RegexScriptEditorScreen(
            editor = RegexScriptEditorState(
                draft = sample,
                originalDraft = sample,
                isCreate = false,
                // 展开试跑区域，预览表单与测试结果同时出现的布局。
                test = RegexSingleTestState(
                    expanded = true,
                    input = "<think>Plan</think>Hello!",
                    output = "Hello!",
                    status = RegexSingleTestStatus.Changed,
                ),
            ),
            emit = {},
        )
    }
}
