package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 搜索历史关键词（与观看历史无关）。
 *
 * 用 `tuanying_prefs` 中单个字符串按顺序保存，最近搜索的排在最前；
 * 不用 `getStringSet` 是因为 Set 不保证顺序，历史词必须按「最近使用」展示。
 */
object SearchHistoryPrefs {
    private const val KEY_HISTORY = "search_history_keywords"
    /** 正常关键词不会包含的控制字符，用作分隔符。 */
    private const val SEP = "\u0001"
    private const val MAX_HISTORY = 12

    private val prefs = TuanyingApp.getInstance().preferences

    private fun read(): List<String> = prefs.getString(KEY_HISTORY, "").orEmpty()
        .split(SEP)
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    private val _keywords = MutableStateFlow(read())
    val keywords: StateFlow<List<String>> = _keywords.asStateFlow()

    /** 新增一个搜索词：去重（忽略大小写）、置顶、最多保留 [MAX_HISTORY] 条。 */
    fun add(keyword: String) {
        val q = keyword.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _keywords.value.filterNot { it.equals(q, ignoreCase = true) })
            .take(MAX_HISTORY)
        prefs.edit().putString(KEY_HISTORY, next.joinToString(SEP)).apply()
        _keywords.value = next
    }

    /** 清空全部搜索历史。 */
    fun clear() {
        prefs.edit().remove(KEY_HISTORY).apply()
        _keywords.value = emptyList()
    }
}
