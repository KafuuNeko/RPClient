package me.kafuuneko.rpclient.feature.agent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentDialogState
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRevisionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRow
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneSection
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface

/**
 * 展示单聊和群聊设置页的剧情状态弹窗。
 *
 * @param state 当前页面持有的展示状态。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
fun AgentSettingsDialogHost(
    state: AgentUiState,
    emit: (AgentUiAction) -> Unit,
) {
    if (state.dialog is AgentDialogState.Scene) AgentSceneStateDialog(state = state, emit = emit)
}

/** 展示格式化后的当前剧情状态、近期修订差异与撤销入口。 */
@Composable
private fun AgentSceneStateDialog(
    state: AgentUiState,
    emit: (AgentUiAction) -> Unit,
) {
    // 仅存在可回退修订时提供撤销主按钮，否则将主操作收拢为关闭。
    AppDialogScaffold(
        onDismissRequest = { emit(AgentUiAction.DismissSettingsDialog) },
        title = stringResource(R.string.agent_scene_title),
        subtitle = stringResource(R.string.agent_scene_revision, state.sceneRevision),
        subtitleMaxLines = 1,
        badgeIcon = Icons.Rounded.AutoStories,
        compactHeader = true,
        scrollableContent = true,
        confirmText = stringResource(
            if (state.canUndoScene) R.string.agent_undo_scene else R.string.close,
        ),
        dismissText = if (state.canUndoScene) stringResource(R.string.close) else null,
        onConfirm = {
            if (state.canUndoScene) {
                emit(AgentUiAction.UndoScene)
            } else {
                emit(AgentUiAction.DismissSettingsDialog)
            }
        },
        onDismiss = if (state.canUndoScene) {
            { emit(AgentUiAction.DismissSettingsDialog) }
        } else {
            null
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            (state.dialog as? AgentDialogState.Scene)?.error?.let {
                Text(
                    text = stringResource(it),
                    color = MaterialTheme.colorScheme.error
                )
            }
            AgentSceneSnapshotSection(state)
            if (state.sceneHistory.isNotEmpty()) {
                AgentSceneHistorySection(sceneHistory = state.sceneHistory)
            }
        }
    }
}

/** 展示当前已格式化的剧情 JSON 快照或空状态提示。 */
@Composable
private fun AgentSceneSnapshotSection(state: AgentUiState) {
    var showRaw by rememberSaveable { mutableStateOf(false) }
    // 空快照显示引导文案，有内容时允许用户选中复制。
    Text(
        text = stringResource(R.string.agent_scene_current),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
    if (state.sceneSections.isEmpty()) {
        Text(
            text = stringResource(R.string.agent_scene_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    state.sceneSections.forEach { AgentSceneDomain(it) }
    // 原始快照仅在玩家主动展开后展示，允许选中复制。
    if (state.sceneFormatted.isNotBlank()) TextButton(onClick = { showRaw = !showRaw }) {
        Text(
            text = stringResource(R.string.agent_raw_json)
        )
    }
    if (showRaw) {
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ) {
            SelectionContainer {
                Text(
                    text = state.sceneFormatted,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun AgentSceneDomain(section: AgentSceneSection) {
    // 每个领域使用独立容器，长清单也能与下方的修订记录区分。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.26f),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(section.titleRes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            section.rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.title, modifier = Modifier.weight(1f))
                    if (row.badge.isNotBlank()) Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = row.badge,
                            modifier = Modifier.padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                row.owner?.let {
                    Text(
                        text = stringResource(R.string.agent_inventory_owner, it),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                row.equipped?.let {
                    Text(
                        text = stringResource(if (it) R.string.agent_equipped else R.string.agent_unequipped),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (row.notes.isNotBlank()) Text(
                    text = row.notes,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

/** 展示近期剧情状态修订记录及对应键级差异。 */
@Composable
private fun AgentSceneHistorySection(
    sceneHistory: List<AgentSceneRevisionItem>,
) {
    // 倒序展示最近修订条目，无键变化时使用短横线占位。
    Text(
        text = stringResource(R.string.agent_scene_history),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
    sceneHistory.forEach { revision ->
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.26f),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.agent_scene_revision,
                        revision.revision
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = revision.changes.map { change ->
                        @Composable
                        fun describe(row: AgentSceneRow?) = row?.let {
                            listOf(
                                it.title,
                                it.badge,
                                it.notes,
                                it.owner?.let { owner ->
                                    stringResource(
                                        R.string.agent_inventory_owner,
                                        owner
                                    )
                                }.orEmpty(),
                                it.equipped?.let { equipped -> stringResource(if (equipped) R.string.agent_equipped else R.string.agent_unequipped) }
                                    .orEmpty(),
                            ).filter(String::isNotBlank).joinToString(" · ")
                        } ?: "∅"
                        stringResource(change.domain) + " · " + describe(change.before) + " → " + describe(
                            change.after
                        )
                    }.joinToString("\n").ifBlank { "—" },
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
