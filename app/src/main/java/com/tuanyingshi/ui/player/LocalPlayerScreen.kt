package com.tuanyingshi.ui.player

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.danmaku.api.DanmakuEvent
import com.tuanyingshi.danmaku.api.DanmakuPresentation
import com.tuanyingshi.danmaku.api.TimeBasedDanmakuSession
import com.tuanyingshi.danmaku.ui.DanmakuConfig
import com.tuanyingshi.danmaku.ui.DanmakuHost
import com.tuanyingshi.danmaku.ui.rememberDanmakuHostState
import com.tuanyingshi.data.remote.dandanplay.DanmakuItem
import com.tuanyingshi.data.remote.parse.DandanplaySource
import com.tuanyingshi.data.remote.parse.DandanplaySource.DanmakuSearchEntry
import com.tuanyingshi.ui.player.danmaku.DanmakuMatchBar
import com.tuanyingshi.ui.player.danmaku.DanmakuMatchDialog
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.download.DownloadItemUi
import com.tuanyingshi.ui.download.DownloadState
import com.tuanyingshi.ui.download.DownloadViewModel
import com.tuanyingshi.util.isInAppPrivateDir
import com.tuanyingshi.util.NetworkMonitor
import com.tuanyingshi.util.PlaybackPrefs
import com.tuanyingshi.util.PlayerMorePrefs
import com.tuanyingshi.util.PlayerEnhancementPrefs
import com.tuanyingshi.util.ScreenshotNotifier
import com.tuanyingshi.util.resolveScreenshotDir
import com.tuanyingshi.videoplayer.LoopMode
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementMode
import com.tuanyingshi.util.rememberStorageAccessRequester
import com.tuanyingshi.util.shouldRequestStorageAccess
import com.tuanyingshi.util.openDownloadDir
import com.tuanyingshi.videoplayer.VideoPlayer
import com.tuanyingshi.videoplayer.PlayerMoreConfig
import com.tuanyingshi.videoplayer.VideoPlayerControl
import com.tuanyingshi.videoplayer.adaptiveLayout
import com.tuanyingshi.videoplayer.rememberVideoPlayerState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import java.io.File

/**
 * 本地文件播放页：下载完成后离线观看合并好的 .ts 视频文件。
 *
 * 若该文件属于某个已下载番剧组（detailUrl 非空），底部会列出同组其它已下载集数，
 * 点击即可在同一页面内切换播放（满足「组内不同集数同时加载并可选择」）。
 *
 * 平板端适配：非全屏时左侧为播放器，右侧为信息面板。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalPlayerScreen(
    navController: NavController,
    filePath: String,
    detailUrl: String = "",
    episodeUrl: String = "",
) {
    val context = LocalContext.current
    val downloadViewModel: DownloadViewModel = hiltViewModel()
    // 用分组数据（DownloadManager 已按集号排序），不要用扁平 items（按下载完成顺序，集数会乱）。
    val groups by downloadViewModel.groups.collectAsStateWithLifecycle()

    // 当前正在播放的集：默认由导航参数决定，选集时就地切换（不再打开新页面）
    var playingPath by remember(filePath, episodeUrl) { mutableStateOf(filePath) }
    var playingEpisodeUrl by remember(filePath, episodeUrl) { mutableStateOf(episodeUrl) }

    // 同组已下载集数（仅当来自某个番剧组时展示）；groups 内已按集号升序。
    val groupItems = if (detailUrl.isNotBlank()) {
        groups.firstOrNull { it.detailUrl == detailUrl }?.items.orEmpty()
    } else {
        emptyList()
    }
    // 同组中真正可播放的集（已下载完成且文件存在，顺序与 groups 一致：按集号升序）。
    // 「下一集」「自动连播」「更多→选集」都只在这份列表里推进，避免切到未下载/已删除的集。
    val playableItems = groupItems.filter {
        it.status == DownloadState.DONE && File(it.savePath, it.saveName).exists()
    }
    val currentFile = File(playingPath)
    val currentEpisode = groupItems.firstOrNull { it.episodeUrl == playingEpisodeUrl }
    val currentPlayableIndex = playableItems.indexOfFirst { it.episodeUrl == playingEpisodeUrl }
        .takeIf { it >= 0 }
        ?: playableItems.indexOfFirst { File(it.savePath, it.saveName).absolutePath == playingPath }
    val title = currentEpisode?.let { "${it.animeTitle} - ${it.episodeName}" }
        ?: currentFile.name.removeSuffix(".ts").ifBlank { currentFile.name }

    if (!currentFile.exists()) {
        // 文件可能被系统清理或用户手动删除
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SimpleBlackTopBar(title = title, onBack = { navController.popBackStack() })
            CenteredMessageLocal(
                "文件不存在或已被删除\n${currentFile.absolutePath}",
                Modifier.fillMaxSize().padding(16.dp),
            )
        }
        return
    }

    // 播放用户指定下载位置的视频需要文件访问权限（Android 11+ 为「所有文件访问」）。
    // 缺失且文件不在应用私有目录时，先弹出授权门，避免直接播放因无权限而失败。
    val storageRequester = rememberStorageAccessRequester { /* 授权状态变化会触发重组 */ }
    val needsStorageAccess = shouldRequestStorageAccess(context) && !isInAppPrivateDir(context, currentFile)
    if (needsStorageAccess && !storageRequester.granted) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SimpleBlackTopBar(title = title, onBack = { navController.popBackStack() })
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "需要文件访问权限",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "播放该下载位置的视频需要授予「所有文件访问」权限。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = currentFile.absolutePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = { storageRequester.request() }) {
                        Text("授予文件访问权限")
                    }
                }
            }
        }
        return
    }

    val playerState = rememberVideoPlayerState(
        isAutoOrientation = false,
        kernelFactory = { PlaybackPrefs.createKernel(it) },
    )
    // player 生命周期由本屏幕掌管：跨平板两栏/全屏分支切换时复用同一 player，
    // 不在 VideoPlayer 自身 dispose 时释放（releaseOnDispose = false），
    // 屏幕整体退出时在此统一释放，避免分支切换导致 player 被释放后新实例复用已死 player
    // （表现为平板黑屏 / 死线程 / 无法播放本地缓存视频）。
    DisposableEffect(Unit) {
        onDispose { playerState.release() }
    }
    val isFullscreen by playerState.isFullscreen
    // 小窗播放：小窗里隐藏控制层，系统悬浮按钮接管播放/暂停
    val pip = rememberPlayerPipState(playerState)

    val localProgressVm: LocalPlayerProgressViewModel = hiltViewModel()

    // 续播：按文件绝对路径记忆播放位置。进入前先读，读到再渲染播放器，
    // 避免「切集时拿上一集的旧进度去 seek 新文件」。
    var resumePosition by remember(playingPath) { mutableStateOf<Long?>(null) }
    var showResumeBanner by remember { mutableStateOf(false) }
    var resumeBannerPosition by remember { mutableStateOf(0L) }
    // v1.0.2：平板端点「播放设置」用半屏面板展示
    var showPlayerSettingsPanel by remember { mutableStateOf(false) }
    val isSeeking by playerState.isSeeking
    val isPlaying by playerState.isPlaying

    // 读取本文件已存进度（按路径）。playingPath 变化（切集）时重新读取。
    LaunchedEffect(playingPath) {
        resumePosition = localProgressVm.getPosition(playingPath)
    }
    // 续播提示条：检测到历史进度时展示；约 6s / 手动关闭 / 拖动进度条 收起
    LaunchedEffect(resumePosition) {
        val pos = resumePosition ?: return@LaunchedEffect
        if (pos > 3_000L) {
            resumeBannerPosition = pos
            showResumeBanner = true
        } else {
            showResumeBanner = false
        }
    }
    LaunchedEffect(showResumeBanner) {
        if (showResumeBanner) {
            delay(6_000)
            showResumeBanner = false
        }
    }
    LaunchedEffect(isSeeking) { if (isSeeking) showResumeBanner = false }
    // 周期保存播放进度（每 15s）：覆盖「播放中退出 / 切后台被杀」等未走返回键的场景
    LaunchedEffect(playingPath) {
        while (true) {
            delay(15_000)
            val pos = playerState.currentPosition
            val dur = playerState.duration
            if (playerState.isPlaying.value && !playerState.isSeeking.value && pos > 0) {
                localProgressVm.save(playingPath, title, pos, dur)
            }
        }
    }
    // 退出 / 切集时保存进度（覆盖返回键之外的退出；切集时对上一集落库）
    DisposableEffect(playingPath) {
        onDispose {
            localProgressVm.save(
                playingPath,
                title,
                playerState.currentPosition,
                playerState.duration,
            )
        }
    }

    // ── 离线播放弹幕匹配：本地文件按「番名 + 集名」向弹弹play 反查，也支持手动选择番剧 / 集 ──
    var danmakuOn by remember { mutableStateOf(PlaybackPrefs.isDanmakuDefaultOn()) }
    var danmakuItems by remember { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    var danmakuMatch by remember { mutableStateOf<DanmakuMatchInfo?>(null) }
    /** 手动选定后在本集内不再被自动匹配覆盖；切集时复位。 */
    var manualDanmakuMatch by remember { mutableStateOf(false) }
    var showDanmakuMatchDialog by remember { mutableStateOf(false) }
    val online by NetworkMonitor.isOnline.collectAsStateWithLifecycle()
    val danmakuScope = rememberCoroutineScope()
    LaunchedEffect(playingEpisodeUrl, online) {
        danmakuItems = emptyList()
        if (!manualDanmakuMatch) danmakuMatch = null
        val ep = groupItems.firstOrNull { it.episodeUrl == playingEpisodeUrl }
        if (!online || !com.tuanyingshi.util.dandanplay.DanmakuPrefs.isEnabled() || ep == null ||
            ep.animeTitle.isBlank() || manualDanmakuMatch
        ) {
            return@LaunchedEffect
        }
        runCatching { DandanplaySource.getDanmakuByTitle(ep.animeTitle, ep.episodeName) }
            .onSuccess { res ->
                danmakuItems = res.items
                danmakuMatch = if (res.episodeId > 0) {
                    DanmakuMatchInfo(res.animeTitle, res.episodeTitle, res.bangumiId, res.episodeId)
                } else null
            }
    }
    fun selectDanmakuMatch(entry: DanmakuSearchEntry) {
        showDanmakuMatchDialog = false
        manualDanmakuMatch = true
        danmakuOn = true
        danmakuItems = emptyList()
        danmakuMatch = DanmakuMatchInfo(entry.animeTitle, entry.episodeTitle, entry.bangumiId, entry.episodeId)
        danmakuScope.launch(Dispatchers.IO) {
            // 切走自定义弹幕源（若有），确保展示的是手动选中的弹幕
            com.tuanyingshi.ui.player.danmaku.DanmakuSourceManager.activate(null)
            runCatching { DandanplaySource.getDanmakuByEntry(entry) }
                .onSuccess { res -> danmakuItems = res.items }
        }
    }
    val danmakuHostState = rememberDanmakuHostState(DanmakuConfig())

    // 弹幕时间戳点击：通过播放器手势层的单击拦截钩子处理（不能在弹幕覆盖层自挂 pointerInput，
    // 否则会抢走视频手势层的全部触摸事件）。
    DisposableEffect(playerState, danmakuHostState) {
        playerState.onTapInterceptor = { rootX, rootY ->
            val targetMs = danmakuHostState.hitTestTimestampAtRoot(rootX, rootY)
            if (targetMs != null) {
                playerState.seekTo(targetMs)
                Toast.makeText(
                    context,
                    "已跳转到 ${formatResumePlaybackTime(targetMs)}",
                    Toast.LENGTH_SHORT,
                ).show()
                true
            } else false
        }
        onDispose { playerState.onTapInterceptor = null }
    }
    var danmakuSession by remember { mutableStateOf<TimeBasedDanmakuSession?>(null) }
    val customDanmakuItems by com.tuanyingshi.ui.player.danmaku.DanmakuSourceManager.activeItems.collectAsStateWithLifecycle()
    LaunchedEffect(danmakuOn, danmakuItems, customDanmakuItems, playingPath) {
        val items = com.tuanyingshi.ui.player.danmaku.DanmakuSourceManager.effectiveItems(danmakuItems)
        if (!danmakuOn || items.isEmpty()) {
            danmakuHostState.clearPresentDanmaku()
            danmakuSession = null
            return@LaunchedEffect
        }
        val session = TimeBasedDanmakuSession.create(
            items.mapIndexed { i, it -> it.toDanmaku(i) }.asSequence(),
        )
        danmakuSession = session
        val isPlayingFlow = combine(
            snapshotFlow { playerState.isPlaying.value },
            snapshotFlow { !playerState.isSeeking.value },
        ) { playing, notSeeking -> playing && notSeeking }
        session.at(
            curTimeMillis = { playerState.currentPosition.milliseconds },
            isPlayingFlow = isPlayingFlow,
        ).collect { event ->
            when (event) {
                is DanmakuEvent.Add ->
                    danmakuHostState.trySend(DanmakuPresentation(event.danmaku, false))
                is DanmakuEvent.Repopulate ->
                    danmakuHostState.repopulate(
                        event.list.map { DanmakuPresentation(it, false) },
                    )
            }
        }
    }

    // 仅进入时按开关初始化一次全屏状态（与 PlayerScreen 保持一致）。
    // 平板端由「平板端进入播放页自动全屏」控制，手机端由「进入播放页自动全屏」控制；
    // 开关关闭时不自动全屏（即便横屏也保持普通播放），仅用户手动点全屏按钮才进入全屏。
    val isTabletDevice = isTablet()
    val autoFullscreenOnEnter = if (isTabletDevice) PlaybackPrefs.isAutoFullscreenTablet() else PlaybackPrefs.isAutoFullscreen()
    LaunchedEffect(Unit) { playerState.control.setFullscreen(autoFullscreenOnEnter) }

    // 详细超分设置 + 兼容设置页的「画质增强」偏好
    com.tuanyingshi.ui.player.superresolution.SuperResolutionSync(playerState)
    // 画质增强自动降级：随设置页开关实时生效。
    val autoEnhancementOptimize by PlayerEnhancementPrefs.autoEnhancementOptimize.collectAsStateWithLifecycle()
    LaunchedEffect(autoEnhancementOptimize) {
        playerState.autoEnhancementOptimize = autoEnhancementOptimize
    }
    val autoEnhancementDowngradeFloor by PlayerEnhancementPrefs.autoEnhancementDowngradeFloor.collectAsStateWithLifecycle()
    LaunchedEffect(autoEnhancementDowngradeFloor) {
        playerState.autoEnhancementDowngradeFloor = autoEnhancementDowngradeFloor
    }
    val gestureEnabled by PlayerEnhancementPrefs.gestureEnabled.collectAsStateWithLifecycle()
    // 「更多」面板：后台听视频与条目显隐（与在线播放页共用同一套偏好）
    val backgroundPlay by PlaybackPrefs.backgroundPlayEnabled.collectAsStateWithLifecycle()
    val hiddenMoreItems by PlayerMorePrefs.hiddenItems.collectAsStateWithLifecycle()
    var showEditPlayerDialog by remember { mutableStateOf(false) }
    var showSubtitlePanel by remember { mutableStateOf(false) }
    var showDanmakuSourcePanel by remember { mutableStateOf(false) }
    var showEqualizerPanel by remember { mutableStateOf(false) }
    var showDecoderPanel by remember { mutableStateOf(false) }
    var showDiagnosticsPanel by remember { mutableStateOf(false) }
    var showSuperResolutionPanel by remember { mutableStateOf(false) }
    val equalizerSettings by com.tuanyingshi.ui.player.equalizer.EqualizerPrefs.settings.collectAsStateWithLifecycle()
    LaunchedEffect(backgroundPlay) { playerState.backgroundAudioEnabled = backgroundPlay }
    DisposableEffect(playerState) {
        com.tuanyingshi.ui.player.equalizer.AudioEqualizerController.attach(playerState.kernel.audioSessionId)
        onDispose { com.tuanyingshi.ui.player.equalizer.AudioEqualizerController.release() }
    }

    // 「编辑播放器」：自定义「更多」面板显示哪些条目
    if (showEditPlayerDialog) {
        EditPlayerPanelDialog(onDismiss = { showEditPlayerDialog = false })
    }
    // 色彩辅助（色觉辅助 / 灰度 / 高对比）：与在线播放页共用同一份偏好
    ColorAssistSync(playerState)
    val screenshotEnabled by PlayerEnhancementPrefs.screenshotEnabled.collectAsStateWithLifecycle()
    val framePreviewEnabled by PlayerEnhancementPrefs.framePreviewEnabled.collectAsStateWithLifecycle()
    val statsEnabled by PlayerEnhancementPrefs.statsEnabled.collectAsStateWithLifecycle()
    // 截图落盘位置：保存到「用户选择的下载目录 /img」，并在此发状态栏通知。
    DisposableEffect(playerState) {
        playerState.screenshotDirProvider = { resolveScreenshotDir(context) }
        playerState.onScreenshotSaved = { file, _ -> ScreenshotNotifier.notify(context, file) }
        onDispose {
            playerState.screenshotDirProvider = null
            playerState.onScreenshotSaved = null
        }
    }

    fun handleBack() {
        if (isFullscreen) playerState.control.setFullscreen(false)
        else navController.popBackStack()
    }

    // 组内切集（点击选集 / 下一集 / 自动连播统一入口）：先落库上一集进度，再就地切换文件路径。
    fun selectLocalEpisode(ep: DownloadItemUi) {
        val path = File(ep.savePath, ep.saveName).absolutePath
        if (path == playingPath) return
        localProgressVm.save(playingPath, title, playerState.currentPosition, playerState.duration)
        playingPath = path
        playingEpisodeUrl = ep.episodeUrl
        manualDanmakuMatch = false
        danmakuItems = emptyList()
        danmakuMatch = null
    }

    // 自动连播与循环模式：与在线播放页共用同一套偏好，播完按「列表循环 / 自动连播」推进下一集。
    val isEnded by playerState.isEnded
    val autoNextEpisode by PlaybackPrefs.autoNextEpisode.collectAsStateWithLifecycle()
    val loopMode by PlaybackPrefs.loopMode.collectAsStateWithLifecycle()
    LaunchedEffect(loopMode) { playerState.setLoopMode(loopMode) }
    // 每集只处理一次 ended，避免设置变更或重组导致连跳两集。
    var autoNextHandledPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isEnded, loopMode, autoNextEpisode, playingPath) {
        if (!isEnded || autoNextHandledPath == playingPath || currentPlayableIndex < 0) {
            return@LaunchedEffect
        }
        val next = when {
            loopMode == LoopMode.LIST ->
                playableItems.getOrNull(currentPlayableIndex + 1) ?: playableItems.firstOrNull()
            autoNextEpisode -> playableItems.getOrNull(currentPlayableIndex + 1)
            else -> null
        }
        if (next != null) {
            autoNextHandledPath = playingPath
            selectLocalEpisode(next)
        }
    }

    // 全屏时隐藏系统栏；退出播放恢复（与 PlayerScreen 相同的范式）
    DisposableEffect(isFullscreen) {
        val window = (context as? Activity)?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (isFullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = (context as? Activity)?.window
            if (w != null) {
                WindowCompat.setDecorFitsSystemWindows(w, false)
                WindowCompat.getInsetsController(w, w.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val infoPanel: @Composable () -> Unit = {
        LocalPlayerInfoPanel(
            title = title,
            currentFile = currentFile,
            groupItems = groupItems,
            playingEpisodeUrl = playingEpisodeUrl,
            danmakuMatch = danmakuMatch,
            offline = !online,
            onDanmakuMatchClick = { showDanmakuMatchDialog = true },
            onEpisodeClick = ::selectLocalEpisode,
        )
    }

    // 全屏切换时务必让 VideoSurface（即 VideoPlayer）停留在组合树的同一槽位：
    // 否则平板下会从 Row 分支切到 else(Column) 分支，导致 VideoPlayer 被重挂，
    // 而本页未设 releaseOnDispose=false，重挂时旧 player 被释放、新实例复用已死 player
    // —— 表现为「平板无法播放本地缓存视频 / 切全屏黑屏」。
    // 故平板永远用 Row、手机永远用 Column；全屏只改播放器尺寸与信息面板显隐。
    @Composable
    fun VideoSurface(modifier: Modifier) {
        Box(modifier.background(Color.Black)) {
            // 续播：进度读到位前不渲染播放器，保证进入即跳到正确位置（而非先 0 再跳）
            if (resumePosition != null) {
                VideoPlayer(
                    modifier = Modifier.fillMaxSize(),
                    url = currentFile.absolutePath,
                    videoPosition = resumePosition ?: 0L,
                    playerState = playerState,
                    releaseOnDispose = false,
                    gestureEnabled = gestureEnabled,
                    onBackPress = { handleBack() },
                    // 弹幕层：与在线播放页相同，挂在画面之上、控制层之下。
                    overlay = {
                        if (!pip.inPip) {
                            val vs = playerState.videoSize.value
                            val ar = if (vs.width > 0 && vs.height > 0) {
                                (vs.width * vs.pixelWidthHeightRatio) / vs.height
                            } else 0f
                            Box(
                                modifier = Modifier
                                    .adaptiveLayout(
                                        aspectRatio = ar,
                                        resizeMode = playerState.videoResizeMode.value,
                                    )
                                    .fillMaxSize(),
                            ) {
                                if (danmakuOn) {
                                    DanmakuHost(
                                        state = danmakuHostState,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                com.tuanyingshi.ui.player.subtitle.SubtitleOverlay(playerState = playerState)
                            }
                        }
                    },
                    controller = {
                        // 小窗里不渲染控制层（系统悬浮按钮已够用，小窗尺寸下控件也挤不开）
                        if (!pip.inPip) VideoPlayerControl(
                            state = playerState,
                            title = title,
                            danmakuEnabled = danmakuOn,
                            onDanmakuClick = { danmakuOn = it },
                            screenshotEnabled = screenshotEnabled,
                            framePreviewEnabled = framePreviewEnabled,
                            statsEnabled = statsEnabled,
                            onSuperResolutionSettingsClick = { showSuperResolutionPanel = true },
                            onSuperResolutionConfigChange = { config ->
                                com.tuanyingshi.util.SuperResolutionPrefs.setMode(config.mode)
                                com.tuanyingshi.util.SuperResolutionPrefs.setQuality(config.quality)
                            },
                            // 「更多」面板：本地文件不能投屏（电视拿不到本机文件），也不提供稍后再看
                            moreConfig = PlayerMoreConfig(
                                onPip = {
                                    // 先把进度落库：万一进小窗导致页面重建，回来还能从此处续播
                                    localProgressVm.save(
                                        playingPath,
                                        title,
                                        playerState.currentPosition,
                                        playerState.duration,
                                    )
                                    if (!pip.enter()) {
                                        Toast.makeText(context, "当前设备不支持小窗播放", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                // 组内切集能力：自动连播 / 循环 / 更多面板选集与在线播放页一致
                                autoPlayNext = autoNextEpisode,
                                onAutoPlayNextChange = { PlaybackPrefs.setAutoNextEpisode(it) },
                                loopMode = loopMode,
                                onLoopModeChange = { PlaybackPrefs.setLoopMode(it) },
                                episodes = playableItems.map { it.episodeName },
                                currentEpisodeIndex = currentPlayableIndex,
                                onEpisodeClick = { idx ->
                                    playableItems.getOrNull(idx)?.let(::selectLocalEpisode)
                                },
                                backgroundAudio = backgroundPlay,
                                onBackgroundAudioChange = { PlaybackPrefs.setBackgroundPlayEnabled(it) },
                                onFeedback = {
                                    playerState.hideMoreUi()
                                    navController.navigate(Screen.Feedback.route)
                                },
                                onEditPlayer = {
                                    playerState.hideMoreUi()
                                    showEditPlayerDialog = true
                                },
                                onSuperResolution = { showSuperResolutionPanel = true },
                                onSubtitles = { showSubtitlePanel = true },
                                onDanmakuSource = { showDanmakuSourcePanel = true },
                                onEqualizer = { showEqualizerPanel = true },
                                equalizerEnabled = equalizerSettings.enabled,
                                onDecoder = { showDecoderPanel = true },
                                onDiagnostics = { showDiagnosticsPanel = true },
                                hiddenItems = hiddenMoreItems,
                            ),
                            // 打开设置前先落库当前进度：设置里可改倍速 / 画质增强等影响播放的项，
                            // 用户也可能从设置页直接返回上级，回来时（或下次进来）从这里续播。
                            onSettingsClick = {
                                localProgressVm.save(
                                    playingPath,
                                    title,
                                    playerState.currentPosition,
                                    playerState.duration,
                                )
                                // 当时正在播放 → 关掉设置回来后自动接着播（断点继播）
                                if (playerState.isPlaying.value) playerState.resumeOnReturn = true
                                if (isTabletDevice) {
                                    playerState.resumeOnReturn = false
                                    showPlayerSettingsPanel = true
                                } else {
                                    navController.navigate(Screen.PlaybackSettings.route)
                                }
                            },
                            // v1.0.2 刷新 / 重播：记住进度后重新 prepare 当前文件
                            onRefreshClick = {
                                val pos = playerState.currentPosition
                                localProgressVm.save(playingPath, title, pos, playerState.duration)
                                playerState.onMediaSourceSwitch()
                                playerState.prepare()
                                if (pos > 0) playerState.seekTo(pos)
                                playerState.setPlayWhenReady(true)
                                Toast.makeText(context, "已刷新，正在重新播放", Toast.LENGTH_SHORT).show()
                            },
                            onBackClick = { handleBack() },
                            // 下一集：跳到同组下一集已下载文件
                            onNextClick = {
                                val next = playableItems.getOrNull(currentPlayableIndex + 1)
                                if (next != null) {
                                    selectLocalEpisode(next)
                                } else {
                                    Toast.makeText(context, "已是最后一集", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                )
            }
            // 续播提示条：进入即跳到进度后，底部居中提示并可一键从头播放（小窗里不显示）
            if (showResumeBanner && resumePosition != null && !pip.inPip) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = 96.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    ResumePlaybackBanner(
                        positionMs = resumeBannerPosition,
                        onPlayFromStart = {
                            playerState.seekTo(0)
                            showResumeBanner = false
                        },
                        onDismiss = { showResumeBanner = false },
                    )
                }
            }
        }
    }

    // 「只留播放器」= 全屏 或 小窗：小窗会把整个 Activity 塞进两三百 dp 的悬浮窗，
    // 信息面板（下载列表 / 选集）在里面既看不清也用不上，还把画面挤掉一截。
    val playerOnly = isFullscreen || pip.inPip
    // 外层 Box 供平板「播放设置」半屏面板叠加（不离开播放页）
    Box(Modifier.fillMaxSize()) {
        if (isTabletDevice) {
        // 平板：左右分栏；全屏 / 小窗时播放器占满整行、隐藏信息面板（VideoSurface 始终在 Row 同一槽位）。
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            VideoSurface(
                Modifier
                    .weight(if (playerOnly) 1f else 0.6f)
                    .fillMaxHeight(),
            )
            if (!playerOnly) {
                Column(
                    modifier = Modifier
                        .weight(0.4f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    infoPanel()
                }
            }
        }
    } else {
        // 手机：竖排；全屏 / 小窗时播放器占满、隐藏信息面板（VideoSurface 始终在 Column 同一槽位）。
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            VideoSurface(
                Modifier
                    .fillMaxWidth()
                    .then(if (playerOnly) Modifier.fillMaxSize() else Modifier.aspectRatio(16f / 9f))
            )

            if (!playerOnly) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    infoPanel()
                }
            }
        }
    }
        if (showPlayerSettingsPanel) {
            PlayerSettingsPanel(onDismiss = { showPlayerSettingsPanel = false })
        }
        if (showSubtitlePanel) {
            com.tuanyingshi.ui.player.subtitle.SubtitlePanel(onDismiss = { showSubtitlePanel = false })
        }
        if (showDanmakuSourcePanel) {
            com.tuanyingshi.ui.player.danmaku.DanmakuSourcePanel(
                danmakuOn = danmakuOn,
                onDanmakuToggle = { danmakuOn = it },
                onDismiss = { showDanmakuSourcePanel = false },
                onSearchDanmaku = { showDanmakuMatchDialog = true },
            )
        }
        if (showDanmakuMatchDialog) {
            DanmakuMatchDialog(
                initialQuery = danmakuMatch?.animeTitle ?: currentEpisode?.animeTitle.orEmpty(),
                onSelect = { selectDanmakuMatch(it) },
                onDismiss = { showDanmakuMatchDialog = false },
            )
        }
        if (showEqualizerPanel) {
            com.tuanyingshi.ui.player.equalizer.EqualizerPanel(onDismiss = { showEqualizerPanel = false })
        }
        if (showDecoderPanel) {
            com.tuanyingshi.ui.player.decoder.DecoderPanel(
                playerState = playerState,
                onDismiss = { showDecoderPanel = false },
            )
        }
        if (showDiagnosticsPanel) {
            com.tuanyingshi.ui.player.diagnostics.DiagnosticsPanel(
                playerState = playerState,
                onDismiss = { showDiagnosticsPanel = false },
            )
        }
        if (showSuperResolutionPanel) {
            com.tuanyingshi.ui.player.superresolution.SuperResolutionPanel(
                onDismiss = { showSuperResolutionPanel = false },
                resolutionText = playerState.kernel.getDiagnostics().videoResolution,
                supported = playerState.capabilities.supportsVideoEffects,
            )
        }
    }
}

@Composable
private fun LocalPlayerInfoPanel(
    title: String,
    currentFile: File,
    groupItems: List<DownloadItemUi>,
    playingEpisodeUrl: String,
    danmakuMatch: DanmakuMatchInfo?,
    offline: Boolean,
    onDanmakuMatchClick: () -> Unit,
    onEpisodeClick: (DownloadItemUi) -> Unit,
) {
    val context = LocalContext.current

    Spacer(Modifier.height(16.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.VideoFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.height(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = formatFileSize(currentFile.length()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
    DanmakuMatchBar(
        match = danmakuMatch,
        offline = offline,
        modifier = Modifier.fillMaxWidth(),
        onSearch = onDanmakuMatchClick,
    )

    // 同组其它已下载集数：点击切换播放
    if (groupItems.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text(
            text = "本番剧下载集数（${groupItems.count { it.status == DownloadState.DONE }}/${groupItems.size}）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(groupItems, key = { it.episodeUrl }) { ep ->
                val selected = ep.episodeUrl == playingEpisodeUrl
                val playable = ep.status == DownloadState.DONE
                val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                val textColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                Box(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .then(if (playable) Modifier.clickable { onEpisodeClick(ep) } else Modifier)
                        .background(if (playable) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                        .border(1.dp, borderColor, MaterialTheme.shapes.small)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        ep.episodeName,
                        color = if (playable) textColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    Text(
        text = currentFile.absolutePath,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(16.dp))
    OutlinedButton(onClick = { openDownloadDir(context) }) {
        Icon(
            Icons.Filled.FolderOpen,
            contentDescription = null,
            modifier = Modifier.height(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text("打开所在目录")
    }
    Spacer(Modifier.height(24.dp))
}

/** 简易顶栏（文件缺失时的错误页用）。 */
@Composable
private fun SimpleBlackTopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenteredMessageLocal(message: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 字节数 → 可读大小。 */
internal fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}
