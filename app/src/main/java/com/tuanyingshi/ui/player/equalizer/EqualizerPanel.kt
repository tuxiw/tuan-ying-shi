package com.tuanyingshi.ui.player.equalizer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.ui.player.panels.FeatureActionRow
import com.tuanyingshi.ui.player.panels.FeatureChip
import com.tuanyingshi.ui.player.panels.FeatureDivider
import com.tuanyingshi.ui.player.panels.FeaturePanelMuted
import com.tuanyingshi.ui.player.panels.FeaturePanelText
import com.tuanyingshi.ui.player.panels.FeatureSectionTitle
import com.tuanyingshi.ui.player.panels.PlayerFeatureSheet

/** 音频均衡器面板：总开关 + 预设 + 5 段增益 + 低音增强 + 虚拟环绕。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerPanel(onDismiss: () -> Unit) {
    val settings by EqualizerPrefs.settings.collectAsStateWithLifecycle()
    val available by AudioEqualizerController.available.collectAsStateWithLifecycle()
    val frequencies by AudioEqualizerController.bandFrequenciesHz.collectAsStateWithLifecycle()
    val minDb by AudioEqualizerController.minDb.collectAsStateWithLifecycle()
    val maxDb by AudioEqualizerController.maxDb.collectAsStateWithLifecycle()
    val enabled = settings.enabled && available
    val bandCount = frequencies.size.coerceAtLeast(1)

    PlayerFeatureSheet(title = "音频均衡器", onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "启用均衡器",
                    color = FeaturePanelText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp,
                )
                Text(
                    text = if (available) "作用于当前播放音频" else "当前设备或音频会话不支持系统音效",
                    color = FeaturePanelMuted,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                )
            }
            Switch(
                checked = settings.enabled,
                enabled = available,
                onCheckedChange = { on ->
                    EqualizerPrefs.update { it.copy(enabled = on) }
                    AudioEqualizerController.setEnabled(on)
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.9f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.18f),
                ),
            )
        }

        FeatureDivider()

        FeatureSectionTitle("预设")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EQUALIZER_PRESETS.forEach { preset ->
                FeatureChip(
                    text = preset.label,
                    selected = settings.presetId == preset.id && preset.bands.take(bandCount) == settings.bands.take(bandCount),
                    enabled = enabled,
                    onClick = {
                        EqualizerPrefs.applyPreset(preset)
                        AudioEqualizerController.applyAll()
                    },
                )
            }
        }

        FeatureDivider()

        FeatureSectionTitle("频段增益", "$minDb ~ +$maxDb dB")
        repeat(bandCount) { index ->
            val db = settings.bands.getOrNull(index) ?: 0f
            val freq = frequencies.getOrNull(index)?.let {
                if (it >= 1000) "${it / 1000} kHz" else "$it Hz"
            } ?: "频段 ${index + 1}"
            Text(
                text = "$freq：${if (db > 0) "+" else ""}${"%.0f".format(db)} dB",
                color = FeaturePanelMuted,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
            )
            Slider(
                value = db.coerceIn(minDb, maxDb),
                valueRange = minDb..maxDb,
                enabled = enabled,
                onValueChange = { value ->
                    val rounded = value.coerceIn(minDb, maxDb)
                    EqualizerPrefs.update { s ->
                        val list = s.bands.toMutableList()
                        while (list.size <= index) list.add(0f)
                        list[index] = rounded
                        s.copy(bands = list, presetId = "custom")
                    }
                    AudioEqualizerController.setBand(index, rounded)
                },
            )
        }

        FeatureDivider()

        FeatureSectionTitle("音效增强")
        Text("低音增强：${settings.bassBoost}%", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.bassBoost.toFloat(),
            valueRange = 0f..100f,
            enabled = enabled,
            onValueChange = { v ->
                val value = v.toInt()
                EqualizerPrefs.update { it.copy(bassBoost = value) }
                AudioEqualizerController.setBass(value)
            },
        )
        Text("虚拟环绕：${settings.virtualizer}%", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.virtualizer.toFloat(),
            valueRange = 0f..100f,
            enabled = enabled,
            onValueChange = { v ->
                val value = v.toInt()
                EqualizerPrefs.update { it.copy(virtualizer = value) }
                AudioEqualizerController.setVirtual(value)
            },
        )

        Spacer(Modifier.height(8.dp))
        FeatureActionRow(
            title = "一键重置",
            onClick = {
                EqualizerPrefs.update { it.copy(presetId = "flat", bands = List(5) { 0f }, bassBoost = 0, virtualizer = 0) }
                AudioEqualizerController.applyAll()
            },
        )
    }
}
