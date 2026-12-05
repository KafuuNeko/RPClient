package me.kafuuneko.rpclient.libs.llm.catalog.model

/** 模型服务报告的 Token 上限及其适用范围。 */
data class LLMModelContextLimit(
    val tokens: Int,
    val kind: LLMModelContextLimitKind,
)

/** 用于区分服务配置、模型声明与仅输入的上限。 */
enum class LLMModelContextLimitKind {
    Runtime,
    Model,
    Input
}
