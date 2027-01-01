package me.kafuuneko.rpclient.libs.prompt.preset

import me.kafuuneko.rpclient.libs.macro.MacroReference
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander

/** 错误只携带模板类型与必需槽，由界面定位字段并显示本地化提示。 */
internal class MissingPromptSlotException(val type: PromptType, val slot: String) :
    IllegalArgumentException("Prompt template is missing its required content slot")

/**
 * 编辑、导入和渲染共用正文槽校验，带参数的同名宏不能代替正文。
 * @param content 用户模板原文，空白表示省略整段资料。
 * @throws MissingPromptSlotException 非空模板遗漏必需的正文槽。
 */
internal fun PromptType.validateBodySlot(content: String) {
    val slot = bodySlot ?: return
    if (content.isBlank()) return
    if (MacroReference.parse(slot) !in promptMacroExpander.references(content)) {
        throw MissingPromptSlotException(this, slot)
    }
}

/**
 * 在本轮预设中展开参考模板，避免将记忆、剧情 JSON 或工具结果中的宏当作指令再次执行。
 * @param type 当前参考模板类型。
 * @param scope 本轮角色、人设及模板专用宏。
 * @param body 已经过滤的正文，无正文槽的提示只使用作用域中的宏。
 * @return 可直接注入的参考块，模板为空时返回空串。
 */
internal fun PromptTemplateSnapshot.renderReference(
    type: PromptType,
    scope: MacroScope,
    body: String,
): String {
    val template = values.getValue(type)
    if (template.isBlank()) return ""
    type.validateBodySlot(template)
    val local =
        type.bodySlot?.let { scope.withValues(mapOf(it to MacroValue.Literal(body))) } ?: scope
    return promptMacroExpander.expand(template, local).text
}
