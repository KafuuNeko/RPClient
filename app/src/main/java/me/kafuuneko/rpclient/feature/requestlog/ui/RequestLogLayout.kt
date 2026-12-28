package me.kafuuneko.rpclient.feature.requestlog.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.requestlog.model.RequestLogItem
import me.kafuuneko.rpclient.feature.requestlog.presentation.RequestLogDialogState
import me.kafuuneko.rpclient.feature.requestlog.presentation.RequestLogExportState
import me.kafuuneko.rpclient.feature.requestlog.presentation.RequestLogUiIntent
import me.kafuuneko.rpclient.feature.requestlog.presentation.RequestLogUiState
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.LoadingDialog
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.RpInfoCard
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.utils.formatTimestamp

/** LLM 请求日志列表与清理确认对话框的 Compose 入口。 */
@Composable
fun RequestLogLayout(
    uiState: RequestLogUiState,
    emit: RequestLogUiIntent.() -> Unit = {},
) {
    BackHandler(
        enabled = uiState is RequestLogUiState.Normal,
        onBack = { RequestLogUiIntent.Back.emit() })
    when (uiState) {
        RequestLogUiState.None -> Unit
        is RequestLogUiState.Finished -> RequestLogLayout(uiState = uiState.previous, emit = {})
        is RequestLogUiState.Normal -> {
            NormalView(uiState, emit)
            DialogSwitch(uiState.dialogState, emit)
            ExportSwitch(uiState.exportState, emit)
        }
    }
}

@Composable
private fun NormalView(
    uiState: RequestLogUiState.Normal,
    emit: RequestLogUiIntent.() -> Unit,
) {
    val logs = uiState.logs
    AppPageScaffold(
        modifier = Modifier
            .fillMaxSize(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.request_logs),
                onBack = { RequestLogUiIntent.Back.emit() },
                actions = {
                    if (logs.isNotEmpty()) {
                        IconButton(onClick = { emit(RequestLogUiIntent.ShowClearConfirmDialog) }) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.clear_logs),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
            )
        },
        content = { paddingValues ->
            RpLazyColumn(
                modifier = Modifier
                    .padding(paddingValues)
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .background(pageCanvasColor()),
                contentPadding = PaddingValues(
                    start = 18.dp,
                    top = 18.dp,
                    end = 18.dp,
                    bottom = 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (logs.isEmpty()) {
                    item {
                        RpInfoCard(
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Rounded.DataObject,
                            title = stringResource(R.string.no_request_logs),
                            subtitle = stringResource(R.string.no_request_logs_desc),
                        )
                    }
                }
                items(items = logs, key = { requestLogItem -> requestLogItem.id }) { log ->
                    RequestLogCard(log = log, emit = emit)
                }
                if (uiState.canLoadMore || uiState.isLoadingMore) {
                    item(key = "load_more") {
                        if (uiState.canLoadMore) {
                            LaunchedEffect(logs.size) {
                                emit(RequestLogUiIntent.LoadMore)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun RequestLogCard(
    log: RequestLogItem,
    emit: RequestLogUiIntent.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = { expanded = !expanded }),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .animateContentSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = log.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.request_log_mode_line,
                            log.createTime.formatTimestamp("MM-dd HH:mm:ss"),
                            log.protocolName,
                            stringResource(if (log.isStreaming) R.string.token_usage_stream else R.string.token_usage_once),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                    )
                }

                val rotationAngle by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    label = "chevron_rotation",
                )

                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) stringResource(R.string.hide) else stringResource(
                        R.string.show
                    ),
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .rotate(rotationAngle),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.54f),
                )
            }

            if (expanded) {
                val requestJsonTitle = stringResource(R.string.request_json)
                val responseJsonTitle = stringResource(R.string.response_json)
                JsonBlock(
                    title = requestJsonTitle,
                    json = log.requestPreview,
                    onExport = { RequestLogUiIntent.ExportRequestJson(log.id).emit() },
                    onOpen = {
                        RequestLogUiIntent.OpenRequestJson(log.id, requestJsonTitle).emit()
                    },
                )
                JsonBlock(
                    title = responseJsonTitle,
                    json = log.responsePreview,
                    onExport = { RequestLogUiIntent.ExportResponseJson(log.id).emit() },
                    onOpen = {
                        RequestLogUiIntent.OpenResponseJson(log.id, responseJsonTitle).emit()
                    },
                )
            }
        }
    }
}

@Composable
private fun DialogSwitch(
    dialogState: RequestLogDialogState,
    emit: RequestLogUiIntent.() -> Unit,
) {
    when (dialogState) {
        RequestLogDialogState.None -> Unit
        RequestLogDialogState.ClearConfirm -> AppDangerDialog(
            onDismissRequest = { emit(RequestLogUiIntent.DismissDialog) },
            title = stringResource(R.string.clear_logs),
            message = stringResource(R.string.clear_logs_confirm),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { emit(RequestLogUiIntent.ConfirmClearLogs) },
        )
    }
}

/** 准备和写入期间显示可取消的统一加载弹窗，系统选择器自行处理取消。 */
@Composable
private fun ExportSwitch(state: RequestLogExportState, emit: RequestLogUiIntent.() -> Unit) {
    if (state != RequestLogExportState.Preparing && state != RequestLogExportState.Writing) return
    LoadingDialog(
        title = stringResource(R.string.json_export_label),
        description = stringResource(R.string.json_export_working),
        onCancel = { RequestLogUiIntent.CancelExport.emit() },
        cancelOnBackPress = true,
    )
}

@Composable
private fun JsonBlock(
    title: String,
    json: String,
    onExport: () -> Unit,
    onOpen: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 查看与导出保持同级操作，导出图标的方向沿用应用其他文件导出入口。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
            TextButton(onClick = onOpen) {
                Icon(imageVector = Icons.Rounded.DataObject, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.view_json))
            }
            TextButton(
                onClick = onExport,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(imageVector = Icons.Rounded.FileUpload, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.json_export_label))
            }
        }
        Text(
            text = json,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                .padding(10.dp),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun RequestLogLayoutPreview() {
    AppTheme(dynamicColor = false) {
        RequestLogLayout(
            uiState = RequestLogUiState.Normal(
                logs = listOf(
                    element = RequestLogItem(
                        id = 1L,
                        title = "ChatGPT / gpt-4o-mini",
                        createTime = 0L,
                        protocolName = "OpenAICompatible",
                        isStreaming = false,
                        requestPreview = """{"model":"gpt-4o-mini","messages":[]}""",
                        responsePreview = """{"choices":[{"message":{"content":"Hello"}}]}""",
                    ),
                ),
            ),
        )
    }
}
