package me.kafuuneko.rpclient.libs.llm

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toUri
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 官方云端预设默认指向公网服务，无需为它们额外展示局域网授权提示。 */
private val KnownPublicProviderHosts = setOf(
    "api.deepseek.com",
    "generativelanguage.googleapis.com",
    "api.anthropic.com",
    "api.openai.com",
    "openrouter.ai",
    "api.x.ai",
)

/** 局域网连接可用，或用户可以通过系统弹窗、应用设置授权。 */
enum class LocalNetworkAccess { Available, Requestable, SettingsRequired }

/**
 * 结合系统授权、说明标记与当前安装的拒绝记录，解析局域网授权入口。
 * @param missing 当前系统是否缺少局域网访问权限。
 * @param showRationale 系统是否仍允许直接弹出权限请求说明。
 * @param denialObserved 当前安装是否曾观察到权限说明标记。
 * @return 当前页面应呈现的局域网授权状态。
 */
internal fun resolveLocalNetworkAccess(
    missing: Boolean,
    showRationale: Boolean,
    denialObserved: Boolean,
): LocalNetworkAccess = when {
    !missing -> LocalNetworkAccess.Available
    showRationale -> LocalNetworkAccess.Requestable
    denialObserved -> LocalNetworkAccess.SettingsRequired
    else -> LocalNetworkAccess.Requestable
}

/**
 * 维护当前安装的局域网授权入口。
 *
 * - 用系统的权限说明标记确认曾有拒绝记录，取消首次弹窗无需写入。
 * - 记录放在不备份目录，便携备份和系统备份恢复后以目标设备的权限为准。
 */
internal class LocalNetworkPermissionStore(private val mContext: Context) {
    private val mMutex = Mutex()

    /**
     * 根据实时授权状态同步本机拒绝记录。
     * @param showRationale 页面宿主从系统查询到的权限说明标记。
     * @return 页面应呈现的授权入口。
     */
    suspend fun sync(showRationale: Boolean): LocalNetworkAccess {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return LocalNetworkAccess.Available
        return mMutex.withLock {
            withContext(Dispatchers.IO) {
                // 多个页面共用同一记录，读取实际授权状态后再决定是否更新标记文件。
                val missing = mContext.isLocalNetworkPermissionMissing()
                val marker = mContext.noBackupFilesDir.resolve("local-network-denial")
                if (!missing) {
                    // 授权后清除记录，系统随后撤销授权时可重新弹出请求。
                    marker.delete()
                } else if (showRationale) {
                    try {
                        marker.createNewFile()
                    } catch (_: IOException) {
                        // 标记写入失败时，用户仍可从模型配置页进入系统设置。
                    }
                }
                resolveLocalNetworkAccess(
                    missing = missing,
                    showRationale = showRationale,
                    denialObserved = marker.isFile,
                )
            }
        }
    }
}

/**
 * 判断当前系统是否缺少访问局域网模型所需的运行时权限。
 *
 * Android 17 起，访问局域网模型需要单独授权；公网和同一用户的回环服务仍可直接使用。
 * @return 当前设备运行在 Android 17 及以上且尚未授予局域网访问权限时为 true。
 */
internal fun Context.isLocalNetworkPermissionMissing(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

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

/**
 * 判断该模型配置在 Android 17 上是否可能经过局域网访问。
 *
 * - 同一用户的回环地址（localhost、127.0.0.0/8、::1）不受局域网权限限制；
 * - 已知官方云端服务主机直接走公网，避免干扰仅使用在线模型的用户；
 * - 自定义服务、私网地址或可能走内网分流 DNS 的域名保留局域网授权入口与提示。
 * @param providerType 模型配置所选的供应商类型。
 * @param baseUrl 用户配置的服务基础地址。
 * @return 可能需要局域网访问权限时为 true。
 */
internal fun mayRequireLocalNetworkAccess(
    providerType: LLMProviderType,
    baseUrl: String,
): Boolean {
    val host = extractNormalizedHost(baseUrl)
    if (host.isNullOrEmpty()) return providerType == LLMProviderType.Custom
    if (host.isLoopbackHost()) return false
    if (host in KnownPublicProviderHosts) return false
    return true
}

/**
 * 判断地址是否明确指向局域网主机，用于在对话与写作页前置展示非侵入式授权引导。
 *
 * - 仅识别私网 IPv4、链路本地地址、IPv6 ULA/链路本地地址、mDNS、home.arpa 及单标签局域网主机名；
 * - 显式排除本机回环地址与公网多标签域名，避免干扰使用第三方公网代理的用户。
 * @param baseUrl 用户配置的服务基础地址。
 * @return 主机明确属于局域网范围时为 true。
 */
internal fun isExplicitLocalNetworkHost(baseUrl: String): Boolean {
    val host = extractNormalizedHost(baseUrl) ?: return false
    if (host.isLoopbackHost()) return false
    // 先检查纯数字 IPv4 与 IPv6 地址，避免触发任何阻塞式 DNS 解析。
    val ipv4Octets = host.parseIpv4Octets()
    if (ipv4Octets != null) return ipv4Octets.isPrivateOrLinkLocalIpv4()
    if (':' in host) return host.isLocalNetworkIpv6()
    if (host == "local" || host.endsWith(".local")) return true
    if (host == "home.arpa" || host.endsWith(".home.arpa")) return true
    return '.' !in host
}

/** 兼容用户省略协议头的输入，仅提取规范化主机名而不暴露原始地址。 */
private fun extractNormalizedHost(baseUrl: String): String? {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return null
    val hasScheme = "://" in trimmed ||
        trimmed.startsWith("http:", ignoreCase = true) ||
        trimmed.startsWith("https:", ignoreCase = true)
    val parsed = trimmed.toHttpUrlOrNull() ?: if (hasScheme) null else {
        "http://$trimmed".toHttpUrlOrNull()
    }
    return parsed?.host?.removeSuffix(".")?.takeIf { it.isNotEmpty() }
}

/** 判断规范化后的主机名是否指向本机回环接口。 */
private fun String.isLoopbackHost(): Boolean {
    if (this == "localhost" || endsWith(".localhost") || this == "::1") return true
    val ipv4 = parseIpv4Octets()
    if (ipv4 != null) return ipv4.first() == 127
    val mappedIpv4 = parseIpv4MappedIpv6Octets()
    return mappedIpv4 != null && mappedIpv4.first() == 127
}

/** 判断 IPv6 字面量是否属于 ULA、链路本地或私网 IPv4 映射地址。 */
private fun String.isLocalNetworkIpv6(): Boolean {
    val withoutZone = substringBefore('%')
    val mappedIpv4 = withoutZone.parseIpv4MappedIpv6Octets()
    if (mappedIpv4 != null) return mappedIpv4.isPrivateOrLinkLocalIpv4()
    if (withoutZone.startsWith(":")) return false
    val firstHextet = withoutZone.substringBefore(':').toIntOrNull(radix = 16) ?: return false
    return firstHextet in 0xFC00..0xFDFF || firstHextet in 0xFE80..0xFEBF
}

/** 解析点分十进制 IPv4 的四个八位组，格式非法时返回 null。 */
private fun String.parseIpv4Octets(): IntArray? {
    val parts = split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for (index in parts.indices) {
        val value = parts[index].toIntOrNull() ?: return null
        if (value !in 0..255) return null
        octets[index] = value
    }
    return octets
}

/** 解析 IPv4 映射的 IPv6 地址（::ffff:a.b.c.d 或 ::ffff:hhhh:hhhh）。 */
private fun String.parseIpv4MappedIpv6Octets(): IntArray? {
    if (!startsWith("::ffff:")) return null
    val tail = removePrefix("::ffff:")
    tail.parseIpv4Octets()?.let { octets -> return octets }
    val hexParts = tail.split(':')
    if (hexParts.size != 2) return null
    val high = hexParts[0].toIntOrNull(radix = 16) ?: return null
    val low = hexParts[1].toIntOrNull(radix = 16) ?: return null
    if (high !in 0..0xFFFF || low !in 0..0xFFFF) return null
    return intArrayOf((high shr 8) and 0xFF, high and 0xFF, (low shr 8) and 0xFF, low and 0xFF)
}

/** 判断 IPv4 八位组是否属于 RFC 1918 私网或 RFC 3927 链路本地网段。 */
private fun IntArray.isPrivateOrLinkLocalIpv4(): Boolean {
    val first = this[0]
    val second = this[1]
    return first == 10 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168) ||
        (first == 169 && second == 254)
}
