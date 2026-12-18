package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.ExternalRequestPlan
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/**
 * 无会话身份的 HTTP 调用器，运行工具与手工测试共用请求规划及结果映射。
 * - 凭据正文仅在执行闭包内读取。
 * - 公网读取始终隔离认证与私网许可，不借用模型 Provider 权限。
 */
class HttpToolInvoker(
    private val mCredentials: ToolCredentialRepository,
    private val mHttp: ToolHttpEngine,
    private val mHtml: HtmlTextExtractor,
) {
    /**
     * 在读取本机凭据之前校验本次请求的目标。
     *
     * @param tool 需要核验配置的工具定义。
     * @param connection 工具绑定的连接，未绑定时为空。
     * @param arguments 此次调用的结构化参数。
     * @return 固定目标与本次调用的参数摘要，规划本身不产生网络 IO。
     */
    fun plan(
        tool: ToolDefinition,
        connection: ToolConnection?,
        arguments: JsonObject
    ): ExternalRequestPlan {
        // 确认卡从本次调用的参数读取目标，执行闭包复用同一组参数。
        val config = connection?.let { HttpToolConfigCodec.connection(it.configJson) }
        val url =
            if (tool.kind == HttpToolKind.ReadUrl) arguments["url"].asString else config?.url.orEmpty()
        if (url.isBlank()) throw ToolPreparationException(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
        // 拦截旧参数或手工测试传入的页偏移，派发前失败不会产生结果未知的写入。
        if (config != null && config.method !in ToolHttpMethod.reads && arguments.has("page_offset")) {
            throw ToolPreparationException(ToolErrorCode.HTTP_INVALID_CURSOR)
        }
        val host = try {
            ToolNetworkPolicy.url(url).host
        } catch (error: ToolHttpException) {
            throw ToolPreparationException(error.code)
        }
        val reader = if (tool.kind == HttpToolKind.ReadUrl) WebPageReader.parse(arguments) else null
        return ExternalRequestPlan(host, arguments) { execute(tool, connection, arguments, reader) }
    }

    /** 仅在当前工具和运行均相同的情况下复用无认证响应，元数据探测始终重新请求。 */
    private suspend fun readPage(
        tool: ToolDefinition,
        url: String,
        reader: WebPageReader
    ): ToolResult {
        val session = currentCoroutineContext()[WebToolSession] ?: WebToolSession()
        suspend fun fetch() = mHttp.execute(
            config = HttpToolConnection(url), query = emptyMap(), body = null,
            readUrl = true, metadataOnly = reader.metadataOnly,
        )

        val payload = if (reader.metadataOnly) fetch() else session.read(
            ToolConfigCodec.definition(tool, null).configurationDigest, url, ::fetch
        )
        return reader.render(payload, session, mHtml)
    }

    /** 按已校验的配置执行一次请求，只有只读方法允许重发原请求获取本地分页。 */
    private suspend fun execute(
        tool: ToolDefinition,
        connection: ToolConnection?,
        arguments: JsonObject,
        reader: WebPageReader?,
    ): ToolResult {
        try {
            val offset = arguments["page_offset"]?.asInt ?: 0
            // read_url 永远创建无认证公网连接，不能继承局域网白名单或 Provider 密钥。
            if (reader != null) {
                return readPage(tool, arguments["url"].asString, reader)
            }
            // 读取绑定的连接配置与本机加密凭据，按结构化映射拼装 Query 与 JSON 请求体。
            val config = connection?.let { HttpToolConfigCodec.connection(it.configJson) }
                ?: return ToolResult.RecoverableError(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
            if (config.url.isBlank()) return ToolResult.RecoverableError(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
            val secret = config.credentialRef?.let { mCredentials.read(it) }
            val mapping = HttpToolConfigCodec.mapping(tool.mappingJson)
            val body = mapping.body.deepCopy()
            val query = mutableMapOf<String, String>()
            mapping.bindings.forEach { binding ->
                val value = ToolJsonPointer.read(arguments, binding.argument) ?: return@forEach
                if (binding.target == ToolBindingTarget.Body) {
                    ToolJsonPointer.assign(body, binding.path, value)
                } else if (!value.isJsonNull) {
                    require(value.isJsonPrimitive) { "Query binding must be a scalar" }
                    query[binding.path] = value.asString
                }
            }
            // DELETE 在未配置静态请求体与 body 绑定时不主动附带空 JSON，避免被严格服务端拒绝。
            val hasExplicitBody =
                mapping.body.size() > 0 || mapping.bindings.any { it.target == ToolBindingTarget.Body }
            val bodyPayload = when {
                config.method in ToolHttpMethod.requiresBody -> body.toString()
                config.method == ToolHttpMethod.Delete && hasExplicitBody -> body.toString()
                else -> null
            }
            val payload = mHttp.execute(
                config,
                query,
                bodyPayload,
                secret,
                webSearch = mapping.searchMode != SearchMode.None
            )
            val result = HttpToolResultCodec.map(
                payload, mapping, offset, method = config.method,
            )
            if (result is ToolResult.Success) result.data.addProperty("httpStatus", payload.status)
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: ToolHttpException) {
            return ToolResult.RecoverableError(error.code)
        } catch (_: Exception) {
            return ToolResult.RecoverableError(ToolErrorCode.HTTP_INVALID_MAPPING)
        }
    }

}
