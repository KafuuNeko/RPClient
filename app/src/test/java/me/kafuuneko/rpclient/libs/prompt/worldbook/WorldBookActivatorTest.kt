package me.kafuuneko.rpclient.libs.prompt.worldbook

import me.kafuuneko.rpclient.libs.prompt.model.PromptBuildContext
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptTokenizerStrategy
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.vector.VectorRecall
import org.junit.Assert.assertEquals
import org.junit.Test

class WorldBookActivatorTest {
    private val activator = WorldBookActivator()

    /** 相同优先级沿用编辑器主键升序，深度分组和出口均不可反转。 */
    @Test
    fun tiedEntriesKeepAscendingIdsAcrossInjectionGroups() {
        // 各注入位置都混入优先级更高的大主键，防止仅按主键排序也能通过。
        val entries = listOf(
            LorebookEntry.POSITION_BEFORE,
            LorebookEntry.POSITION_AT_DEPTH,
            LorebookEntry.POSITION_OUTLET,
        ).flatMapIndexed { group, position ->
            listOf(3L, 1L, 2L).map { id ->
                lorebookEntry(
                    id = group * 10L + id,
                    constant = true,
                    order = if (id == 3L) 1 else 2
                )
                    .copy(position = position, outletName = "sample")
            }
        }
        // 分组后的最终注入顺序应同时满足优先级和同序主键规则。
        val result = activator.activateStructured(
            context = context(
                messages = emptyList(),
                currentUserMessage = null,
                entries = entries
            )
        )
        assertEquals(listOf(3L, 1L, 2L), result.beforeCharacter.map { it.id })
        assertEquals(listOf(13L, 11L, 12L), result.depthEntries.single().entries.map { it.id })
        assertEquals(listOf(23L, 21L, 22L), result.outletEntries.getValue("sample").map { it.id })
    }

    @Test
    fun constantEntryActivatesWithoutKeywordMatch() {
        val constantEntry = lorebookEntry(id = 1L, constant = true, keywords = "[]")
        val keywordEntry = lorebookEntry(id = 2L, constant = false, keywords = """["harbor"]""")

        val activated = activator.activate(
            context = context(
                messages = emptyList(),
                currentUserMessage = null,
                entries = listOf(constantEntry, keywordEntry),
            ),
        )

        assertEquals(listOf(constantEntry), activated)
    }

    @Test
    fun keywordEntryStillRequiresPrimaryKeyword() {
        val keywordEntry = lorebookEntry(id = 1L, keywords = """["harbor"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor bell rang.")),
                currentUserMessage = null,
                entries = listOf(keywordEntry),
            ),
        )

        assertEquals(listOf(keywordEntry), activated)
    }

    @Test
    fun emptyRegexKeywordDoesNotMatchEverything() {
        val emptyRegexEntry = lorebookEntry(id = 1L, keywords = """["//"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("Any text would match an empty regex.")),
                currentUserMessage = null,
                entries = listOf(emptyRegexEntry),
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), activated)
    }

    @Test
    fun secondaryLogicAndAllRequiresEverySecondaryKeyword() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            secondaryKeywords = """["bell","fog"]""",
            selectiveLogic = LorebookEntry.LOGIC_AND_ALL,
        )

        val missing = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor bell rang.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val matched = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor bell rang in fog.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), missing)
        assertEquals(listOf(entry), matched)
    }

    @Test
    fun recursiveScanCanActivateEntriesFromEntryContent() {
        val first =
            lorebookEntry(id = 1L, keywords = """["harbor"]""", content = "The moon gate opens.")
        val second =
            lorebookEntry(id = 2L, keywords = """["moon gate"]""", content = "Recursive lore")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("We reached the harbor.")),
                currentUserMessage = null,
                entries = listOf(first, second),
                recursiveScanningLorebookIds = setOf(1L),
            ),
        )

        assertEquals(setOf(first, second), activated.toSet())
    }

    @Test
    fun recursiveScanIsNotEnabledByDefault() {
        val first =
            lorebookEntry(id = 1L, keywords = """["harbor"]""", content = "The moon gate opens.")
        val second =
            lorebookEntry(id = 2L, keywords = """["moon gate"]""", content = "Recursive lore")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("We reached the harbor.")),
                currentUserMessage = null,
                entries = listOf(first, second),
            ),
        )

        assertEquals(listOf(first), activated)
    }

    @Test
    fun timedEffectsApplyStickyCooldownAndDelay() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            sticky = 1,
            cooldown = 1,
            delay = 2,
        )
        val delayed = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val activated = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("setup"), chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val cooldown = activator.activateStructured(
            context = context(
                messages = listOf(
                    chatMessage("setup"),
                    chatMessage("harbor"),
                    chatMessage("no key")
                ),
                currentUserMessage = null,
                entries = listOf(entry),
                worldInfoStateJson = activated.nextStateJson,
            ),
        )
        val availableAgain = activator.activateStructured(
            context = context(
                messages = listOf(
                    chatMessage("setup"),
                    chatMessage("harbor"),
                    chatMessage("no key"),
                    chatMessage("harbor"),
                ),
                currentUserMessage = null,
                entries = listOf(entry),
                worldInfoStateJson = cooldown.nextStateJson,
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), delayed.activatedEntries)
        assertEquals(listOf(entry), activated.activatedEntries)
        assertEquals(emptyList<LorebookEntry>(), cooldown.activatedEntries)
        assertEquals(listOf(entry), availableAgain.activatedEntries)
    }

    /** 重生成和普通模式的原位重试都应重新激活本轮条目，普通下一次扫描仍受冷却约束。 */
    @Test
    fun replayingTurnReactivatesSameTurnCooldown() {
        val entry = lorebookEntry(id = 1L, keywords = """["harbor"]""", cooldown = 3)
        val base = context(
            messages = listOf(chatMessage("harbor")),
            currentUserMessage = null,
            entries = listOf(entry),
            totalMessageCount = 20,
        )
        val first = activator.activateStructured(base)
        val persisted =
            base.copy(session = base.session.copy(worldInfoStateJson = first.nextStateJson))
        assertEquals(
            emptyList<LorebookEntry>(),
            activator.activateStructured(persisted).activatedEntries
        )

        // 重生成默认携带重放语义；流式中断重试保留 Normal 类型并单独标记重放。
        val regenerate = context(
            messages = base.messages,
            currentUserMessage = null,
            entries = listOf(entry),
            totalMessageCount = 20,
            worldInfoStateJson = first.nextStateJson,
            generationMode = PromptGenerationMode.Regenerate,
        )
        for (input in listOf(regenerate, persisted.copy(isReplayingTurn = true))) {
            val replay = activator.activateStructured(input)
            assertEquals(listOf(entry), replay.activatedEntries)
            assertEquals(first.nextState, replay.nextState)
            assertEquals(replay.nextState, activator.resolveNextState(replay).nextState)
        }
    }

    /** 撤销本轮激活不影响更早轮次的冷却和粘滞，也不能强制保留本轮已不再匹配的条目。 */
    @Test
    fun replayingTurnPreservesEarlierTimedEffectsAndRescansCurrentSticky() {
        val cooldown = lorebookEntry(id = 1L, keywords = """["past"]""", cooldown = 5)
        val sticky = lorebookEntry(id = 2L, keywords = """["past"]""", sticky = 4, cooldown = 2)
        val current = lorebookEntry(id = 3L, keywords = """["now"]""", sticky = 2, cooldown = 3)
        val entries = listOf(cooldown, sticky, current)
        val earlier = activator.activateStructured(
            context(
                messages = listOf(chatMessage("past")), currentUserMessage = null,
                entries = entries, totalMessageCount = 9
            )
        )
        val base = context(
            messages = listOf(chatMessage("now")), currentUserMessage = null,
            entries = entries, totalMessageCount = 10, worldInfoStateJson = earlier.nextStateJson,
        )
        val first = activator.activateStructured(base)
        val replayInput = base.copy(
            session = base.session.copy(worldInfoStateJson = first.nextStateJson),
            isReplayingTurn = true,
        )
        // 本轮条目重新命中，之前的冷却和粘滞期限仍保持原样。
        val replay = activator.activateStructured(replayInput)
        assertEquals(setOf(sticky, current), replay.activatedEntries.toSet())
        assertEquals(earlier.nextState.entries["1"], replay.nextState.entries["1"])
        assertEquals(earlier.nextState.entries["2"], replay.nextState.entries["2"])
        // 输入变化后重新判断关键词，不能沿用原回复刚写入的 sticky。
        val changed =
            activator.activateStructured(replayInput.copy(messages = listOf(chatMessage("no match"))))
        assertEquals(listOf(sticky), changed.activatedEntries)
        assertEquals(setOf("1", "2"), changed.nextState.entries.keys)
        val budgeted = activator.resolveNextState(replay.copy(activatedEntries = listOf(sticky)))
        assertEquals(setOf("1", "2"), budgeted.nextState.entries.keys)
    }

    @Test
    fun summarizedHistoryDoesNotResetTimedEffects() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            sticky = 2,
        )
        val activated = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
                totalMessageCount = 20,
            ),
        )

        val afterSummary = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("no key")),
                currentUserMessage = null,
                entries = listOf(entry),
                worldInfoStateJson = activated.nextStateJson,
                totalMessageCount = 21,
            ),
        )

        assertEquals(listOf(entry), afterSummary.activatedEntries)
    }

    @Test
    fun behaviorChangesInvalidateStickyStateImmediately() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            sticky = 3,
        ).copy(
            position = LorebookEntry.POSITION_OUTLET,
            outletName = "first",
        )
        val activated = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
                totalMessageCount = 1,
            ),
        )

        val disabled = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("no key")),
                currentUserMessage = null,
                entries = listOf(entry.copy(disabled = true)),
                worldInfoStateJson = activated.nextStateJson,
                totalMessageCount = 2,
            ),
        )
        val movedOutlet = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("no key")),
                currentUserMessage = null,
                entries = listOf(entry.copy(outletName = "second")),
                worldInfoStateJson = activated.nextStateJson,
                totalMessageCount = 2,
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), disabled.activatedEntries)
        assertEquals(emptyList<LorebookEntry>(), movedOutlet.activatedEntries)
    }

    @Test
    fun inclusionGroupKeepsOnlyPrioritizedEntry() {
        val low = lorebookEntry(
            id = 1L,
            constant = true,
            order = 10,
            group = "weather",
            groupOverride = true
        )
        val high = lorebookEntry(
            id = 2L,
            constant = true,
            order = 30,
            group = "weather",
            groupOverride = true
        )

        val activated = activator.activate(
            context = context(
                messages = emptyList(),
                currentUserMessage = null,
                entries = listOf(
                    low,
                    high,
                ),
            ),
        )

        assertEquals(listOf(high), activated)
    }

    @Test
    fun triggersFilterGenerationTypeAndNeverActAsKeywords() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            triggers = """["continue"]""",
        )

        val normal = activator.activate(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val continueWithoutKeyword = activator.activate(
            context = context(
                messages = listOf(chatMessage("continue")),
                currentUserMessage = null,
                entries = listOf(entry),
                generationMode = PromptGenerationMode.Continue,
            ),
        )
        val continued = activator.activate(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
                generationMode = PromptGenerationMode.Continue,
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), normal)
        assertEquals(emptyList<LorebookEntry>(), continueWithoutKeyword)
        assertEquals(listOf(entry), continued)
    }

    @Test
    fun unsetWholeWordMatchingUsesSubstringToMatchEditorState() {
        val entry = lorebookEntry(id = 1L, keywords = """["king"]""")

        val substring = activator.activate(
            context = context(
                messages = listOf(chatMessage("This is not to my liking.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(listOf(entry), substring)
    }

    @Test
    fun explicitWholeWordMatchingRejectsLatinSubstring() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["king"]""",
            matchWholeWords = true,
        )

        val substring = activator.activate(
            context = context(
                messages = listOf(chatMessage("This is not to my liking.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val wholeWord = activator.activate(
            context = context(
                messages = listOf(chatMessage("Long live the king.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), substring)
        assertEquals(listOf(entry), wholeWord)
    }

    @Test
    fun cjkKeywordUsesSubstringEvenWhenWholeWordMatchingIsEnabled() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["学校"]""",
            matchWholeWords = true,
        )

        val activated =
            activator.activate(context = context(emptyList(), "回学校了吗", listOf(entry)))

        assertEquals(listOf(entry), activated)
    }

    @Test
    fun unsetCaseSensitiveMatchingUsesIgnoreCaseToMatchEditorState() {
        val entry = lorebookEntry(id = 1L, keywords = """["School"]""")

        val activated =
            activator.activate(context = context(emptyList(), "Back to school.", listOf(entry)))

        assertEquals(listOf(entry), activated)
    }

    @Test
    fun explicitCaseSensitiveMatchingRejectsDifferentCase() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["School"]""",
            caseSensitive = true,
        )

        val activated =
            activator.activate(context = context(emptyList(), "Back to school.", listOf(entry)))

        assertEquals(emptyList<LorebookEntry>(), activated)
    }

    @Test
    fun scanBufferIncludesSpeakerNamesByDefault() {
        val entry = lorebookEntry(id = 1L, keywords = """["User"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("Hello there.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(listOf(entry), activated)
    }

    @Test
    fun javascriptStyleRegexFlagsAreApplied() {
        val entry = lorebookEntry(id = 1L, keywords = """["/HARBOR/i"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor bell rang.")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(listOf(entry), activated)
    }

    @Test
    fun regexSupportsEscapedSlashAndMultilineFlags() {
        val slashEntry = lorebookEntry(id = 1L, keywords = """["/harbor\\/bell/i"]""")
        val multilineEntry = lorebookEntry(id = 2L, keywords = """["/^bell/m"]""")
        val message = chatMessage("The HARBOR/bell rang.\nbell again.")

        val activated = activator.activate(
            context = context(
                messages = listOf(message),
                currentUserMessage = null,
                entries = listOf(
                    slashEntry,
                    multilineEntry,
                ),
            ),
        )

        assertEquals(listOf(multilineEntry, slashEntry), activated)
    }

    @Test
    fun regexAcceptsGlobalFlagAndUnicodeCodePointEscape() {
        val globalEntry = lorebookEntry(id = 1L, keywords = """["/harbor/g"]""")
        val unicodeEntry = lorebookEntry(id = 2L, keywords = """["/\\u{1F600}/u"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor sign is 😀.")),
                currentUserMessage = null,
                entries = listOf(globalEntry, unicodeEntry),
            ),
        )

        assertEquals(setOf(globalEntry, unicodeEntry), activated.toSet())
    }

    @Test
    fun stickyRegexOnlyMatchesAtStartOfScanBuffer() {
        val stickyEntry = lorebookEntry(id = 1L, keywords = """["/.User/y"]""")
        val laterEntry = lorebookEntry(id = 2L, keywords = """["/Hello/y"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("Hello there.")),
                currentUserMessage = null,
                entries = listOf(
                    stickyEntry,
                    laterEntry,
                ),
            ),
        )

        assertEquals(listOf(stickyEntry), activated)
    }

    @Test
    fun scanBufferStartsWithNewestMessageAndCountsCurrentUserMessageInDepth() {
        val entry = lorebookEntry(id = 1L, keywords = """["/.User: newest/y"]""")
        val book = Lorebook(id = 1L, name = "Book", scanDepth = 1)

        val fromHistory = activator.activate(
            context = context(
                messages = listOf(chatMessage("older"), chatMessage("newest")),
                currentUserMessage = null,
                entries = listOf(entry),
                lorebooks = mapOf(1L to book),
            ),
        )
        val fromCurrentUser = activator.activate(
            context = context(
                messages = listOf(chatMessage("older")),
                currentUserMessage = "newest",
                entries = listOf(entry),
                lorebooks = mapOf(1L to book),
            ),
        )

        assertEquals(listOf(entry), fromHistory)
        assertEquals(listOf(entry), fromCurrentUser)
    }

    @Test
    fun invalidJavascriptRegexFlagsDoNotExecuteAsRegex() {
        val duplicateFlag = lorebookEntry(id = 1L, keywords = """["/harbor/ii"]""")
        val unsupportedFlag = lorebookEntry(id = 2L, keywords = """["/harbor/v"]""")
        val unescapedDelimiter = lorebookEntry(id = 3L, keywords = """["/harbor/bell/i"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("The harbor bell rang.")),
                currentUserMessage = null,
                entries = listOf(duplicateFlag, unsupportedFlag, unescapedDelimiter),
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), activated)
    }

    @Test
    fun whitespaceRegexPatternRemainsValid() {
        val entry = lorebookEntry(id = 1L, keywords = """["/ +/"]""")

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("two words")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )

        assertEquals(listOf(entry), activated)
    }

    @Test
    fun entryWithoutDepthUsesLorebookScanDepth() {
        val entry = lorebookEntry(id = 1L, keywords = """["harbor"]""")
        val shallowBook = Lorebook(id = 1L, name = "Book", scanDepth = 1)
        val deepBook = shallowBook.copy(scanDepth = 2)
        val messages = listOf(chatMessage("harbor"), chatMessage("latest"))

        val shallow = activator.activate(
            context = context(
                messages = messages,
                currentUserMessage = null,
                entries = listOf(entry),
                lorebooks = mapOf(1L to shallowBook),
            ),
        )
        val deep = activator.activate(
            context = context(
                messages = messages,
                currentUserMessage = null,
                entries = listOf(entry),
                lorebooks = mapOf(1L to deepBook),
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), shallow)
        assertEquals(listOf(entry), deep)
    }

    @Test
    fun multipleInclusionGroupsRemoveAllCompetingEntries() {
        val winner = lorebookEntry(
            id = 1L,
            constant = true,
            order = 30,
            group = "weather, scene",
            groupOverride = true,
        )
        val weather = lorebookEntry(id = 2L, constant = true, group = "weather")
        val scene = lorebookEntry(id = 3L, constant = true, group = "scene")

        val activated = activator.activate(
            context = context(
                messages = emptyList(),
                currentUserMessage = null,
                entries = listOf(
                    winner,
                    weather,
                    scene,
                ),
            ),
        )

        assertEquals(listOf(winner), activated)
    }

    @Test
    fun groupScoringKeepsEntryWithMostMatchedKeys() {
        val general = lorebookEntry(
            id = 1L,
            keywords = """["song","sing"]""",
            group = "songs",
            useGroupScoring = true,
        )
        val specific = lorebookEntry(
            id = 2L,
            keywords = """["song","sing","Ghosts"]""",
            group = "songs",
            useGroupScoring = true,
        )

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("Sing me a song about Ghosts.")),
                currentUserMessage = null,
                entries = listOf(general, specific),
            ),
        )

        assertEquals(listOf(specific), activated)
    }

    @Test
    fun inclusionGroupLoserCannotTriggerRecursiveEntry() {
        val winner = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            content = "Winner content",
            order = 20,
            group = "scene",
            groupOverride = true,
        )
        val loser = lorebookEntry(
            id = 2L,
            keywords = """["harbor"]""",
            content = "secret recursion key",
            order = 10,
            group = "scene",
        )
        val recursive = lorebookEntry(
            id = 3L,
            keywords = """["secret recursion key"]""",
            content = "Must stay inactive",
        )

        val activated = activator.activate(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(winner, loser, recursive),
                recursiveScanningLorebookIds = setOf(1L),
            ),
        )

        assertEquals(listOf(winner), activated)
    }

    @Test
    fun prioritizedGroupWinnerThatFailsProbabilityDoesNotEnableFallback() {
        val winner = lorebookEntry(
            id = 1L,
            constant = true,
            order = 20,
            probability = 0,
            group = "scene",
            groupOverride = true,
        )
        val fallback = lorebookEntry(
            id = 2L,
            constant = true,
            order = 10,
            probability = 100,
            group = "scene",
        )

        val activated = activator.activate(
            context = context(
                messages = emptyList(),
                currentUserMessage = null,
                entries = listOf(winner, fallback)
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), activated)
    }

    @Test
    fun budgetOmittedEntryDoesNotEnterTimedState() {
        val entry = lorebookEntry(
            id = 1L,
            keywords = """["harbor"]""",
            content = "Too large",
            sticky = 2,
        )
        val activated = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("harbor")),
                currentUserMessage = null,
                entries = listOf(entry),
            ),
        )
        val budgeted = fitWorldInfoToBudget(
            result = activated,
            globalTokenBudget = 0,
            lorebooks = emptyMap(),
            tokenizer = object : PromptTokenizer {
                override val name: String = "Length"
                override val strategy: PromptTokenizerStrategy =
                    PromptTokenizerStrategy.ModelAware

                override fun countText(text: String): Int = text.length
            },
        )
        val resolved = activator.resolveNextState(budgeted.result)
        val nextTurn = activator.activateStructured(
            context = context(
                messages = listOf(chatMessage("No matching key")),
                currentUserMessage = null,
                entries = listOf(entry),
                worldInfoStateJson = resolved.nextStateJson,
            ),
        )

        assertEquals(emptyList<LorebookEntry>(), resolved.activatedEntries)
        assertEquals(emptyList<LorebookEntry>(), nextTurn.activatedEntries)
    }

    /** 语义独立于次关键词，双命中只处理一次，递归仍只扫描正文。 */
    @Test
    fun semanticAndKeywordPathsMeetBeforeGroups() {
        val semantic = lorebookEntry(1, keywords = "[]", content = "harbor").copy(vectorized = true)
        val both = lorebookEntry(2).copy(vectorized = true)
        val secondary =
            lorebookEntry(3, secondaryKeywords = """["absent"]""").copy(vectorized = true)
        val recursive =
            lorebookEntry(4, keywords = """["harbor"]""").copy(delayUntilRecursion = true)
        val keyword = lorebookEntry(5).copy(vectorized = true)
        val context = context(
            emptyList(), "key", listOf(semantic, both, secondary, recursive, keyword),
            recursiveScanningLorebookIds = setOf(1),
        ).copy(vectorRecall = VectorRecall(mapOf(1L to .9, 2L to .8, 3L to .7)))
        val result = activator.activateStructured(context)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), result.activatedEntries.map { it.id }.sorted())
        assertEquals(WorldBookMatch.Both, result.matches[2L])
        assertEquals(WorldBookMatch.Semantic, result.matches[3L])
        assertEquals(WorldBookMatch.Keyword, result.matches[4L])
        assertEquals(WorldBookMatch.Keyword, result.matches[5L])
        val offline = activator.activate(context.copy(vectorRecall = VectorRecall()))
        assertEquals(setOf(2L, 5L), offline.map { it.id }.toSet())
    }

    /** 向量分数不能越过排他组、禁用、递归、延迟、概率与类型限制。 */
    @Test
    fun semanticScoreDoesNotOverrideActivationRules() {
        val semantic = lorebookEntry(1, keywords = "[]", group = "g", useGroupScoring = true)
            .copy(vectorized = true)
        val other = semantic.copy(group = "")
        val entries = listOf(
            semantic, lorebookEntry(2, group = "g", useGroupScoring = true),
            other.copy(id = 3, disabled = true), other.copy(id = 4, delay = 3),
            other.copy(id = 5, triggers = """["continue"]"""),
            other.copy(id = 6, delayUntilRecursion = true), other.copy(id = 7, probability = 0),
            other.copy(id = 8, vectorized = false),
        )
        val context = context(emptyList(), "key", entries).copy(
            vectorRecall = VectorRecall(entries.associate { it.id to 1.0 })
        )
        assertEquals(listOf(2L), activator.activate(context).map { it.id })
    }

    /** 关闭召回保留时序，切换条目策略立即撤销旧时序。 */
    @Test
    fun stickyUsesStrategyAndCooldownStillApplies() {
        val entry =
            lorebookEntry(1, keywords = "[]", sticky = 2, cooldown = 3).copy(vectorized = true)
        val first = context(emptyList(), "start", listOf(entry)).copy(
            vectorRecall = VectorRecall(mapOf(1L to .8))
        )
        val json = activator.activateStructured(first).nextStateJson
        val next = context(emptyList(), "again", listOf(entry), json, totalMessageCount = 2)
        assertEquals(listOf(entry), activator.activate(next))
        assertEquals(
            emptyList<LorebookEntry>(), activator.activate(
                next.copy(candidateLorebookEntries = listOf(entry.copy(vectorized = false)))
            )
        )
        assertEquals(
            emptyList<LorebookEntry>(), activator.activate(
                next.copy(totalMessageCount = 3, vectorRecall = first.vectorRecall)
            )
        )
    }

    private fun context(
        messages: List<ChatMessage>,
        currentUserMessage: String?,
        entries: List<LorebookEntry>,
        worldInfoStateJson: String = "{}",
        recursiveScanningLorebookIds: Set<Long> = emptySet(),
        totalMessageCount: Int = messages.size + if (currentUserMessage.isNullOrBlank()) 0 else 1,
        lorebooks: Map<Long, Lorebook> = emptyMap(),
        generationMode: PromptGenerationMode = PromptGenerationMode.Normal,
    ): PromptBuildContext {
        return PromptBuildContext(
            userName = "User",
            userDescription = "",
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
            ),
            session = ChatSession(
                id = 1L,
                characterId = 1L,
                createTime = 0L,
                latestTime = 0L,
                lorebookEntrySet = "[]",
                title = "",
                userNote = "",
                creatorNotes = null,
                worldInfoStateJson = worldInfoStateJson,
            ),
            summary = "",
            messages = messages,
            currentUserMessage = currentUserMessage,
            totalMessageCount = totalMessageCount,
            candidateLorebookEntries = entries,
            candidateLorebooks = lorebooks,
            recursiveScanningLorebookIds = recursiveScanningLorebookIds,
            provider = null,
            maxContextTokens = 4096,
            maxResponseTokens = 512,
            generationMode = generationMode,
        )
    }

    private fun chatMessage(content: String): ChatMessage {
        return ChatMessage(
            id = 1L,
            sessionId = 1L,
            createTime = 0L,
            source = ChatMessage.Source.User,
            content = content,
        )
    }

    private fun lorebookEntry(
        id: Long,
        constant: Boolean = false,
        keywords: String = """["key"]""",
        secondaryKeywords: String = "[]",
        selectiveLogic: Int = LorebookEntry.LOGIC_AND_ANY,
        content: String = "Content $id",
        order: Int = id.toInt(),
        sticky: Int? = null,
        cooldown: Int? = null,
        delay: Int? = null,
        probability: Int = 100,
        group: String = "",
        groupOverride: Boolean = false,
        useGroupScoring: Boolean = false,
        triggers: String = "[]",
        matchWholeWords: Boolean? = null,
        caseSensitive: Boolean? = null,
    ): LorebookEntry {
        return LorebookEntry(
            id = id,
            lorebookId = 1L,
            name = "Entry $id",
            keywords = keywords,
            secondaryKeywords = secondaryKeywords,
            constant = constant,
            order = order,
            depth = 0,
            category = "[]",
            content = content,
            selectiveLogic = selectiveLogic,
            sticky = sticky,
            cooldown = cooldown,
            delay = delay,
            probability = probability,
            group = group,
            groupOverride = groupOverride,
            useGroupScoring = useGroupScoring,
            triggers = triggers,
            matchWholeWords = matchWholeWords,
            caseSensitive = caseSensitive,
        )
    }
}
