package com.tuanyingshi.data.remote.api

import com.tuanyingshi.data.remote.FilterPage
import com.tuanyingshi.data.remote.dto.AnimeBean
import com.tuanyingshi.data.remote.dto.AnimeDetailBean
import com.tuanyingshi.data.remote.dto.HomeBean
import com.tuanyingshi.data.remote.dto.VideoBean
import com.tuanyingshi.data.remote.parse.AnimeInfoRouter
import com.tuanyingshi.data.remote.parse.AnimeSource
import com.tuanyingshi.data.remote.parse.DandanplaySource
import com.tuanyingshi.data.remote.parse.RuleAggregateAnimeSource
import com.tuanyingshi.data.remote.parse.RuleBasedAnimeSource
import com.tuanyingshi.util.AnimeInfoMode
import com.tuanyingshi.util.AnimeInfoPrefs
import com.tuanyingshi.util.AnimeInfoSection
import com.tuanyingshi.util.AppLog
import com.tuanyingshi.util.AppLogCategory
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.SearchChunk
import com.tuanyingshi.util.SearchResultCache
import com.tuanyingshi.util.SearchStreamState
import com.tuanyingshi.util.SourceHolder
import com.tuanyingshi.util.SourceMode
import com.tuanyingshi.util.appendDistinct
import com.tuanyingshi.util.log
import com.tuanyingshi.util.source_rule.RuleExecutor
import com.tuanyingshi.util.source_rule.SourceRuleRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AnimeApiImpl @Inject constructor() : AnimeApi {
    override suspend fun getHomeAllData(): List<HomeBean> {
        AppLog.i(AppLogCategory.RESOURCE, "AnimeApi", "加载首页数据 source=${SourceHolder.currentSourceId}")
        return AnimeInfoRouter.home()
    }

    override suspend fun getAnimeDetail(detailUrl: String, mode: SourceMode, sourceId: String): AnimeDetailBean =
        AnimeInfoRouter.detail(detailUrl, mode, sourceId)

    override suspend fun getVideoData(episodeUrl: String, mode: SourceMode): VideoBean {
        // 弹弹play 选集（dandanplay://...）由弹弹play 源按「番名 + 集名」借播放资源解析直链
        if (episodeUrl.startsWith(DandanplaySource.SCHEME)) {
            return DandanplaySource.getVideoData(episodeUrl)
        }
        val animeSource = SourceHolder.getSource(mode)
        AppLog.i(AppLogCategory.RESOURCE, "AnimeApi", "解析播放直链 source=${SourceHolder.currentSourceId} episode=${episodeUrl.take(120)}")
        return animeSource.getVideoData(episodeUrl)
    }

    override suspend fun getVideoDataByRule(ruleId: String, episodeUrl: String): VideoBean {
        // 后端模式下无规则源切换，原样返回 episode 地址（由播放器直接播放后端给的流）。
        if (BackendPrefs.isBackendMode()) return VideoBean(videoUrl = episodeUrl, headers = emptyMap())
        if (episodeUrl.startsWith(DandanplaySource.SCHEME)) {
            return DandanplaySource.getVideoData(episodeUrl)
        }
        val rule = SourceRuleRepository.getById(ruleId) ?: return VideoBean(videoUrl = "", headers = emptyMap())
        return RuleBasedAnimeSource(rule).getVideoData(episodeUrl)
    }

    override suspend fun getSearchData(query: String, page: Int, mode: SourceMode): List<AnimeBean> {
        val sourceId = SourceHolder.currentSourceId
        // 搜索结果 TTL 缓存：命中直接复用，避免重复 WebView/OkHttp 抓取（空结果不缓存，见 SearchResultCache）
        SearchResultCache.get(query, sourceId, page)?.let { return it }
        AppLog.i(AppLogCategory.RESOURCE, "AnimeApi", "搜索资源 query=$query page=$page source=$sourceId")
        val result = AnimeInfoRouter.search(query, page, mode)
        AppLog.i(AppLogCategory.RESOURCE, "AnimeApi", "搜索完成 query=$query 结果=${result.size} 条")
        SearchResultCache.put(query, sourceId, page, result)
        return result
    }

    override fun getSearchStream(query: String, mode: SourceMode): Flow<SearchStreamState> {
        val sourceId = SourceHolder.currentSourceId
        // 命中缓存：直接整页返回，不走流式（重复搜索同一词零网络）
        SearchResultCache.get(query, sourceId, 1)?.let { cached ->
            return flowOf(SearchStreamState(items = cached.appendDistinct(), pending = emptyList()))
        }
        val backend = BackendPrefs.isBackendMode()
        val infoMode = AnimeInfoPrefs.modeOf(AnimeInfoSection.SEARCH)
        val includeDandan = !backend && infoMode != AnimeInfoMode.PLAYER_RESOURCE

        val source = SourceHolder.getSource(mode)
        val displayName = if (backend) {
            "团影视后端"
        } else {
            SourceHolder.getResourceSource(sourceId)?.name ?: mode.name
        }
        val playerChunks: Flow<SearchChunk> = if (source is RuleAggregateAnimeSource) {
            source.searchChunks(query)
        } else {
            singleSourceChunkFlow(source, query, displayName)
        }
        val dandanChunks: Flow<SearchChunk> = if (includeDandan) dandanplayChunkFlow(query) else emptyFlow()

        // 搜索下弹弹play 只能扩充：播放资源结果先到、先占去重位，弹弹play 仅补缺失项
        val chunkFlow: Flow<SearchChunk> = if (!includeDandan) {
            playerChunks
        } else {
            concatChunks(playerChunks, dandanChunks)
        }

        val expectedNames: List<String> = buildList {
            if (source is RuleAggregateAnimeSource) {
                addAll(
                    SourceRuleRepository.getVisible()
                        .filter { RuleExecutor.supportsCurrentPlayer(it) }
                        .map { it.name.ifBlank { it.search.baseUrl } }
                )
            } else {
                add(displayName)
            }
            if (includeDandan) add("弹弹play")
        }
        return chunkFlow
            .scan(
                expectedNames.associateWith { emptyList<AnimeBean>() } to emptySet<String>()
            ) { (map, done), chunk ->
                val newMap = map + (chunk.name to chunk.items)
                val newDone = if (chunk.done) done + chunk.name else done
                newMap to newDone
            }
            .map { (map, done) ->
                SearchStreamState(
                    items = map.values.flatten().appendDistinct(),
                    pending = map.keys.filter { it !in done },
                )
            }
            .onEach { state ->
                // 全部源到齐且非空时写入缓存（流式最后一条即全集），空结果不缓存
                if (state.pending.isEmpty() && state.items.isNotEmpty()) {
                    SearchResultCache.put(query, sourceId, 1, state.items)
                }
            }
    }

    /** 顺序拼接两条 chunk 流（先发完第一条再发第二条）。 */
    private fun concatChunks(first: Flow<SearchChunk>, second: Flow<SearchChunk>): Flow<SearchChunk> = flow {
        emitAll(first)
        emitAll(second)
    }

    /** 弹弹play 搜索 chunk：先发 pending 再发结果，与播放资源流式展示一致。 */
    private fun dandanplayChunkFlow(query: String): Flow<SearchChunk> = flow {
        emit(SearchChunk("弹弹play", emptyList(), done = false))
        val items = runCatching { DandanplaySource.getSearchData(query, 1) }
            .onFailure { AppLog.e(AppLogCategory.RESOURCE, "AnimeApi", "弹弹play 搜索失败 query=$query", it) }
            .getOrDefault(emptyList())
            // 清空 sourceId：bangumi/{id} 不是播放资源规则 id，避免详情页误识别为数据源
            .map { it.copy(sourceId = "") }
        emit(SearchChunk("弹弹play", items, done = true))
    }

    /** 单数据源（内置/单条 CSS 规则源）的 chunk 流：先发 pending，抓取完成后发 done。 */
    private fun singleSourceChunkFlow(
        source: AnimeSource,
        query: String,
        name: String,
    ): Flow<SearchChunk> = flow {
        emit(SearchChunk(name, emptyList(), done = false))
        val items = runCatching { source.getSearchData(query, 1) }
            .onFailure { AppLog.e(AppLogCategory.RESOURCE, "AnimeApi", "搜索源 $name 加载失败 query=$query", it) }
            .getOrDefault(emptyList())
        emit(SearchChunk(name, items, done = true))
    }

    override suspend fun getFilterData(
        zoneId: Int,
        tag: String?,
        year: String?,
        orderBy: String?,
        region: String?,
        type: String?,
        status: String?,
        page: Int,
        mode: SourceMode,
    ): FilterPage<AnimeBean> = AnimeInfoRouter.filter(
        zoneId, tag, year, orderBy, region, type, status, page, mode,
    )

    override suspend fun getWeekDate(): Map<Int, List<AnimeBean>> = AnimeInfoRouter.week()

    override suspend fun getRanking(): Map<String, List<AnimeBean>> = AnimeInfoRouter.ranking()
}
