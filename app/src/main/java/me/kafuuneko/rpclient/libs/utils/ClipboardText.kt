package me.kafuuneko.rpclient.libs.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.TransactionTooLargeException
import android.widget.Toast
import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R

/**
 * 预留 Binder 事务和并发传输所需的空间，超限时提示用户缩短选区。
 * @param length 要复制的 UTF-16 文本长度。
 * @return 文本是否在应用的剪贴板大小限制内。
 */
internal fun Context.canCopyClipboardText(length: Int): Boolean {
    if (length <= MAX_CLIPBOARD_CHARACTERS) return true
    showClipboardSizeError()
    return false
}

/**
 * 将纯文本写入系统剪贴板，写入成功后由系统或应用提供反馈。
 * @param text 要复制的完整文本。
 * @param label 剪贴板条目的标签资源。
 */
internal fun Context.copyTextToClipboard(text: String, @StringRes label: Int) {
    if (!canCopyClipboardText(text.length)) return
    try {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(label), text))
    } catch (error: Exception) {
        handleClipboardSizeError(error)
        return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }
}

/**
 * 统一提示剪贴板事务过大，包含经系统服务包装的异常。
 * @param error 调用系统剪贴板时抛出的异常。
 * @throws Exception 无法按剪贴板大小超限处理的原始异常。
 */
internal fun Context.handleClipboardSizeError(error: Exception) {
    if (generateSequence<Throwable>(error) { it.cause }.none { it is TransactionTooLargeException }) {
        throw error
    }
    showClipboardSizeError()
}

private fun Context.showClipboardSizeError() {
    Toast.makeText(this, R.string.clipboard_text_too_large, Toast.LENGTH_SHORT).show()
}

private const val MAX_CLIPBOARD_CHARACTERS = 240_000
