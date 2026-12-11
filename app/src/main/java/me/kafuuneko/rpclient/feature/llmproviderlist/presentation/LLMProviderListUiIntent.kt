package me.kafuuneko.rpclient.feature.llmproviderlist.presentation

/** 模型配置列表页的用户意图。 */
sealed class LLMProviderListUiIntent {
    data object Init : LLMProviderListUiIntent()

    data object Resume : LLMProviderListUiIntent()

    data object Back : LLMProviderListUiIntent()

    data object CreateProvider : LLMProviderListUiIntent()

    data class EditProvider(val providerId: String) : LLMProviderListUiIntent()

    data class CloneProvider(val providerId: String) : LLMProviderListUiIntent()

    data class ToggleProviderEnabled(
        val providerId: String,
        val isEnabled: Boolean
    ) : LLMProviderListUiIntent()

    data class ShowDeleteProviderDialog(val providerId: String) : LLMProviderListUiIntent()

    data object ConfirmDeleteProvider : LLMProviderListUiIntent()

    data object DismissDialog : LLMProviderListUiIntent()

    /** 同步 Android 17 局域网访问权限的实时状态与说明弹窗标记。 */
    data class LocalNetworkPermissionChanged(
        val showRationale: Boolean,
    ) : LLMProviderListUiIntent()

    /** 用户在模型配置列表页点击允许连接局域网模型。 */
    data class AllowLocalNetwork(val openSettings: Boolean = false) : LLMProviderListUiIntent()
}
