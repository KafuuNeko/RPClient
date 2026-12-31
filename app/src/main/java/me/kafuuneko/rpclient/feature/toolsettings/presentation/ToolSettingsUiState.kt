package me.kafuuneko.rpclient.feature.toolsettings.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.connection.HtmlField
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolKind
import me.kafuuneko.rpclient.libs.agent.connection.ToolAuthMode
import me.kafuuneko.rpclient.libs.agent.connection.ToolBindingTarget
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.isExplicitLocalNetworkHost
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.model.resolveLocalNetworkBannerState

/** 工具管理页状态树，凭据正文与底层响应头不进入页面状态。 */
sealed interface ToolSettingsUiState {
    data object None : ToolSettingsUiState

    data class Normal(
        val content: ToolSettingsContentState = ToolSettingsContentState(),
        val dialog: ToolSettingsDialogState = ToolSettingsDialogState.None,
        val busy: Boolean = false,
        val choosingDocument: Boolean = false,
        val localNetworkAccess: LocalNetworkAccess = LocalNetworkAccess.Available,
    ) : ToolSettingsUiState {
        // 仅有动态网页工具时也应能申请系统权限，普通公网配置不触发提示。
        val localNetworkBanner: LocalNetworkBannerState = resolveLocalNetworkBannerState(
            mayRequireLocalNetwork = when (content.tab) {
                ToolSettingsTab.Policy -> content.policies.any { it.active && it.allowPrivateNetworkAccess }
                ToolSettingsTab.Tools, ToolSettingsTab.Connections ->
                    content.connections.any { it.enabled && isExplicitLocalNetworkHost(it.url) }

                ToolSettingsTab.Builtins -> false
            },
            localNetworkAccess = localNetworkAccess,
        )

        val localNetworkAction: LocalNetworkBannerState =
            if (dialog is ToolSettingsDialogState.ConnectionEditor) {
                resolveLocalNetworkBannerState(
                    mayRequireLocalNetwork = dialog.enabled && isExplicitLocalNetworkHost(dialog.url),
                    localNetworkAccess = localNetworkAccess,
                )
            } else localNetworkBanner
    }

    data class Finished(val previous: ToolSettingsUiState) : ToolSettingsUiState
}

/** 列表分区与结构化展示条目，不直接携带 Room 实体。 */
data class ToolSettingsContentState(
    val tab: ToolSettingsTab = ToolSettingsTab.Tools,
    val policies: List<AgentPolicyItem> = emptyList(),
    val tools: List<HttpToolListItem> = emptyList(),
    val searchPresets: List<SearchPresetItem> = emptyList(),
    val connections: List<ToolConnectionListItem> = emptyList(),
    val builtins: List<BuiltinToolListItem> = emptyList(),
    val builtinUsage: BuiltinToolUsage? = null,
) {
    val builtinGroups: Map<ToolGroup, List<BuiltinToolListItem>> =
        builtins.groupBy { it.group }.toSortedMap()
}

/** 当前策略下首轮内置工具的声明开销，数量不含自动管理的发现入口。 */
data class BuiltinToolUsage(
    val residentCount: Int,
    val onDemandCount: Int,
    val tokens: Int,
    val discoveryEnabled: Boolean,
    val allResident: Boolean = false,
    val allOnDemand: Boolean = false,
    val isDefaultResidency: Boolean = false,
)

/** 快捷模板只展示来源名称，选择时按稳定的预置工具 ID 查找。 */
data class SearchPresetItem(val id: String, val name: String)

/** 页面分区。 */
enum class ToolSettingsTab { Tools, Connections, Builtins, Policy }

/** 策略列表条目、启用标记及列表摘要指标。 */
data class AgentPolicyItem(
    val id: Long,
    val name: String,
    val builtin: Boolean,
    val active: Boolean,
    val allowPrivateNetworkAccess: Boolean = false,
    val enabledToolCount: Int = 0,
    val totalToolCount: Int = 0,
    val memoryReadOnly: Boolean = false,
    val autoPromoteMemory: Boolean = false,
    val maxToolRounds: Int,
    val maxToolCalls: Int,
    val compactionWatermarkPercent: Int,
)

/** 编辑器模式，用于区分新建、编辑与复制的标题及提示。 */
enum class ToolSettingsEditorMode { Create, Edit, Copy }

/** HTTP 工具列表摘要卡片模型。 */
data class HttpToolListItem(
    val id: String,
    val name: String,
    val description: String = "",
    val kind: String = HttpToolKind.Http,
    val enabled: Boolean = true,
    val connectionName: String? = null,
    val connectionMethod: String? = null,
    val needsConfiguration: Boolean = false,
)

/** HTTP 连接列表摘要卡片模型，不暴露凭据正文。 */
data class ToolConnectionListItem(
    val id: String,
    val name: String,
    val url: String = "",
    val method: String = ToolHttpMethod.Get,
    val authMode: String = ToolAuthMode.None,
    val authHeader: String = "Authorization",
    val hasCredential: Boolean = false,
    val enabled: Boolean = true,
    val needsConfiguration: Boolean = false,
    val boundToolCount: Int = 0,
)

/** 内置本地工具列表条目模型。 */
data class BuiltinToolListItem(
    val id: String,
    @param:StringRes val defaultLabelRes: Int,
    val customDisplayName: String? = null,
    val group: ToolGroup = ToolGroup.Utility,
    val descriptionPreview: String = "",
    val resident: Boolean? = null,
    val customized: Boolean = false,
)

/** 通用键值表单草稿项，用于静态 Query、请求头及响应字段投影。 */
data class KeyValueDraft(
    val key: String = "",
    val value: String = "",
)

/** 请求参数绑定表单项。 */
data class HttpBindingDraft(
    val argument: String = "",
    val target: String = ToolBindingTarget.Query,
    val path: String = "",
)

/** 内置工具单个参数的说明覆写草稿。 */
data class BuiltinParamDraft(
    val name: String,
    val typeLabel: String,
    val required: Boolean,
    val defaultDescription: String,
    val overrideDescription: String,
)

/** 工具编辑器中需要全高语法高亮编辑的 JSON 子块目标。 */
enum class ToolCodeEditorTarget { Parameters, RequestBody }

/** 仅保存处置意图，替换值不随页面重建恢复。 */
enum class ToolHeadersMode { KeepExisting, Replace, Clear }

/** 互斥对话框与结构化编辑草稿。 */
sealed interface ToolSettingsDialogState {
    data object None : ToolSettingsDialogState

    data class DeletePolicy(val item: AgentPolicyItem) : ToolSettingsDialogState

    /** 结构化 HTTP 连接表单，凭据引用不暴露为手写 JSON 文本。 */
    data class ConnectionEditor(
        val id: String,
        val mode: ToolSettingsEditorMode,
        val name: String = "",
        val url: String = "",
        val method: String = ToolHttpMethod.Get,
        val authMode: String = ToolAuthMode.None,
        val authHeader: String = "Authorization",
        val credentialRef: String? = null,
        val hasCredential: Boolean = false,
        val originalTimeoutMillis: Long = 30_000L,
        val timeoutEdited: Boolean = false,
        val timeoutSeconds: String = "30",
        val maxResponseBytes: Int = HttpToolConnection.MAX_RESPONSE_BYTES,
        val queryParams: List<KeyValueDraft> = emptyList(),
        val savedHeaderNames: List<String> = emptyList(),
        val headersMode: ToolHeadersMode = if (savedHeaderNames.isEmpty()) ToolHeadersMode.Replace else ToolHeadersMode.KeepExisting,
        val enabled: Boolean = true,
        @param:StringRes val errorRes: Int? = null,
    ) : ToolSettingsDialogState

    /** 结构化 HTTP 工具表单，复杂 JSON Schema 与静态请求体经独立代码编辑器修改。 */
    data class ToolEditor(
        val id: String,
        val mode: ToolSettingsEditorMode,
        val kind: String = HttpToolKind.Http,
        val name: String = "",
        val description: String = "",
        val connectionId: String? = null,
        val originalConnectionId: String? = connectionId,
        val parametersJson: String = """{"type":"object","properties":{}}""",
        val parameterSummary: List<String> = emptyList(),
        val searchMode: SearchMode = SearchMode.None,
        val format: ResponseFormat = ResponseFormat.Auto,
        val html: HtmlDraft = HtmlDraft(),
        val responsePath: String = "",
        val errorPath: String = "",
        val nextCursorPath: String = "",
        val bodyJson: String = "{}",
        val bindings: List<HttpBindingDraft> = emptyList(),
        val fields: List<KeyValueDraft> = emptyList(),
        val enabled: Boolean = true,
        val activeCodeEditor: ToolCodeEditorTarget? = null,
        @param:StringRes val errorRes: Int? = null,
    ) : ToolSettingsDialogState

    /** 内置工具结构化覆写表单，展示原始说明、真实参数清单与可选分页默认值。 */
    data class BuiltinEditor(
        val toolId: String,
        @param:StringRes val defaultLabelRes: Int,
        val originalDescription: String,
        val resident: Boolean? = null,
        val displayName: String = "",
        val description: String = "",
        val usageHint: String = "",
        val parameters: List<BuiltinParamDraft> = emptyList(),
        val editableDefaults: List<BuiltinDefaultDraft> = emptyList(),
        val effectiveDescription: String = "",
        val customized: Boolean = false,
        @param:StringRes val errorRes: Int? = null,
    ) : ToolSettingsDialogState

    /** 连接加密凭据管理弹窗；密码输入仅停留在控件瞬态，不进入状态树。 */
    data class Credential(
        val connectionId: String,
        val connectionName: String,
        val authMode: String,
        val authHeader: String,
        val hasExisting: Boolean,
        @param:StringRes val errorRes: Int? = null,
    ) : ToolSettingsDialogState

    /** 工具真机测试弹窗，保留映射状态与结果大小供诊断。 */
    data class Test(
        val toolId: String,
        val toolName: String,
        val draft: ToolEditor? = null,
        /** 已保存工具绑定完整运行契约，弹窗内冻结的草稿只需绑定连接。 */
        val confirmedDigest: String,
        val isWrite: Boolean = false,
        val search: Boolean = false,
        val kind: String = HttpToolKind.Http,
        val destination: String = "",
        val parameterHints: List<String> = emptyList(),
        val arguments: String = "{}",
        val running: Boolean = false,
        val passed: Boolean? = null,
        @param:StringRes val statusRes: Int? = null,
        val resultBytes: Int? = null,
        val preview: String = "",
        val httpStatus: Int? = null,
        val truncated: Boolean = false,
    ) : ToolSettingsDialogState

    /** 删除确认弹窗，明确告知删除对象及关联工具影响。 */
    data class Delete(
        val id: String,
        val name: String,
        val tab: ToolSettingsTab,
        val affectedToolCount: Int = 0,
    ) : ToolSettingsDialogState
}

/** 规格驱动的可编辑默认参数草稿；默认值与覆盖值分别展示。 */
data class BuiltinDefaultDraft(
    val key: String,
    @param:StringRes val labelRes: Int,
    val value: String = "",
    val originalValue: String,
    val numeric: Boolean,
)

/** 暂存未填完的规则，切换响应格式时保留另一种格式的草稿。 */
data class HtmlDraft(
    val item: String = "",
    val empty: String = "",
    val challenge: String = "",
    val fields: List<HtmlFieldDraft> = emptyList(),
)

data class HtmlFieldDraft(val name: String = "", val rule: HtmlField = HtmlField())
