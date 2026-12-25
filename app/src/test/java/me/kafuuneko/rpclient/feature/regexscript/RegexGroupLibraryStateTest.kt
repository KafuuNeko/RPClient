package me.kafuuneko.rpclient.feature.regexscript

import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证组库与绑定页共用的普通组列表及上下移动边界。 */
class RegexGroupLibraryStateTest {
    /** 全局组始终置顶，搜索结果不能用于调整完整目录的顺序。 */
    @Test
    fun filteredLibraryKeepsGlobalGroupAndDisablesReordering() {
        val global = RegexGroupInfo(id = 0, name = "Global", revision = 1, size = 0)
        val first = global.copy(id = 1, name = "First")
        val last = global.copy(id = 2, name = "Last")
        val groups = listOf(global, first, last)
        // 全局组不参与普通组之间的相邻交换。
        val state = RegexScriptUiState.Normal(groups = groups, visibleGroups = groups)
        assertEquals(listOf(first, last), state.bindingOptions)
        assertFalse(state.canMoveGroupUp(first.id))
        assertTrue(state.canMoveGroupDown(first.id))
        assertTrue(state.canMoveGroupUp(last.id))
        assertFalse(state.canMoveGroupDown(last.id))

        // 搜索隐藏前一项后，保留全局组并禁用移动。
        val filtered = state.copy(query = "Last", visibleGroups = listOf(last))
        assertEquals(global, filtered.globalGroup)
        assertEquals(listOf(last), filtered.bindingOptions)
        assertFalse(filtered.canMoveGroupUp(last.id))
    }
}
