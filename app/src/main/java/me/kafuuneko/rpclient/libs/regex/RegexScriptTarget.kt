package me.kafuuneko.rpclient.libs.regex

/** 编辑目标只指向实际脚本组，零表示全局组。角色和预设通过绑定选择普通组。 */
data class RegexScriptTarget(val groupId: Long) {
    init {
        require(groupId >= 0) { "Invalid regex group id" }
    }

    val scope: RegexScriptScope
        get() = if (groupId == 0L) RegexScriptScope.Global else RegexScriptScope.Manual
}
