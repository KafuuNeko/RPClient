package me.kafuuneko.rpclient.libs.regex

import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot

/** 两个外键互斥，内置预设没有可关联的数据库行。 */
data class RegexScriptTarget(
    val scope: RegexScriptScope,
    val characterId: Long? = null,
    val presetId: Long? = null,
    val groupId: Long? = null
) {
    init {
        require((scope == RegexScriptScope.Manual) == (groupId != null) && (groupId == null || groupId > 0))
        require(
            (scope == RegexScriptScope.Preset) == (presetId != null) &&
                presetId != PromptTemplateSnapshot.BUILTIN_ID
        ) { "Invalid regex preset target" }
        require((scope == RegexScriptScope.Character) == (characterId != null)) {
            "Character scope requires exactly one character id"
        }
    }
}
