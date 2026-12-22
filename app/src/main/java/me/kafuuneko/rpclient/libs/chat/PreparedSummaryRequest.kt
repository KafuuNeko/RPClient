package me.kafuuneko.rpclient.libs.chat

import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.room.model.SummaryInputSnapshot
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion

/** 已完成预算选择的摘要请求，保留草稿或持久化提交所需的覆盖位置与输入依赖。 */
internal data class PreparedSummaryRequest(
    val request: LLMGenerationRequest,
    val coveredMessageId: Long,
    val summaryIdToUpdate: Long?,
    val inputSnapshot: SummaryInputSnapshot,
    val sourceSummaries: List<SummaryVersion> = emptyList(),
    val intermediateVersions: List<SummaryDraftVersion> = emptyList(),
)

/** 已生成但尚未提交的候选摘要，供回复前通过回复预算校验后再落库。 */
internal data class GeneratedSummaryCandidate(
    val prepared: PreparedSummaryRequest,
    val content: String,
) {
    /**
     * 转换为可供历史查询试算的摘要正文与覆盖边界。
     *
     * @return 供历史预算试算的摘要版本。
     */
    fun toSummaryVersion(): SummaryVersion = SummaryVersion(
        content = content,
        coveredMessageId = prepared.coveredMessageId,
        id = prepared.summaryIdToUpdate,
    )
}
