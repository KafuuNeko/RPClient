package me.kafuuneko.rpclient.model

import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess

/** 页面顶栏下方与模型状态对应的互斥提示条，避免在 UiState 中堆叠多个布尔开关。 */
sealed class ProviderBannerState {
    /** 当前模型配置可用且无需额外授权提示。 */
    data object None : ProviderBannerState()

    /** 当前没有可用的已启用模型配置，点击后引导前往模型配置页。 */
    data object NoProvider : ProviderBannerState()

    /** 当前模型明确指向局域网主机且系统缺少局域网访问权限。 */
    data class LocalNetworkPermission(val openSettings: Boolean) : ProviderBannerState()
}

/** 模型配置相关页面的局域网授权横幅状态，将展示开关与跳转模式收敛为单一节点。 */
sealed class LocalNetworkBannerState {
    /** 当前无需展示局域网授权提示。 */
    data object Hidden : LocalNetworkBannerState()

    /** 当前应展示局域网授权提示，[openSettings] 决定直接弹窗还是跳转系统设置。 */
    data class Visible(val openSettings: Boolean) : LocalNetworkBannerState()
}

/**
 * 根据模型可用性与 Android 17 局域网权限状态解析顶部互斥提示条状态。
 * @param hasAvailableProvider 当前页面是否存在已启用的可用模型配置。
 * @param hasExplicitLocalNetworkProvider 生效模型是否明确指向局域网主机。
 * @param localNetworkAccess 当前系统的局域网授权状态。
 * @return 页面顶栏下方应展示的互斥提示条状态。
 */
internal fun resolveProviderBannerState(
    hasAvailableProvider: Boolean,
    hasExplicitLocalNetworkProvider: Boolean,
    localNetworkAccess: LocalNetworkAccess,
): ProviderBannerState = when {
    !hasAvailableProvider -> ProviderBannerState.NoProvider
    hasExplicitLocalNetworkProvider && localNetworkAccess != LocalNetworkAccess.Available -> {
        ProviderBannerState.LocalNetworkPermission(
            openSettings = localNetworkAccess == LocalNetworkAccess.SettingsRequired,
        )
    }

    else -> ProviderBannerState.None
}

/**
 * 根据配置是否可能经过局域网与系统权限状态解析授权横幅状态。
 * @param mayRequireLocalNetwork 当前配置或列表是否包含可能走局域网的模型地址。
 * @param localNetworkAccess 当前系统的局域网授权状态。
 * @return 模型配置页应展示的局域网授权横幅状态。
 */
internal fun resolveLocalNetworkBannerState(
    mayRequireLocalNetwork: Boolean,
    localNetworkAccess: LocalNetworkAccess,
): LocalNetworkBannerState {
    if (!mayRequireLocalNetwork || localNetworkAccess == LocalNetworkAccess.Available) {
        return LocalNetworkBannerState.Hidden
    }
    return LocalNetworkBannerState.Visible(
        openSettings = localNetworkAccess == LocalNetworkAccess.SettingsRequired,
    )
}
