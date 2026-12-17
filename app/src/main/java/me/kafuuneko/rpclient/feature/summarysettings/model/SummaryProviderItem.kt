package me.kafuuneko.rpclient.feature.summarysettings.model

import me.kafuuneko.rpclient.libs.room.entity.LLMProvider

/** 摘要专用模型下拉列表使用的轻量化模型配置条目。 */
data class SummaryProviderItem(
    val id: Long,
    val name: String,
    val isEnabled: Boolean,
)

/** 将数据库模型实体映射为摘要模型选择项。 */
internal fun LLMProvider.toSummaryProviderItem(): SummaryProviderItem {
    return SummaryProviderItem(
        id = id,
        name = name,
        isEnabled = isEnabled,
    )
}
