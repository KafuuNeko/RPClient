package me.kafuuneko.rpclient.feature.useridentity

import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityAvatarState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityContentState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityDialogState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiIntent
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityViewEvent
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.defaults.normalizedUserName
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 用户身份与多用户人设设置页的状态持有者。
 *
 * 核心职责：
 * - 加载与切换全局默认用户人设，维护人设增删与头像裁切绑定。
 * - 按提交顺序串行持久化用户名称修改，避免连续失焦提交产生竞态覆盖。
 * - 驱动全屏宏描述编辑器弹窗，并与当前选中人设保持一致。
 */
class UserIdentityViewModel : CoreViewModelWithEvent<UserIdentityUiIntent, UserIdentityUiState>(
    initStatus = UserIdentityUiState.None,
), KoinComponent {
    private val mPersonas by inject<UserPersonaRepository>()
    private val mFileRepository by inject<FileRepository>()
    private val mDeletion by inject<AgentDataLifecycle>()

    /** 名称立即回显，持久化任务按提交顺序串行落库。 */
    private var mUserNameSaveJob: Job? = null

    /** 初始化加载当前默认用户人设及头像。 */
    @UiIntentObserver(UserIdentityUiIntent.Init::class)
    private suspend fun onInit() {
        if (!isStateOf<UserIdentityUiState.None>()) return
        UserIdentityUiState.Normal(
            identityState = buildIdentityState(),
        ).setup()
    }

    /** 页面恢复可见时等待在途名称保存完成并刷新人设快照。 */
    @UiIntentObserver(UserIdentityUiIntent.Resume::class)
    private suspend fun onResume() {
        if (!isStateOf<UserIdentityUiState.Normal>()) return
        refreshIdentity()
    }

    /** 退出前等待已提交的名称保存完成，再携带当前帧结束页面。 */
    @UiIntentObserver(UserIdentityUiIntent.Back::class)
    private suspend fun onBack() {
        if (uiStateFlow.value is UserIdentityUiState.Finished) return
        mUserNameSaveJob?.join()
        UserIdentityUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 切换当前默认人设并刷新展示资料。
     *
     * @param intent 选中的默认人设标识。
     */
    @UiIntentObserver(UserIdentityUiIntent.SelectPersona::class)
    private suspend fun onSelectPersona(intent: UserIdentityUiIntent.SelectPersona) {
        if (!isStateOf<UserIdentityUiState.Normal>()) return
        mPersonas.select(intent.id)
        refreshIdentity()
    }

    /** 打开新建人设名称输入弹窗。 */
    @UiIntentObserver(UserIdentityUiIntent.ShowCreatePersona::class)
    private fun onShowCreatePersona() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        if (uiState.dialogState != UserIdentityDialogState.None) return
        uiState.copy(dialogState = UserIdentityDialogState.CreatePersona()).setup()
    }

    /**
     * 更新新建人设弹窗中的名称草稿。
     *
     * @param intent 待创建的人设名称。
     */
    @UiIntentObserver(UserIdentityUiIntent.ChangeCreatePersonaDraft::class)
    private fun onChangeCreatePersonaDraft(intent: UserIdentityUiIntent.ChangeCreatePersonaDraft) {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? UserIdentityDialogState.CreatePersona ?: return
        uiState.copy(dialogState = dialog.copy(name = intent.value)).setup()
    }

    /** 确认创建并切换到新人设。 */
    @UiIntentObserver(UserIdentityUiIntent.ConfirmCreatePersona::class)
    private suspend fun onConfirmCreatePersona() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val name = (uiState.dialogState as? UserIdentityDialogState.CreatePersona)?.name ?: return
        if (name.isBlank()) return
        mPersonas.create(name)
        uiState.copy(dialogState = UserIdentityDialogState.None).setup()
        refreshIdentity()
    }

    /** 打开删除当前人设的二次确认弹窗，并固定本次待删目标 ID。 */
    @UiIntentObserver(UserIdentityUiIntent.ShowDeletePersona::class)
    private fun onShowDeletePersona() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        if (uiState.dialogState != UserIdentityDialogState.None) return
        val identity = uiState.identityState
        uiState.copy(
            dialogState = UserIdentityDialogState.DeletePersona(
                id = identity.persona.selectedId,
                name = identity.userName,
                isLast = identity.persona.options.size == 1,
            ),
        ).setup()
    }

    /** 确认删除人设并刷新回显剩余默认人设。 */
    @UiIntentObserver(UserIdentityUiIntent.ConfirmDeletePersona::class)
    private suspend fun onConfirmDeletePersona() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? UserIdentityDialogState.DeletePersona ?: return
        mDeletion.deletePersona(dialog.id)
        uiState.copy(dialogState = UserIdentityDialogState.None).setup()
        refreshIdentity()
    }

    /**
     * 立即回显归一化后的名称，并按提交顺序异步写入对应人设。
     *
     * @param intent 被编辑的人设 ID 及新名称。
     */
    @UiIntentObserver(UserIdentityUiIntent.ChangeUserName::class)
    private fun onChangeUserName(intent: UserIdentityUiIntent.ChangeUserName) {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val value = intent.value.normalizedUserName()
        val identityState = uiState.identityState
        // 同步更新选择器选项与当前名称展示，确保连续编辑基于最新页面快照。
        val options = identityState.persona.options.map { option ->
            if (option.id == intent.personaId) option.copy(name = value) else option
        }
        val userName = if (identityState.persona.selectedId == intent.personaId) {
            value
        } else {
            identityState.userName
        }
        uiState.copy(
            identityState = identityState.copy(
                userName = userName,
                persona = identityState.persona.copy(options = options),
            ),
        ).setup()
        // 串行等待前一次保存任务完成，防止快速切换人设或连续提交乱序落库。
        val previousSave = mUserNameSaveJob
        mUserNameSaveJob = viewModelScope.launch {
            previousSave?.join()
            mPersonas.rename(intent.personaId, value)
        }
    }

    /**
     * 保存用户人设描述文本并同步界面状态。
     *
     * @param intent 当前人设的新描述。
     */
    @UiIntentObserver(UserIdentityUiIntent.ChangeUserDescription::class)
    private suspend fun onChangeUserDescription(intent: UserIdentityUiIntent.ChangeUserDescription) {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        mPersonas.describe(intent.personaId, intent.value)
        val current = getOrNull<UserIdentityUiState.Normal>() ?: return
        if (current.identityState.persona.selectedId != intent.personaId) return
        current.copy(
            identityState = current.identityState.copy(userDescription = intent.value),
        ).setup()
    }

    /** 打开全屏人设描述编辑器弹窗。 */
    @UiIntentObserver(UserIdentityUiIntent.ShowDescriptionEditor::class)
    private fun onShowDescriptionEditor() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        if (uiState.dialogState != UserIdentityDialogState.None) return
        uiState.copy(
            dialogState = UserIdentityDialogState.EditDescription(
                personaId = uiState.identityState.persona.selectedId,
                draftText = uiState.identityState.userDescription,
            ),
        ).setup()
    }

    /**
     * 更新全屏人设描述编辑器中的未提交草稿。
     *
     * @param intent 全屏编辑器中的描述内容。
     */
    @UiIntentObserver(UserIdentityUiIntent.ChangeDescriptionEditorDraft::class)
    private fun onChangeDescriptionEditorDraft(
        intent: UserIdentityUiIntent.ChangeDescriptionEditorDraft,
    ) {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? UserIdentityDialogState.EditDescription ?: return
        uiState.copy(dialogState = dialog.copy(draftText = intent.value)).setup()
    }

    /** 确认保存全屏人设描述并关闭弹窗。 */
    @UiIntentObserver(UserIdentityUiIntent.ConfirmDescriptionEditor::class)
    private suspend fun onConfirmDescriptionEditor() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? UserIdentityDialogState.EditDescription ?: return
        mPersonas.describe(dialog.personaId, dialog.draftText)
        val current = getOrNull<UserIdentityUiState.Normal>() ?: return
        val updatedIdentity = if (current.identityState.persona.selectedId == dialog.personaId) {
            current.identityState.copy(userDescription = dialog.draftText)
        } else {
            current.identityState
        }
        current.copy(
            identityState = updatedIdentity,
            dialogState = UserIdentityDialogState.None,
        ).setup()
    }

    /** 请求宿主打开系统图片选择器，并绑定当前选中的人设 ID。 */
    @UiIntentObserver(UserIdentityUiIntent.PickAvatarClick::class)
    private fun onPickAvatarClick() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        UserIdentityViewEvent.OpenAvatarPicker(uiState.identityState.persona.selectedId).tryEmit()
    }

    /**
     * 保存裁剪页产出的方形头像文件并刷新展示。
     *
     * @param intent 裁剪结果与目标人设信息。
     */
    @UiIntentObserver(UserIdentityUiIntent.AvatarCropped::class)
    private suspend fun onAvatarCropped(intent: UserIdentityUiIntent.AvatarCropped) {
        mPersonas.setAvatar(intent.personaId, intent.fileUuid)
        refreshIdentity()
    }

    /** 清除当前人设的自定义头像并刷新展示。 */
    @UiIntentObserver(UserIdentityUiIntent.ClearAvatar::class)
    private suspend fun onClearAvatar() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        mPersonas.setAvatar(uiState.identityState.persona.selectedId, null)
        refreshIdentity()
    }

    /** 关闭当前打开的互斥弹窗。 */
    @UiIntentObserver(UserIdentityUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<UserIdentityUiState.Normal>() ?: return
        if (uiState.dialogState == UserIdentityDialogState.None) return
        uiState.copy(dialogState = UserIdentityDialogState.None).setup()
    }

    /** 等待在途名称写入完成后重新装配当前人设状态。 */
    private suspend fun refreshIdentity() {
        mUserNameSaveJob?.join()
        val identity = buildIdentityState()
        val current = getOrNull<UserIdentityUiState.Normal>() ?: return
        current.copy(identityState = identity).setup()
    }

    /** 使用同一选定人设 ID 加载资料与头像位图，避免状态错位。 */
    private suspend fun buildIdentityState(): UserIdentityContentState {
        val selection = mPersonas.selection()
        val persona = mPersonas.get(selection.selectedId)
        val avatar = persona.avatarFileUuid?.let { fileUuid ->
            UserIdentityAvatarState.Configured(
                image = mFileRepository.loadAvatarBitmap(fileUuid)?.asImageBitmap(),
            )
        }
        return UserIdentityContentState(
            persona = selection,
            userName = persona.name,
            userDescription = persona.description,
            avatarState = avatar ?: UserIdentityAvatarState.None,
        )
    }
}
