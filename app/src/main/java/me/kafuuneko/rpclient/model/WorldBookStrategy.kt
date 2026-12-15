package me.kafuuneko.rpclient.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry

/** 编辑器和条目列表共享同一组互斥策略，旧格式的双标志只在转换时处理。 */
enum class WorldBookStrategy(@StringRes val label: Int) {
    Constant(R.string.story_character_always),
    Keyword(R.string.vector_keyword),
    Vector(R.string.vector_strategy),
}

/** 旧数据中两个标志同时存在时优先常驻，避免意外上传条目。 */
val LorebookEntry.strategy: WorldBookStrategy
    get() = when {
        constant -> WorldBookStrategy.Constant
        vectorized -> WorldBookStrategy.Vector
        else -> WorldBookStrategy.Keyword
    }
