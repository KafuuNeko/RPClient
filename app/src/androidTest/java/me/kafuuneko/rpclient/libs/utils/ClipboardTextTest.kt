package me.kafuuneko.rpclient.libs.utils

import android.content.ClipboardManager
import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 验证过大的多字节文本不会影响下一次正常复制。 */
class ClipboardTextTest {
    @get:Rule
    val compose = createComposeRule()

    /** 系统剪贴板保留上一条内容，后续的普通写入仍成功。 */
    @Test
    fun oversizedCopyPreservesPreviousTextAndAllowsNextCopy() {
        compose.setContent { Text("Clipboard test") }
        compose.runOnIdle {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val previous = clipboard.primaryClip
            try {
                context.copyTextToClipboard("Previous snippet", R.string.message)
                // 多字节正文可突破 Binder 单次传输上限，应用应在写入前提示用户。
                context.copyTextToClipboard("界".repeat(500_000), R.string.message)
                assertEquals(
                    "Previous snippet",
                    clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                )
                context.copyTextToClipboard("Next snippet", R.string.message)
                assertEquals("Next snippet", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            } finally {
                if (previous != null) clipboard.setPrimaryClip(previous)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
            }
        }
    }
}
