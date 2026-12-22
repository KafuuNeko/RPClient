package me.kafuuneko.rpclient.libs.groupchat

import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.room.model.SummaryInputSnapshot
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion

/** 已完成预算选择的群聊摘要请求，保留草稿或持久化提交所需的覆盖位置与输入依赖。 */
internal data class PreparedGroupSummaryRequest(
    val request: LLMGenerationRequest,
    val coveredMessageId: Long,
    val summaryIdToUpdate: Long?,
    val inputSnapshot: SummaryInputSnapshot,
    val sourceSummaries: List<SummaryVersion> = emptyList(),
    val intermediateVersions: List<SummaryDraftVersion> = emptyList(),
)

/** 已生成但尚未提交的群聊候选摘要，供回复前验证本批成员预算后再落库。 */
internal data class GeneratedGroupSummaryCandidate(
    val prepared: PreparedGroupSummaryRequest,
    val content: String,
) {
    /**
     * 转换为可供群聊历史查询试算的摘要正文与覆盖边界。
     *
     * @return 供历史预算试算的摘要版本。
     */
    fun toSummaryVersion(): SummaryVersion = SummaryVersion(
        content = content,
        coveredMessageId = prepared.coveredMessageId,
        id = prepared.summaryIdToUpdate,
    )
}
