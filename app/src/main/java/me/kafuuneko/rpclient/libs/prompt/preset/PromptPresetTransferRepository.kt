package me.kafuuneko.rpclient.libs.prompt.preset

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * 提示词便携包的文件边界。
 * - 文件读写在 IO 调度器执行，Activity 仅提供系统选择的 URI。
 * - 限制输入体积并拒绝损坏的 UTF-8，解析成功后再由预设仓库原子写入。
 */
class PromptPresetTransferRepository(
    private val mContext: Context,
    private val mCodec: SillyTavernPresetCodec,
) {
    /**
     * 检查系统文档，仅解析预览，不写数据库。
     * @param uri 获得读取授权的文档 URI。
     * @return 文件类型及已校验的领域快照。
     */
    suspend fun inspectImport(uri: Uri): PromptPresetImportInspection =
        withContext(Dispatchers.IO) {
            // 先检查实际字节数与编码，不信任文档元数据。
            val source =
                requireNotNull(mContext.contentResolver.openInputStream(uri)) { "Cannot read prompt preset" }
            val bytes = source.use(::readBounded)
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val json = decoder.decode(ByteBuffer.wrap(bytes)).toString()
            // 原生格式保留重复键和版本检查，不能通过中间 JSON 树重新编码。
            when (mCodec.detectFormat(json)) {
                ImportedPresetFormat.RpClient -> PromptPresetImportInspection.RpClientPreset(
                    PromptPresetCodec.decode(json)
                )

                ImportedPresetFormat.SillyTavern -> PromptPresetImportInspection.SillyTavernPreset(
                    mCodec.parse(json, displayName(uri))
                )

                ImportedPresetFormat.RegexScript -> PromptPresetImportInspection.RegexScriptsFile
                ImportedPresetFormat.Unknown -> PromptPresetImportInspection.UnsupportedFormat
            }
        }

    /** 名称查询失败时允许用户手填，绝不使用 URI 路径作为名称。 */
    private fun displayName(uri: Uri): String {
        val column = OpenableColumns.DISPLAY_NAME
        return runCatching {
            mContext.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(column)) else null
            }
        }.getOrNull().orEmpty().substringAfterLast('/').substringAfterLast('\\').trim()
    }

    /**
     * 写入点击导出时捕获的快照，文件选择期间的编辑不会替换导出内容。
     * @param uri 获得写入授权的文档 URI。
     * @param json 已校验的便携包快照。
     */
    suspend fun exportPreset(uri: Uri, json: String) = withContext(Dispatchers.IO) {
        require(json.toByteArray(Charsets.UTF_8).size <= PromptPresetCodec.MAX_BYTES) { "Prompt preset exceeds size limit" }
        requireNotNull(
            mContext.contentResolver.openOutputStream(
                uri,
                "wt"
            )
        ) { "Cannot write prompt preset" }
            .bufferedWriter(Charsets.UTF_8).use { it.write(json) }
    }

    /** 在缓冲区追加前检查字节上限，不信任文档提供者报告的文件大小。 */
    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            require(output.size() + count <= PromptPresetCodec.MAX_BYTES) { "Prompt preset exceeds size limit" }
            output.write(buffer, 0, count)
        }
    }
}

/** 文档选择结果，只有第三方预设需要进一步确认。 */
sealed interface PromptPresetImportInspection {
    data class RpClientPreset(val portable: PortablePromptPreset) : PromptPresetImportInspection
    data class SillyTavernPreset(val parsed: ParsedSillyTavernPreset) : PromptPresetImportInspection
    data object RegexScriptsFile : PromptPresetImportInspection
    data object UnsupportedFormat : PromptPresetImportInspection
}
