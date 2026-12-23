package com.tuanyingshi.danmaku.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextPainter
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.tuanyingshi.danmaku.api.Danmaku
import com.tuanyingshi.danmaku.api.DanmakuLocation
import com.tuanyingshi.danmaku.api.DanmakuPresentation
import java.util.UUID
import kotlin.math.floor
import android.graphics.Canvas as AndroidCanvas

/**
 * 已知大小长度的弹幕
 *
 * 只有知道弹幕的大小才能将弹幕放到[轨道][DanmakuTrack]中.
 */
@Immutable
interface SizeSpecifiedDanmaku {
    val danmakuWidth: Int
    val danmakuHeight: Int
}

/** 弹幕文本里识别出的一个可跳转时间戳。 */
@Immutable
data class DanmakuTimeSpan(
    /** 该时间戳在弹幕文本中的字符区间。 */
    val range: TextRange,
    /** 解析出的视频时间点（毫秒）。 */
    val timeMillis: Long,
)

/**
 * 从弹幕文本中识别形如 `2:09` / `02:09` / `1:02:09` 的时间戳。
 *
 * 规则：
 * - `mm:ss`：分 0~99、秒 00~59；`h:mm:ss`：时 0~99、分/秒 00~59。
 * - 秒/分必须两位（`\d{2}`），避免把「2:9」这类非标准写法误判。
 * - 时间必须落在合理范围（秒 < 60、分 < 60），`9:99` 之类直接丢弃。
 * - 用负向前瞻/后顾确保时间戳是独立片段，避免匹配到 `a2:09` / `2:09b` 的中间。
 *
 * 只识别成「可点击跳转」的语义，时间戳对应的毫秒供点击命中后 seekTo 使用。
 */
internal fun parseDanmakuTimeSpans(text: String): List<DanmakuTimeSpan> {
    if (text.isEmpty()) return emptyList()
    val result = mutableListOf<DanmakuTimeSpan>()
    // 时:分:秒 优先（更长），再 分:秒
    val regex = Regex("""(?<![A-Za-z0-9:])(\d{1,2}):(\d{2})(?::(\d{2}))?(?![A-Za-z0-9:])""")
    for (match in regex.findAll(text)) {
        val first = match.groupValues[1].toIntOrNull() ?: continue
        val second = match.groupValues[2].toIntOrNull() ?: continue
        val thirdRaw = match.groupValues.getOrNull(3).orEmpty()
        val millis = if (thirdRaw.isNotEmpty()) {
            val third = thirdRaw.toIntOrNull() ?: continue
            if (second >= 60 || third >= 60) continue
            (((first * 60 + second) * 60 + third) * 1000L)
        } else {
            if (second >= 60) continue
            ((first * 60 + second) * 1000L)
        }
        result.add(
            DanmakuTimeSpan(
                range = TextRange(match.range.first, match.range.last + 1),
                timeMillis = millis,
            )
        )
    }
    return result
}

/**
 * DanmakuState holds all params which [Canvas] needs to draw a danmaku text.
 */
@Immutable
data class StyledDanmaku(
    val presentation: DanmakuPresentation,
    internal val measurer: TextMeasurer,
    internal val baseStyle: TextStyle,
    internal val style: DanmakuStyle,
    internal val enableColor: Boolean,
    internal val isDebug: Boolean
) : SizeSpecifiedDanmaku {
    private val danmakuText = presentation.danmaku.run {
        val seconds = playTimeMillis.toFloat().div(1000)
        if (isDebug) "$text (${floor((seconds / 60)).toInt()}:${String.format2f(seconds % 60)})" else text
    }

    /** 文本中可点击跳转的时间戳（供点击命中检测）。debug 附加时间也一并识别。 */
    internal val timeSpans: List<DanmakuTimeSpan> = parseDanmakuTimeSpans(danmakuText)

    /** 带时间戳高亮的富文本。时间戳：醒目青色 + 下划线；自己发的弹幕整条下划线。 */
    private val annotatedText: AnnotatedString = buildAnnotatedString {
        append(danmakuText)
        val underlineSelf = presentation.isSelf
        if (underlineSelf) {
            addStyle(
                style = SpanStyle(textDecoration = TextDecoration.Underline),
                start = 0,
                end = danmakuText.length,
            )
        }
        for (span in timeSpans) {
            addStyle(
                style = SpanStyle(
                    color = TimestampHighlightColor,
                    textDecoration = TextDecoration.Underline,
                ),
                start = span.range.start,
                end = span.range.end,
            )
        }
    }

    private val solidTextLayout = measurer.measure(
        text = annotatedText,
        style = baseStyle.merge(
            style.styleForText(
                color = if (enableColor) {
                    Color(0xFF_00_00_00L or presentation.danmaku.color.toUInt().toLong())
                } else Color.White,
            )
        ),
        overflow = TextOverflow.Clip,
        maxLines = 1,
        softWrap = false,
    )

    private val borderTextLayout = measurer.measure(
        text = annotatedText,
        style = baseStyle.merge(style.styleForBorder())
            .copy(textDecoration = if (presentation.isSelf) TextDecoration.Underline else null),
        overflow = TextOverflow.Clip,
        maxLines = 1,
        softWrap = false,
    )

    internal var imageBitmap: ImageBitmap? = null

    override val danmakuWidth: Int = solidTextLayout.size.width
    override val danmakuHeight: Int = solidTextLayout.size.height

    /**
     * 点击命中检测：给定点击点相对本弹幕左上角的局部坐标（px），返回命中的时间戳毫秒。
     * 用 [TextLayoutResult.getPathForRange] 取得时间戳字符的精确像素包围盒。
     * 命中区域左右各放宽 4px，方便手指点击。
     */
    internal fun hitTestTimestamp(localX: Float, localY: Float): Long? {
        if (timeSpans.isEmpty()) return null
        for (span in timeSpans) {
            val bounds = solidTextLayout.getPathForRange(span.range.start, span.range.end).getBounds()
            if (localX >= bounds.left - 4f && localX <= bounds.right + 4f &&
                localY >= bounds.top && localY <= bounds.bottom
            ) {
                return span.timeMillis
            }
        }
        return null
    }

    fun DrawScope.draw(screenPosX: () -> Float, screenPosY: () -> Float) {
        val cachedImage = imageBitmap ?: createDanmakuImageBitmap(solidTextLayout, borderTextLayout)
            .also { imageBitmap = it }

        drawImage(cachedImage, Offset(screenPosX(), screenPosY()))
    }
}

/** 时间戳高亮色：青色，与常见白色弹幕、彩色弹幕都能明显区分。 */
internal val TimestampHighlightColor = Color(0xFF22D3EE)

/*
internal fun DrawScope.drawDanmakuText(
    state: StyledDanmaku,
    screenPosX: () -> Float,
    screenPosY: () -> Float,
) {
    drawImage(state.imageBitmap, Offset(screenPosX(), screenPosY()))
}*/

/**
 * draw text
 */
/*internal fun DrawScope.drawDanmakuText(
    state: StyledDanmaku,
    screenPosX: () -> Float,
    screenPosY: () -> Float
) {
    val offset = Offset(screenPosX(), screenPosY())
    // draw black bolder first, then solid text
    drawText(textLayoutResult = state.borderTextLayout, topLeft = offset)
    drawText(
        textLayoutResult = state.solidTextLayout,
        topLeft = offset,
        textDecoration = if (state.presentation.isSelf) TextDecoration.Underline else null
    )
    "drawDanmakuText: $offset".log("drawDanmakuText")
}*/

/**
 * Create image snapshot of danmaku text.
 */
internal fun createDanmakuImageBitmap(
    solidTextLayout: TextLayoutResult,
    borderTextLayout: TextLayoutResult,
): ImageBitmap {
    // create a gpu-accelerated bitmap
    val destBitmap = Bitmap.createBitmap(
        borderTextLayout.size.width,
        borderTextLayout.size.height,
        Bitmap.Config.ARGB_8888
    )
    val destCanvas = Canvas(AndroidCanvas(destBitmap))

    TextPainter.paint(destCanvas, borderTextLayout)
    TextPainter.paint(destCanvas, solidTextLayout)

    return destBitmap.asImageBitmap().apply {
        prepareToDraw()
    }
}

internal fun dummyDanmaku(
    measurer: TextMeasurer,
    baseStyle: TextStyle,
    style: DanmakuStyle,
    dummyText: String = "dummy 占位 攟 の \uD83D\uDE04"
): StyledDanmaku {
    return StyledDanmaku(
        presentation = DanmakuPresentation(
            Danmaku(
                UUID.randomUUID().toString(),
                "dummy",
                0L, "1",
                DanmakuLocation.NORMAL, dummyText, 0,
            ),
            isSelf = false
        ),
        measurer = measurer,
        baseStyle = baseStyle,
        style = style,
        enableColor = false,
        isDebug = false
    )
}
