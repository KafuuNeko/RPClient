package me.kafuuneko.rpclient.feature.characterlist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.characterlist.model.CharacterListItem
import me.kafuuneko.rpclient.feature.characterlist.presentation.CharacterImportStage
import me.kafuuneko.rpclient.feature.characterlist.presentation.CharacterListDialogState
import me.kafuuneko.rpclient.feature.characterlist.presentation.CharacterListLoadState
import me.kafuuneko.rpclient.feature.characterlist.presentation.CharacterListUiIntent
import me.kafuuneko.rpclient.feature.characterlist.presentation.CharacterListUiState
import me.kafuuneko.rpclient.libs.character.CharacterCardExportFormat
import me.kafuuneko.rpclient.ui.dialog.AppActionItem
import me.kafuuneko.rpclient.ui.dialog.AppActionListDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.AppWarningDialog
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.theme.CharacterAccentColors
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionActions
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionIndicator
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpEmptyStateCard
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpTagRow
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.PageButton as Button
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton as OutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField as OutlinedTextField

/** 角色列表页 Compose 入口，包含搜索、选择及导入导出操作。 */
@Composable
fun CharacterListLayout(
    uiState: CharacterListUiState,
    emit: CharacterListUiIntent.() -> Unit,
) {
    BackHandler(enabled = uiState is CharacterListUiState.Normal) {
        CharacterListUiIntent.Back.emit()
    }
    when (uiState) {
        CharacterListUiState.None -> Unit
        is CharacterListUiState.Finished -> CharacterListLayout(
            uiState = uiState.previous,
            emit = {})

        is CharacterListUiState.Normal -> CharacterListNormal(uiState, emit)
    }
}

@Composable
private fun CharacterListNormal(
    state: CharacterListUiState.Normal,
    emit: CharacterListUiIntent.() -> Unit,
) {
    // 保持列表状态，选择模式切换时只更新操作区和卡片尾部。
    val listState = rememberLazyListState()
    val avatarSizePx = with(LocalDensity.current) { 54.dp.roundToPx() }
    LaunchedEffect(key1 = listState, key2 = state.characters, key3 = avatarSizePx) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo
                .mapNotNull { lazyListItemInfo -> lazyListItemInfo.key as? Long }
                .toSet()
        }
            .distinctUntilChanged()
            .collect { visibleIds ->
                CharacterListUiIntent.VisibleCharactersChanged(
                    characterIds = visibleIds,
                    targetSizePx = avatarSizePx,
                ).emit()
            }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        val selectionMode = state.selectedCharacterIds.isNotEmpty()
        val allVisibleSelected = state.characters.isNotEmpty() &&
            state.characters.all { it.id in state.selectedCharacterIds }
        AppTopBar(
            title = if (selectionMode) {
                stringResource(R.string.selected_count, state.selectedCharacterIds.size)
            } else {
                stringResource(R.string.character_manager)
            },
            onBack = {
                if (selectionMode) {
                    CharacterListUiIntent.ClearCharacterSelection.emit()
                } else {
                    CharacterListUiIntent.Back.emit()
                }
            },
            actions = {
                if (selectionMode) {
                    BatchSelectionActions(
                        allSelected = allVisibleSelected,
                        canSelectAll = state.characters.isNotEmpty(),
                        enabled = state.loadState == CharacterListLoadState.None,
                        onToggleAll = { CharacterListUiIntent.ToggleVisibleCharacterSelection.emit() },
                        onDelete = { CharacterListUiIntent.DeleteSelectedCharactersClick.emit() },
                        exportDescription = stringResource(R.string.export_selected_characters_zip),
                        onExport = { CharacterListUiIntent.ExportSelectedCharactersClick.emit() },
                    )
                } else {
                    IconButton(
                        enabled = state.loadState == CharacterListLoadState.None,
                        onClick = { CharacterListUiIntent.ImportCharacterClick.emit() }) {
                        Icon(
                            imageVector = Icons.Rounded.FileDownload,
                            contentDescription = stringResource(R.string.import_character),
                        )
                    }
                    IconButton(
                        enabled = state.loadState == CharacterListLoadState.None,
                        onClick = { CharacterListUiIntent.CreateCharacter.emit() }) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.create_character),
                        )
                    }
                }
            },
        )
        val isIdle = state.loadState == CharacterListLoadState.None
        val hasCharacters = state.totalCharacterCount > 0
        val showSearch = hasCharacters || state.searchText.isNotBlank()
        RpLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 8.dp,
                end = 18.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 仅在已有角色卡或存在未清空检索词时展示搜索栏，空目录保持聚焦引导。
            if (showSearch) {
                item(key = "character_search") { SearchField(state.searchText, emit) }
            }
            item(key = "character_section_header") {
                RpSectionHeader(title = stringResource(R.string.all_characters))
            }
            if (!isIdle) {
                item(key = "character_loading") { LoadingRow(state.loadState) }
            } else if (!hasCharacters) {
                item(key = "character_empty") {
                    EmptyCharacterCard(
                        enabled = !selectionMode,
                        emit = emit,
                    )
                }
            } else if (state.characters.isEmpty()) {
                item(key = "character_search_empty") {
                    EmptyCharacterSearchCard(
                        onClearSearch = { CharacterListUiIntent.ChangeSearchText("").emit() },
                    )
                }
            }
            val characters = state.characters
            items(
                items = characters,
                key = { characterListItem -> characterListItem.id }) { character ->
                CharacterListCard(
                    character = character,
                    selectionMode = selectionMode,
                    bulkSelected = character.id in state.selectedCharacterIds,
                    enabled = state.loadState == CharacterListLoadState.None,
                    onClick = {
                        if (selectionMode) {
                            CharacterListUiIntent.ToggleCharacterSelection(character.id).emit()
                        } else {
                            CharacterListUiIntent.OpenCharacter(character.id).emit()
                        }
                    },
                    onLongClick = {
                        if (!selectionMode) {
                            CharacterListUiIntent.BeginCharacterSelection(character.id).emit()
                        }
                    },
                    onExport = {
                        CharacterListUiIntent.ExportCharacterClick(character.id).emit()
                    },
                )
            }
        }
    }
    DialogSwitch(state.dialogState, emit)
}

@Composable
private fun DialogSwitch(
    dialogState: CharacterListDialogState,
    emit: CharacterListUiIntent.() -> Unit,
) {
    // 低预算确认在单卡与批量场景复用同一策略入口
    when (dialogState) {
        CharacterListDialogState.None -> Unit
        is CharacterListDialogState.ExportFormatSelection -> CharacterExportFormatDialog(
            state = dialogState,
            emit = emit
        )

        is CharacterListDialogState.DeleteSelectedConfirm -> AppDangerDialog(
            onDismissRequest = { CharacterListUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_selected_items_title),
            message = pluralStringResource(
                R.plurals.character_batch_delete_message,
                dialogState.characterIds.size,
                dialogState.characterIds.size
            ),
            onConfirm = { CharacterListUiIntent.ConfirmDeleteSelectedCharacters.emit() },
        )

        is CharacterListDialogState.DeleteSelectedWithChatsConfirm -> AppDangerDialog(
            onDismissRequest = { CharacterListUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_character_with_chats_title),
            message = stringResource(R.string.delete_character_with_chats_message),
            confirmText = stringResource(R.string.delete_character_with_chats_confirm),
            onConfirm = { CharacterListUiIntent.ConfirmDeleteSelectedCharactersWithChats.emit() },
        )

        is CharacterListDialogState.LowEmbeddedLorebookBudgetConfirm -> {
            val importBudgetMessage = if (dialogState.affectedCharacterCount == 1) {
                stringResource(
                    R.string.low_world_book_budget_message,
                    dialogState.importedTokenBudget,
                )
            } else {
                stringResource(
                    R.string.batch_low_world_book_budget_message,
                    dialogState.affectedCharacterCount,
                    dialogState.importedTokenBudget,
                )
            }
            AppWarningDialog(
                onDismissRequest = {
                    CharacterListUiIntent.ImportCharacterWithOriginalLorebookBudget.emit()
                },
                title = stringResource(R.string.low_world_book_budget_title),
                message = importBudgetMessage,
                confirmText = stringResource(R.string.follow_global_budget),
                dismissText = stringResource(R.string.keep_imported_budget),
                onConfirm = {
                    CharacterListUiIntent.ImportCharacterWithGlobalLorebookBudget.emit()
                },
            )
        }
        // 结果统计属于可恢复页面状态，不使用易丢失的瞬时 Toast
        is CharacterListDialogState.BatchImportResult -> AppDialogScaffold(
            onDismissRequest = { CharacterListUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.batch_import_character_result_title),
            confirmText = stringResource(android.R.string.ok),
            dismissText = null,
            onConfirm = { CharacterListUiIntent.DismissDialog.emit() },
        ) {
            Text(
                text = stringResource(
                    R.string.batch_import_character_result_message,
                    dialogState.successCount,
                    dialogState.failureCount,
                ),
            )
        }
    }
}

/** 复用统一动作列表弹窗，选项点击后由 ViewModel 决定文件创建流程。 */
@Composable
private fun CharacterExportFormatDialog(
    state: CharacterListDialogState.ExportFormatSelection,
    emit: CharacterListUiIntent.() -> Unit
) {
    // 混合头像批次明确展示 JSON 回退规则，避免用户误以为所有条目都会包含图片。
    AppActionListDialog(
        onDismissRequest = { CharacterListUiIntent.DismissDialog.emit() },
        title = stringResource(R.string.character_export_format_title),
        subtitle = buildList {
            if (state.hasAvatar && state.hasCharactersWithoutAvatar) add(stringResource(R.string.character_export_png_fallback))
            state.regexGroups.forEach { group ->
                add(
                    stringResource(
                        R.string.regex_export_group,
                        group.name + " #" + group.id,
                        group.size
                    )
                )
            }
        }.joinToString("\n").ifEmpty { null },
        badgeIcon = Icons.Rounded.FileUpload,
        dismissText = stringResource(android.R.string.cancel),
        actions = listOf(
            AppActionItem(
                icon = Icons.Rounded.Image,
                title = stringResource(R.string.character_export_png),
                subtitle = stringResource(R.string.character_export_png_description),
                onClick = {
                    CharacterListUiIntent.ChooseExportFormat(CharacterCardExportFormat.Png).emit()
                }
            ),
            AppActionItem(
                icon = Icons.Rounded.Description,
                title = stringResource(R.string.character_export_json),
                subtitle = stringResource(R.string.character_export_json_description),
                onClick = {
                    CharacterListUiIntent.ChooseExportFormat(CharacterCardExportFormat.Json).emit()
                }
            )
        ).drop(if (state.hasAvatar) 0 else 1)
    )
}

@Preview(showBackground = true)
@Composable
private fun CharacterExportFormatDialogPreview() {
    // 混合批次预览同时检查回退说明与两种格式选项。
    AppTheme(dynamicColor = false) {
        CharacterExportFormatDialog(
            state = CharacterListDialogState.ExportFormatSelection(
                characterIds = listOf(1, 2),
                isArchive = true,
                hasCharactersWithoutAvatar = true
            ),
            emit = {}
        )
    }
}

@Composable
private fun SearchField(
    searchText: String,
    emit: CharacterListUiIntent.() -> Unit,
) {
    OutlinedTextField(
        modifier = Modifier
            .fillMaxWidth()
            .generalContentBackground(RoundedCornerShape(14.dp)),
        value = searchText,
        onValueChange = { CharacterListUiIntent.ChangeSearchText(it).emit() },
        placeholder = {
            Text(
                text = stringResource(R.string.search_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (searchText.isNotEmpty()) {
                IconButton(onClick = { CharacterListUiIntent.ChangeSearchText("").emit() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clear_search),
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun LoadingRow(loadState: CharacterListLoadState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(
            space = 12.dp,
            alignment = Alignment.CenterHorizontally
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator()
        // 普通列表加载与导出保持简洁，只有批量导入显示阶段计数
        if (loadState is CharacterListLoadState.Importing) {
            val messageRes = when (loadState.stage) {
                CharacterImportStage.Reading -> R.string.batch_import_character_reading_progress
                CharacterImportStage.Saving -> R.string.batch_import_character_saving_progress
            }
            Text(
                text = stringResource(
                    messageRes,
                    loadState.completedCount,
                    loadState.totalCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 本地尚无角色卡时的居中引导卡片，提供新建与导入双入口。 */
@Composable
private fun EmptyCharacterCard(
    enabled: Boolean,
    emit: CharacterListUiIntent.() -> Unit,
) {
    // 复用统一居中空态容器，主按钮引导新建，次按钮承接酒馆角色卡导入。
    RpEmptyStateCard(
        icon = Icons.Rounded.Person,
        title = stringResource(R.string.no_character_cards),
        subtitle = stringResource(R.string.no_character_cards_desc),
        actions = {
            Button(
                onClick = { CharacterListUiIntent.CreateCharacter.emit() },
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.create_character))
            }
            OutlinedButton(
                onClick = { CharacterListUiIntent.ImportCharacterClick.emit() },
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileDownload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.import_character))
            }
        },
    )
}

/** 搜索关键词无匹配结果时的提示卡片，提供一键清空搜索条件入口。 */
@Composable
private fun EmptyCharacterSearchCard(onClearSearch: () -> Unit) {
    // 与无角色卡空态明确区分，避免在已有数据时误导用户重新建卡。
    RpEmptyStateCard(
        icon = Icons.Rounded.SearchOff,
        title = stringResource(R.string.no_matching_characters),
        actions = {
            OutlinedButton(
                onClick = onClearSearch,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.clear_search))
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CharacterListCard(
    character: CharacterListItem,
    selectionMode: Boolean,
    bulkSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onExport: () -> Unit
) {
    // 仅批量选择中的条目使用选中色，普通打开不保留高亮。
    val highlighted = selectionMode && bulkSelected
    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (selectionMode) {
                    this.selected = bulkSelected
                    role = Role.Checkbox
                }
            }
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (highlighted) 1.dp else 0.5.dp,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(
                alpha = 0.20f
            ),
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarPreview(
                avatarText = character.avatarText,
                avatarColor = character.avatarColor,
                image = character.avatarImage,
                size = 58,
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = character.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (selectionMode) {
                            BatchSelectionIndicator(selected = bulkSelected)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.edit),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            IconButton(
                                onClick = onExport,
                                enabled = enabled,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FileUpload,
                                    contentDescription = stringResource(R.string.export_character),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = character.description.ifBlank { stringResource(R.string.no_description) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                RpTagRow(tags = character.tags, maxCount = 4)
            }
        }
    }
}

@Composable
private fun AvatarPreview(
    avatarText: String,
    avatarColor: Color,
    image: ImageBitmap?,
    size: Int,
) {
    AppSurface(
        modifier = Modifier.size(size.dp),
        shape = RoundedCornerShape(16.dp),
        color = avatarColor.copy(alpha = 0.14f),
        border = BorderStroke(width = 0.5.dp, color = avatarColor.copy(alpha = 0.30f)),
    ) {
        if (image == null) {
            RpAvatar(
                text = avatarText,
                color = avatarColor,
                modifier = Modifier.size(size.dp),
                shape = RoundedCornerShape(16.dp),
            )
        } else {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier
                    .size(size.dp)
                    .clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun CharacterListLayoutPreview() {
    AppTheme(dynamicColor = false) {
        CharacterListLayout(
            uiState = CharacterListUiState.Normal(
                characters = listOf(
                    element = CharacterListItem(
                        id = 1L,
                        name = "Character",
                        tags = listOf("Tag"),
                        description = "Description",
                        avatarText = "C",
                        avatarColor = CharacterAccentColors.first(),
                    ),
                ),
            ),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 640, showBackground = true)
@Composable
private fun CharacterListEmptyPreview() {
    AppTheme(dynamicColor = false) {
        CharacterListLayout(
            uiState = CharacterListUiState.Normal(characters = emptyList()),
            emit = {},
        )
    }
}
