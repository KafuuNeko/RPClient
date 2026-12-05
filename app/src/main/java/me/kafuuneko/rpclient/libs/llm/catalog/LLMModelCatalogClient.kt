package me.kafuuneko.rpclient.libs.llm.catalog

import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit

/**
 * 查询当前模型配置凭据可访问的模型目录。
 *
 * 该能力与文本生成分离，因为部分兼容网关只实现生成接口，不提供模型列表端点。
 */
interface LLMModelCatalogClient {
    /** @return 当前凭据可访问的模型目录。 */
    suspend fun listModels(): List<LLMAvailableModel>

    /**
     * 查询指定模型的上下文上限。
     * @param modelId 生成请求使用的模型 ID。
     * @return 该模型的上限信息，服务未提供时为空。
     */
    suspend fun detectContextLimit(modelId: String): LLMModelContextLimit? {
        return listModels().firstOrNull { it.id == modelId }?.contextLimit
    }
}
