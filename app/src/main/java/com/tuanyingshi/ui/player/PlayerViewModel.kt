package com.tuanyingshi.ui.player

import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tuanyingshi.videoplayer.kernel.PlaybackError
import com.tuanyingshi.data.repository.ContentFilterRepository
import com.tuanyingshi.data.repository.DownloadRepository
import com.tuanyingshi.data.repository.FavoriteRepository
import com.tuanyingshi.data.repository.HistoryRepository
import com.tuanyingshi.domain.model.Anime
import com.tuanyingshi.domain.model.Comment
import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.domain.model.SourceCandidate
import com.tuanyingshi.domain.model.SourceQueryState
import com.tuanyingshi.domain.model.Video
import com.tuanyingshi.domain.model.WebVideo
import com.tuanyingshi.domain.repository.AnimeRepository
import com.tuanyingshi.ui.download.DownloadManager
import com.tuanyingshi.ui.download.DownloadState
import com.tuanyingshi.util.Resource
import com.tuanyingshi.util.Result
import com.tuanyingshi.util.SourceHolder
import com.tuanyingshi.util.SourceMode
import com.tuanyingshi.util.VideoUrlChecker
import com.tuanyingshi.util.NetworkMonitor
import com.tuanyingshi.util.PlaybackPrefs
import com.tuanyingshi.util.log
import com.tuanyingshi.util.AppLog
import com.tuanyingshi.util.AppLogCategory
import com.tuanyingshi.util.DebugLogCollector
import com.tuanyingshi.util.DebugLogLevel
import com.tuanyingshi.util.RuleLookupPrefs
import com.tuanyingshi.util.source_rule.SourceCandidateProvider
import com.tuanyingshi.util.source_rule.SourceRuleRepository
import com.tuanyingshi.data.remote.parse.DandanplaySource
import com.tuanyingshi.data.remote.parse.DandanplaySource.DanmakuResult
import com.tuanyingshi.data.remote.parse.DandanplaySource.DanmakuSearchEntry
import com.tuanyingshi.data.remote.api.cycani.CycaniAuthManager
import com.tuanyingshi.data.remote.api.cycani.CycaniSessionExpiredException
import com.tuanyingshi.data.remote.parse.BackendAnimeSource
import com.tuanyingshi.data.remote.backend.BackendClient
import com.tuanyingshi.data.remote.backend.CommentVO
import com.tuanyingshi.data.remote.backend.CommentRequestDTO
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.dandanplay.DanmakuPrefs
import com.tuanyingshi.data.remote.backend.DanmakuRequestDTO
import com.tuanyingshi.data.remote.dandanplay.DanmakuItem
import com.tuanyingshi.data.remote.dandanplay.DandanplayCommentRepository
import com.tuanyingshi.data.remote.dandanplay.toDomainComment
import com.tuanyingshi.util.filterContent
import com.tuanyingshi.util.onError
import com.tuanyingshi.util.onSuccess
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/** 当前集自动匹配到的弹幕番剧/集信息（播放页展示 + 手动切换用）。 */
data class DanmakuMatchInfo(
    val animeTitle: String,
    val episodeTitle: String,
    val bangumiId: String,
    val episodeId: Long,
)

/**
 * 播放器 ViewModel（对标 LaQoo VideoPlayerViewModel）：
 * 从 SavedStateHandle 取 detailUrl + episodeUrl，加载详情 → 定位当前集 →
 * getVideoData() 解析真实视频流（WebView 拦截 / POST 解密）→ 组装完整 Video 上下文。
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val animeRepository: AnimeRepository,
    private val historyRepository: HistoryRepository,
    private val downloadRepository: DownloadRepository,
    private val downloadManager: DownloadManager,
    private val contentFilter: ContentFilterRepository,
    private val favoriteRepository: FavoriteRepository,
) : ViewModel() {

    private val detailUrl: String = savedStateHandle.get<String>("detailUrl").orEmpty()
    private val initialEpisodeUrl: String = savedStateHandle.get<String>("episodeUrl").orEmpty()

    /**
     * 详情页当前生效的源 id（CSS 规则源 / 资源源）：播放页按**同一源**解析详情与选集，
     * 否则会回退到全局播放资源，导致两页数据源与选集不一致。
     */
    private val sourceId: String = savedStateHandle.get<String>("sourceId").orEmpty()

    /**
     * 详情页所选源自己的详情地址（规则站 URL）。仅当 [sourceId] 是 CSS 规则时才生效；
     * 用它重新取详情才能拿到与详情页一致的选集，避免被 AnimeApiImpl 静默回退聚合源。
     */
    private var sourceDetailUrl: String = savedStateHandle.get<String>("sourceDetailUrl").orEmpty()

    /**
     * 详情页传入的 CSS 规则源（若确实是规则源）：首集解析直接 pin 到该规则，
     * 避免首次播放被聚合源「重新匹配全部源」而取到别的源的视频。
     */
    private var preferredRuleId: String =
        sourceId.takeIf { it.isNotBlank() && SourceRuleRepository.getById(it) != null } ?: ""

    /** 完整播放上下文：null = 加载中 / 失败。 */
    private val _video = MutableStateFlow<Video?>(null)
    val video: StateFlow<Video?> = _video.asStateFlow()

    /**
     * 装载序号计数器：每次提交一个新的播放上下文（选集 / 换源 / 重试 / 本地集）就递增，
     * 写进 [Video.playbackKey] 与 url / headers / 进度一起同源提交。
     *
     * 播放器装载 effect 不能只以 URL 为 key：切集或失败重试时解析出的直链可能完全相同，
     * 此时 URL 不变、effect 不重跑，播放器停在上一状态不再 prepare（「选集后卡死」）。
     * 关键点：序号必须和 Video 在同一个对象里提交——若做成独立 StateFlow，Compose 可能
     * 在不同帧观察到「新序号 + 旧 Video」，用上一集的 url 去 prepare，表现为「转圈后播放错误」。
     */
    private var nextPlaybackKey = 0L

    /** 解析请求序号：每次用户切集 / 重试 / 换源递增，用于把解析日志串成一条时间线。 */
    private var nextLoadRequestId = 0L

    /** 提交一个新的播放上下文：写入递增装载序号，触发播放器重新 prepare。 */
    private fun submitVideo(v: Video) {
        val key = ++nextPlaybackKey
        _video.value = v.copy(playbackKey = key)
        matchLog(
            "SwitchTrace VM submit key=$key ep=${v.episodeName} idx=${v.currentEpisodeIndex} " +
                "ch=${_currentChannelIndex.value} url=${v.url.take(160)} pos=${v.lastPlayPosition} " +
                "headers=${v.headers.size} src=${v.sourceName}",
            DebugLogLevel.INFO,
        )
    }

    /** 播放失败提示：解析失败 / 链接不可播放。null = 无错误。 */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _anime = MutableStateFlow<AnimeDetailLite?>(null)
    val anime: StateFlow<AnimeDetailLite?> = _anime.asStateFlow()

    /** 弹幕数据：弹弹play 源播放某集时由 [DandanplaySource.getDanmaku] 填充，供弹幕引擎消费。 */
    private val _danmakuItems = MutableStateFlow<List<DanmakuItem>>(emptyList())
    val danmakuItems: StateFlow<List<DanmakuItem>> = _danmakuItems.asStateFlow()

    /** 当前集自动匹配到的弹幕番剧/集信息（播放页展示，并支持手动搜索切换）。null = 尚未匹配。 */
    private val _danmakuMatch = MutableStateFlow<DanmakuMatchInfo?>(null)
    val danmakuMatch: StateFlow<DanmakuMatchInfo?> = _danmakuMatch.asStateFlow()

    /** 弹幕手动匹配搜索面板开关。 */
    private val _showDanmakuSearch = MutableStateFlow(false)
    val showDanmakuSearch: StateFlow<Boolean> = _showDanmakuSearch.asStateFlow()

    /** 弹幕手动匹配搜索结果。 */
    private val _danmakuSearchResults = MutableStateFlow<List<DanmakuSearchEntry>>(emptyList())
    val danmakuSearchResults: StateFlow<List<DanmakuSearchEntry>> = _danmakuSearchResults.asStateFlow()

    /** 弹幕手动匹配搜索进行中标记。 */
    private val _danmakuSearching = MutableStateFlow(false)
    val danmakuSearching: StateFlow<Boolean> = _danmakuSearching.asStateFlow()

    private val _episodes = MutableStateFlow<List<Episode>>(emptyList())
    val episodes: StateFlow<List<Episode>> = _episodes.asStateFlow()

    /** 全部线路（key=线路序号），供自动切线路与线路 Tab 使用。 */
    private val _channels = MutableStateFlow<Map<Int, List<Episode>>>(emptyMap())
    val channels: StateFlow<Map<Int, List<Episode>>> = _channels.asStateFlow()

    /** 各线路名称（与 channels 排序后 key 对齐）。 */
    private val _channelNames = MutableStateFlow<List<String>>(emptyList())
    val channelNames: StateFlow<List<String>> = _channelNames.asStateFlow()

    /** 当前选中线路索引（Tab 高亮 + 选集数据源）。 */
    private val _currentChannelIndex = MutableStateFlow(0)
    val currentChannelIndex: StateFlow<Int> = _currentChannelIndex.asStateFlow()

    /**
     * 当前生效的播放资源名称 / 图标（「播放资源·更换」卡片展示用）。
     * 与 [_anime] 里首次加载的静态 sourceName 不同：手动换源 / 自动换源 / 详情页切源带来的
     * 候选源定位都会更新这里，保证播放页展示与详情页选择一致。
     */
    private val _currentSourceName = MutableStateFlow("")
    val currentSourceName: StateFlow<String> = _currentSourceName.asStateFlow()
    private val _currentSourceIcon = MutableStateFlow("")
    val currentSourceIcon: StateFlow<String> = _currentSourceIcon.asStateFlow()

    /** 当前生效源 id（换源 / 候选定位同步更新；资源源回退全局 currentSourceId）。选择面板高亮用。 */
    private val _currentSourceId = MutableStateFlow("")
    val currentSourceId: StateFlow<String> = _currentSourceId.asStateFlow()

    private val _rawRelated = MutableStateFlow<List<Anime>>(emptyList())

    /** 相关动画（已按 NSFW 屏蔽 / 隐藏看过与抛弃 过滤）。 */
    val related: StateFlow<List<Anime>> = combine(
        _rawRelated,
        contentFilter.nsfwBlock,
        contentFilter.hiddenDetailUrls,
    ) { list, block, hidden -> list.filterContent(block, hidden) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _comments = MutableStateFlow<List<Comment>>(emptyList())
    val comments: StateFlow<List<Comment>> = _comments.asStateFlow()

    // ── 弹弹play 短评（作品级，只读）状态 ──
    /** 首屏 / 刷新加载中。 */
    private val _commentsLoading = MutableStateFlow(false)
    val commentsLoading: StateFlow<Boolean> = _commentsLoading.asStateFlow()

    /** 翻页加载中。 */
    private val _commentsLoadingMore = MutableStateFlow(false)
    val commentsLoadingMore: StateFlow<Boolean> = _commentsLoadingMore.asStateFlow()

    /** 空态 / 错误提示文案；有内容时仅在翻页失败时短暂使用。 */
    private val _commentsError = MutableStateFlow<String?>(null)
    val commentsError: StateFlow<String?> = _commentsError.asStateFlow()

    private val _commentsHasMore = MutableStateFlow(false)
    val commentsHasMore: StateFlow<Boolean> = _commentsHasMore.asStateFlow()

    /** true = 当前展示的是弹弹play 只读短评（UI 据此隐藏「发表评论」并标注来源）。 */
    private val _commentsFromDandanplay = MutableStateFlow(false)
    val commentsFromDandanplay: StateFlow<Boolean> = _commentsFromDandanplay.asStateFlow()

    private var commentBangumiId: String = ""
    private var commentNextPage: Int = 0

    /** 该番剧已下载完成的集数（供「已下载」分区离线播放）。 */
    private val _downloaded = MutableStateFlow<List<DownloadedEpisode>>(emptyList())
    val downloaded: StateFlow<List<DownloadedEpisode>> = _downloaded.asStateFlow()

    /** 上一次「本番剧已下载完成集」集合，用于判断是否需要重载（下载进度刷新不触发）。 */
    private var lastDownloadedUrls: Set<String> = emptySet()

    /** 所有可用 CSS 源候选（播放器「换源」选择器用），由 [loadSourceCandidates] 填充。 */
    private val _sourceCandidates = MutableStateFlow<List<SourceCandidate>>(emptyList())
    val sourceCandidates: StateFlow<List<SourceCandidate>> = _sourceCandidates.asStateFlow()

    // ── 查询进度（数据源选择器「详细模式」用） ──
    /** 各源查询状态快照。 */
    private val _queryStates = MutableStateFlow<List<SourceQueryState>>(emptyList())
    val queryStates: StateFlow<List<SourceQueryState>> = _queryStates.asStateFlow()

    /** 已完成查询的源数 / 总源数。 */
    private val _queriedCount = MutableStateFlow(0)
    val queriedCount: StateFlow<Int> = _queriedCount.asStateFlow()

    private val _queryTotal = MutableStateFlow(0)
    val queryTotal: StateFlow<Int> = _queryTotal.asStateFlow()

    /** 用户编辑过的查询请求（主搜索名 / 次要搜索名）；null 表示跟随番剧标题。 */
    private var queryTitle: String? = null
    private var queryAliases: List<String> = emptyList()

    /** 登录失效发生过（用于登录成功返回后自动重试的判定）。 */
    private var cycaniWasExpired = false

    /** 当前生效的主搜索名（编辑查询请求弹窗回显用）。 */
    fun currentSearchTitle(): String = queryTitle ?: _anime.value?.title.orEmpty()

    /**
     * 需要展示「选择数据源 / 线路」面板（播放链接不可播放 / 解析失败 / 播放出错时由 ViewModel 主动请求）。
     * 替代旧版的「静默自动遍历其它线路/源」：把选择权交还用户，用户选中的能播就直接播。
     */
    private val _showSourcePicker = MutableStateFlow(false)
    val showSourcePicker: StateFlow<Boolean> = _showSourcePicker.asStateFlow()

    private var lastPlayPosition: Long = 0L

    /** v1.0.2：播放出错后「记住进度并自动重试」的次数 / 时间窗，避免坏源无限重试。 */
    private var errorRetryCount = 0
    private var lastErrorRetryAtMs = 0L
    private val ERROR_RETRY_MAX = 2
    private val ERROR_RETRY_WINDOW_MS = 60_000L

    /**
     * v1.0.2：刷新 / 出错重试时强制使用的续播位置。
     * recordProgress 是异步写库，重新解析又马上要读续播点，直接带过来可避免读到旧值。
     */
    private var pendingResumePositionMs: Long? = null

    /**
     * 当前集的续播位置（毫秒），进入播放页 / 切集 / 换源时从 episode_table 读取。
     * 交给 VideoPlayer 的 videoPosition 作为初始 seek 目标，实现「记忆播放」。
     */
    private val _resumePosition = MutableStateFlow(0L)
    val resumePosition: StateFlow<Long> = _resumePosition.asStateFlow()

    /**
     * 自动换线路/源状态：记录本次播放上下文中已尝试过（已失败）的线路与源，
     * 避免自动切换时无限循环重试同一线路/源。每次用户主动发起新的播放（选集/切线路/换源/重试/初始加载）
     * 通过 [loadVideo]/[loadVideoByRule] 的 resetAuto=true 清空。
     */
    private val autoTriedChannels = mutableSetOf<Int>()
    private val autoTriedSources = mutableSetOf<String>()

    /** 自动切换进行中标记：防止切换过程中 ExoPlayer 连续报错导致并发重入。 */
    private var autoSwitching = false

    /**
     * 「找可播放链接」预算：单数据源须在 [SOURCE_FIND_TIMEOUT_MS] 内解析出直链，
     * 否则视为超时 → 走失败处理（自动换源 / 交还用户选择）。
     *
     * 该预算只覆盖「解析」阶段：外部资源（CSS 规则源）依赖 WebView 拦截真实视频流，
     * 单次拦截超时 35s，嵌套模式/继续解析最多可串联两段（70s），再加播放页预热/WAF 过盾
     * 与 webViewLock 串行等待，故放宽到 90s 作为硬上限，避免把调试页我能拿到的直链
     * 在播放页提前掐断。链接是否可播不再由阻塞式预检判定，而是交给 ExoPlayer 自身
     * （LoadErrorPolicy 重试 + onPlaybackError 自动换源）兜底；预检仅退化为后台轻量软校验、
     * 只记日志，不参与播放决策。每次切集/换源都会重新计时。
     */
    private val SOURCE_FIND_TIMEOUT_MS = 90_000L

    /**
     * 自动换源时「查候选源」的上限：避免 [SourceCandidateProvider.buildFor] 全源扫完把播放器
     * 卡在「正在自动切换数据源…」几十秒。配合 [SourceCandidateProvider.buildFor] 的
     * [com.tuanyingshi.util.source_rule.SourceCandidateProvider.buildFor] 提前结束，一般远早于此即返回。
     */
    private val PER_SOURCE_FIND_TIMEOUT_MS = 8_000L

    /** 是否正处于「寻找可播放链接」阶段（加载区据此显示倒计时，而非干等）。 */
    private val _sourceFinding = MutableStateFlow(false)
    val sourceFinding: StateFlow<Boolean> = _sourceFinding.asStateFlow()

    /** 找源倒计时剩余毫秒（每 100ms 更新一次，归零即超时切源）。 */
    private val _sourceFindRemainingMs = MutableStateFlow(0)
    val sourceFindRemainingMs: StateFlow<Int> = _sourceFindRemainingMs.asStateFlow()

    /**
     * 找源倒计时只由「最新一次解析请求」驱动：
     * 切集 / 换源 / 自动换源可能并发触发多个解析，若各自起一个 ticker 并直接写 StateFlow，
     * 旧请求会把剩余秒数反复拉回 90s（表现为数字来回跳动）。
     */
    private var sourceFindTicker: Job? = null
    private var activeSourceFindRequestId = -1L

    /** 启动倒计时并接管旧 ticker；使用单调时钟，系统时间被校正也不会回跳。 */
    private fun beginSourceFindCountdown(requestId: Long) {
        sourceFindTicker?.cancel()
        activeSourceFindRequestId = requestId
        _sourceFinding.value = true
        _sourceFindRemainingMs.value = SOURCE_FIND_TIMEOUT_MS.toInt()
        val start = SystemClock.elapsedRealtime()
        sourceFindTicker = viewModelScope.launch {
            while (isActive) {
                val left = (SOURCE_FIND_TIMEOUT_MS - (SystemClock.elapsedRealtime() - start))
                    .coerceAtLeast(0L)
                _sourceFindRemainingMs.value = left.toInt()
                if (left <= 0L) break
                delay(100)
            }
        }
    }

    /** 仅当前活跃请求能收尾倒计时，避免过期请求把新请求的倒计时清掉。 */
    private fun endSourceFindCountdown(requestId: Long) {
        if (activeSourceFindRequestId == requestId) clearSourceFindCountdown()
    }

    /** 直接结束倒计时（命中缓存等无需解析的场景）。 */
    private fun clearSourceFindCountdown() {
        sourceFindTicker?.cancel()
        sourceFindTicker = null
        activeSourceFindRequestId = -1L
        _sourceFinding.value = false
        _sourceFindRemainingMs.value = 0
    }

    /** 是否正在「自动切换数据源」（自动换源循环进行中），供加载区提示文案区分。 */
    private val _autoSwitchingSource = MutableStateFlow(false)
    val autoSwitchingSource: StateFlow<Boolean> = _autoSwitchingSource.asStateFlow()

    /** 次元城登录失效的统一提示文案。 */
    private val CYCANI_EXPIRED_MESSAGE = "次元城登录已失效，请重新登录后再播放"

    /**
     * 后台预匹配缓存：key=episodeUrl，value=已解析出的真实视频流。
     * 用户选中某集并匹配成功后，其余集数在后台并发解析并写入此表；
     * 之后用户切到这些集时直接命中缓存、瞬时播放，无需再次联网匹配。
     */
    private val playUrlCache = ConcurrentHashMap<String, WebVideo>()

    /**
     * 直链缓存 key 必须带源标识：同一集 URL 在不同源下解析出的直链不同，
     * 只用 episodeUrl 会跨源复用旧直链（表现为「换了源却播的还是上一源」）。
     */
    private fun cacheKey(episodeUrl: String, ruleId: String?): String =
        "${ruleId ?: SourceHolder.currentSourceId}|$episodeUrl"

    /**
     * 当前集应 pin 到哪个 CSS 规则。
     *
     * 关键：判断依据是**集地址协议**，不是全局 SourceHolder.currentSource 的类型。
     * 全局是内置 API 播放资源时，详情页换到某条 CSS 规则后，集地址已是规则站 URL，
     * 仍应 pin 到该规则；只有 dandanplay:// 集才必须交回 DandanplaySource 做标题匹配。
     */
    private fun pinnedRuleFor(episodeUrl: String): String? {
        if (episodeUrl.startsWith("dandanplay://", ignoreCase = true)) return null
        return _video.value?.sourceId?.takeIf { SourceRuleRepository.getById(it) != null }
            ?: preferredRuleId.takeIf { it.isNotBlank() && SourceRuleRepository.getById(it) != null }
    }

    init {
        // 次元城登录失效：无论从哪个请求触发（播放地址 / 选集 / 详情），都在此收口——
        // 给出明确错误文案，由错误页的「重新登录次元城」按钮导航到全屏登录页（不再使用弹窗）。
        // 注意：后台预匹配其它集数也可能触发失效，此时不能打断正在正常播放的视频，
        // 只在「确实没播起来」时才把错误显示出来。
        viewModelScope.launch {
            CycaniAuthManager.sessionExpired.collect { expired ->
                if (expired) {
                    matchLog("检测到次元城登录失效 → 引导重新登录", DebugLogLevel.WARN)
                    cycaniWasExpired = true
                    if (_video.value == null) {
                        _error.value = CYCANI_EXPIRED_MESSAGE
                    }
                } else if (cycaniWasExpired) {
                    // 从登录页登录成功返回（sessionExpired 复位）：自动重试当前集解析
                    cycaniWasExpired = false
                    if (_video.value == null) {
                        _error.value = null
                        matchLog("次元城重新登录成功 → 自动重试当前集", DebugLogLevel.INFO)
                        retry()
                    }
                }
            }
        }

        // 载入已下载集数（离线可看），并监听下载状态：在播放页发起下载后，集数完成 / 删除时
        // 即时刷新本页「已下载」分区，无需用户退出重进（DownloadManager 是单例，全局共享状态流）。
        viewModelScope.launch {
            loadDownloadedEpisodes()
            // 离线进入播放页时详情解析必然失败，_anime 会是 null。用下载记录的番名/封面兜底，
            // 让本地播放也能显示番剧信息，并按「番名 + 集名」匹配弹幕（有网络时）。
            if (_anime.value == null) {
                val first = downloadRepository.getCompletedByDetailUrl(detailUrl).firstOrNull()
                if (first != null && first.animeTitle.isNotBlank()) {
                    _anime.value = AnimeDetailLite(
                        title = first.animeTitle,
                        img = first.animeImg,
                        desc = "", tags = emptyList(),
                        sourceId = "", sourceName = "", iconUrl = "",
                    )
                }
            }
        }
        viewModelScope.launch {
            downloadManager.items.collect { list ->
                // 只对「本番剧 + 终态数量」变化做重载，避免下载进度每帧更新都查库
                val doneUrls = list
                    .filter { it.detailUrl == detailUrl && it.status == DownloadState.DONE }
                    .map { it.episodeUrl }
                    .toSet()
                if (doneUrls != lastDownloadedUrls) {
                    lastDownloadedUrls = doneUrls
                    loadDownloadedEpisodes()
                }
            }
        }

        // 非 API 源（聚合 CSS）+ 次元城 URL：先用次元城 API 取元数据（标题/封面/简介，快），
        // 让播放页信息面板「先进页面」显示真实内容，视频与选集（CSS 线路）后台异步加载。
        val isCycaniUrl = detailUrl.contains("cycani", ignoreCase = true)
        if (isCycaniUrl && SourceHolder.currentSourceMode == SourceMode.Rule) {
            viewModelScope.launch {
                // 仅当完整详情尚未到达时才用快显元数据占位，避免慢请求先回时覆盖完整数据
                if (_anime.value != null) return@launch
                val metaRes = animeRepository.getAnimeDetail(detailUrl, SourceMode.Cycanime, "")
                if (metaRes is Resource.Success) {
                    val m = metaRes.data
                    if (m != null && m.title.isNotBlank() && _anime.value == null) {
                        _anime.value = AnimeDetailLite(
                            title = m.title,
                            img = m.img,
                            desc = m.desc,
                            tags = m.tags,
                            sourceId = "", sourceName = "", iconUrl = "",
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            val offline = !NetworkMonitor.isOnline.value
            // 详情页明确选过 CSS 规则源时，必须用该源自己的详情地址重新取选集；
            // 用原 detailUrl（如 bangumi/123）会被 AnimeApiImpl 静默回退到聚合源。
            val detailRequestUrl = sourceDetailUrl
                .takeIf { it.isNotBlank() && SourceRuleRepository.getById(sourceId) != null }
                ?: detailUrl
            val detail = when (val res = animeRepository.getAnimeDetail(detailRequestUrl, SourceHolder.currentSourceMode, sourceId)) {
                is Resource.Success -> res.data
                else -> null
            }
            if (detail == null) {
                // 离线或解析失败：给出明确提示（已下载内容仍可在「已下载」分区离线观看）
                _error.value = if (offline) {
                    "离线模式：无法联网播放，请前往「已下载」观看已下载内容"
                } else {
                    "视频解析失败，请检查网络或代理设置后重试"
                }
                return@launch
            }
            val sortedChannels = detail.channels.toSortedMap()
            _channels.value = sortedChannels
            _channelNames.value = detail.channelNames

            // 初始线路：优先取包含 initialEpisodeUrl 的线路，否则用 channelIndex / 0
            val initialChannel = sortedChannels.entries
                .firstOrNull { (_, eps) -> eps.any { it.url == initialEpisodeUrl } }
                ?.key
                ?: detail.channelIndex.coerceIn(0, (sortedChannels.size - 1).coerceAtLeast(0))
            _currentChannelIndex.value = initialChannel
            val eps = sortedChannels[initialChannel] ?: detail.episodes
            _episodes.value = eps

            val foundIndex = eps.indexOfFirst { it.url == initialEpisodeUrl }.takeIf { it >= 0 }
            // 弹弹play 仅提供番剧信息 / 选集，不是播放数据源：在播放页同样回退到当前播放资源
            val isDandanDetail = detail.sourceId == "dandanplay" || detail.sourceName == "弹弹play"
            val detailSourceId = detail.sourceId.takeUnless { isDandanDetail }.orEmpty()
            val detailSourceName = detail.sourceName.takeUnless { isDandanDetail }.orEmpty()
            val detailIconUrl = detail.iconUrl.takeUnless { isDandanDetail }.orEmpty()
            val playerRs = SourceHolder.getResourceSource(SourceHolder.currentSourceId)
            _anime.value = AnimeDetailLite(
                title = detail.title,
                img = detail.img,
                desc = detail.desc,
                tags = detail.tags,
                sourceId = detailSourceId,
                sourceName = detailSourceName,
                iconUrl = detailIconUrl,
            )
            // 当前数据源展示：优先详情自带（CSS 规则源），回退当前播放资源
            _currentSourceName.value = detailSourceName.ifBlank { playerRs?.name ?: "" }
            _currentSourceIcon.value = detailIconUrl.ifBlank { playerRs?.iconUrl ?: "" }
            _currentSourceId.value = detailSourceId.ifBlank { SourceHolder.currentSourceId }
            _rawRelated.value = detail.relatedAnimes.orEmpty()
            loadComments()

            if (foundIndex != null) {
                loadVideo(eps[foundIndex], foundIndex, initialChannel)
            } else {
                // 初始集地址不属于已加载的源 → 详情页切换过数据源（与详情页选择保持一致）：
                // 从候选源（SourceCandidateProvider 缓存命中，瞬时）定位该集所属的源与线路并直接启用
                locateEpisodeFromCandidates(initialEpisodeUrl)
            }
        }
    }

    /**
     * 播放页与详情页选择保持一致：详情页换源后点播放，导航只带 (detailUrl, episodeUrl)，
     * 播放页按 detailUrl 加载到的仍是原源的详情，找不到该集地址。
     * 此时在候选源列表（详情页查过 → 进程内缓存命中）里找包含该集地址的源/线路，直接切换启用。
     * 找不到（候选源未覆盖）时保持原状，由用户手动换源。
     */
    private fun locateEpisodeFromCandidates(episodeUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val title = _anime.value?.title.orEmpty()
            if (title.isBlank()) {
                withContext(Dispatchers.Main) {
                    if (_video.value == null) {
                        _error.value = "未找到所选资源对应的选集，请在播放页手动更换播放资源"
                    }
                }
                return@launch
            }
            // 用户在详情页已经明确选过源，这里的兜底定位不应再被「API 源自动查找关闭」拦住；
            // autoTrigger=false = 按用户主动换源处理，允许扫描 CSS 候选。
            val current = SourceCandidateProvider.currentCandidate(
                sourceId = _currentSourceId.value,
                sourceName = _currentSourceName.value,
                iconUrl = _currentSourceIcon.value,
                channels = _channels.value,
                channelNames = _channelNames.value,
                detailUrl = sourceDetailUrl,
                animeTitle = title,
            )
            val candidates = runCatching {
                SourceCandidateProvider.buildFor(title = title, current = current, autoTrigger = false)
            }.getOrNull().orEmpty()
            for (c in candidates) {
                for ((line, lineEps) in c.channels) {
                    val idx = lineEps.indexOfFirst { it.url == episodeUrl }
                    if (idx < 0) continue
                    withContext(Dispatchers.Main) {
                        matchLog(
                            "初始集命中候选源 ${c.sourceName} 线路=$line → 与详情页选择保持一致",
                            DebugLogLevel.INFO,
                        )
                        _channels.value = c.channels
                        _channelNames.value = c.channelNames
                        _currentChannelIndex.value = line
                        _episodes.value = lineEps
                        _currentSourceName.value = c.sourceName
                        _currentSourceIcon.value = c.iconUrl
                        _currentSourceId.value = c.sourceId
                        preferredRuleId = c.sourceId
                        if (c.detailUrl.isNotBlank()) sourceDetailUrl = c.detailUrl
                        loadVideo(lineEps[idx], idx, line)
                    }
                    return@launch
                }
            }
            withContext(Dispatchers.Main) {
                matchLog("初始集未在任何候选源中找到，请手动换源", DebugLogLevel.WARN)
                if (_video.value == null) {
                    _error.value = "未找到所选资源对应的选集，请在播放页手动更换播放资源"
                }
            }
        }
    }

    /**
     * 视频匹配日志：同时写入通用调试日志（source=App）与「视频匹配」专用流（source=Match），
     * 供调试页「视频匹配日志」独立展示与导出。
     */
    private fun matchLog(msg: String, level: DebugLogLevel = DebugLogLevel.DEBUG) {
        msg.log("PlayerVM") // 通用流（source=App）
        DebugLogCollector.addMatch(level, "PlayerVM", msg) // 视频匹配专用流
    }

    /**
     * 解析当前集真实视频流并组装 Video 上下文。
     * @param channelIndex 当前线路索引（用于 Tab 高亮与跨线路映射选集）
     *
     * 设计：链接不可播放 / 解析失败时**不再静默自动遍历其它线路**，
     * 而是请求 UI 弹出「选择数据源 / 线路」面板，由用户手动挑选；用户选中的源若能播就直接播。
     */
    private fun loadVideo(
        episode: Episode,
        index: Int,
        channelIndex: Int = _currentChannelIndex.value,
        resetAuto: Boolean = true,
        /** true = 由 onPlaybackError 触发的自动重试；此时不能清零重试计数，否则会无限重试。 */
        fromErrorRetry: Boolean = false,
    ) {
        val requestId = ++nextLoadRequestId
        matchLog(
            "SwitchTrace VM loadStart req=$requestId ep=${episode.name} idx=$index ch=$channelIndex " +
                "resetAuto=$resetAuto fromErrorRetry=$fromErrorRetry pinnedRulePending=${_video.value?.sourceId.orEmpty()}",
            DebugLogLevel.INFO,
        )
        // 只有「新的一次播放」（进页 / 切集 / 切线路 / 用户刷新 / 换源）才重置错误重试计数。
        // 不能在 commitVideo 里重置：错误自动重试本身也会走到 commitVideo，
        // 那样每重试成功解析一次链接就把计数清 0，ERROR_RETRY_MAX 永远拦不住坏源。
        if (!fromErrorRetry) {
            errorRetryCount = 0
            lastErrorRetryAtMs = 0L
        }
        if (resetAuto) {
            autoTriedChannels.clear()
            autoTriedSources.clear()
        }
        // 新的一次播放重置失败类型标记，避免上一次遗留的 noLink 影响本次失败处理
        if (resetAuto && !fromErrorRetry) lastFailureNoLink = false
        retryEpisode = episode
        retryIndex = index
        retryChannel = channelIndex
        viewModelScope.launch {
            val tag = "PlayerVM"
            val resolveStartMs = System.currentTimeMillis()
            // 同源切集/切线路优化（非 API 源）：
            // 若当前视频来自某个具体的 CSS 规则源，则只查该源（getVideoDataByRule），
            // 不再走聚合源对所有 CSS 规则源「重新匹配全部集数」，避免每次切集都并发遍历全部源、卡顿且重复请求。
            // 同源切集优化（非 API 源）：仅解析当前正在播放的这一个 CSS 规则源，不重匹配全部集数。
            // 例外只针对 dandanplay:// 这类「番名+集名」编码地址：必须交回 DandanplaySource 标题匹配。
            // 不能用全局 SourceHolder.currentSource 判断——全局是弹弹play 时，详情页换到 CSS 规则源后
            // 该 pin 的规则仍要 pin，否则切集全部失败/播到别的源。
            val pinnedRuleId = pinnedRuleFor(episode.url)
            if (!fromErrorRetry) {
                val cached = playUrlCache[cacheKey(episode.url, pinnedRuleId)]
                if (cached != null && isValidPlayUrl(cached.url)) {
                    matchLog("SwitchTrace VM loadVideo cacheHit req=$requestId ep=${episode.name}", DebugLogLevel.INFO)
                    clearSourceFindCountdown()
                    val resume = pendingResumePositionMs.also { pendingResumePositionMs = null }
                        ?: fetchResumePosition(episode.url)
                    commitVideo(episode, index, channelIndex, cached, resume, requestId)
                    prefetchRemaining(episode.url)
                    return@launch
                }
            }
            matchLog(
                "SwitchTrace VM resolveStart req=$requestId ep=${episode.name} idx=$index ch=$channelIndex " +
                    "mode=${SourceHolder.currentSourceMode} pinnedRule=$pinnedRuleId " +
                    "episodeUrl=${episode.url.take(120)}",
                DebugLogLevel.INFO,
            )
            _error.value = null

            // ── 找源预算：解析必须在 SOURCE_FIND_TIMEOUT_MS 内完成，超时即走失败处理（自动换源 / 交还用户）。
            //    只覆盖解析阶段，不含预检（预检已移交后台软校验，不阻断播放）。 ──
            beginSourceFindCountdown(requestId)
            val resolved = try {
                withTimeoutOrNull(SOURCE_FIND_TIMEOUT_MS) {
                    val res = if (pinnedRuleId != null) {
                        // 非 API 源：仅解析当前正在播放的这一个 CSS 规则源（单源，不重匹配全部集数）
                        animeRepository.getVideoDataByRule(pinnedRuleId, episode.url)
                    } else {
                        // API 源 / 首次进入（尚未确定具体源）：走默认/聚合源
                        animeRepository.getVideoData(episode.url, SourceHolder.currentSourceMode)
                    }
                    // 只做解析，不再在找源预算内做阻塞式预检（慢 WebView + 慢预检曾导致外部源必超时）。
                    // 预检移交后台软校验，可播放性最终由 ExoPlayer 加载结果 + 错误回调兜底。
                    when (res) {
                        is Result.Success -> FindResult.Ok(res.data)
                        is Result.Error -> FindResult.Fail(res.error)
                    }
                }
            } finally {
                endSourceFindCountdown(requestId)
            }
            val resolveCostMs = System.currentTimeMillis() - resolveStartMs
            val resolveKind = when (resolved) {
                null -> "timeout"
                is FindResult.Ok -> "ok"
                is FindResult.Fail -> "fail"
            }
            matchLog(
                "SwitchTrace VM resolveEnd req=$requestId result=$resolveKind cost=${resolveCostMs}ms " +
                    "ep=${episode.name} ch=$channelIndex",
                if (resolveKind == "ok") DebugLogLevel.INFO else DebugLogLevel.WARN,
            )

            // v1.0.2：刷新 / 出错重试时直接沿用刚记住的进度，不等异步写库
            val requestedResume = pendingResumePositionMs
            pendingResumePositionMs = null

            when {
                resolved == null -> {
                    // 预算内没解析出直链：放弃当前源，进入失败处理（自动换源 / 交还用户）
                    matchLog("loadVideo ${SOURCE_FIND_TIMEOUT_MS}ms 内未解析出可播放链接 → 超时失败处理", DebugLogLevel.WARN)
                    onPlaybackFailure(timeoutMessage())
                }
                resolved is FindResult.Fail -> {
                    matchLog("loadVideo 解析失败 error=${resolved.cause?.message}", DebugLogLevel.ERROR)
                    // 次元城登录失效不用「换线路/换源」兜底：换到哪条线路都还是 401，
                    // 正确解法是让用户重新登录（弹窗已由 sessionExpired 收集器拉起）。
                    if (isCycaniAuthFailure(resolved.cause)) {
                        _video.value = null
                        _error.value = CYCANI_EXPIRED_MESSAGE
                    } else {
                        onPlaybackFailure("该线路解析失败，请选择其它数据源 / 线路")
                    }
                }
                resolved is FindResult.Ok -> {
                    val url = resolved.webVideo.url
                    if (!isValidPlayUrl(url)) {
                        // 解析出空串/占位地址（CSS 规则未匹配到直链，网站改版常见）：不能交给播放器，
                        // 否则 Empty URI → FileDataSource ENOENT；也不要弹选择面板让用户白点。
                        matchLog("loadVideo 解析未拿到有效直链（url 为空/占位），src=${resolved.webVideo.sourceName}", DebugLogLevel.WARN)
                        onPlaybackFailure(NO_LINK_MESSAGE, noLink = true)
                    } else {
                        matchLog("loadVideo 解析成功 url=${url.take(140)} headers=${resolved.webVideo.headers.size} src=${resolved.webVideo.sourceName}", DebugLogLevel.INFO)
                        // 解析即播放：不再因预检结论拦截，直链交给 ExoPlayer，真正不可播由 onPlaybackError 自动换源兜底
                        val resume = requestedResume ?: fetchResumePosition(episode.url)
                        commitVideo(episode, index, channelIndex, resolved.webVideo, resume, requestId)
                        // 后台软校验：仅记录可访问性日志供诊断，失败不阻断、不换源
                        softPrecheck(url, resolved.webVideo.headers)
                        // 随后在后台继续匹配剩余集数，命中缓存后切集即瞬时播放
                        prefetchRemaining(episode.url)
                    }
                }
            }
        }
    }

    /** 取某集已保存的续播进度（毫秒）；无记录或 <=0 返回 0。记忆播放的核心读取点。 */
    private suspend fun fetchResumePosition(episodeUrl: String): Long =
        runCatching { historyRepository.getEpisodePosition(episodeUrl) }.getOrDefault(0L)
            .takeIf { it > 0L } ?: 0L

    /**
     * 把已解析出的 [webVideo] 组装为完整播放上下文并提交给 UI（设置 _video）。
     * 被「优先匹配当前集」与「命中后台缓存直接播放」共用，保证切换集数时上下文一致。
     * @param resume 本集续播进度（毫秒），由调用方在协程内经 [fetchResumePosition] 取出后传入。
     */
    private suspend fun commitVideo(
        episode: Episode,
        index: Int,
        channelIndex: Int,
        webVideo: WebVideo,
        resume: Long = 0L,
        requestId: Long = 0L,
    ) {
        _error.value = null
        // 重试计数只在 loadVideo 的「新播放」入口重置（见 loadVideo 注释），这里不动它
        _autoSwitchingSource.value = false
        _currentChannelIndex.value = channelIndex
        // 统一在这里记录「当前正在播放的集」的重试上下文：所有播放入口（在线解析 /
        // 规则源 / 后台预匹配命中缓存 / 本地集）最终都会走到 commitVideo。
        // 旧实现只在 loadVideo / loadVideoByRule 里设置，selectEpisode 命中缓存时直接调
        // commitVideo，导致 retryEpisode 还停留在上一集——播放报错后自动重试会回到错误的集。
        retryEpisode = episode
        retryIndex = index
        retryChannel = channelIndex
        _episodes.value = _channels.value[channelIndex] ?: _episodes.value
        // 记忆播放：resume 即本集已保存的进度（找不到/<=0 时为 0，从头播放）。
        // 注意用 episode.url（本集真实地址）查进度，而非详情里的 lastPlayPosition（详情解析永远为 0）。
        _resumePosition.value = resume
        submitVideo(
            Video(
                title = _anime.value?.title ?: "",
                url = webVideo.url,
                episodeName = episode.name,
                episodeUrl = episode.url,
                lastPlayPosition = resume,
                currentEpisodeIndex = index,
                episodes = _episodes.value,
                headers = webVideo.headers,
                sourceId = webVideo.sourceId,
                sourceName = webVideo.sourceName,
                iconUrl = webVideo.iconUrl,
            )
        )
        lastPlayPosition = resume
        matchLog(
            "SwitchTrace VM commit req=$requestId key=${_video.value?.playbackKey} " +
                "ep=${episode.name} idx=$index ch=$channelIndex resume=${resume}ms " +
                "url=${_video.value?.url?.take(160)} headers=${webVideo.headers.size} src=${webVideo.sourceName}",
            DebugLogLevel.INFO,
        )
        // 播放量上报：仅后端模式（detailUrl 即后端 animeId）才需要，播放开始即 +1。
        // 失败静默不影响播放；非后端模式（CSS/次元城源）无后端番剧 id，跳过。
        if (!PlaybackPrefs.incognitoMode.value && BackendPrefs.isBackendMode()) {
            val animeId = detailUrl.toLongOrNull()
            if (animeId != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { BackendClient.api.recordPlay(animeId) }
                        .onFailure { it.log("PlayerVM", "recordPlay") }
                }
            }
        }
        // 弹幕：在线 / 本地播放统一走同一入口（有网络才发起匹配）。
        matchDanmakuForEpisode(episode.url, episode.name, _anime.value?.title.orEmpty())
    }

    /** 最近一次弹幕匹配的集信息，供「联网后自动重试」复用（尤其本地离线播放）。 */
    private var danmakuEpisodeUrl: String? = null
    private var danmakuEpisodeName: String = ""
    private var danmakuTitleHint: String = ""

    /**
     * 统一弹幕匹配入口：后端模式走后端，弹弹play 源直取，其余源按「番名 + 集名」反查。
     * 本地文件播放时 [titleHint] 由下载记录的番名兜底，因此即使离线进入详情失败，
     * 只要设备有网络就能正常匹配弹幕。
     */
    private fun matchDanmakuForEpisode(episodeUrl: String, episodeName: String, titleHint: String) {
        danmakuEpisodeUrl = episodeUrl
        danmakuEpisodeName = episodeName
        danmakuTitleHint = titleHint
        if (!DanmakuPrefs.isEnabled() || !NetworkMonitor.isOnline.value) return
        when {
            BackendPrefs.isBackendMode() -> loadBackendDanmaku(episodeUrl)
            episodeUrl.startsWith("dandanplay://") -> loadDanmaku(episodeUrl)
            else -> {
                val title = _anime.value?.title?.takeIf { it.isNotBlank() }
                    ?: titleHint
                if (title.isNotBlank()) loadDanmakuByTitle(title, episodeName)
            }
        }
    }

    /** 网络恢复后由播放页调用：对当前集（含本地已下载集）重新匹配弹幕。 */
    fun rematchDanmakuForCurrentEpisode() {
        val url = danmakuEpisodeUrl ?: _video.value?.episodeUrl ?: return
        matchDanmakuForEpisode(url, danmakuEpisodeName, danmakuTitleHint)
    }

    /** 拉取弹幕数据（弹弹play 源，按编码 URL 直取），失败静默不影响播放。同时记录匹配到的弹幕番剧/集。 */
    private fun loadDanmaku(episodeUrl: String) {
        _danmakuItems.value = emptyList()
        _danmakuMatch.value = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { DandanplaySource.getDanmaku(episodeUrl) }
                .onSuccess { res ->
                    _danmakuItems.value = res.items
                    _danmakuMatch.value = if (res.episodeId > 0) res.toMatchInfo() else null
                }
                .onFailure { it.log("PlayerVM", "loadDanmaku") }
        }
    }

    /** 按「番名 + 集名」拉取弹幕（非弹弹play 源，统一复用弹弹play 弹幕库），失败静默不影响播放。 */
    private fun loadDanmakuByTitle(animeTitle: String, episodeTitle: String) {
        _danmakuItems.value = emptyList()
        _danmakuMatch.value = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { DandanplaySource.getDanmakuByTitle(animeTitle, episodeTitle) }
                .onSuccess { res ->
                    _danmakuItems.value = res.items
                    _danmakuMatch.value = if (res.episodeId > 0) res.toMatchInfo() else null
                }
                .onFailure { it.log("PlayerVM", "loadDanmakuByTitle") }
        }
    }

    /**
     * 后端模式：弹幕统一走自建后端 /api/v1/danmaku。
     *
     * 关键：传入当前集的唯一地址 [episodeDetailUrl]（即该集视频流 url），后端据此计算
     * urlHash，实现「每集独立弹幕」。此前只按 animeId 拉取会导致同一番剧所有集弹幕一致。
     */
    private fun loadBackendDanmaku(episodeDetailUrl: String) {
        _danmakuItems.value = emptyList()
        _danmakuMatch.value = null
        val animeId = detailUrl.toLongOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { BackendAnimeSource.getDanmaku(animeId, episodeDetailUrl) }
                .onSuccess { items -> _danmakuItems.value = items }
                .onFailure { it.log("PlayerVM", "loadBackendDanmaku") }
        }
    }

    /** 打开弹幕手动匹配搜索面板。 */
    fun openDanmakuSearch() {
        _showDanmakuSearch.value = true
    }

    /** 关闭弹幕手动匹配搜索面板。 */
    fun closeDanmakuSearch() {
        _showDanmakuSearch.value = false
    }

    /** 按关键词搜索弹幕候选（番剧 + 集），结果填入 [danmakuSearchResults]。 */
    fun searchDanmaku(keyword: String) {
        if (keyword.isBlank()) {
            _danmakuSearchResults.value = emptyList()
            return
        }
        _danmakuSearching.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { DandanplaySource.searchDanmaku(keyword) }.getOrDefault(emptyList())
            _danmakuSearchResults.value = res
            _danmakuSearching.value = false
        }
    }

    /** 用户选定某个弹幕候选后，重新拉取该番剧/集的弹幕并切换当前匹配信息。 */
    fun selectDanmakuMatch(entry: DanmakuSearchEntry) {
        _showDanmakuSearch.value = false
        _danmakuItems.value = emptyList()
        _danmakuMatch.value = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { DandanplaySource.getDanmakuByEntry(entry) }
                .onSuccess { res ->
                    _danmakuItems.value = res.items
                    _danmakuMatch.value = if (res.episodeId > 0) {
                        DanmakuMatchInfo(res.animeTitle, res.episodeTitle, res.bangumiId, res.episodeId)
                    } else {
                        null
                    }
                }
                .onFailure { it.log("PlayerVM", "selectDanmakuMatch") }
        }
    }

    /** 把 [DanmakuResult] 转成 UI 用的匹配信息。 */
    private fun DanmakuResult.toMatchInfo(): DanmakuMatchInfo =
        DanmakuMatchInfo(animeTitle, episodeTitle, bangumiId, episodeId)

    /**
     * 后台预匹配剩余集数：用户选中的集已优先匹配并播放，这里用同一来源（非 API 源=已 pin 的 CSS 规则源，
     * API 源=当前 SourceMode）在起播后延迟解析当前集邻近的少量集数并写入 [playUrlCache]，
     * 限制并发避免抢占全局 WebView 锁、拖慢当前播放。已缓存的集数会跳过；离线时直接跳过。
     */
    private fun prefetchRemaining(excludeUrl: String) {
        if (!NetworkMonitor.isOnline.value) return
        val mode = SourceHolder.currentSourceMode
        val all = _channels.value.values.flatten().filter { it.url != excludeUrl }
        if (all.isEmpty()) return
        matchLog("prefetchRemaining 启动后台匹配 共${all.size}集")
        viewModelScope.launch(Dispatchers.IO) {
            // 等当前集提交给 ExoPlayer 后再启动，避免后台预匹配抢占全局 webViewLock 拖慢起播；
            // 只预匹配当前集邻近的少量集数（WebView 抓取全局串行，全量预匹配只会让队列越排越长）
            delay(1500L)
            val base = all.indexOfFirst { it.url == excludeUrl }.takeIf { it >= 0 } ?: 0
            val ordered = all.withIndex()
                .sortedBy { kotlin.math.abs(it.index - base) }
                .map { it.value }
                .take(6)
            val sem = Semaphore(2)
            ordered.forEach { ep ->
                // 每集按自己的协议决定规则：dandanplay:// 走聚合源标题匹配，规则站 URL 走 pin 的规则。
                val ruleId = pinnedRuleFor(ep.url)
                val key = cacheKey(ep.url, ruleId)
                if (playUrlCache.containsKey(key)) return@forEach
                launch {
                    sem.acquire()
                    try {
                        val res = if (ruleId != null) {
                            animeRepository.getVideoDataByRule(ruleId, ep.url)
                        } else {
                            animeRepository.getVideoData(ep.url, mode)
                        }
                        res.onSuccess { wv ->
                            if (wv.url.isNotBlank()) {
                                playUrlCache[key] = wv
                                matchLog("prefetchRemaining 命中缓存 ${ep.name} src=${wv.sourceName}", DebugLogLevel.INFO)
                            }
                        }
                    } finally {
                        sem.release()
                    }
                }
            }
        }
    }

    /** 跨线路按「集数」匹配对应集：精确同名 > 同数字序号 > 无匹配。 */
    private fun findCorrespondingEpisode(name: String, list: List<Episode>): Episode? {
        list.firstOrNull { it.name == name }?.let { return it }
        val n = extractEpisodeNumber(name)
        if (n != null) list.firstOrNull { extractEpisodeNumber(it.name) == n }?.let { return it }
        return null
    }

    private val episodeNumberRegex = Regex("(\\d+)")

    private fun extractEpisodeNumber(name: String): Int? =
        episodeNumberRegex.find(name)?.value?.toIntOrNull()

    /** 单源「找可播放链接」的解析结果（解析阶段结论；可播放性交给播放器兜底，不在预算内阻塞判定）。 */
    private sealed interface FindResult {
        /** 解析成功，拿到直链；是否真的能播交由 ExoPlayer + 错误回调决定。 */
        data class Ok(val webVideo: WebVideo) : FindResult
        /** 解析失败（含次元城登录失效等异常）。 */
        data class Fail(val cause: Throwable?) : FindResult
    }

    /**
     * 直链有效性校验：拒绝"解析成功但地址不可用"的伪结果。
     * CSS 规则解析失败时 matchVideoDetailed 会返回空 url，若当成有效直链提交给播放器，
     * 空串在 mediaSourceCreator 中既非 http、又非本地路径，最终被 FileDataSource 当成
     * 空本地文件打开，抛出 FileNotFoundException(: ENOENT)。这里在提交播放器前统一拦截。
     */
    private fun isValidPlayUrl(url: String): Boolean {
        val t = url.trim()
        if (t.isEmpty()) return false
        // 常见"解析失败占位"字面量，不能当地址交给播放器
        if (t.equals("null", true) || t.equals("undefined", true) || t.equals("NaN", true)) return false
        return true
    }

    /**
     * 后台软校验：仅探测直链可访问性并写日志，供诊断"解析成功但播放器报错"这类问题。
     * 关键——不阻断播放、不触发换源：播放是否成功最终以 ExoPlayer 的加载结果 / onPlaybackError 为准，
     * 预检结论（尤其是 m3u8 首行判定）存在假阴性，绝不能反过来决定一条直链"不可播"。
     */
    private fun softPrecheck(url: String, headers: Map<String, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VideoUrlChecker.canPlay(url, headers) }
                .onSuccess { ok -> matchLog("后台软校验 canPlay=$ok url=${url.take(120)}", if (ok) DebugLogLevel.DEBUG else DebugLogLevel.WARN) }
                .onFailure { e -> matchLog("后台软校验异常 ${e.message}", DebugLogLevel.WARN) }
        }
    }

    /** 手动切换线路：把当前播放集映射到目标线路的对应集并重载。
     * @param resetAuto 是否重置自动换线路/源的已尝试记录（用户主动点击线路 Tab 时用 true，
     * 自动切换内部递归调用时用 false，以保留已尝试记录避免重复重试）。 */
    fun selectChannel(index: Int, resetAuto: Boolean = true) {
        val ch = _channels.value
        if (index !in ch.keys) return
        val targetEps = ch[index].orEmpty()
        val sourceName = _video.value?.episodeName ?: retryEpisode?.name ?: return
        val sourceIndex = _video.value?.currentEpisodeIndex ?: 0
        val corresp = findCorrespondingEpisode(sourceName, targetEps)
            ?: targetEps.getOrNull(sourceIndex.coerceAtMost(targetEps.lastIndex))
            ?: return
        _currentChannelIndex.value = index
        _episodes.value = targetEps
        loadVideo(corresp, targetEps.indexOf(corresp), index, resetAuto)
    }

    /**
     * 播放中（ExoPlayer 报错）触发：v1.0.2 起先把当前进度落库（记忆播放），
     * 再从该进度自动重新尝试播放（最多 [ERROR_RETRY_MAX] 次 / [ERROR_RETRY_WINDOW_MS] 窗口内），
     * 重试次数耗尽才走失败处理（自动换线路/源 或 交还用户选择资源）。
     * @param positionMs 播放器当前进度，由宿主在错误回调里传入。
     */
    fun onPlaybackError(
        positionMs: Long,
        cause: PlaybackError? = null,
        /** 触发本次装载的 playbackKey；来自播放器装载 effect，用于丢弃切集期间旧片源迟到的错误。 */
        sourceKey: String? = null,
    ) {
        matchLog("onPlaybackError ExoPlayer 报告播放错误", DebugLogLevel.ERROR)
        val v = _video.value ?: return
        // 切集时新集还在解析，旧片源可能此时才回报错误。若不加区分就按当前 Video 重试，
        // 会把旧错误当成新集失败，甚至重试回上一集（用户日志里的「选 09 却重试 08」）。
        if (sourceKey != null && sourceKey != v.playbackKey.toString()) {
            matchLog(
                "忽略过期片源错误：errorKey=$sourceKey currentKey=${v.playbackKey} episode=${v.episodeName}",
                DebugLogLevel.WARN,
            )
            return
        }
        val causeText = cause?.let {
            "errCode=${it.errorCode} msg=${it.message?.take(200)} cause=${it.cause?.message?.take(200)}"
        } ?: "无异常信息"
        matchLog("onPlaybackError 当前 url=${v.url.take(140)} episode=${v.episodeName} channel=${_currentChannelIndex.value} pos=${positionMs}ms $causeText", DebugLogLevel.ERROR)
        AppLog.e(
            AppLogCategory.PLAYER,
            "PlayerVM",
            "播放异常 episode=${v.episodeName} channel=${_currentChannelIndex.value} pos=${positionMs}ms $causeText url=${v.url.take(140)}",
        )
        // 播放失败也要记住播放位置，重试 / 下次进来都可续播
        recordProgress(positionMs)
        pendingResumePositionMs = positionMs

        val now = System.currentTimeMillis()
        if (now - lastErrorRetryAtMs > ERROR_RETRY_WINDOW_MS) errorRetryCount = 0
        if (errorRetryCount < ERROR_RETRY_MAX) {
            errorRetryCount++
            lastErrorRetryAtMs = now
            _error.value = null
            matchLog(
                "播放出错 → 已记住 ${positionMs}ms，自动重试 $errorRetryCount/$ERROR_RETRY_MAX",
                DebugLogLevel.WARN,
            )
            // 重新解析当前集直链（过期 / 临时失败的链接可恢复），并按记住的位置续播
            retry()
            return
        }
        pendingResumePositionMs = null
        onPlaybackFailure("播放出错，请选择其它数据源 / 线路")
    }

    /**
     * 本次失败是否属于「解析压根没拿到播放直链」（空地址/占位地址）。
     * 规则失效的站点（如苹果CMS 改版后 WebView 拦截不到 m3u8）会返回空 url，
     * 这类失败换遍所有源也不会有结果，全部穷尽时应给出明确提示，而不是弹「选择数据源」让用户白点。
     */
    private var lastFailureNoLink = false

    /**
     * 统一的播放失败入口（链接不可播放 / 解析失败 / 播放报错 均走这里）。
     * - 未开启「无法播放时自动换线路或源」：沿用旧行为，弹出「选择数据源 / 线路」面板交还用户。
     * - 已开启：进入 [attemptAutoSwitch]，在当前源内依次尝试其它线路，再尝试其它 CSS 源，
     *   全部不可用时才回退到用户选择面板。
     * @param noLink 本次失败是否为「解析未拿到任何播放直链」；此类失败穷尽后不弹选择面板，直接给明确提示。
     */
    private fun onPlaybackFailure(failMsg: String, noLink: Boolean = false) {
        AppLog.w(AppLogCategory.PLAYER, "PlayerVM", "播放失败：$failMsg")
        lastFailureNoLink = noLink
        if (!PlaybackPrefs.isAutoSwitchOnFail()) {
            if (noLink) {
                // 根本没有直链，弹选择面板也是白点：直接给明确提示
                _error.value = NO_LINK_MESSAGE
            } else {
                _error.value = failMsg
                requestSourcePick()
            }
            return
        }
        viewModelScope.launch { attemptAutoSwitch(failMsg) }
    }

    /** 所有数据源都没解析出播放直链时的统一提示。 */
    private val NO_LINK_MESSAGE =
        "所有线路 / 数据源均未返回播放地址，该网站可能已更新解析规则，请更换数据源或稍后重试"

    /** 找源超时提示文案：根据「自动换源」开关给出「正在切换」或「请手动选择」。秒数随预算动态生成。 */
    private fun timeoutMessage(): String {
        val sec = SOURCE_FIND_TIMEOUT_MS / 1000
        return if (PlaybackPrefs.isAutoSwitchOnFail()) {
            "${sec} 秒内未找到可播放链接，正在切换数据源"
        } else {
            "${sec} 秒内未找到可播放链接，请选择其他数据源 / 线路"
        }
    }

    /**
     * 是否为「次元城登录失效」导致的失败。
     * 数据源层会直接抛 [CycaniSessionExpiredException]，也可通过全局失效标记兜底识别。
     */
    private fun isCycaniAuthFailure(e: Throwable?): Boolean =
        (e is CycaniSessionExpiredException) || CycaniAuthManager.sessionExpired.value

    /**
     * 自动换线路 / 源（仅当 [PlaybackPrefs.isAutoSwitchOnFail] 为 true 时由 [onPlaybackFailure] 调用）。
     * 尝试顺序：当前源内下一未尝试线路 → 下一个未尝试的 CSS 源 → 全部失败才交还用户。
     * 通过 [autoTriedChannels] / [autoTriedSources] 记录已失败项，避免无限循环重试；
     * [autoSwitching] 仅在同步执行期间防止并发重入（真正的终止保证来自上述已尝试集合）。
     */
    private suspend fun attemptAutoSwitch(failMsg: String) {
        if (autoSwitching) return
        autoSwitching = true
        _autoSwitchingSource.value = true
        try {
            // 1) 当前源内切换下一未尝试线路
            autoTriedChannels.add(_currentChannelIndex.value)
            val nextChannel = _channels.value.keys.sorted()
                .firstOrNull { it !in autoTriedChannels }
            if (nextChannel != null) {
                autoTriedChannels.add(nextChannel)
                matchLog("自动换线路 → 线路 $nextChannel（共 ${_channels.value.size} 条）", DebugLogLevel.WARN)
                _error.value = null
                selectChannel(nextChannel, resetAuto = false)
                return
            }

            // 2) 当前源线路已穷尽，尝试换源
            matchLog("自动换线路已穷尽，尝试自动换源", DebugLogLevel.WARN)
            val title = _anime.value?.title
            if (title.isNullOrBlank()) {
                finalAutoSwitchFailure(failMsg)
                return
            }
            val v = _video.value
            val a = _anime.value
            val srcId = v?.sourceId ?: a?.sourceId ?: ""
            val current = SourceCandidateProvider.currentCandidate(
                sourceId = srcId,
                sourceName = (v?.sourceName ?: a?.sourceName ?: "").ifBlank {
                    SourceHolder.getResourceSource(srcId)?.name ?: srcId
                },
                iconUrl = v?.iconUrl ?: a?.iconUrl ?: "",
                channels = _channels.value,
                channelNames = _channelNames.value,
                animeTitle = a?.title.orEmpty(),
            )
            // 自动换源：查候选时不要全源扫完（那会卡几十秒），有可用数据即结束，
            // 并套上超时保险，避免播放器长时间卡在「正在自动切换数据源…」。
            val candidates = runCatching {
                withTimeoutOrNull(PER_SOURCE_FIND_TIMEOUT_MS) {
                    // 自动换源属于「非用户点击换源」的自动触发，受通用设置开关约束
                    SourceCandidateProvider.buildFor(title, current, stopWhenEnough = true, autoTrigger = true)
                }.orEmpty()
            }.getOrDefault(emptyList())
            // 标记当前（已失败的）源，避免下面又选回它
            if (srcId.isNotBlank()) autoTriedSources.add(srcId)
            autoTriedChannels.clear()
            val nextSource = candidates.firstOrNull {
                it.sourceId.isNotBlank() && it.sourceId !in autoTriedSources
            }
            if (nextSource != null) {
                autoTriedSources.add(nextSource.sourceId)
                matchLog("自动换源 → ${nextSource.sourceName}（${nextSource.sourceId}）", DebugLogLevel.WARN)
                _error.value = null
                val line = nextSource.channels.keys.sorted().firstOrNull() ?: 0
                selectSourceVideo(nextSource, line, resetAuto = false)
                return
            }

            // 3) 全部失败，交还用户
            finalAutoSwitchFailure(failMsg)
        } finally {
            autoSwitching = false
        }
    }

    /** 自动换线路/源全部不可用时：无直链类失败给明确提示，其余保留错误并弹出用户选择面板。 */
    private fun finalAutoSwitchFailure(failMsg: String) {
        _autoSwitchingSource.value = false
        if (lastFailureNoLink) {
            // 所有源都拿不到播放直链（多为站点规则失效）：选择面板里全是无效源，弹出无意义
            matchLog("自动换线路/源全部失败且均未拿到直链 → 明确提示，不弹选择面板", DebugLogLevel.ERROR)
            _error.value = NO_LINK_MESSAGE
        } else {
            matchLog("自动换线路/源全部失败，交还用户选择", DebugLogLevel.ERROR)
            _error.value = failMsg
            requestSourcePick()
        }
    }

    private var retryEpisode: Episode? = null
    private var retryIndex: Int = 0
    private var retryChannel: Int = 0

    /** 失败后重试：重新解析并预检当前集（沿用失败时的线路），保留错误重试计数。 */
    fun retry() {
        val ep = retryEpisode ?: return
        loadVideo(ep, retryIndex, retryChannel, fromErrorRetry = true)
    }

    /**
     * v1.0.2 控制栏「刷新 / 重播」：记住当前进度 → 重新解析当前集直链 → 从该进度继续播放。
     * 宿主同时会在播放器侧重新 prepare 当前片源（同一地址也能立刻重试）。
     * 与 [onPlaybackError] 的区别：这是用户主动触发，重置错误重试计数、不弹换源面板。
     */
    fun refreshPlayback(positionMs: Long) {
        val ep = retryEpisode ?: return
        matchLog("refreshPlayback 用户刷新/重播 pos=${positionMs}ms episode=${ep.name}", DebugLogLevel.INFO)
        AppLog.i(
            AppLogCategory.PLAYER,
            "PlayerVM",
            "用户刷新/重播 episode=${ep.name} 位置=${positionMs}ms 线路=${_currentChannelIndex.value}",
        )
        errorRetryCount = 0
        lastErrorRetryAtMs = 0L
        if (positionMs > 0) {
            recordProgress(positionMs)
            pendingResumePositionMs = positionMs
        } else {
            pendingResumePositionMs = 0L
        }
        _error.value = null
        loadVideo(ep, retryIndex, retryChannel)
    }

    /** 记录播放进度（本地观看时长 ≥5s 才写库，与 LaQoo 一致）。 */
    fun recordProgress(positionMs: Long, syncToBackend: Boolean = true) {
        // 隐身模式：不写历史、不上报进度；仅保留内存中的 lastPlayPosition 供本次播放使用。
        if (PlaybackPrefs.incognitoMode.value) return
        if (positionMs < 5_000) return
        lastPlayPosition = positionMs
        val v = _video.value ?: return
        // 只更新「当前集」的续播位置。切集前 recordProgress 若把全局值写成上一集进度，
        // 新集虽由 video.lastPlayPosition 决定 seek 位置，但续播提示条仍会读到旧值。
        if (v.episodeUrl == _video.value?.episodeUrl) _resumePosition.value = positionMs
        viewModelScope.launch {
            val a = _anime.value
            // 离线进入时详情可能为 null：用下载记录的番名/封面兜底，让本地播放的进度也能落库。
            val dl = if (a == null) downloadRepository.getByEpisode(v.episodeUrl) else null
            val title = a?.title?.takeIf { it.isNotBlank() }
                ?: dl?.animeTitle?.takeIf { it.isNotBlank() }
                ?: return@launch
            val img = a?.img?.takeIf { it.isNotBlank() } ?: dl?.animeImg.orEmpty()
            historyRepository.record(
                anime = Anime(title = title, img = img, detailUrl = detailUrl),
                episode = Episode(name = v.episodeName, url = v.episodeUrl, lastPlayPosition = positionMs),
                position = positionMs,
                mode = SourceHolder.currentSourceMode,
                // 当前生效的数据源（换源后同步），浏览历史展示「用的哪个源」
                sourceName = v.sourceName.ifBlank { _currentSourceName.value },
                // v1.0.2：记录具体资源 id，历史页按资源分 Tab / 与当前源比对
                sourceId = v.sourceId.ifBlank { _currentSourceId.value }
                    .ifBlank { SourceHolder.currentSourceId },
                syncToBackend = syncToBackend,
            )
        }
    }

    /**
     * 「稍后再看」：把当前番剧加入 / 移出收藏（收藏列表即稍后再看列表）。
     * @return 操作后是否处于「已收藏」状态；null 表示当前还没有详情数据，无法操作。
     */
    suspend fun toggleWatchLater(): Boolean? {
        val a = _anime.value ?: return null
        val target = Anime(title = a.title, img = a.img, detailUrl = detailUrl)
        val wasFavorite = favoriteRepository.isFavorite(detailUrl)
        favoriteRepository.toggle(target, SourceHolder.currentSourceMode)
        return !wasFavorite
    }

    /** 原地切换集数（当前线路内）：若已被后台预匹配命中则直接播放（瞬时），否则联网解析。 */
    fun selectEpisode(episode: Episode) {
        val requestId = ++nextLoadRequestId
        val index = _episodes.value.indexOfFirst { it.url == episode.url }.takeIf { it >= 0 } ?: 0
        val cached = playUrlCache[cacheKey(episode.url, pinnedRuleFor(episode.url))]
        matchLog(
            "SwitchTrace VM selectEpisode req=$requestId ep=${episode.name} idx=$index " +
                "ch=${_currentChannelIndex.value} cacheHit=${cached != null} " +
                "currentKey=${_video.value?.playbackKey} currentEp=${_video.value?.episodeName}",
            DebugLogLevel.INFO,
        )
        if (cached != null && isValidPlayUrl(cached.url)) {
            // 后台已匹配到该集 → 直接播放，不再走网络；并继续把其余集数也匹配上
            matchLog("SwitchTrace VM cacheHit req=$requestId ep=${episode.name} url=${cached.url.take(160)}", DebugLogLevel.INFO)
            clearSourceFindCountdown()
            viewModelScope.launch {
                val resume = fetchResumePosition(episode.url)
                commitVideo(episode, index, _currentChannelIndex.value, cached, resume, requestId)
            }
            prefetchRemaining(episode.url)
        } else {
            loadVideo(episode, index, _currentChannelIndex.value)
        }
    }

    /** 从数据库重载本番剧已下载完成的集（启动时、下载完成 / 删除时调用）。 */
    private suspend fun loadDownloadedEpisodes() {
        runCatching {
            _downloaded.value = downloadRepository.getCompletedByDetailUrl(detailUrl)
                .map {
                    DownloadedEpisode(
                        episodeUrl = it.episodeUrl,
                        episodeName = it.episodeName,
                        filePath = File(it.savePath, it.saveName).absolutePath,
                    )
                }
                // 与「我的下载」组详情共用同一套集号解析：按集号升序，
                // 解析不到集号的排末尾。数据库查询顺序 = 下载完成顺序，不是集数顺序。
                .sortedWith(
                    compareBy<DownloadedEpisode> { DownloadManager.parseEpisodeNumber(it.episodeName) == null }
                        .thenBy { DownloadManager.parseEpisodeNumber(it.episodeName) ?: Int.MAX_VALUE }
                        .thenBy { it.episodeUrl },
                )
        }
    }

    /**
     * 在番剧播放页内直接播放已下载的本地集数（不跳转到独立的本地播放页）。
     *
     * video-player 把「本地绝对路径」视为合法片源（Utils.mediaItemCreator / setVideoUrl
     * 对以 "/" 开头的地址走 Uri.fromFile），因此只需用本地路径替换 _video.url，
     * 本页的 VideoPlayer 即可就地切换播放。headers 置空、错误态清空，续播进度
     * 沿用 history（按 episodeUrl，与在线播放同一套），播放中 recordProgress 也会
     * 正常写回该集进度。
     */
    fun playDownloadedEpisode(dl: DownloadedEpisode) {
        val file = File(dl.filePath)
        if (!file.exists()) {
            _error.value = "下载文件不存在或已被删除：${file.absolutePath}"
            return
        }
        viewModelScope.launch {
            val resume = fetchResumePosition(dl.episodeUrl)
            val index = _episodes.value.indexOfFirst { it.url == dl.episodeUrl }
                .takeIf { it >= 0 }
                ?: _video.value?.currentEpisodeIndex ?: 0
            val current = _video.value
            _error.value = null
            _autoSwitchingSource.value = false
            pendingResumePositionMs = null
            _resumePosition.value = resume
            lastPlayPosition = resume
            // 本地文件异常时，让原有失败链路仍能回退到同一集的在线源
            _episodes.value.getOrNull(index)?.let { retryEpisode = it }
            submitVideo(
                Video(
                    title = _anime.value?.title ?: "",
                    url = file.absolutePath,
                    episodeName = dl.episodeName,
                    episodeUrl = dl.episodeUrl,
                    lastPlayPosition = resume,
                    currentEpisodeIndex = index,
                    episodes = _episodes.value,
                    headers = emptyMap(),
                    sourceId = current?.sourceId.orEmpty(),
                    sourceName = current?.sourceName.orEmpty(),
                    iconUrl = current?.iconUrl.orEmpty(),
                    isLocal = true,
                )
            )
            matchLog(
                "playDownloadedEpisode 本页播放已下载集 ${dl.episodeName} path=${file.absolutePath} resume=${resume}ms",
                DebugLogLevel.INFO,
            )
            // 弹幕按本集重新匹配，避免沿用上一集的弹幕。
            // 本地播放也走统一入口：_anime 为空时用下载记录的番名兜底；有网络即发起匹配。
            val titleHint = _anime.value?.title?.takeIf { it.isNotBlank() }
                ?: downloadRepository.getByEpisode(dl.episodeUrl)?.animeTitle.orEmpty()
            matchDanmakuForEpisode(dl.episodeUrl, dl.episodeName, titleHint)
        }
    }

    /**
     * 为「换源」选择器构建所有可用 CSS 源候选（按标题搜索各源并取回线路）。
     *
     * @param titleOverride 用户在「编辑查询请求」里改过的主搜索名；传非空值会覆盖番剧标题。
     * @param aliases 次要搜索名（与 [titleOverride] 一起生效）。
     * @param force 为 true 时清除该标题的候选缓存强制重新查询（刷新按钮 / 修改请求后）；
     *   默认缓存进程内长期有效，同一番剧重复打开选择器不重查（切换番剧=标题变化=重新搜索）。
     */
    fun loadSourceCandidates(
        titleOverride: String? = null,
        aliases: List<String>? = null,
        force: Boolean = false,
        /** true = 非用户主动点击「换源」的自动触发（播放失败 / 自动换源），受通用设置开关约束。 */
        autoTrigger: Boolean = false,
    ) {
        if (titleOverride != null && titleOverride.isNotBlank()) queryTitle = titleOverride.trim()
        if (aliases != null) queryAliases = aliases
        val title = queryTitle ?: _anime.value?.title ?: return
        if (title.isBlank()) return
        if (force) SourceCandidateProvider.invalidate(title)
        // 当前源（播放页已成功加载）作为兜底候选，保证选择器至少 1 个可用源。
        // 注意：内置 API 资源源的 detail.sourceId/sourceName 可能为空，
        // 此时回退到全局当前资源源 + 卡片正在展示的源名/图标，保证面板与卡片一致。
        val v = _video.value
        val a = _anime.value
        val srcId = v?.sourceId ?: a?.sourceId?.takeIf { it.isNotBlank() } ?: SourceHolder.currentSourceId
        val srcName = (v?.sourceName ?: a?.sourceName ?: "").ifBlank {
            _currentSourceName.value.ifBlank { SourceHolder.getResourceSource(srcId)?.name.orEmpty() }
        }
        val srcIcon = (v?.iconUrl ?: a?.iconUrl ?: "").ifBlank {
            _currentSourceIcon.value.ifBlank { SourceHolder.getResourceSource(srcId)?.iconUrl.orEmpty() }
        }
        val current = SourceCandidateProvider.currentCandidate(
            sourceId = srcId,
            sourceName = srcName,
            iconUrl = srcIcon,
            channels = _channels.value,
            channelNames = _channelNames.value,
            detailUrl = sourceDetailUrl.ifBlank { detailUrl },
            animeTitle = a?.title.orEmpty(),
        )
        viewModelScope.launch(Dispatchers.IO) {
            SourceCandidateProvider.buildFor(
                title = title,
                current = current,
                aliases = queryAliases,
                autoTrigger = autoTrigger,
                onUpdate = { list -> _sourceCandidates.value = list },
                onProgress = { states, queried, total ->
                    _queryStates.value = states
                    _queriedCount.value = queried
                    _queryTotal.value = total
                },
            )
        }
    }

    /**
     * 播放器「换源」：在 [candidate] 源的 [line] 线路上，加载当前集对应的视频流。
     * 同时把 channels 切换为该源，使「分集」网格与线路 Tab 同步更新（animeko 切换 mediaSource 的效果）。
     * 不再自动回退：选中源若能播就直接播，不能播则由 loadVideoByRule 再次请求用户选择。
     */
    fun selectSourceVideo(
        candidate: SourceCandidate,
        line: Int,
        resetAuto: Boolean = true,
        /** 详细模式点击具体资源行时直达该集；为空才按当前集名映射到目标源。 */
        episode: Episode? = null,
    ) {
        // 初始加载失败时 _video 为 null，此时用 retryEpisode 作为「当前集」上下文
        val v = _video.value
        val episodeName = v?.episodeName ?: retryEpisode?.name ?: return
        val currentIndex = v?.currentEpisodeIndex ?: 0
        val targetEps = candidate.channels[line] ?: return
        // 详细模式用户点的是哪集就播哪集；否则把当前播放集映射到目标源该线路的对应集
        // （同名 > 同集数序号 > 同下标）。
        val corresp = episode?.takeIf { e -> targetEps.any { it.url == e.url } }
            ?: findCorrespondingEpisode(episodeName, targetEps)
            ?: targetEps.getOrNull(currentIndex.coerceAtMost(targetEps.lastIndex))
            ?: return
        _channels.value = candidate.channels
        _channelNames.value = candidate.channelNames
        _currentChannelIndex.value = line
        _episodes.value = targetEps
        // 当前源展示同步更新（「播放资源·更换」卡片与详情页选择保持一致）
        _currentSourceName.value = candidate.sourceName
        _currentSourceIcon.value = candidate.iconUrl
        _currentSourceId.value = candidate.sourceId
        preferredRuleId = candidate.sourceId
        if (candidate.detailUrl.isNotBlank()) sourceDetailUrl = candidate.detailUrl
        // 用户已明确选择该源，重置「选择面板」弹出标志，避免加载完又弹起
        _showSourcePicker.value = false
        if (SourceRuleRepository.getById(candidate.sourceId) != null) {
            loadVideoByRule(candidate.sourceId, corresp, targetEps.indexOf(corresp), line, resetAuto)
        } else {
            // 非规则源（内置 API 资源源兜底候选）：按全局当前源模式解析
            preferredRuleId = ""
            loadVideo(corresp, targetEps.indexOf(corresp), line, resetAuto)
        }
    }

    /** 请求 UI 弹出「选择数据源 / 线路」面板（构建候选源），不再静默遍历其它资源。 */
    fun requestSourcePick() {
        // 播放失败自动弹面板属于「未点换源」的自动触发：API 源下默认不扫描 XPATH/CSS 规则源，
        // 面板里只保留当前源的线路；用户点面板内「刷新 / 重新查询」才是手动触发，会完整扫描。
        loadSourceCandidates(autoTrigger = true)
        _showSourcePicker.value = true
    }

    /** 用户关闭「选择数据源 / 线路」面板：若仍无任何可播放视频，给出明确提示。 */
    fun onSourceSheetDismissed() {
        _showSourcePicker.value = false
        if (_video.value == null && _error.value == null) {
            _error.value = "请选择一个可播放的数据源 / 线路"
        }
    }

    /** 仅重置「选择面板」弹出标志（用户已成功选中源时调用）。 */
    fun clearShowSourcePicker() {
        _showSourcePicker.value = false
    }

    /** 按指定 CSS 规则源解析某一集视频流（换源专用，不做预检，失败由 ExoPlayer 报错回调处理）。 */
    private fun loadVideoByRule(
        ruleId: String,
        episode: Episode,
        index: Int,
        channelIndex: Int,
        resetAuto: Boolean = true,
    ) {
        val requestId = ++nextLoadRequestId
        if (resetAuto) {
            autoTriedChannels.clear()
            autoTriedSources.clear()
        }
        retryEpisode = episode
        retryIndex = index
        retryChannel = channelIndex
        viewModelScope.launch {
            val tag = "PlayerVM"
            // 切回已解析过的源 / 集：直接命中后台缓存起播，不再走一次 WebView 拦截
            val cached = playUrlCache[cacheKey(episode.url, ruleId)]
            if (cached != null && isValidPlayUrl(cached.url)) {
                matchLog("loadVideoByRule 命中已解析直链 req=$requestId rule=$ruleId ep=${episode.name}", DebugLogLevel.INFO)
                _error.value = null
                clearSourceFindCountdown()
                val resume = fetchResumePosition(episode.url)
                commitVideo(episode, index, channelIndex, cached, resume)
                prefetchRemaining(episode.url)
                return@launch
            }
            matchLog(
                "SwitchTrace VM loadByRuleStart req=$requestId rule=$ruleId ep=${episode.name} " +
                    "idx=$index ch=$channelIndex episodeUrl=${episode.url.take(120)}",
                DebugLogLevel.INFO,
            )
            _error.value = null

            // ── 找源预算（同 loadVideo）：换源解析也须在 SOURCE_FIND_TIMEOUT_MS 内完成，超时即切下一个源。 ──
            beginSourceFindCountdown(requestId)
            val res = try {
                withTimeoutOrNull(SOURCE_FIND_TIMEOUT_MS) {
                    animeRepository.getVideoDataByRule(ruleId, episode.url)
                }
            } finally {
                endSourceFindCountdown(requestId)
            }
            matchLog(
                "SwitchTrace VM loadByRuleEnd req=$requestId rule=$ruleId ep=${episode.name} " +
                    "result=${when (res) { null -> "timeout"; is Result.Error -> "fail"; is Result.Success -> "ok" }}",
                DebugLogLevel.INFO,
            )

            when {
                res == null -> {
                    matchLog("loadVideoByRule ${SOURCE_FIND_TIMEOUT_MS}ms 超时未解析出链接 → 失败处理", DebugLogLevel.WARN)
                    _video.value = null
                    onPlaybackFailure(timeoutMessage())
                }
                res is Result.Error -> {
                    matchLog("loadVideoByRule 解析失败 error=${res.error.message}", DebugLogLevel.ERROR)
                    if (isCycaniAuthFailure(res.error)) {
                        _video.value = null
                        _error.value = CYCANI_EXPIRED_MESSAGE
                    } else {
                        _video.value = null
                        onPlaybackFailure("该数据源解析失败，请尝试其他数据源/线路")
                    }
                }
                res is Result.Success -> {
                    matchLog("loadVideoByRule 解析成功 url=${res.data.url.take(140)} headers=${res.data.headers.size} src=${res.data.sourceName}", DebugLogLevel.INFO)
                    if (isValidPlayUrl(res.data.url)) {
                        val resume = fetchResumePosition(episode.url)
                        commitVideo(episode, index, channelIndex, res.data, resume)
                        // 换源后同样把该源其余集数放入后台预匹配，保证后续切集瞬时
                        prefetchRemaining(episode.url)
                    } else {
                        _video.value = null
                        onPlaybackFailure(NO_LINK_MESSAGE, noLink = true)
                    }
                }
            }
        }
    }

    /**
     * 载入评论：
     * - 后端模式：走自建后端 /comments（可读可写，保持原行为）。
     * - 非后端模式：接弹弹play 开放弹幕网络的**作品短评**（只读）。
     *   此前这里展示的是 4 条写死的假评论，已移除。
     */
    private fun loadComments() {
        if (BackendPrefs.isBackendMode()) {
            _commentsFromDandanplay.value = false
            _commentsHasMore.value = false
            val animeId = detailUrl.toLongOrNull()
            viewModelScope.launch(Dispatchers.IO) {
                val list = runCatching {
                    BackendClient.api.comments(animeId = animeId, detailUrl = null)
                        .data?.records.orEmpty()
                        .mapNotNull { it.toComment() }
                }.getOrDefault(emptyList())
                _comments.value = list
            }
            return
        }

        val title = _anime.value?.title.orEmpty()
        if (title.isBlank()) {
            _comments.value = emptyList()
            _commentsFromDandanplay.value = true
            _commentsError.value = "暂无番剧信息，无法加载短评"
            return
        }
        _commentsFromDandanplay.value = true
        _commentsLoading.value = true
        _commentsError.value = null
        _commentsHasMore.value = false
        commentBangumiId = ""
        commentNextPage = 0

        viewModelScope.launch(Dispatchers.IO) {
            // 优先直接用 URL 里的 bangumiId（弹弹play 源）；其次复用弹幕反查结果；
            // 最后才按标题搜索，避免重复请求。
            val bangumiId = DandanplayCommentRepository.extractBangumiId(detailUrl, initialEpisodeUrl)
                ?: _danmakuMatch.value?.bangumiId?.takeIf { it.isNotBlank() }
                ?: DandanplayCommentRepository.resolveBangumiId(title)

            if (bangumiId.isNullOrBlank()) {
                _comments.value = emptyList()
                _commentsError.value = "弹弹play 暂无《$title》的短评"
                _commentsLoading.value = false
                AppLog.i(AppLogCategory.RESOURCE, "PlayerVM", "短评：未找到作品 bangumiId title=$title")
                return@launch
            }

            commentBangumiId = bangumiId
            val page = DandanplayCommentRepository.loadPage(bangumiId, 0)
            if (page == null) {
                _comments.value = emptyList()
                _commentsError.value = "短评加载失败，点击重试"
                AppLog.w(AppLogCategory.RESOURCE, "PlayerVM", "短评加载失败 bangumiId=$bangumiId")
            } else {
                _comments.value = page.comments
                    .filter { it.text.isNotBlank() }
                    .map { it.toDomainComment() }
                _commentsHasMore.value = page.hasMore
                commentNextPage = page.nextPage
                _commentsError.value = if (_comments.value.isEmpty()) "这部作品还没有短评" else null
                AppLog.i(
                    AppLogCategory.RESOURCE,
                    "PlayerVM",
                    "短评加载成功 bangumiId=$bangumiId 本页=${_comments.value.size} hasMore=${page.hasMore}",
                )
            }
            _commentsLoading.value = false
        }
    }

    /** 下拉刷新 / 错误重试：重新走第一页（清掉标题缓存，避免反查结果过期）。 */
    fun refreshComments() {
        DandanplayCommentRepository.clearCache()
        loadComments()
    }

    /** 加载下一页短评；失败时保留已有列表，只记日志，不弹错误覆盖内容。 */
    fun loadMoreComments() {
        if (BackendPrefs.isBackendMode()) return
        if (!_commentsHasMore.value || _commentsLoadingMore.value || _commentsLoading.value) return
        val id = commentBangumiId
        if (id.isBlank()) return
        _commentsLoadingMore.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val page = DandanplayCommentRepository.loadPage(id, commentNextPage)
            if (page == null) {
                AppLog.w(AppLogCategory.RESOURCE, "PlayerVM", "短评翻页失败 bangumiId=$id page=$commentNextPage")
            } else {
                val existing = _comments.value.mapTo(HashSet()) { it.id }
                val fresh = page.comments
                    .filter { it.text.isNotBlank() }
                    .map { it.toDomainComment() }
                    .filter { it.id !in existing }
                _comments.value = _comments.value + fresh
                _commentsHasMore.value = page.hasMore
                commentNextPage = page.nextPage
                AppLog.i(
                    AppLogCategory.RESOURCE,
                    "PlayerVM",
                    "短评翻页 bangumiId=$id page=${page.nextPage - 1} 新增=${fresh.size} hasMore=${page.hasMore}",
                )
            }
            _commentsLoadingMore.value = false
        }
    }

    /** 用户发表评论：仅后端模式可写。弹弹play 短评是只读接口，直接拦截避免假评论混入。 */
    fun addComment(text: String) {
        val content = text.trim()
        if (content.isBlank()) return
        if (_commentsFromDandanplay.value) return
        if (BackendPrefs.isBackendMode() && BackendPrefs.isLoggedIn) {
            viewModelScope.launch(Dispatchers.IO) {
                val created = runCatching {
                    BackendClient.api.createComment(
                        CommentRequestDTO(
                            animeId = detailUrl.toLongOrNull(),
                            detailUrl = null,
                            content = content,
                        ),
                    ).data?.toComment()
                }.getOrNull()
                _comments.value = listOf(created ?: localComment(content)) + _comments.value
            }
        } else {
            _comments.value = listOf(localComment(content)) + _comments.value
        }
    }

    /**
     * 发送弹幕（需「后端模式 + 已登录」，弹幕落在自建后端 /api/v1/danmaku）。
     *
     * @param text 弹幕内容
     * @param positionMs 当前播放进度（毫秒），用于确定弹幕出现的时间点
     * @param mode 1 滚动 / 4 底部 / 5 顶部
     * @param colorHex 颜色 `#RRGGBB`
     * @return null = 发送成功；否则为可直接提示用户的错误文案
     */
    suspend fun sendDanmaku(
        text: String,
        positionMs: Long,
        mode: Int = 1,
        colorHex: String = "#FFFFFF",
    ): String? {
        val content = text.trim()
        if (content.isBlank()) return "弹幕内容不能为空"
        if (!BackendPrefs.isBackendMode()) return "仅后端模式支持发送弹幕"
        if (!BackendPrefs.isLoggedIn) return "登录后才能发送弹幕"
        val animeId = detailUrl.toLongOrNull()
        if (animeId == null) return "当前番剧未关联站内 ID，无法发送弹幕"
        val timeSec = positionMs / 1000.0
        // 当前集地址：按集归属弹幕，避免与同番其它集串在一起。
        val episodeDetailUrl = _video.value?.episodeUrl
        return withContext(Dispatchers.IO) {
            val resp = runCatching {
                BackendClient.api.sendDanmaku(
                    DanmakuRequestDTO(
                        animeId = animeId,
                        detailUrl = episodeDetailUrl,
                        time = timeSec,
                        mode = mode,
                        color = parseDanmakuColor(colorHex),
                        text = content,
                    ),
                )
            }.getOrNull()
            when {
                resp == null -> "弹幕发送失败"
                !resp.ok -> resp.message ?: "弹幕发送失败"
                else -> {
                    // 乐观插入：立刻出现在屏幕上，不必等下次重新拉取弹幕
                    _danmakuItems.value = _danmakuItems.value + DanmakuItem(
                        time = timeSec,
                        text = content,
                        color = colorHex,
                        mode = mode,
                    )
                    null
                }
            }
        }
    }

    /** `#RRGGBB` → 十进制 RGB（后端按十进制存储，白色为 16777215）。 */
    private fun parseDanmakuColor(hex: String): Int {
        val raw = hex.trim().removePrefix("#")
        return raw.toLongOrNull(16)?.toInt() ?: 16777215
    }

    private fun localComment(content: String) = Comment(
        id = "c_user_${System.currentTimeMillis()}",
        username = "我",
        avatarLabel = "我",
        content = content,
        likes = 0,
        timeText = "刚刚",
    )

    private fun CommentVO.toComment(): Comment? {
        val id = id ?: return null
        val text = content ?: return null
        return Comment(
            id = id,
            username = username ?: "匿名",
            avatarLabel = avatarLabel ?: (username?.firstOrNull()?.toString() ?: "匿"),
            content = text,
            likes = likes ?: 0,
            timeText = formatCommentTime(createdAt),
        )
    }

    /** 评论时间格式化：后端 createdAt 为毫秒时间戳 → 刚刚 / N 分钟前 / N 小时前 / N 天前。 */
    private fun formatCommentTime(createdAtMs: Long?): String {
        if (createdAtMs == null || createdAtMs <= 0) return "刚刚"
        val diff = System.currentTimeMillis() - createdAtMs
        return when {
            diff < 60_000 -> "刚刚"
            diff < 3_600_000 -> "${diff / 60_000} 分钟前"
            diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
            diff < 7 * 86_400_000 -> "${diff / 86_400_000} 天前"
            else -> "${diff / (7 * 86_400_000)} 周前"
        }
    }

}

/** 播放器需要的精简详情信息（避免 UI 直接依赖完整 AnimeDetail）。 */
data class AnimeDetailLite(
    val title: String,
    val img: String,
    val desc: String,
    val tags: List<String> = emptyList(),
    /** 来源标识（CSS 规则源 id / 内置源 id）。 */
    val sourceId: String = "",
    /** 来源名（如某个 CSS 规则源名称 / "次元城"），用于播放器"来源"展示。 */
    val sourceName: String = "",
    /** 来源图标 URL（CSS 规则源才有）。 */
    val iconUrl: String = "",
)

/** 已下载的离线集数（供在线播放页「已下载」分区直接离线播放）。 */
data class DownloadedEpisode(
    val episodeUrl: String,
    val episodeName: String,
    val filePath: String,
)
