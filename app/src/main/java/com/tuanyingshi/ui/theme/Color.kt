package com.tuanyingshi.ui.theme

import androidx.compose.ui.graphics.Color

// 暗色动漫风主色板（樱粉 + 紫 + 青）
val Pink80 = Color(0xFFF473B9)
val Purple80 = Color(0xFF9D7CE0)
val Cyan80 = Color(0xFF7CD0E0)

val DarkBackground = Color(0xFF0E0E12)
val DarkSurface = Color(0xFF16161C)
val DarkSurfaceVariant = Color(0xFF23232C)

val RatingColor = Color(0xFFFFB020)
val OnDark = Color(0xFFEDEDF2)

// 品牌强调色：参考图风格的樱粉（用于 Tab 下划线、"推荐"心形等高亮元素）
val TuanyingPink = Color(0xFFFF4D6D)

/**
 * 默认品牌强调色（魅紫）：主题设置调色板与全局配色共用同一默认色，
 * 避免「设置里选中魅紫、实际界面却是樱粉」的不一致。
 */
const val DEFAULT_ACCENT_HEX = "#FF9D7CE0"
val DefaultAccent = Color(0xFF9D7CE0)
