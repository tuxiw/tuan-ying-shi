package com.tuanyingshi.ui.player.danmaku

import com.tuanyingshi.data.remote.dandanplay.DanmakuItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地 / 网络弹幕文件解析器。
 *
 * 支持：
 * - Bilibili XML（`<d p="time,mode,size,color,...">文本</d>`）
 * - ASS / SSA（`Dialogue: ...`）
 * - SRT / VTT（按字幕出现时间转为滚动弹幕）
 * - JSON 数组（`[{"time":12.5,"text":"...","color":"#FFFFFF","mode":1}]`）
 */
object DanmakuParser {

    fun parse(fileName: String, content: String): List<DanmakuItem> {
        val text = content.replace("\uFEFF", "")
        return when {
            fileName.contains(".xml", true) || text.trimStart().startsWith("<i") || text.contains("<d p=") ->
                parseBilibiliXml(text)
            fileName.contains(".ass", true) || fileName.contains(".ssa", true) || text.contains("[Events]") ->
                parseAss(text)
            fileName.contains(".json", true) || text.trimStart().startsWith("[") ->
                parseJson(text)
            else -> parseSrt(text)
        }.filter { it.text.isNotBlank() && it.time >= 0 }
            .sortedBy { it.time }
    }

    /** Bilibili XML：`p="秒,模式,字号,十进制颜色,发送时间戳,..."`，颜色可带 alpha 高位。 */
    internal fun parseBilibiliXml(text: String): List<DanmakuItem> {
        val regex = Regex("<d\\s+p=\"([^\"]+)\"[^>]*>(.*?)</d>", RegexOption.DOT_MATCHES_ALL)
        return regex.findAll(text).mapNotNull { m ->
            val fields = m.groupValues[1].split(',')
            val time = fields.firstOrNull()?.toDoubleOrNull() ?: return@mapNotNull null
            val mode = when (fields.getOrNull(1)?.toIntOrNull()) {
                4 -> 4 // 底部
                5 -> 5 // 顶部
                else -> 1 // 滚动
            }
            val colorInt = fields.getOrNull(3)?.toLongOrNull()
            val color = colorInt?.let { decimalColorToHex(it and 0xFFFFFF) } ?: "#FFFFFF"
            val content = unescapeXml(m.groupValues[2].trim())
            DanmakuItem(time = time, text = content, color = color, mode = mode)
        }.toList()
    }

    internal fun parseAss(text: String): List<DanmakuItem> {
        var columns: List<String>? = null
        var inEvents = false
        val result = mutableListOf<DanmakuItem>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("[", ignoreCase = false)) {
                inEvents = line.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!inEvents) continue
            when {
                line.startsWith("Format:", true) ->
                    columns = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                line.startsWith("Dialogue:", true) -> {
                    val cols = columns ?: listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
                    val values = line.substringAfter(':').split(',', limit = cols.size)
                    if (values.size < cols.size) continue
                    val map = cols.zip(values).toMap()
                    val time = parseAssSeconds(map["start"].orEmpty()) ?: continue
                    val content = map["text"].orEmpty()
                        .replace(Regex("\\{[^{}]*\\}"), "")
                        .replace("\\N", " ")
                        .replace("\\n", " ")
                        .replace("\\h", " ")
                        .trim()
                    if (content.isNotEmpty()) result.add(DanmakuItem(time = time, text = content))
                }
            }
        }
        return result
    }

    internal fun parseSrt(text: String): List<DanmakuItem> {
        val result = mutableListOf<DanmakuItem>()
        for (block in text.split(Regex("\\n[ \\t]*\\n"))) {
            val lines = block.lineSequence().map { it.trim() }.toList()
            val timeLine = lines.firstOrNull { it.contains("-->") } ?: continue
            val start = timeLine.substringBefore("-->").trim().replace(',', '.')
            val time = parseTimestampSeconds(start) ?: continue
            val body = lines.dropWhile { !it.contains("-->") }.drop(1)
                .joinToString(" ") { it.replace(Regex("<[^>]+>"), "") }.trim()
            if (body.isNotEmpty()) result.add(DanmakuItem(time = time, text = body))
        }
        return result
    }

    internal fun parseJson(text: String): List<DanmakuItem> {
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val rawTime = o.optDouble("time", o.optDouble("playTimeMillis", -1.0))
            if (rawTime < 0) return@mapNotNull null
            val time = if (rawTime > 100_000) rawTime / 1000.0 else rawTime
            val content = o.optString("text", o.optString("content", "")).trim()
            val mode = o.optInt("mode", 1).let { if (it == 4 || it == 5) it else 1 }
            val color = o.optString("color", "#FFFFFF")
            DanmakuItem(time = time, text = content, color = color, mode = mode)
        }
    }

    private fun parseAssSeconds(raw: String): Double? {
        val m = Regex("^(\\d+):(\\d{2}):(\\d{2})[.](\\d{1,3})$").matchEntire(raw.trim()) ?: return null
        return m.groupValues[1].toDouble() * 3600 +
            m.groupValues[2].toDouble() * 60 +
            m.groupValues[3].toDouble() +
            m.groupValues[4].padEnd(3, '0').toDouble() / 1000.0
    }

    private fun parseTimestampSeconds(raw: String): Double? {
        val m = Regex("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})$").matchEntire(raw) ?: return null
        return m.groupValues[1].ifEmpty { "0" }.toDouble() * 3600 +
            m.groupValues[2].toDouble() * 60 +
            m.groupValues[3].toDouble() +
            m.groupValues[4].padEnd(3, '0').toDouble() / 1000.0
    }

    private fun decimalColorToHex(value: Long): String =
        "#%06X".format(value and 0xFFFFFF)

    private fun unescapeXml(raw: String): String = raw
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
