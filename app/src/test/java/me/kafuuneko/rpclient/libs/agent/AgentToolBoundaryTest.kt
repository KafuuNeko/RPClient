package me.kafuuneko.rpclient.libs.agent

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.runtime.ChatSearchCursorCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolInvocationCheckpointCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.builtin.memory.parseMemoryRefOrNull
import me.kafuuneko.rpclient.libs.agent.tool.builtin.page
import me.kafuuneko.rpclient.libs.agent.tool.builtin.time.WaitTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.agent.tool.proposal.CustomProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本地工具的定宽整数、提案恢复、授权回执及聚合副作用回归。 */
class AgentToolBoundaryTest {
    private val mContext = ToolExecutionContext(
        AgentExecutionToken(ConversationRef.Single(1), "run", "history", 0),
        stepId = 1,
        invocationId = "call",
        characterId = 1,
        personaId = 1,
    )

    /** 同一大整数可传递给外部工具，但不能截断后命中本地记忆。 */
    @Test
    fun memoryIdsMustFitWithoutRestrictingExternalIntegers() {
        val raw = """{"memoryId":18446744073709551617,"table":"Chat"}"""
        val schema = ToolSchema(
            type = ToolSchema.Type.Object,
            properties = mapOf(
                "memoryId" to ToolSchema(ToolSchema.Type.Integer),
                "table" to ToolSchema(ToolSchema.Type.String),
            ),
        )
        // 通用解析保留大整数，只有本地主键投影才拒绝越界。
        val parsed = ToolInputParser.parse(raw, schema)
        assertEquals("18446744073709551617", parsed["memoryId"].asString)
        assertNull(parseMemoryRefOrNull(parsed))
        for (invalid in listOf("1.5", "\"1\"", "true", "[1]", "0", "-1")) {
            parsed.add("memoryId", AgentJson.parse(invalid))
            assertNull(parseMemoryRefOrNull(parsed))
        }
        // 合法的整数表示不应因使用小数或指数记法而丢失。
        parsed.add("memoryId", AgentJson.parse("1.00e0"))
        assertEquals(MemoryRef(MemoryTable.Chat, 1L), parseMemoryRefOrNull(parsed))
        parsed.addProperty("memoryId", Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, parseMemoryRefOrNull(parsed)?.id)
    }

    /** 越界偏移与条数不能回绕到有效分页，等待工具也不能把超大参数当成短等待。 */
    @Test
    fun overflowDoesNotRestartPagesOrScheduleWaits(): Unit = runBlocking {
        val wait = WaitTool(BuiltinToolRegistrations.catalog.resolve("wait", null))
        for (number in listOf("4294967296", "1.5", "18446744073709551617")) {
            val invalid = AgentJson.parse(number)
            // 分页工具把准备错误交给统一的读取错误映射器。
            for (field in listOf("offset", "limit")) {
                val error = assertThrows(ToolPreparationException::class.java) {
                    page(listOf(JsonObject()), jsonObject(field to invalid), mContext)
                }
                assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
            }
            // 直接执行本地动作，覆盖绕过前置 Schema 校验的手工调用。
            val action = wait.prepare(mContext, jsonObject("seconds" to invalid)) as ToolAction.Read
            val result = action.execute() as ToolResult.RecoverableError
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, result.code)
        }
    }

    /** 游标中的排序阶段按 Int 读取，不能只验证它能否装入 Long。 */
    @Test
    fun chatCursorRejectsWrappedSortKeys() {
        val cursor = jsonObject(
            "revision" to 3, "phase" to 1, "time" to 10, "kind" to 1, "id" to 7,
            "sourceId" to 8, "engine" to "Fts", "session" to "chat",
        )
        // 合法游标应能原样续读，分别对排序键和主键构造低位相同的无效值。
        val valid = ChatSearchCursorCodec.decode(cursor.toString())
        assertEquals(valid, ChatSearchCursorCodec.decode(ChatSearchCursorCodec.encode(valid)))
        for (key in listOf("phase", "kind", "sourceId")) {
            val malformed = cursor.deepCopy()
            malformed.add(
                key,
                AgentJson.parse(if (key == "sourceId") "18446744073709551617" else "4294967297")
            )
            val error = assertThrows(ToolPreparationException::class.java) {
                ChatSearchCursorCodec.decode(malformed.toString())
            }
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
        }
    }

    /** 检查点恢复必须拒绝目标、版本和证据上的非精确数值。 */
    @Test
    fun checkpointRejectsLossyIdentityRevisionAndEvidence() {
        val raw = jsonObject(
            "operation" to "upsert_memory", "proposalId" to "update",
            "table" to "Chat", "memoryId" to 1, "expectedRevision" to 2,
            "kind" to "fact", "body" to "tea", "sourceMessageId" to 3,
            "rollbackSource" to jsonObject(
                "uuid" to "memory",
                "headRevision" to 4,
                "retainedRevisionId" to 5
            ),
        )
        // 与实际解密路径一致，使用 Gson 重新解析后的数字节点。
        val fields = listOf(
            "memoryId",
            "expectedRevision",
            "sourceMessageId",
            "headRevision",
            "retainedRevisionId"
        )
        for (key in fields) {
            for (invalid in listOf("18446744073709551617", "1.5", "\"1\"", "false")) {
                val malformed = raw.deepCopy()
                val parent =
                    if (raw.has(key)) malformed else malformed.getAsJsonObject("rollbackSource")
                parent.add(key, JsonParser.parseString(invalid))
                assertThrows(IllegalArgumentException::class.java) {
                    LocalProposalCodec.decode(
                        malformed
                    )
                }
            }
        }
        // 正常回滚依据仍能恢复，避免无条件拒绝修改提案。
        val valid = LocalProposalCodec.decode(raw) as MemoryProposal.Upsert
        assertEquals(5L, valid.rollbackSource?.source?.retainedRevisionId)
    }

    /** 非法受众不能降级为共享，目标与乐观版本也必须同时出现或同时缺省。 */
    @Test
    fun upsertRequiresKnownVisibilityAndPairedTargetRevision() {
        val create = jsonObject(
            "operation" to "upsert_memory", "proposalId" to "new", "kind" to "fact", "body" to "tea"
        )
        // 未识别的受众和不完整的修改身份都不能还原成新建提案。
        val malformed = listOf(
            create.deepCopy().apply { addProperty("visibility", "invalid") },
            create.deepCopy().apply { addProperty("visibility", true) },
            create.deepCopy().apply {
                addProperty("table", "Chat")
                addProperty("memoryId", 1L)
            },
            create.deepCopy().apply { addProperty("expectedRevision", 0L) },
        )
        malformed.forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) { LocalProposalCodec.decode(raw) }
        }
    }

    /** 自定义载荷的同名字段不能改写操作、去重标识或证据，同时保留旧版平铺记录。 */
    @Test
    fun customPayloadNeverBecomesInvocationMetadata() {
        val payload = jsonObject(
            "operation" to "pin", "proposalId" to "business", "sourceMessageId" to 42L,
            "sourceFingerprint" to "local", "payload" to jsonObject("text" to "note"),
        )
        // 有无历史证据都不应被业务载荷污染，嵌套节点优先于根上的扩展字段。
        val evidence = ProposalEvidenceRef(7L, "original")
        for (ref in listOf(null, evidence)) {
            val proposal = CustomProposal("custom_note", "invocation", ref, payload)
            val encoded = LocalProposalCodec.encode(proposal)
            assertEquals(payload, encoded.getAsJsonObject("payload"))
            encoded.addProperty("legacy", "ignore")
            val decoded =
                LocalProposalCodec.decode(JsonParser.parseString(encoded.toString()).asJsonObject)
            assertEquals(proposal, decoded)
        }
        // 已有检查点没有独立对象时只回收非保留字段。
        val legacy = jsonObject(
            "operation" to "custom_note", "proposalId" to "old", "sourceMessageId" to 7L,
            "sourceFingerprint" to "original", "tag" to "quest", "payload" to "flat",
        )
        val flat = jsonObject("tag" to "quest", "payload" to "flat")
        assertEquals(
            CustomProposal("custom_note", "old", evidence, flat),
            LocalProposalCodec.decode(legacy)
        )
        legacy.remove("payload")
        flat.remove("payload")
        assertEquals(
            CustomProposal("custom_note", "old", evidence, flat),
            LocalProposalCodec.decode(legacy)
        )
    }

    /** 回放保留写入性质与提案，拒绝回执不能附带待提交写入。 */
    @Test
    fun invocationEnvelopePreservesWriteAndSeparatesDeclineFromAnswer() {
        val codec = ToolInvocationCheckpointCodec
        val proposal = MemoryProposal.Invalidate("inv", MemoryRef(MemoryTable.Chat, 8L), 3L)
        val staged = ToolResult.Success(jsonObject("staged" to true), ToolWriteDisposition.Proposed)
        val raw =
            codec.encode(ToolResultCodec.encode(staged), writesMemory = true, proposal = proposal)
        val saved = JsonParser.parseString(raw.toString()).asJsonObject
        assertTrue(codec.writesMemory(saved))
        assertEquals(proposal, codec.decodeProposal(saved))
        assertEquals(staged, codec.decodeResult(saved))
        // 旧版拒绝记录仅有结果，不能据此推断任何写入授权。
        val declined = jsonObject(
            "result" to jsonObject(
                "kind" to "recoverable_error",
                "code" to "user_declined"
            )
        )
        assertTrue(codec.isDeclined(declined))
        assertFalse(codec.isDeclined(jsonObject("result" to JsonNull.INSTANCE)))
        assertThrows(IllegalArgumentException::class.java) {
            codec.writesMemory(saved.deepCopy().apply { addProperty("writesMemory", "false") })
        }
        assertEquals(ToolErrorCode.USER_DECLINED, codec.errorCode(declined))
        assertFalse(
            codec.isDeclined(
                declined.deepCopy().apply { add("proposal", JsonNull.INSTANCE) })
        )
        assertThrows(IllegalArgumentException::class.java) { codec.writesMemory(declined) }
        // 回答替换结果时保留原信封的扩展字段，不改变尚在等待的快照。
        val waiting = codec.encode(
            ToolResultCodec.encode(ToolResult.AwaitingUser("Where?")),
            writesMemory = false
        )
        waiting.addProperty("extension", "keep")
        val answered = codec.withAnswer(waiting, answer = "Home", published = true)
        assertEquals("keep", answered["extension"].asString)
        assertFalse(codec.writesMemory(answered))
        assertTrue(codec.decodeResult(waiting) is ToolResult.AwaitingUser)
        assertEquals(
            jsonObject("answer" to "Home", "published" to true),
            (codec.decodeResult(answered) as ToolResult.Success).data
        )
    }

    /** 聚合读写性质来自实际成功来源，错误占位与未知来源不得推断为只读。 */
    @Test
    fun searchEffectRequiresARecognizedSuccessfulSource() {
        val read = WebSearchPlan.Source("get", "a", "digest", 1, automatic = true, read = true)
        val write = read.copy(key = "post", id = "b", automatic = false, read = false)
        val plan = WebSearchPlan("search", listOf(read, write))
        fun result(source: String?) =
            ToolResultCodec.encode(ToolResult.Success(jsonObject("source" to source)))
        // 有效来源以冻结计划为准，缺失或错误回执交由调用方保守处理。
        assertEquals(ToolEffect.ReadOnly, plan.resolvedEffect(result("get")))
        assertEquals(ToolEffect.ExternalWrite, plan.resolvedEffect(result("post")))
        assertNull(plan.resolvedEffect(result(null)))
        assertNull(plan.resolvedEffect(result("unknown")))
        assertNull(plan.resolvedEffect(result("post").apply {
            addProperty(
                "kind",
                "recoverable_error"
            )
        }))
        assertNull(plan.resolvedEffect(result("get").apply { add("data", JsonNull.INSTANCE) }))
    }
}
