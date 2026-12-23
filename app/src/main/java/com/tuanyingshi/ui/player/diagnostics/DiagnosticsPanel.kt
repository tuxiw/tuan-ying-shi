package com.tuanyingshi.ui.player.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuanyingshi.ui.player.panels.FeatureActionRow
import com.tuanyingshi.ui.player.panels.FeatureDivider
import com.tuanyingshi.ui.player.panels.FeaturePanelMuted
import com.tuanyingshi.ui.player.panels.FeaturePanelText
import com.tuanyingshi.ui.player.panels.FeatureSectionTitle
import com.tuanyingshi.ui.player.panels.PlayerFeatureSheet
import com.tuanyingshi.videoplayer.VideoPlayerState
import com.tuanyingshi.videoplayer.kernel.KernelDiagnostics
import com.tuanyingshi.videoplayer.kernel.KernelPlaybackState
import kotlinx.coroutines.delay

private const val SAMPLE_INTERVAL_MS = 1000L

/** 播放诊断面板：每秒采样 Media3 运行时指标，并把明显异常直接讲清楚。 */
@Composable
fun DiagnosticsPanel(
    playerState: VideoPlayerState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(playerState.kernel.getDiagnostics()) }
    LaunchedEffect(playerState) {
        while (true) {
            snapshot = playerState.kernel.getDiagnostics()
            delay(SAMPLE_INTERVAL_MS)
        }
    }
    val warnings = remember(snapshot) { diagnosticWarnings(snapshot) }

    PlayerFeatureSheet(
        title = "播放诊断",
        subtitle = "每秒自动刷新",
        onDismiss = onDismiss,
    ) {
        if (warnings.isNotEmpty()) {
            WarningCard(warnings)
            Spacer(Modifier.height(10.dp))
        }

        DiagGroup(
            title = "播放",
            rows = listOf(
                "播放状态" to when (snapshot.playbackState) {
                    KernelPlaybackState.IDLE -> "空闲"
                    KernelPlaybackState.BUFFERING -> "缓冲中"
                    KernelPlaybackState.READY -> "就绪"
                    KernelPlaybackState.ENDED -> "播放结束"
                },
                "当前进度" to formatTime(snapshot.positionMs),
                "总时长" to formatTime(snapshot.durationMs),
                "容器 / 封装" to snapshot.containerMimeType,
            ),
        )
        Spacer(Modifier.height(10.dp))
        DiagGroup(
            title = "视频",
            rows = listOf(
                "视频编码" to snapshot.videoCodec,
                "分辨率" to snapshot.videoResolution,
                "封装帧率" to formatFps(snapshot.videoFrameRate),
                "实测渲染帧率" to formatFps(snapshot.measuredFrameRate),
                "视频码率" to formatBitrate(snapshot.videoBitrateKbps),
                "实测码率" to if (snapshot.measuredBitrateKbps > 0) "≈ ${formatBitrate(snapshot.measuredBitrateKbps.toInt())}" else "—",
                "视频解码器" to snapshot.videoDecoder,
            ),
        )
        Spacer(Modifier.height(10.dp))
        DiagGroup(
            title = "音频",
            rows = listOf(
                "音频编码" to snapshot.audioCodec,
                "采样率" to if (snapshot.audioSampleRateHz > 0) "${snapshot.audioSampleRateHz} Hz" else "—",
                "声道数" to if (snapshot.audioChannelCount > 0) "${snapshot.audioChannelCount} ch" else "—",
                "音频码率" to formatBitrate(snapshot.audioBitrateKbps),
                "音频解码器" to snapshot.audioDecoder,
                "音频会话 id" to if (snapshot.audioSessionId >= 0) snapshot.audioSessionId.toString() else "—",
            ),
        )
        Spacer(Modifier.height(10.dp))
        DiagGroup(
            title = "缓存与丢帧",
            rows = listOf(
                "已缓冲至" to formatTime(snapshot.bufferedPositionMs),
                "缓冲时长" to formatSeconds(snapshot.totalBufferedDurationMs),
                "实时下载速率" to formatSpeed(snapshot.downloadSpeedBps),
                "带宽估计" to formatSpeed(snapshot.bandwidthEstimateBps),
                "累计丢帧" to "${snapshot.droppedFrames} 帧",
                "丢帧累计耗时" to formatSeconds(snapshot.droppedElapsedMs),
            ),
        )

        FeatureDivider()
        FeatureSectionTitle("排障提示")
        Text(
            text = "若画面卡顿：先看「实测渲染帧率」与「累计丢帧」，可关闭超分或切换软/硬解；若一直缓冲：看「实时下载速率」与「缓冲时长」，检查网络与代理设置。",
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        FeatureActionRow(
            title = "复制诊断信息",
            value = "用于反馈排障",
            onClick = {
                val text = formatDiagnosticsText(playerState, snapshot)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("播放诊断", text))
                Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
            },
        )
    }
}

private fun diagnosticWarnings(s: KernelDiagnostics): List<String> {
    val out = mutableListOf<String>()
    if (s.playbackState == KernelPlaybackState.BUFFERING && s.downloadSpeedBps <= 0L) {
        out.add("正在缓冲但暂无下载数据，请检查网络或 App 代理设置")
    }
    val fps = s.measuredFrameRate
    if (fps > 0f && fps < 20f) {
        out.add("实测帧率仅 ${"%.1f".format(fps)} fps，建议关闭超分或切换解码方式")
    }
    if (s.droppedFrames >= 30) {
        out.add("累计丢弃 ${s.droppedFrames} 帧，解码或渲染压力较大")
    }
    if (s.playbackState == KernelPlaybackState.READY && s.videoCodec == "—") {
        out.add("未识别到视频编码信息，片源可能不受当前解码器支持")
    }
    return out
}

@Composable
private fun WarningCard(lines: List<String>) {
    val warningColor = Color(0xFFFFB74D)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(warningColor.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        lines.forEach {
            Text(
                text = "• $it",
                color = warningColor,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun DiagGroup(title: String, rows: List<Pair<String, String>>) {
    FeatureSectionTitle(title)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) {
                Spacer(Modifier.height(1.dp))
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp),
            ) {
                Text(text = label, color = FeaturePanelMuted, style = MaterialTheme.typography.bodySmall, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    text = value,
                    color = FeaturePanelText,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun formatTime(ms: Long): String = if (ms <= 0) "—" else {
    val total = ms / 1000
    "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
}

private fun formatSeconds(ms: Long): String = if (ms <= 0) "—" else "%.1f s".format(ms / 1000.0)

private fun formatFps(fps: Float): String = if (fps <= 0f) "—" else "%.1f fps".format(fps)

private fun formatBitrate(kbps: Int): String = when {
    kbps <= 0 -> "—"
    kbps >= 1000 -> "%.2f Mbps".format(kbps / 1000.0)
    else -> "$kbps kbps"
}

private fun formatSpeed(bps: Long): String = when {
    bps <= 0 -> "—"
    bps >= 1_000_000 -> "%.2f MB/s".format(bps / 1_000_000.0)
    else -> "%.0f KB/s".format(bps / 1000.0)
}

private fun formatDiagnosticsText(playerState: VideoPlayerState, s: KernelDiagnostics): String = buildString {
    append("【播放诊断】时间=${System.currentTimeMillis()}\n")
    append("状态=${s.playbackState} 进度=${formatTime(s.positionMs)}/${formatTime(s.durationMs)}\n")
    append("容器=${s.containerMimeType}\n")
    append("视频: ${s.videoCodec} ${s.videoResolution} 帧率=${formatFps(s.videoFrameRate)} 实测=${formatFps(s.measuredFrameRate)} 码率=${formatBitrate(s.videoBitrateKbps)} 解码器=${s.videoDecoder}\n")
    append("音频: ${s.audioCodec} ${s.audioSampleRateHz}Hz ${s.audioChannelCount}ch 码率=${formatBitrate(s.audioBitrateKbps)} 解码器=${s.audioDecoder}\n")
    append("缓冲=${formatTime(s.bufferedPositionMs)} (${formatSeconds(s.totalBufferedDurationMs)}) 下载=${formatSpeed(s.downloadSpeedBps)} 带宽=${formatSpeed(s.bandwidthEstimateBps)}\n")
    append("丢帧=${s.droppedFrames} 耗时=${formatSeconds(s.droppedElapsedMs)}\n")
    append("画质增强=${playerState.enhancementMode.value} 倍速=${playerState.playbackSpeed}x 镜像=${playerState.mirrorEnabled.value}\n")
}
