package com.tuanyingshi.ui.download

import android.content.Context
import com.tuanyingshi.data.local.entity.DownloadEntity
import com.tuanyingshi.data.repository.DownloadRepository
import com.tuanyingshi.domain.model.AnimeDetail
import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.domain.repository.AnimeRepository
import com.tuanyingshi.download.Progress
import com.tuanyingshi.download.State
import com.tuanyingshi.download.core.DownloadConfig
import com.tuanyingshi.download.core.DownloadParam
import com.tuanyingshi.download.download
import com.tuanyingshi.download.concurrent.ConfigurableDownloadQueue
import com.tuanyingshi.data.remote.parse.DandanplaySource
import com.tuanyingshi.data.remote.parse.RuleBasedAnimeSource
import com.tuanyingshi.util.DownloadNotifier
import com.tuanyingshi.util.DownloadPrefs
import com.tuanyingshi.util.LocalScanPrefs
import com.tuanyingshi.util.LocalVideoScanResult
import com.tuanyingshi.util.LocalVideoScanner
import com.tuanyingshi.util.source_rule.SourceRuleRepository
import com.tuanyingshi.util.Result
import com.tuanyingshi.util.Resource
import com.tuanyingshi.util.SourceHolder
import com.tuanyingshi.util.resolveDownloadDir
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class DownloadState { QUEUED, DOWNLOADING, DONE, FAILED, PAUSED }

data class DownloadItemUi(
    val detailUrl: String,
    val episodeUrl: String,
    val animeTitle: String,
    val animeImg: String = "",
    val episodeName: String,
    val savePath: String,
    val saveName: String,
    val status: DownloadState,
    val progress: Int,
    val speed: String = "",
)

/**
 * 下载分组（同一番剧 = 同一 detailUrl 的全部集数）。
 * 用于「我的下载」首页按番剧聚合展示，点进组页查看每集进度。
 */
/** 下载位置迁移结果：moved=已搬移，already=目标已存在（视为已迁移），failed=失败（保留旧路径，仍可播放）。 */
data class MigrateResult(
    val moved: Int = 0,
    val already: Int = 0,
    val failed: Int = 0,
) {
    val total: Int get() = moved + already + failed
}

/** 扫描导入结果：导入只写入下载索引，不复制/移动/删除用户原文件。 */
data class LocalImportResult(
    val importedCount: Int = 0,
    val groupCount: Int = 0,
    val firstDetailUrl: String? = null,
    val needsPermission: Boolean = false,
)

data class DownloadGroupUi(
    val detailUrl: String,
    val animeTitle: String,
    val animeImg: String,
    val items: List<DownloadItemUi>,
) {
    val total: Int get() = items.size
    val doneCount: Int get() = items.count { it.status == DownloadState.DONE }
    val failedCount: Int get() = items.count {
        it.status == DownloadState.FAILED || it.status == DownloadState.PAUSED
    }
    val activeCount: Int get() = items.count {
        it.status == DownloadState.QUEUED || it.status == DownloadState.DOWNLOADING
    }
    val overallProgress: Int
        get() = if (total == 0) 0 else items.sumOf { it.progress } / total
    val allDone: Boolean get() = activeCount == 0 && doneCount == total && total > 0
}

/**
 * 下载管理器（对标 LaQoo）：持有独立 CoroutineScope，负责
 * 1) 调用数据源解析真实 m3u8 直链（getVideoData，与播放器同源）；
 * 2) 委托 download 模块执行 m3u8 分片下载与合并；
 * 3) 通过 StateFlow 实时暴露下载列表（进度/状态），并持久化到 Room；
 * 4) 按 detailUrl 聚合成「番剧组」，供分组 UI 展示；
 * 5) 启动时 reconcile 数据库记录，修复「下载完成后概率找不到番剧」的脏状态。
 */
@Singleton
class DownloadManager @Inject constructor(
    private val animeRepository: AnimeRepository,
    private val downloadRepository: DownloadRepository,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _items = MutableStateFlow<List<DownloadItemUi>>(emptyList())
    val items: StateFlow<List<DownloadItemUi>> = _items

    private val _groups = MutableStateFlow<List<DownloadGroupUi>>(emptyList())
    val groups: StateFlow<List<DownloadGroupUi>> = _groups

    /** 全部下载任务的实时总速度（字节/秒），由各任务 [com.tuanyingshi.download.core.DownloadTask.speed] 汇总。 */
    private val _totalSpeedBps = MutableStateFlow(0L)
    val totalSpeedBps: StateFlow<Long> = _totalSpeedBps
    private val speedSamples = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** episodeUrl → 当前任务，重试时先 stop 旧任务，避免 Tag(=url) 相同的旧任务被队列复用。 */
    private val runningTasks = java.util.concurrent.ConcurrentHashMap<String, com.tuanyingshi.download.core.DownloadTask>()

    private fun updateSpeed(episodeUrl: String, bps: Long) {
        if (bps > 0L) speedSamples[episodeUrl] = bps else speedSamples.remove(episodeUrl)
        _totalSpeedBps.value = speedSamples.values.sum()
        _items.update { list -> list.map {
            if (it.episodeUrl == episodeUrl) it.copy(speed = formatSpeed(bps)) else it
        } }
    }

    init {
        // 启动时把数据库里的下载记录 reconcile 后载入列表，修复中断/脏数据导致的「找不到番剧」
        scope.launch { reconcileFromDb() }
    }

    // ── 对外 API ────────────────────────────────────────────────────────────

    /** 批量把选中的集数加入下载队列（解析 m3u8 → 交给 download 模块）。 */
    suspend fun enqueue(
        animeTitle: String,
        episodes: List<Episode>,
        detailUrl: String,
        animeImg: String = "",
    ) {
        val dir = resolveDownloadDir(context)
        episodes.forEach { ep ->
            downloadOne(animeTitle, ep.name, ep.url, detailUrl, animeImg, dir)
        }
        DownloadNotifier.notifyQueued(context, animeTitle, episodes.size)
    }

    /** 重新下载单集（先清除旧记录与文件，再走一遍下载流程）。 */
    fun retry(item: DownloadItemUi) {
        // 旧 task 的 tag 就是 episodeUrl，队列遇到相同 tag 会返回旧对象；先 stop 并清映射，
        // 否则重试会「重试了个已失败的任务」，批量重试时尤其明显。
        runningTasks.remove(item.episodeUrl)?.let { runCatching { it.stop() } }
        speedSamples.remove(item.episodeUrl)
        _totalSpeedBps.value = speedSamples.values.sum()
        remove(item)
        scope.launch {
            val dir = resolveDownloadDir(context)
            downloadOne(item.animeTitle, item.episodeName, item.episodeUrl, item.detailUrl, item.animeImg, dir)
        }
    }

    /** 批量重试失败 / 暂停的下载项；detailUrl 非空时只重试该番剧组。 */
    fun retryFailed(detailUrl: String? = null) {
        _items.value
            .filter {
                (it.status == DownloadState.FAILED || it.status == DownloadState.PAUSED) &&
                    (detailUrl == null || it.detailUrl == detailUrl)
            }
            .forEach { retry(it) }
    }

    /** 删除一条下载（同时删除磁盘文件与数据库记录；扫描导入项只删记录，保留用户原文件）。 */
    fun remove(item: DownloadItemUi) {
        if (!isLocalScanUrl(item.episodeUrl)) {
            val file = resolvePlayFile(context, item)
            if (file?.exists() == true) file.delete()
        }
        scope.launch { runCatching { downloadRepository.delete(item.episodeUrl) } }
        _items.update { it.filter { i -> i.episodeUrl != item.episodeUrl } }
        speedSamples.remove(item.episodeUrl)
        _totalSpeedBps.value = speedSamples.values.sum()
        syncGroups()
        if (isLocalScanUrl(item.episodeUrl)) dismissCurrentLocalScan()
    }

    /** 删除整个番剧组（所有集 + 文件 + 数据库记录；扫描导入组只删记录，保留用户原文件）。 */
    fun removeGroup(detailUrl: String) {
        if (!isLocalScanUrl(detailUrl)) {
            _items.value.filter { it.detailUrl == detailUrl }.forEach { item ->
                val file = resolvePlayFile(context, item)
                if (file?.exists() == true) file.delete()
            }
        }
        scope.launch { runCatching { downloadRepository.deleteByDetailUrl(detailUrl) } }
        _items.update { it.filter { i -> i.detailUrl != detailUrl } }
        syncGroups()
        if (isLocalScanUrl(detailUrl)) dismissCurrentLocalScan()
    }

    /** 清空已完成的下载（文件 + 记录；扫描导入项只删记录，保留用户原文件）。 */
    fun clearFinished() {
        _items.value
            .filter { it.status == DownloadState.DONE || it.status == DownloadState.FAILED }
            .forEach { item ->
                if (!isLocalScanUrl(item.episodeUrl)) {
                    val file = resolvePlayFile(context, item)
                    if (file?.exists() == true) file.delete()
                }
                scope.launch { runCatching { downloadRepository.delete(item.episodeUrl) } }
            }
        _items.update { it.filter { i -> i.status != DownloadState.DONE && i.status != DownloadState.FAILED } }
        syncGroups()
        dismissCurrentLocalScan()
    }

    /**
     * 解析某条下载对应的本地文件（容错）：先按记录的 savePath/saveName 找，
     * 找不到再回退到当前下载目录按 saveName 查找，避免「切换下载位置后找不到文件」。
     */
    fun resolvePlayFile(context: Context, item: DownloadItemUi): File? {
        val exact = File(item.savePath, item.saveName)
        if (exact.exists() && exact.length() > 0) return exact
        // 扫描导入项必须精确匹配原路径，避免文件被删后误播根目录下的同名文件
        if (isLocalScanUrl(item.episodeUrl)) return null
        val fallback = File(resolveDownloadDir(context), item.saveName)
        if (fallback.exists() && fallback.length() > 0) return fallback
        return null
    }

    /**
     * 把已下载完成的文件从旧目录迁移到新目录，并更新数据库 save_path。
     *
     * 只在用户确认迁移时调用；不迁移时文件留在旧目录、记录 savePath 不变，
     * 播放仍按 savePath 定位，完全不受影响（新旧下载可并存）。
     * 迁移采用 copy → 校验长度 → delete 源文件：跨存储卷 rename 不可靠；
     * 目标已存在同名文件则跳过覆盖，仅更新记录路径（视为已迁移），避免丢数据。
     *
     * @param targetDir 新的下载目录（由 resolveDownloadDir 解析）
     */
    suspend fun migrateDownloads(targetDir: File): MigrateResult {
        var moved = 0
        var already = 0
        var failed = 0
        // 扫描导入的文件属于用户放在下载目录里的原始资源，不参与迁移
        val done = _items.value.filter {
            it.status == DownloadState.DONE && !isLocalScanUrl(it.episodeUrl)
        }
        if (done.isEmpty() || !targetDir.exists()) return MigrateResult()
        for (item in done) {
            // 用容错解析定位源文件：可能位于记录的 savePath，或此前的回退目录
            val source = resolvePlayFile(context, item)
            val dest = File(targetDir, item.saveName)
            try {
                when {
                    // 目标已存在且有效：不覆盖，只把记录指向新目录
                    dest.exists() && dest.length() > 0 -> already++
                    source == null -> failed++
                    else -> {
                        source.copyTo(dest, overwrite = false)
                        if (dest.length() == source.length()) {
                            source.delete()
                            moved++
                        } else {
                            dest.delete()
                            failed++
                        }
                    }
                }
                // 文件已在目标目录（或目标已有有效副本）→ 更新记录路径，保证统一由新目录管理
                if (dest.exists() && dest.length() > 0) {
                    downloadRepository.updateSavePath(item.episodeUrl, targetDir.absolutePath)
                }
            } catch (_: Exception) {
                // 单个文件失败不影响其它集；保留旧 savePath，仍可从旧位置播放
                runCatching {
                    if (dest.exists() && (source == null || dest.length() != source.length())) dest.delete()
                }
                failed++
            }
        }
        // 重新收敛内存列表：savePath 用数据库最新值，保证 UI / 播放定位即时生效
        reconcileFromDb()
        return MigrateResult(moved, already, failed)
    }

    /**
     * 检测下载位置中尚未纳入「我的下载」的番剧视频（含子目录，如 Download/MP4）。
     * 纯只读扫描：不会移动、复制或删除任何用户文件。
     */
    suspend fun checkLocalVideos(): LocalVideoScanResult = withContext(Dispatchers.IO) {
        runCatching {
            val knownPaths = buildSet<String> {
                downloadRepository.getAll().forEach { add(File(it.savePath, it.saveName).absolutePath) }
                _items.value.forEach { add(File(it.savePath, it.saveName).absolutePath) }
            }
            LocalVideoScanner.scanDownloadDir(context, knownPaths)
        }.getOrDefault(LocalVideoScanResult())
    }

    /** 用户主动移除扫描导入项后，忽略当前这批文件的重复提示（新增文件时仍会再提示）。 */
    private fun dismissCurrentLocalScan() {
        scope.launch {
            runCatching {
                val scan = checkLocalVideos()
                if (!scan.isEmpty) LocalScanPrefs.markDismissed(scan.fingerprint)
            }
        }
    }

    /**
     * 把扫描到的番剧视频导入「我的下载」索引，以 DONE 状态展示并可本地播放/按番剧分集切换。
     * 导入项使用 [LOCAL_SCAN_PREFIX] 标识：删除/清空/迁移时只移除索引，不动用户原文件。
     */
    suspend fun importLocalVideos(): LocalImportResult = withContext(Dispatchers.IO) {
        val scan = checkLocalVideos()
        if (scan.needsPermission) return@withContext LocalImportResult(needsPermission = true)
        if (scan.isEmpty) return@withContext LocalImportResult()

        val rows = scan.videos.map { video ->
            DownloadItemUi(
                detailUrl = "$LOCAL_SCAN_PREFIX${video.animeTitle}",
                episodeUrl = "$LOCAL_SCAN_PREFIX${video.absolutePath}",
                animeTitle = video.animeTitle,
                animeImg = "",
                episodeName = video.episodeName,
                savePath = video.parentDir,
                saveName = video.fileName,
                status = DownloadState.DONE,
                progress = 100,
            )
        }
        rows.forEach { runCatching { downloadRepository.upsert(it.toEntity(STATUS_DONE)) } }
        LocalScanPrefs.clearDismissed()
        reconcileFromDb()
        LocalImportResult(
            importedCount = rows.size,
            groupCount = rows.map { it.detailUrl }.distinct().size,
            firstDetailUrl = rows.firstOrNull()?.detailUrl,
        )
    }

    // ── 内部实现 ──────────────────────────────────────────────────────────────

    /**
     * 启动时从数据库读取全部记录并 reconcile：
     * - DONE 但文件丢失 → 标记 FAILED（可展示/删除，避免「点开找不到」）；
     * - 上次被中断（QUEUED/DOWNLOADING）→ 文件完整则恢复为 DONE，否则 FAILED。
     * 这样无论 App 是否被强杀，重启后下载记录都与磁盘真实状态一致。
     */
    private suspend fun reconcileFromDb() {
        runCatching {
            val rows = downloadRepository.getAll()
            val reconciled = rows.mapNotNull { entity ->
                val file = File(entity.savePath, entity.saveName)
                val exists = file.exists() && file.length() > 0
                when {
                    entity.status == STATUS_DONE && !exists -> {
                        downloadRepository.updateStatus(entity.episodeUrl, STATUS_FAILED, 0)
                        entity.toUi(DownloadState.FAILED)
                    }
                    entity.status == STATUS_QUEUED || entity.status == STATUS_DOWNLOADING -> {
                        if (exists) {
                            downloadRepository.updateStatus(entity.episodeUrl, STATUS_DONE, 100)
                            entity.toUi(DownloadState.DONE)
                        } else {
                            downloadRepository.updateStatus(entity.episodeUrl, STATUS_FAILED, 0)
                            entity.toUi(DownloadState.FAILED)
                        }
                    }
                    else -> entity.toUi()
                }
            }
            _items.value = reconciled
            syncGroups()
        }
    }

    private suspend fun downloadOne(
        animeTitle: String,
        episodeName: String,
        episodeUrl: String,
        detailUrl: String,
        animeImg: String,
        dir: File,
    ) {
        // 去重：内存中已存在，或数据库里已下载完成的跳过
        if (_items.value.any { it.episodeUrl == episodeUrl }) return
        if (downloadRepository.getByEpisode(episodeUrl)?.status == STATUS_DONE) return

        // 非 API（CSS/外部资源）源：必须「钉死」到具体的规则源解析，否则走聚合源会对全部
        // 规则源并发重匹配，且失败时静默返回空直链，导致下载任务拿到空 URL 一直卡在「排队/下载中」。
        // 内置 API 源与 dandanplay:// 选集（番剧信息来自弹弹play、视频借播放资源）不钉死，走默认 getVideoData。
        val pinnedRuleId = computePinnedRuleId()
        val res = if (pinnedRuleId != null) {
            animeRepository.getVideoDataByRule(pinnedRuleId, episodeUrl)
        } else {
            animeRepository.getVideoData(episodeUrl, SourceHolder.currentSourceMode)
        }
        val web = when (res) {
            is Result.Success -> res.data
            is Result.Error -> {
                val failed = DownloadItemUi(
                    detailUrl = detailUrl,
                    episodeUrl = episodeUrl,
                    animeTitle = animeTitle,
                    animeImg = animeImg,
                    episodeName = episodeName,
                    savePath = dir.absolutePath,
                    saveName = "${makeSafeFileName("$animeTitle - $episodeName")}.ts",
                    status = DownloadState.FAILED,
                    progress = 0,
                )
                addItem(failed)
                downloadRepository.upsert(failed.toEntity(STATUS_FAILED))
                return
            }
        }
        // 空直链：非 API 源解析未命中时的常见结果。必须显式判空并标记失败，
        // 否则空串会被当作下载地址交给下载库（Retrofit 落到假域名），表现为一直「下载中/排队」。
        if (web.url.isBlank()) {
            val failed = DownloadItemUi(
                detailUrl = detailUrl,
                episodeUrl = episodeUrl,
                animeTitle = animeTitle,
                animeImg = animeImg,
                episodeName = episodeName,
                savePath = dir.absolutePath,
                saveName = "${makeSafeFileName("$animeTitle - $episodeName")}.ts",
                status = DownloadState.FAILED,
                progress = 0,
            )
            addItem(failed)
            downloadRepository.upsert(failed.toEntity(STATUS_FAILED))
            return
        }

        val saveName = "${makeSafeFileName("$animeTitle - $episodeName")}.ts"
        val item = DownloadItemUi(
            detailUrl = detailUrl,
            episodeUrl = episodeUrl,
            animeTitle = animeTitle,
            animeImg = animeImg,
            episodeName = episodeName,
            savePath = dir.absolutePath,
            saveName = saveName,
            status = DownloadState.QUEUED,
            progress = 0,
        )
        addItem(item)
        downloadRepository.upsert(item.toEntity(STATUS_DOWNLOADING))

        // download 扩展在 CoroutineScope 上创建任务；m3u8 由 download 模块内部判断
        // 关键修复：把视频直链附带的请求头（Referer/User-Agent 等）透传给下载库，
        // 否则 CDN 会因缺少防盗链头返回 403，导致下载失败。
        // rangeCurrency = 单任务线程数：普通视频按 Range 分片并发、m3u8 并发拉 ts；
        // 源站不支持 Range 时下载库会自动退化为单线程。
        val config = DownloadConfig(
            queue = ConfigurableDownloadQueue,
            customHeader = web.headers,
            rangeCurrency = DownloadPrefs.getThreadPerTask(),
        )
        val task = scope.download(DownloadParam(web.url, saveName, dir.absolutePath), config)
        runningTasks[episodeUrl] = task

        // 实时速度：download 模块的 DownloadTask.speed() 已按 1s 窗口统计已下载字节增量，
        // 这里采集后同时更新单项与总速度（MB/s、KB/s 由 formatSpeed 格式化）。
        scope.launch {
            runCatching {
                task.speed(1000).collect { bps -> updateSpeed(episodeUrl, bps) }
            }
        }

        // 实时进度（m3u8 的 progress 以 已下载分片数 / 总分片数 计百分比）
        // finished 在任务进入终态后置位，避免进度收集器把已完成的 DONE 状态覆盖回 DOWNLOADING，
        // 否则同一会话内界面会一直停在「下载中」，导致组详情页的播放按钮不显示。
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        scope.launch {
            runCatching {
                var lastShownPercent = -1
                task.progress().collect { p ->
                    val percent = if (p.totalSize > 0) ((p.downloadSize * 100) / p.totalSize).toInt() else 0
                    updateItem(episodeUrl) {
                        it.copy(
                            progress = percent,
                            status = if (finished.get()) it.status else DownloadState.DOWNLOADING,
                        )
                    }
                    if (percent != lastShownPercent) {
                        lastShownPercent = percent
                        DownloadNotifier.notifyProgress(context, animeTitle, episodeName, percent)
                    }
                }
            }
        }
        // 状态变化（排队/下载中/完成/失败）
        scope.launch {
            runCatching {
                task.state().collect { s ->
                    val isTerminal = s is State.Succeed || s is State.Failed || s is State.Stopped
                    if (isTerminal) {
                        finished.set(true)
                        speedSamples.remove(episodeUrl)
                        _totalSpeedBps.value = speedSamples.values.sum()
                        runningTasks.remove(episodeUrl)
                    }
                    val st = when (s) {
                        is State.Waiting, is State.Downloading -> DownloadState.DOWNLOADING
                        is State.Succeed -> DownloadState.DONE
                        is State.Failed -> DownloadState.FAILED
                        is State.Stopped -> DownloadState.PAUSED
                        else -> DownloadState.QUEUED
                    }
                    // 先落库再更新内存状态流：播放页监听 items 收到 DONE 时会立即查库刷新
                    // 「已下载」列表，必须保证此刻数据库已是最新状态，否则会读到旧记录。
                    when (s) {
                        is State.Succeed -> {
                            downloadRepository.updateStatus(episodeUrl, STATUS_DONE, 100)
                            DownloadNotifier.notifyDone(context, animeTitle, episodeName)
                        }
                        is State.Failed -> {
                            downloadRepository.updateStatus(episodeUrl, STATUS_FAILED, 0)
                            DownloadNotifier.notifyFailed(context, animeTitle, episodeName)
                        }
                        else -> Unit
                    }
                    updateItem(episodeUrl) {
                        it.copy(status = st, speed = if (isTerminal) "" else it.speed)
                    }
                }
            }
        }
        task.start()
    }

    private fun addItem(item: DownloadItemUi) = _items.update { it + item }.also { syncGroups() }

    /**
     * 计算当前下载应「钉死」的规则源 id（对齐 PlayerViewModel.loadVideo 的同源切集优化）：
     * - 当前选中的是具体某条 CSS 规则源（资源源 id 形如 `rule_<id>`）→ 返回其 ruleId，
     *   走 [AnimeRepository.getVideoDataByRule] 单源解析，避免聚合源对全部规则并发重匹配、且静默返回空直链；
     * - 当前是内置 API 源 → 返回 null，走默认 [AnimeRepository.getVideoData]（内置解析器）。
     */
    private fun computePinnedRuleId(): String? {
        val id = SourceHolder.currentSourceId
        val ruleId = id.removePrefix("rule_")
        if (ruleId == id) return null // 非规则源（内置 API 源），不钉死
        return ruleId.takeIf { SourceRuleRepository.getById(it) != null }
    }

    private fun updateItem(episodeUrl: String, transform: (DownloadItemUi) -> DownloadItemUi) {
        _items.update { list -> list.map { if (it.episodeUrl == episodeUrl) transform(it) else it } }
        syncGroups()
    }

    /** 由扁平列表按 detailUrl 聚合成分组列表（保持番剧首次出现顺序）。 */
    private fun syncGroups() {
        val map = LinkedHashMap<String, MutableList<DownloadItemUi>>()
        for (item in _items.value) {
            map.getOrPut(item.detailUrl) { mutableListOf() }.add(item)
        }
        val groups = map.map { (detailUrl, list) ->
            val head = list.first()
            // 同一番剧的多个集数下载完成后按集号重排（解析不到集号的排末尾）。
            // 排序放在分组聚合处，组列表 / 组详情 / 本地播放器的同组列表会一起生效。
            val sorted = list.sortedWith(
                compareBy<DownloadItemUi> { parseEpisodeNumber(it.episodeName) == null }
                    .thenBy { parseEpisodeNumber(it.episodeName) ?: Int.MAX_VALUE }
                    .thenBy { it.episodeUrl },
            )
            DownloadGroupUi(
                detailUrl = detailUrl,
                animeTitle = head.animeTitle,
                animeImg = head.animeImg,
                items = sorted,
            )
        }
        _groups.value = groups
        // 封面为空的老记录（anime_img 列在该字段加入前下载）：按需从源站补拉一次
        groups.forEach { g -> if (g.animeImg.isBlank()) enrichCoverIfNeeded(g.detailUrl) }
    }

    /**
     * 为封面缺失的番剧组补拉封面：仅当组内任一集 animeImg 为空时触发，
     * 且同一 detailUrl 在进程内只补拉一次，避免反复请求。成功后写回内存与数据库，
     * 让「我的下载」与「组详情」两处都能展示封面（无需重新下载）。
     */
    private val enrichingCovers = mutableSetOf<String>()
    private fun enrichCoverIfNeeded(detailUrl: String) {
        if (detailUrl.isBlank() || isLocalScanUrl(detailUrl)) return
        if (!_items.value.any { it.detailUrl == detailUrl && it.animeImg.isBlank() }) return
        if (!enrichingCovers.add(detailUrl)) return
        scope.launch {
            runCatching {
                val res = animeRepository.getAnimeDetail(detailUrl, SourceHolder.currentSourceMode)
                val img = (res as? Resource.Success)?.data?.img?.takeIf { it.isNotBlank() } ?: return@runCatching
                _items.update { list -> list.map { if (it.detailUrl == detailUrl) it.copy(animeImg = img) else it } }
                runCatching { downloadRepository.updateAnimeImgByDetailUrl(detailUrl, img) }
                syncGroups()
            }
        }
    }

    companion object {
        const val STATUS_QUEUED = 0
        const val STATUS_DOWNLOADING = 1
        const val STATUS_DONE = 2
        const val STATUS_FAILED = 3

        /** 扫描导入的本地视频索引前缀（detailUrl = 前缀 + 番名，episodeUrl = 前缀 + 文件绝对路径）。 */
        const val LOCAL_SCAN_PREFIX = "local_scan://"

        fun isLocalScanUrl(url: String): Boolean = url.startsWith(LOCAL_SCAN_PREFIX)

        /** 去掉文件名里的非法字符，并限制长度。 */
        fun makeSafeFileName(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(80).ifBlank { "download" }

        /** 从集名解析集号：第03话 / EP03 / 第3集 / 3 → 3；解析不到返回 null。 */
        fun parseEpisodeNumber(name: String): Int? = LocalVideoScanner.parseEpisodeNumber(name)

        /** 下载速度格式化：≥1MB/s 显示 MB/s，否则 KB/s。 */
        fun formatSpeed(bps: Long): String = when {
            bps >= 1024L * 1024 -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
            bps >= 1024L -> String.format("%.1f KB/s", bps / 1024.0)
            bps > 0L -> String.format("%.1f KB/s", bps / 1024.0)
            else -> "0 KB/s"
        }
    }
}

private fun DownloadEntity.toUi(statusOverride: DownloadState? = null) = DownloadItemUi(
    detailUrl = detailUrl,
    episodeUrl = episodeUrl,
    animeTitle = animeTitle,
    animeImg = animeImg,
    episodeName = episodeName,
    savePath = savePath,
    saveName = saveName,
    status = statusOverride ?: when (status) {
        DownloadManager.STATUS_DONE -> DownloadState.DONE
        DownloadManager.STATUS_FAILED -> DownloadState.FAILED
        DownloadManager.STATUS_DOWNLOADING -> DownloadState.DOWNLOADING
        else -> DownloadState.QUEUED
    },
    progress = progress,
)

private fun DownloadItemUi.toEntity(status: Int) = DownloadEntity(
    animeTitle = animeTitle,
    animeImg = animeImg,
    episodeName = episodeName,
    detailUrl = detailUrl,
    episodeUrl = episodeUrl,
    savePath = savePath,
    saveName = saveName,
    status = status,
    progress = progress,
)
