package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.ui.theme.AppTheme

/**
 * 以角色编辑页为标准的圆角分段 Tab，透明度与模糊使用页面顶部区域配置。
 * - 所有选项均可放入等宽槽位时保持等宽布局。
 * - 存在较长标签且整体可容纳时按内容宽度分配剩余留白，避免省略号截断。
 * - 窄屏或长译文超出视口宽度时自动退化为横向滚动并定位当前选中项。
 *
 * @param tabs 按展示顺序排列的选项。
 * @param selectedTab 由调用方状态维护的当前选项。
 * @param onTabSelected 回传用户选择，不在组件内部保存业务状态。
 * @param tabLabel 提供每个选项的本地化标题。
 * @param modifier 整组 Tab 的布局修饰符。
 */
@Composable
fun <T> RpSegmentedTabs(
    tabs: List<T>,
    selectedTab: T,
    onTabSelected: (T) -> Unit,
    tabLabel: @Composable (T) -> String,
    modifier: Modifier = Modifier,
) {
    val opacity = generalOpacity(PageSurfaceKind.TopBar)
    // 低不透明度时适度提高外槽基础占比，避免与 0.45 二次叠乘导致玻璃底板过早消失；完全透明时仍归零。
    val containerBaseAlpha = 0.82f + (0.45f - 0.82f) * opacity.coerceIn(0f, 1f)
    // 高透明壁纸下将未选中标签色平滑抬升至主前景色，避免次级灰字与浅色壁纸融合难以辨认。
    val unselectedLabelColor = pageTranslucentSecondaryTextColor(opacity)
    // 与角色编辑页统一使用顶部区域参数，避免内容区与顶部区设置不同而出现样式差异。
    AppSurface(
        kind = PageSurfaceKind.TopBar,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = containerBaseAlpha),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
        ) {
            val scrollState = rememberScrollState()
            val density = LocalDensity.current
            val gapPx = with(density) { 4.dp.roundToPx() }
            val viewportWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
            val tabBounds = remember { mutableListOf<IntRange>() }
            val selectedIndex = tabs.indexOf(selectedTab)

            // 窄屏横向滚动时，切换选中项后将其平滑滚入可见区域。
            LaunchedEffect(selectedIndex, viewportWidthPx, tabs.size) {
                val bounds = tabBounds.getOrNull(selectedIndex) ?: return@LaunchedEffect
                val targetScroll = when {
                    bounds.first < scrollState.value -> bounds.first
                    bounds.last + 1 > scrollState.value + viewportWidthPx ->
                        (bounds.last + 1 - viewportWidthPx).coerceAtLeast(0)

                    else -> return@LaunchedEffect
                }
                scrollState.animateScrollTo(targetScroll)
            }

            Layout(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .horizontalScroll(scrollState)
                    .selectableGroup(),
                content = {
                    // 中性表面与轻投影沿用角色编辑页，强调色和字重在完全透明时仍表达选中态。
                    tabs.forEach { tab ->
                        val isSelected = tab == selectedTab
                        AppSurface(
                            modifier = Modifier.semantics {
                                selected = isSelected
                                role = Role.Tab
                            },
                            onClick = { onTabSelected(tab) },
                            color = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
                            shadowElevation = if (isSelected) 2.dp else 0.dp,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tabLabel(tab),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        unselectedLabelColor
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
            ) { measurables, _ ->
                if (measurables.isEmpty()) return@Layout layout(0, 0) {}
                val count = measurables.size
                val totalGap = gapPx * (count - 1)
                val intrinsicWidths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
                val tabWidths = resolveSegmentedTabWidths(
                    intrinsicWidths = intrinsicWidths,
                    viewportWidth = viewportWidthPx,
                    totalGap = totalGap,
                )
                // 按计算后的槽位宽度统一测量并保持垂直居中对齐。
                val placeables = measurables.mapIndexed { index, measurable ->
                    measurable.measure(
                        Constraints(
                            minWidth = tabWidths[index],
                            maxWidth = tabWidths[index],
                        ),
                    )
                }
                val finalHeight = placeables.maxOf { it.height }
                val totalWidth = tabWidths.sum() + totalGap
                layout(totalWidth, finalHeight) {
                    tabBounds.clear()
                    var currentX = 0
                    placeables.forEach { placeable ->
                        placeable.placeRelative(
                            x = currentX,
                            y = (finalHeight - placeable.height) / 2,
                        )
                        tabBounds.add(currentX until (currentX + placeable.width))
                        currentX += placeable.width + gapPx
                    }
                }
            }
        }
    }
}

/**
 * 计算各分段选项卡的目标像素宽度。
 * - 全部可放入等宽槽位时等分可用宽度。
 * - 有标签偏长但总宽未超出视口时，按固有宽度均分剩余留白以消除省略号截断。
 * - 总固有宽度超出视口时保留完整固有宽度，交由外层横向滚动展示。
 *
 * @param intrinsicWidths 各选项的单行固有宽度列表。
 * @param viewportWidth 分段轨道内部可用视口宽度。
 * @param totalGap 选项之间的总间距像素值。
 * @return 与入参等长的各选项目标宽度列表。
 */
private fun resolveSegmentedTabWidths(
    intrinsicWidths: List<Int>,
    viewportWidth: Int,
    totalGap: Int,
): List<Int> {
    val count = intrinsicWidths.size
    if (count == 0) return emptyList()
    // 优先尝试等分槽位，保证原有短标签页面布局不变。
    val available = (viewportWidth - totalGap).coerceAtLeast(0)
    val equalSlot = available / count
    if (intrinsicWidths.all { it <= equalSlot }) {
        val remainder = available - equalSlot * count
        return List(count) { index -> equalSlot + if (index < remainder) 1 else 0 }
    }
    // 单个标签超出均分槽位但总宽仍可容纳时，按固有宽度均分剩余留白避免省略号。
    val totalIntrinsic = intrinsicWidths.sum()
    if (totalIntrinsic <= available) {
        val slack = available - totalIntrinsic
        val extra = slack / count
        val remainder = slack % count
        return intrinsicWidths.mapIndexed { index, width ->
            width + extra + if (index < remainder) 1 else 0
        }
    }
    // 总宽超过视口时保留完整固有宽度，交由外层横向滚动展示。
    return intrinsicWidths
}

@Preview(name = "Segmented tabs - Character", showBackground = true, widthDp = 320)
@Composable
private fun RpSegmentedTabsCharacterPreview() {
    AppTheme(dynamicColor = false) {
        RpSegmentedTabs(
            tabs = listOf(
                R.string.tab_character_profile,
                R.string.tab_character_dialogue,
                R.string.tab_character_advanced,
            ),
            selectedTab = R.string.tab_character_profile,
            onTabSelected = {},
            tabLabel = { stringResource(it) },
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Segmented tabs - Settings", showBackground = true, widthDp = 320)
@Composable
private fun RpSegmentedTabsSettingsPreview() {
    AppTheme(dynamicColor = false) {
        RpSegmentedTabs(
            tabs = listOf(R.string.general_summary_memory, R.string.conversation_summary_memory),
            selectedTab = R.string.general_summary_memory,
            onTabSelected = {},
            tabLabel = { stringResource(it) },
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Segmented tabs - Story dark", showBackground = true, widthDp = 320)
@Composable
private fun RpSegmentedTabsStoryPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        RpSegmentedTabs(
            tabs = listOf(
                R.string.story_context_settings,
                R.string.story_character_references,
                R.string.world_book,
            ),
            selectedTab = R.string.story_context_settings,
            onTabSelected = {},
            tabLabel = { stringResource(it) },
            modifier = Modifier.padding(16.dp),
        )
    }
}
