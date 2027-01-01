package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import me.kafuuneko.rpclient.model.ModelCatalogState
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone

/**
 * 对话和向量端点共用的模型输入框，允许在目录不可用时继续手动填写。
 *
 * @param value 表单当前的模型标识。
 * @param catalogState 本次连接的目录查询状态。
 * @param onValueChange 手动修改模型标识。
 * @param onQuery 发起目录查询。
 * @param onCancel 取消当前请求。
 * @param onShowPicker 打开已加载的模型列表。
 * @param enabled 表单是否可编辑。
 * @param queryEnabled 当前连接是否具备查询条件。
 * @param showLocalNetworkHint 连接失败时是否提示局域网授权。
 */
@Composable
internal fun ModelCatalogField(
    value: String,
    catalogState: ModelCatalogState,
    onValueChange: (String) -> Unit,
    onQuery: () -> Unit,
    onCancel: () -> Unit,
    onShowPicker: () -> Unit,
    enabled: Boolean = true,
    queryEnabled: Boolean = true,
    showLocalNetworkHint: Boolean = false,
) {
    // 查询和编辑相互独立，拉取结果不会自动覆盖输入框。
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PageOutlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            value = value,
            enabled = enabled,
            onValueChange = onValueChange,
            label = { Text(stringResource(R.string.model_name)) },
            singleLine = true,
            trailingIcon = {
                val loading = catalogState is ModelCatalogState.Loading
                IconButton(
                    enabled = enabled && (loading || queryEnabled),
                    onClick = if (loading) onCancel else onQuery,
                ) {
                    Icon(
                        imageVector = if (loading) {
                            Icons.Rounded.Close
                        } else {
                            Icons.Rounded.Refresh
                        },
                        contentDescription = stringResource(
                            id = if (loading) {
                                R.string.cancel_model_query
                            } else {
                                R.string.query_models
                            },
                        ),
                    )
                }
            },
            shape = RoundedCornerShape(12.dp),
        )
        ModelCatalogSupportingView(
            state = catalogState,
            showLocalNetworkHint = showLocalNetworkHint,
            enabled = enabled,
            onShowPicker = onShowPicker,
        )
    }
}

@Composable
private fun ModelCatalogSupportingView(
    state: ModelCatalogState,
    showLocalNetworkHint: Boolean,
    enabled: Boolean,
    onShowPicker: () -> Unit,
) {
    when (state) {
        ModelCatalogState.Idle -> Unit

        ModelCatalogState.Loading -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 4.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = stringResource(R.string.querying_models),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        is ModelCatalogState.Loaded -> {
            // 空目录仍可手动填写模型，无需打开选择器。
            if (state.models.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_available_models_returned),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            } else {
                ModelCatalogPickerShortcut(
                    modelCount = state.models.size,
                    enabled = enabled,
                    onClick = onShowPicker,
                )
            }
        }

        is ModelCatalogState.Failed -> {
            // 目录请求失败时，根据当前授权状态补充局域网提示。
            Text(
                text = modelCatalogFailureText(
                    failure = state.failure,
                    showLocalNetworkHint = showLocalNetworkHint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

/** 将非空模型目录呈现为可点击的选模入口。 */
@Composable
private fun ModelCatalogPickerShortcut(modelCount: Int, enabled: Boolean, onClick: () -> Unit) {
    // 点击整张卡片即可进入列表，图标与模型数量共享同一操作。
    AppSurface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(
                    R.string.available_models_found,
                    modelCount,
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * 返回模型目录和上下文检测共用的脱敏错误提示。
 * @param failure 网络或协议错误分类。
 * @param showLocalNetworkHint 是否包含局域网授权提示。
 * @return 本地化后的错误提示。
 */
@Composable
internal fun modelCatalogFailureText(
    failure: LLMModelCatalogFailure,
    showLocalNetworkHint: Boolean,
): String {
    // 只展示可操作的错误分类和状态码，避免透出服务端响应正文。
    return when (failure) {
        LLMModelCatalogFailure.Unauthorized -> stringResource(R.string.generation_error_unauthorized)
        LLMModelCatalogFailure.Forbidden -> stringResource(R.string.generation_error_forbidden)
        LLMModelCatalogFailure.RateLimited -> stringResource(R.string.generation_error_rate_limited)
        LLMModelCatalogFailure.UnsupportedEndpoint -> stringResource(R.string.model_query_unsupported)
        LLMModelCatalogFailure.Network -> stringResource(
            id = if (showLocalNetworkHint) {
                R.string.generation_error_network_lan_hint
            } else {
                R.string.generation_error_network
            },
        )

        LLMModelCatalogFailure.InvalidResponse -> stringResource(R.string.model_query_invalid_response)
        is LLMModelCatalogFailure.HttpFailure -> stringResource(
            R.string.generation_error_http,
            failure.statusCode,
        )

        LLMModelCatalogFailure.Unknown -> stringResource(R.string.model_query_failed)
    }
}

/**
 * 从当前目录中搜索并选择模型，列表项保留完整标识以区分同名模型。
 *
 * @param searchQuery 搜索框当前内容。
 * @param models 已按关键词筛选的模型。
 * @param onSearch 修改关键词。
 * @param onSelect 选择模型标识。
 * @param onDismiss 放弃选择。
 */
@Composable
internal fun ModelPickerDialog(
    searchQuery: String,
    models: List<LLMAvailableModel>,
    onSearch: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // 直接点选列表项即可回填模型，无需再次确认。
    AppDialogScaffold(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.choose_model),
        badgeIcon = Icons.Rounded.Search,
        badgeTone = DialogBadgeTone.Primary,
        confirmText = "",
        onConfirm = null,
        dismissText = stringResource(R.string.cancel),
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PageOutlinedTextField(
                value = searchQuery,
                onValueChange = onSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
                label = { Text(stringResource(R.string.search_models)) },
                leadingIcon = {
                    Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )
            if (models.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_matching_models),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                RpLazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(
                        items = models,
                        key = { it.id },
                    ) { model ->
                        ModelPickerItem(model = model, onSelect = onSelect)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPickerItem(
    model: LLMAvailableModel,
    onSelect: (String) -> Unit,
) {
    AppSurface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(model.id) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = model.displayName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            // 兼容只提供模型标识的服务，避免同一行信息重复展示。
            if (model.displayName != model.id) {
                Text(
                    text = model.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                )
            }
            ModelMetadataPills(model)
        }
    }
}

/** 在模型选择列表项中以紧凑元信息胶囊展示上下文上限与最大输出额度。 */
@Composable
private fun ModelMetadataPills(model: LLMAvailableModel) {
    val metadata = listOfNotNull(
        model.contextLimit?.let { contextLimitText(it) },
        model.maxOutputTokens?.let { stringResource(R.string.model_max_output_tokens, it) },
    )
    if (metadata.isEmpty()) return
    Spacer(modifier = Modifier.height(4.dp))
    RpMetaRow(items = metadata)
}

@Composable
private fun contextLimitText(limit: LLMModelContextLimit): String {
    val label = when (limit.kind) {
        LLMModelContextLimitKind.Runtime -> R.string.model_context_runtime
        LLMModelContextLimitKind.Model -> R.string.model_context_tokens
        LLMModelContextLimitKind.Input -> R.string.model_context_input
    }
    return stringResource(label, limit.tokens)
}
