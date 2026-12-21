package me.kafuuneko.rpclient.libs.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.isOutputIncomplete
import me.kafuuneko.rpclient.libs.llm.model.isOutputTokenLimitReached
import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.utils.stripThinkBlocks
import java.security.MessageDigest

/** 只持有本轮请求需要的配置，不将鉴权信息、图片路径或配置原文写入缓存键。 */
internal class CaptionRequest(
    val provider: LLMProvider,
    val instruction: String,
    val epoch: Long,
) {
    val instructionHash = digest(instruction)
    val fingerprint = digest(
        listOf(
            provider.id,
            provider.updateTime,
            provider.protocol,
            provider.baseUrl,
            provider.model,
            provider.maxTokens,
            provider.temperature,
            provider.topP,
            provider.sendTemperature,
            provider.sendTopP,
        ).joinToString("\u0000")
    )

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * 识图请求只发送选中的本地附件与预设原文。
 * - 保留协议、凭据和传输配置，隔离聊天模型的系统指令与请求补丁。
 * - 手动预览和自动补齐使用同一响应校验。
 */
class ImageCaptionRecognizer(
    private val mModels: LLMRepository,
    private val mCaptions: ImageCaptionRepository,
    private val mImages: MessageImageRuntime,
    private val mCapabilities: ImageInputCapabilityResolver,
) {
    /** 显式绑定失效时不改用其他接收方。 */
    internal suspend fun selectedProvider(): LLMProvider? {
        if (!AppModel.imageCaptionEnabled) return null
        val id = AppModel.imageCaptionLLMProvider
        return if (id == 0L) mModels.getSelectedProvider()
        else mModels.getProviderById(id)?.takeIf { it.isEnabled }
    }

    /** 按本次选择固定识图目标。已填描述的消息不依赖配置可用性。 */
    internal suspend fun request(instruction: String): CaptionRequest? =
        selectedProvider()?.let { CaptionRequest(it, instruction, mCaptions.epoch) }

    /** 视觉模型接受独立的用户输入，即使原始附件来自角色或系统。 */
    internal suspend fun recognize(
        request: CaptionRequest,
        attachment: MessageImageWithFile
    ): ImageCaptionCache {
        val provider = request.provider
        mCapabilities.requireImages(provider.toConfig())
        check(mCaptions.find(attachment.image.imageUuid) == attachment)
        val image = mImages.prepareAttachment(attachment)
        val message = LLMMessage(
            role = LLMMessageRole.User,
            content = request.instruction,
            blocks = listOf(
                LLMContentBlock.Text(request.instruction),
                LLMContentBlock.Image(image)
            ),
        )
        // 读取文件期间用户可能已撤销上传或修改目标，发送前再次验证。
        currentCoroutineContext().ensureActive()
        check(selectedProvider() == provider && mCaptions.epoch == request.epoch)
        // 推理与正文可能共用输出预算，沿用所选模型上限和统一的脱敏调试日志。
        val response = mModels.generateWithProvider(
            provider = provider.copy(
                systemPrompt = "",
                requestBodyPatchJson = "{}",
            ),
            request = LLMGenerationRequest(messages = listOf(message), isPromptFinalized = true),
        )
        // 截断或只有推理的内容不能成为以后每次都复用的描述。
        currentCoroutineContext().ensureActive()
        check(selectedProvider() == provider && mCaptions.epoch == request.epoch)
        if (response.isOutputTokenLimitReached()) {
            throw LLMEmptyResponseException(outputTokenLimitReached = true)
        }
        val text = response.content.stripThinkBlocks().trim()
        check(
            !response.isOutputIncomplete() && text.isNotBlank() && !text.contains(
                "<think>",
                ignoreCase = true
            )
        )
        check(ImageCaptionRepository.isValidLength(text))
        return ImageCaptionCache(
            fileHash = requireNotNull(attachment.file).hash,
            configFingerprint = request.fingerprint,
            instructionHash = request.instructionHash,
            caption = text,
        )
    }
}

/** 统一识别无正文和正文未写完两种截断，保留模型适配器上报的原因。 */
internal fun Throwable.isCaptionOutputLimit(): Boolean =
    (classifyGenerationFailure(this) as? GenerationFailure.EmptyResponse)?.outputTokenLimitReached == true
