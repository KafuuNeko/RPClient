package me.kafuuneko.rpclient.feature.vectorsettings.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.ScatterPlot
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import java.util.Locale
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.vectorsettings.model.VectorProviderPreset
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.CredentialState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorDialog
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorField
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorForm
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorPage
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorProfileItem
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorRecallParameter
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiIntent as Intent
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState.Normal
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorWorldBookBudgetState
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.dialog.NumericEditDialog
import me.kafuuneko.rpclient.ui.dialog.NumericEditQuickOption
import me.kafuuneko.rpclient.ui.dialog.SliderConfig
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.RpTagPill
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors
import me.kafuuneko.rpclient.ui.widgets.vectorFailureLabel

/**
 * 向量化 API 管理与统一世界书设置主入口，遵循项目卡片与壁纸透明画布规范。
 *
 * @param uiState 端点、召回、预算与弹窗状态。
 * @param emit 把配置操作转交页面处理。
 */
@Composable
fun VectorSettingsLayout(
    uiState: VectorSettingsUiState,
    emit: Intent.() -> Unit,
) {
    // 退出过渡继续显示最后的页面快照，不再接收编辑操作。
    BackHandler(enabled = uiState is Normal) { Intent.Back.emit() }
    when (uiState) {
        VectorSettingsUiState.None -> Unit
        is Normal -> {
            SettingsContent(state = uiState, emit = emit)
            DialogSwitch(state = uiState, emit = emit)
        }

        is VectorSettingsUiState.Finished -> VectorSettingsLayout(
            uiState = uiState.previous,
            emit = {},
        )
    }
}

@Composable
private fun SettingsContent(
    state: Normal,
    emit: Intent.() -> Unit,
) {
    // 概览、服务管理和端点编辑复用宿主，标题与操作必须跟随当前页面。
    val titleRes = when (state.page) {
        VectorPage.Recall -> R.string.settings_world_book_title
        VectorPage.Profiles -> R.string.vector_manager
        VectorPage.Editor -> if (state.isCreating) {
            R.string.vector_add_endpoint
        } else {
            R.string.vector_endpoint
        }
    }
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    AppPageScaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            Column {
                AppTopBar(
                    title = stringResource(titleRes),
                    backEnabled = state.page != VectorPage.Editor || !state.busy,
                    onBack = { Intent.Back.emit() },
                    actions = {
                        when (state.page) {
                            VectorPage.Profiles -> IconButton(
                                enabled = !state.busy,
                                onClick = { Intent.OpenEditor().emit() },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.vector_add_endpoint),
                                )
                            }

                            VectorPage.Editor -> TextButton(
                                enabled = !state.busy,
                                onClick = { Intent.Save.emit() },
                            ) {
                                Text(text = stringResource(R.string.vector_verify_save))
                            }

                            VectorPage.Recall -> IconButton(
                                enabled = !state.busy,
                                onClick = { Intent.ShowHelpDialog.emit() },
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                    contentDescription = stringResource(
                                        R.string.settings_world_book_help_title,
                                    ),
                                )
                            }
                        }
                    },
                )
                if (state.busy) {
                    PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) { paddingValues ->
        RpLazyColumn(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(pageCanvasColor()),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 12.dp,
                end = 18.dp,
                bottom = bottomInset + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.failure?.let { failure ->
                item(key = "vector_failure_banner") {
                    VectorFailureCard(message = stringResource(failure.vectorFailureLabel()))
                }
            }
            when (state.page) {
                VectorPage.Profiles -> profileItems(state = state, emit = emit)
                VectorPage.Editor -> endpointItems(state = state, emit = emit)
                VectorPage.Recall -> worldBookSettingsItems(state = state, emit = emit)
            }
        }
    }
}

/** 渲染纯向量化 API 端点管理列表，空态与卡片风格对齐对话模型及 MCP 管理页。 */
private fun LazyListScope.profileItems(
    state: Normal,
    emit: Intent.() -> Unit,
) {
    // 加载过程中暂不展示空态，避免把尚未返回的列表误认为未配置。
    if (state.profiles.isEmpty() && !state.busy) {
        item(key = "vector_profiles_empty") {
            EmptyVectorProfilesCard(
                enabled = !state.busy,
                onCreate = { Intent.OpenEditor().emit() },
            )
        }
        return
    }
    items(
        items = state.profiles,
        key = { item -> "vector_profile_${item.id}" },
    ) { profile ->
        VectorProfileCard(
            profile = profile,
            enabled = !state.busy,
            emit = emit,
        )
    }
}

/** 暂无向量化端点时的居中引导卡片。 */
@Composable
private fun EmptyVectorProfilesCard(
    enabled: Boolean,
    onCreate: () -> Unit,
) {
    // 空列表保留添加入口，首次配置无需先选择默认服务。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.ScatterPlot,
                size = 54.dp,
                contentColor = AccentEmeraldColor,
                containerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            )
            Text(
                text = stringResource(R.string.vector_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.vector_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            PageButton(
                onClick = onCreate,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.vector_add_endpoint))
            }
        }
    }
}

/** 单个向量化端点摘要卡片，采用与模型配置、MCP 服务器一致的卡片层次与操作栏。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VectorProfileCard(
    profile: VectorProfileItem,
    enabled: Boolean,
    emit: Intent.() -> Unit,
) {
    val verified = profile.dimension != null
    val activeAccent = if (verified) AccentEmeraldColor else MaterialTheme.colorScheme.error
    val borderColor = when {
        !verified -> MaterialTheme.colorScheme.error.copy(alpha = 0.42f)
        profile.selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = enabled) {
                Intent.OpenEditor(profile.id).emit()
            },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (profile.selected || !verified) 1.dp else 0.6.dp,
            color = borderColor,
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 首行展示端点图标、名称、模型与当前默认标识。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.ScatterPlot,
                    size = 42.dp,
                    contentColor = activeAccent,
                    containerColor = activeAccent.copy(alpha = 0.14f),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = profile.model,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (profile.selected) {
                    RpTagPill(text = stringResource(R.string.prompt_status_default))
                }
            }

            // 次行以状态胶囊展示测试维度或重测警告。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VectorStatusPill(
                    text = if (profile.dimension != null) {
                        stringResource(R.string.vector_verified, profile.dimension)
                    } else {
                        stringResource(R.string.vector_retest)
                    },
                    color = activeAccent,
                )
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
            )

            // 底部快捷操作区：左侧操作胶囊支持小屏换行，右侧保留删除入口。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!profile.selected) {
                        VectorActionPill(
                            icon = Icons.Rounded.CheckCircle,
                            label = stringResource(R.string.vector_set_default),
                            enabled = enabled && verified,
                            emphasized = true,
                            onClick = { Intent.SelectDefault(profile.id).emit() },
                        )
                    }
                    VectorActionPill(
                        icon = Icons.Rounded.Edit,
                        label = stringResource(R.string.edit),
                        enabled = enabled,
                        emphasized = false,
                        onClick = { Intent.OpenEditor(profile.id).emit() },
                    )
                    VectorActionPill(
                        icon = Icons.Rounded.ContentCopy,
                        label = stringResource(R.string.copy),
                        enabled = enabled,
                        emphasized = false,
                        onClick = { Intent.OpenEditor(profile.id, duplicate = true).emit() },
                    )
                }
                IconButton(
                    onClick = { Intent.Delete(profile.id).emit() },
                    enabled = enabled,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** 统一的世界书全局设置页面：上方为 Token 预算配置，下方为语义召回与缓存维护。 */
private fun LazyListScope.worldBookSettingsItems(
    state: Normal,
    emit: Intent.() -> Unit,
) {
    val available = !state.busy && state.dimension != null
    item(key = "worldbook_budget_header") {
        RpSectionHeader(title = stringResource(R.string.world_info_budget_section))
    }
    item(key = "worldbook_budget_card") {
        WorldBookBudgetCard(budget = state.budget, emit = emit)
    }

    item(key = "worldbook_recall_header") {
        RpSectionHeader(title = stringResource(R.string.vector_recall))
    }
    item(key = "worldbook_recall_model_and_switches") {
        RpSettingsGroup {
            RpSettingsTile(
                title = stringResource(R.string.vector_default_api),
                icon = Icons.Rounded.ScatterPlot,
                iconColor = AccentEmeraldColor,
                iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
                enabled = !state.busy,
                onClick = { Intent.SwitchPage.emit() },
                trailing = { VectorChevron() },
            )
            RpSettingsDivider()
            // 聊天语义召回与保存时自动索引各自独立授权，互不隐式开启。
            RpSettingsSwitchTile(
                title = stringResource(R.string.vector_enable),
                icon = Icons.Rounded.AutoAwesome,
                iconColor = AccentVioletColor,
                iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
                checked = state.enabled,
                enabled = available,
                onCheckedChange = { Intent.Toggle.emit() },
            )
            RpSettingsDivider()
            RpSettingsSwitchTile(
                title = stringResource(R.string.vector_auto),
                icon = Icons.Rounded.Sync,
                iconColor = AccentSkyColor,
                iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
                checked = state.autoIndex,
                enabled = available,
                onCheckedChange = { Intent.ToggleAutoIndex.emit() },
            )
        }
    }

    item(key = "worldbook_recall_params_header") {
        RpSectionHeader(title = stringResource(R.string.vector_recall_params_section))
    }
    item(key = "worldbook_recall_params_card") {
        RpSettingsGroup {
            RpSettingsValueTile(
                icon = Icons.Rounded.Forum,
                iconColor = AccentIndigoColor,
                iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
                title = stringResource(R.string.vector_recent),
                value = state.recent.toString(),
                enabled = !state.busy,
                onClick = { Intent.ShowNumericDialog(VectorRecallParameter.Recent).emit() },
            )
            RpSettingsDivider()
            RpSettingsValueTile(
                icon = Icons.Rounded.Tune,
                iconColor = AccentBlueColor,
                iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
                title = stringResource(R.string.vector_threshold),
                value = String.format(Locale.US, "%.2f", state.threshold),
                enabled = !state.busy,
                onClick = { Intent.ShowNumericDialog(VectorRecallParameter.Threshold).emit() },
            )
            RpSettingsDivider()
            RpSettingsValueTile(
                icon = Icons.Rounded.Numbers,
                iconColor = AccentVioletColor,
                iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
                title = stringResource(R.string.vector_limit),
                value = state.limit.toString(),
                enabled = !state.busy,
                onClick = { Intent.ShowNumericDialog(VectorRecallParameter.Limit).emit() },
            )
        }
    }

    item(key = "worldbook_maintenance_header") {
        RpSectionHeader(title = stringResource(R.string.vector_maintenance_section))
    }
    item(key = "worldbook_maintenance_card") {
        RpSettingsGroup {
            RpSettingsTile(
                icon = Icons.Rounded.DeleteOutline,
                iconColor = MaterialTheme.colorScheme.error,
                iconContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                title = stringResource(R.string.vector_reset),
                enabled = available,
                onClick = { Intent.Reset.emit() },
                trailing = { VectorChevron() },
            )
        }
    }
}

/** 世界书 Token 预算设置卡片，整合上下文占比滑块、固定上限弹窗与溢出提醒。 */
@Composable
private fun WorldBookBudgetCard(
    budget: VectorWorldBookBudgetState,
    emit: Intent.() -> Unit,
) {
    // 上限为零时仅使用比例预算，避免将零显示成完全禁用。
    val capLabel = if (budget.budgetCap == 0) {
        stringResource(R.string.settings_world_info_cap_unlimited)
    } else {
        "${budget.budgetCap} ${stringResource(R.string.tokens)}"
    }
    RpSettingsGroup {
        RpPercentageSlider(
            title = stringResource(R.string.world_info_context_percent),
            value = budget.budgetPercent,
            onValueChange = { value -> Intent.ChangeBudgetPercent(value).emit() },
            modifier = Modifier.padding(
                start = 16.dp,
                top = 14.dp,
                end = 16.dp,
                bottom = 8.dp,
            ),
        )
        RpSettingsDivider(startIndent = false)
        RpSettingsValueTile(
            icon = Icons.Rounded.Numbers,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.world_info_budget_cap),
            value = capLabel,
            onClick = { Intent.ShowNumericDialog(VectorRecallParameter.BudgetCap).emit() },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Book,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.world_info_overflow_alert),
            checked = budget.overflowAlert,
            onCheckedChange = { enabled -> Intent.ToggleBudgetOverflowAlert(enabled).emit() },
        )
    }
}

/** 向量化端点表单，新建时提供平台预设与常用模型快捷选项，编辑已有配置直接展示字段。 */
private fun LazyListScope.endpointItems(
    state: Normal,
    emit: Intent.() -> Unit,
) {
    val form = state.form
    // 预设模板仅在新建向量化端点时展示，避免修改或复制已有配置时造成干扰。
    if (state.isCreating) {
        item(key = "endpoint_presets") {
            VectorPresetsSection(
                selectedPreset = state.activePreset,
                enabled = !state.busy,
                emit = emit,
            )
        }
    }
    item(key = "endpoint_basic_header") {
        RpSectionHeader(title = stringResource(R.string.basic_info))
    }
    item(key = "endpoint_basic_card") {
        RpPanel {
            EndpointField(
                value = form.name,
                label = R.string.name,
                field = VectorField.Name,
                busy = state.busy,
                emit = emit,
            )
            EndpointField(
                value = form.url,
                label = R.string.base_url,
                field = VectorField.Url,
                busy = state.busy,
                emit = emit,
            )
            state.address?.let { address ->
                Text(
                    text = address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // 新建模式命中含多个推荐模型的平台预设时，紧贴模型输入框提供一键切换标签。
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EndpointField(
                    value = form.model,
                    label = R.string.model_name,
                    field = VectorField.Model,
                    busy = state.busy,
                    emit = emit,
                )
                if (state.isCreating && state.activePreset.suggestedModels.size > 1) {
                    SuggestedModelChipsRow(
                        models = state.activePreset.suggestedModels,
                        selectedModel = form.model.trim(),
                        enabled = !state.busy,
                        onSelect = { model -> Intent.SelectSuggestedModel(model).emit() },
                    )
                }
            }
            EndpointField(
                value = form.dimensions,
                label = R.string.vector_dimensions,
                field = VectorField.Dimensions,
                busy = state.busy,
                emit = emit,
            )
        }
    }

    item(key = "endpoint_auth_header") {
        RpSectionHeader(title = stringResource(R.string.mcp_auth_and_headers_section))
    }
    item(key = "endpoint_auth_card") {
        // 只展示绑定状态，已保存的请求头没有反向填充入口。
        val statusRes = when (state.credentials) {
            CredentialState.Empty -> R.string.credential_not_set
            CredentialState.Saved -> R.string.credential_set
            CredentialState.Clear -> R.string.credential_clear_on_save
            CredentialState.Replace -> R.string.credential_replace_on_save
        }
        val keyAccent = when (state.credentials) {
            CredentialState.Saved -> AccentEmeraldColor
            CredentialState.Replace -> AccentBlueColor
            CredentialState.Clear -> AccentAmberColor
            CredentialState.Empty -> MaterialTheme.colorScheme.primary
        }
        RpSettingsGroup {
            RpSettingsTile(
                title = stringResource(R.string.tool_settings_auth_mode),
                subtitle = stringResource(statusRes),
                icon = Icons.Rounded.Key,
                iconColor = keyAccent,
                iconContainerColor = keyAccent.copy(alpha = 0.14f),
                enabled = !state.busy && state.address != null,
                onClick = { Intent.EditCredentials.emit() },
                trailing = { VectorChevron() },
            )
            if (!state.dirty && state.dimension != null) {
                RpSettingsDivider(startIndent = false)
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    VectorStatusPill(
                        text = stringResource(R.string.vector_verified, state.dimension),
                        color = AccentEmeraldColor,
                    )
                }
            }
        }
    }
}

/** 新建向量化端点时的平台预设选择栏，视觉风格与对话模型配置页预设栏保持一致。 */
@Composable
private fun VectorPresetsSection(
    selectedPreset: VectorProviderPreset,
    enabled: Boolean,
    emit: Intent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RpSectionHeader(title = stringResource(R.string.quick_presets))
        // 横向滚动展示全部内置平台，兼容小屏设备且不挤占表单主视图。
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
        ) {
            items(
                items = VectorProviderPreset.entries,
                key = { preset -> preset.name },
            ) { preset ->
                val label = preset.labelRes?.let { resId -> stringResource(resId) }
                    ?: preset.fallbackLabel
                PageFilterChip(
                    selected = preset == selectedPreset,
                    enabled = enabled,
                    onClick = {
                        Intent.ApplyPreset(
                            preset = preset,
                            defaultName = if (preset == VectorProviderPreset.Custom) "" else label,
                        ).emit()
                    },
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = preset.presetIcon(),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.7f,
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

/** 展示当前平台预设的常用向量模型快捷选项，支持一键切换模型标识。 */
@Composable
private fun SuggestedModelChipsRow(
    models: List<String>,
    selectedModel: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.vector_preset_models_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 长模型名采用横向滚动展示，避免窄屏折行遮挡表单。
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
        ) {
            items(
                items = models,
                key = { model -> model },
            ) { model ->
                PageFilterChip(
                    selected = model == selectedModel,
                    enabled = enabled,
                    onClick = { onSelect(model) },
                    label = {
                        Text(
                            text = model,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.7f,
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

/** 将平台预设映射为对应的 Material 图标。 */
private fun VectorProviderPreset.presetIcon(): ImageVector = when (this) {
    VectorProviderPreset.OpenAI -> Icons.Rounded.SmartToy
    VectorProviderPreset.SiliconFlow -> Icons.Rounded.Memory
    VectorProviderPreset.OpenRouter -> Icons.Rounded.Hub
    VectorProviderPreset.DashScope -> Icons.Rounded.Cloud
    VectorProviderPreset.Zhipu -> Icons.Rounded.AutoAwesome
    VectorProviderPreset.Mistral -> Icons.Rounded.Bolt
    VectorProviderPreset.Ollama -> Icons.Rounded.Computer
    VectorProviderPreset.Custom -> Icons.Rounded.Dns
}

@Composable
private fun EndpointField(
    value: String,
    @StringRes label: Int,
    field: VectorField,
    busy: Boolean,
    emit: Intent.() -> Unit,
) {
    // 地址字段沿用 URI 输入方式，其他字段根据内容选择键盘。
    val keyboardType = when (field) {
        VectorField.Url -> KeyboardType.Uri
        VectorField.Dimensions -> KeyboardType.Number
        VectorField.Model, VectorField.Name -> KeyboardType.Text
    }
    val shape = RoundedCornerShape(12.dp)
    PageOutlinedTextField(
        value = value,
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .generalContentBackground(shape = shape, hasLabel = true),
        onValueChange = { text -> Intent.Edit(field, text).emit() },
        label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        singleLine = true,
        shape = shape,
    )
}

@Composable
private fun VectorFailureCard(message: String) {
    // 错误信息保留在设置区域，便于对照当前连接修改参数。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
        ),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun VectorStatusPill(
    text: String,
    color: Color,
) {
    // 状态色同时用于圆点和底色，文字保留可读的状态说明。
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = color, shape = CircleShape),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun VectorActionPill(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    // 区分主要操作与次要操作，禁用时仍保留按钮的布局位置。
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (emphasized) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun VectorChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
        modifier = Modifier.size(18.dp),
    )
}

@Composable
private fun DialogSwitch(
    state: Normal,
    emit: Intent.() -> Unit,
) {
    val dismiss = { Intent.Dismiss.emit() }
    val confirm = { Intent.Confirm.emit() }
    // 确认时再次展示实际地址，避免把授权授予编辑前的服务。
    when (val dialog = state.dialog) {
        VectorDialog.Help -> WorldBookSettingsHelpDialog(
            current = state.current,
            onDismiss = dismiss,
        )

        VectorDialog.Credentials -> CredentialsDialog(emit = emit)
        is VectorDialog.EditNumeric -> VectorNumericDialog(dialog = dialog, emit = emit)
        is VectorDialog.Consent -> AppConfirmDialog(
            title = stringResource(R.string.vector_enable),
            message = stringResource(R.string.vector_consent, dialog.address),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        is VectorDialog.AutoConsent -> AppConfirmDialog(
            title = stringResource(R.string.vector_auto),
            message = stringResource(R.string.vector_auto_consent, dialog.address),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        is VectorDialog.Select -> AppConfirmDialog(
            title = stringResource(R.string.vector_set_default),
            message = stringResource(
                R.string.vector_switch,
                dialog.name,
                dialog.affectedBooks,
                dialog.address,
            ),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        is VectorDialog.Delete -> AppDangerDialog(
            title = stringResource(R.string.delete),
            message = stringResource(R.string.vector_delete, dialog.name),
            confirmText = stringResource(R.string.delete),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        VectorDialog.Replace -> AppConfirmDialog(
            title = stringResource(R.string.vector_verify_save),
            message = stringResource(R.string.vector_replace),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        VectorDialog.Reset -> AppDangerDialog(
            title = stringResource(R.string.vector_reset),
            message = stringResource(R.string.vector_reset_message),
            confirmText = stringResource(R.string.reset),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        VectorDialog.Discard -> AppConfirmDialog(
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            onDismissRequest = dismiss,
            onConfirm = confirm,
        )

        null -> Unit
    }
}

/** 展示世界书预算规则、当前默认向量化 API 状态与召回参数的说明弹窗。 */
@Composable
private fun WorldBookSettingsHelpDialog(
    current: VectorProfileItem?,
    onDismiss: () -> Unit,
) {
    // 汇总当前默认向量化端点状态，避免将多行摘要直接挂在设置项下方。
    val defaultApiSummary = current?.let { profile ->
        if (profile.dimension != null) {
            stringResource(
                R.string.settings_vector_summary_verified,
                profile.name,
                profile.model,
                profile.dimension,
            )
        } else {
            stringResource(R.string.settings_vector_summary_retest, profile.name)
        }
    } ?: stringResource(R.string.vector_authorize)
    AppDialogScaffold(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_world_book_help_title),
        badgeIcon = Icons.AutoMirrored.Rounded.HelpOutline,
        badgeTone = DialogBadgeTone.Primary,
        compactHeader = true,
        scrollableContent = true,
        confirmText = stringResource(R.string.close),
        dismissText = null,
        onConfirm = onDismiss,
        onDismiss = null,
    ) {
        // 按设置页分区纵向展示预算规则、向量化端点与召回参数说明，便于对照查看。
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WorldBookHelpSectionCard(title = stringResource(R.string.world_info_budget_section)) {
                Text(
                    text = stringResource(R.string.world_info_budget_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                )
                WorldBookHelpEntry(
                    title = stringResource(R.string.world_info_context_percent),
                    description = stringResource(R.string.world_info_context_percent_helper),
                )
                WorldBookHelpEntry(
                    title = stringResource(R.string.world_info_budget_cap),
                    description = stringResource(R.string.world_info_budget_cap_helper),
                )
            }
            WorldBookHelpSectionCard(title = stringResource(R.string.vector_recall)) {
                WorldBookHelpEntry(
                    title = stringResource(R.string.vector_default_api),
                    description = defaultApiSummary,
                )
            }
            WorldBookHelpSectionCard(
                title = stringResource(R.string.vector_recall_params_section),
            ) {
                WorldBookHelpEntry(
                    title = stringResource(R.string.vector_recent),
                    description = stringResource(R.string.vector_recent_desc),
                )
                WorldBookHelpEntry(
                    title = stringResource(R.string.vector_threshold),
                    description = stringResource(R.string.vector_threshold_desc),
                )
                WorldBookHelpEntry(
                    title = stringResource(R.string.vector_limit),
                    description = stringResource(R.string.vector_limit_desc),
                )
            }
        }
    }
}

/** 说明弹窗中的分区卡片，提供柔和表面底色与清晰层次。 */
@Composable
private fun WorldBookHelpSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 弹窗内部卡片复用 AppSurface，自动跟随透明弹窗外观设置。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

/** 说明弹窗中的单个配置项解释行，以标题和副文本分层呈现。 */
@Composable
private fun WorldBookHelpEntry(
    title: String,
    description: String,
) {
    // 解释文字独占一行，长说明不会挤压配置名称。
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun VectorNumericDialog(
    dialog: VectorDialog.EditNumeric,
    emit: Intent.() -> Unit,
) {
    // 预算上限与召回参数共用编辑器，取值范围由当前参数决定。
    val parameter = dialog.parameter
    val titleRes = when (parameter) {
        VectorRecallParameter.BudgetCap -> R.string.world_info_budget_cap
        VectorRecallParameter.Recent -> R.string.vector_recent
        VectorRecallParameter.Threshold -> R.string.vector_threshold
        VectorRecallParameter.Limit -> R.string.vector_limit
    }
    val subtitleRes = when (parameter) {
        VectorRecallParameter.BudgetCap -> R.string.world_info_budget_cap_helper
        VectorRecallParameter.Recent -> R.string.vector_recent_desc
        VectorRecallParameter.Threshold -> R.string.vector_threshold_desc
        VectorRecallParameter.Limit -> R.string.vector_limit_desc
    }
    val sliderConfig = if (parameter == VectorRecallParameter.Threshold) {
        SliderConfig(
            range = 0.00f..1.00f,
            step = 0.05f,
            minLabel = stringResource(R.string.vector_threshold_min_label),
            maxLabel = stringResource(R.string.vector_threshold_max_label),
        )
    } else {
        null
    }
    val quickOptions = when (parameter) {
        VectorRecallParameter.BudgetCap -> listOf(
            NumericEditQuickOption(
                label = stringResource(R.string.settings_world_info_cap_unlimited),
                value = "0",
            ),
            NumericEditQuickOption(label = "2048", value = "2048"),
            NumericEditQuickOption(label = "4096", value = "4096"),
            NumericEditQuickOption(label = "8192", value = "8192"),
        )

        VectorRecallParameter.Recent -> listOf(
            NumericEditQuickOption(label = "1", value = "1"),
            NumericEditQuickOption(label = "2", value = "2"),
            NumericEditQuickOption(label = "4", value = "4"),
            NumericEditQuickOption(label = "6", value = "6"),
        )

        VectorRecallParameter.Threshold -> listOf(
            NumericEditQuickOption(label = "0.45", value = "0.45"),
            NumericEditQuickOption(label = "0.60", value = "0.60"),
            NumericEditQuickOption(label = "0.75", value = "0.75"),
        )

        VectorRecallParameter.Limit -> listOf(
            NumericEditQuickOption(label = "3", value = "3"),
            NumericEditQuickOption(label = "5", value = "5"),
            NumericEditQuickOption(label = "10", value = "10"),
            NumericEditQuickOption(label = "20", value = "20"),
        )
    }
    NumericEditDialog(
        title = stringResource(titleRes),
        subtitle = stringResource(subtitleRes),
        value = dialog.draftValue,
        decimalInput = parameter == VectorRecallParameter.Threshold,
        sliderConfig = sliderConfig,
        quickOptions = quickOptions,
        onValueChange = { text -> Intent.ChangeNumericDraft(text).emit() },
        onConfirm = { Intent.ConfirmNumericDialog.emit() },
        onDismiss = { Intent.Dismiss.emit() },
    )
}

@Composable
private fun CredentialsDialog(emit: Intent.() -> Unit) {
    // 一次性输入不用 rememberSaveable，避免密钥进入系统保存的页面状态。
    var key by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    val shape = RoundedCornerShape(12.dp)
    AppConfirmDialog(
        title = stringResource(R.string.tool_settings_auth_mode),
        message = stringResource(R.string.vector_credentials),
        onDismissRequest = { Intent.Dismiss.emit() },
        onConfirm = { Intent.Bind(key, headers).emit() },
    ) {
        PageOutlinedTextField(
            value = key,
            onValueChange = { key = it },
            singleLine = true,
            shape = shape,
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = shape, hasLabel = true),
            label = { Text(stringResource(R.string.api_key)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        PageOutlinedTextField(
            value = headers,
            onValueChange = { headers = it },
            minLines = 2,
            maxLines = 6,
            shape = shape,
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = shape, hasLabel = true),
            label = { Text(stringResource(R.string.custom_headers_editor_title)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun VectorSettingsRecallPreview() {
    // 预览同时显示预算和召回设置，检查同一页面内两组参数的层级。
    AppTheme(dynamicColor = false) {
        VectorSettingsLayout(
            uiState = Normal(
                page = VectorPage.Recall,
                current = VectorProfileItem(
                    id = "1",
                    name = "OpenAI",
                    model = "text-embedding-3-small",
                    dimension = 1536,
                    selected = true,
                ),
                budget = VectorWorldBookBudgetState(
                    budgetPercent = 25,
                    budgetCap = 2048,
                    overflowAlert = true,
                ),
                dimension = 1536,
                enabled = true,
            ),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun VectorSettingsProfilesPreview() {
    val item = VectorProfileItem(
        id = "example",
        name = "Local Ollama",
        model = "bge-m3",
        dimension = 1024,
        selected = true,
    )
    AppTheme(dynamicColor = false) {
        VectorSettingsLayout(
            uiState = Normal(page = VectorPage.Profiles, profiles = listOf(item)),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun VectorSettingsEditorPreview() {
    // 用预设的默认地址与模型展示新建配置时的表单初值。
    AppTheme(dynamicColor = false) {
        VectorSettingsLayout(
            uiState = Normal(
                page = VectorPage.Editor,
                isCreating = true,
                activePreset = VectorProviderPreset.SiliconFlow,
                form = VectorForm(
                    name = "SiliconFlow",
                    url = VectorProviderPreset.SiliconFlow.baseUrl,
                    model = VectorProviderPreset.SiliconFlow.defaultModel,
                ),
                address = "https://api.siliconflow.cn/v1/embeddings",
            ),
            emit = {},
        )
    }
}
