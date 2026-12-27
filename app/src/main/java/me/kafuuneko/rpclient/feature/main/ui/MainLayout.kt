package me.kafuuneko.rpclient.feature.main.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.main.presentation.MainDialogState
import me.kafuuneko.rpclient.feature.main.presentation.MainMemoryLimitField
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.search.SearchIndexState
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.AppInputDialog
import me.kafuuneko.rpclient.ui.dialog.AppSingleChoiceDialog
import me.kafuuneko.rpclient.ui.dialog.AppSingleChoiceOption
import me.kafuuneko.rpclient.ui.dialog.LoadingDialog
import me.kafuuneko.rpclient.ui.dialog.NumericEditDialog
import me.kafuuneko.rpclient.ui.dialog.NumericEditQuickOption
import me.kafuuneko.rpclient.ui.dialog.PrivacyNoticeDialog
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialog
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialogItem
import me.kafuuneko.rpclient.ui.dialog.SensitiveRiskConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.SensitiveRiskParagraph
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageOverlayHost
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/** 主页面 Compose 入口，承载首页聊天与故事列表以及全局设置概览。 */
@Composable
fun MainLayout(
    uiState: MainUiState,
    emit: MainUiIntent.() -> Unit,
) {
    BackHandler(enabled = uiState is MainUiState.Normal) {
        MainUiIntent.Back.emit()
    }
    when (uiState) {
        MainUiState.None -> Unit
        is MainUiState.Finished -> MainLayout(uiState = uiState.previous, emit = {})
        is MainUiState.Normal -> MainNormal(uiState, emit)
    }
}

@Composable
private fun MainNormal(
    uiState: MainUiState.Normal,
    emit: MainUiIntent.() -> Unit,
) {
    // 首页与设置概览离开组合时保留各自列表滚动位置，切回后自动恢复。
    val pageStateHolder = rememberSaveableStateHolder()
    AppPageScaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
        contentWindowInsets = WindowInsets(left = 0.dp),
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(pageCanvasColor(MaterialTheme.colorScheme.background)),
        ) {
            // 滚动内容单独记录为后景，悬浮底栏不会把后方卡片擦成壁纸。
            PageOverlayHost(
                content = {
                    pageStateHolder.SaveableStateProvider(uiState.selectedPage.name) {
                        when (uiState.selectedPage) {
                            MainPage.Home -> MainHomePage(uiState.homeState, emit)
                            MainPage.Settings -> MainSettingsPage(
                                state = uiState.settingsState,
                                emit = emit,
                            )
                        }
                    }
                },
                overlay = {
                    Box(Modifier.fillMaxSize()) {
                        val selectionState = uiState.homeState.activeSelection
                        val barModifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                            .navigationBarsPadding()
                        if (selectionState != null && uiState.selectedPage == MainPage.Home) {
                            MultiSelectBottomBar(
                                modifier = barModifier,
                                selectedCount = selectionState.selectedItems.size,
                                emit = emit,
                            )
                        } else {
                            MainBottomBar(
                                modifier = barModifier,
                                selectedPage = uiState.selectedPage,
                                emit = emit,
                            )
                        }
                    }
                },
            )
        }
    }

    DialogSwitch(
        dialogState = uiState.dialogState,
        settingsState = uiState.settingsState,
        searchIndexState = uiState.settingsState.searchIndexState.takeIf { uiState.selectedPage == MainPage.Settings },
        emit = emit,
    )
}

@Composable
private fun MainBottomBar(
    modifier: Modifier = Modifier,
    selectedPage: MainPage,
    emit: MainUiIntent.() -> Unit,
) {
    AppSurface(
        kind = PageSurfaceKind.BottomBar,
        modifier = modifier,
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainBottomBarItem(
                selected = selectedPage == MainPage.Home,
                onClick = { MainUiIntent.SelectPage(MainPage.Home).emit() },
                icon = Icons.Rounded.Home,
                label = stringResource(R.string.home),
                modifier = Modifier.weight(1f),
            )
            MainBottomBarItem(
                selected = selectedPage == MainPage.Settings,
                onClick = { MainUiIntent.SelectPage(MainPage.Settings).emit() },
                icon = Icons.Rounded.Settings,
                label = stringResource(R.string.settings),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MultiSelectBottomBar(
    modifier: Modifier = Modifier,
    selectedCount: Int,
    emit: MainUiIntent.() -> Unit,
) {
    AppSurface(
        kind = PageSurfaceKind.BottomBar,
        modifier = modifier,
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainBottomBarItem(
                selected = false,
                onClick = { MainUiIntent.ExitMultiSelect.emit() },
                icon = Icons.Rounded.Close,
                label = stringResource(R.string.cancel),
                modifier = Modifier.weight(1f),
            )
            MainBottomBarItem(
                selected = false,
                onClick = { MainUiIntent.ShowDeleteSelectedDialog.emit() },
                icon = Icons.Rounded.Delete,
                label = stringResource(R.string.delete),
                modifier = Modifier.weight(1f),
                enabled = selectedCount > 0,
            )
        }
    }
}

/** 按主页状态分发互斥弹窗，搜索维护窗口只在设置页展示。 */
@Composable
private fun DialogSwitch(
    dialogState: MainDialogState,
    settingsState: MainSettingsState,
    searchIndexState: SearchIndexState?,
    emit: MainUiIntent.() -> Unit,
) {
    // 索引进度仅由设置页展示，并与其他业务窗口互斥。
    when (dialogState) {
        MainDialogState.None -> SearchIndexProgressDialog(searchIndexState, emit)

        MainDialogState.PrivacyNotice -> PrivacyNoticeDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            onOpenDiscord = { MainUiIntent.OpenPrivacyNoticeDiscord.emit() },
            onOpenRepository = { MainUiIntent.OpenPrivacyNoticeRepository.emit() },
            isFirstLaunch = true,
        )

        MainDialogState.EnableSearchIndex -> AppConfirmDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.content_search_index_confirm_title),
            message = stringResource(R.string.content_search_index_confirm_message),
            onConfirm = { MainUiIntent.ConfirmEnableSearchIndex.emit() },
        )

        MainDialogState.DisableSearchIndex -> AppDangerDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.content_search_index_disable_confirm_title),
            message = stringResource(R.string.content_search_index_disable_confirm_message),
            confirmText = stringResource(R.string.confirm),
            onConfirm = { MainUiIntent.ConfirmDisableSearchIndex.emit() },
        )

        MainDialogState.EnableDebugMode -> SensitiveRiskConfirmDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.debug_mode_enable_confirm_title),
            subtitle = stringResource(R.string.debug_mode_enable_confirm_subtitle),
            paragraphs = listOf(
                SensitiveRiskParagraph(
                    text = stringResource(R.string.debug_mode_enable_confirm_risk_plaintext),
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = stringResource(R.string.debug_mode_enable_confirm_risk_sharing),
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = stringResource(R.string.debug_mode_enable_confirm_note_local),
                    highlighted = false,
                ),
            ),
            confirmText = stringResource(R.string.debug_mode_enable_confirm_action),
            onConfirm = { MainUiIntent.ConfirmEnableDebugMode.emit() },
        )

        is MainDialogState.DeleteSelectedItems -> AppDangerDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_selected_items_title),
            message = stringResource(
                R.string.delete_selected_items_message,
                dialogState.count,
            ),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            confirmEnabled = !dialogState.isDeleting,
            isConfirmLoading = dialogState.isDeleting,
            onConfirm = { MainUiIntent.ConfirmDeleteSelected.emit() },
        )

        is MainDialogState.RenameItem -> AppInputDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.rename),
            value = dialogState.title,
            onValueChange = { MainUiIntent.ChangeItemTitleDraft(it).emit() },
            label = stringResource(R.string.title),
            confirmText = stringResource(R.string.confirm),
            dismissText = stringResource(R.string.cancel),
            confirmEnabled = dialogState.title.isNotBlank() && !dialogState.isSaving,
            isConfirmLoading = dialogState.isSaving,
            onConfirm = { MainUiIntent.ConfirmItemRename.emit() },
        )

        MainDialogState.SelectProvider -> {
            val available = settingsState.providerState as? MainProviderSettingsState.Available
            if (available != null) {
                ProviderPickerDialog(
                    onDismissRequest = { MainUiIntent.DismissDialog.emit() },
                    providers = available.providers.map { provider ->
                        ProviderPickerDialogItem(
                            id = provider.id,
                            name = provider.name,
                            providerType = provider.providerType,
                            model = provider.model,
                            isEnabled = provider.isEnabled,
                            isConfigured = provider.isConfigured,
                        )
                    },
                    selectedProviderId = available.selectedProviderId,
                    onSelect = { providerId -> MainUiIntent.SelectProvider(providerId).emit() },
                    manageText = stringResource(R.string.manage),
                    onManage = {
                        MainUiIntent.DismissDialog.emit()
                        MainUiIntent.OpenProviderManager.emit()
                    },
                )
            }
        }

        MainDialogState.SelectImpersonationOutput -> AppSingleChoiceDialog(
            onDismissRequest = { MainUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.user_writing_output_title),
            badgeIcon = Icons.Rounded.Edit,
            options = ImpersonationOutput.entries.map { choice ->
                AppSingleChoiceOption(
                    value = choice,
                    title = stringResource(choice.titleRes()),
                )
            },
            selectedValue = settingsState.experienceState.impersonationOutput,
            onSelect = { choice -> MainUiIntent.SelectImpersonationOutput(choice).emit() },
        )

        is MainDialogState.EditMemoryRecallLimit -> MemoryRecallLimitDialog(
            dialog = dialogState,
            emit = emit,
        )

        is MainDialogState.ImportChatCharacterSelection -> ImportChatCharacterDialog(
            state = dialogState,
            emit = emit,
        )
    }
}

@Composable
private fun MemoryRecallLimitDialog(
    dialog: MainDialogState.EditMemoryRecallLimit,
    emit: MainUiIntent.() -> Unit,
) {
    // 按当前编辑字段准备标题、说明与常用快捷额度选项。
    val title = when (dialog.field) {
        MainMemoryLimitField.MaxItems -> stringResource(R.string.memory_max_items)
        MainMemoryLimitField.MaxTokens -> stringResource(R.string.memory_max_tokens)
    }
    val subtitle = when (dialog.field) {
        MainMemoryLimitField.MaxItems -> stringResource(R.string.memory_max_items_helper)
        MainMemoryLimitField.MaxTokens -> stringResource(R.string.memory_max_tokens_helper)
    }
    val quickOptions = when (dialog.field) {
        MainMemoryLimitField.MaxItems -> listOf(
            NumericEditQuickOption("0", "0"),
            NumericEditQuickOption("3", "3"),
            NumericEditQuickOption("6", "6"),
            NumericEditQuickOption("12", "12"),
            NumericEditQuickOption("20", "20"),
        )

        MainMemoryLimitField.MaxTokens -> listOf(
            NumericEditQuickOption("0", "0"),
            NumericEditQuickOption("256", "256"),
            NumericEditQuickOption("512", "512"),
            NumericEditQuickOption("1024", "1024"),
            NumericEditQuickOption("2048", "2048"),
        )
    }
    NumericEditDialog(
        title = title,
        subtitle = subtitle,
        value = dialog.draft,
        decimalInput = false,
        quickOptions = quickOptions,
        onValueChange = { value -> MainUiIntent.ChangeMemoryRecallLimitDraft(value).emit() },
        onConfirm = { MainUiIntent.ConfirmMemoryRecallLimit.emit() },
        onDismiss = { MainUiIntent.DismissDialog.emit() },
    )
}

/** 维护进度来自应用级任务，旋转页面可恢复；关闭失败后仍能重试清理。 */
@Composable
private fun SearchIndexProgressDialog(index: SearchIndexState?, emit: MainUiIntent.() -> Unit) {
    // 只有构建允许取消，清理完成前不能再次开启或隐藏进度。
    when (index) {
        is SearchIndexState.Building -> LoadingDialog(
            title = stringResource(R.string.content_search_index_title),
            description = stringResource(R.string.content_search_index_building, index.processed),
            onCancel = { MainUiIntent.CancelSearchIndexBuild.emit() },
            cancelOnBackPress = true,
        )

        SearchIndexState.Preparing -> LoadingDialog(
            title = stringResource(R.string.content_search_index_title),
            description = stringResource(R.string.loading),
        )

        SearchIndexState.Cleaning -> LoadingDialog(
            title = stringResource(R.string.content_search_index_title),
            description = stringResource(R.string.content_search_index_cleaning),
        )

        SearchIndexState.CleanupFailed -> AppConfirmDialog(
            onDismissRequest = { MainUiIntent.Back.emit() },
            title = stringResource(R.string.content_search_index_title),
            message = stringResource(R.string.content_search_index_cleanup_failed),
            confirmText = stringResource(R.string.retry),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { MainUiIntent.RetrySearchIndexCleanup.emit() },
            properties = DialogProperties(dismissOnClickOutside = false),
        )

        else -> Unit
    }
}

@Composable
private fun MainBottomBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val targetContentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val targetContainerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        Color.Transparent
    }

    val contentColor by animateColorAsState(
        targetValue = targetContentColor,
        label = "bottomBarContentColor",
    )
    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        label = "bottomBarContainerColor",
    )

    Box(
        modifier = modifier
            .clickable(
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            )
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .background(containerColor, CircleShape)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
