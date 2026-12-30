package com.tuanyingshi.ui.player.danmaku

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.tuanyingshi.ui.player.PlayerViewModel
import com.tuanyingshi.ui.player.panels.FeatureActionRow
import com.tuanyingshi.ui.player.panels.FeatureDivider
import com.tuanyingshi.ui.player.panels.FeaturePanelMuted
import com.tuanyingshi.ui.player.panels.FeaturePanelText
import com.tuanyingshi.ui.player.panels.FeatureSectionTitle
import com.tuanyingshi.ui.player.panels.PlayerFeatureSheet
import kotlinx.coroutines.launch

/** 弹幕源面板：切换自动匹配 / 本地弹幕文件 / 网络弹幕链接，并可发起弹弹play 网络搜索。 */
@Composable
fun DanmakuSourcePanel(
    viewModel: PlayerViewModel? = null,
    danmakuOn: Boolean,
    onDanmakuToggle: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** 无 PlayerViewModel 的离线本地播放页，通过此回调打开「选择弹幕匹配」弹窗。 */
    onSearchDanmaku: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by DanmakuSourceManager.sources.collectAsStateWithLifecycle()
    val activeId by DanmakuSourceManager.activeSourceId.collectAsStateWithLifecycle()
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }

    val pickDanmaku = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            DanmakuSourceManager.importLocal(context, uri)
                .onSuccess {
                    onDanmakuToggle(true)
                    Toast.makeText(context, "已导入弹幕：${it.name}（${it.itemCount} 条）", Toast.LENGTH_SHORT).show()
                }
                .onFailure { Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    PlayerFeatureSheet(
        title = "弹幕源",
        subtitle = if (activeId == null) "自动匹配" else sources.firstOrNull { it.id == activeId }?.name,
        onDismiss = onDismiss,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "显示弹幕",
                color = FeaturePanelText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = danmakuOn,
                onCheckedChange = onDanmakuToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = Color.White.copy(alpha = 0.9f),
                    uncheckedTrackColor = Color.White.copy(alpha = 0.18f),
                ),
            )
        }

        FeatureDivider()

        FeatureSectionTitle("弹幕来源", "${sources.size + 1} 项")
        SourceRow(
            title = "自动匹配（弹弹play / 后端）",
            value = "按番名与集数自动匹配",
            selected = activeId == null,
            onClick = {
                scope.launch {
                    DanmakuSourceManager.activate(null)
                        .onFailure { Toast.makeText(context, it.message ?: "切换失败", Toast.LENGTH_SHORT).show() }
                }
            },
        )
        sources.forEach { source ->
            SourceRow(
                title = source.name,
                value = "${if (source.kind == DanmakuSourceKind.LOCAL) "本地" else "网络"} · ${source.itemCount} 条",
                selected = activeId == source.id,
                onClick = {
                    scope.launch {
                        DanmakuSourceManager.activate(source.id)
                            .onSuccess { onDanmakuToggle(true) }
                            .onFailure {
                                Toast.makeText(context, "加载失败：${it.message}", Toast.LENGTH_LONG).show()
                            }
                    }
                },
                onDelete = { DanmakuSourceManager.remove(source.id) },
            )
        }

        Spacer(Modifier.height(10.dp))
        FeatureActionRow(
            title = "导入本地弹幕",
            value = "XML / ASS / SRT / JSON",
            onClick = { pickDanmaku.launch(arrayOf("text/xml", "application/xml", "text/plain", "application/json", "*/*")) },
        )
        if (viewModel != null || onSearchDanmaku != null) {
            Spacer(Modifier.height(8.dp))
            FeatureActionRow(
                title = "网络弹幕：弹弹play 搜索",
                value = "按番名选集",
                onClick = {
                    onDismiss()
                    if (viewModel != null) viewModel.openDanmakuSearch() else onSearchDanmaku?.invoke()
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        FeatureActionRow(
            title = "网络弹幕：输入直链导入",
            value = "XML / ASS / JSON",
            onClick = { showUrlDialog = true },
        )
        Text(
            text = "自定义弹幕源会覆盖当前自动匹配的弹幕；切回「自动匹配」即恢复。",
            color = FeaturePanelMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("导入网络弹幕") },
            text = {
                Column {
                    Text("输入弹幕文件的 http/https 直链（Bilibili XML / ASS / SRT / JSON）", style = MaterialTheme.typography.bodySmall, color = FeaturePanelMuted)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("弹幕链接") },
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
                        Toast.makeText(context, "请输入弹幕链接", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    showUrlDialog = false
                    scope.launch {
                        DanmakuSourceManager.importUrl(url)
                            .onSuccess {
                                onDanmakuToggle(true)
                                Toast.makeText(context, "已导入网络弹幕：${it.name}（${it.itemCount} 条）", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showUrlDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SourceRow(
    title: String,
    value: String,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                else Color.White.copy(alpha = 0.06f),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = FeaturePanelText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.sp,
                maxLines = 1,
            )
            Text(text = value, color = FeaturePanelMuted, style = MaterialTheme.typography.bodySmall, fontSize = 11.sp)
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "当前弹幕源",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "删除弹幕源",
                    tint = FeaturePanelMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            Spacer(Modifier.size(6.dp))
        }
    }
}
