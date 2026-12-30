package me.kafuuneko.rpclient.feature.storyeditor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.text.LineBreaker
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
import android.view.ViewStructure
import android.view.autofill.AutofillValue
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
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryDraftSnapshot
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditedTextRange
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryStreamingTail
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryTextPatch
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorInputIntent
import me.kafuuneko.rpclient.libs.utils.canCopyClipboardText
import me.kafuuneko.rpclient.libs.utils.handleClipboardSizeError
import me.kafuuneko.rpclient.ui.widgets.PixelScrollIndicatorState
import kotlin.math.abs

/** 故事页的主线程正文通道，原生输入可在回调返回前确认草稿版本。 */
internal class StoryDraftAccess(
    val read: (chapterId: Long) -> StoryDraftSnapshot?,
    val acceptsInput: (chapterId: Long, version: Long) -> Boolean,
    val emitEdit: (StoryEditorInputIntent.EditDraft) -> Long?,
    val emitComposition: (StoryEditorInputIntent.ChangeComposition) -> Unit,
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
    private val mMetrics = mutableStateOf(StoryScrollMetrics(0, 0, 0))
    private val mScrolling = mutableStateOf(false)
    var view: StoryEditText? = null
        private set

    override val value get() = mMetrics.value.offset
    override val maxValue get() = mMetrics.value.maxOffset
    override val viewportSize get() = mMetrics.value.viewport
    override val isScrolling get() = mScrolling.value

    /**
     * 将滑块选择的目标位置交给当前挂载的编辑器。
     * @param offset 目标像素偏移。
     */
    override suspend fun scrollTo(offset: Int) {
        view?.scrollVerticallyTo(offset)
    }

    /**
     * 绑定当前原生视图并发布其初始滚动范围。
     * @param editor 新挂载的原生视图。
     */
    fun attach(editor: StoryEditText) {
        view = editor
        update(editor)
    }

    /**
     * 释放当前视图，忽略先前视图迟到的释放回调。
     * @param editor 正在卸载的原生视图。
     */
    fun detach(editor: StoryEditText) {
        if (view !== editor) return
        view = null
        mMetrics.value = StoryScrollMetrics(0, 0, 0)
        mScrolling.value = false
    }

    /**
     * 同步当前视图报告的偏移和可滚动范围。
     * @param editor 触发滚动或布局变化的原生视图。
     */
    fun update(editor: StoryEditText) {
        if (view !== editor) return
        val next = editor.scrollMetrics()
        if (next.offset != mMetrics.value.offset) mScrolling.value = true
        mMetrics.value = next
    }

    /**
     * 只结束当前视图的滚动状态。
     * @param editor 已停止滚动的原生视图。
     */
    fun stop(editor: StoryEditText) {
        if (view === editor) mScrolling.value = false
    }
}

internal data class StoryScrollMetrics(val offset: Int, val maxOffset: Int, val viewport: Int)

/**
 * 连续章节的原文视图。
 *
 * - Android 按受影响的段落更新 DynamicLayout，文档变化通过原生 Editable 做局部替换。
 * - 输入、外部修订和未落库的 AI 文本分别跟踪版本，程序化更新不会写回手动编辑历史。
 * - 使用系统 Material 主题的原生控件，正文样式由编辑器统一设置。
 */
@SuppressLint("AppCompatCustomView")
internal class StoryEditText(
    context: Context,
    private val mChapterId: Long,
    private val mDraftAccess: StoryDraftAccess?,
    private val mNativeScroll: StoryNativeScroll,
    private val mOnUndo: () -> Unit,
    private val mOnRedo: () -> Unit,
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
    private val mStopScrolling = Runnable { mNativeScroll.stop(this) }
    private val mReportComposition = Runnable { reportComposition() }
    private val mRecoverRejectedEdit = Runnable { if (mResync) recoverRejectedEdit() }

    init {
        // 正文由 Room 恢复，自动填充回调单独隔离正文的读取和写入。
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setHorizontallyScrolling(false)
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        breakStrategy = SIMPLE_BREAK_STRATEGY
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE

        // 在外部修订还未送达视图时，输入法不能编辑旧版本。
        filters = arrayOf(
            InputFilter { _, _, _, destination, start, end ->
                if (mApplying) return@InputFilter null
                val acceptsInput = mEditable &&
                    mDraftAccess?.acceptsInput?.invoke(mChapterId, mVersion) != false
                if (acceptsInput) {
                    null
                } else {
                    destination.subSequence(start, end)
                }
            },
        )
        addTextChangedListener(createTextWatcher())
    }

    /**
     * 应用正文样式，仅在实际设置变化时刷新原生排版。
     * @param appearance 当前窗口字号、间距与配色。
     * @param placeholder 正文为空时的提示。
     */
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
        // 高亮跨度持有旧配色，主题变化时需要重新创建。
        applyHighlight(mHighlight, force = true)
    }

    /**
     * 同步锁定状态、外部修订、生成尾部和绝对偏移定位请求。
     * @param document 当前章节的正文版本与定位信息。
     * @param editable 当前是否允许输入。
     * @param viewport 重新挂载视图时使用的原文位置。
     * @return 原生视图是否已更新到目标版本。
     */
    fun sync(
        document: StoryEditorDocument,
        editable: Boolean,
        viewport: StoryNativeViewport?
    ): Boolean {
        if (mEditable != editable) {
            mEditable = editable
            isCursorVisible = editable
            if (!editable) finishComposition()
            // 持焦点的输入法需要重新获取连接，解除编辑锁时才能继续输入。
            if (hasFocus()) {
                context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
            }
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

    /** 优先应用可验证的外部补丁，缺少连续版本时再读取全文。 */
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
        val snapshot = if (mDraftAccess == null) {
            StoryDraftSnapshot(document.draftVersion, document.content)
        } else {
            mDraftAccess.read(mChapterId) ?: return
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

    /** 将尚未落库的流式片段同步到原稿之后，独立于手动编辑版本。 */
    private fun syncTail(tail: StoryStreamingTail?) {
        val old = mTail
        if (old == tail) return
        if (tail == null) {
            removeTail()
            return
        }
        val followEnd =
            old == null || scrollMetrics().let { it.maxOffset - it.offset <= height / 8 }
        // 正则改写时仅替换变化的后缀，避免短暂清空整段导致滚动跳动。
        val unchangedLength = when {
            old != null && tail.extendsTail(old) -> old.text.length
            old?.token === tail.token && old.start == tail.start ->
                old.text.commonPrefixWith(tail.text).length

            else -> {
                removeTail()
                0
            }
        }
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

    /** 将搜索命中或最近编辑范围映射为只影响绘制的原生跨度。 */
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

    /** 按搜索、生成和恢复视口的优先级处理当前定位。 */
    private fun updateLocation(
        document: StoryEditorDocument,
        mounting: Boolean,
        viewport: StoryNativeViewport?,
    ) {
        val search = document.searchRange
        val generated = document.generatedRange
        // 重挂载存在快照时保留用户实际浏览的位置，后续的新搜索仍可覆盖该位置。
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

    /**
     * 读取顶端文本偏移和选择，用于自适应布局替换与 Markdown 切换。
     *
     * @return 当前视口位置与选区快照。
     */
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

    /**
     * 等待 Android 布局完成后，以原文字符偏移定位。
     *
     * @param offset 目标字符在原文中的位置。
     * @param offsetInLine 目标行内需要恢复的偏移量。
     */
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

    /**
     * 读取共享滚动滑块所需的原生滚动信息。
     * @return 当前偏移、可滚动范围和视口高度，单位为像素。
     */
    fun scrollMetrics(): StoryScrollMetrics {
        val viewport = computeVerticalScrollExtent()
        return StoryScrollMetrics(
            offset = scrollY,
            maxOffset = (computeVerticalScrollRange() - viewport).coerceAtLeast(0),
            viewport = viewport,
        )
    }

    /**
     * 将视图滚动至有效范围内的绝对像素位置。
     * @param y 用户请求的纵向像素偏移。
     */
    fun scrollVerticallyTo(y: Int) {
        scrollTo(scrollX, y.coerceIn(0, scrollMetrics().maxOffset))
    }

    /** 结束输入法组合并报告最新版本，允许后续文档操作。 */
    fun finishComposition() {
        BaseInputConnection.removeComposingSpans(text)
        reportComposition()
    }

    /** 切离原文视图前先结束组合，再释放输入焦点。 */
    fun hideKeyboard() {
        finishComposition()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    /** 移除原生视图回调，解除仍属于本视图的滚动绑定。 */
    fun release() {
        removeCallbacks(mStopScrolling)
        removeCallbacks(mReportComposition)
        removeCallbacks(mRecoverRejectedEdit)
        mDraftAccess?.emitComposition?.invoke(
            StoryEditorInputIntent.ChangeComposition(
                chapterId = mChapterId,
                version = mVersion,
                isComposing = false,
            )
        )
        mNativeScroll.detach(this)
    }

    /**
     * 声明正文控件不接受系统自动填充。
     * @return 无自动填充类型。
     */
    override fun getAutofillType(): Int = AUTOFILL_TYPE_NONE

    /**
     * 禁止系统读取正文作为自动填充值。
     * @return 始终为空，正文由故事草稿管理。
     */
    override fun getAutofillValue(): AutofillValue? = null

    /**
     * 显式请求自动填充时也只提供节点标识，避免 TextView 收集整章正文。
     * @param structure 系统请求填充的视图结构。
     * @param flags 本次结构收集的标志。
     */
    override fun dispatchProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        structure.setAutofillId(autofillId)
        structure.setDataIsSensitive(true)
    }

    /**
     * 忽略可能仍由系统送达的填充结果，保护当前草稿。
     * @param value 系统建议填入的值。
     */
    override fun autofill(value: AutofillValue) = Unit

    /**
     * 在正文重新排版后同步原生滚动范围。
     * @param changed 视图边界是否发生变化。
     * @param left 相对父布局的左边界。
     * @param top 相对父布局的上边界。
     * @param right 相对父布局的右边界。
     * @param bottom 相对父布局的下边界。
     */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        mNativeScroll.update(this)
    }

    /**
     * 同步正文滚动位置，连续滚动时推迟空闲通知。
     * @param left 当前水平偏移量。
     * @param top 当前垂直偏移量。
     * @param oldLeft 上一次水平偏移量。
     * @param oldTop 上一次垂直偏移量。
     */
    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        mNativeScroll.update(this)
        removeCallbacks(mStopScrolling)
        postDelayed(mStopScrolling, SCROLL_IDLE_DELAY_MILLIS)
    }

    /**
     * 同步 IME 组合操作，覆盖文本未变化时也需要结束组合保存的场景。
     *
     * @param outAttrs 提供给输入法的编辑器信息。
     * @return 同步组合状态的输入连接，无法编辑时为空。
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!mEditable) return null
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        // Android 可能只改组合跨度，不会触发 TextWatcher。
        return object : InputConnectionWrapper(connection, false) {
            /**
             * 跟踪输入法尚未提交的组合文字。
             *
             * @param text 本次组合文本。
             * @param newCursorPosition 替换后的相对光标位置。
             * @return 底层编辑器是否接受组合更新。
             */
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean =
                super.setComposingText(text, newCursorPosition).also { reportComposition() }

            /**
             * 同步输入法选定的组合区间。
             *
             * @param start 组合区间起点。
             * @param end 组合区间的排他终点。
             * @return 底层编辑器是否接受该区间。
             */
            override fun setComposingRegion(start: Int, end: Int): Boolean =
                super.setComposingRegion(start, end).also { reportComposition() }

            /**
             * 结束组合并通知编辑器恢复正常保存。
             *
             * @return 底层编辑器是否结束组合。
             */
            override fun finishComposingText(): Boolean =
                super.finishComposingText().also { reportComposition() }

            /**
             * 在输入法提交文字后重新核对组合状态。
             *
             * @param text 输入法确认的文字。
             * @param newCursorPosition 提交后的相对光标位置。
             * @return 底层编辑器是否接受提交。
             */
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean =
                super.commitText(text, newCursorPosition).also { reportComposition() }

            /**
             * 批量输入结束时同步最终组合状态。
             *
             * @return 底层编辑器报告的批量编辑状态。
             */
            override fun endBatchEdit(): Boolean =
                super.endBatchEdit().also { reportComposition() }
        }
    }

    /**
     * 让物理键盘的撤销和重做沿用故事的版本历史。
     *
     * @param keyCode 快捷键键码。
     * @param event 含修饰键状态的键盘事件。
     * @return 当前操作是否已被处理。
     */
    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (mEditable && event.isCtrlPressed) {
            if (keyCode == KeyEvent.KEYCODE_Z) {
                if (event.isShiftPressed) mOnRedo() else mOnUndo()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_Y) {
                mOnRedo()
                return true
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    /**
     * 将系统文本编辑动作接到故事撤销记录与剪贴板保护。
     *
     * @param id 系统文本菜单项标识。
     * @return 该菜单操作是否已处理。
     */
    override fun onTextContextMenuItem(id: Int): Boolean {
        when (id) {
            android.R.id.undo -> {
                if (mEditable) mOnUndo()
                return true
            }

            android.R.id.redo -> {
                if (mEditable) mOnRedo()
                return true
            }

            android.R.id.cut, android.R.id.copy -> {
                // 剪切前先校验剪贴板大小，超限时保留正文。
                if (!context.canCopyClipboardText(abs(selectionEnd - selectionStart))) return true
                if (id == android.R.id.cut && !mEditable) return true
            }

            android.R.id.paste, android.R.id.pasteAsPlainText -> {
                // 原稿仅保存纯文本，沿用系统的纯文本粘贴入口。
                return !mEditable || super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
            }
        }
        return try {
            super.onTextContextMenuItem(id)
        } catch (error: Exception) {
            if (id != android.R.id.copy && id != android.R.id.cut) throw error
            context.handleClipboardSizeError(error)
            true
        }
    }

    private fun createTextWatcher(): TextWatcher = object : TextWatcher {
        /**
         * 在用户修改前记录被替换的原文，供撤销历史使用。
         *
         * @param s 变更前的编辑内容。
         * @param start 替换起点。
         * @param count 被替换的字符数。
         * @param after 即将插入的字符数。
         */
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (!mApplying) mRemovedText = s.subSequence(start, start + count).toString()
        }

        /**
         * 区分用户输入与程序回填，跟踪本次编辑范围。
         *
         * @param s 变更后的编辑内容。
         * @param start 替换起点。
         * @param before 原区间长度。
         * @param count 新插入的字符数。
         */
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            if (mApplying || mDraftAccess == null) return
            val insertedText = s.subSequence(start, start + count).toString()
            if (mRemovedText == insertedText) return
            // 只复制实际替换的旧文本和新文本；同步返回已接收的版本。
            val version = mDraftAccess.emitEdit(
                StoryEditorInputIntent.EditDraft(
                    chapterId = mChapterId,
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
                removeCallbacks(mRecoverRejectedEdit)
                post(mRecoverRejectedEdit)
            } else {
                mVersion = version
            }
        }

        /**
         * 在文本稳定后同步编辑与组合状态。
         *
         * @param s 编辑器最终内容。
         */
        override fun afterTextChanged(s: Editable) {
            if (mApplying) return
            mRemovedText = ""
            removeCallbacks(mReportComposition)
            post(mReportComposition)
        }
    }

    private fun recoverRejectedEdit() {
        val snapshot = mDraftAccess?.read?.invoke(mChapterId) ?: return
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
        mDraftAccess?.emitComposition?.invoke(
            StoryEditorInputIntent.ChangeComposition(
                chapterId = mChapterId,
                version = mVersion,
                isComposing = BaseInputConnection.getComposingSpanStart(text) >= 0,
            )
        )
    }
}

private const val UNBOUND_VERSION = -1L
private const val SCROLL_IDLE_DELAY_MILLIS = 120L

// 简单断行在旧版 TextView 中使用相同的常量值，编译后也不需要加载 LineBreaker。
@Suppress("InlinedApi")
private const val SIMPLE_BREAK_STRATEGY = LineBreaker.BREAK_STRATEGY_SIMPLE
