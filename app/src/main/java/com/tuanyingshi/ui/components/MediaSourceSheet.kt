package com.tuanyingshi.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.domain.model.SourceCandidate
import com.tuanyingshi.domain.model.SourceQueryState
import com.tuanyingshi.domain.model.SourceQueryStatus

/**
 * 数据源选择器（对标 animeko MediaSelector / 参考第三方播放器的「选择数据源」面板）。
 *
 * - **简单模式**：每个源一行（图标 + 名称 + 验证警告），下方 FlowRow 线路 chips，点击即选中；
 * - **详细模式**：查询进度（已查询 x/x 数据源）、逐源统计 chips（图标 + 资源数），
 *   分辨率 / 字幕 / 字幕组筛选，以及按资源维度展开的列表；
 * - **编辑查询请求**：修改主搜索名 / 次要搜索名 / 集序号后重新查询（[onRequery]）。
 *
 * [queryStates] 为各源的查询状态快照（由 SourceCandidateProvider 的 onProgress 回传），
 * 为空表示当前调用方未接入进度上报（此时详细模式的进度区自动隐藏）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MediaSourceSheet(
    candidates: List<SourceCandidate>,
    currentSourceId: String,
    currentChannelIndex: Int,
    onSelect: (SourceCandidate, Int) -> Unit,
    /** 详细模式点击具体资源行时回传该集；未传时退化为仅选源+线路。 */
    onSelectEpisode: (SourceCandidate, Int, Episode) -> Unit = { c, line, _ -> onSelect(c, line) },
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    queryStates: List<SourceQueryState> = emptyList(),
    queriedCount: Int = -1,
    queryTotal: Int = -1,
    searchTitle: String = "",
    onRequery: (title: String, aliases: List<String>) -> Unit = { _, _ -> },
    onRefresh: () -> Unit = {},
) {
    var detailedMode by remember { mutableStateOf(false) }
    var showEditQuery by remember { mutableStateOf(false) }
    // 「集序号」筛选（编辑查询请求里设置）：过滤资源列表，只留对应序号的集
    var episodeFilter by remember { mutableStateOf<Int?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            // ── 标题行：选择数据源 + 编辑查询请求 + 关闭 ──
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "选择数据源",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showEditQuery = true }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "编辑查询请求",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // ── 简单模式 / 详细模式 分段切换 ──
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                SegmentedButton(
                    selected = !detailedMode,
                    onClick = { detailedMode = false },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    label = { Text("简单模式") },
                    icon = {
                        if (!detailedMode) {
                            Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(16.dp))
                        }
                    },
                )
                SegmentedButton(
                    selected = detailedMode,
                    onClick = { detailedMode = true },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    label = { Text("详细模式") },
                    icon = {
                        if (detailedMode) {
                            Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(16.dp))
                        }
                    },
                )
            }
            Spacer(Modifier.height(8.dp))

            if (candidates.isEmpty() && queryStates.isEmpty()) {
                // 查询进行中（还没回任何源）时显示进度，不要直接判成「没有数据源」
                if (queryTotal > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "正在查询数据源 $queriedCount/$queryTotal",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        "当前没有可用的 CSS 数据源",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else if (!detailedMode) {
                // ───────────── 简单模式：源 + 线路 chips ─────────────
                LazyColumn(Modifier.fillMaxWidth()) {
                    itemsIndexed(candidates, key = { _, c -> c.sourceId }) { _, candidate ->
                        val state = queryStates.firstOrNull { it.ruleId == candidate.sourceId }
                        SimpleSourceItem(
                            candidate = candidate,
                            isCurrentSource = candidate.sourceId == currentSourceId,
                            needsVerify = state?.status == SourceQueryStatus.NeedsVerify,
                            currentChannelIndex = currentChannelIndex,
                            onSelect = onSelect,
                            latencyMs = state?.latencyMs,
                        )
                    }
                }
            } else {
                // ───────────── 详细模式 ─────────────
                val entries = remember(candidates) { buildResourceEntries(candidates) }
                var resFilter by remember { mutableStateOf<String?>(null) }
                var subFilter by remember { mutableStateOf<String?>(null) }
                var groupFilter by remember { mutableStateOf<String?>(null) }
                // 按数据源筛选（点击「在线」区的源 chip 切换）
                var sourceFilter by remember { mutableStateOf<String?>(null) }
                val filtered = entries.filter { e ->
                    (resFilter == null || e.resolution == resFilter) &&
                        (subFilter == null || e.subtitle == subFilter) &&
                        (groupFilter == null || e.group == groupFilter) &&
                        (episodeFilter == null || e.epNumber == episodeFilter) &&
                        (sourceFilter == null || e.candidate.sourceId == sourceFilter)
                }
                DetailedModeContent(
                    candidates = candidates,
                    entries = entries,
                    filtered = filtered,
                    queryStates = queryStates,
                    queriedCount = queriedCount,
                    queryTotal = queryTotal,
                    currentSourceId = currentSourceId,
                    sourceFilter = sourceFilter, onSourceFilter = { sourceFilter = it },
                    resFilter = resFilter, onResFilter = { resFilter = it },
                    subFilter = subFilter, onSubFilter = { subFilter = it },
                    groupFilter = groupFilter, onGroupFilter = { groupFilter = it },
                    episodeFilter = episodeFilter, onEpisodeFilter = { episodeFilter = it },
                    onRefresh = onRefresh,
                    onSelect = onSelect,
                    onSelectEpisode = onSelectEpisode,
                )
            }
        }
    }

    if (showEditQuery) {
        EditQueryDialog(
            initialTitle = searchTitle,
            initialEpisode = episodeFilter,
            onDismiss = { showEditQuery = false },
            onSave = { title, aliases, ep ->
                showEditQuery = false
                episodeFilter = ep
                onRequery(title, aliases)
            },
        )
    }
}

// ───────────────────────── 简单模式 ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimpleSourceItem(
    candidate: SourceCandidate,
    isCurrentSource: Boolean,
    needsVerify: Boolean,
    currentChannelIndex: Int,
    onSelect: (SourceCandidate, Int) -> Unit,
    latencyMs: Long? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SourceIcon(iconUrl = candidate.iconUrl, size = 26.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                candidate.sourceName.ifBlank { "未命名数据源" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            latencyMs?.let { ms ->
                Spacer(Modifier.width(8.dp))
                Text(
                    "${ms}ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = latencyColor(ms),
                )
            }
            if (needsVerify) {
                Spacer(Modifier.width(10.dp))
                Text(
                    "需要处理验证",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                )
            }
            if (isCurrentSource) {
                Spacer(Modifier.width(10.dp))
                Text(
                    "当前",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            RoundedCornerShape(4.dp),
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        // 线路 chips：FlowRow 自动换行（对齐参考 UI），点击某线路即选中「该源 + 该线路」
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            candidate.channelNames.forEachIndexed { index, name ->
                val selected = isCurrentSource && index == currentChannelIndex
                Box(
                    modifier = Modifier
                        .clipChip()
                        .clickable { onSelect(candidate, index) }
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        name,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

// ───────────────────────── 详细模式 ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailedModeContent(
    candidates: List<SourceCandidate>,
    entries: List<ResourceEntry>,
    filtered: List<ResourceEntry>,
    queryStates: List<SourceQueryState>,
    queriedCount: Int,
    queryTotal: Int,
    currentSourceId: String,
    sourceFilter: String?,
    onSourceFilter: (String?) -> Unit,
    resFilter: String?,
    onResFilter: (String?) -> Unit,
    subFilter: String?,
    onSubFilter: (String?) -> Unit,
    groupFilter: String?,
    onGroupFilter: (String?) -> Unit,
    episodeFilter: Int?,
    onEpisodeFilter: (Int?) -> Unit,
    onRefresh: () -> Unit,
    onSelect: (SourceCandidate, Int) -> Unit,
    onSelectEpisode: (SourceCandidate, Int, Episode) -> Unit,
) {
    // 当前展开的下拉筛选（res/sub/group），null = 全部收起
    var openDropdown by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxWidth()) {
        // ── 查询进度 ──
        if (queryTotal > 0) {
            item(key = "progress") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "已查询 $queriedCount/$queryTotal 数据源",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (queriedCount < queryTotal) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = "重新查询",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // ── 逐源统计 chips（图标 + 资源数 / 状态），点击按该源筛选资源列表 ──
        item(key = "sources") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(
                    "在线",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    queryStates.forEach { state ->
                        SourceStatChip(
                            state = state,
                            isCurrent = state.ruleId == currentSourceId,
                            isSelected = state.ruleId == sourceFilter,
                            onClick = {
                                onSourceFilter(if (sourceFilter == state.ruleId) null else state.ruleId)
                            },
                        )
                    }
                    // 无进度上报时回退：从候选列表统计
                    if (queryStates.isEmpty()) {
                        candidates.forEach { c ->
                            val count = c.channels.values.sumOf { it.size }
                            SourceStatChip(
                                state = SourceQueryState(
                                    ruleId = c.sourceId,
                                    name = c.sourceName,
                                    iconUrl = c.iconUrl,
                                    status = SourceQueryStatus.Ok,
                                    episodeCount = count,
                                ),
                                isCurrent = c.sourceId == currentSourceId,
                                isSelected = c.sourceId == sourceFilter,
                                onClick = {
                                    onSourceFilter(if (sourceFilter == c.sourceId) null else c.sourceId)
                                },
                            )
                        }
                    }
                }
            }
        }

        // ── 筛选 ──
        item(key = "filters") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    "筛选到 ${filtered.size}/${entries.size} 条资源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                // 筛选 chips 一行横排（FlowRow 溢出自动换行）
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (sourceFilter != null) {
                        FilterChip(
                            selected = true,
                            onClick = { onSourceFilter(null) },
                            label = {
                                Text(
                                    queryStates.firstOrNull { it.ruleId == sourceFilter }?.name
                                        ?: candidates.firstOrNull { it.sourceId == sourceFilter }?.sourceName
                                        ?: sourceFilter,
                                )
                            },
                            trailingIcon = {
                                Icon(Icons.Filled.Close, contentDescription = null, Modifier.size(16.dp))
                            },
                        )
                    }
                    FilterChip(
                        selected = resFilter != null,
                        onClick = { openDropdown = if (openDropdown == "res") null else "res" },
                        label = { Text(resFilter ?: "分辨率") },
                        trailingIcon = {
                            Icon(
                                if (openDropdown == "res") Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                Modifier.size(18.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = subFilter != null,
                        onClick = { openDropdown = if (openDropdown == "sub") null else "sub" },
                        label = { Text(subFilter ?: "字幕") },
                        trailingIcon = {
                            Icon(
                                if (openDropdown == "sub") Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                Modifier.size(18.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = groupFilter != null,
                        onClick = { openDropdown = if (openDropdown == "group") null else "group" },
                        label = { Text(groupFilter ?: "字幕组") },
                        trailingIcon = {
                            Icon(
                                if (openDropdown == "group") Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                Modifier.size(18.dp),
                            )
                        },
                    )
                    if (episodeFilter != null) {
                        FilterChip(
                            selected = true,
                            onClick = { onEpisodeFilter(null) },
                            label = { Text("第 $episodeFilter 集 ×") },
                        )
                    }
                }
                // 内联展开：点开的下拉选项铺满一行，显示在 chips 下方（不用 DropdownMenu——
                // 其 Popup 层级低于 ModalBottomSheet 会被面板盖住）
                when (openDropdown) {
                    "res" -> DropdownOptionsRow(
                        label = "分辨率",
                        options = distinctNonNull(entries) { it.resolution },
                        selected = resFilter,
                        onSelect = {
                            onResFilter(it)
                            openDropdown = null
                        },
                    )
                    "sub" -> DropdownOptionsRow(
                        label = "字幕",
                        options = distinctNonNull(entries) { it.subtitle },
                        selected = subFilter,
                        onSelect = {
                            onSubFilter(it)
                            openDropdown = null
                        },
                    )
                    "group" -> DropdownOptionsRow(
                        label = "字幕组",
                        options = distinctNonNull(entries) { it.group },
                        selected = groupFilter,
                        onSelect = {
                            onGroupFilter(it)
                            openDropdown = null
                        },
                    )
                }
            }
        }

        // ── 资源列表 ──
        itemsIndexed(filtered, key = { _, e -> "${e.candidate.sourceId}-${e.lineIndex}-${e.index}-${e.episode.url}" }) { _, e ->
            ResourceRow(
                entry = e,
                // 资源行本身的线路即其所在线路，当前源下的所有资源行都视为「当前」高亮
                isCurrent = e.candidate.sourceId == currentSourceId,
                onClick = { onSelectEpisode(e.candidate, e.lineIndex, e.episode) },
            )
        }
        if (filtered.isEmpty()) {
            item(key = "empty") {
                Text(
                    "没有符合筛选条件的资源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/**
 * 逐源统计 chip：图标 + 资源数；查询中转圈，无资源 ×，需验证橙色「验」，跳过验证灰色「略」。
 * 点击按该源筛选资源列表（再次点击取消），选中态高亮描边。
 */
@Composable
private fun SourceStatChip(
    state: SourceQueryState,
    isCurrent: Boolean,
    isSelected: Boolean = false,
    onClick: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .clipChip()
            .border(
                1.dp,
                when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                    else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                },
                RoundedCornerShape(16.dp),
            )
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    Color.Unspecified
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceIcon(iconUrl = state.iconUrl, size = 18.dp)
        Spacer(Modifier.width(5.dp))
        when (state.status) {
            SourceQueryStatus.Querying, SourceQueryStatus.Pending ->
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
            SourceQueryStatus.Ok -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${state.episodeCount}", style = MaterialTheme.typography.labelMedium)
                    state.latencyMs?.let { ms ->
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "${ms}ms",
                            style = MaterialTheme.typography.labelMedium,
                            color = latencyColor(ms),
                        )
                    }
                }
            }
            SourceQueryStatus.Empty, SourceQueryStatus.Failed -> Text(
                "×",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
            SourceQueryStatus.Stopped -> Text(
                "停",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline,
            )
            SourceQueryStatus.NeedsVerify -> Text(
                "验",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
            SourceQueryStatus.SkippedVerify -> Text(
                "略",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

/**
 * 资源行：集名 + 该源匹配到的番剧标题 + 播放地址（完整）+ 属性 chips + 来源行。
 *
 * 「番剧标题」来自 [SourceCandidate.animeTitle]——各源搜索到的标题可能与主搜索名不同；
 * 「播放地址」为 [Episode.url] 原文，不做省略（超长链接插入零宽空格换行，点复制按钮拿到原文）。
 */
@Composable
private fun ResourceRow(entry: ResourceEntry, isCurrent: Boolean, onClick: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clipChip()
            .background(
                if (isCurrent) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            entry.episode.name.ifBlank { "第 ${entry.index + 1} 集" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.candidate.animeTitle.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "番剧：${entry.candidate.animeTitle}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.resolution != null || entry.subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                entry.resolution?.let {
                    MiniTag(it, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                entry.subtitle?.let {
                    MiniTag(it, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                entry.group?.let {
                    MiniTag(it, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                "地址",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 1.dp),
            )
            Spacer(Modifier.width(6.dp))
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(
                    entry.episode.url.ifBlank { "（无播放地址）" }.let(::breakableUrl),
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp),
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(entry.episode.url)) },
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = "复制播放地址",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SourceIcon(iconUrl = entry.candidate.iconUrl, size = 18.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                entry.candidate.sourceName.ifBlank { "未命名数据源" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.lineName.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    entry.lineName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isCurrent) {
                Spacer(Modifier.weight(1f))
                Text(
                    "当前",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun MiniTag(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        modifier = Modifier
            .background(bg, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * 下拉筛选的选项行（分辨率 / 字幕 / 字幕组）：铺满一行的 FlowRow chips。
 *
 * 注意：**不使用 DropdownMenu** —— 它的 Popup 窗口层级低于 ModalBottomSheet 的独立窗口，
 * 菜单会被面板盖住导致「点击无效果」。改为内联展开：点击筛选 chip 后选项铺在其下方。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DropdownOptionsRow(
    label: String,
    options: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        if (selected != null) {
            FilterChip(
                selected = false,
                onClick = { onSelect(null) },
                label = { Text("全部 $label") },
            )
        }
        options.forEach { opt ->
            FilterChip(
                selected = opt == selected,
                onClick = { onSelect(opt) },
                label = { Text(opt) },
            )
        }
    }
}

// ───────────────────────── 编辑查询请求（图4） ─────────────────────────

/**
 * 编辑查询请求：主搜索名（多数源使用）、次要搜索名（逗号/空格分隔，可选）、
 * 集序号（可选，过滤资源列表）。保存后触发 [onSave] 重新查询。
 */
@Composable
private fun EditQueryDialog(
    initialTitle: String,
    initialEpisode: Int?,
    onDismiss: () -> Unit,
    onSave: (title: String, aliases: List<String>, episode: Int?) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var aliases by remember { mutableStateOf("") }
    var episode by remember { mutableStateOf(initialEpisode?.toString() ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑查询请求") },
        confirmButton = {
            TextButton(
                onClick = {
                    val t = title.trim()
                    if (t.isEmpty()) return@TextButton
                    val aliasList = aliases.split(',', '，', ' ', '\n')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    val ep = episode.trim().toIntOrNull()
                    onSave(t, aliasList, ep)
                },
                enabled = title.trim().isNotEmpty(),
            ) { Text("保存并刷新") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("主搜索名") },
                    supportingText = { Text("大多数数据源只使用此名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = aliases,
                    onValueChange = { aliases = it },
                    label = { Text("次要搜索名（可选，逗号分隔）") },
                    supportingText = { Text("用于主搜索名查不到资源时的备用关键词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = episode,
                    onValueChange = { episode = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("集序号（可选）") },
                    supportingText = { Text("筛选资源列表，只显示对应序号的集，例如 01") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

// ───────────────────────── 资源解析工具 ─────────────────────────

/** 圆角容器修饰：资源行 / 统计 chip / 线路 chip 共用。 */
private fun Modifier.clipChip(shape: RoundedCornerShape = RoundedCornerShape(10.dp)): Modifier = clip(shape)

