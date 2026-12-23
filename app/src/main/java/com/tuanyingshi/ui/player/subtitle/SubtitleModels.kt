package com.tuanyingshi.ui.player.subtitle

/** 一条已解析的字幕（时间单位：毫秒）。 */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/** 已导入的外部字幕轨道。 */
data class ExternalSubtitleTrack(
    val id: String,
    val name: String,
    val fileName: String,
    val sourceUrl: String? = null,
    val cueCount: Int = 0,
)

/** 字幕样式与偏移设置（全部持久化到 SharedPreferences）。 */
data class SubtitleSettings(
    val enabled: Boolean = true,
    /** 时间偏移（毫秒）：正值让字幕延后，负值让字幕提前。 */
    val offsetMs: Long = 0L,
    val fontSizeSp: Float = 20f,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val outlineColorArgb: Long = 0xFF000000L,
    val outlineWidthDp: Float = 2f,
    val backgroundAlpha: Float = 0.45f,
    /** 距视频底部的距离（dp），越大越靠上。 */
    val bottomMarginDp: Float = 48f,
    /** 当前选中的外部字幕轨道 id；null 表示不显示外部字幕。 */
    val activeTrackId: String? = null,
    /** 是否使用内嵌字幕（为 true 时渲染 Media3 上报的字幕文本）。 */
    val useEmbedded: Boolean = false,
)
