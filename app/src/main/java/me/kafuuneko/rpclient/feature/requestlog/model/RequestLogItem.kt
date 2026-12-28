package me.kafuuneko.rpclient.feature.requestlog.model

import me.kafuuneko.rpclient.libs.room.model.LLMRequestLogOverview

/** 请求日志列表展示模型，只保存固定长度预览；完整 JSON 在用户操作时按 ID 加载。 */
data class RequestLogItem(
    /** 当前记录或列表项的唯一标识。 */
    val id: Long,
    /** 供界面展示或持久化的标题。 */
    val title: String,
    /** 保留原始排序键，展示时间不参与分页。 */
    val createTime: Long,
    val protocolName: String,
    val isStreaming: Boolean,
    /** 限制长度的请求预览。 */
    val requestPreview: String,
    /** 限制长度的响应预览。 */
    val responsePreview: String
)

/** 将数据库日志实体转换为列表展示项模型。 */
internal fun LLMRequestLogOverview.toUiModel(): RequestLogItem {
    return RequestLogItem(
        id = id,
        title = "$providerName / $model",
        createTime = createTime,
        protocolName = protocol.name,
        isStreaming = isStreaming,
        requestPreview = requestPreview,
        responsePreview = responsePreview,
    )
}
