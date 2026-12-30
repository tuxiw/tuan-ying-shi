package com.tuanyingshi.ui.components

import androidx.compose.ui.graphics.Color
import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.domain.model.SourceCandidate

/**
 * 数据源选择器「详细模式」的资源解析工具。
 *
 * 这里只做纯数据转换（候选源 → 可筛选/可展示的资源条目、URL 断行、延迟色标），
 * 与 Compose UI 解耦，便于单独测试与复用。
 */

/** 详细模式资源条目：某源某线路下的一集，附从名称解析出的属性。 */
internal data class ResourceEntry(
    val candidate: SourceCandidate,
    val lineIndex: Int,
    val lineName: String,
    val episode: Episode,
    val index: Int,
    val resolution: String?,
    val subtitle: String?,
    val group: String?,
    /** 解析出的集序号（第 x 集/话）；解析不到用位置序号。 */
    val epNumber: Int?,
)

/** 把全部候选展开为资源条目列表（详细模式数据源）。 */
internal fun buildResourceEntries(candidates: List<SourceCandidate>): List<ResourceEntry> {
    val list = mutableListOf<ResourceEntry>()
    candidates.forEach { c ->
        // channelNames 与 channels 排序后的 key 对齐（见 SourceCandidate.channelNames 契约）
        val sortedLines = c.channels.keys.sorted()
        sortedLines.forEachIndexed { linePos, line ->
            val lineName = c.channelNames.getOrNull(linePos).orEmpty()
            c.channels[line].orEmpty().forEachIndexed { idx, ep ->
                val text = "$lineName ${ep.name}"
                list.add(
                    ResourceEntry(
                        candidate = c,
                        lineIndex = line,
                        lineName = lineName,
                        episode = ep,
                        index = idx,
                        resolution = parseResolution(text),
                        subtitle = parseSubtitle(text),
                        group = parseFansub(text),
                        epNumber = parseEpisodeNumber(ep.name) ?: (idx + 1),
                    ),
                )
            }
        }
    }
    return list
}

internal fun distinctNonNull(
    entries: List<ResourceEntry>,
    selector: (ResourceEntry) -> String?,
): List<String> = entries.mapNotNull(selector).distinct().sorted()

private val RESOLUTION_RE = Regex("(2160P|1080[PI]|1080P|720P|480P|360P|4K|蓝光|高清|超清|原画)", RegexOption.IGNORE_CASE)

/** 从线路/集名解析分辨率标签（统一为大写规范形，2160P 归一为 4K）。 */
private fun parseResolution(text: String): String? {
    val m = RESOLUTION_RE.find(text) ?: return null
    val v = m.value.uppercase().replace("1080I", "1080P")
    return if (v == "2160P") "4K" else v
}

private val SUBTITLE_RE = Regex("简中|简体中字|简体|简日|繁中|繁体|中字|中文字幕|双语|官方中字")

/** 从线路/集名解析字幕语言标签（归一为 简中 / 繁中 / 中字）。 */
private fun parseSubtitle(text: String): String? {
    val m = SUBTITLE_RE.find(text) ?: return null
    return when {
        m.value.startsWith("简") -> "简中"
        m.value.startsWith("繁") -> "繁中"
        else -> "中字"
    }
}

private val FANSUB_RE = Regex("[\\u4e00-\\u9fa5A-Za-z0-9]{1,12}(?:字幕组|汉化组)")

/** 从线路/集名解析字幕组名（如「千夏字幕组」）。 */
private fun parseFansub(text: String): String? = FANSUB_RE.find(text)?.value

private val EP_NUM_RE = Regex("第?\\s*(\\d{1,4})\\s*[集话話期]")
private val BARE_EP_NUM_RE = Regex("^\\s*(\\d{1,4})$")

/** 从集名解析集序号（「第 03 话」→ 3）；解析不到返回 null（调用方回退位置序号）。 */
private fun parseEpisodeNumber(name: String): Int? =
    EP_NUM_RE.find(name)?.groupValues?.get(1)?.toIntOrNull()
        ?: BARE_EP_NUM_RE.find(name.trim())?.groupValues?.get(1)?.toIntOrNull()

/**
 * 长链接默认按「单词」排版，一整串 URL 会溢出屏幕。每隔 24 个字符插入零宽空格，
 * 让 Compose Text 可以换行但显示内容不变（复制按钮使用原始 [url]）。
 */
internal fun breakableUrl(url: String): String =
    if (url.length <= 24) url else url.chunked(24).joinToString("\u200B")

/** 延迟着色：<200ms 绿、<600ms 黄、否则红，帮助用户快速判断线路快慢。 */
internal fun latencyColor(ms: Long): Color = when {
    ms < 200L -> Color(0xFF2E7D32)
    ms < 600L -> Color(0xFFF9A825)
    else -> Color(0xFFC62828)
}
