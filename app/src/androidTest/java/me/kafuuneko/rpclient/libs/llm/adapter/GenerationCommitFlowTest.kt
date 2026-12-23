package me.kafuuneko.rpclient.libs.llm.adapter

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.feature.chat.ChatActivity
import me.kafuuneko.rpclient.feature.chat.ChatViewModel
import me.kafuuneko.rpclient.feature.chat.model.ChatGenerationState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiIntent
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiState
import me.kafuuneko.rpclient.feature.groupchat.GroupChatActivity
import me.kafuuneko.rpclient.feature.groupchat.GroupChatViewModel
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiIntent
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiState
import me.kafuuneko.rpclient.feature.regexscript.RegexScriptActivity
import me.kafuuneko.rpclient.feature.regexscript.RegexScriptViewModel
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.feature.storyeditor.StoryEditorActivity
import me.kafuuneko.rpclient.feature.storyeditor.StoryEditorViewModel
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorDialogState
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorPageState
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiIntent
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiState
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryGenerationFailure
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryGenerationState
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.Fixture
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.await
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.withFixture
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** 经真实页面、模型适配器和 Room 校验回复提交边界与正则处理时机。 */
@RunWith(AndroidJUnit4::class)
class GenerationCommitFlowTest {
    private val mStories get() = GlobalContext.get().get<StoryRepository>()
    private val mRegex get() = GlobalContext.get().get<RegexScriptRepository>()
    private val mGroups get() = GlobalContext.get().get<GroupChatRepository>()

    /** 模型耗尽预算只返回推理时，单聊原消息和可供重试的目标必须保留。 */
    @Test
    fun reasoningOnlyKeepsLatestChatReply() = runBlocking {
        withFixture { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val id = chats.createSession(
                characterId = fixture.characters.first(),
                title = "Regenerate",
                userNote = "",
                lorebookEntryIds = emptyList(),
            )
            try {
                // 先保存一个有效轮次，使操作实际进入原位重生成。
                chats.createMessage(id, ChatMessage.Source.User, "First")
                val messageId = chats.createMessage(id, ChatMessage.Source.Char, "Initial reply")
                val original = requireNotNull(chats.getMessageById(messageId))
                fixture.server.chatCompletionResponse = REASONING_ONLY
                val intent = Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<ChatActivity>(intent).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    fun state() = (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState
                    await("chat ready") { state() != null }
                    vm.emit(ChatUiIntent.RegenerateLast)

                    // 等请求确实到达模型再观察终态，排除初始空闲状态。
                    await("chat response") {
                        fixture.server.requests.isNotEmpty() && state()?.generationState.let {
                            it == ChatGenerationState.Idle || it is ChatGenerationState.Failed
                        }
                    }
                    assertEquals(original, chats.getLatestMessageBySessionId(id))
                    assertTrue(state()?.generationState is ChatGenerationState.Failed)
                }
            } finally {
                chats.deleteSession(id)
            }
        }
    }

    /** 旧气泡重生成失败时，原回复和其后的追问必须一起保留。 */
    @Test
    fun reasoningOnlyDoesNotTruncateGroupHistory() = runBlocking {
        withFixture { fixture ->
            val id = fixture.createGroup()
            try {
                // 目标位于历史中间，能同时检测原位覆盖与错误截断。
                mGroups.createMessage(id, GroupChatMessage.Source.User, "First", null, "User")
                val target = mGroups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.Character,
                    content = "Initial reply",
                    speakerCharacterId = fixture.characters.first(),
                    speakerNameSnapshot = "Alice",
                )
                mGroups.createMessage(id, GroupChatMessage.Source.User, "Follow-up", null, "User")
                val before = requireNotNull(mGroups.getGroupChatData(id)).messages
                fixture.server.chatCompletionResponse = REASONING_ONLY
                val intent = Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<GroupChatActivity>(intent).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    fun state() =
                        (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState
                    await("group ready") { state() != null }
                    vm.emit(GroupChatUiIntent.RegenerateMessage(target))

                    // 回读完整消息，避免只比对文字时漏掉消息主键变化。
                    await("group response") {
                        fixture.server.requests.isNotEmpty() && state()?.generationState.let {
                            it == GroupChatGenerationState.Idle || it is GroupChatGenerationState.Failed
                        }
                    }
                    assertEquals(before, requireNotNull(mGroups.getGroupChatData(id)).messages)
                    assertTrue(state()?.generationState is GroupChatGenerationState.Failed)
                }
            } finally {
                mGroups.deleteSession(id)
            }
        }
    }

    /** 续写改变故事时间戳后，正则页返回的新版本应可用于保存摘要。 */
    @Test
    fun summaryAfterContinuationAndRegexSettingsUsesCurrentRevision() = runBlocking {
        withFixture { fixture ->
            val id = mStories.createStory(title = "Summary")
            try {
                fixture.server.chatCompletionResponse = STORY_REPLY
                fixture.openStory(id).use { scenario ->
                    val vm = scenario.readyEditor()
                    fun state() = vm.uiStateFlow.value as StoryEditorUiState.Normal
                    // 先让编辑器与数据库一起完成续写，再从真实子页面修改正则开关。
                    vm.emit(StoryEditorUiIntent.ContinueStory)
                    await("continuation committed") { state().canUndoEdit }
                    vm.emit(StoryEditorUiIntent.OpenStorySettings)
                    await("story settings") { state().pageState is StoryEditorPageState.Settings }
                    vm.emit(StoryEditorUiIntent.OpenRegexGroups)
                    enableStoryRegex()
                    await("story resumed") {
                        scenario.state == Lifecycle.State.RESUMED && mStories.getStory(id)?.regexEnabled == true
                    }

                    // 摘要确认必须使用返回后的版本，且可从数据库读回预览内容。
                    vm.emit(StoryEditorUiIntent.SummarizeStory)
                    await("summary preview") { state().dialogState is StoryEditorDialogState.StorySummaryPreview }
                    val preview = state().dialogState as StoryEditorDialogState.StorySummaryPreview
                    vm.emit(StoryEditorUiIntent.ConfirmStorySummary)
                    await("summary confirmed") { state().dialogState == StoryEditorDialogState.None }
                    assertEquals("Tom smiled.", preview.content)
                    assertEquals(preview.content, mStories.getStory(id)?.summary)
                }
            } finally {
                mStories.deleteStory(id)
            }
        }
    }

    /** 章节版本冲突后再次插入，恢复文本只能包含一次非幂等 Source 替换。 */
    @Test
    fun retryingConflictedStoryInsertionKeepsOriginalRegexInput() = runBlocking {
        withFixture { fixture ->
            val id = mStories.createStory(title = "Conflict")
            val group = mRegex.create("Suffix", listOf(suffixScript(RegexPlacement.AiResponse)))
            try {
                // 在模型已收到请求、尚未返回正文时提交另一份草稿，确定性触发乐观锁冲突。
                val settings = mRegex.settings(RegexDestination(RegexOwnerType.Story, id))
                mRegex.save(original = settings, ids = listOf(group), enabled = true)
                fixture.openStory(id).use { scenario ->
                    val vm = scenario.readyEditor()
                    val chapter = requireNotNull(mStories.getStoryEditorData(id)).currentChapter
                    fixture.server.answerChatCompletion = {
                        runBlocking {
                            mStories.updateChapterDraft(
                                storyId = id, chapterId = chapter.id,
                                expectedChapterRevision = chapter.contentRevision,
                                content = "Edited.", continuationGuidance = "",
                            )
                        }
                        STORY_REPLY
                    }
                    vm.emit(StoryEditorUiIntent.ContinueStory)
                    val first = withTimeout(30_000) {
                        vm.uiStateFlow.filterIsInstance<StoryEditorUiState.Normal>()
                            .map { it.generationState }
                            .filterIsInstance<StoryGenerationState.Failed>().first()
                    }
                    assertEquals(StoryGenerationFailure.Conflict, first.reason)
                    assertEquals("Tom Jr. smiled.", first.recoverablePartial.trim())

                    // 等待本轮产生的新失败快照，不能把重试前的旧值当成重试结果。
                    val retried = withTimeout(30_000) {
                        vm.uiStateFlow.onSubscription { vm.emit(StoryEditorUiIntent.InsertRecoverablePartial) }
                            .filterIsInstance<StoryEditorUiState.Normal>()
                            .map { it.generationState }
                            .filterIsInstance<StoryGenerationState.Failed>()
                            .first { it !== first }
                    }
                    assertEquals(StoryGenerationFailure.Conflict, retried.reason)
                    assertEquals(first.recoverablePartial, retried.recoverablePartial)
                    assertEquals("Edited.", mStories.getChapter(id, chapter.id)?.content)
                }
            } finally {
                mStories.deleteStory(id)
                mRegex.delete(mRegex.catalog().first { it.id == group })
            }
        }
    }

    /** 群聊用户 Source 测试必须与实际发送使用同一条公共链。 */
    @Test
    fun groupDebuggerDoesNotApplyPrivateSourceToUserInput() = runBlocking {
        withFixture { fixture ->
            val id = fixture.createGroup()
            val speaker = fixture.characters.first()
            val group = mRegex.create("Private", listOf(suffixScript(RegexPlacement.UserInput)))
            try {
                // 仅将规则授权给一名角色，不手动加入群聊。
                val binding = mRegex.settings(RegexDestination(RegexOwnerType.Character, speaker))
                mRegex.save(original = binding, ids = listOf(group), enabled = true)
                val intent = Intent(fixture.context, RegexScriptActivity::class.java)
                    .putExtras(RegexScriptActivity.extras(RegexOwnerType.Group, id))
                ActivityScenario.launch<RegexScriptActivity>(intent).use { scenario ->
                    lateinit var vm: RegexScriptViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[RegexScriptViewModel::class.java]
                    }
                    fun state() = vm.uiStateFlow.value as? RegexScriptUiState.Normal
                    await("group regex settings") { state()?.settings != null }
                    vm.emit(RegexScriptUiIntent.OpenDebugger)
                    await("default speaker") { state()?.debugger?.options?.speaker == speaker }

                    // 保留默认角色切换到用户输入，比较调试器与实际发送处理器的结果。
                    val input = "Tom smiled."
                    vm.emit(RegexScriptUiIntent.ChangeDebuggerInput(input))
                    vm.emit(RegexScriptUiIntent.SelectDebuggerPlacement(RegexPlacement.UserInput))
                    vm.emit(RegexScriptUiIntent.SelectDebuggerMode(RegexExecutionMode.Source))
                    vm.emit(RegexScriptUiIntent.RunDebugger)
                    await("debugger result") { state()?.debugger?.result != null }
                    val processor = GlobalContext.get().get<RegexMessageProcessor>()
                    val live = processor.applyUserInput(
                        input = input, scripts = mRegex.group(id, null), macros = emptyMap(),
                    )
                    assertEquals(input, live)
                    assertEquals(live, state()?.debugger?.result?.finalText)
                }
            } finally {
                mGroups.deleteSession(id)
                mRegex.delete(mRegex.catalog().first { it.id == group })
            }
        }
    }

    /** 打开已创建的故事，确保续写与测试中的并发编辑都以相同的非空章节为起点。 */
    private suspend fun Fixture.openStory(id: Long): ActivityScenario<StoryEditorActivity> {
        val chapter = requireNotNull(mStories.getStoryEditorData(id)).currentChapter
        checkNotNull(
            mStories.updateChapterDraft(
                storyId = id,
                chapterId = chapter.id,
                expectedChapterRevision = chapter.contentRevision,
                content = "Start.",
                continuationGuidance = "",
            )
        )
        return ActivityScenario.launch(
            Intent(
                context,
                StoryEditorActivity::class.java
            ).putExtra(StoryEditorActivity.EXTRA_STORY_ID, id)
        )
    }

    /** 等待故事初始化及模型选择完成后再发出续写意图。 */
    private suspend fun ActivityScenario<StoryEditorActivity>.readyEditor(): StoryEditorViewModel {
        lateinit var vm: StoryEditorViewModel
        onActivity { vm = ViewModelProvider(it)[StoryEditorViewModel::class.java] }
        await("story ready") { (vm.uiStateFlow.value as? StoryEditorUiState.Normal)?.hasAvailableProvider == true }
        return vm
    }

    /** 从前台正则页面保存开关，保留真实的父页面恢复顺序。 */
    private suspend fun enableStoryRegex() {
        var vm: RegexScriptViewModel? = null
        await("regex settings") {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<RegexScriptActivity>()
                    .singleOrNull()
                if (activity != null) vm =
                    ViewModelProvider(activity)[RegexScriptViewModel::class.java]
            }
            vm?.uiStateFlow?.value is RegexScriptUiState.Normal
        }
        val editor = requireNotNull(vm)
        editor.emit(RegexScriptUiIntent.SetEnabled(true))
        editor.emit(RegexScriptUiIntent.SaveSelection)
    }

    private suspend fun Fixture.createGroup() = mGroups.createSession(
        title = "Group", characterIds = characters,
        activationStrategy = GroupChatSession.ActivationStrategy.Manual, allowSelfResponses = false,
    )

    private fun suffixScript(placement: RegexPlacement) = RegexScript(
        id = "suffix", scriptName = "Suffix", findRegex = "/Tom/g",
        replaceString = "Tom Jr.", placement = listOf(placement.value),
    )

    private companion object {
        const val REASONING_ONLY =
            """{"choices":[{"message":{"content":"","reasoning_content":"Still thinking"},"finish_reason":"length"}]}"""
        const val STORY_REPLY =
            """{"choices":[{"message":{"content":"Tom smiled."},"finish_reason":"stop"}]}"""
    }
}
