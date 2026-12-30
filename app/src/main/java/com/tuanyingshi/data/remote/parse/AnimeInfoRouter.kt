package com.tuanyingshi.data.remote.parse

import com.tuanyingshi.data.remote.FilterPage
import com.tuanyingshi.data.remote.dandanplay.DandanplayApi
import com.tuanyingshi.data.remote.dto.AnimeBean
import com.tuanyingshi.data.remote.dto.AnimeDetailBean
import com.tuanyingshi.data.remote.dto.EpisodeBean
import com.tuanyingshi.data.remote.dto.HomeBean
import com.tuanyingshi.util.AnimeInfoMode
import com.tuanyingshi.util.AnimeInfoPrefs
import com.tuanyingshi.util.AnimeInfoSection
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.SourceHolder
import com.tuanyingshi.util.SourceMode
import com.tuanyingshi.util.appendDistinct
import com.tuanyingshi.util.log
import com.tuanyingshi.util.source_rule.RuleExecutor
import com.tuanyingshi.util.source_rule.SourceRuleRepository

/**
 * 番剧信息分发中枢（「番剧信息管理」的运行时实现）。
 *
 * 播放资源（[SourceHolder.currentSource]）负责视频播放；本类按模块读取 [AnimeInfoPrefs]，
 * 并按各模块允许的弹弹play 角色分发（见 [AnimeInfoSection.allowedModes]）：
 * - 首页 / 排行榜 / 排期表：弹弹play **只能做主数据**，成功时独占该模块，不与播放资源混合，仅失败/为空时回退播放资源；
 * - 番剧详情：弹弹play **只能扩充**，只给播放资源的集数补标题名称，不新增独立线路、不替换元数据；
 * - 搜索 / 分类浏览：弹弹play **只能扩充**，播放资源为主，仅补充归一化标题不重复的条目。
 *
 * 后端模式下全部数据仍由后端提供，弹弹play 不参与。
 */
object AnimeInfoRouter {
    private const val TAG = "AnimeInfoRouter"

    /** 弹弹play 番剧信息在详情/搜索结果中的来源标记；它不是播放资源，不得作为「数据源」传给详情页 / 播放页。 */
    const val DANDANPLAY_SOURCE_ID = "dandanplay"

    private val EPISODE_NUMBER_PATTERNS = listOf(
        Regex("第\\s*(\\d{1,4})\\s*[话集]"),
        Regex("(?i)EP\\s*(\\d{1,4})"),
        Regex("[\\-\\s]\\s*(\\d{1,4})\\s*[话集]"),
        Regex("(\\d{1,4})\\s*[话集]"),
    )
    private val EPISODE_LABEL_PREFIX =
        Regex("(?i)^(第\\s*\\d{1,4}\\s*[话集回篇]+|EP\\s*\\d{1,4}|\\d{1,4}\\s*[话集]|[\\-\\s]\\s*\\d{1,4}\\s*[话集]|\\d{1,4})[\\s:：.·\\-]*")
    private val TITLE_PUNCT = Regex("[\\s:：.·\\-_~～!！?？,，、()（）\\[\\]【】]")

    private fun modeOf(section: AnimeInfoSection): AnimeInfoMode =
        if (BackendPrefs.isBackendMode()) AnimeInfoMode.PLAYER_RESOURCE
        else AnimeInfoPrefs.modeOf(section)

    private fun playerSource(): AnimeSource = SourceHolder.currentSource

    /** 仅主数据：弹弹play 主数据模式下独占该模块；为空或失败才回退播放资源，绝不合并两侧。 */
    private suspend fun <T> resolvePrimaryOnly(
        section: AnimeInfoSection,
        player: suspend () -> T,
        dandan: suspend () -> T?,
    ): T? {
        val p = runCatching { player() }
            .onFailure { it.log(TAG, "播放资源加载 ${section.label} 失败") }
            .getOrNull()
        if (modeOf(section) != AnimeInfoMode.DANDANPLAY_PRIMARY) return p
        val d = runCatching { dandan() }
            .onFailure { it.log(TAG, "弹弹play 加载 ${section.label} 失败") }
            .getOrNull()
        return d ?: p
    }

    /** 仅扩充：播放资源为主，弹弹play 只补充缺失内容；播放资源异常时弹弹play 兜底。 */
    private suspend fun <T> resolveExpand(
        section: AnimeInfoSection,
        player: suspend () -> T,
        dandan: suspend () -> T,
        merge: (T, T) -> T,
    ): T? {
        val p = runCatching { player() }
            .onFailure { it.log(TAG, "播放资源加载 ${section.label} 失败") }
            .getOrNull()
        if (modeOf(section) != AnimeInfoMode.DANDANPLAY_EXPAND) return p
        val d = runCatching { dandan() }
            .onFailure { it.log(TAG, "弹弹play 加载 ${section.label} 失败") }
            .getOrNull() ?: return p
        if (p == null) return d
        return merge(p, d)
    }

    // ───────────────────────── 首页（仅主数据） ─────────────────────────

    suspend fun home(): List<HomeBean> =
        resolvePrimaryOnly(
            section = AnimeInfoSection.HOME,
            player = { playerSource().getHomeData() },
            dandan = { DandanplaySource.getHomeData().takeIf { it.isNotEmpty() } },
        ).orEmpty()

    // ───────────────────────── 排行榜（仅主数据） ─────────────────────────

    suspend fun ranking(): Map<String, List<AnimeBean>> =
        resolvePrimaryOnly(
            section = AnimeInfoSection.RANKING,
            player = { playerSource().getRanking() },
            dandan = { DandanplaySource.getRanking().takeIf { it.isNotEmpty() } },
        ).orEmpty()

    // ───────────────────────── 排期表（仅主数据） ─────────────────────────

    suspend fun week(): Map<Int, List<AnimeBean>> =
        resolvePrimaryOnly(
            section = AnimeInfoSection.SCHEDULE,
            player = { playerSource().getWeekData() },
            dandan = { DandanplaySource.getWeekData().takeIf { it.isNotEmpty() } },
        ).orEmpty()

    // ───────────────────────── 搜索（仅扩充、去重） ─────────────────────────

    suspend fun search(query: String, page: Int, mode: SourceMode): List<AnimeBean> =
        resolveExpand(
            section = AnimeInfoSection.SEARCH,
            player = { SourceHolder.getSource(mode).getSearchData(query, page) },
            // 弹弹play 的 bangumi/{id} 不是 CSS 规则 id：清空 sourceId，避免详情页误当规则直达。
            dandan = { DandanplaySource.getSearchData(query, page).map { it.copy(sourceId = "") } },
            merge = { a, b -> a.appendDistinct(b) },
        ).orEmpty()

    // ───────────────────────── 分类浏览（仅扩充、不与播放资源重复） ─────────────────────────

    suspend fun filter(
        zoneId: Int,
        tag: String?,
        year: String?,
        orderBy: String?,
        region: String?,
        type: String?,
        status: String?,
        page: Int,
        mode: SourceMode,
    ): FilterPage<AnimeBean> =
        resolveExpand(
            section = AnimeInfoSection.FILTER,
            player = {
                SourceHolder.getSource(mode).getFilterData(
                    zoneId, tag, year, orderBy, region, type, status, page,
                )
            },
            dandan = {
                DandanplaySource.getFilterData(
                    zoneId, tag, year, orderBy, region, type, status, page,
                )
            },
            merge = { a, b ->
                FilterPage(
                    items = a.items.appendDistinct(b.items),
                    hasMore = a.hasMore || b.hasMore,
                )
            },
        ) ?: FilterPage(emptyList())

    // ───────────────────────── 番剧详情（仅扩充集数标题） ─────────────────────────

    /**
     * 详情始终以播放资源为基础：弹弹play 只给已有播放集数补上标题名称，
     * 不新增独立「线路」、不追加选集、不覆盖播放资源的元数据。
     */
    suspend fun detail(detailUrl: String, mode: SourceMode, sourceId: String): AnimeDetailBean =
        stripDandanSource(resolveDetail(detailUrl, mode, sourceId))

    /**
     * 弹弹play 只是番剧信息来源，不是播放资源：清掉它的 sourceId / sourceName，
     * 让详情页 / 播放页 / 历史记录统一回退到当前播放资源，杜绝「数据源：弹弹play」。
     */
    private fun stripDandanSource(d: AnimeDetailBean): AnimeDetailBean =
        if (d.sourceId == DANDANPLAY_SOURCE_ID || d.sourceName == "弹弹play") {
            d.copy(sourceId = "", sourceName = "", iconUrl = "")
        } else {
            d
        }

    private suspend fun resolveDetail(detailUrl: String, mode: SourceMode, sourceId: String): AnimeDetailBean {
        val infoMode = modeOf(AnimeInfoSection.DETAIL)
        val directPlayer = runCatching { playerDetail(detailUrl, mode, sourceId) }.getOrNull()
        val player = if (directPlayer != null && directPlayer.title.isNotBlank()) {
            directPlayer
        } else if (infoMode == AnimeInfoMode.DANDANPLAY_EXPAND) {
            // 点击的是弹弹play 搜索结果（bangumi/{id}）时，播放资源无法直接解析该 URL，
            // 用标题反查播放资源的详情作为基础；弹弹play 仍只用于补集数标题。
            runCatching { playerDetailByTitle(detailUrl, mode, sourceId) }.getOrNull()
        } else {
            directPlayer
        }
        if (player == null || player.title.isBlank()) return emptyDetail()
        if (infoMode != AnimeInfoMode.DANDANPLAY_EXPAND) return player
        val dandan = runCatching { dandanDetail(detailUrl, player.title) }.getOrNull()
            ?: return player
        return enrichEpisodeTitles(player, dandan)
    }

    /** 按既有规则解析播放资源详情（聚合搜索携带 sourceId 时直达对应规则）。 */
    private suspend fun playerDetail(
        detailUrl: String,
        mode: SourceMode,
        sourceId: String,
    ): AnimeDetailBean {
        if (BackendPrefs.isBackendMode()) return BackendAnimeSource.getAnimeDetail(detailUrl)
        if (sourceId.isNotBlank()) {
            val rule = SourceRuleRepository.getById(sourceId)
            if (rule != null) {
                val detail = RuleBasedAnimeSource(rule).getAnimeDetail(detailUrl)
                if (detail.title.isNotBlank()) return detail
            }
        }
        return SourceHolder.getSource(mode).getAnimeDetail(detailUrl)
    }

    /** 由标题反查播放资源详情（仅在 detailUrl 来自弹弹play、播放资源无法直接解析时使用）。 */
    private suspend fun playerDetailByTitle(
        detailUrl: String,
        mode: SourceMode,
        sourceId: String,
    ): AnimeDetailBean? {
        val title = if (DandanplaySource.isBangumiUrl(detailUrl)) {
            val id = detailUrl.substringAfterLast("/")
            runCatching { DandanplayApi.getBangumi(id) }.getOrNull()?.animeTitle
        } else {
            null
        }
        val query = title?.takeIf { it.isNotBlank() }
            ?: detailUrl.substringAfterLast("/").takeIf { it.isNotBlank() }
            ?: return null
        val hits = runCatching { playerSource().getSearchData(query, 1) }.getOrDefault(emptyList())
        for (hit in hits.take(3)) {
            val d = runCatching {
                playerDetail(hit.url, mode, hit.sourceId.ifBlank { sourceId })
            }.getOrNull()
            if (d != null && d.title.isNotBlank()) return d
        }
        return null
    }

    /** 解析弹弹play 详情：优先用弹弹play 自己的 bangumi 地址，否则按标题反查。 */
    private suspend fun dandanDetail(detailUrl: String, title: String?): AnimeDetailBean? {
        if (DandanplaySource.isBangumiUrl(detailUrl) && !detailUrl.startsWith(DandanplaySource.SCHEME)) {
            val d = runCatching { DandanplaySource.getAnimeDetail(detailUrl) }.getOrNull()
            if (d != null && d.title.isNotBlank()) return d
        }
        return title?.let { runCatching { DandanplaySource.detailByTitle(it) }.getOrNull() }
    }

    /**
     * 给播放资源的每一条线路、每一集补上弹弹play 的集数标题名称：
     * - 按集数序号优先匹配，无序号时按标题相似度匹配；
     * - 仅当播放集原本没有具体标题、且弹弹play 对应集确实带有标题文字时才替换；
     * - 匹配不到或弹弹play 没有标题的集保持原样（不添加、不新增线路、不改动元数据）。
     */
    private fun enrichEpisodeTitles(player: AnimeDetailBean, dandan: AnimeDetailBean): AnimeDetailBean {
        val dandanEps = dandan.episodes.filter { hasDescriptiveTitle(it.name) }
        if (dandanEps.isEmpty()) return player
        val byNumber = HashMap<Int, String>()
        for (ep in dandanEps) {
            extractEpisodeNumber(ep.name)?.let { byNumber.putIfAbsent(it, ep.name) }
        }

        fun enrich(ep: EpisodeBean): EpisodeBean {
            if (ep.name.isBlank() || hasDescriptiveTitle(ep.name)) return ep
            val candidate = extractEpisodeNumber(ep.name)?.let { byNumber[it] }
                ?: dandanEps.firstOrNull { RuleExecutor.matchRate(ep.name, it.name) >= 80 }?.name
                ?: return ep
            return ep.copy(name = candidate)
        }

        return player.copy(
            episodes = player.episodes.map(::enrich),
            channels = player.channels.mapValues { (_, eps) -> eps.map(::enrich) },
        )
    }

    /** 从集名中提取集数数字（第N话 / EP N / N 话 / 话N 等），提取不到返回 null。 */
    private fun extractEpisodeNumber(title: String): Int? {
        if (title.isBlank()) return null
        for (p in EPISODE_NUMBER_PATTERNS) {
            p.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    /** 集名是否包含集数编号之外的具体标题文字（"第1话" / "EP01" 为 false，"第1话 启程" 为 true）。 */
    private fun hasDescriptiveTitle(name: String): Boolean {
        val rest = name.trim().replaceFirst(EPISODE_LABEL_PREFIX, "").replace(TITLE_PUNCT, "")
        return rest.isNotBlank()
    }

    private fun emptyDetail() = AnimeDetailBean(
        title = "", imgUrl = "", desc = "", relatedAnimes = emptyList(),
    )
}
