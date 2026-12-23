package com.tuanyingshi.ui.player.decoder

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.ui.player.panels.FeatureActionRow
import com.tuanyingshi.ui.player.panels.FeatureChip
import com.tuanyingshi.ui.player.panels.FeatureDivider
import com.tuanyingshi.ui.player.panels.FeaturePanelMuted
import com.tuanyingshi.ui.player.panels.FeatureSectionTitle
import com.tuanyingshi.ui.player.panels.PlayerFeatureSheet
import com.tuanyingshi.util.DecoderPrefs
import com.tuanyingshi.videoplayer.VideoPlayerState
import com.tuanyingshi.videoplayer.kernel.VideoDecoderMode
import com.tuanyingshi.videoplayer.kernel.VideoDecoderPreset

/** 解码器设置面板：解码方式（自动 / 硬解 / 硬解+ / 软解）与解码预设。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DecoderPanel(
    playerState: VideoPlayerState? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val mode by DecoderPrefs.mode.collectAsStateWithLifecycle()
    val preset by DecoderPrefs.preset.collectAsStateWithLifecycle()
    val activeDecoder = playerState?.kernel?.getDiagnostics()?.videoDecoder

    PlayerFeatureSheet(title = "解码器设置", onDismiss = onDismiss) {
        FeatureSectionTitle("解码方式", mode.label)
        FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            VideoDecoderMode.entries.forEach { item ->
                FeatureChip(
                    text = item.label,
                    selected = mode == item,
                    onClick = {
                        if (mode == item) return@FeatureChip
                        DecoderPrefs.setMode(item)
                        Toast.makeText(context, "解码方式已保存，重新进入播放页后生效", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = mode.description,
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
        )

        FeatureDivider()

        FeatureSectionTitle("解码预设", preset.label)
        FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            VideoDecoderPreset.entries.forEach { item ->
                FeatureChip(
                    text = item.label,
                    selected = preset == item,
                    onClick = {
                        if (preset == item) return@FeatureChip
                        DecoderPrefs.setPreset(item)
                        Toast.makeText(context, "解码预设已保存，重新进入播放页后生效", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = preset.description,
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
        )

        FeatureDivider()

        if (!activeDecoder.isNullOrBlank() && activeDecoder != "—") {
            FeatureSectionTitle("当前生效解码器")
            Text(
                text = activeDecoder,
                color = FeaturePanelMuted,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
        }
        Text(
            text = "解码器在播放器创建时确定，切换解码方式 / 预设后需退出并重新进入播放页（或重启应用）才会应用。硬解不支持的片源可切到「硬解+」或「软解」。",
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        FeatureActionRow(
            title = "查看实时播放诊断",
            value = "编码 / 帧率 / 丢帧 / 缓冲",
            onClick = {
                onDismiss()
                Toast.makeText(context, "请从「更多」→「播放诊断」查看", Toast.LENGTH_SHORT).show()
            },
        )
    }
}
