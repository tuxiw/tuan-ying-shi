package com.tuanyingshi.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 搜索页空态：历史搜索词 + 热搜词（排行榜标题）。
 * 两个区块都为空时回退为原来的引导文案。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchKeywordPanel(
    history: List<String>,
    hotKeywords: List<String>,
    onKeywordClick: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (history.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "搜索历史",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClearHistory) {
                    Text("清空")
                }
            }
            KeywordChips(history, onKeywordClick)
        }

        if (hotKeywords.isNotEmpty()) {
            Text(
                text = "热搜榜",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            KeywordChips(hotKeywords, onKeywordClick)
        }

        if (history.isEmpty() && hotKeywords.isEmpty()) {
            CenteredMessage(
                "输入关键词，搜索你想看的番剧",
                modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeywordChips(
    keywords: List<String>,
    onClick: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        keywords.forEach { keyword ->
            AssistChip(
                onClick = { onClick(keyword) },
                label = { Text(keyword) },
            )
        }
    }
}
