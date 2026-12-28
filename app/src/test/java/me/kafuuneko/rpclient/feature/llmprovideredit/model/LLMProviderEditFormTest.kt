package me.kafuuneko.rpclient.feature.llmprovideredit.model

import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.resolveFor
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 表单校验与实际请求必须遵守相同的采样开关。 */
class LLMProviderEditFormTest {
    /** 清空再禁用允许保存，重新启用空字段仍须补值。 */
    @Test
    fun disabledBlankSamplersDoNotBlockSavingOrReachTheRequest() {
        val form = LLMProviderEditForm(
            temperature = "",
            topP = "",
            sendTemperature = false,
            sendTopP = false,
        )
        val provider = requireNotNull(form.toProviderOrNull()).toConfig()
        val options = LLMGenerationOptions().resolveFor(provider)
        assertNull(options.temperature)
        assertNull(options.topP)
        assertNull(form.copy(sendTemperature = true).toProviderOrNull())
        assertNull(form.copy(sendTopP = true).toProviderOrNull())

        // 单独开启一个有效参数时，另一个空值仍然不会发送。
        val enabled = form.copy(temperature = "0.5", sendTemperature = true)
        val resolved =
            LLMGenerationOptions().resolveFor(requireNotNull(enabled.toProviderOrNull()).toConfig())
        assertEquals(0.5f, resolved.temperature)
        assertNull(resolved.topP)
    }
}
