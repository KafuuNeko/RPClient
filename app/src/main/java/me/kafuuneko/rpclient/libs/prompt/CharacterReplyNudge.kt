package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.macro.MacroExpansion
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.prompt.macro.promptMacroExpander
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType

/**
 * 解析末尾用户轮次的回复引导，展开为空时用内置正文保留该轮次。
 * @param template 所选预设的角色回复兜底引导。
 * @param scope 本次对话的宏作用域。
 * @return 最终引导正文及实际引用的宏。
 */
internal fun resolveCharacterReplyNudge(template: String, scope: MacroScope): MacroExpansion {
    val expanded = promptMacroExpander.expand(template, scope)
    if (expanded.text.isNotBlank()) return expanded
    return promptMacroExpander.expand(PromptType.CharacterReplyNudge.defaultValue, scope)
}
