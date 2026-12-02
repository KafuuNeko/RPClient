package me.kafuuneko.rpclient.feature.storyeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.TransactionTooLargeException
import android.widget.Toast
import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R

/** 限制 UTF-16 文本大小，为 Binder 事务和同进程并发传输留出空间。 */
internal fun Context.canCopyStoryText(length: Int): Boolean {
    if (length <= MAX_CLIPBOARD_CHARACTERS) return true
    showStoryClipboardSizeError()
    return false
}

internal fun Context.copyStoryText(text: String, @StringRes label: Int): Boolean {
    if (!canCopyStoryText(text.length)) return false
    return try {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(label), text))
        true
    } catch (error: RuntimeException) {
        handleStoryClipboardSizeError(error)
        false
    }
}

internal fun Context.handleStoryClipboardSizeError(error: RuntimeException) {
    if (generateSequence<Throwable>(error) { it.cause }.none { it is TransactionTooLargeException }) {
        throw error
    }
    showStoryClipboardSizeError()
}

private fun Context.showStoryClipboardSizeError() {
    Toast.makeText(this, R.string.story_clipboard_too_large, Toast.LENGTH_SHORT).show()
}

private const val MAX_CLIPBOARD_CHARACTERS = 240_000
