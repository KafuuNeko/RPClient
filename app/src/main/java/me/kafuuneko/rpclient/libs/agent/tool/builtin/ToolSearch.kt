package me.kafuuneko.rpclient.libs.agent.tool.builtin

import me.kafuuneko.rpclient.libs.memory.MemoryRetriever

/** 已授权结果按短语和分词相关性排序，空查询保留调用方的目录顺序。 */
internal fun <T> List<T>.rankToolResults(query: String, fields: (T) -> List<String>): List<T> {
    val phrase = query.trim()
    if (phrase.isEmpty()) return this
    val terms = MemoryRetriever.terms(phrase)
    return map { item ->
        val values = fields(item)
        val hits = values.flatMap { MemoryRetriever.terms(it) }.toSet().intersect(terms).size
        val phraseBonus =
            if (values.any { it.contains(phrase, ignoreCase = true) }) terms.size + 1 else 0
        item to hits + phraseBonus
    }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}
