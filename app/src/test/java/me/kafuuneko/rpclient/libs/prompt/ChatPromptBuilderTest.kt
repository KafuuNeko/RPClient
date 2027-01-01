package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.agent.runtime.AgentMemoryBlock
import me.kafuuneko.rpclient.libs.agent.runtime.withAgentContext
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.prompt.macro.PromptMacroResolver
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.model.PromptBuildContext
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptImagePreparation
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.PromptTokenizerStrategy
import me.kafuuneko.rpclient.libs.prompt.preset.PromptPreferences
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookActivator
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookMatch
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.vector.VectorRecall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证单聊模板展开、来源追踪、预算裁剪与最终请求的一致性。 */
class ChatPromptBuilderTest {
    /** 同一请求重新计量时保留互斥组赢家，下一次发言必须独立扫描。 */
    @Test
    fun captionRebuildKeepsWorldBookChoicesWithinOneRequest() {
        val choices = listOf("RED_GATE", "BLUE_GATE").mapIndexed { index, text ->
            lorebookEntry(index.toLong() + 1, 100, 0, text, LorebookEntry.POSITION_BEFORE)
                .copy(group = "gate")
        }
        val base = context(
            entries = choices,
            messages = listOf(chatMessage(10, ChatMessage.Source.User, "Look")),
        )
        val build = mBuilder.prepareImageBuild(base)
        fun images(caption: String) = PromptImagePreparation(
            references = emptyMap(),
            unavailable = emptyMap(),
            captions = mapOf(
                10L to ImageCaptionLayout(
                    ImageCaptionTemplates(emptyMap()), 10, listOf(CaptionSlot(null, caption))
                )
            ),
        )

        val first = build(images("…"))
        val repeated = build(images("Sunset"))
        // 即使随机抽到了同一条目，也能通过扫描记录区分是否重新激活。
        assertTrue(first.inspection.worldBookMatches === repeated.inspection.worldBookMatches)
        val content = repeated.request.messages.joinToString { it.content }
        assertTrue(("RED_GATE" in content) xor ("BLUE_GATE" in content))
        assertTrue("Sunset" in content)
        assertEquals(
            first.request.messages.joinToString { it.content }.replace("…", "Sunset"),
            content
        )
        val next =
            mBuilder.prepareImageBuild(base.copy(candidateLorebookEntries = emptyList()))(images("Sunset"))
        assertFalse(next.request.messages.any { "RED_GATE" in it.content || "BLUE_GATE" in it.content })
    }

    @Test
    fun classicSummaryKeepsRecentContextMemoryAndSummaryTaskWithinBudget() {
        val preferences = TestPromptPreferences(
            mainPrompt = "MAIN_CONTEXT",
            summaryInjectionPosition = -1,
            includeThinkInContext = true,
        )
        val old = chatMessage(1, ChatMessage.Source.User, "OLD_EVENT ".repeat(400))
        val recent =
            chatMessage(2, ChatMessage.Source.Char, "<think>PRIVATE_REASONING</think>LATEST_EVENT")
        val input = context(
            character = context().character.copy(description = "CHARACTER_BACKGROUND"),
            messages = listOf(old, recent),
            summary = "<think>PRIVATE_MEMORY</think>KNOWN_MEMORY",
        ).copy(summaryInstruction = "SUMMARIZE_CURRENT_CONTEXT")
        // 预算以只保留近期消息的真实请求为基准，要求裁掉旧历史并保留已有记忆。
        val minimum = mBuilder.buildWithMetadata(input.copy(messages = listOf(recent)), preferences)
            .inspection.finalTokenCount
        val result = mBuilder.buildWithMetadata(
            input.copy(maxContextTokens = minimum + input.maxResponseTokens + 32), preferences,
        )
        val text = result.request.messages.joinToString("\n") { it.content }
        assertTrue(text.contains("MAIN_CONTEXT"))
        assertTrue(text.contains("CHARACTER_BACKGROUND"))
        assertTrue(text.contains("KNOWN_MEMORY"))
        assertTrue(text.contains("LATEST_EVENT"))
        assertFalse(text.contains("OLD_EVENT"))
        assertFalse(text.contains("PRIVATE_"))
        assertEquals("SUMMARIZE_CURRENT_CONTEXT", result.request.messages.last().content)
        assertTrue(result.inspection.finalTokenCount <= result.inspection.promptBudget)
        // 摘要目标不能被角色回复引导覆盖，检查器仍能解释被裁掉的历史。
        assertFalse(result.inspection.items.any { item ->
            item.sources.any { it.kind == PromptSourceKind.CharacterReplyNudge }
        })
        assertTrue(result.inspection.omittedItems.any {
            it.source.referenceId == old.id && it.reason == PromptOmissionReason.ContextBudget
        })
    }

    @Test
    fun classicSummaryRejectsHistoryContainingOnlyReasoning() {
        val input = context(
            messages = listOf(chatMessage(1, ChatMessage.Source.Char, "<think>private</think>")),
        ).copy(summaryInstruction = "Summarize current context")
        assertThrows(IllegalArgumentException::class.java) {
            mBuilder.build(input, TestPromptPreferences(includeThinkInContext = true))
        }
    }

    private val mHistoryBuilder = FormattedHistoryBuilder()
    private val mBuilder = ChatPromptBuilder(
        mPreferences = TestPromptPreferences(),
        mMacroResolver = PromptMacroResolver(mHistoryBuilder),
        mHistoryBuilder = mHistoryBuilder,
        mWorldBookActivator = WorldBookActivator(),
    )

    @Test
    fun userWritingKeepsUnsentMaterialsLiteralAndPreservesSelectedTemplate() {
        val templates = PromptTemplateSnapshot.resolve(
            41L,
            2,
            mapOf(
                "impersonation" to "CUSTOM_USER_TASK {{user}}",
                "user_writing" to "CUSTOM_CONTINUATION {{user}}/{{char}}\n{{ DRAFT }}\nEND",
                "group_impersonation" to "GROUP_ONLY_TASK",
                "group_user_writing" to "GROUP_ONLY_CONTINUATION",
            )
        )
        val original = "  我指着纸上的 {{history}}、{{char}}、{{draft}} 与 <USER>，轻声说：  "
        // 续写复用人格和模板，但起始文字既不展开宏也不作为历史消息。
        val result = mBuilder.buildWithMetadata(
            context = context(
                userDescription = "PERSONA_MARKER",
                messages = listOf(chatMessage(1, ChatMessage.Source.Char, "HISTORY_MARKER")),
                generationMode = PromptGenerationMode.Impersonate,
            ).copy(userWritingDraft = original),
            preferences = templates,
        )
        val text = result.request.messages.joinToString("\n") { it.content }
        assertTrue(text.contains("CUSTOM_USER_TASK User"))
        assertFalse(text.contains("GROUP_ONLY_TASK"))
        assertFalse(text.contains("GROUP_ONLY_CONTINUATION"))
        assertTrue(text.contains("PERSONA_MARKER"))
        assertTrue(text.contains(original))
        assertEquals(
            "CUSTOM_CONTINUATION User/Char\n${original}\nEND",
            result.request.messages.last().content
        )
        assertFalse(result.request.includeReasoningInContent)
        assertTrue(result.request.captureReasoning)
        assertEquals(LLMMessageRole.User, result.request.messages.last().role)
        assertFalse(result.inspection.items.any { item ->
            item.sources.any { it.kind == PromptSourceKind.ChatHistory } && item.content.contains(
                original
            )
        })
    }

    /** 代写模板独立保留草稿两侧的图片与插槽来源，避免裁掉原历史后丢失依赖。 */
    @Test
    fun writingCollectsOnlyExpandedCaptionAndOutletDependenciesInOrder() {
        val rules = lorebookEntry(
            id = 10L,
            order = 100,
            depth = 0,
            content = "Rules",
            position = LorebookEntry.POSITION_OUTLET,
            outletName = "rules",
        )
        // 草稿中的宏必须保留为原文，不能把未使用的旧图和插槽带入依赖。
        val input = context(
            messages = listOf(
                chatMessage(1, ChatMessage.Source.Char, "Old"),
                chatMessage(2, ChatMessage.Source.User, "Look"),
                chatMessage(3, ChatMessage.Source.Char, "Here"),
            ),
            entries = listOf(
                rules,
                rules.copy(id = 11L, outletName = "place", content = "Gate"),
                rules.copy(id = 12L, outletName = "unused", content = "Unused"),
            ),
            generationMode = PromptGenerationMode.Impersonate,
        ).copy(
            userWritingDraft = "{{history}} {{outlet::unused}}",
            imageCaptions = (1L..3L).associateWith { id ->
                ImageCaptionLayout(
                    mTemplates = ImageCaptionTemplates(emptyMap()),
                    mMessageId = id,
                    mSlots = listOf(CaptionSlot(hash = null, caption = "pic$id"))
                )
            },
        )
        val preferences = TestPromptPreferences(
            userWritingPrompt = "{{lastCharMessage}} {{outlet::place}} {{draft}} " +
                "{{lastUserMessage}} {{lastCharMessage}} {{outlet::rules}} {{outlet::place}}",
        )
        // 单独核对保留的代写区段，不依赖历史消息是否也进入最终请求。
        val result = mBuilder.buildWithMetadata(context = input, preferences = preferences)
        val draft = result.retainedDrafts.last()
        assertTrue(draft.content.contains("{{history}} {{outlet::unused}}"))
        assertEquals(listOf(3L, 2L), draft.captionDependencies.toList())
        assertEquals(PromptSourceKind.ImpersonationNudge, draft.sources.first().kind)
        assertEquals(listOf(11L, 10L), draft.sources.drop(1).map { it.referenceId })
        assertTrue(draft.sources.drop(1).all { it.kind == PromptSourceKind.WorldInfo })
    }

    @Test
    fun writingContinuesExistingTextOrStartsEmptyInputWithoutAdvancingWorldInfoSnapshot() {
        val input = context(generationMode = PromptGenerationMode.Impersonate)
        val baseline = mBuilder.buildWithMetadata(input)
        val continuation = mBuilder.buildWithMetadata(
            input.copy(
                userWritingDraft = "我走到门口",
            )
        )
        // 已有文字要求只返回续写增量，空输入生成下一条用户消息，两者都不推进对话时序。
        assertTrue(continuation.request.messages.last().content.contains("Output only the continuation"))
        assertTrue(continuation.request.messages.last().content.contains("do not repeat or rewrite the existing text"))
        assertTrue(baseline.request.includeReasoningInContent)
        assertEquals(baseline.worldInfoStateJson, continuation.worldInfoStateJson)
        // 即使自定义续写模板非空，空串和纯空白也只发送身份指令，并保持输入框推理分离。
        listOf("", " \t\n").forEach { draft ->
            val emptyInput = mBuilder.buildWithMetadata(
                context = input.copy(userWritingDraft = draft),
                preferences = TestPromptPreferences(userWritingPrompt = "CUSTOM_CONTINUATION {{draft}}"),
            )
            assertEquals(baseline.request.messages, emptyInput.request.messages)
            assertFalse(emptyInput.request.includeReasoningInContent)
            assertTrue(emptyInput.request.captureReasoning)
            assertEquals(baseline.worldInfoStateJson, emptyInput.worldInfoStateJson)
        }
    }

    @Test
    fun writingPresetWithoutDraftMacroRetainsInputAndExplicitEmptyDoesNotRestoreInstructions() {
        val original = "  原文 {{user}} 与 {{draft}}  "
        val input = context(generationMode = PromptGenerationMode.Impersonate)
            .copy(userWritingDraft = original)
        // 缺少占位符也不能静默丢失待续写文字；用户清空模板时不偷偷注入默认指令。
        val custom =
            PromptTemplateSnapshot.resolve(7, 1, mapOf("user_writing" to "CUSTOM {{user}}"))
        val empty = PromptTemplateSnapshot.resolve(7, 2, mapOf("user_writing" to ""))
        val customResult = mBuilder.build(input, custom)
        val emptyResult = mBuilder.build(input, empty)
        assertEquals("CUSTOM User\n\n$original", customResult.messages.last().content)
        assertEquals(original, emptyResult.messages.last().content)
        assertEquals(customResult, mBuilder.build(input, custom))
        assertFalse(emptyResult.messages.any { it.content.contains("[User writing task]") })
    }

    @Test
    fun oversizedWritingMaterialCannotBeSilentlyDropped() {
        assertThrows(PromptBudgetExceededException::class.java) {
            builder(ExampleDialogueBehavior.Normal).buildWithMetadata(
                context(
                    generationMode = PromptGenerationMode.Impersonate,
                    maxContextTokens = 2000,
                    maxResponseTokens = 100,
                ).copy(
                    userWritingDraft = "x".repeat(4000),
                )
            )
        }
    }

    @Test
    fun capturedTemplateSurvivesOtherBuildsAndOriginalKeepsCharacterOverrideSemantics() {
        val old = PromptTemplateSnapshot.resolve(
            1L,
            1,
            mapOf("main" to "old {{persona}}", "auxiliary" to "")
        )
        val next = PromptTemplateSnapshot.resolve(2L, 2, mapOf("main" to "new {{persona}}"))
        val input =
            context(
                character = context().character.copy(systemPrompt = "override {{original}}"),
                userDescription = "{{char}}",
            )
        val first = mBuilder.build(input, old)
        val second = mBuilder.build(input, next)
        val repeated = mBuilder.build(input, old)
        assertTrue(first.messages.any { it.content == "override old Char" })
        assertTrue(second.messages.any { it.content == "override new Char" })
        assertEquals(first.messages, repeated.messages)
        val empty = PromptTemplateSnapshot.resolve(3L, 1, mapOf("main" to ""))
        assertFalse(
            mBuilder.buildWithMetadata(
                context(),
                empty
            ).inspection.items.any { item -> item.sources.any { it.kind == PromptSourceKind.MainPrompt } })
    }

    @Test
    fun userPersonaUsesCurrentPreferencesAndChatMacros() {
        val preferences = object : PromptPreferences by TestPromptPreferences() {
            override var userPersonaFormat = "Profile of {{user}}: {{persona}}"
            override val auxiliaryPrompt = "Aux {{persona}} / {{scenario}}"
        }
        val configuredBuilder = ChatPromptBuilder(
            mPreferences = preferences,
            mMacroResolver = PromptMacroResolver(mHistoryBuilder),
            mHistoryBuilder = mHistoryBuilder,
            mWorldBookActivator = WorldBookActivator(),
        )
        val context = context(
            userDescription = "{{user}} trusts {{char}}.",
            character = context().character.copy(scenario = "{{char}} meets {{user}}"),
        )

        // 使用自定义模板确认构建器没有静默回退到默认配置。
        assertTrue(configuredBuilder.build(context).messages.any { it.content == "Profile of User: User trusts Char." })
        assertTrue(configuredBuilder.build(context).messages.any {
            it.content == "Aux User trusts Char. / Char meets User"
        })
        // 构建器是应用级单例，设置修改后下一轮必须读取新值。
        preferences.userPersonaFormat = "Updated {{user}}: {{persona}}"
        assertTrue(configuredBuilder.build(context).messages.any { it.content == "Updated User: User trusts Char." })
    }

    @Test
    fun promptOnlyRegexChangesOutboundHistoryAndIsInspected() {
        val script = ScopedRegexScript(
            script = RegexScript(
                id = "prompt",
                scriptName = "Prompt rewrite",
                findRegex = "/secret/g",
                replaceString = "visible",
                placement = listOf(RegexPlacement.UserInput.value),
                promptOnly = true,
            ),
            scope = RegexScriptScope.Global,
        )

        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    element = chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "secret"
                    )
                ),
                regexScripts = listOf(script),
            ),
        )

        assertTrue(result.request.messages.any { it.content == "visible" })
        assertEquals(listOf("prompt"), result.inspection.regexExecutions.map { it.scriptId })
    }

    /** 过滤纯思考块消息后，最新消息的正则深度仍应保持为 0。 */
    @Test
    fun promptRegexDepthRemainsZeroForLatestMessageAfterThinkOnlyMessageDropped() {
        val script = ScopedRegexScript(
            script = RegexScript(
                id = "latest-only",
                scriptName = "Latest only",
                findRegex = "/TARGET/g",
                replaceString = "REPLACED",
                placement = listOf(RegexPlacement.UserInput.value),
                promptOnly = true,
                maxDepth = 0,
            ),
            scope = RegexScriptScope.Global,
        )

        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.Char,
                        content = "<think>hidden</think>",
                    ),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.User,
                        content = "Hello TARGET",
                    ),
                ),
                regexScripts = listOf(script),
            ),
        )

        assertTrue(result.request.messages.any { it.content == "Hello REPLACED" })
    }

    @Test
    fun worldInfoPromptRegexDoesNotInvalidateStickySignature() {
        val entry = lorebookEntry(
            id = 9L,
            order = 100,
            depth = 0,
            content = "raw lore",
            keywords = """["harbor"]""",
            constant = false,
        ).copy(sticky = 2, position = LorebookEntry.POSITION_BEFORE)
        val script = ScopedRegexScript(
            script = RegexScript(
                id = "world",
                scriptName = "World rewrite",
                findRegex = "/raw/g",
                replaceString = "regexed",
                placement = listOf(RegexPlacement.WorldInfo.value),
                promptOnly = true,
            ),
            scope = RegexScriptScope.Global,
        )
        val first = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "harbor"
                    )
                ),
                entries = listOf(entry),
                regexScripts = listOf(script),
            ),
        )
        val second = mBuilder.buildWithMetadata(
            context = context(
                session = session().copy(worldInfoStateJson = first.worldInfoStateJson),
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.User, content = "harbor"),
                    chatMessage(id = 2L, source = ChatMessage.Source.Char, content = "No key"),
                ),
                entries = listOf(entry),
                regexScripts = listOf(script),
            ),
        )

        assertTrue(second.request.messages.any { it.content.contains("regexed lore") })
    }

    /** 示例位置的解析消息和原文都推进冷却，续写跳过的主提示出口不推进。 */
    @Test
    fun onlyIncludedExamplesAndOutletsEnterCooldown() {
        val entries = listOf(
            lorebookEntry(91L, 100, 0, "Char: BEFORE_LORE", LorebookEntry.POSITION_EXAMPLE_TOP),
            lorebookEntry(92L, 100, 0, "AFTER_LORE", LorebookEntry.POSITION_EXAMPLE_BOTTOM),
            lorebookEntry(93L, 100, 0, "OUTLET_LORE", LorebookEntry.POSITION_OUTLET, "rules"),
        ).map { it.copy(cooldown = 5) }
        val input = context(
            character = context().character.copy(systemPrompt = "{{outlet::rules}}"),
            entries = entries,
            generationMode = PromptGenerationMode.Continue,
        )
        val first = mBuilder.buildWithMetadata(context = input)
        val text = first.request.messages.joinToString { it.content }
        assertTrue(text.contains("BEFORE_LORE") && text.contains("AFTER_LORE"))
        assertFalse(text.contains("OUTLET_LORE"))

        // 普通回复重新包含主提示，只应取回上一轮没有使用的出口。
        val next = mBuilder.buildWithMetadata(
            context = input.copy(
                session = input.session.copy(worldInfoStateJson = first.worldInfoStateJson),
                generationMode = PromptGenerationMode.Normal,
            )
        )
        val second = next.request.messages.joinToString { it.content }
        assertFalse(second.contains("BEFORE_LORE") || second.contains("AFTER_LORE"))
        assertTrue(second.contains("OUTLET_LORE"))
    }

    @Test
    fun disabledWorldInfoExamplesDoNotConsumeBudgetOrAdvanceState() {
        val example = lorebookEntry(
            id = 91L,
            order = 100,
            depth = 0,
            content = "EXAMPLE_" + "e".repeat(72),
            position = LorebookEntry.POSITION_EXAMPLE_TOP,
        ).copy(sticky = 2)
        val normal = lorebookEntry(
            id = 92L,
            order = 10,
            depth = 0,
            content = "NORMAL_" + "n".repeat(43),
            position = LorebookEntry.POSITION_BEFORE,
        )
        var providerReads = 0
        val tokenizer = object : PromptTokenizer {
            override val name = "Character count"
            override val strategy = PromptTokenizerStrategy.ModelAware
            override fun countText(text: String): Int = text.length
        }
        val disabledBuilder = ChatPromptBuilder(
            mPreferences = TestPromptPreferences(),
            mMacroResolver = PromptMacroResolver(mHistoryBuilder),
            mHistoryBuilder = mHistoryBuilder,
            mWorldBookActivator = WorldBookActivator(),
            mRequestFinalizer = PromptRequestFinalizer { tokenizer },
            mExampleDialogueBehaviorProvider = ExampleDialogueBehaviorProvider {
                providerReads += 1
                ExampleDialogueBehavior.Disabled
            },
        )

        val result = disabledBuilder.buildWithMetadata(
            context = context(
                entries = listOf(example, normal),
                maxContextTokens = 500,
                maxResponseTokens = 100,
            ),
        )

        assertEquals(1, providerReads)
        assertFalse(result.request.messages.any { it.content.contains("EXAMPLE_") })
        assertTrue(result.request.messages.any { it.content.contains("NORMAL_") })
        assertFalse(result.inspection.omittedItems.any { it.source.referenceId == normal.id })
        assertFalse(result.worldInfoStateJson.contains("\"${example.id}\""))
    }

    @Test
    fun fixedPromptSectionsFollowMainAndCharacterWorldInfoOrder() {
        val result = mBuilder.buildWithMetadata(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "Character description",
                    creatorNotes = "",
                    personality = "Character personality",
                    scenario = "Character scenario",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    systemPrompt = "Main prompt",
                ),
                userDescription = "User persona",
                entries = listOf(
                    lorebookEntry(
                        id = 10L,
                        order = 100,
                        depth = 0,
                        content = "Before character",
                        position = LorebookEntry.POSITION_BEFORE,
                    ),
                    lorebookEntry(
                        id = 20L,
                        order = 100,
                        depth = 0,
                        content = "After character",
                        position = LorebookEntry.POSITION_AFTER,
                    ),
                ),
            ),
        )

        val relevantKinds = setOf(
            PromptSourceKind.MainPrompt,
            PromptSourceKind.WorldInfo,
            PromptSourceKind.UserPersona,
            PromptSourceKind.CharacterDescription,
            PromptSourceKind.CharacterPersonality,
            PromptSourceKind.Scenario,
        )
        val sourceOrder = result.inspection.items
            .flatMap { it.sources }
            .filter { it.kind in relevantKinds }
        assertEquals(
            listOf(
                PromptSourceKind.MainPrompt,
                PromptSourceKind.WorldInfo,
                PromptSourceKind.UserPersona,
                PromptSourceKind.CharacterDescription,
                PromptSourceKind.CharacterPersonality,
                PromptSourceKind.Scenario,
                PromptSourceKind.WorldInfo,
            ),
            sourceOrder.map { it.kind },
        )
        assertEquals(
            listOf(10L, 20L),
            sourceOrder.filter { it.kind == PromptSourceKind.WorldInfo }.map { it.referenceId },
        )
        assertTrue(result.request.messages.any {
            it.role == LLMMessageRole.System &&
                it.content == "<description>\nChar Description (Char):\nCharacter description\n</description>"
        })
    }

    @Test
    fun characterDescriptionUsesSelectedFormatAndFallsBackToRenderedCardText() {
        val character = context().character.copy(description = "{{char}} knows {{user}}.")
        val input = context(character = character)
        val formatted = PromptTemplateSnapshot.resolve(
            presetId = 41L,
            revision = 1L,
            overrides = mapOf("description_format" to "Profile of {{char}}: {{description}}"),
        )
        val request = mBuilder.build(input, formatted)
        assertTrue(request.messages.any { it.content == "Profile of Char: Char knows User." })

        val blankDescription = context(character = character.copy(description = "  "))
        assertFalse(mBuilder.build(blankDescription, formatted).messages.any {
            it.content.startsWith("Profile of ")
        })

        // 自定义预设清空格式或省略正文槽时，卡片正文仍进入请求。
        for (template in listOf("", "Profile of {{char}}")) {
            val fallbackPreset = PromptTemplateSnapshot.resolve(
                presetId = 41L,
                revision = 1L,
                overrides = mapOf("description_format" to template),
            )
            val fallbackRequest = mBuilder.build(input, fallbackPreset)
            assertTrue(fallbackRequest.messages.any { it.content == "Char knows User." })
        }
    }

    @Test
    fun userNoteUsesDefaultDepthFour() {
        val request = mBuilder.build(
            context = context(
                session = session(userNote = "User note"),
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.Char, content = "Older reply"),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.User,
                        content = "Current user"
                    ),
                ),
            ),
        )

        assertEquals(
            listOf("User note", "Older reply", "Current user"),
            request.messages
                .filter { it.content in setOf("Older reply", "User note", "Current user") }
                .map { it.content },
        )
        assertEquals(
            LLMMessageRole.System,
            request.messages.first { it.content == "User note" }.role
        )
    }

    @Test
    fun worldInfoDepthControlsInChatInsertionPoint() {
        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.User, content = "Message 1"),
                    chatMessage(id = 2L, source = ChatMessage.Source.Char, content = "Message 2"),
                    chatMessage(id = 3L, source = ChatMessage.Source.User, content = "Message 3"),
                ),
                entries = listOf(
                    lorebookEntry(id = 1L, order = 100, depth = 0, content = "Depth 0"),
                    lorebookEntry(id = 2L, order = 100, depth = 1, content = "Depth 1"),
                    lorebookEntry(id = 3L, order = 100, depth = 2, content = "Depth 2"),
                ),
            ),
        )

        assertEquals(
            listOf("Message 1", "Depth 2", "Message 2", "Depth 1", "Message 3", "Depth 0"),
            result.request.messages
                .filter {
                    it.content in setOf(
                        "Message 1",
                        "Message 2",
                        "Message 3",
                        "Depth 0",
                        "Depth 1",
                        "Depth 2"
                    )
                }
                .map { it.content },
        )
        // Agent 使用历史前插槽，最深的世界书仍跟随原始消息，尾部触发指令不移位。
        val memory = AgentMemoryBlock("{slot}", "{slot}", listOf("Recall"))
        val drafts = result.retainedDrafts.withAgentContext("State", memory, null)
        val first = drafts.indexOfFirst { it.content == "Message 1" }
        assertEquals(listOf("State", "Recall"), drafts.take(first).takeLast(2).map { it.content })
        assertEquals(
            result.retainedDrafts,
            drafts.filterNot { it.content in setOf("State", "Recall") })
    }

    @Test
    fun creatorNotesStayMetadataButDepthPromptIsInjected() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    creatorNotes = "Creator metadata",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    depthPromptPrompt = "Character note",
                    depthPromptDepth = 1,
                ),
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "Hello"
                    )
                ),
            ),
        )

        assertEquals(false, request.messages.any { it.content.contains("Creator metadata") })
        assertEquals(true, request.messages.any { it.content == "Character note" })
    }

    @Test
    fun outletEntriesResolveIntoPromptMacros() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    creatorNotes = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    systemPrompt = "{{outlet::rules}}\n{{original}}",
                ),
                entries = listOf(
                    element = lorebookEntry(
                        id = 10L,
                        order = 100,
                        depth = 4,
                        content = "Outlet lore",
                        position = LorebookEntry.POSITION_OUTLET,
                        outletName = "rules",
                    ),
                ),
            ),
        )

        assertEquals(true, request.messages.first().content.contains("Outlet lore"))
    }

    /** 只有主提示词实际消费的插槽才显示在已发送来源中。 */
    @Test
    fun semanticOutletInspectionTracksActualBindings() {
        val entry = lorebookEntry(
            10, 100, 4, "Outlet lore", LorebookEntry.POSITION_OUTLET,
            outletName = "rules", constant = false
        ).copy(vectorized = true)
        val input = context(
            character = context().character.copy(systemPrompt = "{{outlet::rules}}"),
            entries = listOf(entry, entry.copy(id = 11, outletName = "unused")),
        ).copy(vectorRecall = VectorRecall(mapOf(10L to .9, 11L to .8)))
        val result = mBuilder.buildWithMetadata(context = input)
        val rows = result.inspection.vectorRows().associateBy { it.id }
        assertTrue(rows.getValue(10L).included)
        assertFalse(rows.getValue(11L).included)
    }

    @Test
    fun outletEntriesKeepHigherOrderContentFirst() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    systemPrompt = "{{outlet::rules}}",
                ),
                entries = listOf(
                    lorebookEntry(
                        id = 10L,
                        order = 10,
                        depth = 0,
                        content = "Low order",
                        position = LorebookEntry.POSITION_OUTLET,
                        outletName = "rules",
                    ),
                    lorebookEntry(
                        id = 20L,
                        order = 100,
                        depth = 0,
                        content = "High order",
                        position = LorebookEntry.POSITION_OUTLET,
                        outletName = "rules",
                    ),
                ),
            ),
        )

        assertTrue(
            request.messages.first().content.indexOf("High order") <
                request.messages.first().content.indexOf("Low order"),
        )
    }

    @Test
    fun alternateGreetingsResolveAsFirstMessageChoices() {
        val resolved = PromptMacroResolver(mHistoryBuilder).resolve(
            template = "{{charFirstMessage}}|{{charFirstMessage::0}}|{{charFirstMessage::1}}|{{charFirstMessage::2}}",
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    creatorNotes = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "Primary greeting",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    alternateGreetings = """["Alt one"," Alt two "]""",
                ),
            ),
        )

        assertEquals("Primary greeting|Primary greeting|Alt one|Alt two", resolved)
    }

    @Test
    fun nonConstantWorldInfoWithoutKeywordMatchIsNotInjected() {
        val request = mBuilder.build(
            context = context(
                messages = listOf(
                    element = chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "Nothing relevant here"
                    ),
                ),
                entries = listOf(
                    element = lorebookEntry(
                        id = 20L,
                        order = 100,
                        depth = 4,
                        content = "Should stay out",
                        keywords = """["harbor"]""",
                        constant = false,
                    ),
                ),
            ),
        )

        assertEquals(false, request.messages.any { it.content == "Should stay out" })
    }

    @Test
    fun impersonateModeRemovesCharacterReplyTasksAndEndsWithUserControl() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Fuka",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    creatorNotes = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "Only write Fuka.",
                    systemPrompt = "Write {{char}}'s next reply in a fictional chat between {{char}} and {{user}}.",
                    depthPromptPrompt = "Always write as Fuka.",
                    depthPromptDepth = 0,
                ),
                generationMode = PromptGenerationMode.Impersonate,
            ),
        )

        assertFalse(request.messages.any { it.content.contains("Write Fuka's next reply") })
        assertFalse(request.messages.any { it.content == "Only write Fuka." })
        assertFalse(request.messages.any { it.content == "Always write as Fuka." })
        val nudgeMessage = request.messages.first { it.content.contains("point of view of User") }
        assertEquals(LLMMessageRole.User, nudgeMessage.role)
        assertEquals(nudgeMessage, request.messages.last())
    }

    @Test
    fun continueFallbackRemovesCharacterReplyTasksAndEndsWithUserNudge() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "Post history",
                    systemPrompt = "Write Char's next reply.",
                ),
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.User, content = "Question"),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.Char,
                        content = "Partial answer"
                    ),
                ),
                generationMode = PromptGenerationMode.Continue,
            ),
        )

        val nudgeMessage =
            request.messages.first { it.content.contains("Continue your last message") }
        val relevant = request.messages.filter { message ->
            message.content in setOf(
                "Question",
                "Post history",
                "Partial answer",
                nudgeMessage.content
            )
        }
        assertEquals(
            listOf("Question", "Partial answer", nudgeMessage.content),
            relevant.map { it.content },
        )
        assertFalse(request.messages.any { it.content == "Write Char's next reply." })
        assertEquals(LLMMessageRole.User, nudgeMessage.role)
        assertEquals(nudgeMessage, request.messages.last())
    }

    @Test
    fun continueAlwaysEndsWithUserNudge() {
        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.User, content = "Question"),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.Char,
                        content = "Partial answer"
                    ),
                ),
                generationMode = PromptGenerationMode.Continue,
            ),
        )
        val request = result.request

        assertEquals(LLMMessageRole.User, request.messages.last().role)
        assertTrue(request.messages.last().content.contains("Continue your last message"))
        assertTrue(result.inspection.items.last().sources.any { it.kind == PromptSourceKind.ContinueNudge })
        assertEquals(
            "Partial answer",
            request.messages[request.messages.lastIndex - 1].content,
        )
    }

    @Test
    fun singleUserModeKeepsContinueNudgeInFlattenedUserMessage() {
        val request = mBuilder.build(
            context = context(
                messages = listOf(
                    chatMessage(id = 1L, source = ChatMessage.Source.User, content = "Question"),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.Char,
                        content = "Partial answer"
                    ),
                ),
                provider = provider(PromptPostProcessingMode.SingleUserMessage),
                generationMode = PromptGenerationMode.Continue,
            ),
        )

        assertEquals(1, request.messages.size)
        assertEquals(LLMMessageRole.User, request.messages.single().role)
        assertTrue(request.messages.single().content.contains("Continue your last message"))
    }

    @Test
    fun normalPostHistoryInstructionsUseTerminalUserRole() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "Keep the reply concise.",
                ),
                messages = listOf(
                    element = chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "Question"
                    ),
                ),
            ),
        )

        assertEquals("Keep the reply concise.", request.messages.last().content)
        assertEquals(LLMMessageRole.User, request.messages.last().role)
    }

    @Test
    fun normalGenerationResolvesPresetNudgeAfterDepthZeroSystemInjection() {
        val input = context(
            messages = listOf(
                chatMessage(
                    id = 1L,
                    source = ChatMessage.Source.User,
                    content = "Question",
                ),
            ),
            entries = listOf(
                lorebookEntry(
                    id = 1L,
                    order = 100,
                    depth = 0,
                    content = "Depth zero rule",
                ),
            ),
        )
        val default = "[Write Char's next reply.]"
        // 缺项、空白原文及展开为空的模板都应补齐末尾用户轮次。
        val cases = listOf(
            null to default,
            " " to default,
            "{{scenario}}" to default,
            "Reply as {{char}} to {{user}}." to "Reply as Char to User.",
        )
        for ((template, expected) in cases) {
            val overrides =
                template?.let { mapOf(PromptType.CharacterReplyNudge.key to it) }.orEmpty()
            val preferences =
                PromptTemplateSnapshot.resolve(presetId = 41, revision = 1, overrides = overrides)
            val last = mBuilder.build(context = input, preferences = preferences).messages.last()
            assertEquals(LLMMessageRole.User, last.role)
            assertEquals(expected, last.content)
        }
    }

    @Test
    fun summaryDefaultsToImmediatelyAfterMainPrompt() {
        val result = mBuilder.buildWithMetadata(context(summary = "Known events"))
        val kinds = result.inspection.items
            .flatMap { it.sources }
            .map { it.kind }
            .filter { it in setOf(PromptSourceKind.MainPrompt, PromptSourceKind.Summary) }

        assertEquals(
            listOf(PromptSourceKind.MainPrompt, PromptSourceKind.Summary),
            kinds,
        )
    }

    @Test
    fun sameDepthAndRoleWorldInfoEntriesAreJoined() {
        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "Hello"
                    )
                ),
                entries = listOf(
                    lorebookEntry(id = 1L, order = 100, depth = 0, content = "First depth lore"),
                    lorebookEntry(id = 2L, order = 90, depth = 0, content = "Second depth lore"),
                ),
            ),
        )

        val item = result.inspection.items.first { promptInspectionItem ->
            promptInspectionItem.content.contains("First depth lore") && promptInspectionItem.content.contains(
                "Second depth lore"
            )
        }
        assertEquals(
            setOf(1L, 2L),
            item.sources.mapNotNull { it.referenceId }.toSet(),
        )
    }

    @Test
    fun exampleDialogueUsesUserAndAssistantRoles() {
        val request = mBuilder.build(
            context = context(
                character = Character(
                    id = 1L,
                    name = "Char",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "<START>\nUser: Hello\nChar: Welcome",
                    postHistoryInstructions = "",
                ),
            ),
        )

        assertEquals(
            LLMMessageRole.User,
            request.messages.first { it.content == "Hello" }.role,
        )
        assertEquals(
            LLMMessageRole.Assistant,
            request.messages.first { it.content == "Welcome" }.role,
        )
    }

    @Test
    fun disabledExampleBehaviorOmitsCharacterCardExamples() {
        val request = builder(ExampleDialogueBehavior.Disabled).build(
            context = context(
                character = context().character.copy(
                    examplesOfDialogue = "<START>\nUser: Example question\nChar: Example answer",
                ),
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "Actual question"
                    )
                ),
            ),
        )

        assertFalse(request.messages.any { it.content.contains("Example question") })
        assertFalse(request.messages.any { it.content.contains("Example answer") })
        assertTrue(request.messages.any { it.content == "Actual question" })
    }

    @Test
    fun sessionExampleSwitchPreservesWorldInfoAcrossGenerationModes() {
        val character = context().character.copy(
            examplesOfDialogue = "<START>\nChar: CARD_EXAMPLE_STYLE",
        )
        val entries = listOf(
            lorebookEntry(
                id = 91L, order = 100, depth = 0,
                content = "WORLD_EXAMPLE_TOP", position = LorebookEntry.POSITION_EXAMPLE_TOP,
            ),
            lorebookEntry(
                id = 92L, order = 100, depth = 0,
                content = "WORLD_EXAMPLE_BOTTOM", position = LorebookEntry.POSITION_EXAMPLE_BOTTOM,
            ),
        )
        // 会话开关在所有生成模式下生效，也必须覆盖全局优先保留示例的策略。
        PromptGenerationMode.entries.forEach { mode ->
            listOf(true, false).forEach { enabled ->
                val request = builder(ExampleDialogueBehavior.Pinned).build(
                    context = context(
                        character = character,
                        session = session().copy(includeCharacterExamples = enabled),
                        entries = entries,
                        generationMode = mode,
                    ),
                )
                val content = request.messages.joinToString("\n") { it.content }
                assertEquals(
                    "mode=$mode, enabled=$enabled",
                    enabled,
                    "CARD_EXAMPLE_STYLE" in content
                )
                assertTrue("WORLD_EXAMPLE_TOP" in content)
                assertTrue("WORLD_EXAMPLE_BOTTOM" in content)
            }
        }
    }

    @Test
    fun sessionExampleSwitchDoesNotAffectExplicitExampleMacros() {
        val examples = "<START>\nChar: CARD_EXAMPLE_STYLE"
        val resolver = PromptMacroResolver(mHistoryBuilder)
        val template = "Examples={{mesExamples}};Raw={{mesExamplesRaw}}"
        val enabledContext = context(
            character = context().character.copy(examplesOfDialogue = examples),
        )

        // 会话开关仅控制自动注入，显式使用的示例宏仍按模板要求展开。
        assertEquals("Examples=$examples;Raw=$examples", resolver.resolve(template, enabledContext))
        assertEquals(
            "Examples=$examples;Raw=$examples",
            resolver.resolve(
                template = template,
                context = enabledContext.copy(
                    session = enabledContext.session.copy(includeCharacterExamples = false),
                ),
            ),
        )
    }

    @Test
    fun pinnedExamplesTakeBudgetBeforeDroppableHistory() {
        val normal =
            builder(ExampleDialogueBehavior.Normal).buildWithMetadata(context = examplePriorityContext())
        val pinned =
            builder(ExampleDialogueBehavior.Pinned).buildWithMetadata(context = examplePriorityContext())

        assertTrue(normal.request.messages.any { it.content.contains("OLD_HISTORY") })
        assertFalse(pinned.request.messages.any { it.content.contains("OLD_HISTORY") })
        assertTrue(pinned.request.messages.any { it.content.contains("EXAMPLE_STYLE") })
    }

    @Test
    fun chineseHistoryIsTrimmedByFinalTokenizerBudget() {
        val result = mBuilder.buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "旧".repeat(300),
                    ),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.Char,
                        content = "更早".repeat(200),
                    ),
                    chatMessage(
                        id = 3L,
                        source = ChatMessage.Source.User,
                        content = "最新消息",
                    ),
                ),
                maxContextTokens = 500,
                maxResponseTokens = 100,
            ),
        )

        assertTrue(result.inspection.finalTokenCount <= 400)
        assertTrue(result.request.messages.any { it.content == "最新消息" })
        assertTrue(result.inspection.omittedItems.any { it.reason == PromptOmissionReason.ContextBudget })
    }

    @Test
    fun selectedWorldInfoIsReservedBeforeOlderHistory() {
        val worldContent = "WORLD_" + "w".repeat(44)
        val result = builder(ExampleDialogueBehavior.Normal).buildWithMetadata(
            context = context(
                messages = listOf(
                    chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.Char,
                        content = "OLD_HISTORY_" + "o".repeat(188),
                    ),
                    chatMessage(
                        id = 2L,
                        source = ChatMessage.Source.User,
                        content = "LATEST",
                    ),
                ),
                entries = listOf(
                    element = lorebookEntry(
                        id = 30L,
                        order = 100,
                        depth = 0,
                        content = worldContent,
                        position = LorebookEntry.POSITION_BEFORE,
                    ),
                ),
                maxContextTokens = 320,
                maxResponseTokens = 40,
            ),
        )

        assertTrue(result.request.messages.any { it.content.contains(worldContent) })
        assertTrue(result.request.messages.any { it.content == "LATEST" })
        assertFalse(result.request.messages.any { it.content.contains("OLD_HISTORY_") })
        assertTrue(
            result.inspection.omittedItems.any { omittedItem ->
                omittedItem.source.kind == PromptSourceKind.ChatHistory
                    && omittedItem.reason == PromptOmissionReason.ContextBudget
            },
        )
    }

    @Test
    fun regularWorldInfoCanBeDroppedAfterHistoryWhenRequiredPromptStillOverflows() {
        val worldContent = "WORLD_" + "w".repeat(19)
        val result = builder(ExampleDialogueBehavior.Normal).buildWithMetadata(
            context = context(
                character = context().character.copy(
                    description = "d".repeat(80),
                    systemPrompt = "R",
                ),
                messages = listOf(
                    element = chatMessage(
                        id = 1L,
                        source = ChatMessage.Source.User,
                        content = "L"
                    )
                ),
                entries = listOf(
                    element = lorebookEntry(
                        id = 32L,
                        order = 100,
                        depth = 0,
                        content = worldContent,
                        position = LorebookEntry.POSITION_BEFORE,
                    ),
                ),
                maxContextTokens = 220,
                maxResponseTokens = 50,
            ),
        )

        assertTrue(result.request.messages.any { it.content == "L" })
        assertFalse(result.request.messages.any { it.content.contains(worldContent) })
        assertTrue(
            result.inspection.omittedItems.any { omittedItem ->
                omittedItem.source.referenceId == 32L
                    && omittedItem.reason == PromptOmissionReason.ContextBudget
            },
        )
    }

    /** 已检测到语义候选并不等于最终发送，检查结果以裁剪后的来源为准。 */
    @Test
    fun semanticInspectionTracksBudgetRemovalAndInclusion() {
        val entry = lorebookEntry(
            32L, 100, 0, "w".repeat(25), LorebookEntry.POSITION_BEFORE,
            constant = false
        ).copy(vectorized = true)
        val input = context(
            character = context().character.copy(description = "d".repeat(80), systemPrompt = "R"),
            messages = listOf(chatMessage(1L, ChatMessage.Source.User, "L")),
            entries = listOf(entry), maxContextTokens = 220, maxResponseTokens = 50,
        ).copy(vectorRecall = VectorRecall(mapOf(32L to .92)))
        val builder = builder(ExampleDialogueBehavior.Normal)
        val removed = builder.buildWithMetadata(context = input).inspection.vectorRows().single()
        assertEquals(WorldBookMatch.Semantic, removed.match)
        assertTrue(removed.omitted)
        assertFalse(removed.included)
        val roomy = builder.buildWithMetadata(context = input.copy(maxContextTokens = 4096))
        assertTrue(roomy.inspection.vectorRows().single().included)
        assertTrue(roomy.request.messages.any { it.content.contains(entry.content) })
    }

    @Test
    fun oversizedIgnoredBudgetWorldInfoIsNotSilentlyTrimmed() {
        val worldContent = "OVERSIZED_WORLD_" + "w".repeat(400)
        assertThrows(PromptBudgetExceededException::class.java) {
            builder(ExampleDialogueBehavior.Normal).buildWithMetadata(
                context = context(
                    messages = listOf(
                        element = chatMessage(
                            id = 1L,
                            source = ChatMessage.Source.User,
                            content = "LATEST"
                        ),
                    ),
                    entries = listOf(
                        element = lorebookEntry(
                            id = 31L,
                            order = 100,
                            depth = 0,
                            content = worldContent,
                            position = LorebookEntry.POSITION_BEFORE,
                        ).copy(ignoreBudget = true),
                    ),
                    maxContextTokens = 500,
                    maxResponseTokens = 100,
                ),
            )
        }
    }

    @Test
    fun expandedHistoryMacroCannotBypassFinalBudget() {
        val character = Character(
            id = 1L,
            name = "Char",
            avatar = "",
            characterTags = "[]",
            description = "",
            creatorNotes = "",
            personality = "",
            scenario = "",
            firstMessages = "",
            examplesOfDialogue = "",
            postHistoryInstructions = "",
            systemPrompt = "{{history}}",
        )

        assertThrows(PromptBudgetExceededException::class.java) {
            mBuilder.buildWithMetadata(
                context = context(
                    character = character,
                    messages = listOf(
                        chatMessage(
                            id = 1L,
                            source = ChatMessage.Source.User,
                            content = "历史".repeat(300),
                        ),
                        chatMessage(
                            id = 2L,
                            source = ChatMessage.Source.User,
                            content = "最新消息",
                        ),
                    ),
                    maxContextTokens = 500,
                    maxResponseTokens = 100,
                ),
            )
        }
    }

    private fun context(
        character: Character = Character(
            id = 1L,
            name = "Char",
            avatar = "",
            characterTags = "[]",
            description = "",
            creatorNotes = "",
            personality = "",
            scenario = "",
            firstMessages = "",
            examplesOfDialogue = "",
            postHistoryInstructions = "",
        ),
        session: ChatSession = session(),
        messages: List<ChatMessage> = emptyList(),
        entries: List<LorebookEntry> = emptyList(),
        userDescription: String = "",
        summary: String = "",
        generationMode: PromptGenerationMode = PromptGenerationMode.Normal,
        maxContextTokens: Int = 4096,
        maxResponseTokens: Int = 512,
        regexScripts: List<ScopedRegexScript> = emptyList(),
        provider: LLMProvider? = null,
    ): PromptBuildContext {
        return PromptBuildContext(
            userName = "User",
            userDescription = userDescription,
            character = character,
            session = session,
            summary = summary,
            messages = messages,
            currentUserMessage = null,
            candidateLorebookEntries = entries,
            provider = provider,
            maxContextTokens = maxContextTokens,
            maxResponseTokens = maxResponseTokens,
            generationMode = generationMode,
            regexScripts = regexScripts,
        )
    }

    private fun builder(behavior: ExampleDialogueBehavior): ChatPromptBuilder {
        val tokenizer = object : PromptTokenizer {
            override val name = "Character count"
            override val strategy = PromptTokenizerStrategy.ModelAware
            override fun countText(text: String): Int = text.length
        }
        return ChatPromptBuilder(
            mPreferences = TestPromptPreferences(),
            mMacroResolver = PromptMacroResolver(mHistoryBuilder),
            mHistoryBuilder = mHistoryBuilder,
            mWorldBookActivator = WorldBookActivator(),
            mRequestFinalizer = PromptRequestFinalizer { tokenizer },
            mExampleDialogueBehaviorProvider = ExampleDialogueBehaviorProvider { behavior },
        )
    }

    private fun examplePriorityContext(): PromptBuildContext {
        val example = "EXAMPLE_STYLE_" + "e".repeat(55)
        return context(
            character = context().character.copy(examplesOfDialogue = "<START>\nChar: $example"),
            messages = listOf(
                chatMessage(
                    id = 1L,
                    source = ChatMessage.Source.Char,
                    content = "OLD_HISTORY_" + "o".repeat(55)
                ),
                chatMessage(id = 2L, source = ChatMessage.Source.User, content = "LATEST"),
            ),
            maxContextTokens = 290,
            maxResponseTokens = 40,
        )
    }

    private fun provider(postProcessingMode: PromptPostProcessingMode): LLMProvider {
        return LLMProvider(
            name = "Test",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.com",
            model = "test",
            promptPostProcessingMode = postProcessingMode.ordinal,
        )
    }

    private fun session(userNote: String = ""): ChatSession {
        return ChatSession(
            id = 1L,
            characterId = 1L,
            createTime = 0L,
            latestTime = 0L,
            lorebookEntrySet = "[]",
            title = "",
            userNote = userNote,
            creatorNotes = null,
        )
    }

    private fun chatMessage(id: Long, source: ChatMessage.Source, content: String): ChatMessage {
        return ChatMessage(
            id = id,
            sessionId = 1L,
            createTime = id,
            source = source,
            content = content,
        )
    }

    private fun lorebookEntry(
        id: Long,
        order: Int,
        depth: Int,
        content: String,
        position: Int = LorebookEntry.POSITION_AT_DEPTH,
        outletName: String = "",
        keywords: String = "[]",
        constant: Boolean = true,
    ): LorebookEntry {
        return LorebookEntry(
            id = id,
            lorebookId = 1L,
            name = "Entry $id",
            keywords = keywords,
            secondaryKeywords = "[]",
            constant = constant,
            order = order,
            depth = depth,
            category = "[]",
            content = content,
            position = position,
            outletName = outletName,
        )
    }
}
