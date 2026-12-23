package com.tuanyingshi.danmaku

import com.tuanyingshi.danmaku.ui.parseDanmakuTimeSpans
import org.junit.Assert.assertEquals
import org.junit.Test

private fun String.at(range: androidx.compose.ui.text.TextRange): String =
    substring(range.start, range.end)

/** 弹幕时间戳解析的纯 JVM 回归测试。 */
class ParseDanmakuTimeSpansTest {

    @Test
    fun `parses mm ss timestamps`() {
        val spans = parseDanmakuTimeSpans("这里 2:09 看这里")
        assertEquals(1, spans.size)
        assertEquals(2 * 60_000L + 9_000L, spans[0].timeMillis)
        assertEquals("2:09", "这里 2:09 看这里".at(spans[0].range))
    }

    @Test
    fun `parses leading zero and h mm ss`() {
        assertEquals(2 * 60_000L + 9_000L, parseDanmakuTimeSpans("02:09").single().timeMillis)
        val h = parseDanmakuTimeSpans("1:02:09").single()
        assertEquals((3600 + 2 * 60 + 9) * 1000L, h.timeMillis)
        assertEquals("1:02:09", "1:02:09".at(h.range))
    }

    @Test
    fun `returns multiple spans in order`() {
        val text = "开始 0:30 到 3:45 结束"
        val spans = parseDanmakuTimeSpans(text)
        assertEquals(2, spans.size)
        assertEquals(30_000L, spans[0].timeMillis)
        assertEquals(3 * 60_000L + 45_000L, spans[1].timeMillis)
        assertEquals("0:30", text.at(spans[0].range))
        assertEquals("3:45", text.at(spans[1].range))
    }

    @Test
    fun `rejects invalid and non standard forms`() {
        for (text in listOf("2:9", "9:99", "1:99:00", "1:02:99", "123:45", "a2:09", "2:09b")) {
            assertEquals("应拒绝：$text", 0, parseDanmakuTimeSpans(text).size)
        }
    }

    @Test
    fun `handles blank and no timestamp text`() {
        assertEquals(0, parseDanmakuTimeSpans("").size)
        assertEquals(0, parseDanmakuTimeSpans("今天天气不错").size)
    }
}
