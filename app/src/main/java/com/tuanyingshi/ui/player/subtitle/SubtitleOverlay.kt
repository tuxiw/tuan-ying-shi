package com.tuanyingshi.ui.player.subtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.videoplayer.VideoPlayerState
import kotlinx.coroutines.delay

/**
 * 字幕渲染层：放在 `VideoPlayer` 的 overlay 槽位里（与视频画面同尺寸居中），
 * 因此无论横竖屏、ResizeMode 还是超分，字幕都贴合视频画面，不会压到控制栏。
 *
 * 进度直接从 [VideoPlayerState.currentPosition] 轮询：播放器自身的 `videoPositionMs`
 * 只在控制栏可见时更新，控制栏自动隐藏后字幕会停住——这里独立按 100ms 读取真实进度。
 */
@Composable
fun SubtitleOverlay(
    playerState: VideoPlayerState,
    modifier: Modifier = Modifier,
) {
    val settings by SubtitleManager.settings.collectAsStateWithLifecycle()
    val settingsVersion = settings
    var positionMs by remember { mutableLongStateOf(0L) }
    var text by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(playerState) {
        while (true) {
            positionMs = playerState.currentPosition
            delay(100L)
        }
    }
    LaunchedEffect(positionMs, settingsVersion) {
        text = SubtitleManager.currentTextAt(positionMs)
    }

    val current = text
    if (!settings.enabled || current.isNullOrBlank()) return

    val textColor = Color(settings.textColorArgb.toInt())
    val outlineColor = Color(settings.outlineColorArgb.toInt())
    val outlineWidth = settings.outlineWidthDp
    val bgAlpha = settings.backgroundAlpha

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = settings.bottomMarginDp.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .background(
                    color = Color.Black.copy(alpha = bgAlpha),
                    shape = RoundedCornerShape(6.dp),
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            val r = outlineWidth.dp
            if (outlineWidth > 0f) {
                val outlineOffsets = listOf(
                    r to 0.dp, (-r) to 0.dp, 0.dp to r, 0.dp to (-r),
                    r to r, r to (-r), (-r) to r, (-r) to (-r),
                )
                outlineOffsets.forEach { (dx, dy) ->
                    Text(
                        text = current,
                        color = outlineColor,
                        fontSize = settings.fontSizeSp.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        lineHeight = (settings.fontSizeSp * 1.25f).sp,
                        modifier = Modifier.offset(x = dx, y = dy),
                    )
                }
            }
            Text(
                text = current,
                color = textColor,
                fontSize = settings.fontSizeSp.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = (settings.fontSizeSp * 1.25f).sp,
            )
        }
    }
}
