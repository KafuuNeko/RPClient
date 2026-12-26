package me.kafuuneko.rpclient.feature.useridentity.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityAvatarState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityContentState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityDialogState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiIntent
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiState
import me.kafuuneko.rpclient.libs.defaults.DefaultNames
import me.kafuuneko.rpclient.libs.room.model.PersonaOption
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.AppInputDialog
import me.kafuuneko.rpclient.ui.dialog.AppPromptEditorDialog
import me.kafuuneko.rpclient.ui.dialog.SensitiveRiskConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.SensitiveRiskParagraph
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AutoSaveSettingField
import me.kafuuneko.rpclient.ui.widgets.RpMacroActionBar
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.UserAvatarView
import me.kafuuneko.rpclient.ui.widgets.UserPersonaPicker
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState
import me.kafuuneko.rpclient.utils.rememberPromptMacroOutputTransformation

/** 用户人设描述输入框与全屏编辑器共用的宏快捷入口。 */
private val USER_PERSONA_MACROS = listOf("{{char}}", "{{user}}")

/**
 * 用户身份设置页 Compose 主入口。
 *
 * @param uiState 当前页面状态树。
 * @param emit 将交互意图发送至 ViewModel。
 */
@Composable
fun UserIdentityLayout(
    uiState: UserIdentityUiState,
    emit: UserIdentityUiIntent.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    // 返回前主动清焦，确保名称输入框未提交的草稿立即触发保存。
    BackHandler(enabled = uiState is UserIdentityUiState.Normal) {
        focusManager.clearFocus()
        UserIdentityUiIntent.Back.emit()
    }
    when (uiState) {
        UserIdentityUiState.None -> Unit
        is UserIdentityUiState.Finished -> UserIdentityLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is UserIdentityUiState.Normal -> {
            SettingsDetailScaffold(
                title = stringResource(R.string.user_identity),
                onBack = { UserIdentityUiIntent.Back.emit() },
                clearFocusOnBack = true,
            ) {
                item(key = "user_identity_editor") {
                    UserIdentityEditorCard(
                        state = uiState.identityState,
                        emit = emit,
                    )
                }
            }
            DialogSwitch(
                dialogState = uiState.dialogState,
                emit = emit,
            )
        }
    }
}

@Composable
private fun UserIdentityEditorCard(
    state: UserIdentityContentState,
    emit: UserIdentityUiIntent.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val avatarImage = (state.avatarState as? UserIdentityAvatarState.Configured)?.image
    // 顶部展示头像更换与人设切换，下方按当前人设 ID 隔离名称与描述草稿。
    RpSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                UserAvatarView(
                    userName = state.userName,
                    avatarImage = avatarImage,
                    size = 78.dp,
                    showEditBadge = true,
                    onClick = { UserIdentityUiIntent.PickAvatarClick.emit() },
                )
                UserPersonaPicker(
                    state = state.persona,
                    modifier = Modifier.weight(1f),
                    onSelect = { id -> UserIdentityUiIntent.SelectPersona(id).emit() },
                    onCreate = { UserIdentityUiIntent.ShowCreatePersona.emit() },
                )
            }

            key(state.persona.selectedId) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AutoSaveSettingField(
                        value = state.userName,
                        onCommit = { text ->
                            UserIdentityUiIntent.ChangeUserName(
                                personaId = state.persona.selectedId,
                                value = text,
                            ).emit()
                        },
                        label = { Text(stringResource(R.string.user_display_name)) },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    UserIdentityUiIntent.ShowDeletePersona.emit()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.persona_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .generalContentBackground(
                                shape = RoundedCornerShape(14.dp),
                                hasLabel = true,
                            ),
                    )
                    UserPersonaDescriptionField(
                        value = state.userDescription,
                        onValueChange = { text ->
                            UserIdentityUiIntent.ChangeUserDescription(
                                personaId = state.persona.selectedId,
                                value = text,
                            ).emit()
                        },
                        onExpandFullscreen = {
                            UserIdentityUiIntent.ShowDescriptionEditor.emit()
                        },
                    )
                    if (state.avatarState is UserIdentityAvatarState.Configured) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { UserIdentityUiIntent.ClearAvatar.emit() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.clear_user_avatar),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 带宏高亮、光标插入快捷栏和全屏编辑入口的用户人设描述输入框。 */
@Composable
private fun UserPersonaDescriptionField(
    value: String,
    onValueChange: (String) -> Unit,
    onExpandFullscreen: () -> Unit,
) {
    val textFieldState = rememberBoundTextFieldState(value, onValueChange)
    // 快捷栏直接操作当前光标选区，保持编辑流连续。
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RpScrollableOutlinedTextField(
            state = textFieldState,
            label = { Text(stringResource(R.string.user_persona_description)) },
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(14.dp),
            outputTransformation = rememberPromptMacroOutputTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        RpMacroActionBar(
            onInsertMacro = { macro ->
                val start = minOf(
                    a = textFieldState.selection.start,
                    b = textFieldState.selection.end,
                )
                val end = maxOf(
                    a = textFieldState.selection.start,
                    b = textFieldState.selection.end,
                )
                textFieldState.edit {
                    replace(start, end, macro)
                    selection = TextRange(start + macro.length)
                }
            },
            onFullscreenClick = onExpandFullscreen,
            macros = USER_PERSONA_MACROS,
        )
    }
}

@Composable
private fun DialogSwitch(
    dialogState: UserIdentityDialogState,
    emit: UserIdentityUiIntent.() -> Unit,
) {
    // 所有业务确认与全屏编辑弹窗均由状态树互斥驱动。
    when (dialogState) {
        UserIdentityDialogState.None -> Unit

        is UserIdentityDialogState.CreatePersona -> AppInputDialog(
            onDismissRequest = { UserIdentityUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.persona_create),
            label = stringResource(R.string.user_display_name),
            value = dialogState.name,
            onValueChange = { UserIdentityUiIntent.ChangeCreatePersonaDraft(it).emit() },
            confirmText = stringResource(R.string.confirm),
            dismissText = stringResource(R.string.cancel),
            confirmEnabled = dialogState.name.isNotBlank(),
            onConfirm = { UserIdentityUiIntent.ConfirmCreatePersona.emit() },
        )

        is UserIdentityDialogState.DeletePersona -> DeletePersonaDialog(
            state = dialogState,
            emit = emit,
        )

        is UserIdentityDialogState.EditDescription -> AppPromptEditorDialog(
            onDismissRequest = { UserIdentityUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.user_persona_description),
            value = dialogState.draftText,
            availableMacros = USER_PERSONA_MACROS,
            onValueChange = { UserIdentityUiIntent.ChangeDescriptionEditorDraft(it).emit() },
            onConfirm = { UserIdentityUiIntent.ConfirmDescriptionEditor.emit() },
        )
    }
}

/**
 * 删除人设确认框；存在关联记忆时复用高风险警示卡片并保留统一滚动指示器。
 *
 * @param state 本次确认的显示名称、受影响的记忆数量及删除忙碌状态。
 * @param emit 发送取消或确认意图。
 */
@Composable
private fun DeletePersonaDialog(
    state: UserIdentityDialogState.DeletePersona,
    emit: UserIdentityUiIntent.() -> Unit,
) {
    val message = if (state.isLast) {
        stringResource(R.string.persona_delete_last_message, state.name, DefaultNames.USER)
    } else {
        stringResource(R.string.persona_delete_message, state.name)
    }
    val onDismiss: () -> Unit = {
        if (!state.isDeleting) UserIdentityUiIntent.DismissDialog.emit()
    }
    val dialogProperties = DialogProperties(
        dismissOnBackPress = !state.isDeleting,
        dismissOnClickOutside = !state.isDeleting,
        usePlatformDefaultWidth = true,
    )
    // 无关联记忆沿用轻量危险确认框，存在记忆时以警示卡片突出不可撤销影响。
    if (state.memoryCount <= 0) {
        AppDangerDialog(
            onDismissRequest = onDismiss,
            title = stringResource(R.string.persona_delete),
            message = message,
            confirmText = stringResource(R.string.delete),
            confirmEnabled = !state.isDeleting,
            isConfirmLoading = state.isDeleting,
            onConfirm = { UserIdentityUiIntent.ConfirmDeletePersona(state.confirmationId).emit() },
            properties = dialogProperties,
        )
        return
    }
    SensitiveRiskConfirmDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.persona_delete),
        badgeIcon = Icons.Rounded.DeleteOutline,
        paragraphs = listOf(
            SensitiveRiskParagraph(
                text = stringResource(
                    R.string.persona_delete_memories,
                    state.memoryCount,
                    state.characterCount,
                    state.chatCount,
                    state.groupCount,
                ),
                highlighted = true,
            ),
            SensitiveRiskParagraph(
                text = message,
                highlighted = false,
            ),
        ),
        confirmText = stringResource(R.string.persona_delete_with_memories, state.memoryCount),
        confirmEnabled = !state.isDeleting,
        isConfirmLoading = state.isDeleting,
        properties = dialogProperties,
        onConfirm = { UserIdentityUiIntent.ConfirmDeletePersona(state.confirmationId).emit() },
    )
}

@Preview(
    name = "DeletePersonaDialog - Memories Light",
    locale = "zh-rCN",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Preview(
    name = "DeletePersonaDialog - Memories Dark",
    locale = "zh-rCN",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    widthDp = 412,
    heightDp = 892,
    showBackground = true,
)
@Preview(
    name = "DeletePersonaDialog - Small / Large Text",
    locale = "de",
    widthDp = 320,
    heightDp = 640,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
private fun DeletePersonaDialogMemoriesPreview() {
    AppTheme(dynamicColor = false) {
        DeletePersonaDialog(
            state = UserIdentityDialogState.DeletePersona(
                confirmationId = 1L,
                name = "Traveler",
                isLast = false,
                memoryCount = 26,
                characterCount = 5,
                chatCount = 18,
                groupCount = 3,
            ),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun UserIdentityLayoutPreview() {
    // 用尚未设置头像的多个人设检查切换入口与默认头像占位。
    AppTheme(dynamicColor = false) {
        UserIdentityLayout(
            uiState = UserIdentityUiState.Normal(
                identityState = UserIdentityContentState(
                    persona = PersonaSelection(
                        selectedId = 1L,
                        options = listOf(
                            PersonaOption(id = 1L, name = "Traveler"),
                            PersonaOption(id = 2L, name = "Investigator"),
                        ),
                    ),
                    userName = "Traveler",
                    userDescription = "A wanderer charting forgotten worlds with {{char}}.",
                    avatarState = UserIdentityAvatarState.None,
                ),
            ),
            emit = {},
        )
    }
}
