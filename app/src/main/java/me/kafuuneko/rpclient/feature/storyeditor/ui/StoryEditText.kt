package me.kafuuneko.rpclient.feature.storyeditor.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.doOnPreDraw
import androidx.core.widget.TextViewCompat
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.canCopyStoryText
import me.kafuuneko.rpclient.feature.storyeditor.handleStoryClipboardSizeError
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryDraftSnapshot
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditedTextRange
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorEdit
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryStreamingTail
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryTextPatch
import me.kafuuneko.rpclient.ui.widgets.PixelScrollIndicatorState

/** 故事页的主线程正文通道，原生输入可在回调返回前确认草稿版本。 */
internal class StoryDraftAccess(
    val read: (chapterId: Long) -> StoryDraftSnapshot?,
    val acceptsInput: (chapterId: Long, version: Long) -> Boolean,
    val submitEdit: (StoryEditorEdit) -> Long?,
    val submitComposition: (chapterId: Long, version: Long, composing: Boolean) -> Unit,
)

internal val LocalStoryDraftAccess = staticCompositionLocalOf<StoryDraftAccess?> { null }

internal data class StoryNativeViewport(
    val offset: Int,
    val selectionStart: Int,
    val selectionEnd: Int,
    val offsetInLine: Int,
)

internal data class StoryNativeTextStyle(
    val fontSize: Float,
    val lineHeight: Int,
    val letterSpacing: Float,
    val typeface: Typeface?,
    val textColor: Int,
    val accent: Int,
    val selectionColor: Int,
    val backgroundHighlight: Int,
    val hintColor: Int,
)

/** 映射原生滚动范围到 Compose 可拖动滑块，滚动只失效绘制层。 */
internal class StoryNativeScroll : PixelScrollIndicatorState {
    private val metrics = mutableStateOf(StoryScrollMetrics(0, 0, 0))
    private val scrolling = mutableStateOf(false)
    var view: StoryEditText? = null
        private set

    override val value get() = metrics.value.offset
    override val maxValue get() = metrics.value.maxOffset
    override val viewportSize get() = metrics.value.viewport
    override val isScrolling get() = scrolling.value

    override suspend fun scrollTo(offset: Int) {
        view?.scrollVerticallyTo(offset)
    }

    fun attach(editor: StoryEditText) {
        view = editor
        update(editor)
    }

    fun detach(editor: StoryEditText) {
        if (view !== editor) return
        view = null
        metrics.value = StoryScrollMetrics(0, 0, 0)
        scrolling.value = false
    }

    fun update(editor: StoryEditText) {
        if (view !== editor) return
        val next = editor.scrollMetrics()
        if (next.offset != metrics.value.offset) scrolling.value = true
        metrics.value = next
    }

    fun stop(editor: StoryEditText) {
        if (view === editor) scrolling.value = false
    }
}

internal data class StoryScrollMetrics(val offset: Int, val maxOffset: Int, val viewport: Int)

/**
 * 连续章节的原文视图。
 *
 * - Android 按受影响的段落更新 DynamicLayout，文档变化通过原生 Editable 做局部替换。
 * - 输入、外部修订和未落库的 AI 文本分别跟踪版本，程序化更新不会写回手动编辑历史。
 */
internal class StoryEditText(
    context: Context,
    private val chapterId: Long,
    private val access: StoryDraftAccess?,
    private val nativeScroll: StoryNativeScroll,
    private val onUndo: () -> Unit,
    private val onRedo: () -> Unit,
) : EditText(ContextThemeWrapper(context, R.style.ThemeOverlay_RPClient_StoryEditor)) {
    private var mVersion = UNBOUND_VERSION
    private var mApplying = false
    private var mEditable = true
    private var mRemovedText = ""
    private var mAppearance: StoryNativeTextStyle? = null
    private var mTail: StoryStreamingTail? = null
    private var mSearchRange: StoryEditedTextRange? = null
    private var mGeneratedVersion = UNBOUND_VERSION
    private var mHighlight: StoryEditedTextRange? = null
    private var mHighlightBackground: BackgroundColorSpan? = null
    private var mHighlightForeground: ForegroundColorSpan? = null
    private var mResync = false
    private var mScrollRequest = 0L
    private val mStopScrolling = Runnable { nativeScroll.stop(this) }
    private val mReportComposition = Runnable { reportComposition() }

    init {
        // 文档由 Room 恢复，避免把正文交给 Autofill 或 Activity 状态事务。
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setHorizontallyScrolling(false)
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE

        // 在外部修订还未送达视图时，输入法不能编辑旧版本。
        filters = arrayOf(
            InputFilter { _, _, _, destination, start, end ->
                if (mApplying || mEditable && access?.acceptsInput?.invoke(
                        chapterId,
                        mVersion
                    ) != false
                ) {
                    null
                } else {
                    destination.subSequence(start, end)
                }
            },
        )
        addTextChangedListener(createTextWatcher())
    }

    /** 更新样式，同一个外观在输入期间不会触发 TextView 属性修改。 */
    fun applyAppearance(appearance: StoryNativeTextStyle, placeholder: String) {
        if (mAppearance == appearance && hint == placeholder) return
        mAppearance = appearance
        typeface = appearance.typeface
        setTextSize(TypedValue.COMPLEX_UNIT_PX, appearance.fontSize)
        letterSpacing = appearance.letterSpacing
        TextViewCompat.setLineHeight(this, appearance.lineHeight)
        setTextColor(appearance.textColor)
        setHintTextColor(appearance.hintColor)
        highlightColor = appearance.selectionColor
        hint = placeholder
        if (Build.VERSION.SDK_INT >= 29) {
            textCursorDrawable = textCursorDrawable?.mutate()?.apply { setTint(appearance.accent) }
        }
        applyHighlight(mHighlight, force = true)
    }

    /** 同步锁定状态、外部修订、生成尾部和绝对偏移定位请求。 */
    fun sync(
        document: StoryEditorDocument,
        editable: Boolean,
        viewport: StoryNativeViewport?
    ): Boolean {
        if (mEditable != editable) {
            mEditable = editable
            isCursorVisible = editable
            if (!editable) finishComposition()
        }
        if (document.draftVersion < mVersion) return false
        val mounting = mVersion == UNBOUND_VERSION
        val selection = if (mounting || mResync) viewport else null
        // 手动补丁已写入 Editable，只有外部变更才同步文本。
        mApplying = true
        try {
            if (mVersion != document.draftVersion || mResync) syncDraft(document, selection)
            if (mVersion != document.draftVersion) return false
            syncTail(document.streamingTail)
            applyHighlight(document.searchRange ?: document.latestEditedRange)
        } finally {
            mApplying = false
        }
        updateLocation(document, mounting, selection)
        return true
    }

    private fun syncDraft(document: StoryEditorDocument, viewport: StoryNativeViewport?) {
        val update = document.update
        if (!mResync && update != null && update.previousVersion == mVersion && update.patch.matches(
                text
            )
        ) {
            applyExternalPatch(update.patch)
            mVersion = document.draftVersion
            return
        }
        val snapshot = if (access == null) {
            StoryDraftSnapshot(document.draftVersion, document.content)
        } else {
            access.read(chapterId) ?: return
        }
        if (snapshot.version != document.draftVersion) return

        // 仅首次挂载或错过外部版本时整章替换；恢复选择使用 UTF-16 偏移。
        val start = viewport?.selectionStart ?: selectionStart
        val end = viewport?.selectionEnd ?: selectionEnd
        setText(snapshot.content)
        setSelection(start.coerceIn(0, length()), end.coerceIn(0, length()))
        mTail = null
        mHighlight = null
        mVersion = snapshot.version
        mResync = false
    }

    private fun applyExternalPatch(patch: StoryTextPatch) {
        val tail = mTail
        if (tail != null && patch.start == tail.start && patch.replacedText.isEmpty()) {
            // 提交前的清洗只可能改变尾部。保留相同前缀，避免删除再插入整个生成段。
            val prefix = tail.text.commonPrefixWith(patch.insertedText).length
            text.replace(
                tail.start + prefix,
                length(),
                patch.insertedText,
                prefix,
                patch.insertedText.length
            )
        } else {
            removeTail()
            text.replace(patch.start, patch.end, patch.insertedText)
        }
        mTail = null
    }

    private fun syncTail(tail: StoryStreamingTail?) {
        val old = mTail
        if (old == tail) return
        if (tail == null) {
            removeTail()
            return
        }
        val followEnd =
            old == null || scrollMetrics().let { it.maxOffset - it.offset <= height / 8 }
        val unchangedLength = if (old?.token === tail.token) old.text.length else 0
        if (unchangedLength == 0) removeTail()
        // 同一流的片段只增长，视图即使略过了中间的状态也能补齐尾巴。
        text.replace(
            tail.start + unchangedLength,
            length(),
            tail.text,
            unchangedLength,
            tail.text.length
        )
        mTail = tail
        if (followEnd) afterLayout { scrollVerticallyTo(scrollMetrics().maxOffset) }
    }

    private fun removeTail() {
        val old = mTail ?: return
        text.delete(old.start, length())
        mTail = null
    }

    private fun applyHighlight(range: StoryEditedTextRange?, force: Boolean = false) {
        val valid = range?.takeIf { it.end <= length() }
        val spanMatches = valid == null || mHighlightBackground?.let {
            text.getSpanStart(it) == valid.start && text.getSpanEnd(it) == valid.end
        } == true
        if (valid == mHighlight && !force && spanMatches) return
        mHighlightBackground?.let { text.removeSpan(it) }
        mHighlightForeground?.let { text.removeSpan(it) }
        mHighlightBackground = null
        mHighlightForeground = null
        mHighlight = valid
        val appearance = mAppearance
        if (valid == null || appearance == null) return

        // 颜色跨度只重绘，字体度量与折行保持稳定。
        mHighlightBackground = BackgroundColorSpan(appearance.backgroundHighlight).also {
            text.setSpan(it, valid.start, valid.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        mHighlightForeground = ForegroundColorSpan(appearance.accent).also {
            text.setSpan(it, valid.start, valid.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun updateLocation(
        document: StoryEditorDocument,
        mounting: Boolean,
        viewport: StoryNativeViewport?,
    ) {
        val search = document.searchRange
        val generated = document.generatedRange
        when {
            search != null && search != mSearchRange && search.end <= length() && (!mounting || viewport == null) -> {
                setSelection(search.start, search.end)
                scrollToOffset(search.start)
            }

            generated != null && document.draftVersion != mGeneratedVersion -> {
                mGeneratedVersion = document.draftVersion
                scrollToOffset(generated.start)
            }

            mounting && viewport != null && document.streamingTail == null ->
                scrollToOffset(viewport.offset, viewport.offsetInLine)
        }
        mSearchRange = search
    }

    /** 读取顶端文本偏移和选择，用于自适应布局替换与 Markdown 切换。 */
    fun viewport(): StoryNativeViewport {
        val layout = layout
        val line = layout?.getLineForVertical(scrollY) ?: 0
        val offset = layout?.getLineStart(line) ?: 0
        return StoryNativeViewport(
            offset = offset,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            offsetInLine = scrollY - (layout?.getLineTop(line) ?: 0),
        )
    }

    /** 等待 Android 布局完成后，以原文字符偏移定位。 */
    fun scrollToOffset(offset: Int, offsetInLine: Int = 0) {
        afterLayout {
            val currentLayout = layout ?: return@afterLayout
            val line = currentLayout.getLineForOffset(offset.coerceIn(0, length()))
            scrollVerticallyTo(currentLayout.getLineTop(line) + offsetInLine)
        }
    }

    private fun afterLayout(action: () -> Unit) {
        val request = ++mScrollRequest
        doOnPreDraw { if (mScrollRequest == request) action() }
    }

    fun scrollMetrics(): StoryScrollMetrics {
        val viewport = computeVerticalScrollExtent()
        return StoryScrollMetrics(
            offset = scrollY,
            maxOffset = (computeVerticalScrollRange() - viewport).coerceAtLeast(0),
            viewport = viewport,
        )
    }

    fun scrollVerticallyTo(y: Int) {
        scrollTo(scrollX, y.coerceIn(0, scrollMetrics().maxOffset))
    }

    fun finishComposition() {
        BaseInputConnection.removeComposingSpans(text)
        reportComposition()
    }

    fun hideKeyboard() {
        finishComposition()
        context.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    fun release() {
        removeCallbacks(mStopScrolling)
        removeCallbacks(mReportComposition)
        access?.submitComposition?.invoke(chapterId, mVersion, false)
        nativeScroll.detach(this)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        nativeScroll.update(this)
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        nativeScroll.update(this)
        removeCallbacks(mStopScrolling)
        postDelayed(mStopScrolling, SCROLL_IDLE_DELAY_MILLIS)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!mEditable) return null
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(connection, false) {
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean =
                super.setComposingText(text, newCursorPosition).also { reportComposition() }

            override fun setComposingRegion(start: Int, end: Int): Boolean =
                super.setComposingRegion(start, end).also { reportComposition() }

            override fun finishComposingText(): Boolean =
                super.finishComposingText().also { reportComposition() }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean =
                super.commitText(text, newCursorPosition).also { reportComposition() }

            override fun endBatchEdit(): Boolean =
                super.endBatchEdit().also { reportComposition() }
        }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (mEditable && event.isCtrlPressed) {
            if (keyCode == KeyEvent.KEYCODE_Z) {
                if (event.isShiftPressed) onRedo() else onUndo()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_Y) {
                onRedo()
                return true
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        when (id) {
            android.R.id.undo -> {
                if (mEditable) onUndo()
                return true
            }

            android.R.id.redo -> {
                if (mEditable) onRedo()
                return true
            }

            android.R.id.cut, android.R.id.copy -> {
                if (!context.canCopyStoryText(kotlin.math.abs(selectionEnd - selectionStart))) return true
                if (id == android.R.id.cut && !mEditable) return true
            }

            android.R.id.paste, android.R.id.pasteAsPlainText -> {
                return !mEditable || super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
            }
        }
        return try {
            super.onTextContextMenuItem(id)
        } catch (error: RuntimeException) {
            if (id != android.R.id.copy && id != android.R.id.cut) throw error
            context.handleStoryClipboardSizeError(error)
            true
        }
    }

    private fun createTextWatcher(): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (!mApplying) mRemovedText = s.subSequence(start, start + count).toString()
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            if (mApplying || access == null) return
            val insertedText = s.subSequence(start, start + count).toString()
            if (mRemovedText == insertedText) return
            // 只复制实际替换的旧文本和新文本；同步返回已接收的版本。
            val version = access.submitEdit(
                StoryEditorEdit(
                    chapterId = chapterId,
                    version = mVersion,
                    patch = StoryTextPatch(start, mRemovedText, insertedText),
                    isComposing = (s as? Spannable)?.let {
                        BaseInputConnection.getComposingSpanStart(
                            it
                        ) >= 0
                    } == true,
                ),
            )
            if (version == null) {
                // 过滤器通常已拦截迟到的输入；重入回调外恢复被拒的修改。
                mResync = true
                post {
                    if (!mResync) return@post
                    recoverRejectedEdit()
                }
            } else {
                mVersion = version
            }
        }

        override fun afterTextChanged(s: Editable) {
            if (mApplying) return
            mRemovedText = ""
            removeCallbacks(mReportComposition)
            post(mReportComposition)
        }
    }

    private fun recoverRejectedEdit() {
        val snapshot = access?.read?.invoke(chapterId) ?: return
        val start = selectionStart.coerceIn(0, snapshot.content.length)
        val end = selectionEnd.coerceIn(0, snapshot.content.length)
        mApplying = true
        try {
            setText(snapshot.content)
            setSelection(start, end)
            mVersion = snapshot.version
            mTail = null
            applyHighlight(mHighlight, force = true)
            mResync = false
        } finally {
            mApplying = false
        }
    }

    private fun reportComposition() {
        if (mApplying || mVersion == UNBOUND_VERSION) return
        access?.submitComposition?.invoke(
            chapterId,
            mVersion,
            BaseInputConnection.getComposingSpanStart(text) >= 0
        )
    }
}

private const val UNBOUND_VERSION = -1L
private const val SCROLL_IDLE_DELAY_MILLIS = 120L
