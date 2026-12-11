package me.kafuuneko.rpclient.ui.permission

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toUri
import me.kafuuneko.rpclient.libs.llm.isLocalNetworkPermissionMissing

/**
 * 判断系统是否仍允许直接向用户再次展示局域网权限说明弹窗。
 * @return Android 17 及以上且系统建议展示权限说明时为 true。
 */
internal fun Activity.shouldShowLocalNetworkPermissionRationale(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
        shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK)

/**
 * 在 Android 17 及以上发起局域网访问授权，或在永久拒绝后跳转至应用系统设置页。
 * @param openSettings true 时直接打开应用详情页，false 时拉起系统运行时权限弹窗。
 * @param launcher 宿主预先注册的单项权限请求启动器。
 */
internal fun Activity.launchLocalNetworkAccessRequest(
    openSettings: Boolean,
    launcher: ActivityResultLauncher<String>,
) {
    if (!isLocalNetworkPermissionMissing()) return
    // 系统拒绝再次弹出授权时，用户仍可从应用设置更改权限。
    if (openSettings) {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:$packageName".toUri(),
            ),
        )
    } else {
        launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
}
