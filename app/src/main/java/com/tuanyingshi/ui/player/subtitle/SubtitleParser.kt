package com.tuanyingshi.ui.player.subtitle

import kotlin.math.roundToLong

/**
 * 外部字幕解析器：支持 SRT / WebVTT / ASS / SSA / 类 SRT 的 TXT。
 *
 * 统一输出 [SubtitleCue] 列表；ASS 的特效标签与 VTT 的内联标签会被剥离，
 * 只保留可读文本与换行，方便用 Compose 渲染并做偏移 / 字号 / 样式调整。
 */
object SubtitleParser {

    fun parse(fileName: String, content: String): List<SubtitleCue> {
        val text = content.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n')
        return when (fileName.substringAfterLast('.').lowercase()) {
            "ass", "ssa" -> parseAss(text)
            "vtt" -> parseVtt(text)
            else -> parseSrt(text)
        }.filter { it.text.isNotBlank() && it.endMs > it.startMs }
            .sortedBy { it.startMs }
    }

    /** SRT：序号 + `HH:MM:SS,mmm --> HH:MM:SS,mmm` + 文本块。 */
    internal fun parseSrt(text: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val blocks = text.split(Regex("\n[ \t]*\n"))
        for (block in blocks) {
            val lines = block.lineSequence().map { it.trimEnd() }.toList()
            val timeIndex = lines.indexOfFirst { it.contains("-->") }
            if (timeIndex < 0) continue
            val times = parseTimeRange(lines[timeIndex]) ?: continue
            val body = lines.drop(timeIndex + 1)
                // 有些 SRT 在文本里自带序号行或空行，这里只去掉首尾空行
                .dropWhile { it.isBlank() }
                .dropLastWhile { it.isBlank() }
                .joinToString("\n") { stripHtmlTags(it) }
            if (body.isNotBlank()) {
                cues.add(SubtitleCue(times.first, times.second, body))
            }
        }
        return cues
    }

    /** WebVTT：跳过 WEBVTT / NOTE / STYLE / REGION 头块，时间分隔符可为 `.` 或 `,`。 */
    internal fun parseVtt(text: String): List<SubtitleCue> {
        val body = substringAfterFirstLineStartingWith(text, "WEBVTT")
        val cues = mutableListOf<SubtitleCue>()
        for (block in body.split(Regex("\n[ \t]*\n"))) {
            val lines = block.lineSequence().map { it.trimEnd() }.toList()
            if (lines.isEmpty()) continue
            val first = lines.first().trim()
            if (first.startsWith("NOTE") || first.startsWith("STYLE") || first.startsWith("REGION")) continue
            val timeIndex = lines.indexOfFirst { it.contains("-->") }
            if (timeIndex < 0) continue
            val times = parseTimeRange(lines[timeIndex]) ?: continue
            val content = lines.drop(timeIndex + 1)
                .dropWhile { it.isBlank() }
                .dropLastWhile { it.isBlank() }
                .joinToString("\n") { stripHtmlTags(it) }
            if (content.isNotBlank()) cues.add(SubtitleCue(times.first, times.second, content))
        }
        return cues
    }

    /** ASS/SSA：解析 `[Events]` 的 `Dialogue:` 行，按 Format 表头取 Start / End / Text 列。 */
    internal fun parseAss(text: String): List<SubtitleCue> {
        val inEvents = text.contains("[Events]", ignoreCase = true)
        val lines = text.lineSequence().map { it.trim() }.toList()
        var formatColumns: List<String>? = null
        var eventsStarted = !inEvents
        val cues = mutableListOf<SubtitleCue>()
        for (line in lines) {
            if (line.startsWith("[", ignoreCase = false)) {
                eventsStarted = line.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!eventsStarted) continue
            when {
                line.startsWith("Format:", ignoreCase = true) ->
                    formatColumns = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                line.startsWith("Dialogue:", ignoreCase = true) -> {
                    val cols = formatColumns ?: defaultAssColumns
                    val values = line.substringAfter(':').split(',', limit = cols.size)
                    if (values.size < cols.size) continue
                    val map = cols.zip(values).toMap()
                    val start = parseAssTime(map["start"].orEmpty()) ?: continue
                    val end = parseAssTime(map["end"].orEmpty()) ?: continue
                    val content = cleanAssText(map["text"].orEmpty())
                    if (content.isNotBlank()) cues.add(SubtitleCue(start, end, content))
                }
            }
        }
        return cues
    }

    private val defaultAssColumns = listOf(
        "layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text"
    )

    private fun substringAfterFirstLineStartingWith(text: String, prefix: String): String {
        var index = 0
        while (index < text.length) {
            val nl = text.indexOf('\n', index)
            val line = text.substring(index, if (nl < 0) text.length else nl).trim()
            if (line.startsWith(prefix, ignoreCase = true)) {
                return if (nl < 0) "" else text.substring(nl + 1)
            }
            if (nl < 0) break
            index = nl + 1
        }
        return text
    }

    private fun parseTimeRange(line: String): Pair<Long, Long>? {
        val parts = line.trim().split(Regex("\\s*-->\\s*"), limit = 2)
        if (parts.size != 2) return null
        val start = parseTimestamp(parts[0].trim().substringBefore(' ')) ?: return null
        val end = parseTimestamp(parts[1].trim().substringBefore(' ')) ?: return null
        return start to end
    }

    /** `HH:MM:SS,mmm` 或 `HH:MM:SS.mmm`（HH 可省略）。 */
    private fun parseTimestamp(raw: String): Long? {
        val m = Regex("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})$").matchEntire(raw) ?: return null
        val hours = m.groupValues[1].ifEmpty { "0" }.toLong()
        val minutes = m.groupValues[2].toLong()
        val seconds = m.groupValues[3].toLong()
        val millis = m.groupValues[4].padEnd(3, '0').toLong()
        return ((hours * 3600 + minutes * 60 + seconds) * 1000) + millis
    }

    /** ASS 时间：`H:MM:SS.cc`（百分秒，也可能是 `.mmm`）。 */
    private fun parseAssTime(raw: String): Long? {
        val m = Regex("^(\\d+):(\\d{2}):(\\d{2})[.](\\d{1,3})$").matchEntire(raw.trim()) ?: return null
        val hours = m.groupValues[1].toLong()
        val minutes = m.groupValues[2].toLong()
        val seconds = m.groupValues[3].toLong()
        val frac = m.groupValues[4]
        val millis = if (frac.length == 2) frac.toLong() * 10 else frac.padEnd(3, '0').toLong()
        return ((hours * 3600 + minutes * 60 + seconds) * 1000) + millis
    }

    private fun stripHtmlTags(line: String): String = line
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    /** 去掉 ASS 的 `{\...}` 覆盖标签，把 `\N` / `\n` / `\h` 转成普通字符。 */
    private fun cleanAssText(raw: String): String = raw
        .replace(Regex("\\{[^{}]*\\}"), "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("\\h", " ")
        .trim()

    /** 供 UI 显示时间轴偏移等用途：毫秒 → `+1.5s` / `-0.5s`。 */
    fun formatOffset(offsetMs: Long): String {
        if (offsetMs == 0L) return "0s"
        val sign = if (offsetMs > 0) "+" else "-"
        val absSec = kotlin.math.abs(offsetMs) / 1000.0
        return "$sign${"%.1f".format(absSec)}s"
    }

    internal fun secondsToMs(seconds: Double): Long = (seconds * 1000.0).roundToLong()
}
