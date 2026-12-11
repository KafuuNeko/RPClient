package me.kafuuneko.rpclient.libs.llm.catalog

import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig

/**
 * 使用未保存的模型配置草稿查询远端模型目录。
 *
 * 查询结果只交给当前页面渲染，不写入 Room 或生成请求日志。
 */
class LLMModelCatalogRepository(
    private val mClientFactory: LLMModelCatalogClientFactory,
    private val mImageCapabilities: ImageInputCapabilityResolver,
    private val mToolCapabilities: ToolCallingCapabilityResolver = ToolCallingCapabilityResolver()
) {
    /**
     * 从当前编辑草稿读取模型目录并记录图片能力提示。
     * @param provider 当前请求使用的服务地址、协议和凭据。
     * @return 当前服务可访问的模型目录。
     */
    suspend fun listModels(provider: LLMProviderConfig): List<LLMAvailableModel> {
        return mClientFactory.create(provider).listModels()
            .also {
                mImageCapabilities.record(provider, it)
                mToolCapabilities.record(
                    provider,
                    it
                )
            }
    }

    /**
     * 查询当前模型的上下文元数据。
     * @param provider 当前请求使用的服务地址、协议、模型和凭据。
     * @return 可供表单采用的建议，服务未提供时为空。
     */
    suspend fun detectContextLimit(provider: LLMProviderConfig): LLMModelContextLimit? {
        return mClientFactory.create(provider).detectContextLimit(provider.model)
    }
}
