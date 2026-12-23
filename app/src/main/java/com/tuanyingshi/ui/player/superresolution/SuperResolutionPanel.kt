package com.tuanyingshi.ui.player.superresolution

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LineWeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.ui.player.panels.FeatureChip
import com.tuanyingshi.ui.player.panels.FeatureDivider
import com.tuanyingshi.ui.player.panels.FeaturePanelMuted
import com.tuanyingshi.ui.player.panels.FeaturePanelText
import com.tuanyingshi.ui.player.panels.FeatureSectionTitle
import com.tuanyingshi.ui.player.panels.PlayerFeatureSheet
import com.tuanyingshi.util.PlayerEnhancementPrefs
import com.tuanyingshi.util.SuperResolutionPrefs
import com.tuanyingshi.videoplayer.VideoPlayerState
import com.tuanyingshi.videoplayer.enhancement.Anime4kMode
import com.tuanyingshi.videoplayer.enhancement.Anime4kQuality
import com.tuanyingshi.videoplayer.enhancement.isSuperResolutionBlocked

/**
 * 详细超分设置面板（对齐参考播放器 PlayerSuperResolutionPanel）：
 * 模式（A/B/C、A+/B+/C+、关闭）× 超分质量（流畅/均衡/高清）× 线条处理（加深/细化/去模糊）
 * × 记忆超分模式，并遵循 4K/8K 硬性禁用规则。
 */
@Composable
fun SuperResolutionPanel(
    onDismiss: () -> Unit,
    resolutionText: String = "",
    supported: Boolean = true,
) {
    val (videoWidth, videoHeight) = remember(resolutionText) {
        val match = Regex("""(\d+)\s*[x×]\s*(\d+)""").find(resolutionText)
        val w = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val h = match?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        w to h
    }
    val mode by SuperResolutionPrefs.mode.collectAsStateWithLifecycle()
    val quality by SuperResolutionPrefs.quality.collectAsStateWithLifecycle()
    val darken by SuperResolutionPrefs.darken.collectAsStateWithLifecycle()
    val thin by SuperResolutionPrefs.thin.collectAsStateWithLifecycle()
    val deblur by SuperResolutionPrefs.deblur.collectAsStateWithLifecycle()
    val remember by SuperResolutionPrefs.remember.collectAsStateWithLifecycle()

    val blockedByResolution = isSuperResolutionBlocked(videoWidth, videoHeight)
    val blocked = !supported || blockedByResolution
    val subtitle = if (mode == Anime4kMode.OFF) {
        "关闭"
    } else {
        "${mode.label} · ${quality.label}"
    }

    PlayerFeatureSheet(title = "超分设置", subtitle = subtitle, onDismiss = onDismiss) {
        FeatureSectionTitle("模式")

        // 前两行：每行三等分等宽
        listOf(
            listOf(Anime4kMode.A, Anime4kMode.B, Anime4kMode.C),
            listOf(Anime4kMode.A_PLUS, Anime4kMode.B_PLUS, Anime4kMode.C_PLUS),
        ).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { item ->
                    FeatureChip(
                        text = item.label,
                        selected = mode == item,
                        enabled = !blocked,
                        onClick = { SuperResolutionPrefs.setMode(item) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        // 第三行：关闭独占一行，与上面每个胶囊等宽
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FeatureChip(
                text = Anime4kMode.OFF.label,
                selected = mode == Anime4kMode.OFF,
                enabled = supported,
                onClick = { SuperResolutionPrefs.setMode(Anime4kMode.OFF) },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.weight(2f))
        }

        Spacer(Modifier.height(12.dp))
        InfoCard(text = mode.description)

        if (blockedByResolution || !supported) {
            Spacer(Modifier.height(8.dp))
            WarningCard(
                text = when {
                    blockedByResolution -> "当前为 4K/8K 视频，已禁用超分辨率"
                    else -> "当前播放器内核不支持视频特效，超分不可用"
                },
            )
        }

        FeatureDivider()

        FeatureSectionTitle("超分质量", hint = quality.description)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Anime4kQuality.entries.forEach { item ->
                FeatureChip(
                    text = item.label,
                    selected = quality == item,
                    enabled = !blocked,
                    onClick = { SuperResolutionPrefs.setQuality(item) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        FeatureDivider()

        FeatureSectionTitle("线条处理")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp)),
        ) {
            LineFilterRow(
                icon = Icons.Rounded.Brightness4,
                title = "线条加深",
                description = "让线条更黑、更明显",
                checked = darken,
                enabled = !blocked,
                onCheckedChange = SuperResolutionPrefs::setDarken,
            )
            LineFilterRow(
                icon = Icons.Rounded.LineWeight,
                title = "线条细化",
                description = "让线条更细",
                checked = thin,
                enabled = !blocked,
                onCheckedChange = SuperResolutionPrefs::setThin,
            )
            LineFilterRow(
                icon = Icons.Rounded.BlurOn,
                title = "去模糊",
                description = "让模糊画面更清晰",
                checked = deblur,
                enabled = !blocked,
                onCheckedChange = SuperResolutionPrefs::setDeblur,
            )
        }

        FeatureDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = FeaturePanelMuted,
                modifier = Modifier.padding(end = 10.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "记忆超分模式",
                    color = FeaturePanelText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp,
                )
                Text(
                    text = "开启后自动应用上次的超分模式与质量",
                    color = FeaturePanelMuted,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                )
            }
            Switch(
                checked = remember,
                onCheckedChange = SuperResolutionPrefs::setRemember,
                colors = switchColors(),
            )
        }
    }
}

@Composable
private fun LineFilterRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = FeaturePanelMuted,
            modifier = Modifier.padding(end = 10.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = FeaturePanelText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.sp,
            )
            Text(
                text = description,
                color = FeaturePanelMuted,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = switchColors(),
        )
    }
}

@Composable
private fun InfoCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = text,
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun WarningCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFFFF9800).copy(alpha = 0.14f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = Color(0xFFFFB74D),
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = text,
            color = Color(0xFFFFB74D),
            style = MaterialTheme.typography.bodySmall,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}

/**
 * 把详细超分偏好同步到播放器状态层（三个完整播放页共用）。
 * 同时兼容「设置 → 播放设置 → 画质增强」旧四档偏好：未开启记忆时随设置页变更同步。
 */
@Composable
fun SuperResolutionSync(playerState: VideoPlayerState) {
    val enhancementMode by PlayerEnhancementPrefs.enhancementMode.collectAsStateWithLifecycle()
    val srConfig by SuperResolutionPrefs.config.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { SuperResolutionPrefs.enterPlayer() }
    LaunchedEffect(enhancementMode) { SuperResolutionPrefs.setFromLegacyMode(enhancementMode) }
    LaunchedEffect(srConfig) { playerState.setSuperResolutionConfig(srConfig) }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = Color.White.copy(alpha = 0.9f),
    uncheckedTrackColor = Color.White.copy(alpha = 0.18f),
)
