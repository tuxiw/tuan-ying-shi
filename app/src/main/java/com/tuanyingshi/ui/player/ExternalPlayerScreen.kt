package com.tuanyingshi.ui.player

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.res.Configuration
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.hilt.navigation.compose.hiltViewModel
import android.widget.Toast
import com.tuanyingshi.ui.components.isTablet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.ui.components.CenteredMessage
import com.tuanyingshi.util.contentUriToFilePath
import com.tuanyingshi.util.copyContentUriToCache
import com.tuanyingshi.util.isInAppPrivateDir
import com.tuanyingshi.util.rememberStorageAccessRequester
import com.tuanyingshi.util.shouldRequestStorageAccess
import com.tuanyingshi.util.PlayerEnhancementPrefs
import com.tuanyingshi.util.PlaybackPrefs
import com.tuanyingshi.util.PlayerMorePrefs
import com.tuanyingshi.util.ScreenshotNotifier
import com.tuanyingshi.util.resolveScreenshotDir
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementMode
import com.tuanyingshi.videoplayer.VideoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.tuanyingshi.videoplayer.PlayerMoreConfig
import com.tuanyingshi.videoplayer.VideoPlayerControl
import com.tuanyingshi.videoplayer.rememberVideoPlayerState
import java.io.File

/**
 * 外部视频播放页：用户在系统文件管理器 / 浏览器中「用本 App 打开」视频文件或链接时进入。
 *
 * 与 [LocalPlayerScreen]（仅本地 .ts 文件绝对路径）不同，这里接收的是更通用的 [uri]：
 * - content://（文件管理器共享，最常见）
 * - file://（部分管理器直传路径）
 * - http(s)://（.m3u8 直播/点播链接等）
 *
 * 底层复用同一套 [VideoPlayer]，直接把 uri 交给 ExoPlayer 即可。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExternalPlayerScreen(
    navController: NavController,
    uri: String,
    title: String?,
    returnRoute: String = "",
) {
    val context = LocalContext.current
    val parsedUri = runCatching { Uri.parse(uri) }.getOrNull()

    /** 退出播放：网络存储场景回到进入播放时的远端文件夹，其余场景照常出栈。 */
    fun exitPlayer() {
        if (returnRoute.isNotBlank()) {
            navController.navigate(returnRoute) {
                // 替换掉可能已重建/丢掉目录状态的浏览页入栈项，避免回到连接根目录或重复压栈
                popUpTo(Screen.NetworkBrowser.route) { inclusive = true }
                launchSingleTop = true
            }
        } else {
            navController.popBackStack()
        }
    }

    if (parsedUri == null) {
        SimpleTopBar(title = title ?: "视频", onBack = { exitPlayer() })
        CenteredMessage("无效的视频地址：\n$uri")
        return
    }

    // ── 解析可播放目标 ──────────────────────────────────────────────
    // content:// 直接交给 ExoPlayer 会因 provider 未导出/未授权而抛 SecurityException。
    // 优先把能映射为真实文件的 content:// 解析成文件路径（走「所有文件访问」权限门）；
    // 无法映射的 content://（云盘等）再兜底拷贝到应用缓存播放。
    val scheme = parsedUri.scheme
    val resolvedFile: File? = when (scheme) {
        "file" -> parsedUri.path?.let { File(it) }
        "content" -> contentUriToFilePath(context, parsedUri)?.let { File(it) }
        else -> null
    }

    val needsStorageAccess = resolvedFile != null &&
        shouldRequestStorageAccess(context) &&
        !isInAppPrivateDir(context, resolvedFile)

    val storageRequester = rememberStorageAccessRequester { }
    if (needsStorageAccess && !storageRequester.granted) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SimpleTopBar(title = title ?: "视频", onBack = { exitPlayer() })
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
                        text = "播放该本地视频文件需要授予「所有文件访问」权限。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = resolvedFile!!.absolutePath,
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

    // 纯 content:// 且无法映射为真实文件：复制到缓存（需共享方授予的临时 URI 权限）
    var cacheFile by remember(parsedUri) { mutableStateOf<File?>(null) }
    var cacheError by remember(parsedUri) { mutableStateOf<String?>(null) }
    LaunchedEffect(parsedUri) {
        if (scheme == "content" && resolvedFile == null) {
            withContext(Dispatchers.IO) {
                runCatching { copyContentUriToCache(context, parsedUri) }
                    .onSuccess { cacheFile = it }
                    .onFailure { cacheError = it.message ?: "无法读取该视频" }
            }
        }
    }

    val playUrl: String? = when {
        resolvedFile != null -> resolvedFile.absolutePath
        scheme == "content" -> cacheFile?.absolutePath
        else -> uri // http(s)://
    }

    // 纯 content:// 仍在准备或已失败
    if (scheme == "content" && resolvedFile == null) {
        if (cacheError != null) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SimpleTopBar(title = title ?: "视频", onBack = { exitPlayer() })
                CenteredMessage("无法播放该视频：\n$cacheError")
            }
            return
        }
        if (cacheFile == null) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SimpleTopBar(title = title ?: "视频", onBack = { exitPlayer() })
                CenteredMessage("正在准备播放…")
            }
            return
        }
    }

    // 展示名与大小（content:// 走 ContentResolver，其余回退到路径片段 / 文件名）
    val nameFallback = title ?: resolvedFile?.name ?: cacheFile?.name
    val (displayName, sizeBytes) = rememberContentInfo(context, parsedUri, nameFallback)

    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val playerState = rememberVideoPlayerState(
        isAutoOrientation = false,
        kernelFactory = { PlaybackPrefs.createKernel(it) },
    )
    // player 生命周期由本屏幕掌管：跨全屏切换 / 旋屏重组时复用同一 player，
    // 不在 VideoPlayer 自身 dispose 时释放（releaseOnDispose = false），
    // 屏幕整体退出时在此统一释放，避免平板等因重挂/重建导致 player 被释放后复用已死 player
    // （表现为无法播放 / 死线程 / 黑屏）。
    DisposableEffect(Unit) {
        onDispose { playerState.release() }
    }
    val isFullscreen by playerState.isFullscreen

    val localProgressVm: LocalPlayerProgressViewModel = hiltViewModel()
    val resumeKey = playUrl ?: uri

    // 续播：按播放用的稳定地址（真实文件路径 / 缓存文件 / http(s) 链接）记忆进度。
    // 进入前先读，读到再渲染播放器，避免「打开即从头」或误用旧进度。
    var resumePosition by remember(resumeKey) { mutableStateOf<Long?>(null) }
    var showResumeBanner by remember { mutableStateOf(false) }
    var resumeBannerPosition by remember { mutableStateOf(0L) }
    // v1.0.2：平板端点「播放设置」用半屏面板展示
    var showPlayerSettingsPanel by remember { mutableStateOf(false) }
    // isTablet() 是 @Composable，必须在组合期取值；控制栏回调是普通 lambda，不能在里面直接调用
    val isTabletDevice = isTablet()
    val isSeeking by playerState.isSeeking
    val isPlaying by playerState.isPlaying

    LaunchedEffect(resumeKey) {
        resumePosition = localProgressVm.getPosition(resumeKey)
    }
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
    LaunchedEffect(resumeKey) {
        while (true) {
            delay(15_000)
            val pos = playerState.currentPosition
            val dur = playerState.duration
            if (playerState.isPlaying.value && !playerState.isSeeking.value && pos > 0) {
                localProgressVm.save(resumeKey, displayName, pos, dur)
            }
        }
    }
    DisposableEffect(resumeKey) {
        onDispose {
            localProgressVm.save(
                resumeKey,
                displayName,
                playerState.currentPosition,
                playerState.duration,
            )
        }
    }

    LaunchedEffect(Unit) { playerState.control.setFullscreen(isLandscape) }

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
    var showEqualizerPanel by remember { mutableStateOf(false) }
    var showDecoderPanel by remember { mutableStateOf(false) }
    var showDiagnosticsPanel by remember { mutableStateOf(false) }
    var showSuperResolutionPanel by remember { mutableStateOf(false) }
    val equalizerSettings by com.tuanyingshi.ui.player.equalizer.EqualizerPrefs.settings.collectAsStateWithLifecycle()
    DisposableEffect(playerState) {
        com.tuanyingshi.ui.player.equalizer.AudioEqualizerController.attach(playerState.kernel.audioSessionId)
        onDispose { com.tuanyingshi.ui.player.equalizer.AudioEqualizerController.release() }
    }
    LaunchedEffect(backgroundPlay) { playerState.backgroundAudioEnabled = backgroundPlay }

    // 「编辑播放器」：自定义「更多」面板显示哪些条目
    if (showEditPlayerDialog) {
        EditPlayerPanelDialog(onDismiss = { showEditPlayerDialog = false })
    }
    // 色彩辅助：与在线播放页共用同一份偏好
    ColorAssistSync(playerState)
    // 小窗播放：小窗里隐藏控制层，系统悬浮按钮接管播放/暂停
    val pip = rememberPlayerPipState(playerState)
    // 投屏：仅 http(s) 直链可投（本地文件 / content:// 转出来的缓存文件电视拿不到）。
    // 本机代理地址（127.0.0.1 / localhost）电视端无法访问，需排除，否则投屏必然失败。
    var showCastSheet by remember { mutableStateOf(false) }
    var castingDevice by remember { mutableStateOf<com.tuanyingshi.ui.player.cast.CastDevice?>(null) }
    val rawCastUrl = (playUrl ?: uri).takeIf { it.startsWith("http://") || it.startsWith("https://") }
    val castableUrl = rawCastUrl?.takeUnless {
        it.contains("127.0.0.1") || it.contains("localhost") || it.contains("[::1]")
    }
    val scope = rememberCoroutineScope()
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
        else exitPlayer()
    }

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

    // 「只留播放器」= 全屏 或 小窗：小窗里整个 Activity 被缩到两三百 dp，
    // 下方信息区（文件名 / 路径）既看不清也用不上，还会把画面挤成细条。
    val playerOnly = isFullscreen || pip.inPip
    // 外层 Box 供平板「播放设置」半屏面板叠加（不离开播放页）
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (playerOnly) Modifier.fillMaxSize() else Modifier.aspectRatio(16f / 9f))
                .background(Color.Black),
        ) {
            // 续播：进度读到位前不渲染播放器，保证进入即跳到正确位置
            if (resumePosition != null) {
                VideoPlayer(
                    modifier = Modifier.fillMaxSize(),
                    url = playUrl ?: uri, // 已解析为真实文件路径或缓存文件；content/http(s)/m3u8 均可
                    videoPosition = resumePosition ?: 0L,
                    playerState = playerState,
                    releaseOnDispose = false,
                    gestureEnabled = gestureEnabled,
                    onBackPress = { handleBack() },
                    overlay = {
                        if (!pip.inPip) {
                            com.tuanyingshi.ui.player.subtitle.SubtitleOverlay(playerState = playerState)
                        }
                    },
                    controller = {
                        // 小窗里不渲染控制层
                        if (!pip.inPip) VideoPlayerControl(
                            state = playerState,
                            title = displayName,
                            danmakuEnabled = false,
                            screenshotEnabled = screenshotEnabled,
                            framePreviewEnabled = framePreviewEnabled,
                            statsEnabled = statsEnabled,
                            onSuperResolutionSettingsClick = { showSuperResolutionPanel = true },
                            onSuperResolutionConfigChange = { config ->
                                com.tuanyingshi.util.SuperResolutionPrefs.setMode(config.mode)
                                com.tuanyingshi.util.SuperResolutionPrefs.setQuality(config.quality)
                            },
                            // 「更多」面板：投屏仅 http(s) 直链可用（电视端自己拉流，拿不到本机文件）
                            moreConfig = PlayerMoreConfig(
                                onPip = {
                                    // 先把进度落库：万一进小窗导致页面重建，回来还能从此处续播
                                    localProgressVm.save(
                                        resumeKey,
                                        displayName,
                                        playerState.currentPosition,
                                        playerState.duration,
                                    )
                                    if (!pip.enter()) {
                                        Toast.makeText(context, "当前设备不支持小窗播放", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onCast = if (castableUrl != null) {
                                    { playerState.hideMoreUi(); showCastSheet = true }
                                } else {
                                    null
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
                                    resumeKey,
                                    displayName,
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
                            // v1.0.2 刷新 / 重播：记住进度后重新 prepare 当前外链
                            onRefreshClick = {
                                val pos = playerState.currentPosition
                                localProgressVm.save(resumeKey, displayName, pos, playerState.duration)
                                playerState.onMediaSourceSwitch()
                                playerState.prepare()
                                if (pos > 0) playerState.seekTo(pos)
                                playerState.setPlayWhenReady(true)
                                Toast.makeText(context, "已刷新，正在重新播放", Toast.LENGTH_SHORT).show()
                            },
                            onBackClick = { handleBack() },
                        )
                    }
                )
            }
            // 续播提示条：进入即跳到进度后，底部居中提示并可一键从头播放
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

        if (!playerOnly) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = displayName,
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
                        text = if (sizeBytes >= 0) formatFileSize(sizeBytes) else "外部视频",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = uri,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
        if (showPlayerSettingsPanel) {
            PlayerSettingsPanel(onDismiss = { showPlayerSettingsPanel = false })
        }
        if (showSubtitlePanel) {
            com.tuanyingshi.ui.player.subtitle.SubtitlePanel(onDismiss = { showSubtitlePanel = false })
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

    // 投屏（DLNA）：仅 http(s) 直链可用；成功后暂停本机播放，避免双声道
    if (showCastSheet) {
        com.tuanyingshi.ui.player.cast.CastDeviceSheet(
            onDismiss = { showCastSheet = false },
            activeDeviceName = castingDevice?.name,
            onStop = {
                val device = castingDevice
                castingDevice = null
                if (device != null) {
                    scope.launch {
                        com.tuanyingshi.ui.player.cast.DlnaCastManager.stop(device)
                        Toast.makeText(context, "已停止投屏", Toast.LENGTH_SHORT).show()
                        // 回到本机续播：投屏时手机暂停在原进度上，直接从那里接着播
                        playerState.control.play()
                    }
                }
            },
            onCast = { device ->
                val url = castableUrl
                if (url == null) {
                    Toast.makeText(context, "当前视频无法投屏（需要可访问的网络地址）", Toast.LENGTH_SHORT).show()
                } else {
                    scope.launch {
                        // 续播：把本机当前进度一起推给电视（Play 后补一次 AVTransport Seek）
                        val startAt = playerState.currentPosition
                        val err = com.tuanyingshi.ui.player.cast.DlnaCastManager.cast(
                            device = device,
                            videoUrl = url,
                            title = displayName,
                            startPositionMs = startAt,
                        )
                        if (err == null) {
                            castingDevice = device
                            playerState.control.pause()
                            localProgressVm.save(
                                resumeKey,
                                displayName,
                                startAt,
                                playerState.duration,
                            )
                            Toast.makeText(context, "已投屏到「${device.name}」", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "投屏失败：$err", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            },
        )
    }
}

/** 从 content:// 读取显示名与大小；非 content 则回退到路径片段去掉扩展名。 */
@Composable
private fun rememberContentInfo(
    context: Context,
    uri: Uri,
    fallbackTitle: String?,
): Pair<String, Long> {
    // 用 remember 缓存，避免每次重组重复查询
    val cached = androidx.compose.runtime.remember(uri, fallbackTitle) {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            queryContentInfo(context, uri) ?: (fallbackTitle ?: uri.lastPathSegment ?: "视频") to -1L
        } else {
            // 优先使用调用方传入的文件名：网络存储走本机代理 http://127.0.0.1/.../stream/<token>，
            // lastPathSegment 只是哈希 token，直接取它当标题会显示一串乱码而不是文件名。
            // 没有显式标题时（普通 http 链接等）才回退到 URL 末段并去掉扩展名。
            val title = fallbackTitle ?: uri.lastPathSegment?.substringBeforeLast('.') ?: "视频"
            title to -1L
        }
    }
    return cached
}

private fun queryContentInfo(context: Context, uri: Uri): Pair<String, Long>? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor: Cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0) ?: uri.lastPathSegment ?: "视频"
                val size = if (cursor.isNull(1)) -1L else cursor.getLong(1)
                name to size
            } else {
                null
            }
        }
    }.getOrNull()
}

/** 简易顶栏（错误页用）。 */
@Composable
private fun SimpleTopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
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
