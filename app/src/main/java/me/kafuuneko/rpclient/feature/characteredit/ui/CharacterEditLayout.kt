package me.kafuuneko.rpclient.feature.characteredit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.characteredit.model.CharacterEditForm
import me.kafuuneko.rpclient.feature.characteredit.model.CharacterLorebookItem
import me.kafuuneko.rpclient.feature.characteredit.model.CharacterProviderItem
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterEditDialogState
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterEditLoadState
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterEditMode
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterEditUiIntent
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterEditUiState
import me.kafuuneko.rpclient.feature.characteredit.presentation.CharacterPromptField
import me.kafuuneko.rpclient.libs.regex.RegexHostSummary
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.LoadingDialog
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.AppPromptEditorDialog
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.theme.CharacterAccentColors
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.BoundRegexGroupCard
import me.kafuuneko.rpclient.ui.widgets.DEFAULT_PROMPT_MACROS
import me.kafuuneko.rpclient.ui.widgets.DIALOGUE_EXAMPLE_MACROS
import me.kafuuneko.rpclient.ui.widgets.PageBackdrop
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpChipInputField
import me.kafuuneko.rpclient.ui.widgets.RpJsonCodeEditorField
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMacroActionBar
import me.kafuuneko.rpclient.ui.widgets.RpMarqueeText
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState
import me.kafuuneko.rpclient.utils.rememberPromptMacroOutputTransformation
import me.kafuuneko.rpclient.ui.widgets.PageButton as Button
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip as FilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton as OutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField as OutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpPanel as Panel

private enum class CharacterEditTab {
    Profile,

    Dialogue,

    Advanced
}

/** 角色创建与编辑页 Compose 入口，仅渲染状态并发送编辑意图。 */
@Composable
fun CharacterEditLayout(
    uiState: CharacterEditUiState,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    BackHandler(
        enabled = uiState is CharacterEditUiState.Normal,
        onBack = { CharacterEditUiIntent.Back.emit() })
    when (uiState) {
        CharacterEditUiState.None -> Unit
        is CharacterEditUiState.Finished -> CharacterEditLayout(
            uiState = uiState.previous,
            emit = {})

        is CharacterEditUiState.Normal -> {
            PageBackdrop(uiState.background) { CharacterEditNormal(uiState, emit) }
            DialogSwitch(uiState.dialogState, uiState.loadState, emit)
        }
    }
}

@Composable
private fun CharacterEditNormal(
    state: CharacterEditUiState.Normal,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    var selectedTab by rememberSaveable { mutableStateOf(CharacterEditTab.Profile) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = if (state.mode == CharacterEditMode.Create) {
                stringResource(R.string.create_character)
            } else {
                stringResource(R.string.edit_character_title)
            },
            onBack = { CharacterEditUiIntent.Back.emit() },
            actions = {
                TopBarSaveButton(mode = state.mode, loadState = state.loadState, emit = emit)
            },
        )
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 14.dp,
                end = 18.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.loadState == CharacterEditLoadState.Loading) {
                item { LoadingPanel() }
            } else {
                item {
                    HeroHeaderPanel(
                        form = state.form,
                        avatarImage = state.avatarImage,
                        availableLorebooks = state.availableLorebooks,
                        loadState = state.loadState,
                        emit = emit,
                    )
                }
                item {
                    CharacterEditTabBar(
                        selectedTab = selectedTab,
                        onTabSelected = { characterEditTab -> selectedTab = characterEditTab },
                    )
                }

                when (selectedTab) {
                    CharacterEditTab.Profile -> {
                        item { ProfileBasicPanel(state.form, emit) }
                        item { TagsPanel(state.form.tags, emit) }
                    }

                    CharacterEditTab.Dialogue -> {
                        item {
                            DialogueDefinitionPanel(
                                form = state.form,
                                emit = emit,
                            )
                        }
                        item {
                            FirstMessagesPanel(
                                firstMessages = state.form.firstMessages,
                                emit = emit,
                            )
                        }
                        item {
                            DialogueExamplesPanel(
                                form = state.form,
                                emit = emit,
                            )
                        }
                    }

                    CharacterEditTab.Advanced -> {
                        item {
                            AdvancedPanel(
                                form = state.form,
                                availableLorebooks = state.availableLorebooks,
                                availableProviders = state.availableProviders,
                                regexSummary = state.regexSummary,
                                emit = emit,
                            )
                        }
                    }
                }

                item { ActionPanel(mode = state.mode, loadState = state.loadState, emit = emit) }
            }
        }
    }

}

@Composable
private fun LoadingPanel() {
    Panel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading))
        }
    }
}

@Composable
private fun HeroHeaderPanel(
    form: CharacterEditForm,
    avatarImage: ImageBitmap?,
    availableLorebooks: List<CharacterLorebookItem>,
    loadState: CharacterEditLoadState,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    val boundLorebookName = remember(form.characterLorebookId, availableLorebooks) {
        availableLorebooks.firstOrNull { characterLorebookItem -> characterLorebookItem.id == form.characterLorebookId }?.name
    }

    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 18.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clickable(onClick = { CharacterEditUiIntent.PickAvatarClick.emit() }),
                ) {
                    AvatarPreview(
                        avatarText = form.avatarText(),
                        avatarColor = form.avatarColor(),
                        image = avatarImage,
                        size = 92,
                    )
                    AppSurface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(28.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        shadowElevation = 3.dp,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.change_avatar),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // 左右对称留白，避让右上角操作按钮列的同时保持居中视觉重心。
                RpMarqueeText(
                    text = form.name.ifBlank { stringResource(R.string.character) },
                    modifier = Modifier.padding(horizontal = 48.dp),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(
                        space = 8.dp,
                        alignment = Alignment.CenterHorizontally
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 48.dp),
                ) {
                    if (form.characterVersion.isNotBlank()) {
                        AppSurface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = "v${form.characterVersion}",
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .widthIn(max = 140.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    AppSurface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (boundLorebookName != null)
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        else
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = if (boundLorebookName != null)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                            Text(
                                text = if (boundLorebookName != null)
                                    stringResource(R.string.bound_to_lorebook, boundLorebookName)
                                else
                                    stringResource(R.string.unbound_lorebook),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (boundLorebookName != null)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // 删除、背景与记忆入口纵向排列在右上角，触摸层置于头像内容之上。
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                val enabled = loadState == CharacterEditLoadState.None
                IconButton(
                    onClick = { CharacterEditUiIntent.DeleteCharacterClick.emit() },
                    enabled = enabled,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                IconButton(
                    onClick = { CharacterEditUiIntent.PickBackground.emit() },
                    enabled = enabled,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = stringResource(R.string.character_choose_background),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (form.backgroundFileUuid != null) {
                    IconButton(
                        onClick = { CharacterEditUiIntent.RemoveBackground.emit() },
                        enabled = enabled,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.character_remove_background),
                        )
                    }
                }
                IconButton(
                    onClick = { CharacterEditUiIntent.OpenMemory.emit() },
                    enabled = enabled,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = stringResource(
                            if (form.id > 0) R.string.memory_editor else R.string.memory_save_character,
                        ),
                        tint = if (form.id > 0) {
                            AccentEmeraldColor
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CharacterEditTabBar(
    selectedTab: CharacterEditTab,
    onTabSelected: (CharacterEditTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 页内仍保留原来的分区状态，样式由公用组件统一维护。
    RpSegmentedTabs(
        tabs = CharacterEditTab.entries,
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        tabLabel = { tab ->
            stringResource(
                when (tab) {
                    CharacterEditTab.Profile -> R.string.tab_character_profile
                    CharacterEditTab.Dialogue -> R.string.tab_character_dialogue
                    CharacterEditTab.Advanced -> R.string.tab_character_advanced
                },
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun ProfileBasicPanel(
    form: CharacterEditForm,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    Panel {
        RpSectionHeader(title = stringResource(R.string.basic_info))
        FormTextField(
            label = stringResource(R.string.name),
            value = form.name,
            onChange = { text ->
                CharacterEditUiIntent.ChangeName(text).emit()
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FormTextField(
                label = stringResource(R.string.character_creator),
                value = form.creator,
                modifier = Modifier.weight(1f),
                onChange = { text -> CharacterEditUiIntent.ChangeCreator(text).emit() },
            )
            FormTextField(
                label = stringResource(R.string.character_version),
                value = form.characterVersion,
                modifier = Modifier.weight(1f),
                onChange = { text -> CharacterEditUiIntent.ChangeCharacterVersion(text).emit() },
            )
        }
        FormTextField(
            label = stringResource(R.string.character_description),
            value = form.description,
            minLines = 3,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.Description).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangeDescription(text).emit() },
        )
        FormTextField(
            label = stringResource(R.string.character_creator_notes),
            value = form.creatorNotes,
            minLines = 3,
            onChange = { text -> CharacterEditUiIntent.ChangeCreatorNotes(text).emit() },
        )
    }
}

@Composable
private fun TagsPanel(
    tags: List<String>,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    RpChipInputField(
        title = stringResource(R.string.character_tags),
        chips = tags,
        onChipsChanged = { CharacterEditUiIntent.SetTags(it).emit() },
        addLabel = stringResource(R.string.add_tag),
        placeholder = stringResource(R.string.tag_input_placeholder),
        editDialogTitle = stringResource(R.string.edit_tag_title),
    )
}

@Composable
private fun DialogueDefinitionPanel(
    form: CharacterEditForm,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    val personalityLabel = stringResource(R.string.character_personality)
    val scenarioLabel = stringResource(R.string.character_scenario)

    Panel {
        RpSectionHeader(title = stringResource(R.string.character_definition))
        FormTextField(
            label = personalityLabel,
            value = form.personality,
            minLines = 4,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.Personality).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangePersonality(text).emit() },
        )
        FormTextField(
            label = scenarioLabel,
            value = form.scenario,
            minLines = 4,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.Scenario).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangeScenario(text).emit() },
        )
    }
}

@Composable
private fun FirstMessagesPanel(
    firstMessages: List<String>,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    Panel {
        RpSectionHeader(
            title = stringResource(R.string.character_first_messages),
            action = stringResource(R.string.add),
            onAction = { CharacterEditUiIntent.AddFirstMessage.emit() },
        )
        firstMessages.forEachIndexed { index, message ->
            val label = stringResource(R.string.character_first_message_index, index + 1)
            ListTextField(
                label = label,
                value = message,
                minLines = 3,
                showMacroBar = true,
                onExpandFullscreen = {
                    CharacterEditUiIntent.ShowPromptEditor(
                        field = CharacterPromptField.FirstMessage(
                            index
                        )
                    ).emit()
                },
                onValueChange = { text ->
                    CharacterEditUiIntent.ChangeFirstMessage(index, text).emit()
                },
                onDelete = { CharacterEditUiIntent.DeleteFirstMessage(index).emit() },
            )
        }
    }
}

@Composable
private fun DialogueExamplesPanel(
    form: CharacterEditForm,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    val dialogueLabel = stringResource(R.string.character_examples_of_dialogue)

    Panel {
        RpSectionHeader(title = stringResource(R.string.character_dialogue))
        FormTextField(
            label = dialogueLabel,
            value = form.examplesOfDialogue,
            minLines = 5,
            showMacroBar = true,
            macros = DIALOGUE_EXAMPLE_MACROS,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.DialogueExamples).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangeExamplesOfDialogue(text).emit() },
        )
    }
}

@Composable
private fun AdvancedPanel(
    form: CharacterEditForm,
    availableLorebooks: List<CharacterLorebookItem>,
    availableProviders: List<CharacterProviderItem>,
    regexSummary: RegexHostSummary,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    var isExtensionsExpanded by rememberSaveable(form.id) { mutableStateOf(false) }

    val systemPromptLabel = stringResource(R.string.character_main_prompt_override)
    val postHistoryLabel = stringResource(R.string.character_post_history_instructions)
    val noteLabel = stringResource(R.string.character_note)

    Panel {
        RpSectionHeader(title = stringResource(R.string.advanced_definition))
        CharacterProviderSelector(
            selectedId = form.llmProviderId,
            availableProviders = availableProviders,
            onSelect = { id -> CharacterEditUiIntent.SelectLLMProvider(id).emit() },
        )
        if (form.id > 0) {
            BoundRegexGroupCard(
                summary = regexSummary,
                isCharacter = true,
                onClick = { CharacterEditUiIntent.OpenRegexGroups.emit() },
            )
        }
        LorebookSelector(
            selectedId = form.characterLorebookId,
            availableLorebooks = availableLorebooks,
            onSelect = { id -> CharacterEditUiIntent.UpdateCharacterLorebook(id).emit() },
            onManage = { CharacterEditUiIntent.OpenWorldBookManager.emit() },
        )
        FormTextField(
            label = systemPromptLabel,
            value = form.systemPrompt,
            minLines = 4,
            maxLines = 8,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.SystemPrompt).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangeSystemPrompt(text).emit() },
        )
        FormTextField(
            label = postHistoryLabel,
            value = form.postHistoryInstructions,
            minLines = 4,
            maxLines = 8,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(field = CharacterPromptField.PostHistoryInstructions)
                    .emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangePostHistoryInstructions(text).emit() },
        )
        FormTextField(
            label = noteLabel,
            value = form.depthPromptPrompt,
            minLines = 4,
            maxLines = 8,
            showMacroBar = true,
            onExpandFullscreen = {
                CharacterEditUiIntent.ShowPromptEditor(CharacterPromptField.DepthPrompt).emit()
            },
            onChange = { text -> CharacterEditUiIntent.ChangeDepthPromptPrompt(text).emit() },
        )
        FormTextField(
            label = stringResource(R.string.character_note_depth),
            value = form.depthPromptDepth,
            keyboardType = KeyboardType.Number,
            onChange = { text -> CharacterEditUiIntent.ChangeDepthPromptDepth(text).emit() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.entry_role),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            CharacterNoteRoleSelector(
                selectedRole = form.depthPromptRole,
                onRoleSelected = { text ->
                    CharacterEditUiIntent.ChangeDepthPromptRole(text).emit()
                },
            )
        }
        RpSectionHeader(
            title = stringResource(R.string.character_alternate_greetings),
            action = stringResource(R.string.add),
            onAction = { CharacterEditUiIntent.AddAlternateGreeting.emit() },
        )
        form.alternateGreetings.forEachIndexed { index, greeting ->
            val label = stringResource(R.string.character_alternate_greeting_index, index + 1)
            ListTextField(
                label = label,
                value = greeting,
                minLines = 3,
                maxLines = 6,
                showMacroBar = true,
                onExpandFullscreen = {
                    CharacterEditUiIntent.ShowPromptEditor(
                        field = CharacterPromptField.AlternateGreeting(
                            index
                        )
                    ).emit()
                },
                onValueChange = { text ->
                    CharacterEditUiIntent.ChangeAlternateGreeting(index, text).emit()
                },
                onDelete = { CharacterEditUiIntent.DeleteAlternateGreeting(index).emit() },
            )
        }
        RawExtensionsPanel(
            value = form.extensionsJson,
            expanded = isExtensionsExpanded,
            onExpandedChange = { enabled -> isExtensionsExpanded = enabled },
            onChange = { text -> CharacterEditUiIntent.ChangeExtensionsJson(text).emit() },
        )
    }
}

@Composable
private fun RawExtensionsPanel(
    value: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onChange: (String) -> Unit,
) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.extensions_json),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = stringResource(R.string.extensions_json_size, value.length),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                    )
                }
                TextButton(onClick = { onExpandedChange(!expanded) }) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.Edit,
                        contentDescription = null,
                    )
                    Text(if (expanded) stringResource(R.string.hide) else stringResource(R.string.edit))
                }
            }
            if (expanded) {
                RpJsonCodeEditorField(
                    value = value,
                    onValueChange = onChange,
                    minHeight = 130.dp,
                    maxHeight = 240.dp,
                )
            } else {
                Text(
                    text = value.ifBlank { "{}" }.compactPreview(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ActionPanel(
    mode: CharacterEditMode,
    loadState: CharacterEditLoadState,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    // 次操作保留次级填充，透明度较高时仍与页面上的普通文字区分。
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.filledTonalButtonColors(),
            shape = RoundedCornerShape(12.dp),
            enabled = loadState != CharacterEditLoadState.Saving && loadState != CharacterEditLoadState.Deleting,
            onClick = { CharacterEditUiIntent.Back.emit() },
        ) {
            Text(stringResource(R.string.cancel))
        }
        Button(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            enabled = loadState != CharacterEditLoadState.Saving && loadState != CharacterEditLoadState.Deleting,
            onClick = { CharacterEditUiIntent.SaveCharacter.emit() },
        ) {
            Icon(imageVector = Icons.Rounded.Check, contentDescription = null)
            val saveButtonText = when {
                loadState == CharacterEditLoadState.Saving -> stringResource(R.string.saving)
                mode == CharacterEditMode.Create -> stringResource(R.string.create)
                else -> stringResource(R.string.save)
            }
            Text(text = saveButtonText)
        }
    }
}

@Composable
private fun TopBarSaveButton(
    mode: CharacterEditMode,
    loadState: CharacterEditLoadState,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    TextButton(
        enabled = loadState != CharacterEditLoadState.Saving && loadState != CharacterEditLoadState.Deleting,
        onClick = { CharacterEditUiIntent.SaveCharacter.emit() },
    ) {
        Icon(imageVector = Icons.Rounded.Check, contentDescription = null)
        val saveButtonText = when {
            loadState == CharacterEditLoadState.Saving -> stringResource(R.string.saving)
            mode == CharacterEditMode.Create -> stringResource(R.string.create)
            else -> stringResource(R.string.save)
        }
        Text(text = saveButtonText)
    }
}

@Composable
private fun DialogSwitch(
    dialogState: CharacterEditDialogState,
    loadState: CharacterEditLoadState,
    emit: CharacterEditUiIntent.() -> Unit,
) {
    // 首轮预览也属于图片处理，弹窗覆盖页面且保留其原有滚动与表单内容。
    if (loadState == CharacterEditLoadState.ImportingBackground) {
        LoadingDialog(
            title = stringResource(R.string.loading),
            description = stringResource(R.string.image_loading),
            onCancel = { CharacterEditUiIntent.CancelBackgroundImport.emit() },
            cancelOnBackPress = true,
        )
        return
    }
    when (dialogState) {
        CharacterEditDialogState.None -> Unit
        CharacterEditDialogState.EnableCharacterBackgroundConfirm -> AppConfirmDialog(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.character_background_enable_title),
            message = stringResource(R.string.character_background_enable_message),
            confirmText = stringResource(R.string.character_background_enable_confirm),
            dismissText = stringResource(R.string.character_background_enable_later),
            onConfirm = { CharacterEditUiIntent.ConfirmEnableCharacterBackground.emit() },
        )

        is CharacterEditDialogState.DeleteConfirm -> AppDangerDialog(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_character_title),
            message = stringResource(R.string.delete_character_message, dialogState.characterName),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { CharacterEditUiIntent.ConfirmDeleteCharacter.emit() },
        )

        is CharacterEditDialogState.DeleteWithLorebookConfirm -> AppDialogScaffold(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_character_with_world_book_title),
            subtitle = stringResource(
                R.string.delete_character_with_world_book_message,
                dialogState.characterName,
                dialogState.lorebookName,
            ),
            badgeIcon = Icons.Rounded.Delete,
            badgeTone = DialogBadgeTone.Danger,
            confirmText = stringResource(R.string.delete_character_and_world_book),
            dismissText = stringResource(R.string.delete_character_only),
            confirmIsDestructive = true,
            onConfirm = { CharacterEditUiIntent.ConfirmDeleteCharacterWithLorebook.emit() },
            onDismiss = { CharacterEditUiIntent.ConfirmDeleteCharacterOnly.emit() },
        )

        is CharacterEditDialogState.DeleteWithChatsConfirm -> AppDangerDialog(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_character_with_chats_title),
            message = stringResource(R.string.delete_character_with_chats_message),
            confirmText = stringResource(R.string.delete_character_with_chats_confirm),
            onConfirm = { CharacterEditUiIntent.ConfirmDeleteCharacterWithChats.emit() },
        )

        is CharacterEditDialogState.PromptEditor -> AppPromptEditorDialog(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = dialogState.field.editorTitle(),
            value = dialogState.draftText,
            availableMacros = dialogState.field.availableMacros(),
            onValueChange = { CharacterEditUiIntent.ChangePromptEditorDraft(it).emit() },
            onCopyRequest = { CharacterEditUiIntent.CopyPromptEditorText.emit() },
            onConfirm = { CharacterEditUiIntent.ConfirmPromptEditor.emit() },
        )

        CharacterEditDialogState.UnsavedChangesConfirm -> AppDangerDialog(
            onDismissRequest = { CharacterEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { CharacterEditUiIntent.ConfirmDiscardChanges.emit() },
        )
    }
}

@Composable
private fun CharacterPromptField.editorTitle(): String {
    return when (this) {
        CharacterPromptField.Description -> stringResource(R.string.character_description)
        CharacterPromptField.Personality -> stringResource(R.string.character_personality)
        CharacterPromptField.Scenario -> stringResource(R.string.character_scenario)
        is CharacterPromptField.FirstMessage -> stringResource(
            R.string.character_first_message_index,
            index + 1,
        )

        CharacterPromptField.DialogueExamples -> stringResource(R.string.character_examples_of_dialogue)
        CharacterPromptField.SystemPrompt -> stringResource(R.string.character_main_prompt_override)
        CharacterPromptField.PostHistoryInstructions -> stringResource(R.string.character_post_history_instructions)
        CharacterPromptField.DepthPrompt -> stringResource(R.string.character_note)
        is CharacterPromptField.AlternateGreeting -> stringResource(
            R.string.character_alternate_greeting_index,
            index + 1,
        )
    }
}

private fun CharacterPromptField.availableMacros(): List<String> {
    return if (this == CharacterPromptField.DialogueExamples) {
        DIALOGUE_EXAMPLE_MACROS
    } else {
        DEFAULT_PROMPT_MACROS
    }
}

@Composable
private fun FormTextField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    maxLines: Int = if (minLines > 1) minLines.coerceAtLeast(6) else 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    outputTransformation: OutputTransformation = rememberPromptMacroOutputTransformation(),
    showMacroBar: Boolean = false,
    macros: List<String> = DEFAULT_PROMPT_MACROS,
    onExpandFullscreen: (() -> Unit)? = null,
    onChange: (String) -> Unit,
) {
    val textFieldState = rememberBoundTextFieldState(value, onChange)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RpScrollableOutlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (maxLines > 1) Modifier.heightIn(max = 220.dp) else Modifier),
            state = textFieldState,
            label = { Text(label) },
            singleLine = maxLines == 1,
            minLines = minLines,
            maxLines = maxLines.coerceAtLeast(minLines),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            outputTransformation = outputTransformation,
            shape = RoundedCornerShape(12.dp),
        )
        if (showMacroBar) {
            RpMacroActionBar(
                macros = macros,
                onInsertMacro = { macro ->
                    val currentText = textFieldState.text.toString()
                    val selection = textFieldState.selection
                    val start =
                        selection.min.coerceIn(minimumValue = 0, maximumValue = currentText.length)
                    val end =
                        selection.max.coerceIn(minimumValue = 0, maximumValue = currentText.length)
                    val before = currentText.substring(startIndex = 0, endIndex = start)
                    val insertContent = if (macro == "<START>") {
                        if (before.isNotEmpty() && !before.endsWith("\n")) "\n<START>\n" else "<START>\n"
                    } else {
                        macro
                    }
                    val newCursorPos = start + insertContent.length
                    textFieldState.edit {
                        replace(start, end, insertContent)
                        this.selection = TextRange(newCursorPos)
                    }
                },
                onFullscreenClick = onExpandFullscreen,
            )
        }
    }
}

@Composable
private fun ListTextField(
    label: String,
    value: String,
    minLines: Int = 1,
    maxLines: Int = minLines.coerceAtLeast(4),
    leadingIcon: @Composable (() -> Unit)? = null,
    outputTransformation: OutputTransformation = rememberPromptMacroOutputTransformation(),
    showMacroBar: Boolean = false,
    macros: List<String> = DEFAULT_PROMPT_MACROS,
    onExpandFullscreen: (() -> Unit)? = null,
    onValueChange: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val textFieldState = rememberBoundTextFieldState(value, onValueChange)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpScrollableOutlinedTextField(
                modifier = Modifier
                    .weight(1f)
                    .then(if (maxLines > 1) Modifier.heightIn(max = 220.dp) else Modifier),
                state = textFieldState,
                label = { Text(label) },
                minLines = minLines,
                maxLines = maxLines.coerceAtLeast(minLines),
                outputTransformation = outputTransformation,
                shape = RoundedCornerShape(12.dp),
            )
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.delete)
                )
            }
        }
        if (showMacroBar) {
            RpMacroActionBar(
                macros = macros,
                onInsertMacro = { macro ->
                    val currentText = textFieldState.text.toString()
                    val selection = textFieldState.selection
                    val start =
                        selection.min.coerceIn(minimumValue = 0, maximumValue = currentText.length)
                    val end =
                        selection.max.coerceIn(minimumValue = 0, maximumValue = currentText.length)
                    val before = currentText.substring(startIndex = 0, endIndex = start)
                    val insertContent = if (macro == "<START>") {
                        if (before.isNotEmpty() && !before.endsWith("\n")) "\n<START>\n" else "<START>\n"
                    } else {
                        macro
                    }
                    val newCursorPos = start + insertContent.length
                    textFieldState.edit {
                        replace(start, end, insertContent)
                        this.selection = TextRange(newCursorPos)
                    }
                },
                onFullscreenClick = onExpandFullscreen,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CharacterProviderSelector(
    selectedId: Long,
    availableProviders: List<CharacterProviderItem>,
    onSelect: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProvider = availableProviders.firstOrNull { it.id == selectedId }
    val selectedName = selectedProvider?.displayName()
        ?: stringResource(R.string.follow_global_model)

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.character_model_config)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            shape = RoundedCornerShape(12.dp),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.follow_global_model)) },
                onClick = {
                    onSelect(0L)
                    expanded = false
                },
            )
            availableProviders.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider.displayName()) },
                    onClick = {
                        onSelect(provider.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun CharacterProviderItem.displayName(): String {
    val displayName = name.ifBlank { stringResource(R.string.unnamed_model_config) }
    return if (isEnabled) {
        displayName
    } else {
        stringResource(R.string.disabled_model_config_format, displayName)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LorebookSelector(
    selectedId: Long,
    availableLorebooks: List<CharacterLorebookItem>,
    onSelect: (Long) -> Unit,
    onManage: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = if (selectedId == 0L) stringResource(R.string.none)
    else availableLorebooks.find { it.id == selectedId }?.name
        ?: stringResource(R.string.unknown_world_book)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { enabled -> expanded = enabled },
            modifier = Modifier.weight(1f),
        ) {
            OutlinedTextField(
                value = selectedName,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(stringResource(R.string.associated_world_book)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
                shape = RoundedCornerShape(12.dp),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.none)) },
                    onClick = {
                        onSelect(0L)
                        expanded = false
                    },
                )
                availableLorebooks.forEach { lorebook ->
                    DropdownMenuItem(
                        text = { Text(lorebook.name.ifBlank { stringResource(R.string.untitled) }) },
                        onClick = {
                            onSelect(lorebook.id)
                            expanded = false
                        },
                    )
                }
            }
        }
        OutlinedButton(
            onClick = onManage,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Text(stringResource(R.string.manage_world_books))
        }
    }
}

@Composable
private fun CharacterNoteRoleSelector(
    selectedRole: String,
    onRoleSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentRole = selectedRole.trim().toIntOrNull() ?: 0
    val roles = listOf(
        0 to stringResource(R.string.role_system),
        1 to stringResource(R.string.role_user),
        2 to stringResource(R.string.role_assistant),
    )
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        roles.forEach { (roleValue, label) ->
            FilterChip(
                selected = currentRole == roleValue,
                onClick = { onRoleSelected(roleValue.toString()) },
                shape = RoundedCornerShape(10.dp),
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )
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
    if (image == null) {
        RpAvatar(
            text = avatarText,
            color = avatarColor,
            modifier = Modifier.size(size.dp),
            shape = RoundedCornerShape(20.dp),
        )
    } else {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier
                .size(size.dp)
                .clip(RoundedCornerShape(20.dp)),
            contentScale = ContentScale.Crop,
        )
    }
}

private fun CharacterEditForm.avatarText(): String {
    return name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
}

private fun CharacterEditForm.avatarColor(): Color {
    val seed = if (id == 0L) name.hashCode().toLong() else id
    return CharacterAccentColors[kotlin.math.abs(seed % CharacterAccentColors.size).toInt()]
}

private fun String.compactPreview(limit: Int = 240): String {
    val compact = replace(Regex("\\s+"), " ").trim()
    return if (compact.length <= limit) compact else compact.take(limit).trimEnd() + "..."
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun CharacterEditLayoutPreview() {
    AppTheme(dynamicColor = false) {
        CharacterEditLayout(
            uiState = CharacterEditUiState.Normal(
                mode = CharacterEditMode.Edit,
                form = CharacterEditForm(
                    id = 1L,
                    name = "Character",
                    tags = listOf("Tag"),
                    description = "Description",
                    creatorNotes = "Notes",
                    firstMessages = listOf("Hello"),
                ),
            ),
            emit = {},
        )
    }
}
