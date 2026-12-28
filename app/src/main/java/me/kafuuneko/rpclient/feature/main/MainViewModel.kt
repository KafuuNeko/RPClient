package me.kafuuneko.rpclient.feature.main

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.about.AboutActivity
import me.kafuuneko.rpclient.feature.appearance.AppearanceActivity
import me.kafuuneko.rpclient.feature.backuprestore.BackupRestoreActivity
import me.kafuuneko.rpclient.feature.charactercontent.CharacterContentActivity
import me.kafuuneko.rpclient.feature.characterlist.CharacterListActivity
import me.kafuuneko.rpclient.feature.chat.ChatActivity
import me.kafuuneko.rpclient.feature.chatcreate.ChatCreateActivity
import me.kafuuneko.rpclient.feature.contentsearch.ContentSearchActivity
import me.kafuuneko.rpclient.feature.contextbehavior.ContextBehaviorActivity
import me.kafuuneko.rpclient.feature.generationsettings.GenerationSettingsActivity
import me.kafuuneko.rpclient.feature.groupchat.GroupChatActivity
import me.kafuuneko.rpclient.feature.groupchatcreate.GroupChatCreateActivity
import me.kafuuneko.rpclient.feature.imagesend.ImageSendActivity
import me.kafuuneko.rpclient.feature.llmproviderlist.LLMProviderListActivity
import me.kafuuneko.rpclient.feature.main.model.MainChatSessionGroup
import me.kafuuneko.rpclient.feature.main.model.MainHomeContentTab
import me.kafuuneko.rpclient.feature.main.model.MainHomeItemType
import me.kafuuneko.rpclient.feature.main.model.Route
import me.kafuuneko.rpclient.feature.main.model.items.toUiModel
import me.kafuuneko.rpclient.feature.main.model.toImportCharacterItem
import me.kafuuneko.rpclient.feature.main.presentation.MainAgentSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainAppearanceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainChatDataManagementState
import me.kafuuneko.rpclient.feature.main.presentation.MainChatImportLoadState
import me.kafuuneko.rpclient.feature.main.presentation.MainContextBehaviorSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainDebugSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainDialogState
import me.kafuuneko.rpclient.feature.main.presentation.MainExperienceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeRecentState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeResourceState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeSelectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeState
import me.kafuuneko.rpclient.feature.main.presentation.MainMemoryLimitField
import me.kafuuneko.rpclient.feature.main.presentation.MainMemorySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptMemorySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentChatsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentGroupChatsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentStoriesState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryOverviewState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryProviderOverview
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentitySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainVectorSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainViewEvent
import me.kafuuneko.rpclient.feature.main.presentation.buildProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.canOpenDialog
import me.kafuuneko.rpclient.feature.main.presentation.mergeAllRecentItems
import me.kafuuneko.rpclient.feature.main.presentation.mergeResumeRefresh
import me.kafuuneko.rpclient.feature.main.presentation.preserveBrowsingFrom
import me.kafuuneko.rpclient.feature.main.presentation.toggleItem
import me.kafuuneko.rpclient.feature.main.presentation.withRecentState
import me.kafuuneko.rpclient.feature.mcpsettings.McpSettingsActivity
import me.kafuuneko.rpclient.feature.memorycenter.MemoryCenterActivity
import me.kafuuneko.rpclient.feature.prompttemplatelist.PromptTemplateListActivity
import me.kafuuneko.rpclient.feature.regexscript.RegexScriptActivity
import me.kafuuneko.rpclient.feature.httplog.HttpLogActivity
import me.kafuuneko.rpclient.feature.requestlog.RequestLogActivity
import me.kafuuneko.rpclient.feature.storycreate.StoryCreateActivity
import me.kafuuneko.rpclient.feature.storyeditor.StoryEditorActivity
import me.kafuuneko.rpclient.feature.summarysettings.SummarySettingsActivity
import me.kafuuneko.rpclient.feature.tokenusage.TokenUsageActivity
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsActivity
import me.kafuuneko.rpclient.feature.useridentity.UserIdentityActivity
import me.kafuuneko.rpclient.feature.vectorsettings.VectorSettingsActivity
import me.kafuuneko.rpclient.feature.worldbooklist.WorldBookListActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.PrivacyNoticeModel
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.chat.ChatArchive
import me.kafuuneko.rpclient.libs.chat.ChatArchiveRepository
import me.kafuuneko.rpclient.libs.chat.ChatCharacterMatcher
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.summary.SUMMARY_CONTEXT_PERCENT_RANGE
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ContentSearchRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.search.SearchIndexState
import me.kafuuneko.rpclient.libs.search.SearchKind
import me.kafuuneko.rpclient.libs.vector.VectorRepository
import me.kafuuneko.rpclient.model.HomeRecentMode
import me.kafuuneko.rpclient.ui.theme.AppThemeManager
import me.kafuuneko.rpclient.utils.stripThinkBlocks
import me.kafuuneko.rpclient.utils.toPreview
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 应用主页面状态持有者。
 *
 * 核心职责：
 * - 聚合展示首页数据：单聊分组列表、群聊会话列表、故事列表及资产统计（角色数、世界书数）；
 * - 驱动首页多选管理模式，支持批量删除单聊、群聊与故事数据；
 * - 驱动单聊存档（ChatArchive）的解析导入流程（角色自动匹配建议与导入落库）；
 * - 维护全局设置概览页的快切开关与只读摘要，并将各重型设置详情表单统一调度至独立 Activity。
 */
class MainViewModel : CoreViewModelWithEvent<MainUiIntent, MainUiState>(
    MainUiState.None
), KoinComponent {
    private val mDeletion by inject<AgentDataLifecycle>()
    private val mPersonas by inject<UserPersonaRepository>()
    private val mLLMRepository by inject<LLMRepository>()
    private val mHttpLogs by inject<HttpRequestLogRepository>()
    private val mLLMRequestLogRepository by inject<LLMRequestLogRepository>()
    private val mLorebookRepository by inject<LorebookRepository>()
    private val mPromptPresetRepository by inject<PromptPresetRepository>()
    private val mChatRepository by inject<ChatRepository>()
    private val mContentSearchRepository by inject<ContentSearchRepository>()
    private val mCharacterRepository by inject<CharacterRepository>()
    private val mGroupChatRepository by inject<GroupChatRepository>()
    private val mStoryRepository by inject<StoryRepository>()
    private val mFileRepository by inject<FileRepository>()
    private val mChatArchiveRepository by inject<ChatArchiveRepository>()
    private val mVectorRepository by inject<VectorRepository>()
    private val mAgentRunRepository by inject<AgentRunRepository>()
    private val mToolConfigRepository by inject<ToolConfigRepository>()
    private val mMcpRepository by inject<McpRepository>()
    private val mAppThemeManager by inject<AppThemeManager>()
    private val mContext by inject<Context>()

    /** 离开最近内容后仅记住筛选项，不保留隐藏的列表和选区。 */
    private var mLastContentTab = MainHomeContentTab.All
    private var mRecentAvatarJob: Job? = null
    private var mDebugLogPruneJob: Job? = null

    /** 文件解析结果只在用户确认角色前暂存，不进入可持久状态或数据库。 */
    private var mPendingChatImport: ChatArchive? = null
    private var mDirectoryPickArchive: ChatArchive? = null
    private var mChatImageSources: Map<String, Uri> = emptyMap()

    /** 页面销毁时清理只属于本次导入的文件，不保存跨进程草稿。 */
    override fun onCleared() {
        super.onCleared()
        val archive = mPendingChatImport ?: return
        CoroutineScope(Dispatchers.IO).launch { mChatArchiveRepository.releaseImport(archive) }
    }

    /** 清除导入所有权和目录选择归属，资源清理独立于页面生命周期完成。 */
    private fun releasePendingChatImport() {
        val archive = mPendingChatImport
        mPendingChatImport = null
        mDirectoryPickArchive = null
        mChatImageSources = emptyMap()
        if (archive != null) CoroutineScope(Dispatchers.IO).launch {
            mChatArchiveRepository.releaseImport(
                archive
            )
        }
    }

    /** 导入文件读取与最终事务共用单任务守卫，阻止重复选择或重复提交。 */
    private var mChatImportJob: Job? = null

    /** 初始化主页与设置概览页状态，并在隐私协议版本不匹配时挂载首次提示弹窗。 */
    @UiIntentObserver(MainUiIntent.Init::class)
    private suspend fun onInit(intent: MainUiIntent.Init) {
        if (!isStateOf<MainUiState.None>()) return
        // 读取模型供应商配置，解析当前激活项。
        val allProviders = mLLMRepository.getAllProviders()
        val providers = allProviders.filter { it.isEnabled }
        val currentId = AppModel.currentLLMProvider
        val selectedProvider =
            providers.firstOrNull { it.id == currentId } ?: providers.firstOrNull()
        // 检查独立隐私偏好版本；需展示时立即同步写入当前版本，避免异常退出后反复弹出。
        val showPrivacyNotice = withContext(Dispatchers.IO) {
            val required = PrivacyNoticeModel.shouldShowNotice()
            if (required) PrivacyNoticeModel.markCurrentVersionShown()
            required
        }
        // 装配首页与设置概览状态，并按版本检查结果挂载隐私说明弹窗。
        MainUiState.Normal(
            selectedPage = when (intent.route) {
                Route.Main -> MainPage.Home
                Route.Setting -> MainPage.Settings
            },
            homeState = buildHomeState(),
            settingsState = buildSettingsState(
                providers = providers,
                selectedProvider = selectedProvider,
                allProviders = allProviders,
            ),
            dialogState = if (showPrivacyNotice) {
                MainDialogState.PrivacyNotice
            } else {
                MainDialogState.None
            },
        ).setup()
        // 订阅应用级任务；旋转页面不会重复启动构建或丢失清理进度。
        observeSearchIndex()
    }

    /** 页面从后台恢复可见时触发，增量刷新首页列表与设置概览摘要。 */
    @UiIntentObserver(MainUiIntent.Resume::class)
    private suspend fun onResume() {
        if (!isStateOf<MainUiState.Normal>()) return
        val allProviders = mLLMRepository.getAllProviders()
        val providers = allProviders.filter { it.isEnabled }
        val currentId = AppModel.currentLLMProvider
        val selectedProvider =
            providers.firstOrNull { it.id == currentId } ?: providers.firstOrNull()
        val homeState = buildHomeState()
        val settingsState = buildSettingsState(providers, selectedProvider, allProviders)
        val current = getOrNull<MainUiState.Normal>() ?: return
        current.mergeResumeRefresh(
            homeState = homeState,
            settingsState = settingsState,
        ).setup()
    }

    /** 处理返回键操作：优先收尾在途索引与多选模式，再从设置页切回首页或退出应用。 */
    @UiIntentObserver(MainUiIntent.Back::class)
    private fun onBack() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        // 设置中的索引任务必须通过取消与清理收尾，不能只隐藏进度窗口。
        if (uiState.selectedPage == MainPage.Settings) {
            when (uiState.settingsState.searchIndexState) {
                is SearchIndexState.Building -> {
                    onCancelSearchIndexBuild()
                    return
                }

                SearchIndexState.Preparing, SearchIndexState.Cleaning -> return
                else -> Unit
            }
        }
        if (uiState.homeState.activeSelection != null) {
            onExitMultiSelect()
            return
        }
        if (uiState.selectedPage != MainPage.Home) {
            uiState.copy(selectedPage = MainPage.Home).setup()
            return
        }
        MainUiState.finished(uiStateFlow.value).setup()
    }

    /** 长按首页列表项进入多选模式并选中当前长按的条目。 */
    @UiIntentObserver(MainUiIntent.EnterMultiSelect::class)
    private fun onEnterMultiSelect(intent: MainUiIntent.EnterMultiSelect) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        if (recent.selectionState is MainHomeSelectionState.Selecting) return
        val selection = MainHomeSelectionState.Selecting(selectedItems = setOf(intent.item))
        uiState.withRecentState(recent.copy(selectionState = selection)).setup()
    }

    /** 切换指定列表项在多选状态下的勾选/反选。 */
    @UiIntentObserver(MainUiIntent.ToggleItemSelection::class)
    private fun onToggleItemSelection(intent: MainUiIntent.ToggleItemSelection) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        val selection = recent.selectionState as? MainHomeSelectionState.Selecting ?: return
        uiState.withRecentState(recent.copy(selectionState = selection.toggleItem(intent.item)))
            .setup()
    }

    /** 展开/折叠指定角色下的单聊会话分组折叠面板。 */
    @UiIntentObserver(MainUiIntent.ToggleSessionGroup::class)
    private fun onToggleSessionGroup(intent: MainUiIntent.ToggleSessionGroup) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        val recentChatsState = recent.recentChatsState
            as? MainRecentChatsState.Content
            ?: return
        if (recentChatsState.sessionGroups.none { it.characterId == intent.characterId }) return
        val collapsedCharacterIds = recentChatsState.collapsedCharacterIds
        val updated = if (intent.characterId in collapsedCharacterIds) {
            collapsedCharacterIds - intent.characterId
        } else {
            collapsedCharacterIds + intent.characterId
        }
        uiState.withRecentState(
            recent.copy(recentChatsState = recentChatsState.copy(collapsedCharacterIds = updated)),
        ).setup()
    }

    /** 退出首页多选模式并清空已选项。 */
    @UiIntentObserver(MainUiIntent.ExitMultiSelect::class)
    private fun onExitMultiSelect() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        if (recent.selectionState !is MainHomeSelectionState.Selecting) return
        uiState.withRecentState(recent.copy(selectionState = MainHomeSelectionState.None)).setup()
    }

    /** 点击批量删除按钮，弹出二次确认弹窗。 */
    @UiIntentObserver(MainUiIntent.ShowDeleteSelectedDialog::class)
    private fun onShowDeleteSelectedDialog() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        val selectionState = uiState.homeState.activeSelection ?: return
        val count = selectionState.selectedItems.size
        if (count == 0) return
        uiState.copy(dialogState = MainDialogState.DeleteSelectedItems(count = count)).setup()
    }

    /** 确认批量删除选中的单聊、群聊或故事会话。 */
    @UiIntentObserver(MainUiIntent.ConfirmDeleteSelected::class)
    private suspend fun onConfirmDeleteSelected() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.DeleteSelectedItems ?: return
        if (dialog.isDeleting) return
        val selectionState = uiState.homeState.activeSelection ?: return
        val selections = selectionState.selectedItems
        if (selections.isEmpty()) return
        uiState.copy(dialogState = dialog.copy(isDeleting = true)).setup()
        try {
            // 在 IO 线程遍历删除选中的各项会话
            withContext(Dispatchers.IO) {
                selections.forEach { selection ->
                    val itemId = selection.itemId.toLongOrNull() ?: return@forEach
                    when (selection.type) {
                        MainHomeItemType.Chat -> mDeletion.deleteConversation(
                            ConversationRef.Single(
                                itemId
                            )
                        )

                        MainHomeItemType.GroupChat -> mDeletion.deleteConversation(
                            ConversationRef.Group(
                                itemId
                            )
                        )

                        MainHomeItemType.Story -> mStoryRepository.deleteStory(itemId)
                    }
                }
            }
            // 用刷新后的快照替换条目，同时继承仍有效的浏览状态。
            val homeState = buildHomeState()
            val current = getOrNull<MainUiState.Normal>() ?: return
            current.copy(
                dialogState = MainDialogState.None,
                homeState = homeState.preserveBrowsingFrom(current.homeState),
            ).setup()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            AppViewEvent.PopupToastMessageByResId(R.string.delete_selected_items_failed).tryEmit()
            val current = getOrNull<MainUiState.Normal>() ?: return
            val currentDialog =
                current.dialogState as? MainDialogState.DeleteSelectedItems ?: return
            current.copy(dialogState = currentDialog.copy(isDeleting = false)).setup()
        }
    }

    /** 弹出首页内容重命名弹窗。 */
    @UiIntentObserver(MainUiIntent.ShowRenameItemDialog::class)
    private fun onShowRenameItemDialog(intent: MainUiIntent.ShowRenameItemDialog) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        val title = recent.findItemTitle(intent.item) ?: return
        uiState.copy(
            dialogState = MainDialogState.RenameItem(
                item = intent.item,
                title = title,
            ),
        ).setup()
    }

    /** 修改首页内容重命名弹窗中的标题草稿。 */
    @UiIntentObserver(MainUiIntent.ChangeItemTitleDraft::class)
    private fun onChangeItemTitleDraft(intent: MainUiIntent.ChangeItemTitleDraft) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.RenameItem ?: return
        if (dialog.isSaving) return
        uiState.copy(dialogState = dialog.copy(title = intent.value)).setup()
    }

    /** 确认保存首页内容的新标题并刷新列表。 */
    @UiIntentObserver(MainUiIntent.ConfirmItemRename::class)
    private suspend fun onConfirmItemRename() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.RenameItem ?: return
        val title = dialog.title.trim()
        if (title.isEmpty() || dialog.isSaving) return
        uiState.copy(dialogState = dialog.copy(isSaving = true)).setup()
        try {
            withContext(Dispatchers.IO) {
                val itemId = checkNotNull(dialog.item.itemId.toLongOrNull())
                when (dialog.item.type) {
                    MainHomeItemType.Chat -> {
                        checkNotNull(mChatRepository.getSessionById(itemId))
                        mChatRepository.updateSessionTitle(itemId, title)
                    }

                    MainHomeItemType.GroupChat -> {
                        val session = checkNotNull(mGroupChatRepository.getSessionById(itemId))
                        mGroupChatRepository.updateSession(session.copy(title = title))
                    }

                    MainHomeItemType.Story -> {
                        check(mStoryRepository.renameStory(itemId, title))
                    }
                }
            }
            val homeState = buildHomeState()
            val current = getOrNull<MainUiState.Normal>() ?: return
            current.copy(
                dialogState = MainDialogState.None,
                homeState = homeState.preserveBrowsingFrom(current.homeState),
            ).setup()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            val current = getOrNull<MainUiState.Normal>() ?: return
            val currentDialog = current.dialogState as? MainDialogState.RenameItem ?: return
            current.copy(dialogState = currentDialog.copy(isSaving = false)).setup()
        }
    }

    /** 在隐私说明弹窗中打开 Discord 社区链接，保持当前弹窗处于打开状态。 */
    @UiIntentObserver(MainUiIntent.OpenPrivacyNoticeDiscord::class)
    private fun onOpenPrivacyNoticeDiscord() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.dialogState != MainDialogState.PrivacyNotice) return
        MainViewEvent.OpenExternalUrl(AppModel.DISCORD_INVITE_URL).tryEmit()
    }

    /** 在隐私说明弹窗中打开开源仓库链接，保持当前弹窗处于打开状态。 */
    @UiIntentObserver(MainUiIntent.OpenPrivacyNoticeRepository::class)
    private fun onOpenPrivacyNoticeRepository() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.dialogState != MainDialogState.PrivacyNotice) return
        MainViewEvent.OpenExternalUrl(AppModel.GITHUB_REPO).tryEmit()
    }

    /** 关闭当前活跃的弹窗并清理临时暂存对象。 */
    @UiIntentObserver(MainUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val importDialog = uiState.dialogState as? MainDialogState.ImportChatCharacterSelection
        if (importDialog?.loadState?.isBusy == true) return
        val deleteDialog = uiState.dialogState as? MainDialogState.DeleteSelectedItems
        if (deleteDialog?.isDeleting == true) return
        val renameDialog = uiState.dialogState as? MainDialogState.RenameItem
        if (renameDialog?.isSaving == true) return
        if (importDialog != null) {
            releasePendingChatImport()
        }
        uiState.copy(dialogState = MainDialogState.None).setup()
    }

    /** 触发系统文件选择器以导入聊天存档文件。 */
    @UiIntentObserver(MainUiIntent.ImportChatClick::class)
    private fun onImportChatClick() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog() || mChatImportJob?.isActive == true) return
        MainViewEvent.OpenChatImporter.tryEmit()
    }

    /** 读取并解析导入的聊天存档 JSON 文件，匹配候选角色并弹出角色绑定弹窗。 */
    @UiIntentObserver(MainUiIntent.ImportChatResult::class)
    private fun onImportChatResult(intent: MainUiIntent.ImportChatResult) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog() || mChatImportJob?.isActive == true) return
        uiState.copy(
            settingsState = uiState.settingsState.copy(chatDataManagementState = MainChatDataManagementState.Reading),
        ).setup()
        mChatImportJob = viewModelScope.launch {
            try {
                // 在 IO 线程解析聊天存档并检索全量候选角色
                val archive = mChatArchiveRepository.readImportFromUri(
                    uri = intent.uri,
                    fallbackUserName = mPersonas.active().name,
                )
                releasePendingChatImport()
                mPendingChatImport = archive
                // 先接管暂存所有权，再执行可取消的角色查询，避免页面销毁时遗留图片。
                val characters = mCharacterRepository.getAllCharacters()
                val current = getOrNull<MainUiState.Normal>() ?: run {
                    releasePendingChatImport()
                    return@launch
                }
                val items = characters.map { character -> character.toImportCharacterItem() }
                // 推荐最佳匹配角色并展示角色绑定选择弹窗
                current.copy(
                    settingsState = current.settingsState.copy(
                        chatDataManagementState = MainChatDataManagementState.Idle,
                    ),
                    dialogState = MainDialogState.ImportChatCharacterSelection(
                        persona = mPersonas.chatSelection(),
                        title = archive.title,
                        sourceCharacterName = archive.characterNameHint,
                        messageCount = archive.messages.size,
                        externalImageCount = archive.messages.sumOf { message ->
                            message.images.count { chatArchiveImage -> chatArchiveImage.sourceUrl != null && chatArchiveImage.resourceKey == null }
                        },
                        query = "",
                        characters = items,
                        visibleCharacters = items,
                        selectedCharacterId = ChatCharacterMatcher.suggestCharacterId(
                            archive = archive,
                            characters = characters,
                        ),
                    ),
                ).setup()
            } catch (cancellation: CancellationException) {
                releasePendingChatImport()
                throw cancellation
            } catch (_: Exception) {
                releasePendingChatImport()
                AppViewEvent.PopupToastMessageByResId(R.string.import_chat_failed).tryEmit()
                getOrNull<MainUiState.Normal>()?.let { current ->
                    current.copy(
                        settingsState = current.settingsState.copy(
                            chatDataManagementState = MainChatDataManagementState.Idle,
                        ),
                    ).setup()
                }
            } finally {
                mChatImportJob = null
            }
        }
    }

    /** 为当前导入草稿打开系统目录选择器，并记录单次归属。 */
    @UiIntentObserver(MainUiIntent.ChooseChatImageDirectory::class)
    private fun onChooseChatImageDirectory() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val dialog = state.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        if (dialog.loadState.isBusy || mChatImportJob?.isActive == true) return
        mDirectoryPickArchive = mPendingChatImport ?: return
        MainViewEvent.OpenChatImageDirectory.tryEmit()
    }

    /** 在后台解析用户授权目录；迟到回调不能用于另一份导入草稿。 */
    @UiIntentObserver(MainUiIntent.ChatImageDirectoryResult::class)
    private fun onChatImageDirectoryResult(intent: MainUiIntent.ChatImageDirectoryResult) {
        // 先消费本次选择器归属，取消及迟到结果不能污染其他归档。
        val archive = mDirectoryPickArchive
        mDirectoryPickArchive = null
        val uri = intent.uri ?: return
        if (archive == null || archive !== mPendingChatImport) return
        val state = getOrNull<MainUiState.Normal>() ?: return
        val dialog = state.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        if (dialog.loadState is MainChatImportLoadState.Importing || mChatImportJob?.isActive == true) return
        state.copy(dialogState = dialog.copy(loadState = MainChatImportLoadState.ResolvingImages))
            .setup()
        mChatImportJob = viewModelScope.launch {
            try {
                val sources = mChatArchiveRepository.resolveImageDirectory(archive, uri)
                // 扫描期间页面状态可能变化，回写前再次确认同一份草稿。
                if (archive !== mPendingChatImport) return@launch
                mChatImageSources = sources
                val current = getOrNull<MainUiState.Normal>() ?: return@launch
                val currentDialog =
                    current.dialogState as? MainDialogState.ImportChatCharacterSelection
                        ?: return@launch
                current.copy(
                    dialogState = currentDialog.copy(
                        resolvedImageCount = archive.messages.sumOf { message ->
                            message.images.count { chatArchiveImage -> chatArchiveImage.sourceUrl in sources }
                        },
                    ),
                ).setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.chat_import_image_directory_failed)
                    .tryEmit()
            } finally {
                mChatImportJob = null
                val current = getOrNull<MainUiState.Normal>()
                val currentDialog =
                    current?.dialogState as? MainDialogState.ImportChatCharacterSelection
                if (archive === mPendingChatImport && current != null && currentDialog != null) {
                    current.copy(dialogState = currentDialog.copy(loadState = MainChatImportLoadState.None))
                        .setup()
                }
            }
        }
    }

    /** 过滤导入角色绑定弹窗中的候选角色列表。 */
    @UiIntentObserver(MainUiIntent.ChangeImportCharacterQuery::class)
    private fun onChangeImportCharacterQuery(
        intent: MainUiIntent.ChangeImportCharacterQuery,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        if (dialog.loadState is MainChatImportLoadState.Importing) return
        val query = intent.value.trim()
        val visible = if (query.isBlank()) {
            dialog.characters
        } else {
            dialog.characters.filter { item ->
                item.name.contains(other = query, ignoreCase = true)
                    || item.details.contains(other = query, ignoreCase = true)
            }
        }
        uiState.copy(
            dialogState = dialog.copy(
                query = intent.value,
                visibleCharacters = visible,
            ),
        ).setup()
    }

    /** 选择导入聊天记录所归属的目标角色。 */
    @UiIntentObserver(MainUiIntent.SelectImportCharacter::class)
    private fun onSelectImportCharacter(intent: MainUiIntent.SelectImportCharacter) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        if (dialog.loadState is MainChatImportLoadState.Importing || dialog.characters.none { it.id == intent.characterId }) return
        uiState.copy(dialogState = dialog.copy(selectedCharacterId = intent.characterId)).setup()
    }

    /** 确认将暂存的聊天存档与选定角色绑定并原子事务落库，导入成功后立即进入聊天页。 */
    @UiIntentObserver(MainUiIntent.ConfirmImportChat::class)
    private fun onConfirmImportChat() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        val characterId = dialog.selectedCharacterId ?: return
        val archive = mPendingChatImport ?: return
        if (dialog.loadState.isBusy || mChatImportJob?.isActive == true) return
        uiState.copy(dialogState = dialog.copy(loadState = MainChatImportLoadState.Importing))
            .setup()
        mChatImportJob = viewModelScope.launch {
            try {
                // 在 IO 线程事务保存会话与全量导入消息
                val result =
                    mChatArchiveRepository.saveImport(
                        archive = archive,
                        characterId = characterId,
                        imageSources = mChatImageSources,
                        userPersonaId = dialog.persona.selectedId,
                    )
                val sessionId = result.sessionId
                releasePendingChatImport()
                val homeState = buildHomeState()
                val current = getOrNull<MainUiState.Normal>() ?: return@launch
                // 更新首页会话列表并关闭导入弹窗
                current.copy(
                    homeState = homeState.preserveBrowsingFrom(current.homeState),
                    dialogState = if (
                        current.dialogState is MainDialogState.ImportChatCharacterSelection
                    ) {
                        MainDialogState.None
                    } else {
                        current.dialogState
                    },
                ).setup()
                if (result.skippedImages > 0) AppViewEvent.PopupToastMessage(
                    message = mContext.getString(
                        R.string.chat_archive_images_skipped,
                        result.skippedImages
                    ),
                ).tryEmit()
                else AppViewEvent.PopupToastMessageByResId(R.string.import_chat_success).tryEmit()
                // 导航进入新导入的会话页
                AppViewEvent.StartActivity(
                    activity = ChatActivity::class.java,
                    extras = Bundle().apply {
                        putString(ChatActivity.EXTRA_SESSION_ID, sessionId.toString())
                    },
                ).tryEmit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.import_chat_failed).tryEmit()
                val current = getOrNull<MainUiState.Normal>() ?: return@launch
                val currentDialog = current.dialogState
                    as? MainDialogState.ImportChatCharacterSelection
                    ?: return@launch
                current.copy(dialogState = currentDialog.copy(loadState = MainChatImportLoadState.None))
                    .setup()
            } finally {
                mChatImportJob = null
            }
        }
    }

    /** 切换主页底部导航标签页（首页 / 设置）。 */
    @UiIntentObserver(MainUiIntent.SelectPage::class)
    private fun onSelectPage(intent: MainUiIntent.SelectPage) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        uiState.copy(selectedPage = intent.page).setup()
    }

    /** 打开独立的用户身份与人设设置页。 */
    @UiIntentObserver(MainUiIntent.OpenUserIdentitySettings::class)
    private fun onOpenUserIdentitySettings() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(UserIdentityActivity::class.java).tryEmit()
    }

    /** 打开独立的当前对话模型生成参数设置页。 */
    @UiIntentObserver(MainUiIntent.OpenGenerationSettings::class)
    private fun onOpenGenerationSettings() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.settingsState.providerState !is MainProviderSettingsState.Available) return
        AppViewEvent.StartActivity(GenerationSettingsActivity::class.java).tryEmit()
    }

    /** 打开独立的摘要记忆设置页。 */
    @UiIntentObserver(MainUiIntent.OpenSummarySettings::class)
    private fun onOpenSummarySettings() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(SummarySettingsActivity::class.java).tryEmit()
    }

    /** 打开独立的上下文与提示词行为设置页。 */
    @UiIntentObserver(MainUiIntent.OpenContextBehaviorSettings::class)
    private fun onOpenContextBehaviorSettings() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(ContextBehaviorActivity::class.java).tryEmit()
    }

    /** 打开独立的图片发送高级设置页。 */
    @UiIntentObserver(MainUiIntent.OpenImageSendSettings::class)
    private fun onOpenImageSendSettings() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(ImageSendActivity::class.java).tryEmit()
    }

    /** 打开全局当前模型的快捷切换弹窗。 */
    @UiIntentObserver(MainUiIntent.ShowProviderPickerDialog::class)
    private fun onShowProviderPickerDialog() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        if (uiState.settingsState.providerState !is MainProviderSettingsState.Available) return
        uiState.copy(dialogState = MainDialogState.SelectProvider).setup()
    }

    /** 打开扮演用户输出位置单选弹窗。 */
    @UiIntentObserver(MainUiIntent.ShowImpersonationOutputDialog::class)
    private fun onShowImpersonationOutputDialog() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        uiState.copy(dialogState = MainDialogState.SelectImpersonationOutput).setup()
    }

    /** 观察持久索引状态，只更新对应面板并撤销已经过期的确认窗口。 */
    private fun observeSearchIndex() {
        mContentSearchRepository.restore()
        viewModelScope.launch {
            mContentSearchRepository.indexState.collect { index ->
                val current = getOrNull<MainUiState.Normal>() ?: return@collect
                // 维护启动后由进度窗口接管，其他业务弹窗仍保留自己的生命周期。
                val dialog = when (current.dialogState) {
                    MainDialogState.EnableSearchIndex ->
                        if (index.busy || index.enabled) MainDialogState.None else current.dialogState

                    MainDialogState.DisableSearchIndex ->
                        if (!index.enabled) MainDialogState.None else current.dialogState

                    else -> current.dialogState
                }
                current.copy(
                    settingsState = current.settingsState.copy(searchIndexState = index),
                    dialogState = dialog,
                ).setup()
            }
        }
    }

    /**
     * 开关先请求确认，只有用户确认后才修改持久索引。
     * @param intent 用户希望切换到的启用状态。
     */
    @UiIntentObserver(MainUiIntent.ToggleSearchAcceleration::class)
    private fun onToggleSearchAcceleration(intent: MainUiIntent.ToggleSearchAcceleration) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.selectedPage != MainPage.Settings || !state.canOpenDialog()) return
        val index = state.settingsState.searchIndexState
        if (index.busy || intent.enabled == index.enabled) return
        state.copy(
            dialogState = if (intent.enabled) MainDialogState.EnableSearchIndex else MainDialogState.DisableSearchIndex,
        ).setup()
    }

    /** 确认开启后展示可取消进度，构建完成前开关仍保持关闭。 */
    @UiIntentObserver(MainUiIntent.ConfirmEnableSearchIndex::class)
    private fun onConfirmEnableSearchIndex() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.dialogState != MainDialogState.EnableSearchIndex) return
        val index = state.settingsState.searchIndexState
        if (index.busy || index.enabled) return
        state.copy(
            dialogState = MainDialogState.None,
            settingsState = state.settingsState.copy(searchIndexState = SearchIndexState.Building()),
        ).setup()
        viewModelScope.launch { mContentSearchRepository.enable() }
    }

    /** 关闭确认只消费一次，先进入清理状态以拦截重复操作。 */
    @UiIntentObserver(MainUiIntent.ConfirmDisableSearchIndex::class)
    private fun onConfirmDisableSearchIndex() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.dialogState != MainDialogState.DisableSearchIndex) return
        if (!state.settingsState.searchIndexState.enabled) return
        cleanSearchIndex(state)
    }

    /** 返回和取消按钮共用清理路径，取消构建不能留下部分索引。 */
    @UiIntentObserver(MainUiIntent.CancelSearchIndexBuild::class)
    private fun onCancelSearchIndexBuild() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.settingsState.searchIndexState !is SearchIndexState.Building) return
        cleanSearchIndex(state)
    }

    /** 清理失败仅重试清理，不隐式重新启用搜索加速。 */
    @UiIntentObserver(MainUiIntent.RetrySearchIndexCleanup::class)
    private fun onRetrySearchIndexCleanup() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.settingsState.searchIndexState != SearchIndexState.CleanupFailed) return
        cleanSearchIndex(state)
    }

    /**
     * 清理任务交给共享仓库，页面只展示进度。
     * @param state 已通过操作守卫的当前页面状态。
     */
    private fun cleanSearchIndex(state: MainUiState.Normal) {
        state.copy(
            dialogState = MainDialogState.None,
            settingsState = state.settingsState.copy(searchIndexState = SearchIndexState.Cleaning),
        ).setup()
        viewModelScope.launch { mContentSearchRepository.disable() }
    }

    /** 选择应用配色主题并同步更新全局主题与设置页状态。 */
    @UiIntentObserver(MainUiIntent.SelectThemeMode::class)
    private fun onSelectThemeMode(intent: MainUiIntent.SelectThemeMode) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        mAppThemeManager.setThemeMode(intent.themeMode)
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                appearanceState = uiState.settingsState.appearanceState.copy(themeMode = intent.themeMode),
            ),
        ).setup()
    }

    /** 保存消息编辑偏好，并同步设置页状态。 */
    @UiIntentObserver(MainUiIntent.ToggleSeparateThinkWhenEditing::class)
    private fun onToggleSeparateThinkWhenEditing(intent: MainUiIntent.ToggleSeparateThinkWhenEditing) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.separateThinkWhenEditing = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                experienceState = uiState.settingsState.experienceState.copy(
                    separateThinkWhenEditing = intent.enabled,
                ),
            ),
        ).setup()
    }

    /** 保存扮演用户输出位置，已有生成任务继续使用启动时的选择。 */
    @UiIntentObserver(MainUiIntent.SelectImpersonationOutput::class)
    private fun onSelectImpersonationOutput(intent: MainUiIntent.SelectImpersonationOutput) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.impersonationOutput = intent.output.key
        val nextDialog = if (uiState.dialogState == MainDialogState.SelectImpersonationOutput) {
            MainDialogState.None
        } else {
            uiState.dialogState
        }
        uiState.copy(
            dialogState = nextDialog,
            settingsState = uiState.settingsState.copy(
                experienceState = uiState.settingsState.experienceState.copy(
                    impersonationOutput = intent.output,
                ),
            ),
        ).setup()
    }

    /** 保存故事 Markdown 预览偏好，并同步设置页状态。 */
    @UiIntentObserver(MainUiIntent.ToggleStoryMarkdownRendering::class)
    private fun onToggleStoryMarkdownRendering(intent: MainUiIntent.ToggleStoryMarkdownRendering) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.storyMarkdownRenderingEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                experienceState = uiState.settingsState.experienceState.copy(
                    storyMarkdownRenderingEnabled = intent.enabled,
                ),
            ),
        ).setup()
    }

    /** 切换首页内容子标签页（单聊 / 群聊 / 故事）。 */
    @UiIntentObserver(MainUiIntent.SelectHomeContentTab::class)
    private fun onSelectHomeContentTab(intent: MainUiIntent.SelectHomeContentTab) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        if (recent.selectedContentTab == intent.tab) return
        uiState.withRecentState(recent.copy(selectedContentTab = intent.tab)).setup()
    }

    /**
     * 切换首页列表并持久化偏好，多选期间维持当前操作范围。
     *
     * @param intent 包含用户选择的首页显示模式。
     */
    @UiIntentObserver(MainUiIntent.SelectRecentMode::class)
    private suspend fun onSelectRecentMode(intent: MainUiIntent.SelectRecentMode) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val recent = state.homeState.recentState
        if (state.homeState.activeSelection != null || recent.mode == intent.mode) return
        if (recent is MainHomeRecentState.RecentContent) mLastContentTab = recent.selectedContentTab
        mRecentAvatarJob?.cancel()
        // 先写入偏好，再加载列表；加载期间离开应用也能恢复刚选的模式。
        withContext(Dispatchers.IO) { AppModel.homeRecentMode = intent.mode.persistedValue }
        val refreshed = buildHomeState(mode = intent.mode)
        val current = getOrNull<MainUiState.Normal>() ?: return
        current.copy(homeState = refreshed.preserveBrowsingFrom(current.homeState)).setup()
    }

    /**
     * 视口或密度变化时取消旧读取，仅保留仍可见且尺寸匹配的缩略图。
     *
     * @param intent 当前可见头像 UUID 集合与目标解码尺寸。
     */
    @UiIntentObserver(MainUiIntent.VisibleRecentAvatarsChanged::class)
    private fun onVisibleRecentAvatarsChanged(intent: MainUiIntent.VisibleRecentAvatarsChanged) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val recent = state.homeState.recentState as? MainHomeRecentState.RecentCharacters ?: return
        mRecentAvatarJob?.cancel()
        val retained =
            if (recent.avatarSizePx == intent.sizePx) recent.avatars.filterKeys { it in intent.avatarUuids }
            else emptyMap()
        state.withRecentState(recent.copy(avatars = retained, avatarSizePx = intent.sizePx)).setup()

        // UUID 相同的角色共用一次解码，逐张发布以便快速滚动时能及时显示。
        mRecentAvatarJob = viewModelScope.launch {
            for (uuid in intent.avatarUuids - retained.keys) {
                // 单张图片读取失败保留占位，协程取消仍应终止整个旧视口任务。
                val image = try {
                    mFileRepository.loadSampledBitmap(
                        uuid = uuid,
                        requestedWidthPx = intent.sizePx,
                        requestedHeightPx = intent.sizePx,
                    )?.asImageBitmap()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: continue
                val current = getOrNull<MainUiState.Normal>() ?: return@launch
                val characters =
                    current.homeState.recentState as? MainHomeRecentState.RecentCharacters
                        ?: return@launch
                val sameSize = characters.avatarSizePx == intent.sizePx
                val stillReferenced = characters.characters.any { it.avatarUuid == uuid }
                if (!sameSize || !stillReferenced) continue
                current.withRecentState(characters.copy(avatars = characters.avatars + (uuid to image)))
                    .setup()
            }
        }
    }

    /**
     * 使用稳定角色 ID 进入独立内容页。
     *
     * @param intent 包含目标角色 ID 的导航意图。
     */
    @UiIntentObserver(MainUiIntent.OpenCharacterContent::class)
    private fun onOpenCharacterContent(intent: MainUiIntent.OpenCharacterContent) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.homeState.recentState !is MainHomeRecentState.RecentCharacters) return
        AppViewEvent.StartActivity(
            activity = CharacterContentActivity::class.java,
            extras = Bundle().apply {
                putLong(
                    CharacterContentActivity.EXTRA_CHARACTER_ID,
                    intent.characterId
                )
            },
        ).tryEmit()
    }

    /** 打开指定的单聊会话页面。 */
    @UiIntentObserver(MainUiIntent.OpenChat::class)
    private fun onOpenChat(intent: MainUiIntent.OpenChat) {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(
            activity = ChatActivity::class.java,
            extras = Bundle().apply { putString(ChatActivity.EXTRA_SESSION_ID, intent.sessionId) },
        ).tryEmit()
    }

    /** 从首页打开内容搜索；有分类筛选时沿用该分类，其余情况搜索全部。 */
    @UiIntentObserver(MainUiIntent.OpenContentSearch::class)
    private fun onOpenContentSearch() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val recent = state.homeState.recentState as? MainHomeRecentState.RecentContent
        val kind = when (recent?.selectedContentTab ?: MainHomeContentTab.All) {
            MainHomeContentTab.All -> SearchKind.All
            MainHomeContentTab.Single -> SearchKind.Chat
            MainHomeContentTab.Group -> SearchKind.Group
            MainHomeContentTab.Story -> SearchKind.Story
        }
        AppViewEvent.StartActivity(
            activity = ContentSearchActivity::class.java,
            extras = Bundle().apply { putInt(ContentSearchActivity.EXTRA_KIND, kind.code) },
        ).tryEmit()
    }

    /** 打开新建单聊会话页。 */
    @UiIntentObserver(MainUiIntent.OpenCreateChat::class)
    private fun onOpenCreateChat() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(ChatCreateActivity::class.java).tryEmit()
    }

    /** 打开指定的群聊会话页面。 */
    @UiIntentObserver(MainUiIntent.OpenGroupChat::class)
    private fun onOpenGroupChat(intent: MainUiIntent.OpenGroupChat) {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(
            activity = GroupChatActivity::class.java,
            extras = Bundle().apply {
                putString(GroupChatActivity.EXTRA_SESSION_ID, intent.sessionId)
            },
        ).tryEmit()
    }

    /** 打开新建群聊会话页。 */
    @UiIntentObserver(MainUiIntent.OpenCreateGroupChat::class)
    private fun onOpenCreateGroupChat() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(GroupChatCreateActivity::class.java).tryEmit()
    }

    /** 打开指定的故事编辑器页面。 */
    @UiIntentObserver(MainUiIntent.OpenStory::class)
    private fun onOpenStory(intent: MainUiIntent.OpenStory) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val recent = uiState.homeState.recentState as? MainHomeRecentState.RecentContent ?: return
        if (recent.findStory(intent.storyId) == null) return
        AppViewEvent.StartActivity(
            activity = StoryEditorActivity::class.java,
            extras = Bundle().apply {
                putLong(StoryEditorActivity.EXTRA_STORY_ID, intent.storyId)
            },
        ).tryEmit()
    }

    /** 打开新建故事页面。 */
    @UiIntentObserver(MainUiIntent.OpenCreateStory::class)
    private fun onOpenCreateStory() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(StoryCreateActivity::class.java).tryEmit()
    }

    /** 打开角色管理列表页。 */
    @UiIntentObserver(MainUiIntent.OpenCharacterManager::class)
    private fun onOpenCharacterManager() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(CharacterListActivity::class.java).tryEmit()
    }

    /** 打开世界书管理列表页。 */
    @UiIntentObserver(MainUiIntent.OpenWorldBookManager::class)
    private fun onOpenWorldBookManager() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(WorldBookListActivity::class.java).tryEmit()
    }

    /** 从设置进入向量化服务列表，独立于聊天模型的选择。 */
    @UiIntentObserver(MainUiIntent.OpenVectorManager::class)
    private fun onOpenVectorManager() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(
            activity = VectorSettingsActivity::class.java,
            extras = Bundle().apply { putBoolean(VectorSettingsActivity.EXTRA_MANAGE, true) },
        ).tryEmit()
    }

    /** 打开统一的世界书全局设置页（包含 Token 预算与语义召回配置）。 */
    @UiIntentObserver(MainUiIntent.OpenWorldBookSettings::class)
    private fun onOpenWorldBookSettings() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(
            activity = VectorSettingsActivity::class.java,
            extras = Bundle().apply { putBoolean(VectorSettingsActivity.EXTRA_MANAGE, false) },
        ).tryEmit()
    }

    /** 打开模型供应商管理列表页。 */
    @UiIntentObserver(MainUiIntent.OpenProviderManager::class)
    private fun onOpenProviderManager() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(LLMProviderListActivity::class.java).tryEmit()
    }

    /** 打开角色记忆目录页。 */
    @UiIntentObserver(MainUiIntent.OpenMemoryCenter::class)
    private fun onOpenMemoryCenter() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(MemoryCenterActivity::class.java).tryEmit()
    }

    /** 打开全局 Prompt 提示词预设页。 */
    @UiIntentObserver(MainUiIntent.OpenPromptPreset::class)
    private fun onOpenPromptPreset() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(PromptTemplateListActivity::class.java).tryEmit()
    }

    /** 打开应用全局 Agent 策略列表。 */
    @UiIntentObserver(MainUiIntent.OpenAgentPolicies::class)
    private fun onOpenAgentPolicies() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(ToolSettingsActivity::class.java, Bundle().apply {
            putBoolean(ToolSettingsActivity.OPEN_POLICY, true)
        }).tryEmit()
    }

    /** 打开工具、连接及凭据管理页。 */
    @UiIntentObserver(MainUiIntent.OpenToolSettings::class)
    private fun onOpenToolSettings() {
        getOrNull<MainUiState.Normal>() ?: return
        AppViewEvent.StartActivity(ToolSettingsActivity::class.java).tryEmit()
    }

    /** 打开独立的 MCP 服务器管理页。 */
    @UiIntentObserver(MainUiIntent.OpenMcpSettings::class)
    private fun onOpenMcpSettings() {
        getOrNull<MainUiState.Normal>() ?: return
        AppViewEvent.StartActivity(McpSettingsActivity::class.java).tryEmit()
    }

    /** 打开正则脚本管理器页面。 */
    @UiIntentObserver(MainUiIntent.OpenRegexScripts::class)
    private fun onOpenRegexScripts() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(RegexScriptActivity::class.java).tryEmit()
    }

    /** 打开 LLM 请求与调试日志列表页。 */
    @UiIntentObserver(MainUiIntent.OpenRequestLogs::class)
    private fun onOpenRequestLogs() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(RequestLogActivity::class.java).tryEmit()
    }

    /** 调试模式下打开原始 HTTP 记录。 */
    @UiIntentObserver(MainUiIntent.OpenHttpLogs::class)
    private fun onOpenHttpLogs() {
        if (!isStateOf<MainUiState.Normal>() || !AppModel.debugModeEnabled) return
        AppViewEvent.StartActivity(HttpLogActivity::class.java).tryEmit()
    }

    /** 打开独立的完整备份与恢复页面。 */
    @UiIntentObserver(MainUiIntent.OpenBackupRestore::class)
    private fun onOpenBackupRestore() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(BackupRestoreActivity::class.java).tryEmit()
    }

    /** 打开成功 LLM 请求的 Token 消耗统计页。 */
    @UiIntentObserver(MainUiIntent.OpenTokenUsage::class)
    private fun onOpenTokenUsage() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(TokenUsageActivity::class.java).tryEmit()
    }

    /** 打开独立外观页，主题及背景草稿由该 feature 管理。 */
    @UiIntentObserver(MainUiIntent.OpenAppearance::class)
    private fun onOpenAppearance() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(AppearanceActivity::class.java).tryEmit()
    }

    /** 打开关于软件页面。 */
    @UiIntentObserver(MainUiIntent.OpenAbout::class)
    private fun onOpenAbout() {
        if (!isStateOf<MainUiState.Normal>()) return
        AppViewEvent.StartActivity(AboutActivity::class.java).tryEmit()
    }

    /** 切换全局默认使用的 LLM 供应商。 */
    @UiIntentObserver(MainUiIntent.SelectProvider::class)
    private suspend fun onSelectProvider(intent: MainUiIntent.SelectProvider) {
        if (!isStateOf<MainUiState.Normal>()) return
        // 更新数据库中的当前首选供应商并刷新快切卡片摘要。
        mLLMRepository.updateCurrentProvider(intent.providerId)
        val providers = mLLMRepository.getEnabledProviders()
        val selectedProvider = providers.firstOrNull { it.id == intent.providerId } ?: return
        val current = getOrNull<MainUiState.Normal>() ?: return
        val nextDialog = if (current.dialogState == MainDialogState.SelectProvider) {
            MainDialogState.None
        } else {
            current.dialogState
        }
        current.copy(
            selectedPage = MainPage.Settings,
            dialogState = nextDialog,
            settingsState = current.settingsState.copy(
                providerState = buildProviderSettingsState(providers, selectedProvider),
            ),
        ).setup()
    }

    /**
     * 切换是否启用全局流式响应输出（SSE Stream）。
     *
     * @param intent 全局流式输出的新开关状态。
     */
    @UiIntentObserver(MainUiIntent.ToggleStreamEnabled::class)
    private fun onToggleStreamEnabled(intent: MainUiIntent.ToggleStreamEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.streamEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                experienceState = uiState.settingsState.experienceState.copy(
                    streamEnabled = intent.enabled,
                ),
            ),
        ).setup()
    }

    /**
     * 切换新建单聊与群聊默认是否开启自动召回记忆，不影响既有会话。
     *
     * @param intent 新建会话默认使用的自动召回记忆开关。
     */
    @UiIntentObserver(MainUiIntent.ToggleDefaultAutoRecallMemory::class)
    private fun onToggleDefaultAutoRecallMemory(intent: MainUiIntent.ToggleDefaultAutoRecallMemory) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.defaultAutoRecallMemory = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                memorySettingsState = uiState.settingsState.memorySettingsState.copy(
                    defaultAutoRecall = intent.enabled,
                ),
            ),
        ).setup()
    }

    /**
     * 打开全局自动召回额度单项编辑弹窗。
     *
     * @param intent 指定待编辑条数或 Token 上限字段的点击意图。
     */
    @UiIntentObserver(MainUiIntent.EditMemoryRecallLimitClick::class)
    private fun onEditMemoryRecallLimitClick(intent: MainUiIntent.EditMemoryRecallLimitClick) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.selectedPage != MainPage.Settings || !uiState.canOpenDialog()) return
        val memory = uiState.settingsState.memorySettingsState
        val currentValue = when (intent.field) {
            MainMemoryLimitField.MaxItems -> memory.maxItems
            MainMemoryLimitField.MaxTokens -> memory.maxTokens
        }
        uiState.copy(
            dialogState = MainDialogState.EditMemoryRecallLimit(
                field = intent.field,
                draft = currentValue.toString(),
            ),
        ).setup()
    }

    /**
     * 更新自动召回额度弹窗中的输入草稿。
     *
     * @param intent 包含最新数字草稿原文的意图。
     */
    @UiIntentObserver(MainUiIntent.ChangeMemoryRecallLimitDraft::class)
    private fun onChangeMemoryRecallLimitDraft(intent: MainUiIntent.ChangeMemoryRecallLimitDraft) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditMemoryRecallLimit ?: return
        uiState.copy(dialogState = dialog.copy(draft = intent.value)).setup()
    }

    /** 校验并保存全局自动召回条数或 Token 上限，非法值提示用户修正。 */
    @UiIntentObserver(MainUiIntent.ConfirmMemoryRecallLimit::class)
    private fun onConfirmMemoryRecallLimit() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditMemoryRecallLimit ?: return
        // 解析整数并按对应上限字段的允许区间校验。
        val parsed = dialog.draft.trim().toIntOrNull()
        val validRange = when (dialog.field) {
            MainMemoryLimitField.MaxItems -> 0..MAX_MEMORY_RECALL_ITEMS
            MainMemoryLimitField.MaxTokens -> 0..MAX_MEMORY_RECALL_TOKENS
        }
        if (parsed == null || parsed !in validRange) {
            AppViewEvent.PopupToastMessageByResId(R.string.memory_limits_invalid).tryEmit()
            return
        }
        // 持久化合法额度并同步刷新设置页“记忆”分区状态。
        val current = uiState.settingsState.memorySettingsState
        val updatedMemory = when (dialog.field) {
            MainMemoryLimitField.MaxItems -> {
                AppModel.memoryRecallMaxItems = parsed
                current.copy(maxItems = parsed)
            }

            MainMemoryLimitField.MaxTokens -> {
                AppModel.memoryRecallMaxTokens = parsed
                current.copy(maxTokens = parsed)
            }
        }
        uiState.copy(
            dialogState = MainDialogState.None,
            settingsState = uiState.settingsState.copy(memorySettingsState = updatedMemory),
        ).setup()
    }

    /**
     * 切换新建单聊与群聊默认是否开启 Agent 模式，不影响既有会话。
     *
     * @param intent 新建会话默认使用的 Agent 开关。
     */
    @UiIntentObserver(MainUiIntent.ToggleDefaultAgentEnabled::class)
    private fun onToggleDefaultAgentEnabled(intent: MainUiIntent.ToggleDefaultAgentEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.defaultAgentEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                agentSummaryState = uiState.settingsState.agentSummaryState.copy(
                    defaultEnabled = intent.enabled,
                ),
            ),
        ).setup()
    }

    /**
     * 切换全局 Debug 调试模式；开启前先弹出敏感数据风险确认弹窗，关闭时直接生效。
     *
     * @param intent 调试记录开关。
     */
    @UiIntentObserver(MainUiIntent.ToggleDebugModeEnabled::class)
    private fun onToggleDebugModeEnabled(intent: MainUiIntent.ToggleDebugModeEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        // 开启调试模式会以明文记录 API 密钥与完整报文，必须先由用户确认风险后再写入偏好。
        if (intent.enabled) {
            if (uiState.selectedPage != MainPage.Settings || !uiState.canOpenDialog()) return
            if (uiState.settingsState.debugState.enabled) return
            uiState.copy(dialogState = MainDialogState.EnableDebugMode).setup()
            return
        }
        // 关闭调试模式直接停止记录，并收起可能残留的开启确认弹窗。
        if (!uiState.settingsState.debugState.enabled && !AppModel.debugModeEnabled) return
        AppModel.debugModeEnabled = false
        val nextDialog = if (uiState.dialogState == MainDialogState.EnableDebugMode) {
            MainDialogState.None
        } else {
            uiState.dialogState
        }
        uiState.copy(
            dialogState = nextDialog,
            settingsState = uiState.settingsState.copy(
                debugState = uiState.settingsState.debugState.copy(enabled = false),
            ),
        ).setup()
    }

    /** 用户确认承担明文日志风险后正式开启全局 Debug 调试模式。 */
    @UiIntentObserver(MainUiIntent.ConfirmEnableDebugMode::class)
    private fun onConfirmEnableDebugMode() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.dialogState != MainDialogState.EnableDebugMode) return
        AppModel.debugModeEnabled = true
        uiState.copy(
            dialogState = MainDialogState.None,
            settingsState = uiState.settingsState.copy(
                debugState = uiState.settingsState.debugState.copy(enabled = true),
            ),
        ).setup()
    }

    /**
     * 切换是否开启调试请求日志自动淘汰；开启时异步裁剪超出上限的历史旧日志，关闭时不执行淘汰。
     *
     * @param intent 历史日志自动淘汰开关。
     */
    @UiIntentObserver(MainUiIntent.ToggleDebugLogAutoPruneEnabled::class)
    private fun onToggleDebugLogAutoPruneEnabled(intent: MainUiIntent.ToggleDebugLogAutoPruneEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        // 先更新偏好并取消上一次裁剪任务，避免快速连续切换造成并发竞争。
        AppModel.debugLogAutoPruneEnabled = intent.enabled
        mDebugLogPruneJob?.cancel()
        if (intent.enabled) {
            mDebugLogPruneJob = viewModelScope.launch(Dispatchers.IO) {
                runCatching { mHttpLogs.pruneOldLogsIfEnabled() }
                runCatching { mLLMRequestLogRepository.pruneOldLogsIfEnabled() }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                    }
            }
        }
        // 立即同步设置页开关展示状态。
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                debugState = uiState.settingsState.debugState.copy(
                    autoPruneEnabled = intent.enabled,
                ),
            ),
        ).setup()
    }

    /** 在 IO 线程读取当前浏览模式，只装配该模式需要的首页数据。 */
    private suspend fun buildHomeState(mode: HomeRecentMode? = null): MainHomeState =
        withContext(Dispatchers.IO) {
            when (mode ?: HomeRecentMode.fromPersistedValue(AppModel.homeRecentMode)) {
                HomeRecentMode.RecentContent -> buildRecentContentState()
                HomeRecentMode.RecentCharacters -> buildRecentCharactersState()
            }
        }

    /** 只在内容布局内构建会话预览、分组和故事摘要。 */
    private suspend fun buildRecentContentState(): MainHomeState {
        // 拉取基础实体与会话概览
        val characters = mCharacterRepository.getAllCharacters()
        val characterMap = characters.associateBy { character -> character.id }
        val sessions = mChatRepository.getSessionOverviews()
        val groupSessions = mGroupChatRepository.getSessionOverviews()
        val storyOverviews = mStoryRepository.getStoryOverviews()
        // 将单聊会话按角色聚合分组
        val sessionItems = sessions.map { session ->
            session.toUiModel(
                characterName = characterMap[session.characterId]?.name.orEmpty()
                    .ifBlank { mContext.getString(R.string.unknown_character) },
                preview = messagePreview(
                    session.latestMessageContent,
                    session.latestMessageHasImages
                ),
            )
        }
        val sessionGroups =
            sessionItems.groupBy { mainChatSessionItem -> mainChatSessionItem.characterId }
                .map { (id, items) ->
                    MainChatSessionGroup(
                        characterId = id,
                        characterName = items.firstOrNull()?.characterName.orEmpty(),
                        sessions = items,
                    )
                }
        // 格式化群聊会话列表项
        val groupChatItems = groupSessions.map { session ->
            session.toUiModel(
                preview = messagePreview(
                    session.latestMessageContent,
                    session.latestMessageHasImages
                ),
            )
        }
        // 格式化故事列表项
        val storyItems = storyOverviews.map { story ->
            story.toUiModel()
        }
        // 装配完整的首页状态模型
        return MainHomeState(
            resourceState = MainHomeResourceState(
                totalCharacters = characters.size,
                totalWorldBooks = mLorebookRepository.getBookSummaries().size,
            ),
            recentState = MainHomeRecentState.RecentContent(
                selectedContentTab = mLastContentTab,
                recentChatsState = if (sessionGroups.isEmpty()) {
                    MainRecentChatsState.Empty
                } else {
                    MainRecentChatsState.Content(sessionGroups = sessionGroups)
                },
                recentGroupChatsState = if (groupChatItems.isEmpty()) {
                    MainRecentGroupChatsState.Empty
                } else {
                    MainRecentGroupChatsState.Content(sessions = groupChatItems)
                },
                recentStoriesState = if (storyItems.isEmpty()) {
                    MainRecentStoriesState.Empty
                } else {
                    MainRecentStoriesState.Content(stories = storyItems)
                },
                allRecentItems = mergeAllRecentItems(
                    chats = sessionItems,
                    groupChats = groupChatItems,
                    stories = storyItems,
                ),
            ),
        )
    }

    /** 角色模式只查询资源数量与角色导航元数据，无需读取会话预览和角色卡正文。 */
    private suspend fun buildRecentCharactersState(): MainHomeState = MainHomeState(
        resourceState = MainHomeResourceState(
            totalCharacters = mCharacterRepository.countCharacters(),
            totalWorldBooks = mLorebookRepository.getBookSummaries().size,
        ),
        recentState = MainHomeRecentState.RecentCharacters(
            characters = mCharacterRepository.getRecentCharacters().map { it.toUiModel() }),
    )

    /** 装配设置概览页全量只读摘要与快切开关状态。 */
    private suspend fun buildSettingsState(
        providers: List<LLMProvider>,
        selectedProvider: LLMProvider?,
        allProviders: List<LLMProvider>,
    ): MainSettingsState {
        // 读取向量化服务、Agent 子系统脱敏摘要及摘要专用模型快照，供设置概览实时展示。
        val (vectorSummary, worldBookRecallEnabled) = buildVectorOverview()
        val agentSummary = buildAgentSummaryState()
        val summaryProviderId = AppModel.summaryLLMProvider
        val summaryProvider = allProviders
            .firstOrNull { provider -> provider.id == summaryProviderId }
            ?.let { provider ->
                MainSummaryProviderOverview(
                    name = provider.name,
                    isEnabled = provider.isEnabled,
                )
            }
        // 全量装配读取共享仓库的当前值，持续变化由状态订阅更新。
        return MainSettingsState(
            identityState = buildIdentityState(),
            appearanceState = MainAppearanceSettingsState(
                themeMode = mAppThemeManager.themeModeFlow.value,
            ),
            providerState = buildProviderSettingsState(providers, selectedProvider),
            enabledProviderCount = providers.size,
            totalProviderCount = allProviders.size,
            vectorSummaryState = vectorSummary,
            promptMemoryState = MainPromptMemorySummaryState(
                activePromptPresetName = mPromptPresetRepository.getActivePresetName(),
                summaryOverviewState = MainSummaryOverviewState(
                    autoSummaryEnabled = AppModel.autoSummaryEnabled,
                    summaryByContextEnabled = AppModel.summaryByContextEnabled,
                    triggerContextPercent = AppModel.summaryTriggerContextPercent.coerceIn(
                        SUMMARY_CONTEXT_PERCENT_RANGE,
                    ),
                    triggerMessageCount = AppModel.summaryTriggerMessageCount,
                    selectedProvider = summaryProvider,
                ),
                worldBookBudgetPercent = AppModel.worldInfoBudgetPercent.coerceIn(
                    minimumValue = 0,
                    maximumValue = 100,
                ),
                worldBookVectorRecallEnabled = worldBookRecallEnabled,
                contextBehaviorSummary = MainContextBehaviorSummaryState(
                    exampleDialogueBehavior = readExampleDialogueBehavior(),
                    maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
                ),
            ),
            agentSummaryState = agentSummary,
            memorySettingsState = MainMemorySettingsState(
                defaultAutoRecall = AppModel.defaultAutoRecallMemory,
                maxItems = AppModel.memoryRecallMaxItems.coerceAtLeast(0),
                maxTokens = AppModel.memoryRecallMaxTokens.coerceAtLeast(0),
            ),
            experienceState = MainExperienceSettingsState(
                streamEnabled = AppModel.streamEnabled,
                separateThinkWhenEditing = AppModel.separateThinkWhenEditing,
                storyMarkdownRenderingEnabled = AppModel.storyMarkdownRenderingEnabled,
                impersonationOutput = ImpersonationOutput.fromKey(AppModel.impersonationOutput),
                imageSendSettings = ImageSendSettings.decode(AppModel.imageSendSettings),
                imageCaptionEnabled = AppModel.imageCaptionEnabled,
            ),
            searchIndexState = mContentSearchRepository.indexState.value,
            debugState = MainDebugSettingsState(
                enabled = AppModel.debugModeEnabled,
                autoPruneEnabled = AppModel.debugLogAutoPruneEnabled,
            ),
            appVersionName = resolveAppVersionName(),
        )
    }

    /**
     * 读取本机向量化端点脱敏摘要与世界书语义召回状态。
     *
     * @return 向量化配置摘要与全局语义召回开关对。
     */
    private suspend fun buildVectorOverview(): Pair<MainVectorSummaryState, Boolean> {
        return withContext(Dispatchers.IO) {
            try {
                // 在事务快照内读取默认连接与全部端点数量，避免状态错位。
                val catalog = mVectorRepository.catalog()
                val settings = catalog.settings
                val profile = settings.profile
                val dimension = settings.actualDimension
                val summary = when {
                    profile != null && dimension != null && !settings.needsRetest -> {
                        MainVectorSummaryState.DefaultReady(
                            profileName = profile.name,
                            model = profile.model,
                            dimension = dimension,
                        )
                    }

                    profile != null -> MainVectorSummaryState.DefaultNeedsRetest(profileName = profile.name)
                    catalog.profiles.isNotEmpty() -> {
                        MainVectorSummaryState.ConfiguredWithoutDefault(profileCount = catalog.profiles.size)
                    }

                    else -> MainVectorSummaryState.Empty
                }
                summary to (settings.preferences.enabled && dimension != null)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                MainVectorSummaryState.Empty to false
            }
        }
    }

    /**
     * 读取当前 Agent 策略名称、已启用 HTTP 工具数和 MCP 服务摘要。
     *
     * @return 用于设置首页展示的 Agent 脱敏概览。
     */
    private suspend fun buildAgentSummaryState(): MainAgentSummaryState {
        return withContext(Dispatchers.IO) {
            try {
                // 分别读取策略、HTTP 工具与 MCP 脱敏摘要，不触发任何网络请求。
                val activePolicy = mAgentRunRepository.policy()
                val enabledTools = mToolConfigRepository.tools().count { tool -> tool.enabled }
                val mcpServers = mMcpRepository.summaries()
                MainAgentSummaryState(
                    defaultEnabled = AppModel.defaultAgentEnabled,
                    activePolicyBuiltin = AgentPolicy.isBuiltin(activePolicy.id),
                    activePolicyName = activePolicy.name,
                    enabledHttpToolCount = enabledTools,
                    enabledMcpServerCount = mcpServers.count { server -> server.enabled },
                    totalMcpServerCount = mcpServers.size,
                    pendingReviewMcpToolCount = mcpServers.sumOf { server -> server.unapprovedToolCount },
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                MainAgentSummaryState(defaultEnabled = AppModel.defaultAgentEnabled)
            }
        }
    }

    /** 读取当前应用版本号，异常时返回空串以便界面回退显示。 */
    private fun resolveAppVersionName(): String {
        return runCatching {
            mContext.packageManager.getPackageInfo(mContext.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    }

    /** 读取持久化的示例对话行为枚举。 */
    private fun readExampleDialogueBehavior(): ExampleDialogueBehavior {
        return ExampleDialogueBehavior.fromPersistedValue(AppModel.exampleDialogueBehavior)
    }

    /** 使用同一人设 ID 加载设置概览卡片的头像与首行设定摘要。 */
    private suspend fun buildIdentityState(): MainUserIdentitySummaryState {
        // 先固定所选人设，头像与简介必须来自同一份资料。
        val selection = mPersonas.selection()
        val persona = mPersonas.get(selection.selectedId)
        val avatar = persona.avatarFileUuid?.let { fileUuid ->
            MainUserAvatarState.Configured(
                mFileRepository.loadAvatarBitmap(fileUuid)?.asImageBitmap(),
            )
        }
        val preview = persona.description
            .lineSequence()
            .map(String::trim)
            .firstOrNull(String::isNotEmpty)
            .orEmpty()
        return MainUserIdentitySummaryState(
            persona = selection,
            userName = persona.name,
            descriptionPreview = preview,
            avatarState = avatar ?: MainUserAvatarState.None,
        )
    }

    /** 更新设置概览身份卡片，保留其他设置页状态。 */
    private suspend fun refreshIdentity() {
        val identity = buildIdentityState()
        val current = getOrNull<MainUiState.Normal>() ?: return
        current.copy(settingsState = current.settingsState.copy(identityState = identity)).setup()
    }

    /** 保存独立导入草稿的身份选择。 */
    @UiIntentObserver(MainUiIntent.SelectImportPersona::class)
    private fun onSelectImportPersona(intent: MainUiIntent.SelectImportPersona) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val dialog = state.dialogState as? MainDialogState.ImportChatCharacterSelection ?: return
        state.copy(dialogState = dialog.copy(persona = dialog.persona.copy(selectedId = intent.id)))
            .setup()
    }

    /**
     * 将用户选中的人设设为默认。
     * @param intent 用户选择的目标人设。
     */
    @UiIntentObserver(MainUiIntent.SelectPersona::class)
    private suspend fun onSelectPersona(intent: MainUiIntent.SelectPersona) {
        if (!isStateOf<MainUiState.Normal>()) return
        mPersonas.select(intent.id)
        refreshIdentity()
    }

    /**
     * 优先显示可见正文，纯图片消息使用本地化占位。
     *
     * @param content 最新消息的原始正文，空会话为 null。
     * @param hasImages 同一条最新消息是否包含图片。
     * @return 首页会话预览文案。
     */
    private fun messagePreview(content: String?, hasImages: Boolean): String =
        // maxLines 只限制显示行数，测量前仍需限制传给 Text 的正文长度。
        content?.stripThinkBlocks()?.takeIf { it.isNotBlank() }?.toPreview(maxLength = 512)
            ?: mContext.getString(if (hasImages) R.string.message_image else R.string.no_messages_yet)

    private companion object {
        const val MAX_MEMORY_RECALL_ITEMS = 100
        const val MAX_MEMORY_RECALL_TOKENS = 32768
    }
}
