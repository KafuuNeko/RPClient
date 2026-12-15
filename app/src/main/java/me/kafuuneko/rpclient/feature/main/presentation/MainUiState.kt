package me.kafuuneko.rpclient.feature.main.presentation

import me.kafuuneko.rpclient.feature.main.model.MainGenerationParameter
import me.kafuuneko.rpclient.feature.main.model.MainHomeItemSelection
import me.kafuuneko.rpclient.feature.main.model.MainImportCharacterItem
import me.kafuuneko.rpclient.feature.main.model.Route
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection

/** 应用首页状态树，组合最近内容、全局设置和批量操作对话框。 */
sealed class MainUiState {
    data object None : MainUiState()

    data class Normal(
        /** 当前导航或设置页选中的页面。 */
        val selectedPage: MainPage = MainPage.Home,
        /** 主页资源、最近项目与多选模式的状态。 */
        val homeState: MainHomeState,
        /** 当前页面设置区域的可渲染状态。 */
        val settingsState: MainSettingsState,
        /** 当前页面互斥展示的对话框状态。 */
        val dialogState: MainDialogState = MainDialogState.None,
        /** 决定设置页的初始位置以及返回目标。 */
        val initialRoute: Route = Route.Main,
    ) : MainUiState()

    data class Finished(val previous: MainUiState) : MainUiState()

    companion object {
        fun finished(previous: MainUiState): MainUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/**
 * 更新当前最近区域，保留首页资源和其他页面状态。
 *
 * @param recent 已完成当前模式更新的最近区域状态。
 * @return 应发布的首页状态。
 */
internal fun MainUiState.Normal.withRecentState(recent: MainHomeRecentState): MainUiState.Normal =
    copy(homeState = homeState.copy(recentState = recent))

internal fun MainUiState.Normal.mergeResumeRefresh(
    homeState: MainHomeState,
    settingsState: MainSettingsState,
): MainUiState.Normal {
    // 保留二级设置子页位置；若生成参数页已无可用模型，则安全退回设置首页。
    val currentDestination = this.settingsState.destination
    val resolvedDestination = if (
        currentDestination == MainSettingsDestination.Generation
        && settingsState.providerState is MainProviderSettingsState.Empty
    ) {
        MainSettingsDestination.Overview
    } else {
        currentDestination
    }
    return copy(
        homeState = homeState.preserveBrowsingFrom(this.homeState),
        settingsState = settingsState.copy(
            destination = resolvedDestination,
            chatDataManagementState = this.settingsState.chatDataManagementState,
            // 恢复页面的读取可能挂起，索引进度以订阅期间收到的最新状态为准。
            searchIndexState = this.settingsState.searchIndexState,
            summaryState = settingsState.summaryState.copy(selectedTab = this.settingsState.summaryState.selectedTab),
        ),
    )
}

internal fun MainUiState.Normal.canOpenDialog(): Boolean {
    return dialogState == MainDialogState.None
        && settingsState.chatDataManagementState == MainChatDataManagementState.Idle
}

/** 首页互斥显示的确认对话框。 */
sealed class MainDialogState {
    data object None : MainDialogState()

    /** 首次启动或隐私协议版本不匹配时展示的隐私与本地数据说明弹窗。 */
    data object PrivacyNotice : MainDialogState()

    data object EnableSearchIndex : MainDialogState()

    data object DisableSearchIndex : MainDialogState()

    data class DeleteSelectedItems(
        /** 当前对象或操作涉及的数量。 */
        val count: Int,
        /** 当前页面是否正在执行删除操作。 */
        val isDeleting: Boolean = false
    ) : MainDialogState()

    data class RenameItem(
        /** 当前操作关联的列表项。 */
        val item: MainHomeItemSelection,
        /** 供界面展示或持久化的标题。 */
        val title: String,
        /** 当前页面是否正在执行保存操作。 */
        val isSaving: Boolean = false
    ) : MainDialogState()

    data object SelectProvider : MainDialogState()

    data object SelectImpersonationOutput : MainDialogState()

    data class EditGenerationParameter(
        /** 当前操作对应的生成参数。 */
        val parameter: MainGenerationParameter,
        /** 当前编辑控件中尚未提交的值。 */
        val draftValue: String
    ) : MainDialogState()

    data class DeletePersona(val id: Long, val name: String, val isLast: Boolean) :
        MainDialogState()

    data class CreatePersona(val name: String = "") : MainDialogState()

    data class EditUserDescription(
        val personaId: Long,
        /** 当前编辑器中尚未提交的文本草稿。 */
        val draftText: String
    ) : MainDialogState()

    data class ImportChatCharacterSelection(
        val persona: PersonaSelection = PersonaSelection(),
        /** 供界面展示或持久化的标题。 */
        val title: String,
        /** 导入数据中记录的原始角色名称。 */
        val sourceCharacterName: String,
        /** 当前会话或分组包含的消息数量。 */
        val messageCount: Int,
        /** 当前列表或对话框使用的搜索关键词。 */
        val query: String,
        /** 当前页面或流程可使用的角色列表。 */
        val characters: List<MainImportCharacterItem>,
        /** 按搜索条件过滤后实际展示的角色列表。 */
        val visibleCharacters: List<MainImportCharacterItem>,
        /** 当前选中角色的 ID。 */
        val selectedCharacterId: Long?,
        /** 图片恢复与正式导入共用一个互斥任务状态。 */
        val loadState: MainChatImportLoadState = MainChatImportLoadState.None,
        /** 外部图片只在用户授权目录后尝试恢复；统计不包含 Base64 内容。 */
        val externalImageCount: Int = 0,
        val resolvedImageCount: Int = 0,
    ) : MainDialogState()
}

/** 聊天存档确认页的任务状态，目录扫描完成后才允许正式导入。 */
sealed class MainChatImportLoadState {
    data object None : MainChatImportLoadState()

    data object ResolvingImages : MainChatImportLoadState()

    data object Importing : MainChatImportLoadState()

    /** 是否应阻止关闭弹窗或重复启动导入任务。 */
    val isBusy: Boolean get() = this !is None
}

/** 首页底部导航对应的一级页面。 */
enum class MainPage {
    Home,

    Settings
}

/** 校验最大生成 Token 是否大于等于上下文总 Token 限制。 */
internal fun MainDialogState.EditGenerationParameter.hasInvalidTokenRelationship(
    provider: LLMProvider,
): Boolean {
    val value = draftValue.toIntOrNull() ?: return false
    return when (parameter) {
        MainGenerationParameter.MaxTokens -> value >= provider.contextTokens
        MainGenerationParameter.ContextTokens -> value <= provider.maxTokens
        MainGenerationParameter.Temperature, MainGenerationParameter.TopP -> false
    }
}
