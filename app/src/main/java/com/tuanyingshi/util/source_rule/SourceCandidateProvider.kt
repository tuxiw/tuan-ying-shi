package com.tuanyingshi.util.source_rule

import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.domain.model.SourceCandidate
import com.tuanyingshi.domain.model.SourceQueryState
import com.tuanyingshi.domain.model.SourceQueryStatus
import com.tuanyingshi.util.AppLog
import com.tuanyingshi.util.AppLogCategory
import com.tuanyingshi.util.PlaybackPrefs
import com.tuanyingshi.util.RuleLookupPrefs
import com.tuanyingshi.util.log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

private const val LOG_TAG = "SourceCandidate"

/**
 * 为一个番剧标题构建「所有可用 CSS 规则源」的候选列表（animeko MediaSelector 的 WEB 列）：
 * 每个 [SourceCandidate] = 一个源 + 它的全部线路（channels）。
 * 用于详情页「数据源」与播放器「换源」选择器——让用户可以像 animeko 那样，
 * 在同一部番的不同 CSS 源之间切换并挑选线路。
 */
object SourceCandidateProvider {
    /** 缓存与去重键：同标题但不同别名（「编辑查询请求」）的查询结果不同，必须分开缓存。 */
    private data class CacheKey(val title: String, val aliases: List<String>)

    private val cache = ConcurrentHashMap<CacheKey, Cached>()
    private data class Cached(
        val value: List<SourceCandidate>,
        val states: List<SourceQueryState>,
        val queried: Int,
        val total: Int,
    )

    /** 同键查询去重：查询进行中再次打开选择器，等待复用同一次查询而非并发重查。 */
    private val locks = ConcurrentHashMap<CacheKey, Mutex>()

    /**
     * 缓存策略：**进程内长期有效**（同一标题不重复搜索；「切换番剧」= 标题变化 = 自然重新搜索）。
     * 仅在用户主动刷新（刷新按钮 / 编辑查询请求）时通过 [invalidate] 失效。
     */
    /** 单源搜索+详情+取线路的超时（避免某个慢源/卡死的 WebView 拖垮整个选择器）。 */
    private const val PER_SOURCE_TIMEOUT_MS = 12_000L
    /** 同时并发查询的 CSS 源数量上限（避免一次性起太多 WebView 拖垮设备）。 */
    private const val BUILD_MAX_CONCURRENCY = 8

    /**
     * 为标题构建所有可用 CSS 源候选（animeko MediaSelector 的 WEB 列）。
     *
     * 设计要点（修复「换源/数据源选择器为空」）：
     * 1. **当前源兜底**：[current] 为详情/播放页已成功加载的源，已知可用，直接放入，
     *    保证选择器**至少**有 1 个源，不会因其它源全失败而显示「没有可用的 CSS 数据源」。
     * 2. **渐进式填充**：每搜到 1 个源就通过 [onUpdate] 立即回传，列表边搜边显示，
     *    不再等全部 17 个源跑完才一次性赋值（旧实现会卡在空列表很久）。
     * 3. **单源容错**：每个源用独立 try/catch + 超时包裹，单个源异常/卡死不影响其余源。
     * 4. **查询进度**：每个源的状态变化通过 [onProgress] 回传（已查询数/总数 + 各源状态），
     *    供「详细模式」展示「已查询 x/x 数据源」与逐源统计、验证警告。
     *
     * @param title 主搜索名
     * @param current 当前正在使用的源（已知可用）。为空表示当前非 CSS 源，仅依赖搜索补全。
     * @param aliases 次要搜索名（可选，与主搜索名一起传给各源搜索；源侧按匹配率取最优）。
     * @param onUpdate 每新增/刷新候选时回调（直接写入 StateFlow 即可），默认无操作。
     * @param onProgress 查询进度回调（states=全部源状态快照，queried=已完成数，total=总数）。
     * @return 全部候选（已按 tier 排序），供调用方直接使用。
     */
    suspend fun buildFor(
        title: String,
        current: SourceCandidate? = null,
        aliases: List<String> = emptyList(),
        onUpdate: (List<SourceCandidate>) -> Unit = {},
        onProgress: (states: List<SourceQueryState>, queried: Int, total: Int) -> Unit = { _, _, _ -> },
        /** 找到足够可用数据（当前源 + 至少 1 个可解析的 CSS 源）即结束扫描，避免慢源拖累（播放器自动换源用）。 */
        stopWhenEnough: Boolean = false,
        /**
         * v1.0.2：true = 非用户主动点击「换源」的自动触发（播放失败弹面板 / 自动换源 / 进播放页定位初始集）。
         * 使用 API 资源且「通用 → API 源自动查找 XPATH/CSS 资源」关闭时，直接跳过规则源扫描，
         * 只回放当前源作为兜底；手动触发（点换源、面板内刷新/重新查询）永远不受限制。
         */
        autoTrigger: Boolean = false,
    ): List<SourceCandidate> {
        if (autoTrigger && !RuleLookupPrefs.allowAutoRuleLookup()) {
            val fallback = current?.takeIf { it.sourceId.isNotBlank() && it.channels.isNotEmpty() }
                ?.let { listOf(it) } ?: emptyList()
            onUpdate(fallback)
            onProgress(emptyList(), 0, 0)
            "跳过自动规则源扫描：当前为 API 资源且用户未点击换源（可在通用设置开启）"
                .log(LOG_TAG, "buildFor")
            AppLog.i(AppLogCategory.RESOURCE, LOG_TAG, "跳过自动 XPATH/CSS 规则源扫描（当前 API 资源，未点击换源）")
            // 注意：不写缓存，避免之后手动点「换源」时命中这份只有当前源的残缺结果
            return fallback
        }
        if (title.isBlank()) {
            val fallback = current?.takeIf { it.sourceId.isNotBlank() && it.channels.isNotEmpty() }
                ?.let { listOf(it) } ?: emptyList()
            onUpdate(fallback)
            return fallback
        }
        val keywords = (listOf(title) + aliases).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val key = CacheKey(keywords.first(), keywords.drop(1))
        val lock = locks.computeIfAbsent(key) { Mutex() }
        return lock.withLock {
            // 命中缓存：直接回放候选与查询进度，不重新搜索（同番剧重复打开选择器零开销）
            cache[key]?.let { cached ->
                onUpdate(cached.value)
                onProgress(cached.states, cached.queried, cached.total)
                return@withLock cached.value
            }

        // 当前源优先放入：详情/播放页已加载成功，是「确定可用」的源
        val collected = mutableListOf<SourceCandidate>()
        current?.takeIf { it.sourceId.isNotBlank() && it.channels.isNotEmpty() }?.let {
            collected.add(it)
            "buildFor: 放入当前源 ${it.sourceName}(${it.sourceId}) 线路=${it.channels.size}".log(LOG_TAG, "buildFor")
        }
        onUpdate(collected.toList())

        val rules = SourceRuleRepository.getVisible().filter { RuleExecutor.supportsCurrentPlayer(it) }
        val tiers = rules.associate { it.id to (it.tier ?: Int.MAX_VALUE) }
        "buildFor: title=$title 候选源数=${rules.size} 已置当前源=${collected.size}".log(LOG_TAG, "buildFor")

        // 查询状态表：当前源直接记为成功，其余初始化为「查询中」
        val states = mutableListOf<SourceQueryState>()
        current?.takeIf { it.sourceId.isNotBlank() }?.let {
            states.add(
                SourceQueryState(
                    ruleId = it.sourceId,
                    name = it.sourceName,
                    iconUrl = it.iconUrl,
                    status = SourceQueryStatus.Ok,
                    episodeCount = it.channels.values.sumOf { ch -> ch.size },
                ),
            )
        }
        rules.filter { it.id != current?.sourceId }.forEach { rule ->
            states.add(SourceQueryState(rule.id, rule.name, rule.iconUrl))
        }
        var queried = if (current?.sourceId.isNullOrBlank()) 0 else 1
        val total = states.size
        /** 并发场景下保护 states / collected 的修改（多源协程同时回写状态）。 */
        val dataLock = Mutex()
        fun report() = onProgress(states.toList(), queried, total)
        report()

        suspend fun setState(ruleId: String, update: (SourceQueryState) -> SourceQueryState) {
            dataLock.withLock {
                val idx = states.indexOfFirst { it.ruleId == ruleId }
                if (idx >= 0) {
                    states[idx] = update(states[idx])
                    report()
                }
            }
        }

        // 已有足够数据即可结束的判定：当前源在 + 至少 1 个可解析 CSS 源（或没有当前源时至少 1 个）。
        // 满足即取消其余在途查询，实现「有数据就直接结束」，避免慢源/空源把选择器拖到几十秒。
        suspend fun enoughData(): Boolean = dataLock.withLock {
            (current != null && collected.size >= 2) || (current == null && collected.size >= 1)
        }

        val sem = Semaphore(BUILD_MAX_CONCURRENCY)
        lateinit var parentScope: CoroutineScope
        try {
            coroutineScope {
                parentScope = this
                // 当前源（已知可用）并行测速，回填延迟到状态快照
                val currentRule = rules.firstOrNull { it.id == current?.sourceId }
                if (currentRule != null) {
                    async(Dispatchers.IO) {
                        currentRule.pingTarget()?.let { (h, p) ->
                            measureLatency(h, p)?.let { ms ->
                                setState(currentRule.id) { it.copy(latencyMs = ms) }
                            }
                        }
                    }
                }
                rules.filter { it.id != current?.sourceId }.map { rule ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            // 并行测速：TCP 连接计时（不阻塞实际抓取），结果在成功后写入状态
                            val latencyDeferred = async(Dispatchers.IO) {
                                rule.pingTarget()?.let { (h, p) -> measureLatency(h, p) }
                            }
                            // 已在别处拿到足够数据 → 跳过本源查询
                            if (stopWhenEnough && enoughData()) return@withPermit
                            try {
                                withTimeout(PER_SOURCE_TIMEOUT_MS) {
                                    val entry = RuleExecutor.searchBestSubject(rule, keywords)
                                    if (entry == null) {
                                        if (RuleExecutor.consumeVerificationSkip(rule.id)) {
                                            setState(rule.id) { it.copy(status = SourceQueryStatus.SkippedVerify) }
                                        } else {
                                            "buildFor: [${rule.name}] 搜索无结果".log(LOG_TAG, "buildFor")
                                            markUnreachable(rule, ::setState, SourceQueryStatus.Empty)
                                        }
                                        return@withTimeout
                                    }
                                    val bean = RuleExecutor.getAnimeDetail(rule, entry.url)
                                    if (bean == null || bean.title.isBlank()) {
                                        if (RuleExecutor.consumeVerificationSkip(rule.id)) {
                                            setState(rule.id) { it.copy(status = SourceQueryStatus.SkippedVerify) }
                                        } else {
                                            "buildFor: [${rule.name}] 详情为空/标题为空，跳过".log(LOG_TAG, "buildFor")
                                            markUnreachable(rule, ::setState, SourceQueryStatus.Failed)
                                        }
                                        return@withTimeout
                                    }
                                    val detail = bean.toAnimeDetail()
                                        .copy(sourceId = rule.id, sourceName = rule.name, iconUrl = rule.iconUrl)
                                    if (detail.channels.isEmpty()) {
                                        "buildFor: [${rule.name}] 无线路，跳过".log(LOG_TAG, "buildFor")
                                        setState(rule.id) { it.copy(status = SourceQueryStatus.Empty) }
                                        return@withTimeout
                                    }
                                    // 加锁写入候选并取快照回传（与 setState 分开加锁，避免 Mutex 不可重入死锁）
                                    val snapshot = dataLock.withLock {
                                        collected.add(
                                            SourceCandidate(
                                                sourceId = detail.sourceId,
                                                sourceName = detail.sourceName,
                                                iconUrl = detail.iconUrl,
                                                channels = detail.channels,
                                                channelNames = detail.channelNames,
                                                detailUrl = entry.url,
                                                animeTitle = detail.title,
                                            ),
                                        )
                                        collected.toList()
                                    }
                                    onUpdate(snapshot)
                                    val latencyMs = latencyDeferred.await()
                                    setState(rule.id) {
                                        it.copy(
                                            status = SourceQueryStatus.Ok,
                                            episodeCount = detail.channels.values.sumOf { ch -> ch.size },
                                            latencyMs = latencyMs,
                                        )
                                    }
                                    "buildFor: [${rule.name}] +1 线路=${detail.channels.size}".log(LOG_TAG, "buildFor")
                                }
                            } catch (e: Exception) {
                                if (RuleExecutor.consumeVerificationSkip(rule.id)) {
                                    "buildFor: [${rule.name}] 需验证，按设置直接跳过".log(LOG_TAG, "buildFor")
                                    setState(rule.id) { it.copy(status = SourceQueryStatus.SkippedVerify) }
                                } else {
                                    "buildFor: [${rule.name}] 异常>${e.message}".log(LOG_TAG, "buildFor")
                                    markUnreachable(rule, ::setState, SourceQueryStatus.Failed)
                                }
                            } finally {
                                // 与状态快照同锁更新，避免并发协程自增丢失 / 进度与状态错位
                                dataLock.withLock {
                                    queried++
                                    report()
                                }
                                // 有数据即提前结束：取消其余在途查询
                                if (stopWhenEnough && enoughData()) parentScope.cancel()
                            }
                        }
                    }
                }.awaitAll()
            }
        } catch (_: CancellationException) {
            // 提前结束：把仍在「查询中/未查」的源标记为「已停止」，避免 UI 永久转圈
            dataLock.withLock {
                queried = total
                states.forEachIndexed { i, s ->
                    if (s.status == SourceQueryStatus.Querying || s.status == SourceQueryStatus.Pending) {
                        states[i] = s.copy(status = SourceQueryStatus.Stopped)
                    }
                }
                report()
            }
        }

        // 按 animeko MediaSourceTier 排序：tier 小者优先（与设置页顺序一致）
        val sorted = collected.sortedBy { tiers[it.sourceId] ?: Int.MAX_VALUE }
        // 空结果不缓存：可能是规则未就绪 / 网络异常导致的偶发空查，
        // 缓住会让选择器永远「秒空」；下次打开重新查询。
        if (sorted.isNotEmpty() && locks[key] === lock) {
            cache[key] = Cached(sorted, states.toList(), total, total)
        }
        onUpdate(sorted)
        onProgress(states.toList(), total, total)
        "buildFor: 完成 共 ${sorted.size} 个候选源".log(LOG_TAG, "buildFor")
        sorted
        }
    }

    /**
     * 查询无结果 / 失败时的统一收口：若该源启用了反爬，再做一次轻量探测，
     * 命中验证页则标为「需要处理验证」（详细模式显示橙色警告，对齐参考 UI 文案），
     * 否则按 [fallback]（Empty / Failed）标记。
     */
    private suspend fun markUnreachable(
        rule: SourceRule,
        setState: suspend (String, (SourceQueryState) -> SourceQueryState) -> Unit,
        fallback: SourceQueryStatus,
    ) {
        // 开启跳过验证时不再为该源发一次「探测验证页」请求（省一次完整网络往返）
        val status = if (!PlaybackPrefs.isSkipNeedsVerify() && rule.antiCrawler.enabled &&
            runCatching { ResourceVerifyChecker.needsVerification(rule) }.getOrDefault(false)
        ) {
            SourceQueryStatus.NeedsVerify
        } else {
            fallback
        }
        setState(rule.id) { it.copy(status = status) }
    }

    /**
     * 主动失效某个标题的缓存（强制刷新 / 编辑查询请求 / 切源成功后调用）。
     * 同时移除该标题下的别名缓存与去重锁，避免旧查询完成后把结果写回缓存。
     */
    fun invalidate(title: String) {
        val normalized = title.trim()
        cache.keys.removeIf { it.title == normalized }
        locks.keys.removeIf { it.title == normalized }
    }

    /** 清空全部候选缓存（切换播放资源 / 修改「自动查找规则资源」开关时调用）。 */
    fun invalidateAll() {
        cache.clear()
        locks.clear()
    }

    /**
     * 构建「当前已加载源」兜底候选，供详情页 / 播放页换源选择器共用。
     * 仅当 [sourceId] 非空且 [channels] 有选集时返回候选，保证选择器至少有 1 个可用源。
     */
    fun currentCandidate(
        sourceId: String,
        sourceName: String,
        iconUrl: String,
        channels: Map<Int, List<Episode>>,
        channelNames: List<String>,
        animeTitle: String,
        detailUrl: String = "",
    ): SourceCandidate? = sourceId.takeIf { it.isNotBlank() && channels.isNotEmpty() }?.let {
        SourceCandidate(
            sourceId = it,
            sourceName = sourceName,
            iconUrl = iconUrl,
            channels = channels,
            channelNames = channelNames,
            detailUrl = detailUrl,
            animeTitle = animeTitle,
        )
    }

    /**
     * 从规则里挑一个可用的搜索/根 URL，提取 host + 端口，用于延迟探测。
     * 优先 searchUrl → xpath.searchUrl → apiSearch.url → baseUrl，去掉模板占位符后解析。
     * 端口：URL 显式带端口用显式值；否则 https→443、http→80。
     */
    private fun SourceRule.pingTarget(): Pair<String, Int>? {
        val raw = search.searchUrl.takeIf { it.isNotBlank() }
            ?: xpath.searchUrl.takeIf { it.isNotBlank() }
            ?: apiSearch.url.takeIf { it.isNotBlank() }
            ?: search.baseUrl.takeIf { it.isNotBlank() }
            ?: xpath.baseUrl.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val cleaned = raw.replace("{keyword}", "").replace("@keyword", "")
            val u = URI(cleaned)
            val host = u.host ?: return@runCatching null
            val port = if (u.port != -1) u.port else if (u.scheme.equals("http", true)) 80 else 443
            host to port
        }.getOrNull()
    }

    /**
     * TCP 连接计时（ms）：建立到 host:port 的 TCP 握手耗时，作为「线路延迟」的近似指标。
     * 不依赖 TLS/HTTP 应用层，对 Cloudflare 等反爬站点也能反映真实网络往返；1.5s 超时。
     */
    private suspend fun measureLatency(host: String, port: Int): Long? = runCatching {
        val start = System.nanoTime()
        Socket().use { sock -> sock.connect(InetSocketAddress(host, port), 1500) }
        (System.nanoTime() - start) / 1_000_000L
    }.getOrNull()
}
