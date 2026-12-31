package me.kafuuneko.rpclient.libs.agent.runtime

import java.io.IOException
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.libs.agent.tool.longArgument
import me.kafuuneko.rpclient.libs.search.SearchCursor
import me.kafuuneko.rpclient.libs.search.SearchEngineKind
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 聊天搜索工具的分页游标边界。
 * - 按实际排序字段的整数宽度校验，避免溢出后定位到其他消息。
 * - 保留索引版本、引擎与会话，交给检索层复核。
 */
internal object ChatSearchCursorCodec {
    /**
     * 解析模型回传的完整游标，任一字段非法时拒绝续读。
     * @param raw 上一页返回的游标文本。
     * @return 带索引和会话身份的排序锚点。
     * @throws ToolPreparationException 游标损坏或整数超出目标类型范围。
     */
    fun decode(raw: String): SearchCursor = try {
        val value = AgentJson.parse(raw).asJsonObject
        // 字段缺失也不能使用默认锚点，否则会重复读取或跳过命中项。
        SearchCursor(
            revision = requireNotNull(value.longArgument("revision")) { "Missing cursor revision" },
            phase = requireNotNull(value.intArgument("phase")) { "Missing cursor phase" },
            time = requireNotNull(value.longArgument("time")) { "Missing cursor time" },
            kind = requireNotNull(value.intArgument("kind")) { "Missing cursor kind" },
            id = requireNotNull(value.longArgument("id")) { "Missing cursor id" },
            sourceId = requireNotNull(value.longArgument("sourceId")) { "Missing cursor sourceId" },
            engine = SearchEngineKind.valueOf(value["engine"].asString),
            session = value["session"].asString.also { require(it.isNotBlank()) { "Missing search session" } },
        )
    } catch (_: RuntimeException) {
        // 错误提示不回显原游标中的本地标识。
        throw ToolPreparationException(
            ToolErrorCode.INVALID_TOOL_ARGUMENTS,
            "Invalid search cursor"
        )
    } catch (_: IOException) {
        throw ToolPreparationException(
            ToolErrorCode.INVALID_TOOL_ARGUMENTS,
            "Invalid search cursor"
        )
    }

    /**
     * 按既有工具协议保存下一页位置。
     * @param cursor 检索引擎生成的锚点。
     * @return 供模型原样回传的游标文本。
     */
    fun encode(cursor: SearchCursor): String = jsonObject(
        "revision" to cursor.revision,
        "phase" to cursor.phase,
        "time" to cursor.time,
        "kind" to cursor.kind,
        "id" to cursor.id,
        "sourceId" to cursor.sourceId,
        "engine" to cursor.engine.name,
        "session" to cursor.session,
    ).toString()
}
