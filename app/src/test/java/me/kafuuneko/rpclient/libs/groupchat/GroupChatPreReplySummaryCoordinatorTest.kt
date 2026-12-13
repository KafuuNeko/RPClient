package me.kafuuneko.rpclient.libs.groupchat

import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.prompt.TestPromptPreferences
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证群聊批次回复前摘要按各成员实际历史预算校验后再落库。 */
class GroupChatPreReplySummaryCoordinatorTest {

    /** 首位成员写入长回复后导致候选摘要超出下一位成员预算时，应丢弃候选并不落库。 */
    @Test
    fun dropsPendingSummaryWhenEarlierSpeakerReplyPushesNextSpeakerOverBudget() = runBlocking {
        val builder = GroupChatPromptBuilder(TestPromptPreferences())
        val speakerA = character(id = 1L, name = "Alpha")
        val speakerB = character(id = 2L, name = "Beta")
        val members = listOf(member(speakerA, 0), member(speakerB, 1))
        val session = session()
        val providerA = provider(id = 1L, contextTokens = 16_384, maxTokens = 1_024)
        val providerB = provider(id = 2L, contextTokens = 4_096, maxTokens = 1_024)
        val earlier = userMessage(id = 1L, content = "Earlier history. ".repeat(40))
        val trigger = userMessage(id = 2L, content = "User question for both speakers.")
        val candidateSummary =
            "CANDIDATE_SUMMARY " + "summary detail token sequence ".repeat(320)
        val longReplyA =
            "ALPHA_LONG_REPLY " + "detailed narrative reply words ".repeat(450)

        // 先证明 A 发言前用旧历史预检 B 时候选摘要原本可以通过（复现预检失效场景）。
        val preCheckB = builder.buildWithMetadata(
            context = GroupChatPromptContext(
                session = session,
                members = members,
                speaker = speakerB,
                messages = listOf(trigger),
                protectedUserMessageId = trigger.id,
                totalMessageCount = 2,
                summary = candidateSummary,
                provider = providerB,
            ),
        )
        assertTrue(preCheckB.inspection.finalTokenCount <= preCheckB.inspection.promptBudget)

        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        var generateCount = 0
        var commitCount = 0

        // 首位成员 A 触发并生成候选摘要；此时并非末位，仅暂存不提交。
        val historyA = GroupChatPromptContext(
            session = session,
            members = members,
            speaker = speakerA,
            messages = listOf(earlier, trigger),
            protectedUserMessageId = trigger.id,
            totalMessageCount = 2,
            provider = providerA,
        )
        val resolvedA = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { true },
            generate = {
                generateCount++
                candidateSummary
            },
            build = { summary ->
                val context = if (summary == null) historyA
                else historyA.copy(messages = listOf(trigger), summary = summary)
                builder.buildWithMetadata(context)
            },
            commit = {
                commitCount++
                true
            },
        )
        assertTrue(resolvedA.request.messages.any { msg -> "CANDIDATE_SUMMARY" in msg.content })
        assertEquals(0, commitCount)

        // A 写入长回复后成为 B 的必保末条历史；B 按实际历史重建会触发预算超限并回退至原请求。
        val replyAMessage = GroupChatMessage(
            id = 3L,
            sessionId = session.id,
            createTime = 3L,
            source = GroupChatMessage.Source.Character,
            content = longReplyA,
            speakerCharacterId = speakerA.id,
            speakerNameSnapshot = speakerA.name,
        )
        val historyB = historyA.copy(
            speaker = speakerB,
            messages = listOf(earlier, trigger, replyAMessage),
            totalMessageCount = 3,
            provider = providerB,
        )
        val resolvedB = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = true,
            hasCandidates = { true },
            generate = {
                generateCount++
                candidateSummary
            },
            build = { summary ->
                val context = if (summary == null) historyB
                else historyB.copy(messages = listOf(trigger, replyAMessage), summary = summary)
                builder.buildWithMetadata(context)
            },
            commit = {
                commitCount++
                true
            },
        )

        assertEquals(1, generateCount)
        assertEquals(0, commitCount)
        assertFalse(resolvedB.request.messages.any { msg -> "CANDIDATE_SUMMARY" in msg.content })
        assertTrue(resolvedB.request.messages.any { msg -> "ALPHA_LONG_REPLY" in msg.content })
        assertTrue(resolvedB.inspection.finalTokenCount <= resolvedB.inspection.promptBudget)
    }

    /** 旧摘要超出末位成员的预算时，仍可先验证并提交能够容纳的候选摘要。 */
    @Test
    fun commitsCompactCandidateWhenPersistedSummaryWouldBlockLastSpeaker() = runBlocking {
        val builder = GroupChatPromptBuilder(TestPromptPreferences())
        val speakerA = character(id = 1L, name = "Alpha")
        val speakerB = character(id = 2L, name = "Beta")
        val members = listOf(member(speakerA, 0), member(speakerB, 1))
        val session = session()
        val providerA = provider(id = 1L, contextTokens = 16_384, maxTokens = 1_024)
        val providerB = provider(id = 2L, contextTokens = 4_096, maxTokens = 1_024)
        val earlier = userMessage(id = 1L, content = "Earlier history. ".repeat(40))
        val trigger = userMessage(id = 2L, content = "User question for both speakers.")
        val persistedSummary =
            "PERSISTED_SUMMARY " + "summary detail token sequence ".repeat(320)
        val candidateSummary = "COMPACT_GROUP_SUMMARY"
        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        val committed = mutableListOf<String>()

        val historyA = GroupChatPromptContext(
            session = session,
            members = members,
            speaker = speakerA,
            messages = listOf(earlier, trigger),
            protectedUserMessageId = trigger.id,
            totalMessageCount = 2,
            summary = persistedSummary,
            provider = providerA,
        )
        // 首位成员可以用新摘要生成回复，但此时仍不能写入摘要。
        coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { true },
            generate = { candidateSummary },
            build = { summary ->
                val context = if (summary == null) historyA
                else historyA.copy(messages = listOf(trigger), summary = summary)
                builder.buildWithMetadata(context)
            },
            commit = { summary ->
                committed += summary
                true
            },
        )
        assertTrue(committed.isEmpty())

        val replyA = GroupChatMessage(
            id = 3L,
            sessionId = session.id,
            createTime = 3L,
            source = GroupChatMessage.Source.Character,
            content = "ALPHA_LONG_REPLY " + "detailed narrative reply words ".repeat(450),
            speakerCharacterId = speakerA.id,
            speakerNameSnapshot = speakerA.name,
        )
        val historyB = historyA.copy(
            speaker = speakerB,
            messages = listOf(earlier, trigger, replyA),
            totalMessageCount = 3,
            provider = providerB,
        )
        // 真实构建器验证旧摘要会超预算，协调器必须直接试算候选并保留前序回复。
        assertThrows(PromptBudgetExceededException::class.java) {
            builder.buildWithMetadata(historyB)
        }
        val resolvedB = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { error("Should not check the trigger again") },
            isLastSpeaker = true,
            hasCandidates = { true },
            generate = { error("Should reuse pending candidate") },
            build = { summary ->
                val candidate = requireNotNull(summary) { "Should not build the original request" }
                builder.buildWithMetadata(
                    context = historyB.copy(
                        messages = listOf(trigger, replyA),
                        summary = candidate
                    ),
                )
            },
            commit = { summary ->
                committed += summary
                true
            },
        )

        assertEquals(listOf(candidateSummary), committed)
        assertTrue(resolvedB.request.messages.any { msg -> candidateSummary in msg.content })
        assertTrue(resolvedB.request.messages.any { msg -> "ALPHA_LONG_REPLY" in msg.content })
        assertTrue(resolvedB.inspection.finalTokenCount <= resolvedB.inspection.promptBudget)
    }

    /** 三人批次中中间成员或提交阶段失败时，均回退原请求且后续成员不重复发起摘要。 */
    @Test
    fun midBatchBudgetFailureAndCommitConflictFallBackWithoutRetrying() = runBlocking {
        val overflowCoordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        var generateCalls = 0
        var commitCalls = 0

        val first = overflowCoordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { true },
            generate = {
                generateCalls++
                "candidate-1"
            },
            build = { summary -> if (summary == null) "orig-A" else "rebuilt-A" },
            commit = {
                commitCalls++
                true
            },
        )
        assertEquals("rebuilt-A", first)
        assertEquals(0, commitCalls)

        val second = overflowCoordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { true },
            generate = {
                generateCalls++
                "candidate-2"
            },
            build = { summary ->
                if (summary != null) {
                    throw PromptBudgetExceededException(
                        requiredTokens = 3_400,
                        promptBudget = 3_072
                    )
                }
                "orig-B"
            },
            commit = {
                commitCalls++
                true
            },
        )
        assertEquals("orig-B", second)

        val third = overflowCoordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = true,
            hasCandidates = { true },
            generate = {
                generateCalls++
                "candidate-3"
            },
            build = { summary -> if (summary == null) "orig-C" else "rebuilt-C" },
            commit = {
                commitCalls++
                true
            },
        )
        assertEquals("orig-C", third)
        assertEquals(1, generateCalls)
        assertEquals(0, commitCalls)

        // 暂存候选在末位成员提交冲突时，应从此时的已保存摘要构建回退请求。
        val conflictCoordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        conflictCoordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { true },
            generate = { "candidate-conflict" },
            build = { summary -> if (summary == null) "orig-first" else "rebuilt-first" },
            commit = { error("Should wait for the last speaker") },
        )
        var persistedSummary = "previous-summary"
        val fallback = conflictCoordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { error("Should not check the trigger again") },
            isLastSpeaker = true,
            hasCandidates = { error("Should reuse pending candidate") },
            generate = { error("Should reuse pending candidate") },
            build = { summary -> summary ?: persistedSummary },
            commit = {
                persistedSummary = "updated-summary"
                false
            },
        )
        assertEquals("updated-summary", fallback)
    }

    /** 无固定触发消息时，前序成员发言后出现新候选应允许后续成员触发并提交摘要。 */
    @Test
    fun unboundedBatchRechecksCandidatesAfterEarlierSpeakerAddsHistory() = runBlocking {
        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = false)
        var hasHistory = false
        val committed = mutableListOf<String>()

        val first = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = false,
            hasCandidates = { hasHistory },
            generate = { error("No candidates yet") },
            build = { summary -> if (summary == null) "orig-A" else "rebuilt-A" },
            commit = { true },
        )
        assertEquals("orig-A", first)

        // 模拟 A 发言落库后出现可摘要历史。
        hasHistory = true
        val second = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = true,
            hasCandidates = { hasHistory },
            generate = { "new-candidate" },
            build = { summary -> if (summary == null) "orig-B" else "rebuilt-B" },
            commit = { candidate ->
                committed += candidate
                true
            },
        )
        assertEquals("rebuilt-B", second)
        assertEquals(listOf("new-candidate"), committed)
    }

    private fun session(): GroupChatSession = GroupChatSession(
        id = 1L,
        title = "Audit Group",
        createTime = 1L,
        latestTime = 1L,
        userName = "User",
        userDescription = "",
    )

    private fun character(id: Long, name: String): Character = Character(
        id = id,
        name = name,
        avatar = "",
        characterTags = "[]",
        description = "$name character description",
        personality = "",
        scenario = "",
        firstMessages = "",
        examplesOfDialogue = "",
        postHistoryInstructions = "",
    )

    private fun member(character: Character, sortOrder: Int): GroupChatMemberData =
        GroupChatMemberData(
            relation = GroupChatMember(
                sessionId = 1L,
                characterId = character.id,
                sortOrder = sortOrder,
            ),
            character = character,
        )

    private fun userMessage(id: Long, content: String): GroupChatMessage = GroupChatMessage(
        id = id,
        sessionId = 1L,
        createTime = id,
        source = GroupChatMessage.Source.User,
        content = content,
        speakerCharacterId = null,
        speakerNameSnapshot = "User",
    )

    private fun provider(id: Long, contextTokens: Int, maxTokens: Int): LLMProvider = LLMProvider(
        id = id,
        name = "Provider $id",
        providerType = LLMProviderType.Custom,
        protocol = LLMProviderProtocol.OpenAICompatible,
        baseUrl = "https://models.example/v1",
        model = "fixture",
        contextTokens = contextTokens,
        maxTokens = maxTokens,
    )
}
