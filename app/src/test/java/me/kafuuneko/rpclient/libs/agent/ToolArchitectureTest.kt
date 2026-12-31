package me.kafuuneko.rpclient.libs.agent

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.SanitizingHtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.model.AgentMaintenanceAccess
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyLimits
import me.kafuuneko.rpclient.libs.agent.model.AgentToolPermissions
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyValidator
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.runtime.renderAgentInstructions
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.MemoryPromotionDetails
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolConfirmationDetailsCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractAgentTool
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAuthorizationRevokedException
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailability
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
import me.kafuuneko.rpclient.libs.agent.tool.builtin.time.GetCurrentTimeTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.time.WaitTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EditableDefaultSpec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolRegistration
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolSpecification
import me.kafuuneko.rpclient.libs.agent.tool.proposal.CustomProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryRollbackIdentity
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryVisibility
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SceneUpdateProposal
import me.kafuuneko.rpclient.libs.llm.model.LLMToolCall
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRollbackSource
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.tool.ToolPromptSpec
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 工具覆写、并发隔离、目录生命周期与检查点恢复的回归测试。 */
class ToolArchitectureTest {
    private val mContext = ToolExecutionContext(
        AgentExecutionToken(ConversationRef.Single(1), "run", "history", 0),
        1,
        "call",
        1,
        1
    )

    /** 错误信封省略空提示，带修正提示的结果在发送与回放时使用同一长度界限。 */
    @Test
    fun recoverableHintsAreOptionalAndBoundedOnReplay() {
        val error = ToolResult.RecoverableError("invalid_tool_arguments")
        assertFalse(ToolResultCodec.encode(error).has("hint"))
        assertFalse(ToolResultCodec.encode(error.copy(hint = "  ")).has("hint"))
        val hint = "$.query:type; ".repeat(30)
        val wire = ToolResultCodec.encode(error.copy(hint = "  $hint  "))
        assertEquals(error.copy(hint = hint.take(240)), ToolResultCodec.decode(wire))
    }

    @Test
    fun builtinsDefineUniqueNamesAndValidParameters() {
        val definitions =
            BuiltinToolRegistrations.catalog.registrations.map { it.specification.definition() }
        assertEquals(definitions.size, definitions.distinctBy { it.name }.size)
        definitions.forEach { definition ->
            assertTrue(definition.description.isNotBlank())
            assertEquals(ToolSchema.Type.Object, definition.parameters.type)
            val encoded = ToolSchemaCodec.encode(definition.parameters)
            assertEquals(definition.parameters, ToolSchemaCodec.decode(encoded.toString()))
        }
        assertEquals(18, definitions.size)
        assertTrue(definitions.any { it.name == "read_summary" })
        assertFalse(definitions.any { it.name == "correct_memory" })
        definitions.forEach { tool ->
            tool.parameters.properties.forEach { (name, field) ->
                assertTrue(tool.name + "." + name, field.description.isNotBlank())
                if (name == "offset") assertEquals(ToolSchema.Type.Integer, field.type)
                if (name == "cursor") assertEquals(ToolSchema.Type.String, field.type)
            }
        }
        val write = definitions.single { it.name == "upsert_memory" }.parameters
        assertEquals(setOf("body", "kind"), write.required)
        assertEquals(
            listOf("shared", "private"),
            write.properties.getValue("visibility").enumValues?.map { it.asString })
        val scene = definitions.single { it.name == "update_scene_state" }.parameters
        assertEquals(setOf("changes"), scene.required)
    }

    /** 独立开关不能绕过工具授权和只读约束，也不能改变原有指令顺序。 */
    @Test
    fun proactiveInstructionsRespectPermissionsAndPresetOverrides() {
        val overrides = mapOf(
            "agent_instruction" to "base",
            "agent_tool_guidance" to "tools",
            "agent_proactive_scene_state" to "scene {{char}}",
            "agent_proactive_memory" to "memory",
            "agent_group_instruction" to "group",
        )
        val scope = MacroScope(mapOf("char" to MacroValue.Literal("Alex")))

        // 从实际内置目录解析权限，覆盖显式关闭单个写入工具的场景。
        fun render(
            policy: AgentPolicy,
            conversation: ConversationRef = ConversationRef.Single(1),
            preset: Map<String, String> = overrides,
        ): String {
            val ids = AgentPolicyValidator.enabledTools(
                policy.toolOverridesJson, BuiltinToolRegistrations.catalog.defaultToolIds
            )
            val access = AgentMaintenanceAccess(ids, policy.memoryReadOnly)
            return PromptTemplateSnapshot.resolve(1, 1, preset)
                .renderAgentInstructions(policy, access, conversation, scope)
        }

        // 不注入时保留旧前缀，群聊约束始终位于维护指令之后。
        val both = AgentPolicy(proactiveSceneState = true, proactiveMemory = true)
        val base = "base\n\ntools"
        val scene = "$base\n\nscene Alex"
        val memory = "$base\n\nmemory"
        assertEquals(base, render(AgentPolicy()))
        assertEquals(scene, render(both.copy(proactiveMemory = false)))
        assertEquals(memory, render(both.copy(proactiveSceneState = false)))
        assertEquals("$scene\n\nmemory\n\ngroup", render(both, ConversationRef.Group(1)))
        assertEquals(scene, render(both.copy(memoryReadOnly = true)))
        assertEquals(scene, render(both.copy(toolOverridesJson = """{"upsert_memory":false}""")))
        assertEquals(
            memory,
            render(both.copy(toolOverridesJson = """{"update_scene_state":false}"""))
        )
        assertEquals(
            base, render(
                both, preset = overrides + mapOf(
                    "agent_proactive_scene_state" to "", "agent_proactive_memory" to "  "
                )
            )
        )
    }

    /** 常驻覆写仅改变首轮声明，不影响已开始的调用或发现器本身。 */
    @Test
    fun residencyDoesNotChangeExecutionOrGrantPermissions() {
        val catalog = BuiltinToolRegistrations.catalog
        val original = catalog.resolve("search_memory", null).definition
        val deferred = catalog.resolve("search_memory", """{"resident":false}""").definition
        assertTrue(original.resident)
        assertFalse(deferred.resident)
        assertEquals(ToolRegistry.snapshot(original), ToolRegistry.snapshot(deferred))
        assertThrows(ToolConfigValidationException::class.java) {
            catalog.resolve("search_memory", """{"resident":"false"}""")
        }
        assertThrows(ToolConfigValidationException::class.java) {
            catalog.resolve(ToolDiscovery.ID, """{"resident":false}""")
        }

        // 只读策略下即使手工常驻，写入工具也不得进入首轮或检索范围。
        val permissions =
            AgentToolPermissions(AgentPolicy(memoryReadOnly = true), catalog.defaultToolIds)
        assertFalse(
            permissions.allows(
                catalog.resolve(
                    "upsert_memory",
                    """{"resident":true}"""
                ).definition
            )
        )
        // 纯常驻覆写不视为内容自定义，但仍须保留为非空覆写记录。
        val residentOnly = ToolConfigCodec.parse("""{"resident":false}""")
        assertFalse(BuiltinToolOverrideCodec.isEmpty(residentOnly))
        assertFalse(BuiltinToolOverrideCodec.hasContentOverride(residentOnly))
        assertTrue(
            BuiltinToolOverrideCodec.hasContentOverride(
                ToolConfigCodec.parse("""{"resident":false,"displayName":"Memory"}""")
            )
        )
    }

    /** 发现器支持忽略大小写、多函数名精确命中、本地多语言别名及空浏览优先展示按需项。 */
    @Test
    fun discoveryMatchingSupportsExactListsAliasesAndOnDemandFirstBrowse() {
        val builtins = BuiltinToolRegistrations.catalog.registrations
            .filterNot { it.specification.toolId == ToolDiscovery.ID }
            .map { reg ->
                readTool(
                    definition = reg.specification.definition(),
                    discoveryTerms = reg.specification.discoveryTerms,
                )
            }
        val external =
            readTool(definition().copy(toolId = "http.a", name = "lookup", external = true))
        val available = ToolRegistry(builtins + external).available { true }

        // 空查询浏览时，未默认加载的按需内置工具和外部工具排在常驻工具之前。
        val browsed = ToolDiscovery.findMatches(available, "")
        val firstResidentIndex =
            browsed.indexOfFirst { !it.definition.external && it.definition.resident }
        val lastOnDemandIndex =
            browsed.indexOfLast { it.definition.external || !it.definition.resident }
        assertTrue(firstResidentIndex > lastOnDemandIndex)

        // 单个及多个精确函数名忽略大小写命中，不受下划线分词干扰。
        assertEquals(
            listOf("get_current_time"),
            ToolDiscovery.findMatches(available, "GET_CURRENT_TIME").map { it.definition.name },
        )
        assertEquals(
            listOf("roll_dice", "calculate"),
            ToolDiscovery.findMatches(available, "roll_dice, CALCULATE").map { it.definition.name },
        )

        // 英文同义词及中文关键词经本地 discoveryTerms 命中对应工具。
        assertEquals(
            listOf("calculate"),
            ToolDiscovery.findMatches(available, "math").map { it.definition.name },
        )
        assertTrue(
            "roll_dice" in ToolDiscovery.findMatches(available, "掷骰子")
                .map { it.definition.name })
        assertTrue(
            "get_current_time" in ToolDiscovery.findMatches(available, "当前时间")
                .map { it.definition.name })
    }

    /** 同时命中常驻与按需工具时不重复声明，小型外部目录仍可直发。 */
    @Test
    fun builtinDiscoveryRespectsHistoryAndAvailability() {
        val definitions =
            BuiltinToolRegistrations.catalog.registrations.map { it.specification.definition() }
        val external = definition().copy(toolId = "http.a", name = "lookup", external = true)
        val tools = ToolRegistry((definitions + external).map(::readTool)).available { true }
        val initial = ToolDiscovery.select(tools, emptyList()) { true }
        assertEquals(8, initial.size)
        assertTrue(initial.none { it.definition.name == "wait" })
        assertTrue(ToolDiscovery.builtinIndex(definitions).contains("wait"))
        assertFalse(ToolDiscovery.builtinIndex(definitions).contains("search_memory"))
        val noDiscovery = tools.filterNot { it.definition.toolId == ToolDiscovery.ID }
        assertEquals(noDiscovery, ToolDiscovery.select(noDiscovery, emptyList()) { true })

        // 最后一次工具机会仍可调用已发现的函数，并对权限变化和剩余窗口重新校验。
        val matches =
            jsonArray(listOf(jsonObject("name" to "wait"), jsonObject("name" to "search_memory")))
        val turn = LLMToolTurn(
            "",
            listOf(LLMToolCall(ToolDiscovery.ID, "{}")),
            JsonArray(),
            "tool_calls",
            "model"
        )
        val history = listOf(
            LLMToolExchange(
                turn, listOf(
                    jsonObject(
                        "kind" to "success", "data" to jsonObject("tools" to matches)
                    )
                )
            )
        )
        val last = ToolDiscovery.select(tools, history, canDiscover = false) { true }
            .map { it.definition.name }
        assertEquals(1, last.count { it == "search_memory" })
        assertTrue("wait" in last && "lookup" in last && ToolDiscovery.ID !in last)
        assertEquals(
            initial,
            ToolDiscovery.select(
                tools,
                history
            ) { rows -> rows.none { it.definition.name == "wait" } })
        assertEquals(
            initial,
            ToolDiscovery.select(
                tools.filterNot { it.definition.name == "wait" },
                history
            ) { true })

        // 首轮配额不足以先发现再执行且全部设为按需时，直接回退声明可用工具，不能空手收尾。
        val allOnDemand = ToolRegistry(
            definitions.map { definition ->
                readTool(
                    if (definition.toolId == ToolDiscovery.ID) definition else definition.copy(
                        resident = false
                    )
                )
            }
        ).available { true }
        val directFallback =
            ToolDiscovery.select(allOnDemand, emptyList(), canDiscover = false) { true }
                .map { it.definition.name }
        assertEquals(definitions.size - 1, directFallback.size)
        assertTrue("wait" in directFallback && ToolDiscovery.ID !in directFallback)
    }

    /** 时区非法或主动时间不足时允许纠正，取消协程无需等待计时结束，等待后失效网页缓存。 */
    @Test
    fun timeToolsRespectZoneCancellationAndBudget(): Unit = runBlocking {
        val catalog = BuiltinToolRegistrations.catalog
        val clock = GetCurrentTimeTool(catalog.resolve("get_current_time", null))
        val wait = WaitTool(catalog.resolve("wait", null))
        suspend fun time(zone: String) =
            (clock.prepare(mContext, jsonObject("timezone" to zone)) as ToolAction.Read).execute()

        val utcResult = time(" UTC ") as ToolResult.Success
        val utc = utcResult.data
        assertEquals("UTC", utc["timezone"].asString)
        assertEquals(
            utc["date"].asString + "T" + utc["time"].asString + "Z",
            utc["datetime"].asString
        )
        assertTrue(utcResult.displaySummary?.contains("(UTC)") == true)
        assertTrue(time("Invalid/Zone") is ToolResult.RecoverableError)
        assertTrue(time("   ") is ToolResult.RecoverableError)

        // Schema 上限必须兼容默认工具超时策略，不能在默认策略下必然报错。
        val maxSeconds =
            wait.definition.parameters.properties.getValue("seconds").maximum!!.toLong()
        val defaultAvailable = (AgentPolicyLimits.ToolSeconds.storedDefault - 1_000L) / 1_000L
        assertTrue(maxSeconds <= defaultAvailable)

        // 通过和真实执行器相同的延迟动作触发取消，完成后刷新本轮网页缓存并产出摘要。
        suspend fun pause(millis: Long, reason: String? = null) = (wait.prepare(
            mContext.copy(availableMillis = millis),
            if (reason == null) jsonObject("seconds" to 1) else jsonObject(
                "seconds" to 1,
                "reason" to reason
            ),
        ) as ToolAction.Read).execute()
        assertTrue(pause(999) is ToolResult.RecoverableError)
        assertNull(withTimeoutOrNull(100) { pause(2000) })

        val session = WebToolSession()
        var loads = 0
        suspend fun readCached() = session.read("k", "https://example.invalid/job") {
            loads++
            ToolHttpPayload(
                status = 200,
                finalUrl = "https://example.invalid/job",
                contentType = "text/plain",
                text = "v$loads"
            )
        }
        assertEquals("v1", readCached().text)
        assertEquals("v1", readCached().text)
        val completed =
            withContext(session) { pause(2000, reason = "poll job") } as ToolResult.Success
        assertTrue(completed.data["completed"].asBoolean)
        assertEquals(1, completed.data["requested_seconds"].asInt)
        assertEquals("poll job · 1s", completed.displaySummary)
        assertEquals("v2", readCached().text)
    }

    @Test
    fun displayNameNeverChangesExecutionDigestButDefaultsDo() {
        val catalog = BuiltinToolRegistrations.catalog
        val original = catalog.resolve("search_memory", null).definition
        val displayOnly =
            catalog.resolve("search_memory", """{"displayName":"Renamed"}""").definition
        assertEquals(ToolRegistry.snapshot(original), ToolRegistry.snapshot(displayOnly))
        // 非空运行覆写修改展示名也不能中断等待，而默认值变化必须改变指纹。
        val first = catalog.resolve(
            "search_memory",
            """{"displayName":"A","defaults":{"limit":3}}"""
        ).definition
        val renamed = catalog.resolve(
            "search_memory",
            """{"displayName":"B","resident":false,"defaults":{"limit":3}}"""
        ).definition
        val changed = catalog.resolve(
            "search_memory",
            """{"displayName":"B","defaults":{"limit":4}}"""
        ).definition
        assertEquals(ToolRegistry.snapshot(first), ToolRegistry.snapshot(renamed))
        assertNotEquals(ToolRegistry.snapshot(first), ToolRegistry.snapshot(changed))
        assertEquals(AgentJson.digest("""{"defaults":{"limit":3}}"""), first.configurationDigest)
    }

    @Test
    fun defaultsAndArgumentsRemainIsolatedAcrossConcurrentCalls() = runBlocking {
        val schema = ToolSchema(
            ToolSchema.Type.Object,
            properties = mapOf("value" to ToolSchema(ToolSchema.Type.Integer, nullable = true))
        )
        val defaults = jsonObject("value" to 7)
        val tool = object : AbstractReadTool(EffectiveToolConfig(definition(schema), defaults)) {
            override suspend fun read(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolResult {
                yield()
                return ToolResult.Success(
                    arguments.deepCopy().also { arguments.addProperty("mutated", true) })
            }
        }
        defaults.addProperty("value", 99)
        val input = listOf(
            JsonObject(),
            jsonObject("value" to 3),
            JsonObject().apply { add("value", JsonNull.INSTANCE) })
        val digests = input.map { AgentJson.digest(AgentJson.canonical(it)) }
        val results = input.map { arguments ->
            async {
                (tool.prepare(
                    mContext,
                    arguments
                ) as ToolAction.Read).execute() as ToolResult.Success
            }
        }.awaitAll()
        assertEquals(7, results[0].data["value"].asInt)
        assertEquals(3, results[1].data["value"].asInt)
        assertTrue(results[2].data["value"].isJsonNull)
        assertEquals(digests, input.map { AgentJson.digest(AgentJson.canonical(it)) })
        assertFalse(input.any { it.has("mutated") })
    }

    @Test
    fun availabilitySeparatesRevocationFromMissingConfiguration() = runBlocking {
        var availability = ToolAvailabilityState.Ready
        val tool = object : AbstractAgentTool(
            EffectiveToolConfig(definition()),
            ToolAvailability { availability }) {
            override suspend fun createAction(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction =
                ToolAction.Read { ToolResult.Success(arguments) }
        }
        assertTrue(tool.isEnabled())
        availability = ToolAvailabilityState.Revoked
        assertFalse(tool.isEnabled())
        assertThrows(ToolAuthorizationRevokedException::class.java) {
            runBlocking {
                tool.prepare(
                    mContext,
                    JsonObject()
                )
            }
        }
        availability = ToolAvailabilityState.NeedsConfiguration
        assertTrue(tool.isEnabled())
        val failure = assertThrows(ToolPreparationException::class.java) {
            runBlocking {
                tool.prepare(
                    mContext,
                    JsonObject()
                )
            }
        }
        assertEquals("http_needs_configuration", failure.code)
    }

    @Test
    fun registryRefreshesOnlyOnVersionChangesAndRejectsStaleDigests() = runBlocking {
        var version = 0L
        var loads = 0
        val registry = ToolRegistry(emptyList(), mSource = {
            loads++
            listOf(readTool(definition().copy(description = "version/$version")))
        }, mConfigurationVersion = { version })
        registry.refresh()
        val old = registry.available { it.toolId == "test" }.single()
        repeat(10) { registry.refresh() }
        assertEquals(1, loads)

        // 契约变化后只能按新指纹取得已发布的处理器。
        version++
        registry.refresh()
        val latest = requireNotNull(registry.find("test"))
        assertEquals(2, loads)
        assertNotEquals(old.digest, latest.digest)
        assertNull(registry.find("test", old.digest))
        assertEquals(latest, registry.find("test", latest.digest))

        // 整库替换后，即使版本号相同也要重新加载动态工具。
        registry.clear()
        assertNull(registry.find("test"))
        registry.refresh()
        assertEquals(3, loads)
        assertEquals(latest.digest, registry.find("test")?.digest)
    }

    @Test
    fun oneRegistrationSupportsGenericDefaultsOrderingAndCollisionChecks() {
        val schema = ToolSchema(
            ToolSchema.Type.Object,
            properties = mapOf(
                "precision" to ToolSchema(
                    ToolSchema.Type.Integer,
                    minimum = 1.0,
                    maximum = 8.0
                )
            )
        )
        val spec = ToolSpecification(
            "new_read", ToolPromptSpec("Custom read", schema), ToolGroup.Utility,
            editableDefaults = listOf(
                EditableDefaultSpec(
                    "precision",
                    JsonPrimitive(2),
                    R.string.tool_settings_default_limit
                )
            )
        )
        val registration = ToolRegistration(
            spec,
            -1,
            R.string.agent_step_tools,
            { config, _ -> readTool(config.definition) })
        val catalog = ToolCatalog(BuiltinToolRegistrations.entries.reversed() + registration)
        assertEquals("new_read", catalog.registrations.first().specification.toolId)
        assertTrue("new_read" in catalog.defaultToolIds)
        assertTrue("new_read" in catalog.reservedNames)
        assertEquals(
            5,
            catalog.resolve(
                "new_read",
                """{"defaults":{"precision":5}}"""
            ).defaults["precision"].asInt
        )
        assertThrows(ToolConfigValidationException::class.java) {
            catalog.resolve(
                "new_read",
                """{"defaults":{"precision":9}}"""
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolCatalog(
                listOf(
                    registration,
                    registration
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolRegistry(
                listOf(
                    readTool(definition()),
                    readTool(definition())
                )
            )
        }
    }

    /** 注册顺序不影响重名工具的别名，未冻结的远端工具不能参与发现。 */
    @Test
    fun externalNameCollisionsKeepBothIdentitiesAndFrozenGrants(): Unit = runBlocking {
        val handlers = listOf("http.one", "mcp.two").map {
            readTool(definition().copy(toolId = it, name = "lookup", external = true))
        }
        val first = ToolRegistry(handlers).available { true }
        val second = ToolRegistry(handlers.reversed()).available { true }
        assertEquals(2, first.map { it.definition.name }.distinct().size)
        assertEquals(
            first.associate { it.definition.toolId to it.digest },
            second.associate { it.definition.toolId to it.digest })
        val frozen = first.associate { it.definition.toolId to it.digest }
        val onlyHttp = ToolDiscovery.catalog(first, frozen + ("mcp.two" to "changed"))
        assertEquals("http.one", onlyHttp.single().definition.toolId)
        val onlyMcp = ToolDiscovery.catalog(first, frozen - "http.one")
        assertEquals("mcp.two", onlyMcp.single().definition.toolId)
        val all = ToolDiscovery.catalog(first, frozen)
        assertEquals(2, all.size)
    }

    /** 不提供发现器时两个来源共用四个位置，大契约不会挤掉后续能放下的候选。 */
    @Test
    fun externalToolsShareDirectBudgetRegardlessOfTransport(): Unit = runBlocking {
        suspend fun selected(protocols: List<String>): List<String> {
            val handlers = protocols.mapIndexed { i, prefix ->
                readTool(
                    definition().copy(
                        toolId = "$prefix.$i",
                        name = "lookup_$i",
                        external = true
                    )
                )
            }
            val rows = ToolRegistry(handlers.reversed()).available { true }
            val catalog =
                ToolDiscovery.catalog(rows, rows.associate { it.definition.toolId to it.digest })
            return ToolDiscovery.select(catalog, emptyList()) { candidate ->
                candidate.none { it.definition.name == "lookup_0" }
            }.map { it.definition.name }
        }

        val expected = (1..4).map { "lookup_$it" }
        assertEquals(expected, selected(List(6) { "http" }))
        assertEquals(expected, selected(List(6) { "mcp" }))
        assertEquals(expected, selected(List(6) { if (it % 2 == 0) "mcp" else "http" }))
    }

    @Test
    fun policyOverridesRetainOptInAndInheritNewToolDefaults() {
        val defaults = setOf("read_memory", "search_chat", "new_read")
        val prior = """{"search_chat":false,"http.saved":true,"unknown":false}"""
        assertEquals(
            setOf("read_memory", "new_read", "http.saved"),
            AgentPolicyValidator.enabledTools(prior, defaults),
        )
        val edited = AgentPolicyValidator.updateToolOverrides(
            raw = prior,
            visibleIds = setOf(
                "read_memory",
                "search_chat",
                "new_read",
                "requires_opt_in",
                "http.new"
            ),
            enabledIds = setOf("search_chat", "new_read", "requires_opt_in"),
            defaultToolIds = defaults,
        )
        assertEquals(
            mapOf(
                "http.saved" to true,
                "unknown" to false,
                "read_memory" to false,
                "requires_opt_in" to true,
                "http.new" to false,
            ),
            AgentPolicyValidator.toolOverrides(edited),
        )
        assertEquals(
            setOf("search_chat", "new_read", "requires_opt_in", "http.saved"),
            AgentPolicyValidator.enabledTools(edited, defaults),
        )
    }

    @Test
    fun configurationTypesAreRejectedWithoutGsonCoercion() {
        // 畸形字符串、布尔、整数与映射形状统一走配置错误，不能漏出原生 Gson 异常。
        listOf(
            """{"url":[]} """, """{"method":1}""", """{"timeoutMillis":"3000"}""",
            """{"maxResponseBytes":1.5}""", """{"headers":false}""", """{"credentialRef":{}}"""
        ).forEach { raw ->
            assertThrows(ToolConfigValidationException::class.java) {
                HttpToolConfigCodec.connection(
                    raw
                )
            }
        }
        listOf(
            """{"bindings":{}}""", """{"body":[]}""", """{"responsePath":3}""",
            """{"bindings":[{"argument":1,"target":"query","path":"q"}]}"""
        ).forEach { raw ->
            assertThrows(ToolConfigValidationException::class.java) {
                HttpToolConfigCodec.mapping(
                    raw
                )
            }
        }
        val id = "12345678-1234-1234-1234-123456789abc"
        val base =
            ToolConfigCodec.parse("""{"name":"custom","parameters":{"type":"object","properties":{}}}""")
        listOf("kind", "description", "enabled", "mapping", "connectionId").forEach { key ->
            val malformed = base.deepCopy().apply { add(key, JsonArray()) }
            assertThrows(ToolConfigValidationException::class.java) {
                ToolConfigCodec.toolDraft(malformed, id)
            }
        }
        assertThrows(ToolPreparationException::class.java) {
            ToolInputParser.parse(
                """{"x":1,"x":2}""",
                definition().parameters
            )
        }
    }

    @Test
    fun htmlExtractionDropsHiddenBlocksAndNormalizesText() {
        val extractor = SanitizingHtmlTextExtractor { html ->
            html.replace(Regex("<[^>]*>"), "").replace("&amp;", "&")
        }
        val result =
            extractor.extract("<HEAD>secret</HEAD><p>Hello &amp; world</p><SCRIPT type='x'>bad()</SCRIPT>\r\n\r\n\r\n  tail\uFFFC<style>hidden</style><iframe>private</iframe>")
        assertEquals("Hello & world\n\n tail", result)
        assertEquals("visible", extractor.extract("visible<script>unterminated"))
        assertEquals(
            "body",
            extractor.extract("<template>hidden</template><svg>shape</svg><noscript>fallback</noscript>body")
        )
    }

    /** 提案在检查点中往返后保持值相等，缺失的记忆引用不能变成新建操作。 */
    @Test
    fun localProposalCodecPreservesCheckpointsAndRejectsIncompleteReferences() {
        // 模拟 CheckpointCipher 使用 JsonParser 反序列化出的 LazilyParsedNumber 节点，验证强类型值语义一致。
        val rollback = MemoryRollbackIdentity(
            uuid = "mem-uuid-1",
            source = MemoryRollbackSource(headRevision = 5L, retainedRevisionId = 42L),
        )
        val promote = MemoryProposal.Promote(
            proposalId = "inv-1",
            target = MemoryRef(MemoryTable.Group, 12L),
            expectedRevision = 4L,
            evidenceQuote = "quote",
            evidence = ProposalEvidenceRef(sourceMessageId = 99L, sourceFingerprint = "fp-99"),
            rollbackSource = rollback,
            dependsOn = "inv-0",
        )
        val reparsedPromote =
            JsonParser.parseString(LocalProposalCodec.encode(promote).toString()).asJsonObject
        assertEquals(promote, LocalProposalCodec.decode(reparsedPromote))

        val upsert = MemoryProposal.Upsert(
            proposalId = "inv-2",
            body = "Prefers tea",
            kind = MemoryKind.preference,
            visibility = MemoryVisibility.Private,
        )
        val reparsedUpsert =
            JsonParser.parseString(LocalProposalCodec.encode(upsert).toString()).asJsonObject
        assertEquals(upsert, LocalProposalCodec.decode(reparsedUpsert))

        // 工具允许传入编码文本，检查点仅保存解析后的值和删除操作。
        val changes = JsonParser.parseString(
            """[{"path":["location"],"value_json":"\"tower\""},{"path":["time"]}]"""
        ).asJsonArray
        val scene = SceneUpdateProposal(
            proposalId = "inv-3",
            expectedRevision = 2L,
            changes = LocalProposalCodec.parseSceneChanges(changes),
        )
        val savedScene = LocalProposalCodec.encode(scene)
        val decodedScene = LocalProposalCodec.decode(savedScene) as SceneUpdateProposal
        assertEquals(
            listOf(
                SceneStateChange(listOf("location"), JsonPrimitive("tower")),
                SceneStateChange(listOf("time"), null),
            ),
            decodedScene.changes,
        )
        savedScene.add("changes", changes)
        assertThrows(IllegalArgumentException::class.java) { LocalProposalCodec.decode(savedScene) }

        // 自定义提案往返时保留扩展字段，不把外框字段重复混入 payload。
        val custom = CustomProposal(
            operation = "custom_note",
            proposalId = "inv-4",
            evidence = ProposalEvidenceRef(sourceMessageId = 7L, sourceFingerprint = "fp-7"),
            payload = jsonObject("tag" to "quest", "evidence" to "found key"),
        )
        val reparsedCustom =
            JsonParser.parseString(LocalProposalCodec.encode(custom).toString()).asJsonObject
        assertEquals(custom, LocalProposalCodec.decode(reparsedCustom))

        // 缺少表名或非法主键的记忆提案必须在编解码边界明确失败。
        assertThrows(IllegalArgumentException::class.java) {
            LocalProposalCodec.decode(
                jsonObject(
                    "operation" to "upsert_memory",
                    "proposalId" to "inv-bad",
                    "memoryId" to 1L,
                    "body" to "text",
                    "kind" to "fact",
                )
            )
        }
    }

    /** 确认详情编解码保留外部参数原文并过滤结构化字段，避免展示层硬编码协议键。 */
    @Test
    fun confirmationDetailsCodecRoundTripsExternalAndPromotionPayloads() {
        // 验证外部调用参数按长度上限截断且字符串保持原文。
        val rawArgs = jsonObject(
            "query" to "plain text",
            "limit" to 5,
            "longKey".repeat(20) to "v".repeat(300),
        )
        val external = ToolConfirmationDetailsCodec.fromExternalArguments(
            toolName = "search_web",
            destinationHost = "example.com",
            arguments = rawArgs,
        )
        val decodedExternal =
            ToolConfirmationDetailsCodec.decodeExternal(
                ToolConfirmationDetailsCodec.encodeExternal(
                    external
                )
            )
        assertEquals("search_web", decodedExternal.toolName)
        assertEquals("example.com", decodedExternal.destinationHost)
        assertEquals("plain text", decodedExternal.parameters.first { it.first == "query" }.second)
        assertTrue(decodedExternal.parameters.all { it.first.length <= 100 && it.second.length <= 250 })

        // 验证记忆提升确认详情往返及非提升操作过滤，且附加说明排除已结构化展示字段。
        val promotion = MemoryPromotionDetails(
            targetName = "Alice",
            targetId = 3L,
            personaName = "Traveler",
            personaId = null,
            excerpt = "Met at the harbor",
            truncated = true,
            totalLength = 1200,
        )
        val encodedPromotion = ToolConfirmationDetailsCodec.encodePromotion(promotion).apply {
            addProperty("customNote", "extra")
        }
        assertEquals(promotion, ToolConfirmationDetailsCodec.decodePromotion(encodedPromotion))
        assertEquals(
            "extra",
            ToolConfirmationDetailsCodec.extraDetailsText(encodedPromotion, excludeExcerpt = true)
        )
        assertNull(ToolConfirmationDetailsCodec.decodePromotion(jsonObject("operation" to "upsert_memory")))
    }

    private fun definition(schema: ToolSchema = ToolSchema(ToolSchema.Type.Object)) =
        AgentToolDefinition(
            "test",
            "test",
            1,
            "Read",
            schema,
            ToolEffect.ReadOnly,
            parallelSafe = true
        )

    private fun readTool(
        definition: AgentToolDefinition,
        discoveryTerms: List<String> = emptyList(),
    ): AgentTool =
        object :
            AbstractReadTool(EffectiveToolConfig(definition, discoveryTerms = discoveryTerms)) {
            override suspend fun read(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolResult = ToolResult.Success(arguments)
        }
}
