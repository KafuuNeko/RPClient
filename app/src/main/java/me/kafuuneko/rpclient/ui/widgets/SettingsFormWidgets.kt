package me.kafuuneko.rpclient.ui.widgets

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.ui.theme.getMacaronColor

/**
 * 独立设置详情页公共脚手架，统一使用 [AppPageScaffold] 提供顶栏表面分层、输入法避让和列表边距。
 *
 * @param title 顶栏标题。
 * @param onBack 点击顶栏返回按钮后的回调。
 * @param clearFocusOnBack 返回前是否先清除焦点，用于触发失焦自动保存输入框落库。
 * @param actions 顶栏右侧操作区。
 * @param content 列表主体内容。
 */
@Composable
fun SettingsDetailScaffold(
    title: String,
    onBack: () -> Unit,
    clearFocusOnBack: Boolean = false,
    actions: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 统一通过 AppPageScaffold 划分顶栏与内容区表面透明度，并保留底部导航栏安全边距。
    AppPageScaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            AppTopBar(
                title = title,
                onBack = {
                    if (clearFocusOnBack) focusManager.clearFocus()
                    onBack()
                },
                actions = actions,
            )
        },
    ) { paddingValues ->
        RpLazyColumn(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(pageCanvasColor()),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 12.dp,
                end = 18.dp,
                bottom = bottomInset + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

/**
 * 使用统一的带边框下拉组件展示枚举设置项。
 *
 * @param label 字段标题。
 * @param selected 当前选中的设置值。
 * @param options 下拉菜单中的可选值列表。
 * @param optionTitleRes 选项对应的本地化标题资源映射。
 * @param onSelect 用户选中某项后的回调。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SettingsDropdown(
    label: String,
    selected: T,
    options: List<T>,
    optionTitleRes: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 菜单仅维护展开瞬态，配置变更仍通过回调发送至 ViewModel 持久化。
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = stringResource(optionTitleRes(selected)),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .generalContentBackground(
                    shape = RoundedCornerShape(12.dp),
                    hasLabel = true,
                ),
            shape = RoundedCornerShape(12.dp),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(optionTitleRes(option))) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * 数值设置行，左侧展示标题与辅助说明，右侧提供失焦自动提交的数字输入框。
 *
 * @param title 设置项标题。
 * @param value 当前生效的数值文本。
 * @param helper 可选辅助说明文案。
 * @param onValueChange 提交新数值时的回调。
 */
@Composable
fun NumberSettingRow(
    title: String,
    value: String,
    helper: String? = null,
    onValueChange: (String) -> Unit,
) {
    // 数值约束在提交时由 ViewModel 统一应用，逐位编辑过程保留用户输入草稿。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (!helper.isNullOrBlank()) {
                Text(
                    text = helper,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                )
            }
        }
        AutoSaveSettingField(
            value = value,
            onCommit = onValueChange,
            keyboardType = KeyboardType.Number,
            modifier = Modifier
                .width(100.dp)
                .generalContentBackground(RoundedCornerShape(12.dp)),
            shape = RoundedCornerShape(12.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

/**
 * 保留正在编辑的原文草稿，在失焦、点击输入法完成或离开组合树时提交一次。
 *
 * @param value 外部当前持久化展示值。
 * @param onCommit 提交修改后的文本。
 * @param modifier 外层修饰符。
 * @param shape 输入框圆角形状。
 * @param textStyle 文本样式。
 * @param keyboardType 软键盘类型。
 * @param label 可选标签槽位。
 * @param leadingIcon 可选前置图标槽位。
 * @param trailingIcon 可选后置图标槽位。
 */
@Composable
fun AutoSaveSettingField(
    value: String,
    onCommit: (String) -> Unit,
    modifier: Modifier,
    shape: Shape,
    textStyle: TextStyle = LocalTextStyle.current,
    keyboardType: KeyboardType = KeyboardType.Text,
    label: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    var draft by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val commit by rememberUpdatedState {
        val edited = draft
        draft = null
        if (edited != null && edited != value) onCommit(edited)
    }
    // 切换目标或退出页面直接移除输入框时，同样保证最后一次编辑被提交。
    DisposableEffect(Unit) { onDispose { commit() } }

    PageOutlinedTextField(
        value = draft ?: value,
        onValueChange = { draft = it },
        modifier = modifier.onFocusChanged { focusState -> if (!focusState.isFocused) commit() },
        shape = shape,
        textStyle = textStyle,
        label = label,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
    )
}

/**
 * 渲染用户头像缩略图，无自定义图片时按昵称首字与马卡龙配色生成占位头像。
 *
 * @param userName 用户显示名称，用于占位头像文字与底色。
 * @param avatarImage 已解码的自定义头像位图，为空时显示文字占位。
 * @param size 整体容器尺寸。
 * @param showEditBadge 是否在右下角显示更换图片角标。
 * @param onClick 点击头像后的回调，为空时不可点击。
 */
@Composable
fun UserAvatarView(
    userName: String,
    avatarImage: ImageBitmap?,
    size: Dp = 62.dp,
    showEditBadge: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val avatarText = userName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val avatarColor = remember(userName) {
        getMacaronColor(userName.ifBlank { "user" })
    }
    val innerSize = if (showEditBadge) size - 8.dp else size
    val cornerRadius = (innerSize.value * 20f / 70f).dp
    val badgeSize = (size.value * 24f / 78f).dp.coerceAtLeast(22.dp)
    val boxModifier = if (onClick != null) {
        Modifier
            .size(size)
            .clickable(onClick = onClick)
    } else {
        Modifier.size(size)
    }

    // 主体头像卡片固定裁切圆角，角标按需叠加在右下角提示可更换头像。
    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center,
    ) {
        AppSurface(
            modifier = Modifier.size(innerSize),
            shape = RoundedCornerShape(cornerRadius),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
            ),
            shadowElevation = 2.dp,
        ) {
            if (avatarImage == null) {
                RpAvatar(
                    text = avatarText,
                    color = avatarColor,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(cornerRadius),
                )
            } else {
                Image(
                    bitmap = avatarImage,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(cornerRadius)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        if (showEditBadge) {
            AppSurface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(badgeSize),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                border = BorderStroke(
                    width = 2.dp,
                    color = MaterialTheme.colorScheme.surface,
                ),
                shadowElevation = 3.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.ImageIcon,
                        contentDescription = stringResource(R.string.choose_user_avatar),
                        modifier = Modifier.size((badgeSize.value * 0.52f).dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}

/**
 * 将示例对话行为枚举映射为本地化显示名称资源。
 *
 * @return 对应行为的字符串资源标识。
 */
@StringRes
fun ExampleDialogueBehavior.titleRes(): Int = when (this) {
    ExampleDialogueBehavior.Normal -> R.string.prompt_example_behavior_normal
    ExampleDialogueBehavior.Pinned -> R.string.prompt_example_behavior_pinned
    ExampleDialogueBehavior.Disabled -> R.string.prompt_example_behavior_disabled
}
