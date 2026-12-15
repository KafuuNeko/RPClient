package me.kafuuneko.rpclient.feature.vectorsettings.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.CredentialState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorDialog
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorField
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorPage
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorProfileItem
import me.kafuuneko.rpclient.ui.widgets.SettingsActionRow
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiIntent as Intent
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState.Normal
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.SettingsSection
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.vectorFailureLabel

/** 本机向量端点、隐私授权与查询范围设置。 */
@Composable
fun VectorSettingsLayout(uiState: VectorSettingsUiState, emit: Intent.() -> Unit) {
    BackHandler(enabled = uiState is Normal) { Intent.Back.emit() }
    when (uiState) {
        VectorSettingsUiState.None -> Unit
        is Normal -> {
            SettingsContent(uiState, emit)
            DialogSwitch(uiState, emit)
        }

        is VectorSettingsUiState.Finished -> VectorSettingsLayout(uiState.previous) {}
    }
}

@Composable
private fun SettingsContent(state: Normal, emit: Intent.() -> Unit) {
    val title = when (state.page) {
        VectorPage.Recall -> R.string.vector_settings
        VectorPage.Profiles -> R.string.vector_manager
        VectorPage.Editor -> R.string.vector_endpoint
    }
    // 保存操作始终可见，避免小屏键盘遮住长表单底部。
    Column(modifier = Modifier.fillMaxSize().background(pageCanvasColor()).imePadding()) {
        AppTopBar(
            title = stringResource(title),
            onBack = { Intent.Back.emit() },
            actions = {
                when (state.page) {
                    VectorPage.Profiles -> TextButton(
                        enabled = !state.busy, onClick = { Intent.OpenEditor().emit() },
                    ) { Text(stringResource(R.string.add)) }

                    VectorPage.Editor -> TextButton(
                        enabled = !state.busy, onClick = { Intent.Save.emit() },
                    ) { Text(stringResource(R.string.vector_verify_save)) }

                    VectorPage.Recall -> TextButton(
                        enabled = state.dirty && !state.busy, onClick = { Intent.Save.emit() },
                    ) { Text(stringResource(R.string.save)) }
                }
            },
        )
        if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        state.failure?.let {
            Text(
                text = stringResource(it.vectorFailureLabel()),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        key(state.page) {
            Column(
                modifier = Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (state.page) {
                    VectorPage.Profiles -> Profiles(state = state, emit = emit)
                    VectorPage.Editor -> Endpoint(state = state, emit = emit)
                    VectorPage.Recall -> Recall(state = state, emit = emit)
                }
            }
        }
    }
}

/** 每个命名连接只关联一个模型，列表不会回显请求头。 */
@Composable
private fun Profiles(state: Normal, emit: Intent.() -> Unit) {
    SettingsActionRow(
        icon = Icons.Rounded.Settings, title = stringResource(R.string.vector_settings),
        enabled = !state.busy, onClick = { Intent.SwitchPage.emit() },
    )
    if (state.profiles.isEmpty() && !state.busy) {
        SettingsActionRow(
            icon = Icons.Rounded.Hub, title = stringResource(R.string.add_first_provider),
            onClick = { Intent.OpenEditor().emit() },
        )
    }
    // 空列表使用独立创建入口，已有连接按名称展示。
    state.profiles.forEach { profile ->
        ProfileCard(profile = profile, enabled = !state.busy, emit = emit)
    }
}

@Composable
private fun ProfileCard(profile: VectorProfileItem, enabled: Boolean, emit: Intent.() -> Unit) {
    SettingsSection(title = profile.name) {
        Text(text = profile.model, style = MaterialTheme.typography.bodyMedium)
        if (profile.dimension == null) {
            Text(
                text = stringResource(R.string.vector_retest),
                color = MaterialTheme.colorScheme.error
            )
        } else {
            Text(
                text = stringResource(R.string.vector_verified, profile.dimension),
                style = MaterialTheme.typography.bodySmall
            )
        }
        // 操作按可用宽度自动换行，为长译文保留完整点击区域。
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (profile.selected) {
                Text(
                    text = stringResource(R.string.prompt_status_default),
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                TextButton(
                    enabled = enabled && profile.dimension != null,
                    onClick = { Intent.SelectDefault(profile.id).emit() },
                ) { Text(stringResource(R.string.vector_set_default)) }
            }
            TextButton(enabled = enabled, onClick = { Intent.OpenEditor(profile.id).emit() }) {
                Text(stringResource(R.string.edit))
            }
            TextButton(
                enabled = enabled,
                onClick = { Intent.OpenEditor(profile.id, duplicate = true).emit() }) {
                Text(stringResource(R.string.copy))
            }
            TextButton(enabled = enabled, onClick = { Intent.Delete(profile.id).emit() }) {
                Text(
                    text = stringResource(R.string.delete),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun Recall(state: Normal, emit: Intent.() -> Unit) {
    val saved = !state.busy && !state.dirty
    val available = saved && state.dimension != null
    val form = state.form
    SettingsSection(title = stringResource(R.string.vector_recall)) {
        RpSettingsTile(
            title = stringResource(R.string.vector_manager),
            subtitle = state.current?.let {
                stringResource(
                    R.string.vector_current,
                    it.name,
                    it.model
                )
            }
                ?: stringResource(R.string.vector_authorize),
            icon = Icons.Rounded.Hub, enabled = saved, onClick = { Intent.SwitchPage.emit() },
        )
        // 这两类数据由用户分别授权，允许仅构建索引或仅使用已有索引。
        RpSettingsSwitchTile(
            title = stringResource(R.string.vector_auto),
            checked = state.autoIndex, enabled = available,
            onCheckedChange = { Intent.ToggleAutoIndex.emit() },
        )
        RpSettingsSwitchTile(
            title = stringResource(R.string.vector_enable),
            checked = state.enabled, enabled = available,
            onCheckedChange = { Intent.Toggle.emit() },
        )
        Field(form.recent, R.string.vector_recent, VectorField.Recent, state, emit)
        Field(form.threshold, R.string.vector_threshold, VectorField.Threshold, state, emit)
        Field(form.limit, R.string.vector_limit, VectorField.Limit, state, emit)
        TextButton(onClick = { Intent.Reset.emit() }, enabled = available) {
            Text(
                text = stringResource(R.string.vector_reset),
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun Endpoint(state: Normal, emit: Intent.() -> Unit) {
    val form = state.form
    SettingsSection(title = stringResource(R.string.vector_endpoint)) {
        Field(form.name, R.string.name, VectorField.Name, state, emit)
        Field(form.url, R.string.base_url, VectorField.Url, state, emit)
        state.address?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Field(form.model, R.string.model_name, VectorField.Model, state, emit)
        Field(form.dimensions, R.string.vector_dimensions, VectorField.Dimensions, state, emit)

        // 只展示绑定状态，已保存的请求头没有反向填充入口。
        val status = when (state.credentials) {
            CredentialState.Empty -> R.string.credential_not_set
            CredentialState.Saved -> R.string.credential_set
            CredentialState.Clear -> R.string.credential_clear_on_save
            CredentialState.Replace -> R.string.credential_replace_on_save
        }
        RpSettingsTile(
            title = stringResource(R.string.tool_settings_auth_mode),
            subtitle = stringResource(status),
            icon = Icons.Rounded.Key,
            enabled = !state.busy && state.address != null,
            onClick = { Intent.EditCredentials.emit() },
        )
        Text(
            text = stringResource(R.string.vector_flow),
            style = MaterialTheme.typography.bodySmall
        )
        if (!state.dirty && state.dimension != null) {
            Text(text = stringResource(R.string.vector_verified, state.dimension))
        }
    }
}

@Composable
private fun Field(
    value: String,
    @StringRes label: Int,
    field: VectorField,
    state: Normal,
    emit: Intent.() -> Unit
) {
    // 相似度允许输入小数，维度、条数和候选上限只接受整数。
    val type = when (field) {
        VectorField.Url -> KeyboardType.Uri
        VectorField.Model, VectorField.Name -> KeyboardType.Text
        VectorField.Threshold -> KeyboardType.Decimal
        else -> KeyboardType.Number
    }
    PageOutlinedTextField(
        value = value,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
        onValueChange = { Intent.Edit(field, it).emit() },
        label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = type),
        singleLine = true,
    )
}

@Composable
private fun DialogSwitch(state: Normal, emit: Intent.() -> Unit) {
    val dismiss = { Intent.Dismiss.emit() }
    val confirm = { Intent.Confirm.emit() }
    // 确认时再次展示实际地址，避免把授权授予编辑前的服务。
    when (val dialog = state.dialog) {
        VectorDialog.Credentials -> Credentials(emit)
        is VectorDialog.Consent -> AppConfirmDialog(
            title = stringResource(R.string.vector_enable),
            message = stringResource(R.string.vector_consent, dialog.address),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        is VectorDialog.AutoConsent -> AppConfirmDialog(
            title = stringResource(R.string.vector_auto),
            message = stringResource(R.string.vector_auto_consent, dialog.address),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        is VectorDialog.Select -> AppConfirmDialog(
            title = stringResource(R.string.vector_set_default),
            message = stringResource(
                R.string.vector_switch,
                dialog.name,
                dialog.affectedBooks,
                dialog.address
            ),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        is VectorDialog.Delete -> AppDangerDialog(
            title = stringResource(R.string.delete),
            message = stringResource(R.string.vector_delete, dialog.name),
            confirmText = stringResource(R.string.delete),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        VectorDialog.Replace -> AppConfirmDialog(
            title = stringResource(R.string.vector_verify_save),
            message = stringResource(R.string.vector_replace),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        VectorDialog.Reset -> AppDangerDialog(
            title = stringResource(R.string.vector_reset),
            message = stringResource(R.string.vector_reset_message),
            confirmText = stringResource(R.string.reset),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        VectorDialog.Discard -> AppConfirmDialog(
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            onDismissRequest = dismiss, onConfirm = confirm,
        )

        null -> Unit
    }
}

@Composable
private fun Credentials(emit: Intent.() -> Unit) {
    // 一次性输入不用 rememberSaveable，避免密钥进入系统保存的页面状态。
    var key by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    AppConfirmDialog(
        title = stringResource(R.string.tool_settings_auth_mode),
        message = stringResource(R.string.vector_credentials),
        onDismissRequest = { Intent.Dismiss.emit() },
        onConfirm = { Intent.Bind(key, headers).emit() },
    ) {
        PageOutlinedTextField(
            value = key, onValueChange = { key = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.api_key)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        PageOutlinedTextField(
            value = headers,
            onValueChange = { headers = it },
            minLines = 2,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.custom_headers_editor_title)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
    }
}

@Preview
@Composable
private fun VectorSettingsPreview() {
    AppTheme(dynamicColor = false) { VectorSettingsLayout(Normal()) {} }
}

@Preview
@Composable
private fun ProfilesPreview() {
    val item = VectorProfileItem("example", "Local", "embedding", 768, selected = true)
    AppTheme(dynamicColor = false) {
        VectorSettingsLayout(Normal(page = VectorPage.Profiles, profiles = listOf(item))) {}
    }
}
