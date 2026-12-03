package me.kafuuneko.rpclient.libs.llm

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Android 17 起，访问局域网模型需要单独授权；公网和同一用户的回环服务仍可直接使用。 */
internal fun Context.isLocalNetworkPermissionMissing(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
