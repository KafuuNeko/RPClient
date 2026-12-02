package me.kafuuneko.rpclient.feature.storyeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.flowWithLifecycle
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiIntent
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiState
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorViewEvent
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryEditorLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.search.SearchNavigation

/** 分卷/章节编辑器宿主，负责页面生命周期与剪贴板系统能力。 */
class StoryEditorActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<StoryEditorViewModel>()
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

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()
        val background by mBackgroundFlow.collectAsState(initial = null)
        val document by mViewModel.documentFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is StoryEditorUiState.Finished) finish()
        }

        StoryEditorLayout(
            uiState = uiState,
            background = background,
            document = document,
            emit = { mViewModel.emit(this) },
        )
    }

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

    override fun onResume() {
        super.onResume()
        mViewModel.emit(StoryEditorUiIntent.Resume)
    }

    override fun onStop() {
        mViewModel.emit(StoryEditorUiIntent.FlushDraft)
        super.onStop()
    }

    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            is StoryEditorViewEvent.CopyDraft -> {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        getString(R.string.story_draft_clip_label),
                        viewEvent.content
                    ),
                )
            }

            is StoryEditorViewEvent.CopyGeneratedText -> {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        getString(R.string.story_generated_text_clip_label),
                        viewEvent.content,
                    ),
                )
            }

            is StoryEditorViewEvent.CopyPromptText -> {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        getString(R.string.prompt_inspector_title),
                        viewEvent.content,
                    ),
                )
            }

            is StoryEditorViewEvent.CopyCodeBlock -> {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        getString(R.string.story_draft_clip_label),
                        viewEvent.content,
                    ),
                )
                Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }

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

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    companion object {
        /** 启动故事编辑器 Activity 时传入的故事 ID 键名。 */
        const val EXTRA_STORY_ID = "extra_story_id"
    }
}
