package com.tuanyingshi.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tuanyingshi.domain.model.Anime
import com.tuanyingshi.domain.repository.AnimeRepository
import com.tuanyingshi.data.repository.ContentFilterRepository
import com.tuanyingshi.util.AnimeInfoPrefs
import com.tuanyingshi.util.SourceHolder
import com.tuanyingshi.util.SourceMode
import com.tuanyingshi.util.filterContent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RankingViewModel @Inject constructor(
    private val animeRepository: AnimeRepository,
    private val contentFilter: ContentFilterRepository,
) : ViewModel() {

    /** 排行榜当前分类（仅用于标签高亮与初始页）。 */
    private val _category = MutableStateFlow(
        if (SourceHolder.currentSourceMode == SourceMode.Hanime1) RankingCategory.LIANFAN else RankingCategory.TV
    )
    val category: StateFlow<RankingCategory> = _category.asStateFlow()

    /** 当前数据源可见的排行榜分类（Hanime1 = 里番/泡面番；其它源 = TV番组/剧场番组）。 */
    val visibleCategories: StateFlow<List<RankingCategory>> = SourceHolder.sourceModeFlow
        .map { visibleCategoriesFor(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            visibleCategoriesFor(SourceHolder.currentSourceMode),
        )

    /** 全量榜单（原始，未过滤），按分类名映射（如 TV番组 / 剧场番组）。 */
    private val _ranking = MutableStateFlow<Map<String, List<Anime>>>(emptyMap())

    /** 榜单（已按 NSFW 屏蔽 / 隐藏看过与抛弃 过滤）。 */
    val ranking: StateFlow<Map<String, List<Anime>>> = combine(
        _ranking,
        contentFilter.nsfwBlock,
        contentFilter.hiddenDetailUrls,
    ) { map, block, hidden ->
        map.mapValues { (_, list) -> list.filterContent(block, hidden) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** 当前数据源（StateFlow），供页面在切源后触发按需刷新。 */
    val currentSourceId: StateFlow<SourceMode> = SourceHolder.sourceModeFlow

    /** 番剧信息管理配置版本号；变更时即使数据源没变也要重新拉取榜单。 */
    val infoRevision: StateFlow<Int> = AnimeInfoPrefs.revision

    /** 下拉刷新进行中（不覆盖已有数据，仅驱动 RefreshIndicator）。 */
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /** 上一次已加载数据的源 / 番剧信息配置版本；用于按需刷新、避免重复加载。 */
    private var loadedMode: SourceMode? = null
    private var loadedInfoRevision: Int = AnimeInfoPrefs.revision.value

    init {
        loadedMode = SourceHolder.currentSourceMode
        loadedInfoRevision = AnimeInfoPrefs.revision.value
        load()
    }

    /** 仅当播放资源或番剧信息管理配置与上次加载的不同时才重新拉取。 */
    fun loadIfSourceChanged() {
        val current = SourceHolder.currentSourceMode
        val revision = AnimeInfoPrefs.revision.value
        if (loadedMode == current && loadedInfoRevision == revision) return
        loadedMode = current
        loadedInfoRevision = revision
        load()
    }

    fun setCategory(c: RankingCategory) { _category.value = c }

    fun load() {
        viewModelScope.launch { fetchRanking() }
    }

    /** 下拉刷新：保留当前数据，仅显示刷新指示器，完成后收起。 */
    fun refresh() {
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        viewModelScope.launch {
            fetchRanking()
            _isRefreshing.value = false
        }
    }

    private suspend fun fetchRanking() {
        runCatching { animeRepository.getRanking(20) }
            .onSuccess { _ranking.value = it }
            .onFailure { _ranking.value = emptyMap() }
    }

    companion object {
        /** 按分类名取对应榜单，默认取前 12 条。 */
        fun itemsFor(cat: RankingCategory, all: Map<String, List<Anime>>, limit: Int = 12): List<Anime> {
            return all[cat.label].orEmpty().take(limit)
        }
    }
}

/**
 * 排行榜分类 tab。
 *
 * - 常规源（次元城等）：TV番组 / 剧场番组；
 * - Hanime1 源：里番 / 泡面番（由 [visibleCategoriesFor] 按当前数据源切换，
 *   对应 [com.tuanyingshi.data.remote.parse.Hanime1Source.getRanking] 返回的 map key）。
 */
enum class RankingCategory(val label: String) {
    TV("TV番组"),
    MOVIE("剧场番组"),
    LIANFAN("里番"),
    PAOMIAN("泡面番"),
}

/** 当前数据源在排行榜页展示的分类选项。 */
fun visibleCategoriesFor(mode: SourceMode): List<RankingCategory> = when (mode) {
    SourceMode.Hanime1 -> listOf(RankingCategory.LIANFAN, RankingCategory.PAOMIAN)
    else -> listOf(RankingCategory.TV, RankingCategory.MOVIE)
}
