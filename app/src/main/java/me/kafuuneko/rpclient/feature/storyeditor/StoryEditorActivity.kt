package me.kafuuneko.rpclient.feature.storyeditor

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.flowWithLifecycle
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiIntent
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiState
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorViewEvent
import me.kafuuneko.rpclient.feature.storyeditor.ui.LocalStoryDraftAccess
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryDraftAccess
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryEditorLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.search.SearchNavigation
import me.kafuuneko.rpclient.libs.utils.copyTextToClipboard
import me.kafuuneko.rpclient.ui.permission.launchLocalNetworkAccessRequest
import me.kafuuneko.rpclient.ui.permission.shouldShowLocalNetworkPermissionRationale
import me.kafuuneko.rpclient.ui.widgets.MarkdownUriHandler
import me.kafuuneko.rpclient.utils.safeOpenExternalUrl

/** 分卷/章节编辑器宿主，负责页面生命周期与剪贴板系统能力。 */
class StoryEditorActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<StoryEditorViewModel>()
    private val mMarkdownUriHandler = MarkdownUriHandler { url ->
        mViewModel.emit(StoryEditorUiIntent.OpenMarkdownLink(url))
    }
    private val mDraftAccess by lazy {
        StoryDraftAccess(
            read = mViewModel::readDraft,
            acceptsInput = mViewModel::acceptsEditorInput,
            emitEdit = mViewModel::emitEditorInput,
            emitComposition = mViewModel::emitEditorInput,
        )
    }
    private val mBackgroundFlow by lazy { mViewModel.backgroundFlow.flowWithLifecycle(lifecycle) }

    private val mTextImporter = registerForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { uri -> mViewModel.emit(StoryEditorUiIntent.ImportTextResult(uri)) } }

    private val mStoryImporter = registerForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { uri -> mViewModel.emit(StoryEditorUiIntent.ImportStoryResult(uri)) } }

    private val mTextExporter = registerForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> uri?.let { uri -> mViewModel.emit(StoryEditorUiIntent.ExportTextResult(uri)) } }

    private val mMarkdownExporter = registerForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri -> uri?.let { uri -> mViewModel.emit(StoryEditorUiIntent.ExportTextResult(uri)) } }

    private val mStoryExporter = registerForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let { uri -> mViewModel.emit(StoryEditorUiIntent.ExportStoryResult(uri)) } }

    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            publishLocalNetworkPermission()
        }

    /** 将编辑器的一次性系统操作交给宿主处理。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 组合编辑页及其原生输入通道，并在完成编辑后结束页面。 */
    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()
        val background by mBackgroundFlow.collectAsState(initial = null)
        val document by mViewModel.documentFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is StoryEditorUiState.Finished) finish()
        }

        // 原生输入回调需要同步拿到已接收版本，普通页面操作仍可排队。
        CompositionLocalProvider(
            LocalStoryDraftAccess provides mDraftAccess,
            LocalUriHandler provides mMarkdownUriHandler,
        ) {
            StoryEditorLayout(
                uiState = uiState,
                background = background,
                document = document,
                emit = { mViewModel.emit(this) },
            )
        }
    }

    /** 从导航参数恢复打开故事或定位搜索结果的意图。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storyId = intent.getLongExtra(EXTRA_STORY_ID, 0L)
        mViewModel.emit(
            uiIntent = StoryEditorUiIntent.Init(
                storyId = storyId,
                searchChapterId = intent.getLongExtra(SearchNavigation.EXTRA_SOURCE_ID, 0)
                    .takeIf { it > 0 },
                searchQuery = intent.getStringExtra(SearchNavigation.EXTRA_QUERY).orEmpty(),
            ),
        )
    }

    /** 恢复时刷新编辑器可用的模型、局域网权限及预览设置。 */
    override fun onResume() {
        super.onResume()
        publishLocalNetworkPermission()
        mViewModel.emit(StoryEditorUiIntent.Resume)
    }

    /** 在授权弹窗结束或从设置返回时读取系统的权限说明标记。 */
    private fun publishLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        mViewModel.emit(
            StoryEditorUiIntent.LocalNetworkPermissionChanged(
                showRationale = shouldShowLocalNetworkPermissionRationale(),
            ),
        )
    }

    /** 页面退到后台前启动草稿保存，覆盖尚在防抖窗口内的编辑。 */
    override fun onStop() {
        mViewModel.flushEditorDraft()
        super.onStop()
    }

    /**
     * 执行故事编辑器的剪贴板、文档选择与页面跳转操作。
     * @param viewEvent ViewModel 提交的单次宿主操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 复制统一使用宿主剪贴板保护，导入导出则按文档格式选择系统合约。
        when (viewEvent) {
            is StoryEditorViewEvent.OpenExternalUrl -> safeOpenExternalUrl(viewEvent.url)
            is StoryEditorViewEvent.CopyDraft ->
                copyTextToClipboard(viewEvent.content, R.string.story_draft_clip_label)

            is StoryEditorViewEvent.CopyGeneratedText ->
                copyTextToClipboard(viewEvent.content, R.string.story_generated_text_clip_label)

            is StoryEditorViewEvent.CopyPromptText ->
                copyTextToClipboard(viewEvent.content, R.string.prompt_inspector_title)

            is StoryEditorViewEvent.CopyCodeBlock ->
                copyTextToClipboard(viewEvent.content, R.string.story_draft_clip_label)

            StoryEditorViewEvent.OpenTextImporter -> mTextImporter.launch(
                input = arrayOf("text/plain", "text/markdown", "text/x-markdown"),
            )

            StoryEditorViewEvent.OpenStoryImporter -> mStoryImporter.launch(
                input = arrayOf("application/json", "text/json"),
            )

            is StoryEditorViewEvent.OpenTextExporter -> {
                if (viewEvent.markdown) {
                    mMarkdownExporter.launch(viewEvent.fileName)
                } else {
                    mTextExporter.launch(viewEvent.fileName)
                }
            }

            is StoryEditorViewEvent.OpenStoryExporter -> mStoryExporter.launch(viewEvent.fileName)
            is StoryEditorViewEvent.OpenStory -> {
                startActivity(
                    Intent(this, StoryEditorActivity::class.java).apply {
                        putExtra(EXTRA_STORY_ID, viewEvent.storyId)
                    },
                )
                finish()
            }

            is StoryEditorViewEvent.RequestLocalNetworkAccess -> launchLocalNetworkAccessRequest(
                openSettings = viewEvent.openSettings,
                launcher = mLocalNetworkPermission,
            )

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    companion object {
        /** 启动故事编辑器 Activity 时传入的故事 ID 键名。 */
        const val EXTRA_STORY_ID = "extra_story_id"
    }
}
