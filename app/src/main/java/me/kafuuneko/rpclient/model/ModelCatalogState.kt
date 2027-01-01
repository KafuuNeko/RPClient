package me.kafuuneko.rpclient.model

import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel

/** 模型目录查询的生命周期与可渲染结果。 */
sealed class ModelCatalogState {
    data object Idle : ModelCatalogState()

    data object Loading : ModelCatalogState()

    data class Loaded(
        /** 本次连接查询得到的完整目录。 */
        val models: List<LLMAvailableModel>
    ) : ModelCatalogState()

    data class Failed(
        /** 导致当前失败状态的已分类异常。 */
        val failure: LLMModelCatalogFailure
    ) : ModelCatalogState()
}

/**
 * 从原始目录中查找模型，清空关键词即可恢复全部条目。
 *
 * @param query 用户输入的模型标识或显示名称片段。
 * @return 忽略大小写匹配的模型，保持原有顺序。
 */
internal fun List<LLMAvailableModel>.filterForSearch(
    query: String,
): List<LLMAvailableModel> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isBlank()) return this
    return filter { model ->
        model.id.contains(other = normalizedQuery, ignoreCase = true)
            || model.displayName.contains(other = normalizedQuery, ignoreCase = true)
    }
}
