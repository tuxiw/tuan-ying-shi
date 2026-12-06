package com.tuanyingshi.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.tuanyingshi.ui.components.CenteredMessage
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.components.maxContentWidth
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.util.SourceHolder

/**
 * 浏览历史页：v1.0.2 起按「当时使用的资源」分 Tab 展示。
 * 点击的记录若与当前选中的资源不一致，不直接跳详情（会因解析口径不同而空白/报错），
 * 而是弹说明并引导用户带片名去搜索页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    navController: NavController,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    val selectedSourceId by viewModel.selectedSourceId.collectAsStateWithLifecycle()
    val currentSourceId by viewModel.currentSourceId.collectAsStateWithLifecycle()

    // 点击到「资源不一致」的记录时先给一次说明，再引导去搜索
    var mismatchItem by remember { mutableStateOf<HistoryItemUi?>(null) }

    fun openHistoryItem(item: HistoryItemUi) {
        // 空串 = 旧记录 / 后端历史，无法判断来源，保持原来的直接打开行为
        if (item.sourceId.isNotBlank() && item.sourceId != currentSourceId) {
            mismatchItem = item
        } else {
            navController.navigate(Screen.Detail.create(item.detailUrl, item.sourceId))
        }
    }

    if (mismatchItem != null) {
        val item = mismatchItem!!
        val recordName = item.sourceName?.takeIf { it.isNotBlank() }
            ?: SourceHolder.getResourceSource(item.sourceId)?.name
            ?: "其它资源"
        val currentName = SourceHolder.getResourceSource(currentSourceId)?.name ?: "当前资源"
        AlertDialog(
            onDismissRequest = { mismatchItem = null },
            title = { Text("数据源不一致") },
            text = {
                Text(
                    "这条记录来自「$recordName」，当前使用的是「$currentName」。\n" +
                        "直接打开可能无法正常解析，建议按片名重新搜索。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    mismatchItem = null
                    navController.navigate(Screen.Search.create(item.title))
                }) { Text("去搜索") }
            },
            dismissButton = {
                TextButton(onClick = { mismatchItem = null }) { Text("取消") }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("浏览历史") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (history.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clearAll() }) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = "清空历史")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                windowInsets = WindowInsets(0),
            )
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            if (tabs.size > 1) {
                ScrollableTabRow(
                    selectedTabIndex = tabs.indexOfFirst { it.id == selectedSourceId }
                        .coerceAtLeast(0),
                    modifier = Modifier.fillMaxWidth(),
                    edgePadding = 12.dp,
                ) {
                    tabs.forEach { tab ->
                        Tab(
                            selected = tab.id == selectedSourceId,
                            onClick = { viewModel.selectSource(tab.id) },
                            text = { Text("${tab.name} ${tab.count}") },
                        )
                    }
                }
            }
            if (history.isEmpty()) {
                CenteredMessage("暂无浏览记录", Modifier.fillMaxSize())
            } else if (isTablet()) {
                // 平板端：两列网格展示，更充分地利用横向空间
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize().widthIn(max = maxContentWidth),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(history, key = { it.id }) { item ->
                        HistoryRow(
                            item = item,
                            onClick = { openHistoryItem(item) },
                            onRemove = { viewModel.remove(item.detailUrl) },
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().widthIn(max = maxContentWidth),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    itemsIndexed(history, key = { index, item -> "${index}_${item.id}" }) { _, item ->
                        HistoryRow(
                            item = item,
                            onClick = { openHistoryItem(item) },
                            onRemove = { viewModel.remove(item.detailUrl) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    item: HistoryItemUi,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = item.imgUrl,
            contentDescription = item.title,
            modifier = Modifier
                .size(56.dp, 76.dp)
                .clip(RoundedCornerShape(6.dp)),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            if (item.episodeName.isNullOrBlank().not()) {
                Text(
                    text = "看到：${item.episodeName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = "浏览过",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            // 数据来源：本地历史记录了当时使用的数据源（如「叽哔动漫」）
            val sourceText = item.sourceName?.takeIf { it.isNotBlank() }
            Text(
                text = sourceText?.let { "数据源：$it" } ?: formatRelativeTime(item.updatedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sourceText != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatRelativeTime(item.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onRemove) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 相对时间：刚刚 / x 分钟前 / x 小时前 / x 天前 / x 周前；时间无效时返回空串兜底。 */
private fun formatRelativeTime(timeMillis: Long): String {
    if (timeMillis <= 0L) return ""
    val diff = System.currentTimeMillis() - timeMillis
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        diff < 7 * 86_400_000 -> "${diff / 86_400_000} 天前"
        else -> "${diff / (7 * 86_400_000)} 周前"
    }
}
