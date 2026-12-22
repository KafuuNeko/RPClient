package me.kafuuneko.rpclient.feature.generationsettings

import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsDialogState
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiIntent
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiState
import me.kafuuneko.rpclient.feature.generationsettings.presentation.hasInvalidTokenRelationship
import me.kafuuneko.rpclient.feature.generationsettings.presentation.toGenerationParametersState
import me.kafuuneko.rpclient.feature.generationsettings.presentation.toProviderSummary
import me.kafuuneko.rpclient.feature.llmprovideredit.LLMProviderEditActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 当前对话模型生成参数与 Prompt 后处理设置页的状态持有者。
 *
 * 核心职责：
 * - 加载全局当前激活的对话模型快照，无可用模型时安全结束页面。
 * - 校验并持久化采样参数、Token 上下限及模型级 Prompt 后处理模式。
 * - 支持跳转当前模型完整编辑页，并在返回恢复时同步最新配置。
 */
class GenerationSettingsViewModel :
    CoreViewModelWithEvent<GenerationSettingsUiIntent, GenerationSettingsUiState>(
        initStatus = GenerationSettingsUiState.None,
    ), KoinComponent {
    private val mLLMRepository by inject<LLMRepository>()

    /** 初始化读取当前激活模型配置；若已无启用模型则提示并退出页面。 */
    @UiIntentObserver(GenerationSettingsUiIntent.Init::class)
    private suspend fun onInit() {
        if (!isStateOf<GenerationSettingsUiState.None>()) return
        val selectedProvider = loadSelectedProvider()
        if (selectedProvider == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.no_enabled_model).tryEmit()
            GenerationSettingsUiState.finished(GenerationSettingsUiState.None).setup()
            return
        }
        buildNormalState(selectedProvider).setup()
    }

    /** 页面从模型编辑页返回后刷新快照；若已无可用模型则自动退出。 */
    @UiIntentObserver(GenerationSettingsUiIntent.Resume::class)
    private suspend fun onResume() {
        val current = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        val selectedProvider = loadSelectedProvider()
        if (selectedProvider == null) {
            GenerationSettingsUiState.finished(current).setup()
            return
        }
        val refreshed = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        // 刷新模型后再核对弹窗归属，不能把旧模型的输入套到新模型上。
        val retainedDialog = if (refreshed.provider.id == selectedProvider.id) {
            refreshed.dialogState
        } else {
            GenerationSettingsDialogState.None
        }
        buildNormalState(
            provider = selectedProvider,
            dialogState = retainedDialog,
        ).setup()
    }

    /** 结束页面并保留上一帧可渲染状态。 */
    @UiIntentObserver(GenerationSettingsUiIntent.Back::class)
    private fun onBack() {
        if (uiStateFlow.value is GenerationSettingsUiState.Finished) return
        GenerationSettingsUiState.finished(uiStateFlow.value).setup()
    }

    /** 打开当前模型对应的完整编辑页。 */
    @UiIntentObserver(GenerationSettingsUiIntent.OpenProviderEdit::class)
    private fun onOpenProviderEdit() {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        AppViewEvent.StartActivity(
            activity = LLMProviderEditActivity::class.java,
            extras = Bundle().apply {
                putLong(LLMProviderEditActivity.EXTRA_PROVIDER_ID, uiState.provider.id)
            },
        ).tryEmit()
    }

    /**
     * 弹出指定生成参数的快捷编辑弹窗，从数据库读取最新值作为初始草稿。
     *
     * @param intent 待编辑的生成参数。
     */
    @UiIntentObserver(GenerationSettingsUiIntent.ShowParameterDialog::class)
    private suspend fun onShowParameterDialog(intent: GenerationSettingsUiIntent.ShowParameterDialog) {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        if (uiState.dialogState != GenerationSettingsDialogState.None) return
        // 在 IO 线程读取最新实体，避免覆盖其他页面刚保存的数值。
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(uiState.provider.id)
        } ?: return
        val current = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        if (current.dialogState != GenerationSettingsDialogState.None) return
        if (current.provider.id != provider.id) return
        // 打开弹窗并填充当前数值草稿。
        current.copy(
            dialogState = GenerationSettingsDialogState.EditParameter(
                parameter = intent.parameter,
                draftValue = intent.parameter.valueOf(provider),
            ),
        ).setup()
    }

    /**
     * 更新参数编辑弹窗中的草稿文本。
     *
     * @param intent 尚未提交的参数文本。
     */
    @UiIntentObserver(GenerationSettingsUiIntent.ChangeParameterDraft::class)
    private fun onChangeParameterDraft(intent: GenerationSettingsUiIntent.ChangeParameterDraft) {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? GenerationSettingsDialogState.EditParameter ?: return
        uiState.copy(dialogState = dialog.copy(draftValue = intent.value)).setup()
    }

    /** 校验并持久化弹窗中编辑的模型生成参数。 */
    @UiIntentObserver(GenerationSettingsUiIntent.ConfirmParameter::class)
    private suspend fun onConfirmParameter() {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? GenerationSettingsDialogState.EditParameter ?: return
        // 读取最新实体后应用协议能力与 Token 关系校验。
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(uiState.provider.id)
        } ?: return
        val updatedProvider = dialog.parameter.updateProviderOrNull(provider, dialog.draftValue)
        if (updatedProvider == null) {
            val messageRes = if (dialog.hasInvalidTokenRelationship(provider)) {
                R.string.max_tokens_must_be_less_than_context
            } else {
                R.string.generation_params_invalid
            }
            AppViewEvent.PopupToastMessageByResId(messageRes).tryEmit()
            return
        }
        // 持久化更新到数据库并刷新页面参数快照。
        withContext(Dispatchers.IO) {
            mLLMRepository.saveProvider(updatedProvider)
        }
        val current = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        if (current.provider.id != updatedProvider.id) return
        current.copy(
            parameters = updatedProvider.toGenerationParametersState(),
            dialogState = GenerationSettingsDialogState.None,
        ).setup()
    }

    /**
     * 更新当前模型绑定的 Prompt 后处理模式并落库。
     *
     * @param intent 当前模型要使用的后处理策略。
     */
    @UiIntentObserver(GenerationSettingsUiIntent.SelectPostProcessingMode::class)
    private suspend fun onSelectPostProcessingMode(
        intent: GenerationSettingsUiIntent.SelectPostProcessingMode,
    ) {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        // 读取当前供应商实体并写入新的后处理枚举序号。
        val provider = withContext(Dispatchers.IO) {
            mLLMRepository.getProviderById(uiState.provider.id)
        } ?: return
        val updatedProvider = provider.copy(promptPostProcessingMode = intent.mode.ordinal)
        withContext(Dispatchers.IO) {
            mLLMRepository.saveProvider(updatedProvider)
        }
        val current = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        if (current.provider.id != updatedProvider.id) return
        // 同步刷新页面展示状态。
        current.copy(postProcessingMode = intent.mode).setup()
    }

    /** 关闭当前打开的编辑弹窗。 */
    @UiIntentObserver(GenerationSettingsUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<GenerationSettingsUiState.Normal>() ?: return
        if (uiState.dialogState == GenerationSettingsDialogState.None) return
        uiState.copy(dialogState = GenerationSettingsDialogState.None).setup()
    }

    /** 解析当前全局激活且已启用的对话模型配置。 */
    private suspend fun loadSelectedProvider(): LLMProvider? {
        val providers = withContext(Dispatchers.IO) {
            mLLMRepository.getEnabledProviders()
        }
        val currentId = AppModel.currentLLMProvider
        return providers.firstOrNull { it.id == currentId } ?: providers.firstOrNull()
    }

    /** 从模型实体构建页面常规展示状态。 */
    private fun buildNormalState(
        provider: LLMProvider,
        dialogState: GenerationSettingsDialogState = GenerationSettingsDialogState.None,
    ): GenerationSettingsUiState.Normal {
        return GenerationSettingsUiState.Normal(
            provider = provider.toProviderSummary(),
            parameters = provider.toGenerationParametersState(),
            postProcessingMode = PromptPostProcessingMode.fromOrdinal(
                provider.promptPostProcessingMode,
            ),
            dialogState = dialogState,
        )
    }
}
