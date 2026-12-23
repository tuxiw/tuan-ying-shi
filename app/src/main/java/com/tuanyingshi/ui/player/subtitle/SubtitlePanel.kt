package com.tuanyingshi.ui.player.subtitle

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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
import kotlinx.coroutines.launch

private val TEXT_COLORS = listOf(
    "白色" to 0xFFFFFFFFL,
    "黄色" to 0xFFFFEB3BL,
    "青色" to 0xFF00E5FFL,
    "绿色" to 0xFF69F0AEL,
    "橙色" to 0xFFFFB74DL,
    "黑色" to 0xFF000000L,
)
private val OUTLINE_COLORS = listOf(
    "黑色" to 0xFF000000L,
    "白色" to 0xFFFFFFFFL,
    "红色" to 0xFFFF5252L,
    "蓝色" to 0xFF448AFFL,
)

/** 字幕面板：导入外部字幕、切换轨道、调整时间偏移与字幕样式。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitlePanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by SubtitleManager.settings.collectAsStateWithLifecycle()
    val tracks by SubtitleManager.tracks.collectAsStateWithLifecycle()
    val embeddedTracks by SubtitleManager.embeddedTracks.collectAsStateWithLifecycle()
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }

    val pickSubtitle = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            SubtitleManager.importLocal(context, uri)
                .onSuccess { Toast.makeText(context, "已导入字幕：${it.name}（${it.cueCount} 条）", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    PlayerFeatureSheet(
        title = "字幕",
        subtitle = if (settings.activeTrackId != null) {
            tracks.firstOrNull { it.id == settings.activeTrackId }?.name
        } else if (settings.useEmbedded) "内嵌字幕" else "未选择",
        onDismiss = onDismiss,
    ) {
        // ── 总开关 ──
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "启用字幕",
                color = FeaturePanelText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = settings.enabled,
                onCheckedChange = { enabled -> SubtitleManager.update { it.copy(enabled = enabled) } },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.9f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.18f),
                ),
            )
        }

        FeatureDivider()

        // ── 轨道选择 ──
        FeatureSectionTitle("字幕轨道", "${tracks.size + 1} 项")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FeatureChip(
                text = "关闭",
                selected = settings.activeTrackId == null && !settings.useEmbedded,
                onClick = { SubtitleManager.update { it.copy(activeTrackId = null, useEmbedded = false) } },
            )
            if (embeddedTracks.isNotEmpty()) {
                FeatureChip(
                    text = "内嵌字幕（${embeddedTracks.size}）",
                    selected = settings.useEmbedded,
                    onClick = { SubtitleManager.selectEmbedded() },
                )
            }
            tracks.forEach { track ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (settings.activeTrackId == track.id) MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                            else Color.White.copy(alpha = 0.08f),
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${track.name} (${track.cueCount})",
                        color = if (settings.activeTrackId == track.id) FeaturePanelText else FeaturePanelText.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .clickable { SubtitleManager.selectTrack(track.id) }
                            .padding(start = 10.dp, top = 7.dp, bottom = 7.dp, end = 4.dp),
                    )
                    IconButton(
                        onClick = { SubtitleManager.removeTrack(track.id) },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除字幕", modifier = Modifier.size(15.dp), tint = FeaturePanelMuted)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FeatureActionRow(
                title = "导入本地字幕",
                value = "SRT / VTT / ASS",
                modifier = Modifier.weight(1f),
                onClick = { pickSubtitle.launch(arrayOf("text/plain", "text/vtt", "application/x-subrip", "*/*")) },
            )
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable { showUrlDialog = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Link, contentDescription = "网络字幕链接", tint = FeaturePanelText, modifier = Modifier.size(20.dp))
            }
        }
        Text(
            text = "支持从本机文件选择或输入网络链接导入外挂字幕，导入后自动选中。",
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 6.dp),
        )

        FeatureDivider()

        // ── 时间偏移 ──
        FeatureSectionTitle("时间调整", SubtitleParser.formatOffset(settings.offsetMs))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-5000L, -1000L, -500L, 0L, 500L, 1000L, 5000L).forEach { delta ->
                FeatureChip(
                    text = when {
                        delta == 0L -> "归零"
                        delta > 0 -> "+${delta / 1000}s"
                        else -> "${delta / 1000}s"
                    },
                    selected = delta == 0L && settings.offsetMs == 0L,
                    onClick = { SubtitleManager.update { it.copy(offsetMs = if (delta == 0L) 0L else it.offsetMs + delta) } },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "精细偏移：${SubtitleParser.formatOffset(settings.offsetMs)}（正值延后 / 负值提前）",
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
        )
        Slider(
            value = (settings.offsetMs / 100f).coerceIn(-100f, 100f),
            valueRange = -100f..100f,
            onValueChange = { SubtitleManager.update { s -> s.copy(offsetMs = (it * 100).toLong()) } },
        )

        FeatureDivider()

        // ── 样式调整 ──
        FeatureSectionTitle("字幕样式")
        Text("字号：${settings.fontSizeSp.toInt()} sp", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.fontSizeSp,
            valueRange = 12f..36f,
            onValueChange = { SubtitleManager.update { s -> s.copy(fontSizeSp = it) } },
        )
        Text("描边宽度：${settings.outlineWidthDp.toInt()} dp", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.outlineWidthDp,
            valueRange = 0f..5f,
            onValueChange = { SubtitleManager.update { s -> s.copy(outlineWidthDp = it) } },
        )
        Text("背景不透明度：${(settings.backgroundAlpha * 100).toInt()}%", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.backgroundAlpha,
            valueRange = 0f..1f,
            onValueChange = { SubtitleManager.update { s -> s.copy(backgroundAlpha = it) } },
        )
        Text("底部距离：${settings.bottomMarginDp.toInt()} dp", color = FeaturePanelMuted, fontSize = 12.sp)
        Slider(
            value = settings.bottomMarginDp,
            valueRange = 0f..160f,
            onValueChange = { SubtitleManager.update { s -> s.copy(bottomMarginDp = it) } },
        )
        Spacer(Modifier.height(6.dp))
        FeatureSectionTitle("文字颜色")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TEXT_COLORS.forEach { (label, argb) ->
                ColorSwatch(label, argb, settings.textColorArgb == argb) {
                    SubtitleManager.update { it.copy(textColorArgb = argb) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FeatureSectionTitle("描边颜色")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OUTLINE_COLORS.forEach { (label, argb) ->
                ColorSwatch(label, argb, settings.outlineColorArgb == argb) {
                    SubtitleManager.update { it.copy(outlineColorArgb = argb) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FeatureActionRow(
            title = "重置字幕样式与偏移",
            onClick = {
                SubtitleManager.update {
                    it.copy(
                        offsetMs = 0L,
                        fontSizeSp = 20f,
                        outlineWidthDp = 2f,
                        backgroundAlpha = 0.45f,
                        bottomMarginDp = 48f,
                        textColorArgb = 0xFFFFFFFFL,
                        outlineColorArgb = 0xFF000000L,
                    )
                }
            },
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("从网络链接导入字幕") },
            text = {
                Column {
                    Text("输入 .srt / .vtt / .ass 字幕文件的直链", style = MaterialTheme.typography.bodySmall, color = FeaturePanelMuted)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("字幕链接") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = urlInput.trim()
                    if (url.isEmpty()) {
                        Toast.makeText(context, "请输入字幕链接", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    showUrlDialog = false
                    scope.launch {
                        SubtitleManager.importUrl(url)
                            .onSuccess { Toast.makeText(context, "已导入字幕：${it.name}", Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showUrlDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ColorSwatch(label: String, argb: Long, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(Color(argb.toInt()))
                .padding(1.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(text = label, color = FeaturePanelText, fontSize = 12.sp)
    }
}
