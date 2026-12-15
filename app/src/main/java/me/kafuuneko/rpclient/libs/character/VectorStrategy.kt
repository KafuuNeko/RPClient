package me.kafuuneko.rpclient.libs.character

import com.google.gson.JsonObject

/** 显式 false 优先于另一格式的旧值，字符串和数字不能开启上传策略。 */
internal fun JsonObject.vectorStrategy(extensions: JsonObject, embedded: Boolean): Boolean {
    val primary = if (embedded) extensions else this
    val fallback = if (embedded) this else extensions
    val value = primary.get("vectorized") ?: fallback.get("vectorized") ?: return false
    return value.isJsonPrimitive && value.asJsonPrimitive.isBoolean && value.asBoolean
}
