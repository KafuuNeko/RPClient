package me.kafuuneko.rpclient.libs.llm

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.model.GenerationFailureAction
import me.kafuuneko.rpclient.model.toGenerationFailurePresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** 验证 Android 17 的局域网授权记录和模型失败恢复可以独立工作。 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 37)
class LocalNetworkAccessFlowTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** 取消首次弹窗继续允许重试；只有观察到拒绝才留下供重启使用的记录。 */
    @Test
    fun cancellationDoesNotPersistDenialAndGrantClearsObservedDenial() = runBlocking {
        val context = permissionContext()
        val store = LocalNetworkPermissionStore(context)
        assertEquals(LocalNetworkAccess.Requestable, store.sync(showRationale = false))
        assertEquals(emptyList<String>(), context.noBackupFilesDir.list().orEmpty().toList())

        // 首次拒绝仍能请求；再次拒绝后，后续页面可依据本机记录直达设置。
        assertEquals(LocalNetworkAccess.Requestable, store.sync(showRationale = true))
        val restarted = LocalNetworkPermissionStore(context)
        assertEquals(LocalNetworkAccess.SettingsRequired, restarted.sync(showRationale = false))

        // 从设置授权再撤销时，过去的两次拒绝不会挡住新的权限请求。
        context.granted = true
        assertEquals(LocalNetworkAccess.Available, restarted.sync(showRationale = false))
        context.granted = false
        assertEquals(LocalNetworkAccess.Requestable, restarted.sync(showRationale = false))
    }

    /** 自定义服务超时且未授权时，保留重试并提供独立的配置入口。 */
    @Test
    fun customEndpointTimeoutKeepsRetryAlongsidePermissionGuide() {
        val context = permissionContext()
        val error = LLMProviderRequestException(
            providerName = "Custom gateway",
            requestCause = SocketTimeoutException("Connection timed out"),
            mayRequireLocalNetwork = true,
        )
        val failure = requireNotNull(
            error.toGenerationFailurePresentation(
                context = context,
                fallbackMessageResId = R.string.generation_failed,
            )
        )

        assertEquals(GenerationFailureAction.Retry, failure.action)
        assertEquals(context.getString(R.string.generation_error_network_lan_hint), failure.message)
        assertNotNull(failure.modelSettingsGuide)
    }

    /** 使用临时目录和可控系统权限快照运行真实的授权记录逻辑。 */
    private fun permissionContext(): PermissionContext = PermissionContext(
        base = InstrumentationRegistry.getInstrumentation().targetContext,
        mDirectory = temporaryFolder.newFolder(),
    )

    /** 提供测试会话自己的权限状态和不参与备份的记录目录。 */
    private class PermissionContext(base: Context, private val mDirectory: File) :
        ContextWrapper(base) {
        var granted = false

        /** 将局域网权限的读取限制在本次测试的状态，保留其余系统查询。 */
        override fun checkSelfPermission(permission: String): Int {
            if (permission != Manifest.permission.ACCESS_LOCAL_NETWORK) return super.checkSelfPermission(
                permission
            )
            return if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }

        /** 返回独立的权限记录目录，避免测试改变应用实际的授权记录。 */
        override fun getNoBackupFilesDir(): File = mDirectory
    }
}
