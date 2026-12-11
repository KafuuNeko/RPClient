package me.kafuuneko.rpclient.libs.prompt.summary

/** 摘要请求无法继续构建时供设置页呈现的原因。 */
internal enum class SummaryPreparationIssue {
    NoMessages,
    MissingContext,
}
