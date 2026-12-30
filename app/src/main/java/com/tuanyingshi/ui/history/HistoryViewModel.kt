package com.tuanyingshi.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tuanyingshi.data.local.entity.HistoryEntity
import com.tuanyingshi.data.remote.backend.BackendClient
import com.tuanyingshi.data.remote.backend.HistoryItemVO
import com.tuanyingshi.data.remote.parse.Hanime1Source
import com.tuanyingshi.data.repository.HistoryRepository
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.ContentPrefs
import com.tuanyingshi.util.SourceHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject

/** 「未知来源」分组的内部 id（真实 sourceId 为空串，不能用空串当 Tab id——空串已表示「全部」）。 */
const val UNKNOWN_HISTORY_TAB_ID = "__unknown__"

/** 历史页顶部按资源分 Tab 的一项。 */
data class HistorySourceTab(val id: String, val name: String, val count: Int)

/**
 * 浏览历史 ViewModel：后端模式下从自建后端 /user/history 拉取（云端同步），
 * 否则读取本地 Room。统一映射为 [HistoryItemUi] 供界面渲染，删除 / 清空亦按当前模式分流。
 *
 * v1.0.2：按「当时使用的资源源」分 Tab；点击时把记录的 sourceId 与当前全局源比对，
 * 不一致则引导到搜索页（见 HistoryScreen）。旧记录没有 source_id，
 * 用 sourceName / detailUrl 域名尽力回填。
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
) : ViewModel() {

    private val _allHistory = MutableStateFlow<List<HistoryItemUi>>(emptyList())
    private val _tabs = MutableStateFlow<List<HistorySourceTab>>(emptyList())
    val tabs: StateFlow<List<HistorySourceTab>> = _tabs.asStateFlow()

    /** 空串 = 「全部」Tab。 */
    private val _selectedSourceId = MutableStateFlow("")
    val selectedSourceId: StateFlow<String> = _selectedSourceId.asStateFlow()

    /** 当前全局选中的资源源 id；每次 load 刷新，切源后回到历史页能拿到最新值。 */
    private val _currentSourceId = MutableStateFlow(SourceHolder.currentSourceId)
    val currentSourceId: StateFlow<String> = _currentSourceId.asStateFlow()

    val history: StateFlow<List<HistoryItemUi>> =
        combine(_allHistory, _selectedSourceId) { all, selected ->
            when {
                selected.isBlank() -> all
                selected == UNKNOWN_HISTORY_TAB_ID -> all.filter { it.sourceId.isBlank() }
                else -> all.filter { it.sourceId == selected }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            // Hanime1 全站成人内容：NSFW 屏蔽开启时，其浏览记录一并隐藏（本地记录带 sourceName）
            val hideNsfwSource = ContentPrefs.isNsfwBlocked()
            val raw = if (BackendPrefs.isBackendMode()) {
                runCatching { BackendClient.api.history(1, 100).data?.records.orEmpty() }
                    .getOrDefault(emptyList())
                    .map { it.toUi() }
            } else {
                historyRepository.observeHistory().first().map { it.toUi() }
            }.filterNot { hideNsfwSource && it.sourceName == Hanime1Source.SOURCE_NAME }

            // 旧记录（v9 之前）没有 source_id：按数据源名称 / detailUrl 域名尽力回填；
            // 已移除的「弹弹play」聚合虚拟源记录统一归一到当前播放资源，历史页不再出现弹弹play。
            val currentId = SourceHolder.currentSourceId
            val currentName = SourceHolder.getResourceSource(currentId)?.name.orEmpty()
            val list = raw.map { item ->
                val migrated = if (
                    item.sourceId == SourceHolder.LEGACY_EXTERNAL_CSS_SOURCE_ID ||
                    item.sourceId == "dandanplay" ||
                    item.sourceName == "弹弹play"
                ) {
                    item.copy(sourceId = currentId, sourceName = currentName)
                } else {
                    item
                }
                if (migrated.sourceId.isNotBlank()) migrated
                else migrated.copy(sourceId = inferSourceId(migrated))
            }
            _allHistory.value = list
            _currentSourceId.value = currentId
            _tabs.value = buildTabs(list)
            // 选中的 Tab 若已不存在（如清空了某个源的记录）回到「全部」
            if (_selectedSourceId.value.isNotBlank() &&
                _tabs.value.none { it.id == _selectedSourceId.value }
            ) {
                _selectedSourceId.value = ""
            }
        }
    }

    fun selectSource(id: String) {
        _selectedSourceId.value = id
    }

    fun remove(itemId: String) {
        viewModelScope.launch {
            // 后端模式下由 HistoryRepository 内部按 animeId 分流到 /user/history 删除；
            // itemId 传入的是 HistoryItemUi.detailUrl（后端模式即 animeId）。
            historyRepository.remove(itemId)
            load()
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            if (BackendPrefs.isBackendMode()) {
                runCatching { BackendClient.api.clearHistory() }
            } else {
                historyRepository.deleteAll()
            }
            load()
        }
    }

    private fun buildTabs(list: List<HistoryItemUi>): List<HistorySourceTab> {
        val result = mutableListOf(HistorySourceTab("", "全部", list.size))
        if (list.isEmpty()) return result
        list.groupBy { it.sourceId }.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, List<HistoryItemUi>>> { it.value.size }
                    .thenBy { it.key },
            )
            .forEach { (id, items) ->
                val tabId = if (id.isBlank()) UNKNOWN_HISTORY_TAB_ID else id
                val name = when {
                    id.isBlank() -> "未知来源"
                    else -> SourceHolder.getResourceSource(id)?.name
                        ?: items.firstOrNull()?.sourceName?.takeIf { it.isNotBlank() }
                        ?: "其它资源"
                }
                result.add(HistorySourceTab(tabId, name, items.size))
            }
        return result
    }

    /** 旧历史记录没有 source_id：按显示名 → 特殊 URL → 域名 的顺序推断。 */
    private fun inferSourceId(item: HistoryItemUi): String {
        val sources = SourceHolder.getResourceSources()
        item.sourceName?.takeIf { it.isNotBlank() }?.let { name ->
            sources.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it.id }
        }
        val url = item.detailUrl
        if (url.isBlank()) return ""
        // Hanime1 详情是 "video/{code}" 这类相对路径，无域名可比对
        if (url.startsWith("video/", ignoreCase = true)) {
            return sources.firstOrNull { it.id == "builtin_hanime1" }?.id.orEmpty()
        }
        // 后端模式下 detailUrl 是纯数字 animeId，无法反推本地资源源
        if (url.all { it.isDigit() }) return ""
        val host = hostOf(url)
        if (host.isNotBlank()) {
            sources.firstOrNull { hostOf(it.baseUrl) == host }?.let { return it.id }
        }
        return ""
    }

    private fun hostOf(url: String): String = runCatching {
        java.net.URI(url).host.orEmpty()
    }.getOrDefault("").removePrefix("www.").lowercase()
}

/** 历史条目的统一展示模型（本地 / 后端共用）。 */
data class HistoryItemUi(
    val id: String,
    val detailUrl: String,
    val title: String,
    val imgUrl: String?,
    val episodeName: String?,
    val updatedAt: Long,
    /** 该条记录使用的数据源名称（本地记录才有；后端历史暂不返回来源）。 */
    val sourceName: String? = null,
    /** v1.0.2：该条记录使用的资源源 id；空串表示未知（旧记录 / 后端历史）。 */
    val sourceId: String = "",
)

private fun HistoryEntity.toUi() = HistoryItemUi(
    id = detailUrl,
    detailUrl = detailUrl,
    title = title,
    imgUrl = imgUrl,
    episodeName = lastEpisodeName,
    updatedAt = updatedAt,
    sourceName = sourceName.ifBlank { null },
    sourceId = sourceId,
)

private fun HistoryItemVO.toUi() = HistoryItemUi(
    id = (id?.toString() ?: detailUrl).orEmpty(),
    detailUrl = (animeId?.toString() ?: detailUrl).orEmpty(),
    title = title ?: "未命名",
    imgUrl = imgUrl ?: img,
    episodeName = episodeName,
    // 后端时间字段是 watchedAt（updatedAt/createdAt 后端并不返回，之前取到 null 被解析成 0）
    updatedAt = parseTime(watchedAt ?: watchedAtText),
)

private fun parseTime(s: String?): Long {
    if (s.isNullOrBlank()) return 0L
    return runCatching {
        val normalized = s.replace(" ", "T").replace("Z", "")
        // 后端下发的是服务器本地时间（无时区后缀），按系统时区解析；用 UTC 会差 8 小时
        LocalDateTime.parse(normalized).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrDefault(0L)
}
