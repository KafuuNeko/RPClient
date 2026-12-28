package me.kafuuneko.rpclient.feature.memorycenter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FilterListOff
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCharacterItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryConversationItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemorySingleChatGroup
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.CharacterAccentColors
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpTagPill

/**
 * 角色记忆目录卡片：整卡点击进入角色通用记忆，关联单聊胶囊可直达该角色的单聊筛选视图。
 *
 * @param image 已按视口下采样解码的角色头像，为空时展示首字徽标
 * @param item 角色聚合记忆摘要项
 * @param onClick 点击卡片进入角色通用记忆编辑器的回调
 * @param onOpenLinkedSessions 点击关联单聊胶囊跳转单聊分页并锁定该角色的回调
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CharacterMemoryCard(
    image: ImageBitmap?,
    item: MemoryCharacterItem,
    onClick: () -> Unit,
    onOpenLinkedSessions: () -> Unit,
) {
    // 卡片外观与角色列表页一致，使用柔和底板、微边框和角色强调色头像。
    AppCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpAvatar(
                text = item.name.take(1).ifBlank { "?" },
                color = characterAccentColor(item.id),
                modifier = Modifier.size(50.dp),
                shape = RoundedCornerShape(15.dp),
                image = image,
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val countLabel =
                        pluralStringResource(R.plurals.memory_count, item.count, item.count)
                    if (item.count > 0) {
                        RpTagPill(text = countLabel)
                    } else {
                        RpMetaPill(text = countLabel)
                    }
                    if (item.sessionCount > 0) {
                        LinkedSessionsPill(
                            sessionCount = item.sessionCount,
                            sessionMemoryCount = item.sessionMemoryCount,
                            onClick = onOpenLinkedSessions,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LinkedSessionsPill(
    sessionCount: Int,
    sessionMemoryCount: Int,
    onClick: () -> Unit,
) {
    // 关联单聊胶囊携带独立点击响应，帮助用户一键筛出该角色的所有单聊记忆。
    val hasSessionMemories = sessionMemoryCount > 0
    val accent =
        if (hasSessionMemories) AccentSkyColor else MaterialTheme.colorScheme.onSurfaceVariant
    val label = if (hasSessionMemories) {
        stringResource(
            R.string.memory_character_sessions_with_memories,
            sessionCount,
            sessionMemoryCount,
        )
    } else {
        stringResource(R.string.memory_character_sessions_count, sessionCount)
    }
    // 改用非可点击 AppSurface 配合内层 clickable，避免 Material 3 可点击 Surface 强制 48dp 最小触控高度导致在 FlowRow 中错位。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = if (hasSessionMemories) {
            AccentSkyColor.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = 0.5.dp,
            color = if (hasSessionMemories) {
                AccentSkyColor.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ChatBubbleOutline,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (hasSessionMemories) FontWeight.Medium else FontWeight.Normal,
                color = accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 单聊与群聊记忆目录卡片，清晰呈现归属角色或成员、记忆计数、召回/继承状态与活跃时间。
 *
 * @param item 会话记忆摘要项
 * @param avatar 单聊绑定角色的头像缩略图，群聊或未解码时为空
 * @param onClick 点击卡片打开对应会话记忆编辑器的回调
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversationMemoryCard(
    item: MemoryConversationItem,
    avatar: ImageBitmap?,
    onClick: () -> Unit,
) {
    val isGroup = item.target is MemoryTarget.Group
    val subtitleLine = buildSubtitleLine(subtitle = item.subtitle, updatedAt = item.updatedAt)
    AppCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 单聊复用绑定角色头像增强识别度，群聊沿用编辑器统一的紫罗兰群组图标。
            if (isGroup) {
                RpIconBubble(
                    icon = Icons.Rounded.Groups,
                    size = 44.dp,
                    contentColor = AccentVioletColor,
                    containerColor = AccentVioletColor.copy(alpha = 0.14f),
                )
            } else {
                RpAvatar(
                    text = item.subtitle.take(1).ifBlank { item.title.take(1) }.ifBlank { "?" },
                    color = characterAccentColor(item.characterId),
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(13.dp),
                    image = avatar,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitleLine.isNotEmpty()) {
                    Text(
                        text = subtitleLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val countLabel = pluralStringResource(
                        R.plurals.memory_count,
                        item.memoryCount,
                        item.memoryCount
                    )
                    if (item.memoryCount > 0) {
                        RpTagPill(text = countLabel)
                    } else {
                        RpMetaPill(text = countLabel)
                    }
                    if (item.recallMemory) {
                        StatusAccentPill(
                            icon = Icons.Rounded.Psychology,
                            text = stringResource(R.string.memory_badge_recall_on),
                            accent = AccentEmeraldColor,
                        )
                    }
                    if (!item.inheritMemory) {
                        StatusAccentPill(
                            icon = Icons.Rounded.LinkOff,
                            text = stringResource(R.string.memory_badge_inherit_off),
                            accent = AccentAmberColor,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun StatusAccentPill(
    icon: ImageVector,
    text: String,
    accent: Color,
) {
    // 状态图标与文案共用强调色，使不同记忆状态在紧凑卡片中仍可区分。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(width = 0.5.dp, color = accent.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 单聊分页按角色折叠展示时的角色分组标题栏，沿用首页单聊分组交互习惯。
 *
 * @param group 角色单聊分组摘要
 * @param expanded 当前分组是否展开
 * @param onClick 切换分组展开状态的回调
 */
@Composable
internal fun SingleChatGroupHeader(
    group: MemorySingleChatGroup,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    // 角色名缺失时仍提供可识别的分组入口。
    val displayName = group.characterName.ifBlank { stringResource(R.string.unknown_character) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = displayName,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (group.totalMemoryCount > 0) {
            RpTagPill(
                text = pluralStringResource(
                    R.plurals.memory_count,
                    group.totalMemoryCount,
                    group.totalMemoryCount
                )
            )
        }
        Text(
            text = stringResource(R.string.session_group_count, group.sessions.size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.58f),
        )
        Icon(
            imageVector = if (expanded) {
                Icons.Rounded.KeyboardArrowDown
            } else {
                Icons.AutoMirrored.Rounded.KeyboardArrowRight
            },
            contentDescription = stringResource(
                id = if (expanded) {
                    R.string.collapse_session_group
                } else {
                    R.string.expand_session_group
                },
            ),
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
        )
    }
}

@Composable
internal fun LoadingPanel() {
    RpPanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
            Text(
                text = stringResource(R.string.loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun FailedPanel(onRetry: () -> Unit) {
    // 展示目录读取失败状态卡片，避免把异常误渲染为空目录。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.ErrorOutline,
                    contentColor = MaterialTheme.colorScheme.error,
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.error),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.memory_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PageButton(
                onClick = onRetry,
                modifier = Modifier.align(Alignment.End),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.retry))
            }
        }
    }
}

@Composable
internal fun EmptyTabPanel(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    // 空态在列表内占用整行，与筛选无结果的操作区分开。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(icon = icon)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun FilterEmptyPanel(
    showClearAction: Boolean,
    onClear: () -> Unit,
) {
    // 区分“业务无数据”与“筛选无结果”，并提供一键清除筛选条件入口。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RpIconBubble(icon = Icons.Rounded.FilterListOff)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.memory_filter_empty_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.memory_filter_empty_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showClearAction) {
                PageButton(
                    onClick = onClear,
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(text = stringResource(R.string.memory_clear_filters))
                }
            }
        }
    }
}

private fun buildSubtitleLine(subtitle: String, updatedAt: String): String {
    return listOf(subtitle.trim(), updatedAt.trim())
        .filter { part -> part.isNotEmpty() }
        .joinToString(separator = " · ")
}

private fun characterAccentColor(characterId: Long): Color {
    val index = Math.floorMod(characterId, CharacterAccentColors.size)
    return CharacterAccentColors[index]
}
