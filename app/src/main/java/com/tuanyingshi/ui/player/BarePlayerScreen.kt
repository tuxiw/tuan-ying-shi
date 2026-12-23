package com.tuanyingshi.ui.player

import android.app.Activity
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.ui.player.superresolution.SuperResolutionPanel
import com.tuanyingshi.util.PlayerEnhancementPrefs
import com.tuanyingshi.util.PlayerMorePrefs
import com.tuanyingshi.util.PlaybackPrefs
import com.tuanyingshi.util.SuperResolutionPrefs
import com.tuanyingshi.util.contentUriToFilePath
import com.tuanyingshi.util.copyContentUriToCache
import com.tuanyingshi.util.isInAppPrivateDir
import com.tuanyingshi.util.rememberStorageAccessRequester
import com.tuanyingshi.util.shouldRequestStorageAccess
import com.tuanyingshi.videoplayer.PlayerMoreConfig
import com.tuanyingshi.videoplayer.VideoPlayer
import com.tuanyingshi.videoplayer.VideoPlayerControl
import com.tuanyingshi.videoplayer.rememberVideoPlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 独立播放器页：整屏只有播放器画面 + 标准播放控件层，不包裹标题栏、选集、信息卡片等外围业务 UI。
 *
 * 用于「网络存储视频直接播放」与「系统/外部 App 用本 App 打开视频」两类场景：
 * - 单击画面显隐播放控件（返回、标题、进度条、播放/暂停、倍速、超分、画面尺寸、更多等）；
 * - 同时保留播放器内置手势（双击播放/暂停、左右滑动 seek、上下滑动音量/亮度、双指缩放旋转）；
 * - 系统返回键或顶栏返回退出播放。
 *
 * 复用 [VideoPlayer] 与 [PlaybackPrefs.createKernel]，因此解码器设置、画质增强、截图按钮
 * 开关等全局播放偏好照常生效；不挂载弹幕 / 字幕等业务叠加层。
 */
@Composable
fun BarePlayerScreen(
    navController: NavController,
    uri: String,
    title: String = "",
    returnRoute: String = "",
) {
    val context = LocalContext.current
    val parsedUri = remember(uri) { runCatching { Uri.parse(uri) }.getOrNull() }

    var exited by remember { mutableStateOf(false) }

    fun exitPlayer() {
        if (exited) return
        exited = true
        if (returnRoute.isNotBlank()) {
            navController.navigate(returnRoute) {
                popUpTo(Screen.NetworkBrowser.route) { inclusive = true }
                launchSingleTop = true
            }
        } else {
            navController.popBackStack()
        }
    }

    fun failAndExit(message: String) {
        if (exited) return
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        exitPlayer()
    }

    if (parsedUri == null) {
        LaunchedEffect(uri) { failAndExit("无效的视频地址：$uri") }
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    // 与 ExternalPlayerScreen 相同的 URI 解析策略：
    // - file://                     → 直接用绝对路径
    // - content://（可映射真实文件） → 有「所有文件访问」权限时用绝对路径，否则保留原 uri 交给 ExoPlayer
    // - content://（无法映射）       → 拷贝到应用缓存后播放
    // - http(s)://（含本机代理流）   → 原样交给 ExoPlayer
    val scheme = parsedUri.scheme
    val resolvedFile: File? = remember(parsedUri) {
        when (scheme) {
            "file" -> parsedUri.path?.let(::File)
            "content" -> contentUriToFilePath(context, parsedUri)?.let(::File)
            else -> null
        }
    }
    val storageRequester = rememberStorageAccessRequester { }
    val useResolvedFile = resolvedFile != null && (
        !shouldRequestStorageAccess(context) ||
            isInAppPrivateDir(context, resolvedFile) ||
            storageRequester.granted
        )

    var cacheFile by remember(parsedUri) { mutableStateOf<File?>(null) }
    LaunchedEffect(parsedUri) {
        if (scheme == "content" && resolvedFile == null) {
            withContext(Dispatchers.IO) {
                runCatching { copyContentUriToCache(context, parsedUri) }
                    .onSuccess { cacheFile = it }
                    .onFailure { failAndExit("无法读取该视频：${it.message ?: "未知错误"}") }
            }
        }
    }

    val playUrl: String? = when {
        useResolvedFile -> resolvedFile?.absolutePath
        // 纯 content:// 且无法映射真实路径：必须等拷贝到缓存完成后再起播。
        // 若先用原始 uri 装载一次，一方面可能被权限拒绝触发 failAndExit，
        // 另一方面会在短时间内连续 prepare 两次，放大 Surface / GL 管线时序竞态。
        scheme == "content" -> cacheFile?.absolutePath
        else -> uri
    }

    val playerState = rememberVideoPlayerState(
        isAutoOrientation = false,
        kernelFactory = { PlaybackPrefs.createKernel(it) },
    )
    // 生命周期由本屏幕掌管：旋屏重组时复用同一 player，退出播放页统一释放
    DisposableEffect(Unit) {
        onDispose { playerState.release() }
    }

    // 沉浸式：隐藏系统栏，让视频真正铺满整屏
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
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

    com.tuanyingshi.ui.player.superresolution.SuperResolutionSync(playerState)
    val autoEnhancementOptimize by PlayerEnhancementPrefs.autoEnhancementOptimize.collectAsStateWithLifecycle()
    LaunchedEffect(autoEnhancementOptimize) {
        playerState.autoEnhancementOptimize = autoEnhancementOptimize
    }
    val autoEnhancementDowngradeFloor by PlayerEnhancementPrefs.autoEnhancementDowngradeFloor.collectAsStateWithLifecycle()
    LaunchedEffect(autoEnhancementDowngradeFloor) {
        playerState.autoEnhancementDowngradeFloor = autoEnhancementDowngradeFloor
    }
    val gestureEnabled by PlayerEnhancementPrefs.gestureEnabled.collectAsStateWithLifecycle()
    val screenshotEnabled by PlayerEnhancementPrefs.screenshotEnabled.collectAsStateWithLifecycle()
    val framePreviewEnabled by PlayerEnhancementPrefs.framePreviewEnabled.collectAsStateWithLifecycle()
    val statsEnabled by PlayerEnhancementPrefs.statsEnabled.collectAsStateWithLifecycle()
    val hiddenMoreItems by PlayerMorePrefs.hiddenItems.collectAsStateWithLifecycle()
    var showSuperResolutionPanel by remember { mutableStateOf(false) }
    val displayTitle = title.ifBlank {
        resolvedFile?.name ?: parsedUri.lastPathSegment.orEmpty()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (playUrl != null) {
            VideoPlayer(
                modifier = Modifier.fillMaxSize(),
                url = playUrl,
                videoPosition = 0L,
                playerState = playerState,
                releaseOnDispose = false,
                gestureEnabled = gestureEnabled,
                onBackPress = { exitPlayer() },
                onError = { error, _ ->
                    failAndExit("播放失败：${error?.message ?: "无法打开该视频"}")
                },
                overlay = {},
                controller = {
                    VideoPlayerControl(
                        state = playerState,
                        title = displayTitle,
                        danmakuEnabled = false,
                        onBackClick = { exitPlayer() },
                        screenshotEnabled = screenshotEnabled,
                        framePreviewEnabled = framePreviewEnabled,
                        statsEnabled = statsEnabled,
                        onSuperResolutionSettingsClick = { showSuperResolutionPanel = true },
                        onSuperResolutionConfigChange = { config ->
                            SuperResolutionPrefs.setMode(config.mode)
                            SuperResolutionPrefs.setQuality(config.quality)
                        },
                        moreConfig = PlayerMoreConfig(
                            onSuperResolution = { showSuperResolutionPanel = true },
                            hiddenItems = hiddenMoreItems,
                        ),
                    )
                },
            )
        }
        if (showSuperResolutionPanel) {
            SuperResolutionPanel(
                onDismiss = { showSuperResolutionPanel = false },
                resolutionText = playerState.kernel.getDiagnostics().videoResolution,
                supported = playerState.capabilities.supportsVideoEffects,
            )
        }
    }
}
