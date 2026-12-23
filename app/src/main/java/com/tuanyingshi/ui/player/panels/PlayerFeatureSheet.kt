package com.tuanyingshi.ui.player.panels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 播放器功能面板统一背景（与 PlayerMorePanel 一致，避免透出画面）。 */
internal val FeaturePanelBackground = Color(0xFF1C1C1E)
internal val FeaturePanelDivider = Color(0x2EFFFFFF)
internal val FeaturePanelText = Color.White
internal val FeaturePanelMuted = Color.White.copy(alpha = 0.60f)
internal val FeaturePanelAccent: Color
    @Composable get() = MaterialTheme.colorScheme.primary

/**
 * 播放器内功能面板的统一外壳（字幕 / 弹幕源 / 解码器 / 播放诊断 / 均衡器）。
 *
 * 与 [com.tuanyingshi.videoplayer.PlayerMorePanel] 保持一致的侧栏 / 底部抽屉判定：
 * 播放器区域「宽 ≥ 高」或宽度 ≥ 600dp 时贴右缘竖排，否则（手机竖屏）从底部弹出。
 * 面板内容自带纵向滚动；点面板外或按返回键关闭。
 */
@Composable
fun PlayerFeatureSheet(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismiss)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        val sideSheet = maxWidth >= maxHeight || maxWidth >= 600.dp
        val panelWidth = if (sideSheet) {
            minOf(maxWidth, maxOf(240.dp, minOf(380.dp, maxWidth * 0.44f)))
        } else {
            maxWidth
        }
        val panelShape = if (sideSheet) {
            RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
        } else {
            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        }
        Column(
            modifier = Modifier
                .align(if (sideSheet) Alignment.CenterEnd else Alignment.BottomCenter)
                .then(if (sideSheet) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
                .width(panelWidth)
                .clip(panelShape)
                .background(FeaturePanelBackground, panelShape)
                .clickable(enabled = false, onClick = {})
                .then(if (sideSheet) Modifier else Modifier.heightIn(max = 520.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = FeaturePanelText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = FeaturePanelMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = FeaturePanelText.copy(alpha = 0.9f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            content()
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun FeatureSectionTitle(text: String, hint: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                color = FeaturePanelText.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
internal fun FeatureDivider() {
    Spacer(Modifier.height(12.dp))
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(FeaturePanelDivider),
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun FeatureChip(
    text: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = when {
            !enabled -> FeaturePanelText.copy(alpha = 0.3f)
            selected -> FeaturePanelText
            else -> FeaturePanelText.copy(alpha = 0.72f)
        },
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) FeaturePanelAccent.copy(alpha = 0.30f)
                else Color.White.copy(alpha = 0.08f),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
internal fun FeatureActionRow(
    title: String,
    value: String = "",
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = FeaturePanelText,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotEmpty()) {
            Text(
                text = value,
                color = FeaturePanelMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
