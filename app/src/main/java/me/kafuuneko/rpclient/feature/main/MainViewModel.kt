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
import me.kafuuneko.rpclient.feature.groupchat.GroupChatActivity
import me.kafuuneko.rpclient.feature.groupchatcreate.GroupChatCreateActivity
import me.kafuuneko.rpclient.feature.llmprovideredit.LLMProviderEditActivity
import me.kafuuneko.rpclient.feature.llmproviderlist.LLMProviderListActivity
import me.kafuuneko.rpclient.feature.mcpsettings.McpSettingsActivity
import me.kafuuneko.rpclient.feature.main.model.ImageSendField
import me.kafuuneko.rpclient.feature.main.model.MainChatSessionGroup
import me.kafuuneko.rpclient.feature.main.model.MainHomeContentTab
import me.kafuuneko.rpclient.feature.main.model.MainHomeItemType
import me.kafuuneko.rpclient.feature.main.model.Route
import me.kafuuneko.rpclient.feature.main.model.items.toUiModel
import me.kafuuneko.rpclient.feature.main.model.toImportCharacterItem
import me.kafuuneko.rpclient.feature.main.model.toMainProviderItem
import me.kafuuneko.rpclient.feature.main.presentation.MainAgentSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainAppearanceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainChatDataManagementState
import me.kafuuneko.rpclient.feature.main.presentation.MainChatImportLoadState
import me.kafuuneko.rpclient.feature.main.presentation.MainDebugSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainDialogState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeRecentState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeResourceState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeSelectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeState
import me.kafuuneko.rpclient.feature.main.presentation.MainImageSendState
import me.kafuuneko.rpclient.feature.main.presentation.MainMemorySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptBehaviorState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderPostProcessingState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentChatsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentGroupChatsState
import me.kafuuneko.rpclient.feature.main.presentation.MainRecentStoriesState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsDestination
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryInjectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentityState
import me.kafuuneko.rpclient.feature.main.presentation.MainVectorSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainViewEvent
import me.kafuuneko.rpclient.feature.main.presentation.MainWorldInfoBudgetState
import me.kafuuneko.rpclient.feature.main.presentation.buildProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.canOpenDialog
import me.kafuuneko.rpclient.feature.main.presentation.hasInvalidTokenRelationship
import me.kafuuneko.rpclient.feature.main.presentation.mergeAllRecentItems
import me.kafuuneko.rpclient.feature.main.presentation.mergeResumeRefresh
import me.kafuuneko.rpclient.feature.main.presentation.postProcessingMode
import me.kafuuneko.rpclient.feature.main.presentation.preserveBrowsingFrom
import me.kafuuneko.rpclient.feature.main.presentation.toGenerationParametersState
import me.kafuuneko.rpclient.feature.main.presentation.toMainSummaryInjectionState
import me.kafuuneko.rpclient.feature.main.presentation.toggleItem
import me.kafuuneko.rpclient.feature.main.presentation.withRecentState
import me.kafuuneko.rpclient.feature.memorycenter.MemoryCenterActivity
import me.kafuuneko.rpclient.feature.prompttemplatelist.PromptTemplateListActivity
import me.kafuuneko.rpclient.feature.regexscript.RegexScriptActivity
import me.kafuuneko.rpclient.feature.requestlog.RequestLogActivity
import me.kafuuneko.rpclient.feature.storycreate.StoryCreateActivity
import me.kafuuneko.rpclient.feature.storyeditor.StoryEditorActivity
import me.kafuuneko.rpclient.feature.tokenusage.TokenUsageActivity
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsActivity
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
import me.kafuuneko.rpclient.libs.defaults.normalizedUserName
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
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
 * - 管理全局设置：用户身份（头像/昵称/人设）、当前 LLM 供应商参数（温度/TopP/上下文/最大生成Token）、Prompt 后处理模式与流式输出；
 * - 管理世界书 Token 预算分配与溢出提醒；
 * - 管理自动会话总结（Auto Summary）配置与注入策略（System/User/Assistant/深度）；
 * - 调度所有二级功能模块页面的跳转。
 */
class MainViewModel : CoreViewModelWithEvent<MainUiIntent, MainUiState>(
    MainUiState.None
), KoinComponent {
    private val mDeletion by inject<AgentDataLifecycle>()
    private val mPersonas by inject<UserPersonaRepository>()
    private val mLLMRepository by inject<LLMRepository>()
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

    /** 名称立即回显，持久化任务按提交顺序串行完成。 */
    private var mUserNameSaveJob: Job? = null

    /** 初始化主页与设置页全量状态，并在隐私协议版本不匹配时挂载首次提示弹窗。 */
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
        // 装配首页与设置全量状态，并按版本检查结果挂载隐私说明弹窗。
        val initialDestination = if (intent.route == Route.SummarySettings) {
            MainSettingsDestination.Summary
        } else {
            MainSettingsDestination.Overview
        }
        MainUiState.Normal(
            selectedPage = when (intent.route) {
                Route.Main -> MainPage.Home
                Route.Setting, Route.SummarySettings -> MainPage.Settings
            },
            homeState = buildHomeState(),
            settingsState = buildSettingsState(
                providers = providers,
                selectedProvider = selectedProvider,
                allProviders = allProviders,
                destination = initialDestination,
            ),
            dialogState = if (showPrivacyNotice) {
                MainDialogState.PrivacyNotice
            } else {
                MainDialogState.None
            },
            initialRoute = intent.route,
        ).setup()
        // 订阅应用级任务；旋转页面不会重复启动构建或丢失清理进度。
        observeSearchIndex()
    }

    /** 页面从后台恢复可见时触发，增量刷新首页列表与设置项。 */
    @UiIntentObserver(MainUiIntent.Resume::class)
    private suspend fun onResume() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        // 恢复时读取已完成写入的名称，保持持久化快照与页面回显一致。
        mUserNameSaveJob?.join()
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

    /** 处理返回键操作，二级设置页优先退回设置首页，摘要设置快捷入口直接返回调用页面。 */
    @UiIntentObserver(MainUiIntent.Back::class)
    private suspend fun onBack() {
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
        // 二级设置页退回概览目录；若通过摘要快捷路由直达，则直接结束页面回到调用会话。
        if (
            uiState.selectedPage == MainPage.Settings
            && uiState.settingsState.destination != MainSettingsDestination.Overview
        ) {
            mUserNameSaveJob?.join()
            val leaveSummaryShortcut = uiState.initialRoute == Route.SummarySettings
                && uiState.settingsState.destination == MainSettingsDestination.Summary
            if (!leaveSummaryShortcut) {
                uiState.copy(
                    settingsState = uiState.settingsState.copy(destination = MainSettingsDestination.Overview),
                ).setup()
                return
            }
        }
        if (uiState.selectedPage != MainPage.Home && uiState.initialRoute != Route.SummarySettings) {
            uiState.copy(selectedPage = MainPage.Home).setup()
            return
        }
        // 退出前完成已接受的名称修改，避免随 ViewModel 销毁取消写入。
        mUserNameSaveJob?.join()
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

    /** 切换主页底部导航标签页（首页 / 设置），切回时复位设置页为概览目录。 */
    @UiIntentObserver(MainUiIntent.SelectPage::class)
    private fun onSelectPage(intent: MainUiIntent.SelectPage) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        uiState.copy(
            selectedPage = intent.page,
            settingsState = uiState.settingsState.copy(destination = MainSettingsDestination.Overview),
        ).setup()
    }

    /**
     * 打开指定的二级设置视图。
     *
     * @param intent 目标二级设置页标识。
     */
    @UiIntentObserver(MainUiIntent.OpenSettingsSubPage::class)
    private fun onOpenSettingsSubPage(intent: MainUiIntent.OpenSettingsSubPage) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (
            intent.destination == MainSettingsDestination.Generation
            && uiState.settingsState.providerState !is MainProviderSettingsState.Available
        ) {
            return
        }
        uiState.copy(
            selectedPage = MainPage.Settings,
            settingsState = uiState.settingsState.copy(destination = intent.destination),
        ).setup()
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
        uiState.copy(settingsState = uiState.settingsState.copy(separateThinkWhenEditing = intent.enabled))
            .setup()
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
            settingsState = uiState.settingsState.copy(impersonationOutput = intent.output),
        ).setup()
    }

    /** 保存故事 Markdown 预览偏好，并同步设置页状态。 */
    @UiIntentObserver(MainUiIntent.ToggleStoryMarkdownRendering::class)
    private fun onToggleStoryMarkdownRendering(intent: MainUiIntent.ToggleStoryMarkdownRendering) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.storyMarkdownRenderingEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                appearanceState = uiState.settingsState.appearanceState.copy(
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

    /** 打开当前选中的模型供应商详情编辑页。 */
    @UiIntentObserver(MainUiIntent.OpenSelectedProviderEdit::class)
    private fun onOpenSelectedProviderEdit() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val providerState = uiState.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        AppViewEvent.StartActivity(
            activity = LLMProviderEditActivity::class.java,
            extras = Bundle().apply {
                putLong(LLMProviderEditActivity.EXTRA_PROVIDER_ID, providerState.selectedProviderId)
            },
        ).tryEmit()
    }

    /** 弹出模型生成参数（温度 / TopP / MaxTokens / ContextTokens）快速编辑弹窗。 */
    @UiIntentObserver(MainUiIntent.ShowGenerationParameterDialog::class)
    private suspend fun onShowGenerationParameterDialog(
        intent: MainUiIntent.ShowGenerationParameterDialog,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        val providerState = uiState.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        // 在 IO 线程加载当前供应商最新参数
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(providerState.selectedProviderId)
        } ?: return
        val current = getOrNull<MainUiState.Normal>() ?: return
        if (!current.canOpenDialog()) return
        val currentProviderState = current.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        if (currentProviderState.selectedProviderId != provider.id) return
        // 装填当前参数草稿并弹出对话框
        current.copy(
            dialogState = MainDialogState.EditGenerationParameter(
                parameter = intent.parameter,
                draftValue = intent.parameter.valueOf(provider),
            ),
        ).setup()
    }

    /** 修改模型生成参数编辑弹窗中的草稿数值。 */
    @UiIntentObserver(MainUiIntent.ChangeGenerationParameterDraft::class)
    private fun onChangeGenerationParameterDraft(
        intent: MainUiIntent.ChangeGenerationParameterDraft,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditGenerationParameter ?: return
        uiState.copy(dialogState = dialog.copy(draftValue = intent.value)).setup()
    }

    /** 确认并持久化修改后的模型生成参数。 */
    @UiIntentObserver(MainUiIntent.ConfirmGenerationParameter::class)
    private suspend fun onConfirmGenerationParameter() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditGenerationParameter ?: return
        val providerState = uiState.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(providerState.selectedProviderId)
        } ?: return
        // 校验输入数值合法性与 Token 上限约束关系
        val updatedProvider = dialog.parameter.updateProviderOrNull(provider, dialog.draftValue)
        if (updatedProvider == null) {
            val messageRes = if (dialog.hasInvalidTokenRelationship(provider)) {
                R.string.max_tokens_must_be_less_than_context
            } else {
                R.string.generation_params_invalid
            }
            AppViewEvent.PopupToastMessageByResId(messageRes).tryEmit()
            return
        }
        // 持久化更新到数据库
        withContext(Dispatchers.IO) {
            mLLMRepository.saveProvider(updatedProvider)
        }
        val current = getOrNull<MainUiState.Normal>() ?: return
        val currentProviderState = current.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        if (currentProviderState.selectedProviderId != updatedProvider.id) return
        // 关闭弹窗并同步更新模型设置面板
        current.copy(
            dialogState = if (
                current.dialogState is MainDialogState.EditGenerationParameter
            ) {
                MainDialogState.None
            } else {
                current.dialogState
            },
            settingsState = current.settingsState.copy(
                providerState = currentProviderState.copy(
                    generationParametersState = updatedProvider.toGenerationParametersState(),
                ),
            ),
        ).setup()
    }

    /** 触发系统图片选择器选择用户自定义头像。 */
    @UiIntentObserver(MainUiIntent.PickUserAvatarClick::class)
    private fun onPickUserAvatarClick() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        MainViewEvent.OpenUserAvatarPicker(state.settingsState.identityState.persona.selectedId)
            .tryEmit()
    }

    /** 接收裁剪页生成的方形头像文件并替换旧头像。 */
    @UiIntentObserver(MainUiIntent.UserAvatarCropped::class)
    private suspend fun onUserAvatarCropped(intent: MainUiIntent.UserAvatarCropped) {
        mPersonas.setAvatar(intent.personaId, intent.fileUuid)
        refreshIdentity()
    }

    /** 清空用户自定义头像并删除对应本地文件。 */
    @UiIntentObserver(MainUiIntent.ClearUserAvatar::class)
    private suspend fun onClearUserAvatar() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        mPersonas.setAvatar(state.settingsState.identityState.persona.selectedId, null)
        refreshIdentity()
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

    /**
     * 立即回显归一化后的名称，并按提交顺序异步保存到对应人设。
     * @param intent 被编辑的人设及提交的名称。
     */
    @UiIntentObserver(MainUiIntent.ChangeUserName::class)
    private fun onChangeUserName(intent: MainUiIntent.ChangeUserName) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val value = intent.value.normalizedUserName()
        val identityState = uiState.settingsState.identityState
        // 先接受输入并同步选择器名称，后续编辑直接读取最新的页面状态。
        val options = identityState.persona.options.map { option ->
            if (option.id == intent.personaId) option.copy(name = value) else option
        }
        val userName = if (identityState.persona.selectedId == intent.personaId) {
            value
        } else {
            identityState.userName
        }
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                identityState = identityState.copy(
                    userName = userName,
                    persona = identityState.persona.copy(options = options),
                ),
            ),
        ).setup()
        // 固定事件所属人设并等待前一次写入，连续修改时按提交顺序落库。
        val previousSave = mUserNameSaveJob
        mUserNameSaveJob = viewModelScope.launch {
            previousSave?.join()
            mPersonas.rename(intent.personaId, value)
        }
    }

    /** 修改用户人设设定描述并持久化。 */
    @UiIntentObserver(MainUiIntent.ChangeUserDescription::class)
    private suspend fun onChangeUserDescription(intent: MainUiIntent.ChangeUserDescription) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        mPersonas.describe(intent.personaId, intent.value)
        if (uiState.settingsState.identityState.persona.selectedId != intent.personaId) return
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                identityState = uiState.settingsState.identityState.copy(
                    userDescription = intent.value,
                ),
            ),
        ).setup()
    }

    /** 在全屏 Prompt 编辑器中打开用户人设描述。 */
    @UiIntentObserver(MainUiIntent.ShowUserDescriptionEditor::class)
    private fun onShowUserDescriptionEditor() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (!uiState.canOpenDialog()) return
        uiState.copy(
            dialogState = MainDialogState.EditUserDescription(
                personaId = uiState.settingsState.identityState.persona.selectedId,
                draftText = uiState.settingsState.identityState.userDescription,
            ),
        ).setup()
    }

    /** 修改全屏用户人设描述的暂存文本，确认前不写入偏好设置。 */
    @UiIntentObserver(MainUiIntent.ChangeUserDescriptionEditorDraft::class)
    private fun onChangeUserDescriptionEditorDraft(
        intent: MainUiIntent.ChangeUserDescriptionEditorDraft,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditUserDescription ?: return
        uiState.copy(dialogState = dialog.copy(draftText = intent.value)).setup()
    }

    /** 保存全屏编辑器中的用户人设描述并关闭弹窗。 */
    @UiIntentObserver(MainUiIntent.ConfirmUserDescriptionEditor::class)
    private suspend fun onConfirmUserDescriptionEditor() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? MainDialogState.EditUserDescription ?: return
        mPersonas.describe(dialog.personaId, dialog.draftText)
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                identityState = uiState.settingsState.identityState.copy(
                    userDescription = dialog.draftText,
                ),
            ),
            dialogState = MainDialogState.None,
        ).setup()
    }

    /** 切换全局默认使用的 LLM 供应商。 */
    @UiIntentObserver(MainUiIntent.SelectProvider::class)
    private suspend fun onSelectProvider(intent: MainUiIntent.SelectProvider) {
        if (!isStateOf<MainUiState.Normal>()) return
        // 更新数据库中的当前首选供应商
        mLLMRepository.updateCurrentProvider(intent.providerId)
        val providers = mLLMRepository.getEnabledProviders()
        val selectedProvider = providers.firstOrNull { it.id == intent.providerId } ?: return
        val current = getOrNull<MainUiState.Normal>() ?: return
        val promptBehaviorState = current.settingsState.promptBehaviorState
        val nextDialog = if (current.dialogState == MainDialogState.SelectProvider) {
            MainDialogState.None
        } else {
            current.dialogState
        }
        // 刷新模型供应商面板及后处理能力状态
        current.copy(
            selectedPage = MainPage.Settings,
            dialogState = nextDialog,
            settingsState = current.settingsState.copy(
                providerState = buildProviderSettingsState(providers, selectedProvider),
                promptBehaviorState = promptBehaviorState.copy(
                    providerPostProcessingState = MainProviderPostProcessingState.Available(
                        mode = selectedProvider.postProcessingMode(),
                    ),
                ),
            ),
        ).setup()
    }

    /** 切换是否启用长对话自动总结功能。 */
    @UiIntentObserver(MainUiIntent.ToggleAutoSummaryEnabled::class)
    private fun onToggleAutoSummaryEnabled(intent: MainUiIntent.ToggleAutoSummaryEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.autoSummaryEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(autoSummaryEnabled = intent.enabled),
            ),
        ).setup()
    }

    /**
     * 保存单聊与群聊的摘要模式，并同步设置面板。
     * @param intent 用户选择的摘要策略。
     */
    @UiIntentObserver(MainUiIntent.SelectSummaryMode::class)
    private fun onSelectSummaryMode(intent: MainUiIntent.SelectSummaryMode) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.summaryMode = intent.mode.persistedValue
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(mode = intent.mode),
            ),
        ).setup()
    }

    /** 选择用于执行会话总结的专用 LLM 供应商（ID 为 0 时继承当前主供应商）。 */
    @UiIntentObserver(MainUiIntent.SelectSummaryProvider::class)
    private fun onSelectSummaryProvider(intent: MainUiIntent.SelectSummaryProvider) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val summaryState = uiState.settingsState.summaryState
        if (intent.providerId != 0L && summaryState.providers.none { it.id == intent.providerId }) {
            return
        }
        AppModel.summaryLLMProvider = intent.providerId
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = summaryState.copy(
                    selectedProviderId = intent.providerId,
                    providers = summaryState.providers.filter { mainProviderItem ->
                        mainProviderItem.isEnabled || mainProviderItem.id == intent.providerId
                    },
                ),
            ),
        ).setup()
    }

    /** 修改自动总结的触发消息轮数阈值。 */
    @UiIntentObserver(MainUiIntent.ChangeSummaryTriggerMessageCount::class)
    private fun onChangeSummaryTriggerMessageCount(intent: MainUiIntent.ChangeSummaryTriggerMessageCount) {
        updateSettingsInt(value = intent.value, minimum = 1) { value ->
            AppModel.summaryTriggerMessageCount = value
            copy(summaryState = summaryState.copy(triggerMessageCount = value))
        }
    }

    /**
     * 切换自动摘要的触发依据。
     * @param intent 是否使用输入预算占比。
     */
    @UiIntentObserver(MainUiIntent.ToggleSummaryByContext::class)
    private fun onToggleSummaryByContext(intent: MainUiIntent.ToggleSummaryByContext) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.summaryByContextEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(summaryByContextEnabled = intent.enabled),
            ),
        ).setup()
    }

    /**
     * 更新触发自动摘要的输入预算占比。
     * @param intent 滑块选定的百分比。
     */
    @UiIntentObserver(MainUiIntent.ChangeSummaryTriggerContextPercent::class)
    private fun onChangeSummaryTriggerContextPercent(intent: MainUiIntent.ChangeSummaryTriggerContextPercent) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val value = intent.value.coerceIn(SUMMARY_CONTEXT_PERCENT_RANGE)
        AppModel.summaryTriggerContextPercent = value
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(triggerContextPercent = value),
            ),
        ).setup()
    }

    /** 修改总结生成的目标字数限制。 */
    @UiIntentObserver(MainUiIntent.ChangeSummaryWordsLimit::class)
    private fun onChangeSummaryWordsLimit(intent: MainUiIntent.ChangeSummaryWordsLimit) {
        updateSettingsInt(value = intent.value, minimum = 50) { value ->
            AppModel.summaryWordsLimit = value
            copy(summaryState = summaryState.copy(wordsLimit = value))
        }
    }

    /** 修改单次总结请求包含的最大历史消息条数。 */
    @UiIntentObserver(MainUiIntent.ChangeSummaryMaxMessagesPerRequest::class)
    private fun onChangeSummaryMaxMessagesPerRequest(intent: MainUiIntent.ChangeSummaryMaxMessagesPerRequest) {
        updateSettingsInt(value = intent.value, minimum = 0) { value ->
            AppModel.summaryMaxMessagesPerRequest = value
            copy(summaryState = summaryState.copy(maxMessagesPerRequest = value))
        }
    }

    /** 修改普通生成最多读取的最近历史消息条数。 */
    @UiIntentObserver(MainUiIntent.ChangeMaxPromptHistoryMessages::class)
    private fun onChangeMaxPromptHistoryMessages(intent: MainUiIntent.ChangeMaxPromptHistoryMessages) {
        updateSettingsInt(value = intent.value, minimum = 0) { value ->
            AppModel.maxPromptHistoryMessages = value
            copy(promptBehaviorState = promptBehaviorState.copy(maxHistoryMessages = value))
        }
    }

    /** 修改总结生成请求的最大 Token 限制。 */
    @UiIntentObserver(MainUiIntent.ChangeSummaryResponseTokens::class)
    private fun onChangeSummaryResponseTokens(intent: MainUiIntent.ChangeSummaryResponseTokens) {
        updateSettingsInt(value = intent.value, minimum = 128) { value ->
            AppModel.summaryResponseTokens = value
            copy(summaryState = summaryState.copy(responseTokens = value))
        }
    }

    /** 切换会话总结设置页内的子标签页。 */
    @UiIntentObserver(MainUiIntent.SelectSummarySettingsTab::class)
    private fun onSelectSummarySettingsTab(intent: MainUiIntent.SelectSummarySettingsTab) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(selectedTab = intent.tab),
            ),
        ).setup()
    }

    /** 选择总结内容在 Prompt 上下文中的注入位置（系统提示词 / 对话历史中）。 */
    @UiIntentObserver(MainUiIntent.SelectSummaryInjectionPosition::class)
    private fun onSelectSummaryInjectionPosition(
        intent: MainUiIntent.SelectSummaryInjectionPosition,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.summaryInjectionPosition = intent.position.persistedValue
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(
                    injectionState = buildSummaryInjectionState(intent.position),
                ),
            ),
        ).setup()
    }

    /** 修改总结在对话历史中注入的倒数消息深度（Depth）。 */
    @UiIntentObserver(MainUiIntent.ChangeSummaryInjectionDepth::class)
    private fun onChangeSummaryInjectionDepth(intent: MainUiIntent.ChangeSummaryInjectionDepth) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val injectionState = uiState.settingsState.summaryState.injectionState
            as? MainSummaryInjectionState.InChat
            ?: return
        val value = intent.value.toIntOrNull()?.coerceAtLeast(0) ?: 0
        AppModel.summaryInjectionDepth = value
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(
                    injectionState = injectionState.copy(depth = value),
                ),
            ),
        ).setup()
    }

    /** 选择总结注入为消息时的角色标识（System / User / Assistant）。 */
    @UiIntentObserver(MainUiIntent.SelectSummaryInjectionRole::class)
    private fun onSelectSummaryInjectionRole(intent: MainUiIntent.SelectSummaryInjectionRole) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val injectionState = uiState.settingsState.summaryState.injectionState
            as? MainSummaryInjectionState.InChat
            ?: return
        AppModel.summaryInjectionRole = intent.role.persistedValue
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                summaryState = uiState.settingsState.summaryState.copy(
                    injectionState = injectionState.copy(role = intent.role),
                ),
            ),
        ).setup()
    }

    /** 切换是否启用全局流式响应输出（SSE Stream）。 */
    @UiIntentObserver(MainUiIntent.ToggleStreamEnabled::class)
    private fun onToggleStreamEnabled(intent: MainUiIntent.ToggleStreamEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.streamEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                promptBehaviorState = uiState.settingsState.promptBehaviorState.copy(streamEnabled = intent.enabled),
            ),
        ).setup()
    }

    /** 选择模型特定的 Prompt 后处理模式（如 Raw、Claude 强化、DeepSeek 优化等）。 */
    @UiIntentObserver(MainUiIntent.SelectPostProcessingMode::class)
    private suspend fun onSelectPostProcessingMode(intent: MainUiIntent.SelectPostProcessingMode) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val providerState = uiState.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        // 在 IO 线程加载当前供应商
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(providerState.selectedProviderId)
        } ?: return
        val updatedProvider = provider.copy(promptPostProcessingMode = intent.mode.ordinal)
        // 保存后处理模式更新
        withContext(Dispatchers.IO) {
            mLLMRepository.saveProvider(updatedProvider)
        }
        val current = getOrNull<MainUiState.Normal>() ?: return
        val currentProviderState = current.settingsState.providerState
            as? MainProviderSettingsState.Available
            ?: return
        if (currentProviderState.selectedProviderId != updatedProvider.id) return
        // 同步刷新后处理状态
        current.copy(
            settingsState = current.settingsState.copy(
                promptBehaviorState = current.settingsState.promptBehaviorState.copy(
                    providerPostProcessingState = MainProviderPostProcessingState.Available(mode = intent.mode),
                ),
            ),
        ).setup()
    }

    /** 切换历史消息中的思考过程（Think Blocks）是否回传给模型作为上下文。 */
    @UiIntentObserver(MainUiIntent.ToggleIncludeThinkInContext::class)
    private fun onToggleIncludeThinkInContext(intent: MainUiIntent.ToggleIncludeThinkInContext) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.includeThinkInContext = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                promptBehaviorState = uiState.settingsState.promptBehaviorState.copy(
                    includeThinkInContext = intent.enabled,
                ),
            ),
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

    /** 切换当历史消息因超限被裁切时是否弹出 Toast 警报。 */
    @UiIntentObserver(MainUiIntent.ToggleContextTrimmingAlert::class)
    private fun onToggleContextTrimmingAlert(intent: MainUiIntent.ToggleContextTrimmingAlert) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.contextTrimmingAlert = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                promptBehaviorState = uiState.settingsState.promptBehaviorState.copy(
                    contextTrimmingAlert = intent.enabled,
                ),
            ),
        ).setup()
    }

    /** 选择示例对话（MES / Example Dialogue）的注入与展示行为。 */
    @UiIntentObserver(MainUiIntent.SelectExampleDialogueBehavior::class)
    private fun onSelectExampleDialogueBehavior(
        intent: MainUiIntent.SelectExampleDialogueBehavior,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.exampleDialogueBehavior = intent.behavior.persistedValue
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                promptBehaviorState = uiState.settingsState.promptBehaviorState.copy(
                    exampleDialogueBehavior = intent.behavior,
                ),
            ),
        ).setup()
    }

    /** 切换后续请求的发送模式；保留已保存的自定义参数，当前请求继续使用冻结快照。 */
    @UiIntentObserver(MainUiIntent.SelectImageSendMode::class)
    private fun onSelectImageSendMode(intent: MainUiIntent.SelectImageSendMode) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        if (uiState.settingsState.imageSendState.mode == intent.mode) return
        val settings = ImageSendSettings.decode(AppModel.imageSendSettings).copy(mode = intent.mode)
        AppModel.imageSendSettings = settings.encode()
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                imageSendState = MainImageSendState.from(
                    settings
                )
            ),
        ).setup()
    }

    /** 保存用户输入草稿；允许暂时清空字段，校验失败不会写入持久偏好。 */
    @UiIntentObserver(MainUiIntent.ChangeImageSendLimit::class)
    private fun onChangeImageSendLimit(intent: MainUiIntent.ChangeImageSendLimit) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val state = uiState.settingsState.imageSendState
        if (state.mode != ImageSendMode.Custom) return
        val edited = when (intent.field) {
            ImageSendField.FileKiB -> state.copy(maxFileKiB = intent.value)
            ImageSendField.Width -> state.copy(maxWidth = intent.value)
            ImageSendField.Height -> state.copy(maxHeight = intent.value)
        }
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                imageSendState = edited.copy(hasChanges = true, errorResId = null),
            ),
        ).setup()
    }

    /** 校验完整参数后一次性保存，避免请求读到编辑中的混合上限。 */
    @UiIntentObserver(MainUiIntent.SaveImageSendLimits::class)
    private fun onSaveImageSendLimits() {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val state = uiState.settingsState.imageSendState
        if (state.mode != ImageSendMode.Custom) return
        // 草稿保留原始输入用于纠错，非法值不自动钳制成意外的发送设置。
        val settings = ImageSendSettings(
            mode = state.mode,
            maxFileKiB = state.maxFileKiB.trim().toIntOrNull() ?: 0,
            maxWidth = state.maxWidth.trim().toIntOrNull() ?: 0,
            maxHeight = state.maxHeight.trim().toIntOrNull() ?: 0,
        )
        val updated = if (settings.isValid()) {
            AppModel.imageSendSettings = settings.encode()
            MainImageSendState.from(settings)
        } else state.copy(errorResId = R.string.image_send_invalid_limits)
        uiState.copy(settingsState = uiState.settingsState.copy(imageSendState = updated)).setup()
    }

    /** 切换是否开启全局 Debug 调试模式（影响日志捕获与详细错误输出）。 */
    @UiIntentObserver(MainUiIntent.ToggleDebugModeEnabled::class)
    private fun onToggleDebugModeEnabled(intent: MainUiIntent.ToggleDebugModeEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        AppModel.debugModeEnabled = intent.enabled
        uiState.copy(
            settingsState = uiState.settingsState.copy(
                debugState = uiState.settingsState.debugState.copy(enabled = intent.enabled),
            ),
        ).setup()
    }

    /** 切换是否开启调试请求日志自动淘汰；开启时异步裁剪超出上限的历史旧日志，关闭时不执行淘汰。 */
    @UiIntentObserver(MainUiIntent.ToggleDebugLogAutoPruneEnabled::class)
    private fun onToggleDebugLogAutoPruneEnabled(intent: MainUiIntent.ToggleDebugLogAutoPruneEnabled) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        // 先更新偏好并取消上一次裁剪任务，避免快速连续切换造成并发竞争。
        AppModel.debugLogAutoPruneEnabled = intent.enabled
        mDebugLogPruneJob?.cancel()
        if (intent.enabled) {
            mDebugLogPruneJob = viewModelScope.launch(Dispatchers.IO) {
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
                totalWorldBooks = mLorebookRepository.getAllLorebooks().size,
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
            totalWorldBooks = mLorebookRepository.getAllLorebooks().size,
        ),
        recentState = MainHomeRecentState.RecentCharacters(
            characters = mCharacterRepository.getRecentCharacters().map { it.toUiModel() }),
    )

    /** 装配设置页全量子状态（用户身份、供应商模型参数、提示词行为、预算、总结、Agent 概览与调试）。 */
    private suspend fun buildSettingsState(
        providers: List<LLMProvider>,
        selectedProvider: LLMProvider?,
        allProviders: List<LLMProvider>,
        destination: MainSettingsDestination = MainSettingsDestination.Overview,
    ): MainSettingsState {
        // 读取向量化服务与 Agent 子系统脱敏摘要，用于设置首页实时展示状态。
        val (vectorSummary, worldBookRecallEnabled) = buildVectorOverview()
        val agentSummary = buildAgentSummaryState()
        // 全量装配读取共享仓库的当前值，持续变化由状态订阅更新。
        return MainSettingsState(
            destination = destination,
            separateThinkWhenEditing = AppModel.separateThinkWhenEditing,
            impersonationOutput = ImpersonationOutput.fromKey(AppModel.impersonationOutput),
            activePromptPresetName = mPromptPresetRepository.getActivePresetName(),
            searchIndexState = mContentSearchRepository.indexState.value,
            imageSendState = MainImageSendState.from(ImageSendSettings.decode(AppModel.imageSendSettings)),
            appearanceState = MainAppearanceSettingsState(
                themeMode = mAppThemeManager.themeModeFlow.value,
                storyMarkdownRenderingEnabled = AppModel.storyMarkdownRenderingEnabled,
            ),
            identityState = buildIdentityState(),
            providerState = buildProviderSettingsState(providers, selectedProvider),
            enabledProviderCount = providers.size,
            totalProviderCount = allProviders.size,
            vectorSummaryState = vectorSummary,
            worldBookVectorRecallEnabled = worldBookRecallEnabled,
            memorySummaryState = MainMemorySummaryState(
                maxItems = AppModel.normalMemoryMaxItems.coerceAtLeast(0),
                maxTokens = AppModel.normalMemoryMaxTokens.coerceAtLeast(0),
            ),
            agentSummaryState = agentSummary,
            promptBehaviorState = MainPromptBehaviorState(
                providerPostProcessingState = selectedProvider?.let { provider ->
                    MainProviderPostProcessingState.Available(provider.postProcessingMode())
                } ?: MainProviderPostProcessingState.Unavailable,
                exampleDialogueBehavior = readExampleDialogueBehavior(),
                includeThinkInContext = AppModel.includeThinkInContext,
                maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
                contextTrimmingAlert = AppModel.contextTrimmingAlert,
                streamEnabled = AppModel.streamEnabled,
            ),
            worldInfoBudgetState = MainWorldInfoBudgetState(
                budgetPercent = AppModel.worldInfoBudgetPercent.coerceIn(
                    minimumValue = 0,
                    maximumValue = 100
                ),
                budgetCap = AppModel.worldInfoBudgetCap.coerceAtLeast(0),
                overflowAlert = AppModel.worldInfoOverflowAlert,
            ),
            summaryState = MainSummarySettingsState(
                mode = SummaryMode.fromPersistedValue(AppModel.summaryMode),
                selectedProviderId = AppModel.summaryLLMProvider,
                providers = allProviders
                    .filter { it.isEnabled || it.id == AppModel.summaryLLMProvider }
                    .map { it.toMainProviderItem() },
                autoSummaryEnabled = AppModel.autoSummaryEnabled,
                triggerMessageCount = AppModel.summaryTriggerMessageCount,
                summaryByContextEnabled = AppModel.summaryByContextEnabled,
                triggerContextPercent = AppModel.summaryTriggerContextPercent.coerceIn(
                    SUMMARY_CONTEXT_PERCENT_RANGE
                ),
                wordsLimit = AppModel.summaryWordsLimit,
                maxMessagesPerRequest = AppModel.summaryMaxMessagesPerRequest,
                responseTokens = AppModel.summaryResponseTokens,
                injectionState = buildSummaryInjectionState(readSummaryInjectionPosition()),
            ),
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

    /** 构建总结注入配置子状态（根据注入位置分别构建 System 或 InChat 配置）。 */
    private fun buildSummaryInjectionState(
        position: SummaryInjectionPosition,
    ): MainSummaryInjectionState {
        return position.toMainSummaryInjectionState(
            depth = AppModel.summaryInjectionDepth,
            role = readSummaryInjectionRole(),
        )
    }

    /** 读取持久化的总结注入位置枚举。 */
    private fun readSummaryInjectionPosition(): SummaryInjectionPosition {
        return SummaryInjectionPosition.fromPersistedValue(AppModel.summaryInjectionPosition)
    }

    /** 读取持久化的示例对话行为枚举。 */
    private fun readExampleDialogueBehavior(): ExampleDialogueBehavior {
        return ExampleDialogueBehavior.fromPersistedValue(AppModel.exampleDialogueBehavior)
    }

    /** 读取持久化的总结注入角色枚举。 */
    private fun readSummaryInjectionRole(): SummaryInjectionRole {
        return SummaryInjectionRole.fromPersistedValue(AppModel.summaryInjectionRole)
    }

    /** 使用同一人设 ID 加载设置卡片资料与头像。 */
    private suspend fun buildIdentityState(): MainUserIdentityState {
        val selection = mPersonas.selection()
        val persona = mPersonas.get(selection.selectedId)
        val avatar = persona.avatarFileUuid?.let {
            MainUserAvatarState.Configured(
                mFileRepository.loadAvatarBitmap(it)?.asImageBitmap()
            )
        }
        return MainUserIdentityState(
            persona = selection, userName = persona.name, userDescription = persona.description,
            avatarState = avatar ?: MainUserAvatarState.None
        )
    }

    /** 等待名称保存后更新身份卡片，保留其他设置页状态。 */
    private suspend fun refreshIdentity() {
        mUserNameSaveJob?.join()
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

    /** 确认框绑定当前显示的人设，避免确认时按新的默认项删除。 */
    @UiIntentObserver(MainUiIntent.ShowDeletePersona::class)
    private fun onShowDeletePersona() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val identity = state.settingsState.identityState
        if (!state.canOpenDialog()) return
        state.copy(
            dialogState = MainDialogState.DeletePersona(
                id = identity.persona.selectedId,
                name = identity.userName,
                isLast = identity.persona.options.size == 1
            )
        ).setup()
    }

    /** 删除确认的人设，并回显其余人设中的默认项。 */
    @UiIntentObserver(MainUiIntent.ConfirmDeletePersona::class)
    private suspend fun onConfirmDeletePersona() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val dialog = state.dialogState as? MainDialogState.DeletePersona ?: return
        mDeletion.deletePersona(dialog.id)
        state.copy(dialogState = MainDialogState.None).setup()
        refreshIdentity()
    }

    /** 打开新建人设的名称输入框。 */
    @UiIntentObserver(MainUiIntent.ShowCreatePersona::class)
    private fun onShowCreatePersona() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.canOpenDialog()) state.copy(dialogState = MainDialogState.CreatePersona()).setup()
    }

    /** 保存未提交的人设名称草稿。 */
    @UiIntentObserver(MainUiIntent.ChangePersonaDraft::class)
    private fun onChangePersonaDraft(intent: MainUiIntent.ChangePersonaDraft) {
        val state = getOrNull<MainUiState.Normal>() ?: return
        if (state.dialogState is MainDialogState.CreatePersona) state.copy(
            dialogState = MainDialogState.CreatePersona(
                intent.value
            )
        ).setup()
    }

    /** 确认后创建并启用新人设。 */
    @UiIntentObserver(MainUiIntent.ConfirmCreatePersona::class)
    private suspend fun onConfirmCreatePersona() {
        val state = getOrNull<MainUiState.Normal>() ?: return
        val name = (state.dialogState as? MainDialogState.CreatePersona)?.name ?: return
        if (name.isBlank()) return
        mPersonas.create(name)
        state.copy(dialogState = MainDialogState.None).setup()
        refreshIdentity()
    }

    /** 辅助函数：安全解析整数设置项并应用更新。 */
    private fun updateSettingsInt(
        value: String,
        minimum: Int,
        update: MainSettingsState.(Int) -> MainSettingsState,
    ) {
        val uiState = getOrNull<MainUiState.Normal>() ?: return
        val intValue = value.toIntOrNull()?.coerceAtLeast(minimum) ?: minimum
        uiState.copy(settingsState = uiState.settingsState.update(intValue)).setup()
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

}
