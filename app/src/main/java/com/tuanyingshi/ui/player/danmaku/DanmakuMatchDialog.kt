package com.tuanyingshi.ui.player.danmaku

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.data.remote.parse.DandanplaySource
import com.tuanyingshi.data.remote.parse.DandanplaySource.DanmakuSearchEntry
import com.tuanyingshi.ui.player.DanmakuMatchInfo
import com.tuanyingshi.util.NetworkMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 弹幕匹配信息条（在线 / 离线播放页共用）：常驻显示在信息面板顶部。
 * - 已匹配：展示「番名 · 集名」，点击可更换匹配；
 * - 未匹配：提示用户点击自行选择对应的番剧 / 集；
 * - 离线：说明需联网匹配，也可通过「弹幕源」导入本地弹幕文件。
 */
@Composable
fun DanmakuMatchBar(
    match: DanmakuMatchInfo?,
    modifier: Modifier = Modifier,
    offline: Boolean = false,
    onSearch: () -> Unit,
) {
    Surface(
        modifier = modifier.clickable(onClick = onSearch),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Subtitles,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                when {
                    match != null -> {
                        Text(
                            text = "弹幕匹配：${match.animeTitle} · ${match.episodeTitle}",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                        )
                        Text(
                            text = "点击可更换弹幕对应的番剧 / 集",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    offline -> {
                        Text(
                            text = "离线播放：联网后可自动匹配弹幕，或点击手动选择",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                        )
                        Text(
                            text = "也可在「弹幕源」中导入本地弹幕文件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    else -> {
                        Text(
                            text = "未匹配到弹幕，点击选择对应的番剧 / 集",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            IconButton(onClick = onSearch) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = "选择弹幕匹配",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * 选择弹幕匹配弹窗（在线 / 离线播放页共用）：按关键词搜索弹弹play 的番剧与集，点选后加载对应弹幕。
 * 打开时若 [initialQuery] 非空会自动搜索一次，让用户立即看到候选。
 */
@Composable
fun DanmakuMatchDialog(
    initialQuery: String,
    onSelect: (DanmakuSearchEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val online by NetworkMonitor.isOnline.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf(initialQuery) }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<DanmakuSearchEntry>>(emptyList()) }

    fun search(keyword: String) {
        if (keyword.isBlank() || !online) return
        keyboard?.hide()
        searching = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { DandanplaySource.searchDanmaku(keyword) }.getOrDefault(emptyList())
            }
            results = res
            searching = false
        }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && online) search(initialQuery)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        title = { Text("选择弹幕匹配") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("番名 / 集名关键词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search(query) }),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { search(query) },
                    enabled = online && query.isNotBlank() && !searching,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("搜索") }
                Spacer(Modifier.height(8.dp))
                when {
                    !online -> Text(
                        "当前处于离线状态，无法搜索弹弹play 弹幕。联网后即可匹配，或先导入本地弹幕文件。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    searching -> Box(
                        Modifier.fillMaxWidth().height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                    results.isEmpty() -> Text(
                        if (query.isBlank()) "输入关键词后搜索弹幕对应的番剧与集数"
                        else "未找到匹配的弹幕",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(results, key = { it.episodeId }) { entry ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(entry) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                            ) {
                                Text(
                                    entry.animeTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                )
                                Text(
                                    entry.episodeTitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
    )
}
