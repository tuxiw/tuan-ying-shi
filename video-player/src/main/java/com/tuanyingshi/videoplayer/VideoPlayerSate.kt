package com.tuanyingshi.videoplayer

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.OrientationEventListener
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.view.PixelCopy
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.Toast
import com.tuanyingshi.videoplayer.enhancement.ColorAssistMode
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementController
import com.tuanyingshi.videoplayer.enhancement.Anime4kMode
import com.tuanyingshi.videoplayer.enhancement.Anime4kQuality
import com.tuanyingshi.videoplayer.enhancement.SuperResolutionConfig
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementMode
import com.tuanyingshi.videoplayer.kernel.KernelCapabilities
import com.tuanyingshi.videoplayer.kernel.KernelDiscontinuityReason
import com.tuanyingshi.videoplayer.kernel.KernelEventListener
import com.tuanyingshi.videoplayer.kernel.KernelPlaybackState
import com.tuanyingshi.videoplayer.kernel.KernelRepeatMode
import com.tuanyingshi.videoplayer.kernel.KernelTrackInfo
import com.tuanyingshi.videoplayer.kernel.KernelVideoSize
import com.tuanyingshi.videoplayer.kernel.KernelWakeMode
import com.tuanyingshi.videoplayer.kernel.PlaybackError
import com.tuanyingshi.videoplayer.kernel.PlayerKernel
import com.tuanyingshi.videoplayer.kernel.createMedia3Kernel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 记住一个播放器状态。
 *
 * [kernelFactory] 是唯一与具体内核对接的注入点：默认创建 Media3 内核；
 * 换内核时宿主可传入自己的工厂，状态层与 UI 层无需改动。
 */
@Composable
fun rememberVideoPlayerState(
    hideControllerAfterMs: Long = 6000,
    videoPositionPollInterval: Long = 500,
    isAutoOrientation: Boolean = true,
    context: Context = LocalContext.current,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
    kernelFactory: (Context) -> PlayerKernel = { createMedia3Kernel(it) },
): VideoPlayerState = remember {
    VideoPlayerStateImpl(
        kernel = kernelFactory(context),
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager,
        window = (context as Activity).window,
        context = context,
        coroutineScope = coroutineScope,
        isAutoOrientation = isAutoOrientation,
        hideControllerAfterMs = hideControllerAfterMs,
        videoPositionPollInterval = videoPositionPollInterval,
    )
}

class VideoPlayerStateImpl(
    override val kernel: PlayerKernel,
    override val audioManager: AudioManager,
    override val window: Window,
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val isAutoOrientation: Boolean,
    override var hideControllerAfterMs: Long,
    private val videoPositionPollInterval: Long,
) : VideoPlayerState, KernelEventListener {
    /** 内核能力由当前内核决定；UI 据此隐藏不支持的入口，状态层据此拒绝无效设置。 */
    override val capabilities: KernelCapabilities get() = kernel.capabilities

    override val videoSize = mutableStateOf(KernelVideoSize())
    override val videoResizeMode = mutableStateOf(ResizeMode.Fit)
    override val videoScale = mutableFloatStateOf(1f)
    override val videoRotation = mutableFloatStateOf(0f)
    /** 画面平移偏移（像素）：双指拖动产生，放大后用来查看画面不同区域。 */
    override val videoOffsetX = mutableFloatStateOf(0f)
    override val videoOffsetY = mutableFloatStateOf(0f)
    override val videoPositionMs = mutableStateOf(0L)
    override val videoDurationMs = mutableStateOf(0L)

    override val isFullscreen = mutableStateOf(false)
    override val isPlaying = mutableStateOf(kernel.isPlaying)
    override val isLoading = mutableStateOf(true)
    /** 实时下载速率（字节/秒），由 [speedMeter] 基于媒体分片下载量滑动窗口估算；空闲时回落到 0。 */
    override val downloadSpeedBps = mutableStateOf(0L)
    override val isEnded = mutableStateOf(false)
    override val isError = mutableStateOf(false)
    override val playbackState = mutableStateOf(kernel.playbackState)

    /** 播放错误回调（内核 onPlayerError 时触发），供宿主做自动切线路等处理。 */
    override var onError: ((PlaybackError?) -> Unit)? = null

    /** 宿主注入的链路诊断日志出口；未注入时仍会写 logcat（tag=PlayerTrace）。 */
    override var onTrace: ((String) -> Unit)? = null

    override val isSeeking = mutableStateOf(false)
    override val isLongPress = mutableStateOf(false)
    override val isChangingVolume = mutableStateOf(false)
    override val isChangingBrightness = mutableStateOf(false)

    override val videoProgress = mutableStateOf(0F)
    override val videoBufferedProgress = mutableStateOf(0F)
    override val volumeBrightnessProgress = mutableStateOf(0F)

    override val speedText = mutableStateOf("倍速")
    override val resizeText = mutableStateOf("适应")

    override val isOptionsUiVisible = mutableStateOf(false)
    override val isControlUiVisible = mutableStateOf(false)
    override val isSpeedUiVisible = mutableStateOf(false)
    override val isResizeUiVisible = mutableStateOf(false)
    override val isEpisodeUiVisible = mutableStateOf(false)
    override val isMoreUiVisible = mutableStateOf(false)
    override val moreFocus = mutableStateOf(MoreFocus.NONE)

    // ===== 视频画质增强 =====
    private val enhancementController: VideoEnhancementController =
        kernel.createEnhancementController(coroutineScope.coroutineContext)
    override val enhancementMode = mutableStateOf(VideoEnhancementMode.OFF)
    override val superResolutionConfig = mutableStateOf(SuperResolutionConfig.DEFAULT)
    override val colorAssistMode = mutableStateOf(ColorAssistMode.OFF)
    override val loopMode = mutableStateOf(LoopMode.NONE)
    override val mirrorEnabled = mutableStateOf(false)
    override val flipVerticalEnabled = mutableStateOf(false)
    override var backgroundAudioEnabled: Boolean = false
        set(value) {
            field = value
            // 熄屏后仍要出声就必须持有唤醒锁：否则 CPU 一睡，播放立刻停。
            // 网络流用 WAKE_MODE_NETWORK（同时保住 Wi-Fi），关闭时显式回到 NONE 释放。
            runCatching {
                kernel.setWakeMode(if (value) KernelWakeMode.NETWORK else KernelWakeMode.NONE)
            }
        }
    override var autoEnhancementOptimize: Boolean = true
    override var inPipMode: Boolean = false
    override var resumeOnReturn: Boolean = false
    override var pipToggleSize: (() -> Unit)? = null

    /**
     * 视频手势层单击拦截钩子（宿主注入，如点击弹幕时间戳跳转）。
     * 入参为点击点相对播放器窗口的根坐标；返回 true 表示已消费，不再触发默认的显隐控制条。
     */
    override var onTapInterceptor: ((rootX: Float, rootY: Float) -> Boolean)? = null
    /** 视频手势层左上角在窗口根坐标系中的位置，由手势层 onGloballyPositioned 上报。 */
    override var gestureOriginInRoot: Offset = Offset.Zero

    /** 播放设置项：长按倍速（默认 2x）。宿主可在设置变更后实时同步。 */
    override var longPressSpeed: Float = 2f
    /** 快进 / 快退步长：Media3 只在 Builder 上暴露增量设置，运行期改设置用控制层自己 seek。 */
    override var seekIncrementMs: Long = 15_000L
    /** 播放设置项：禁用控制层 / 缓冲浮层的淡入淡出动画。 */
    override var animationsEnabled: Boolean = true
    /** 长按前的基准倍速；长按被打断（切集 / 离开页面）时用它精确还原，避免倍速残留。 */
    private var speedBeforeLongPress: Float? = null

    /** 低帧率持续起始时刻（elapsedRealtime 毫秒）；0 表示当前不处于低帧率状态。 */
    private var lowFpsSinceMs = 0L

    /** 自动降级下限：自动降档不会低于此档（默认性能模式，绝不自动彻底关闭）。 */
    override var autoEnhancementDowngradeFloor: VideoEnhancementMode = VideoEnhancementMode.PERFORMANCE

    // ===== 截图 / 信息层 / 进度预览 =====
    override val showStats = mutableStateOf(false)
    override val playerStats = mutableStateOf(PlayerStats())
    override val scrubPreviewPositionMs = mutableStateOf<Long?>(null)
    /** 承载画面的 View（现在是 TextureView，保留 View 类型以便将来换回 SurfaceView）。 */
    private var videoViewRef: View? = null
    /** 输出 Surface 是否已就绪；与增强控制器的同名门控保持同步，供错误自愈与 prepare 门控判定。 */
    override val outputSurfaceReady = mutableStateOf(false)
    private val surfaceReady get() = outputSurfaceReady.value
    /** 同一装载周期内 Surface 时序错误的自愈次数，避免异常设备上无限重试。 */
    private var surfaceRecoveryAttempts = 0
    /** 播放器容器（视口）尺寸，来自 onSizeChanged；用于收敛平移范围。 */
    private var viewportWidth = 0
    private var viewportHeight = 0
    /** 最近一次双指缩放 / 旋转事件的时间戳（uptimeMillis）；0 表示从未触发。 */
    override var lastTransformGestureMs: Long = 0L

    /**
     * 切集链路诊断日志：所有播放器内部关键节点统一走这里。
     * 每行自动带当前装载 key，便于把 UI 点击 / ViewModel 解析 / ExoPlayer 回调串成一条时间线。
     * 不使用 app 模块的日志工具（video-player 无此依赖），宿主可通过 [onTrace] 接入自己的持久化日志。
     */
    override fun trace(message: String) {
        val line = "key=${loadedSourceKey ?: "-"} $message"
        android.util.Log.d("PlayerTrace", line)
        onTrace?.invoke(line)
    }

    private fun playbackStateName(state: KernelPlaybackState): String = KernelPlaybackState.shortName(state)

    /** 宿主追加的内核无关监听器（弹幕跟随倍速 / seek 重排等），与状态层一起接收内核事件。 */
    private val externalListeners = mutableListOf<KernelEventListener>()

    init {
        // 状态层自身作为主监听者注册；此后所有内核事件都走 KernelEventListener 回调。
        kernel.addListener(this)
    }

    // 轨道上报的静态信息，由 onTracksChanged 填充；实测帧率 / 实测码率单独维护后合并进 playerStats
    private var trackResolution = "—"
    private var trackCodec = "—"
    private var trackBitrateKbps = 0
    private var trackFrameRate = 0f
    private var measuredFrameRate = 0f
    /** 实测码率（kbps）：由内核按「分片字节数 / 分片时长」滑动平均得到；0 表示尚未测到。 */
    private var measuredBitrateKbps = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 合并轨道静态信息与实测值：
     * - 帧率：优先轨道上报值，取不到才用实测渲染帧率；
     * - 码率：优先实测值（真实），测不到（如一次性加载的本地文件）才用轨道声明值，
     *   此时 [PlayerStats.bitrateEstimated] 为 false（声明值不需要标注估算）。
     */
    private fun refreshStats() {
        val bitrate = if (measuredBitrateKbps > 0) measuredBitrateKbps else trackBitrateKbps
        playerStats.value = PlayerStats(
            resolution = trackResolution,
            codec = trackCodec,
            bitrateKbps = bitrate,
            bitrateEstimated = trackBitrateKbps <= 0 && measuredBitrateKbps > 0,
            frameRate = if (trackFrameRate > 0f) trackFrameRate else measuredFrameRate,
        )
    }

    /**
     * 低帧率监测：每帧率采样刷新时被调用（来自 [frameRateMeter] 的主线程回投）。
     *
     * 仅当「自动降级」开启、当前处于某个超分档位、且实测帧率持续低于 [LOW_FPS_THRESHOLD]
     * 超过 [LOW_FPS_SUSTAIN_MS] 时，自动把档位降一档（质量→性能→关闭）并提示用户。
     * 这样既能在设备性能不足时主动改善卡顿，又不会反复抖动（每次降级后清空计时，也绝不自动升档）。
     */
    private fun monitorFrameRate() {
        // 无特效能力的内核（系统 MediaPlayer 等）不会上报帧率，也不该触发增强降级。
        if (!capabilities.supportsVideoEffects) {
            lowFpsSinceMs = 0L
            return
        }
        if (!autoEnhancementOptimize) {
            lowFpsSinceMs = 0L
            return
        }
        val mode = enhancementMode.value
        if (mode == VideoEnhancementMode.OFF) {
            lowFpsSinceMs = 0L
            return
        }
        val fps = measuredFrameRate
        // 0（尚未测到）或异常高值都不计入；只盯「明显偏低」的区间
        if (fps < 1f || fps >= LOW_FPS_THRESHOLD) {
            lowFpsSinceMs = 0L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (lowFpsSinceMs == 0L) {
            lowFpsSinceMs = now
            return
        }
        if (now - lowFpsSinceMs >= LOW_FPS_SUSTAIN_MS) {
            autoDowngradeEnhancement()
            lowFpsSinceMs = 0L
        }
    }

    /**
     * 按设备性能自动降一档画质增强，并提示用户当前帧率。
     *
     * 受 [autoEnhancementDowngradeFloor] 约束——自动降级不会低于该档：
     * - 下限为性能模式（默认）时，质量档会自动降到性能档，但**不会自动彻底关闭**，把最终开关留给用户；
     *   若已在性能档（或下限）仍偏低，仅提示，不越权替用户关闭。
     * - 下限为关闭时，才允许一路降到关闭画质增强（原行为）。
     */
    private fun autoDowngradeEnhancement() {
        val cur = enhancementMode.value
        val floor = autoEnhancementDowngradeFloor
        // 档位排序：质量(3) > 均衡(2) > 性能(1) > 关闭(0)。自动降级只向下走一档，
        // 且不会低于「下限」档（floor）。这样低端机开启质量 / 均衡时，帧率过低会被自动降到更轻的档，
        // 但不越权替用户彻底关闭（除非下限本身设为关闭）。
        val rank = mapOf(
            VideoEnhancementMode.OFF to 0,
            VideoEnhancementMode.PERFORMANCE to 1,
            VideoEnhancementMode.BALANCED to 2,
            VideoEnhancementMode.QUALITY to 3,
        )
        val candidate = when (cur) {
            VideoEnhancementMode.QUALITY -> VideoEnhancementMode.BALANCED
            VideoEnhancementMode.BALANCED -> VideoEnhancementMode.PERFORMANCE
            VideoEnhancementMode.PERFORMANCE -> VideoEnhancementMode.OFF
            else -> cur
        }
        val next = if (candidate != cur && (rank[candidate] ?: 0) >= (rank[floor] ?: 0)) candidate else cur
        val fpsText = measuredFrameRate.toInt().toString()
        if (next != cur) {
            setEnhancementMode(next)
            val tip = when (next) {
                VideoEnhancementMode.BALANCED -> "画质增强帧率过低（约 ${fpsText} fps），已自动降级为均衡模式"
                VideoEnhancementMode.PERFORMANCE -> "画质增强帧率过低（约 ${fpsText} fps），已自动降级为性能模式"
                else -> "画质增强帧率过低（约 ${fpsText} fps），已自动关闭"
            }
            Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
        } else {
            // 已到自动降级下限仍偏低：仅提示，不自动关闭，避免越权替用户关掉画质增强。
            Toast.makeText(
                context,
                "画质增强帧率仍偏低（约 ${fpsText} fps），可手动降低或关闭",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * 当拖动Slider或屏幕时，更新Slider进度条位置
     */
    override val onSeeking: (Float) -> Unit
        get() = {
            controlUiLastInteractionMs = 0
            isSeeking.value = true
            isEnded.value = false
            if (!isControlUiVisible.value) showControlUi()
            this.videoProgress.value = it
        }

    /**
     * 当拖动Slider或屏幕结束时，更新视频播放位置
     */
    override val onSeeked: () -> Unit
        get() = {
            isSeeking.value = false
            kernel.seekTo((kernel.durationMs * videoProgress.value).toLong())
        }

    /**
     * 当点Slider时，更改进度条的值和视频播放进度
     */
    override val onClickSlider: (progress: Float) -> Unit
        get() = { progress ->
            controlUiLastInteractionMs = 0
            isEnded.value = false
            this.videoProgress.value = progress
            kernel.seekTo((kernel.durationMs * videoProgress.value).toLong())
        }

    override fun onChangeVolume(value: Float) {
        isChangingVolume.value = true
        volumeBrightnessProgress.value = value
    }

    override fun onChangeBrightness(value: Float) {
        isChangingBrightness.value = true
        volumeBrightnessProgress.value = value
    }

    override fun onChanged() {
        isChangingVolume.value = false
        isChangingBrightness.value = false
    }

    override fun onLongPress() {
        // 只在第一次按下时记录基准，避免手势重复触发导致倍速成倍叠加。
        if (isLongPress.value) return
        isLongPress.value = true
        speedBeforeLongPress = kernel.playbackSpeed
        control.setPlaybackSpeed(longPressSpeed)
    }

    override fun onDisLongPress() {
        if (!isLongPress.value) return
        isLongPress.value = false
        val base = speedBeforeLongPress
        speedBeforeLongPress = null
        if (base != null) control.setPlaybackSpeed(base)
    }

    /** 恢复长按倍速（切集 / 释放前调用），防止手势被打断后倍速永久残留。 */
    private fun restoreSpeedAfterLongPress() {
        if (!isLongPress.value && speedBeforeLongPress == null) return
        isLongPress.value = false
        val base = speedBeforeLongPress
        speedBeforeLongPress = null
        if (base != null) control.setPlaybackSpeed(base)
    }

    override val control = object : VideoPlayerControl {
        override fun play() {
            controlUiLastInteractionMs = 0
            kernel.play()
        }

        override fun pause() {
            controlUiLastInteractionMs = 0
            kernel.pause()
        }

        override fun forward() {
            controlUiLastInteractionMs = 0
            val target = kernel.currentPositionMs + seekIncrementMs
            kernel.seekTo(if (kernel.durationMs > 0) target.coerceAtMost(kernel.durationMs) else target)
        }

        override fun rewind() {
            controlUiLastInteractionMs = 0
            kernel.seekTo((kernel.currentPositionMs - seekIncrementMs).coerceAtLeast(0L))
        }

        override fun skip(skipMs: Long) {
            controlUiLastInteractionMs = 0
            if (videoDurationMs.value == 0L) return
            val positionMs = (kernel.currentPositionMs + skipMs).coerceIn(0, videoDurationMs.value)
            kernel.seekTo(positionMs)
        }

        override fun retry() {
            isError.value = false
            isLoading.value = true
            kernel.prepare()
        }

        override fun replayCurrent(positionMs: Long) {
            controlUiLastInteractionMs = 0
            isError.value = false
            isLoading.value = true
            // 「刷新 / 重播」只重新播放**当前已装载的地址**：不重新解析直链、不改 playbackKey，
            // 因此装载 effect 不会重跑、surface 也不会被触碰（避免 seek/换源时的卡帧与 ANR）。
            // 顺序与装载 effect 一致：先 prepare 当前 MediaItem，再从指定进度续播。
            kernel.prepare()
            kernel.seekTo(positionMs.coerceAtLeast(0L))
            kernel.playWhenReady = true
            showControlUi()
        }

        override fun setFullscreen(value: Boolean) {
            controlUiLastInteractionMs = 0
            isFullscreen.value = value
            // 三个播放页均关闭重力自动旋屏（isAutoOrientation=false），
            // 因此全屏状态必须与 Activity 方向同步：只改 isFullscreen 会出现「图标变了但屏幕没转」。
            (context as? Activity)?.let { activity ->
                runCatching {
                    activity.requestedOrientation = if (value) {
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }
        }

        override fun toggleScreenOrientation() {
            val activity = context as? Activity ?: return
            controlUiLastInteractionMs = 0
            val isLandscape =
                activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val target = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            isFullscreen.value = !isLandscape
            runCatching { activity.requestedOrientation = target }
        }

        override fun setVideoResize(mode: ResizeMode) {
            controlUiLastInteractionMs = 0
            videoResizeMode.value = mode
            // 同步「画面尺寸」行显示的当前值：宿主一进入播放页就会按偏好设置一次，
            // 若不同步文字，「更多」面板里会一直显示默认的「适应」而不管实际比例。
            resizeText.value = resizeLabel(mode)
        }

        override fun setPlaybackSpeed(speed: Float) {
            kernel.setPlaybackSpeed(speed)
            // 同步倍速文字：底栏与「更多」面板都读它。长按倍速（onLongPress）也走这里，
            // 否则手势改了速度而界面上的文字还停在旧值。
            speedText.value = "${speed}x"
        }
    }

    override fun setLoading(loading: Boolean) {
        isLoading.value = loading
    }

    private var pollVideoPositionJob: Job? = null
    private var controlUiLastInteractionMs = 0L

    override fun hideControlUi() {
        controlUiLastInteractionMs = 0
        isControlUiVisible.value = false
        pollVideoPositionJob?.cancel()
        pollVideoPositionJob = null
    }

    override fun showControlUi() {
        controlUiLastInteractionMs = 0
        isControlUiVisible.value = true
        pollVideoPositionJob?.cancel()
        pollVideoPositionJob = coroutineScope.launch {
            while (true) {
                val dur = videoDurationMs.value
                if (dur > 0) {
                    val cur = kernel.currentPositionMs
                    // 防止「播放进度超出视频总长度」（超分切换重建特效管线时，currentPosition 可能瞬间
                    // 读到大于时长的异常值）：展示用的进度与位置一律以真实时长为上界夹紧。
                    val pos = if (cur > dur) dur else cur
                    videoPositionMs.value = pos
                    if (!isSeeking.value) {
                        // 播放进度
                        videoProgress.value =
                            (pos.toFloat() / dur).coerceIn(0f, 1f)
                        // 缓冲进度
                        videoBufferedProgress.value =
                            (kernel.bufferedPositionMs / dur.toFloat()).coerceIn(0f, 1f)
                    }
                } else {
                    if (!isSeeking.value) {
                        videoProgress.value = 0f
                        videoBufferedProgress.value = 0f
                    }
                }
                // 任一功能面板（倍速 / 画面尺寸 / 选集 / 更多）打开时暂停自动隐藏计时：
                // 否则用户慢慢挑选项时，6 秒一到控制层会连面板一起消失。
                val panelOpen = isSpeedUiVisible.value || isResizeUiVisible.value ||
                    isEpisodeUiVisible.value || isMoreUiVisible.value
                controlUiLastInteractionMs = if (panelOpen) {
                    0L
                } else {
                    controlUiLastInteractionMs + videoPositionPollInterval
                }

                delay(videoPositionPollInterval)
                if (controlUiLastInteractionMs >= hideControllerAfterMs) {
                    hideControlUi()
                    break
                }
            }
        }
    }

    override fun setSpeedText(text: String) {
        speedText.value = text
    }

    override fun setResizeText(text: String) {
        resizeText.value = text
    }

    override fun hideOptionsUi() {
        isOptionsUiVisible.value = true
    }

    override fun showOptionsUi() {
        isOptionsUiVisible.value = false
    }

    override fun showSpeedUi() {
        // 注意：不能 hideControlUi()，否则会把整个控制层（含本面板）一起收起，表现为「点了倍速按钮 UI 消失」。
        // 面板渲染于控制层内部，保持控制层可见即可；showControlUi 顺便重置自动隐藏计时器。
        isSpeedUiVisible.value = true
        showControlUi()
    }

    override fun hideSpeedUi() {
        isSpeedUiVisible.value = false
    }

    override fun showResizeUi() {
        isResizeUiVisible.value = true
        showControlUi()
    }

    override fun hideResizeUi() {
        isResizeUiVisible.value = false
    }

    override fun showEpisodeUi() {
        isEpisodeUiVisible.value = true
        showControlUi()
    }

    override fun hideEpisodeUi() {
        isEpisodeUiVisible.value = false
    }

    override fun showMoreUi(focus: MoreFocus) {
        moreFocus.value = focus
        isMoreUiVisible.value = true
        // 同时收起其它面板，避免「更多」面板叠在倍速 / 选集之上
        isSpeedUiVisible.value = false
        isResizeUiVisible.value = false
        isEpisodeUiVisible.value = false
        showControlUi()
    }

    override fun hideMoreUi() {
        isMoreUiVisible.value = false
        // 聚焦只在「本次打开」有效：关掉面板就复位，下次从 ⋮ 进入时选集是收起的
        moreFocus.value = MoreFocus.NONE
    }

    override fun onIsPlayingChanged(isPlaying: Boolean, positionMs: Long, state: KernelPlaybackState) {
        this.isPlaying.value = isPlaying
        trace("isPlaying=$isPlaying position=$positionMs state=${playbackStateName(state)}")
        notifyExternal { it.onIsPlayingChanged(isPlaying, positionMs, state) }
    }

    override fun onPlaybackStateChanged(state: KernelPlaybackState, durationMs: Long, positionMs: Long) {
        // 仅在时长有效（>0）时更新，避免超分切换重建管线期间读到 0 / TIME_UNSET 导致画面异常。
        if (state == KernelPlaybackState.READY && durationMs > 0) {
            videoDurationMs.value = durationMs
        }
        this.playbackState.value = state
        trace(
            "playbackState=${playbackStateName(state)} duration=$durationMs " +
                "position=$positionMs loading=${isLoading.value}",
        )
        when (state) {
            KernelPlaybackState.IDLE -> Unit
            KernelPlaybackState.BUFFERING -> isLoading.value = true
            KernelPlaybackState.READY -> isLoading.value = false
            KernelPlaybackState.ENDED -> isEnded.value = true
        }
        notifyExternal { it.onPlaybackStateChanged(state, durationMs, positionMs) }
    }

    /** 把内核事件转发给宿主追加的监听者（弹幕等），单个监听者异常不影响状态层。 */
    private fun notifyExternal(block: (KernelEventListener) -> Unit) {
        synchronized(externalListeners) {
            for (listener in externalListeners) {
                runCatching { block(listener) }
            }
        }
    }

    /**
     * 记录「失去焦点前是否真的在播放」。仅当为 true 时，焦点恢复后才自动续播；
     * 否则（用户已手动暂停 / 本就未播放）焦点恢复也不应自动唤醒，避免「在别的 App
     * 看视频、对方结束后本播放器被自动唤起在后台播放」的诡异现象。
     */
    private var wasPlayingBeforeFocusLoss = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                // 只有之前因焦点被抢占而正在播放时才恢复；手动暂停 / 未播放的都不恢复。
                if (wasPlayingBeforeFocusLoss) {
                    wasPlayingBeforeFocusLoss = false
                    control.play() // 重新获得焦点，恢复播放
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                wasPlayingBeforeFocusLoss = false
                control.pause() // Permanent loss of audio focus，Pause playback immediately
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                wasPlayingBeforeFocusLoss = kernel.isPlaying
                control.pause() // 暂时失去音频焦点，暂停播放
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 暂时失去音频焦点，但可继续播放，系统默认降低音量；
                // 记下当前是否在播，便于焦点彻底恢复时（必要时）续播。
                wasPlayingBeforeFocusLoss = kernel.isPlaying
            }
        }
    }

    private val focusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).run {
            setAudioAttributes(AudioAttributes.Builder().run {
                setUsage(AudioAttributes.USAGE_MEDIA)
                setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                build()
            })
            setAcceptsDelayedFocusGain(true)
            setOnAudioFocusChangeListener(audioFocusChangeListener)
            build()
        }

    private val orientationEventListener = object : OrientationEventListener(context) {
        private var currentOrientation = 270
        private val activity = context as Activity
        override fun onOrientationChanged(orientation: Int) {
            if (!isFullscreen.value || orientation == ORIENTATION_UNKNOWN) {
                return
            }

            if (orientation in 261..279) {
                if (currentOrientation == 270) return
                currentOrientation = 270

                coroutineScope.launch {
                    delay(300)
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }

            } else if (orientation in 81..99) {
                if (currentOrientation == 90) return
                currentOrientation = 90

                coroutineScope.launch {
                    delay(300)
                    activity.requestedOrientation =
                        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                }
            }
        }

    }

    override fun onVideoSizeChanged(size: KernelVideoSize) {
        trace("videoSize callback ${size.width}x${size.height} ratio=${size.pixelWidthHeightRatio}")
        // 切集时内核会先上报 0x0 再解析出新尺寸：
        // 保留上一次的已知尺寸，避免「换集瞬间画面按 0 比例兜底被放大裁切」的闪烁；
        // 只有从未拿到过尺寸（真·无视频轨）时才采纳 0x0。
        if (size.width == 0 || size.height == 0) {
            if (this.videoSize.value.width == 0 && this.videoSize.value.height == 0) {
                this.videoSize.value = size
            }
            return
        }
        this.videoSize.value = size
        notifyExternal { it.onVideoSizeChanged(size) }
    }

    override fun onPlayerError(error: PlaybackError, positionMs: Long) {
        trace("onPlayerError ${error.brief()} position=$positionMs hasCallback=${onError != null}")
        // 超分（视频增强）失败时优先自愈：自动降级/关闭并恢复播放，不让播放器卡在错误页。
        if (tryRecoverFromEnhancementFailure(error)) {
            trace("onPlayerError recovered by enhancement downgrade")
            return
        }
        isError.value = true
        onError?.invoke(error)
        notifyExternal { it.onPlayerError(error, positionMs) }
    }

    /**
     * 超分（视频增强）导致播放失败时的自动降级/关闭并恢复播放。
     *
     * 特效管线失败时内核上报的错误 cause 链里带着特效异常；这里识别这类失败，
     * 沿「质量 -> 性能 -> 关闭」降级链自动退让并重新 prepare 恢复播放。
     *
     * @return true 表示已自行处理（不再走普通错误流程，也就不会误触发宿主的自动切线路）
     */
    private fun tryRecoverFromEnhancementFailure(error: PlaybackError): Boolean {
        if (!capabilities.supportsVideoEffects) return false
        if (!isVideoEffectFailure(error)) return false
        // 详细超分配置 / 色彩辅助与旧四档画质增强共用同一条 GL 管线，
        // 任一开启都必须纳入自愈判定，否则会在出错时直接把播放错误抛给宿主。
        val anyEffectOn = enhancementMode.value != VideoEnhancementMode.OFF ||
            superResolutionConfig.value.enabled ||
            colorAssistMode.value != ColorAssistMode.OFF
        if (!anyEffectOn) return false

        val positionMs = kernel.currentPositionMs

        // A. Surface 时序类失败（典型：外部 intent 冷启动时窗口/SurfaceTexture 尚未就绪）：
        //    不是着色器不可用，不应关闭或降级用户的超分设置。清空 GL 管线、必要时重绑
        //    Surface 后裸流重新起播，首帧与 Surface 均就绪时再挂回原档位。
        if (isSurfaceNotReadyFailure(error) && surfaceRecoveryAttempts < 1) {
            surfaceRecoveryAttempts++
            trace("enhancement recovery surface-not-ready, retry without downgrade position=$positionMs")
            enhancementController.setPlaybackStarted(false)
            if (surfaceReady) rebindVideoSurface()
            isError.value = false
            isLoading.value = true
            kernel.prepare()
            if (positionMs > 0) kernel.seekTo(positionMs)
            kernel.playWhenReady = true
            return true
        }

        // B. 真正的特效 / 着色器失败：沿「质量 -> 性能 -> 关闭」降级并重新 prepare 恢复播放。
        //    先移除出问题的 effect graph（先裸流起播、首帧后再挂增强），并把详细超分与
        //    色彩辅助一并关掉，否则控制器会按期望档位反复重挂、反复报错。
        val current = enhancementMode.value
        val fallback =
            if (current == VideoEnhancementMode.QUALITY) VideoEnhancementMode.PERFORMANCE
            else VideoEnhancementMode.OFF

        trace("enhancement recovery fallback=$fallback position=$positionMs")
        enhancementController.setPlaybackStarted(false)
        setEnhancementMode(fallback)
        if (fallback == VideoEnhancementMode.OFF) {
            setSuperResolutionConfig(SuperResolutionConfig.DEFAULT)
            setColorAssistMode(ColorAssistMode.OFF)
        }

        Toast.makeText(
            context,
            if (fallback == VideoEnhancementMode.OFF) {
                "画质增强不可用，已自动关闭并恢复播放"
            } else {
                "高质量超分不可用，已自动降级为性能模式"
            },
            Toast.LENGTH_LONG,
        ).show()

        isError.value = false
        isLoading.value = true
        kernel.prepare()
        if (positionMs > 0) kernel.seekTo(positionMs)
        kernel.playWhenReady = true
        return true
    }

    /** 判断错误是否来自特效管线：内核无关的错误模型已封装 cause 链识别，这里再补 errorCodeName 匹配。 */
    private fun isVideoEffectFailure(error: PlaybackError): Boolean =
        error.isVideoEffectFailure ||
            error.errorCodeName.contains("VideoFrame", ignoreCase = true) ||
            error.errorCodeName.contains("VideoSink", ignoreCase = true)

    /** 区分「输出 Surface 尚未就绪」导致的 EGL 失败与真正的着色器/性能不兼容。 */
    private fun isSurfaceNotReadyFailure(error: PlaybackError): Boolean {
        val message = buildString {
            append(error.errorMessage.orEmpty())
            var cause = error.errorCause
            var depth = 0
            while (cause != null && depth < 16) {
                append(' ').append(cause.message.orEmpty())
                cause = cause.cause
                depth++
            }
        }
        return message.contains("valid Surface", ignoreCase = true) ||
            message.contains("eglCreateWindowSurface", ignoreCase = true) ||
            message.contains("createEglSurface", ignoreCase = true)
    }

    override fun onRenderedFirstFrame(positionMs: Long, state: KernelPlaybackState) {
        trace("onRenderedFirstFrame position=$positionMs state=${playbackStateName(state)}")
        surfaceRecoveryAttempts = 0
        isError.value = false
        isEnded.value = false
        // 首帧已真正上屏 → 此刻才允许挂画质增强 / 色彩辅助特效管线。
        // 这是「先播放、再增强」的核心：着色器编译不再阻塞 prepare / 首帧，
        // 从根本上避免切集转圈后报播放错误、首次进入黑屏。
        enhancementController.setPlaybackStarted(true)
        notifyExternal { it.onRenderedFirstFrame(positionMs, state) }
    }

    // ===== 内核实测指标 / 其它事件：状态层合并后转发给宿主监听者 =====

    override fun onFrameRateSampled(fps: Float) {
        measuredFrameRate = fps
        refreshStats()
        monitorFrameRate()
        notifyExternal { it.onFrameRateSampled(fps) }
    }

    override fun onBitrateSampled(kbps: Long) {
        measuredBitrateKbps = kbps.toInt()
        refreshStats()
        notifyExternal { it.onBitrateSampled(kbps) }
    }

    override fun onDownloadSpeedSampled(bps: Long) {
        downloadSpeedBps.value = bps
        notifyExternal { it.onDownloadSpeedSampled(bps) }
    }

    override fun onPlaybackSpeedChanged(speed: Float) {
        notifyExternal { it.onPlaybackSpeedChanged(speed) }
    }

    override fun onPositionDiscontinuity(reason: KernelDiscontinuityReason, positionMs: Long) {
        notifyExternal { it.onPositionDiscontinuity(reason, positionMs) }
    }

    // ===== 视频画质增强 / 截图 / 信息层 / 进度预览 =====

    override fun setSuperResolutionConfig(config: SuperResolutionConfig) {
        // 能力降级：无 Effect 管线的内核强制保持关闭。
        val target = if (capabilities.supportsVideoEffects) config else SuperResolutionConfig.DEFAULT
        superResolutionConfig.value = target
        enhancementController.setSuperResolution(target)
        val mapped = target.toEnhancementMode()
        enhancementMode.value = mapped
        enhancementController.setMode(mapped)
        lowFpsSinceMs = 0L
        stabilizePositionAfterEffectSwitch()
    }

    override fun setEnhancementMode(mode: VideoEnhancementMode) {
        // 能力降级：无 Effect 管线的内核强制保持关闭，避免宿主偏好把状态标成「已开启」
        // 却完全没有画面效果（也会误触发低帧率自动降级与恢复逻辑）。
        val target = if (capabilities.supportsVideoEffects) mode else VideoEnhancementMode.OFF
        enhancementController.setMode(target)
        enhancementMode.value = target
        // 详细超分配置与旧四档双向同步：自动降级 / 设置页切档时同步降低详细超分负载。
        val cur = superResolutionConfig.value
        val nextSr = when (target) {
            VideoEnhancementMode.OFF -> SuperResolutionConfig.DEFAULT
            else -> {
                val base = if (cur.enabled) cur else cur.copy(mode = Anime4kMode.A)
                when (target) {
                    VideoEnhancementMode.QUALITY -> base
                    VideoEnhancementMode.BALANCED ->
                        if (base.quality == Anime4kQuality.HIGH) base.copy(quality = Anime4kQuality.BALANCED) else base
                    VideoEnhancementMode.PERFORMANCE ->
                        if (base.quality != Anime4kQuality.FAST) base.copy(quality = Anime4kQuality.FAST) else base
                    VideoEnhancementMode.OFF -> SuperResolutionConfig.DEFAULT
                }
            }
        }
        if (nextSr != cur) {
            superResolutionConfig.value = nextSr
            enhancementController.setSuperResolution(nextSr)
        }
        // 用户/自动刚切换档位：清空低帧率计时，避免刚升档就被旧采样误判自动降回。
        lowFpsSinceMs = 0L
        stabilizePositionAfterEffectSwitch()
    }

    /** 特效切换后重新对齐时长 / 展示进度，避免短暂复位导致「进度超出总长度」。 */
    private fun stabilizePositionAfterEffectSwitch() {
        coroutineScope.launch {
            delay(500)
            val d = kernel.durationMs
            if (d > 0 && videoDurationMs.value <= 0) videoDurationMs.value = d
            val cur = kernel.currentPositionMs
            if (videoDurationMs.value > 0 && cur > videoDurationMs.value) {
                videoPositionMs.value = videoDurationMs.value
            }
        }
    }

    override fun setViewportSize(width: Int, height: Int) {
        val sizeChanged = width != viewportWidth || height != viewportHeight
        if (sizeChanged) {
            trace("setViewportSize ${viewportWidth}x${viewportHeight} -> ${width}x${height} playing=${kernel.isPlaying}")
        }
        viewportWidth = width
        viewportHeight = height
        enhancementController.setViewportSize(width, height)
        // 视口变化（旋转屏幕 / 进出全屏）后旧的平移量可能越界，重新收敛。
        clampVideoOffset()
        // clamp 直接改了平移 State，必须同步回 View，否则画面还停在旧平移量上。
        applyVideoTransform()
        // 暂停态下 TextureView 不再产出新帧：全屏切换改变了 View 尺寸，但 SurfaceTexture
        // 里仍是按旧尺寸渲染的最后一帧，被映射到新尺寸后表现为「画面大小不正确」。
        // 推迟到下一帧重绑 surface，让 ExoPlayer 把当前帧按新尺寸重新渲染一次
        // （与换集 / 小窗重组同一手段：只重绑 surface、不改进度；播放中由新帧自然刷新，无需处理）。
        if (sizeChanged && width > 0 && height > 0 && !kernel.isPlaying) {
            trace("setViewportSize schedule rebind (paused)")
            videoViewRef?.post { rebindVideoSurface() }
        }
    }

    override fun setColorAssistMode(mode: ColorAssistMode) {
        val target = if (capabilities.supportsVideoEffects) mode else ColorAssistMode.OFF
        enhancementController.setColorMode(target)
        colorAssistMode.value = target
    }

    override fun setLoopMode(mode: LoopMode) {
        loopMode.value = mode
        // 只有「单集循环」能交给播放器自己（REPEAT_MODE_ONE）；
        // 「列表循环」需要跨集切换，由宿主在播放结束回调里处理。
        kernel.setRepeatMode(if (mode == LoopMode.SINGLE) KernelRepeatMode.ONE else KernelRepeatMode.OFF)
    }

    override fun setMirrorEnabled(enabled: Boolean) {
        mirrorEnabled.value = enabled
        applyVideoTransform()
    }

    override fun setFlipVerticalEnabled(enabled: Boolean) {
        flipVerticalEnabled.value = enabled
        applyVideoTransform()
    }

    override fun setVideoTransform(scale: Float, rotationDeg: Float) {
        // 收敛范围：太小看不清、太大单帧内存与绘制开销都失控；旋转归一化到 (-180, 180]。
        val clamped = if (scale.isFinite()) scale.coerceIn(MIN_VIDEO_SCALE, MAX_VIDEO_SCALE) else 1f
        val deg = if (rotationDeg.isFinite()) rotationDeg % 360f else 0f
        val normalized = when {
            deg > 180f -> deg - 360f
            deg <= -180f -> deg + 360f
            else -> deg
        }
        if (clamped == videoScale.value && normalized == videoRotation.value) return
        videoScale.value = clamped
        videoRotation.value = normalized
        // 缩放变小后原平移量可能越界，按新缩放重新收敛，避免画面被拖到看不见。
        clampVideoOffset()
        applyVideoTransform()
    }

    override fun panVideo(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return
        videoOffsetX.value += dx
        videoOffsetY.value += dy
        clampVideoOffset()
        applyVideoTransform()
    }

    /**
     * 以双指中点为锚点应用变换，让「手指在哪缩放哪里就缩放」。
     *
     * View 的实际变换链是：绕 View 中心缩放 + 旋转，再叠加 translation。
     * 若希望屏幕点 P_old 处的内容在变换后仍落在 P_new，需要反解出新的平移量：
     *
     *   v     = P_old - C - T                       （锚点相对变换后画面中心的偏移）
     *   w     = R(θ_new) · S(±zoom, zoom) · R(-θ_old) · v
     *   T_new = P_new - C - w
     *
     * 这个式子同时覆盖了三种效果：
     *   - 只移动锚点（zoom=1、角度不变）→ 退化为等量平移，跟手拖动；
     *   - 缩放 / 旋转时锚点不动 → 画面围绕手指缩放 / 旋转，不再固定以中心为轴。
     * 镜像开关在手势期间不变，新旧缩放矩阵的镜像符号相消，无需额外处理。
     */
    override fun transformAtFocal(
        scale: Float,
        rotationDeg: Float,
        prevFocalX: Float,
        prevFocalY: Float,
        focalX: Float,
        focalY: Float,
    ) {
        if (!prevFocalX.isFinite() || !prevFocalY.isFinite() ||
            !focalX.isFinite() || !focalY.isFinite()
        ) return

        val targetScale = if (scale.isFinite()) scale.coerceIn(MIN_VIDEO_SCALE, MAX_VIDEO_SCALE) else 1f
        val deg = if (rotationDeg.isFinite()) rotationDeg % 360f else 0f
        val targetRotation = when {
            deg > 180f -> deg - 360f
            deg <= -180f -> deg + 360f
            else -> deg
        }
        val currentScale = videoScale.value
        val currentRotation = videoRotation.value
        // 用 clamp 后的真实比例算补偿，缩放到上下限时才不会把画面推飞。
        val zoom = if (currentScale > 0f) targetScale / currentScale else 1f
        if (targetScale == currentScale && targetRotation == currentRotation &&
            prevFocalX == focalX && prevFocalY == focalY
        ) return

        // pointer position 与 View 共用同一坐标系（容器左上角为原点），C 取 View 中心。
        val centerX = (videoViewRef?.width ?: viewportWidth).toFloat() / 2f
        val centerY = (videoViewRef?.height ?: viewportHeight).toFloat() / 2f
        val vx = prevFocalX - centerX - videoOffsetX.value
        val vy = prevFocalY - centerY - videoOffsetY.value

        val oldRad = Math.toRadians(currentRotation.toDouble())
        val newRad = Math.toRadians(targetRotation.toDouble())
        // 逆旋转 R(-θ_old) · v（R(-θ) = [[cos, sin], [-sin, cos]]）
        val cosOld = kotlin.math.cos(oldRad).toFloat()
        val sinOld = kotlin.math.sin(oldRad).toFloat()
        val ux = vx * cosOld + vy * sinOld
        val uy = -vx * sinOld + vy * cosOld
        // 缩放补偿：S_new · S_old⁻¹ 的镜像符号相消，直接是 zoom（见上）。
        val sx = zoom * ux
        val sy = zoom * uy
        // 正旋转 R(θ_new) · ...
        val cosNew = kotlin.math.cos(newRad).toFloat()
        val sinNew = kotlin.math.sin(newRad).toFloat()
        val wx = sx * cosNew - sy * sinNew
        val wy = sx * sinNew + sy * cosNew

        videoScale.value = targetScale
        videoRotation.value = targetRotation
        videoOffsetX.value = focalX - centerX - wx
        videoOffsetY.value = focalY - centerY - wy
        clampVideoOffset()
        applyVideoTransform()
    }

    /**
     * 把平移偏移收敛到「画面至少还露出一角」的范围。
     *
     * 允许偏移的上限由 VideoView 放大后的尺寸与容器（视口）尺寸决定：
     *   maxOffset = (scaledSize - viewportSize) / 2 + 余量
     * 这样放大到 2x 时可以拖动约半个视口；未放大（≤1x）时基本不能拖，画面保持居中。
     * 余量让 1x 时也能有轻微拖动余量，但不至于把画面整个拖飞。
     */
    private fun clampVideoOffset() {
        val view = videoViewRef
        val scale = videoScale.value
        // 视口尺寸由 onSizeChanged 写入；尚未就绪时只做宽松约束。
        val viewportW = viewportWidth.toFloat()
        val viewportH = viewportHeight.toFloat()
        val contentW = (view?.width?.toFloat() ?: viewportW) * scale
        val contentH = (view?.height?.toFloat() ?: viewportH) * scale
        // 旋转 90° 时长宽互换，用外接盒做上限，保证任意角度都不把画面拖飞。
        val rot = Math.toRadians(videoRotation.value.toDouble())
        val cosR = kotlin.math.abs(kotlin.math.cos(rot)).toFloat()
        val sinR = kotlin.math.abs(kotlin.math.sin(rot)).toFloat()
        val spanW = contentW * cosR + contentH * sinR
        val spanH = contentW * sinR + contentH * cosR
        val maxX = maxOf(OFFSET_EDGE_SLACK, (spanW - viewportW) / 2f + OFFSET_EDGE_SLACK)
        val maxY = maxOf(OFFSET_EDGE_SLACK, (spanH - viewportH) / 2f + OFFSET_EDGE_SLACK)
        videoOffsetX.value = videoOffsetX.value.coerceIn(-maxX, maxX)
        videoOffsetY.value = videoOffsetY.value.coerceIn(-maxY, maxY)
    }

    override fun resetVideoTransform() {
        videoOffsetX.value = 0f
        videoOffsetY.value = 0f
        setVideoTransform(1f, 0f)
    }

    /**
     * 把「镜像 / 缩放 / 旋转 / 平移」落到承载画面的 View 上。
     *
     * 必须是 **TextureView** 才有效：SurfaceView 的内容不在应用窗口里（靠打孔合成），
     * 自 Android N 起只同步「位置 + 正向缩放」，**旋转与负缩放（镜像）都会被丢弃**
     * （CameraX PreviewView、VideoView.setRotation 都是同一个坑）。
     * TextureView 走正常 View 绘制链路，旋转 / 镜像 / 缩放 / 平移全部支持。
     * 只影响视频层，弹幕与控制层不受影响。
     */
    private fun applyVideoTransform() {
        val view = videoViewRef ?: return
        val scale = videoScale.value
        val mirror = if (mirrorEnabled.value) -1f else 1f
        val flipV = if (flipVerticalEnabled.value) -1f else 1f
        view.scaleX = scale * mirror
        view.scaleY = scale * flipV
        view.rotation = videoRotation.value
        view.translationX = videoOffsetX.value
        view.translationY = videoOffsetY.value
    }

    /** 换集后重建特效管线的延迟任务；换集很快时只保留最后一次。 */
    private var enhancementReapplyJob: Job? = null

    /** 最近一次装载（prepare）过的装载标识，见 [shouldLoadSource]。 */
    private var loadedSourceKey: String? = null

    override fun shouldLoadSource(sourceKey: String): Boolean {
        val previous = loadedSourceKey
        val isNew = previous != sourceKey
        loadedSourceKey = sourceKey
        trace("shouldLoadSource prev=$previous new=$sourceKey isNew=$isNew")
        return isNew
    }

    override fun onMediaSourceSwitch() {
        trace(
            "onMediaSourceSwitch enter playbackState=${playbackStateName(kernel.playbackState)} " +
                "playing=${kernel.isPlaying} videoSize=${videoSize.value.width}x${videoSize.value.height}",
        )
        // 清掉上一集遗留状态，避免新集沿用旧读数（时长 / 进度 / 错误态 / 帧率采样）。
        // 长按手势若在切集瞬间被打断，倍速也要还原到基准值，否则新集会以 2x/4x 起播（音画不同步）。
        restoreSpeedAfterLongPress()
        // 帧率 / 码率 / 网速采样窗口统一交给内核清空（各内核实现自己的指标来源）。
        kernel.resetMetrics()
        measuredFrameRate = 0f
        measuredBitrateKbps = 0
        lowFpsSinceMs = 0L
        surfaceRecoveryAttempts = 0
        isError.value = false
        isEnded.value = false
        isLoading.value = true
        videoPositionMs.value = 0L
        videoProgress.value = 0f
        videoBufferedProgress.value = 0f
        // 画质增强管线在切集期间**保持不变**，不清空、不重建。
        // 着色器是很重的 GL program，只在「首次进页首帧后」编译一次；若每次切集都
        // setPlaybackStarted(false) 清空、再等首帧 setPlaybackStarted(true) 重建，
        // 等于每集都重新编译一遍 → 切集时渲染线程被编译占满 → 转圈后报播放错误。
        // 更糟的是 ExoPlayer 复用 renderer 时 onRenderedFirstFrame 未必二次上报，
        // 重挂可能永远不触发，增强就此失效。
        // Media3 的 effect graph 随视频 format 自行重配，无需宿主主动拆装；
        // 只有「增强失败降级」这种必须换管线的情况才清空调度（见 tryRecoverFromEnhancementFailure）。
        trace("onMediaSourceSwitch keep enhancement pipeline (no clear/rebuild)")
        // 换集 / 刷新 / 重播绝不能在这里重绑 surface。
        // TextureView 由 AndroidView.factory 创建时已 setVideoTextureView 绑定，且画面层刻意不用
        // key(url) 重建（见 VideoPlayer.kt），所以换源时 Media3 的 output 一直有效，无需重绑。
        // 而 setVideoTextureView 即使传入同一个 View，内部也会 new Surface() 替换 output，
        // 触发 blockUntilDelivered 同步阻塞主线程等渲染线程确认；换集恰好在 prepare + seek，
        // 渲染线程繁忙 → 等 2s 抛 DETACH_SURFACE 超时报错，放宽到 8s 又变成主线程 ANR。
        // 根治办法是从不在这条路径重绑；真正需要重绑的低频场景（暂停态切全屏 / 小窗重组）
        // 仍由 setViewportSize 与 LaunchedEffect 的 rebind 分支处理。
        trace("onMediaSourceSwitch done loading=${isLoading.value} position=${kernel.currentPositionMs}")
    }

    override fun rebindVideoSurface() {
        val view = videoViewRef ?: run {
            trace("rebindVideoSurface skip noView")
            return
        }
        trace("rebindVideoSurface start view=${view.javaClass.simpleName}@${view.hashCode()} playing=${kernel.isPlaying}")
        runCatching {
            kernel.setVideoSurface(view)
        }.onSuccess {
            trace("rebindVideoSurface done")
        }.onFailure {
            trace("rebindVideoSurface FAILED ${it.javaClass.simpleName}:${it.message?.take(160)}")
        }
    }

    override fun refreshEnhancementForNewSource() {
        // 兼容旧调用点：换集重建已改为「onMediaSourceSwitch 清空 → 首帧再挂」，
        // 这里不再延时 reapply（延时任务会在首帧挂载后又重建一次，反而引入卡顿 / 竞态）。
        // controller.reapply() 自带首帧门控，未起播时为空操作，安全可重入。
        enhancementReapplyJob?.cancel()
        enhancementReapplyJob = null
        enhancementController.reapply()
    }

    override fun setShowStats(value: Boolean) {
        showStats.value = value
    }

    override fun setScrubPreviewPositionMs(ms: Long?) {
        scrubPreviewPositionMs.value = ms
    }

    override fun setVideoSurfaceView(view: View) {
        videoViewRef = view
        // 换绑 / 新建 View 时把当前变换带上：镜像、缩放、旋转都要在新 View 上立即生效。
        applyVideoTransform()
    }

    /** 由渲染 View 上报输出 Surface 的可用状态，门控 GL 特效管线的 preinit 与挂载。 */
    override fun setVideoSurfaceReady(ready: Boolean) {
        if (surfaceReady == ready) return
        outputSurfaceReady.value = ready
        trace("setVideoSurfaceReady ready=$ready")
        enhancementController.setSurfaceReady(ready)
    }

    override var screenshotDirProvider: (() -> java.io.File)? = null
    override var onScreenshotSaved: ((java.io.File, android.net.Uri) -> Unit)? = null

    override suspend fun screenshot(): android.net.Uri? {
        val view = videoViewRef ?: return null
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        val bitmap = when (view) {
            // TextureView 直接取当前纹理（已包含镜像 / 缩放 / 旋转后的结果）；
            // PixelCopy 只接受 SurfaceView / Window，对 TextureView 会直接失败。
            is TextureView -> view.getBitmap(w, h) ?: return null
            is SurfaceView -> {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val done = CompletableDeferred<Boolean>()
                PixelCopy.request(view, bmp, { result ->
                    done.complete(result == PixelCopy.SUCCESS)
                }, Handler(Looper.getMainLooper()))
                if (!done.await()) return null
                bmp
            }
            else -> return null
        }
        // 落盘走 IO 线程：截图是整帧 PNG，主线程写文件会造成明显卡顿。
        return withContext(Dispatchers.IO) {
            // 宿主注入的目录优先（一般是「用户选择的下载目录 /img」），否则回退应用私有 Pictures。
            val dir = screenshotDirProvider?.invoke()
                ?: java.io.File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "tuanyingshi")
            if (!dir.exists() && !dir.mkdirs()) {
                notifyScreenshotFailed()
                return@withContext null
            }
            val file = java.io.File(dir, "shot_${System.currentTimeMillis()}.png")
            val ok = try {
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                true
            } catch (_: Throwable) {
                false
            }
            if (!ok) {
                runCatching { file.delete() }
                notifyScreenshotFailed()
                return@withContext null
            }
            // 扫描进媒体库，使文件管理器 / 相册能看到（宿主目录在公共存储区时尤其需要）。
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/png"), null)
            val uri = android.net.Uri.fromFile(file)
            onScreenshotSaved?.invoke(file, uri)
            uri
        }
    }

    /** 截图失败时给个可见反馈（原实现静默失败，用户点了没反应）。 */
    private fun notifyScreenshotFailed() {
        mainHandler.post {
            runCatching { Toast.makeText(context, "截图失败", Toast.LENGTH_SHORT).show() }
        }
    }

    // ===== 进度帧预览 =====
    private var sourceUrl: String? = null
    private var sourceHeaders: Map<String, String> = emptyMap()
    private val previewCache = LinkedHashMap<Long, Bitmap?>(16, 0.75f, true)
    /** 连续取帧失败计数：达到 [PREVIEW_MAX_CONSECUTIVE_FAILS] 后停止尝试；换源时清零。 */
    private var previewFailCount = 0
    /** HLS 分片取帧器（惰性创建：只有确认是 m3u8 源才会用到）。 */
    private var hlsPreview: HlsFramePreviewFetcher? = null

    override fun setMediaSource(url: String, headers: Map<String, String>) {
        if (sourceUrl != url) {
            synchronized(previewCache) { previewCache.clear() }
            previewFailCount = 0
            // 换源：清掉上一个源的分片缓存与流量计数
            synchronized(this) { hlsPreview?.reset() }
        }
        sourceUrl = url
        sourceHeaders = headers
    }

    /**
     * 取 [positionMs] 处的预览帧。按 [PREVIEW_BUCKET_MS] 分桶并缓存（含失败结果，避免同一个点反复重试卡 UI）。
     *
     * 注意：MediaMetadataRetriever 只允许用于本地文件——它的 setDataSource/getFrameAtTime 是
     * 无超时的原生阻塞调用，远程 URL 网络卡住时 native release 也会挂起，触发
     * FinalizerWatchdogDaemon "finalize() timed out after 60 seconds" 崩溃。
     * 远程 HLS 源走 [HlsFramePreviewFetcher]（OkHttp 带超时下载分片 → 本地取帧）；
     * 其它远程源直接降级为「只显示时间」，不再交给原生 retriever。
     */
    override suspend fun loadFramePreview(positionMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val url = sourceUrl ?: return@withContext null
        val bucket = (positionMs / PREVIEW_BUCKET_MS) * PREVIEW_BUCKET_MS
        val (hit, cached) = takeCachedPreview(bucket)
        if (hit) return@withContext cached

        // 先走原生 MediaMetadataRetriever（仅本地 / 已下载文件，零额外流量）。
        // 该源已连续多次失败 → 判定不支持，不再反复发起取帧。
        val direct = if (previewFailCount >= PREVIEW_MAX_CONSECUTIVE_FAILS) {
            null
        } else {
            runCatching { extractFrame(url, bucket) }.getOrNull().also {
                if (it != null) previewFailCount = 0
                // 远程源本来就不走原生取帧，不计入失败次数，避免把 HLS 取帧也熔断掉
                else if (url.startsWith("/")) previewFailCount++
            }
        }
        // 原生取不到且是 HLS 源 → 走「App 内 OkHttp 链路」拉分片本地解码，
        // 这是在线 m3u8 / 防盗链源能出缩略图的唯一可行路径。
        val bitmap = direct ?: if (isHlsSource(url)) hlsFramePreview().fetch(url, sourceHeaders, bucket) else null

        putPreview(bucket, bitmap)
        bitmap
    }

    private fun hlsFramePreview(): HlsFramePreviewFetcher = synchronized(this) {
        hlsPreview ?: HlsFramePreviewFetcher(context).also { hlsPreview = it }
    }

    private fun isHlsSource(url: String): Boolean =
        url.contains(".m3u8", ignoreCase = true) || url.contains("application/x-mpegURL", ignoreCase = true)

    /**
     * 取帧：**只接受本地绝对路径**。
     *
     * 历史实现把远程 URL 直接交给 MediaMetadataRetriever（含带 headers 的重载），
     * 在源站无响应 / 防盗链卡住时会挂死 native release，最终以
     * `FinalizerWatchdogDaemon: MediaMetadataRetriever.finalize() timed out after 60 seconds`
     * 使整个 App 崩溃。远程源现统一走 [hlsFramePreview]（OkHttp 带超时下载 + 本地文件取帧）。
     */
    private fun extractFrame(url: String, bucket: Long): Bitmap? =
        if (url.startsWith("/")) grabFrame(url, bucket) else null

    private fun grabFrame(path: String, bucket: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.getFrameAtTime(
                bucket * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            )
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 命中缓存返回 (true, 缓存值)；未命中返回 (false, null)。缓存值可能为 null（已确认取不到）。 */
    private fun takeCachedPreview(bucket: Long): Pair<Boolean, Bitmap?> {
        synchronized(previewCache) {
            return if (previewCache.containsKey(bucket)) true to previewCache[bucket]
            else false to null
        }
    }

    private fun putPreview(bucket: Long, bitmap: Bitmap?) {
        synchronized(previewCache) {
            previewCache[bucket] = bitmap
            if (previewCache.size > PREVIEW_CACHE_MAX) {
                val it = previewCache.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
    }

    override fun onTracksChanged(info: KernelTrackInfo) {
        // 轨道静态信息由内核统一解析上报；实测值由内核指标事件单独刷新（见 refreshStats）。
        trackResolution = info.resolution
        trackCodec = info.codec
        trackBitrateKbps = info.bitrateKbps
        trackFrameRate = info.frameRate
        measuredFrameRate = 0f
        measuredBitrateKbps = 0
        refreshStats()
        notifyExternal { it.onTracksChanged(info) }
    }

    override fun registerListener() {
        if (isAutoOrientation) {
            orientationEventListener.enable()
        }
        audioManager.requestAudioFocus(focusRequest)
    }

    override fun unregisterListener() {
        if (isAutoOrientation) {
            orientationEventListener.disable()
        }
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    override fun release() {
        // 反节流：退出播放页时把 controller 里投递到主线程队列的 Runnable、特效观察协程
        // 全部撤销。此前只 release player，controller/Handler 消息随每次播放累积，
        // 播的视频越多主线程越卡（用户反馈的「画面卡顿」）。
        runCatching { enhancementController.close() }
        enhancementReapplyJob?.cancel()
        enhancementReapplyJob = null
        pollVideoPositionJob?.cancel()
        pollVideoPositionJob = null
        mainHandler.removeCallbacksAndMessages(null)
        restoreSpeedAfterLongPress()
        kernel.resetMetrics()
        synchronized(externalListeners) { externalListeners.clear() }
        kernel.removeListener(this)
        videoViewRef = null
        kernel.release()
    }

    // ===== VideoPlayerState 门面：宿主通过这里访问播放器，不再接触具体内核 =====

    override val currentPosition: Long get() = kernel.currentPositionMs
    override val duration: Long get() = kernel.durationMs
    override val isPlayerPlaying: Boolean get() = kernel.isPlaying
    override val playbackSpeed: Float get() = kernel.playbackSpeed

    override fun seekTo(positionMs: Long) = kernel.seekTo(positionMs)
    override fun prepare() = kernel.prepare()
    override fun setPlayWhenReady(value: Boolean) { kernel.playWhenReady = value }
    override fun setVideoSource(url: String, headers: Map<String, String>, forceAdFilter: Boolean) =
        kernel.setVideoSource(url, headers, forceAdFilter)
    override fun setVideoSurface(view: View) = kernel.setVideoSurface(view)
    override fun clearVideoSurface(view: View) = kernel.clearVideoSurface(view)

    override fun addEventListener(listener: KernelEventListener) {
        synchronized(externalListeners) {
            if (listener !in externalListeners) externalListeners.add(listener)
        }
    }

    override fun removeEventListener(listener: KernelEventListener) {
        synchronized(externalListeners) { externalListeners.remove(listener) }
    }
}


interface VideoPlayerState {
    /** 当前内核实例。宿主只通过下面的门面访问播放器，不应依赖具体内核类型。 */
    val kernel: PlayerKernel
    /** 当前内核能力（画质增强 / 播放指标 / HLS 广告过滤等），供 UI 做能力降级。 */
    val capabilities: KernelCapabilities
    val audioManager: AudioManager
    val window: Window

    // ===== 内核无关门面：替代原先的 playerState.player.xxx 直调 =====
    val currentPosition: Long
    val duration: Long
    val isPlayerPlaying: Boolean
    val playbackSpeed: Float
    fun seekTo(positionMs: Long)
    fun prepare()
    fun setPlayWhenReady(value: Boolean)
    fun setVideoSource(url: String, headers: Map<String, String>, forceAdFilter: Boolean = false)
    fun setVideoSurface(view: View)
    fun clearVideoSurface(view: View)

    /** 宿主追加内核无关监听器（如弹幕跟随倍速 / seek 重排），无需接触具体内核。 */
    fun addEventListener(listener: KernelEventListener)
    fun removeEventListener(listener: KernelEventListener)

    val videoSize: State<KernelVideoSize>
    val videoResizeMode: State<ResizeMode>
    /** 画面缩放倍数（双指缩放）；1f 为原始大小。 */
    val videoScale: State<Float>
    /** 画面旋转角度（双指旋转），单位度；0f 为不旋转。 */
    val videoRotation: State<Float>
    /** 画面平移偏移（像素）：双指拖动产生，放大后用来查看画面不同区域。 */
    val videoOffsetX: State<Float>
    val videoOffsetY: State<Float>

    /** 最近一次双指缩放 / 旋转事件的时间戳（uptimeMillis）：单指拖动据此让位，避免手势打架。 */
    var lastTransformGestureMs: Long
    val videoPositionMs: State<Long>    /*当控制组件显示时才会更新这个值，获取视频当前进度用kernel.currentPositionMs*/
    val videoDurationMs: State<Long>    /*视频时长*/

    val isFullscreen: State<Boolean>
    val isPlaying: State<Boolean>
    val isLoading: State<Boolean>
    /** 实时下载速率（字节/秒）；由内核基于媒体分片下载量滑动窗口估算，空闲时回落到 0。 */
    val downloadSpeedBps: State<Long>
    val isEnded: State<Boolean>
    val isError: State<Boolean>
    /** 播放错误回调（内核上报错误时触发），供宿主做自动切线路等处理。 */
    var onError: ((PlaybackError?) -> Unit)?
    /** 宿主注入的链路诊断日志出口；未注入时仍写 logcat。 */
    var onTrace: ((String) -> Unit)?
    /** 输出一条带当前装载 key 的诊断日志（logcat + [onTrace]）。 */
    fun trace(message: String)
    val playbackState: State<KernelPlaybackState>

    val isSeeking: State<Boolean>
    val isLongPress: State<Boolean>
    val isChangingVolume: State<Boolean>
    val isChangingBrightness: State<Boolean>
    val videoProgress: State<Float> /*进度条百分比 0f - 1f*/
    val videoBufferedProgress: State<Float>
    val volumeBrightnessProgress: State<Float>

    val onSeeking: (dragProcess: Float) -> Unit     // 当拖动进度条时调用
    val onSeeked: () -> Unit                        // 当拖动进度条结束时调用
    val onClickSlider: (progress: Float) -> Unit // 当点击进度条时调用

    val speedText: State<String>
    val resizeText: State<String>

    val isOptionsUiVisible: State<Boolean>
    val isControlUiVisible: State<Boolean>
    val isSpeedUiVisible: State<Boolean>
    val isResizeUiVisible: State<Boolean>
    val isEpisodeUiVisible: State<Boolean>
    val control: VideoPlayerControl

    fun setLoading(loading: Boolean)

    fun onChangeVolume(value: Float)
    fun onChangeBrightness(value: Float)
    fun onChanged()

    fun onLongPress()
    fun onDisLongPress()

    fun registerListener()
    fun unregisterListener()

    /** 播放页退出时统一释放：关闭画质增强控制器、撤销主线程消息与协程，再 release player。 */
    fun release()

    /** 控制栏自动隐藏时长（毫秒）；设置页的「控制栏消失时间」会实时写入。 */
    var hideControllerAfterMs: Long

    /** 长按倍速；设置页的「长按倍速」会实时写入。 */
    var longPressSpeed: Float
    /** 快进 / 快退单次秒数对应的毫秒数；设置页的「方向键跳转」会实时写入。 */
    var seekIncrementMs: Long

    /** 是否启用控制层淡入淡出动画；关闭后控件直接显隐，减少低端机掉帧。 */
    var animationsEnabled: Boolean

    fun setSpeedText(text: String)
    fun setResizeText(text: String)

    fun hideOptionsUi()
    fun showOptionsUi()

    fun hideControlUi()
    fun showControlUi()

    fun showSpeedUi()
    fun hideSpeedUi()

    fun showResizeUi()
    fun hideResizeUi()

    fun showEpisodeUi()
    fun hideEpisodeUi()

    /** 「更多」面板（小窗播放 / 投屏 / 定时关闭 / 色彩辅助 / 倍速 / 画面尺寸 / 选集）是否可见。 */
    val isMoreUiVisible: State<Boolean>
    /** 本次打开「更多」时要聚焦的分区；面板关闭后复位为 [MoreFocus.NONE]。 */
    val moreFocus: State<MoreFocus>
    fun showMoreUi(focus: MoreFocus = MoreFocus.NONE)
    fun hideMoreUi()

    // ===== 视频画质增强（Anime4K 超分 / Lanczos 锐化） =====
    /** 当前增强模式（关闭 / 性能 / 质量）。 */
    val enhancementMode: State<VideoEnhancementMode>
    /** 设置增强模式，内部通过 ExoPlayer.setVideoEffects 应用对应 GlEffect。 */
    fun setEnhancementMode(mode: VideoEnhancementMode)
    /** 详细 Anime4K 超分配置（模式 × 质量 × 线条处理）。 */
    val superResolutionConfig: State<SuperResolutionConfig>
    /** 设置详细超分配置；非关闭时优先于 [enhancementMode] 的旧四档链。 */
    fun setSuperResolutionConfig(config: SuperResolutionConfig)
    /** 当前色彩辅助模式（不开启 / 红绿色弱 / 蓝黄色弱 / 灰度 / 高对比）。 */
    val colorAssistMode: State<ColorAssistMode>
    /** 设置色彩辅助模式；与画质增强共用同一条特效管线，可叠加生效。 */
    fun setColorAssistMode(mode: ColorAssistMode)

    /** 当前循环播放模式。 */
    val loopMode: State<LoopMode>
    /** 设置循环播放模式；单集循环直接生效（播放器内置），列表循环由宿主处理跨集。 */
    fun setLoopMode(mode: LoopMode)

    /** 画面是否水平镜像（左右翻转；只影响视频层，弹幕与控件不变）。 */
    val mirrorEnabled: State<Boolean>
    /** 设置画面水平镜像；直接翻转 TextureView，不重建特效管线。 */
    fun setMirrorEnabled(enabled: Boolean)

    /** 画面是否垂直翻转（上下镜像；只影响视频层，弹幕与控件不变）。 */
    val flipVerticalEnabled: State<Boolean>
    /** 设置画面垂直翻转；与水平翻转可叠加，不重建特效管线。 */
    fun setFlipVerticalEnabled(enabled: Boolean)

    /**
     * 后台听视频：应用退到后台（ON_STOP）时是否**不暂停**、继续出声。
     * 宿主把偏好同步进来即可；播放器生命周期回调据此决定是否暂停。
     */
    var backgroundAudioEnabled: Boolean

    /**
     * 是否处于小窗（画中画）。置 true 后 Activity 的 ON_STOP 不再暂停播放——
     * 小窗里画面依旧可见，用户按「小窗播放」就是要接着看，被生命周期回调暂停就成了 bug。
     * 由宿主在**进入小窗之前**置位（避免 ON_STOP 先到），退出小窗时复位。
     */
    var inPipMode: Boolean

    /**
     * 「跳到 App 内其它页面（如播放设置）后返回时自动续播」标记，由宿主在跳转前置 true。
     *
     * 背景：播放器在 ON_STOP 时会暂停播放（后台听视频未开启时）。这个 ON_STOP 既可能来自
     * 「跳到别的页面」，也可能来自「App 退到后台」——后者回来后**不应该**自动播放
     * （用户可能只是切回来看看），所以不能无差别地在 ON_START 里 play()。
     * 宿主只在「自己主动跳走且当时正在播放」时置位（典型：从播放页打开播放设置），
     * 播放器在随后的 ON_START 里消费一次并把播放接回来，实现断点继播。
     */
    var resumeOnReturn: Boolean

    /**
     * 小窗（画中画）里的「双击调整小窗大小」钩子，由宿主注入；为 null 时不处理。
     *
     * Android 12+ 的双击放大 / 缩小是**系统手势**，触摸事件根本不会投递到小窗里的 Activity，
     * 所以这个钩子只在少数仍会把事件交给应用的机型 / ROM 上生效（此时双击=切换小窗尺寸，
     * 而不是播放 / 暂停）。宿主实现见 `PipController.toggleSize`。
     */
    var pipToggleSize: (() -> Unit)?
    /**
     * 视频手势层单击拦截钩子（宿主注入，如点击弹幕时间戳跳转）。
     * 入参为点击点相对播放器窗口的**根坐标**；返回 true 表示该次点击已消费，不再触发默认的显隐控制条。
     *
     * 之所以做在视频手势层里：弹幕等 overlay 若自己挂 pointerInput 会作为上层兄弟节点
     * 抢走全部触摸事件，导致单击 / 拖动 / 双击 / 双指缩放全部失效。
     */
    var onTapInterceptor: ((rootX: Float, rootY: Float) -> Boolean)?

    /**
     * 视频手势层左上角在窗口根坐标系中的位置（由 [com.tuanyingshi.videoplayer.VideoPlayer] 手势层
     * 通过 onGloballyPositioned 上报），用于把 onTap 的局部坐标换算成根坐标。
     */
    var gestureOriginInRoot: Offset

    /** 设置视口（播放器可绘制区域）尺寸，供 Lanczos 锐化按视口缩放输出。 */
    fun setViewportSize(width: Int, height: Int)

    /**
     * 画质增强「按设备性能自动降级」开关。默认开启。
     * 开启后，若实测渲染帧率持续低于阈值，会自动把超分档位降一档（质量→性能→关闭）并提示用户；
     * 关闭后仅显示帧率、不再自动调整，完全由用户手动控制。
     */
    var autoEnhancementOptimize: Boolean

    /**
     * 画质增强自动降级的「下限」档位：自动降级不会低于此档。
     * 默认 [VideoEnhancementMode.PERFORMANCE]（质量→性能即停，绝不自动彻底关闭）；
     * 设为 [VideoEnhancementMode.OFF] 则允许一路降到关闭。
     */
    var autoEnhancementDowngradeFloor: VideoEnhancementMode

    // ===== 换集 / 换线路 =====

    /**
     * 清理上一集遗留状态（时长 / 进度 / 错误态 / 帧率采样 / 长按倍速），
     * 由装载 effect 在确认「这是新的一次播放」后、prepare 新片源之前调用。
     *
     * 这里**刻意不重绑 surface**：画面层不用 key(url) 重建，TextureView 从 factory 创建起
     * 一直绑定在 player 上；换集时再 setVideoTextureView 会同步等渲染线程确认，
     * 而渲染线程正忙于 prepare + seek，轻则 DETACH_SURFACE 超时报错，重则主线程 ANR。
     * 真正需要重绑的低频场景（暂停态切全屏 / 视口变化）走 [rebindVideoSurface]。
     */
    fun onMediaSourceSwitch()

    /**
     * 判断 [sourceKey]（装载标识）是否是一个「尚未装载过的新片源」，顺便把它记为已装载。
     *
     * [sourceKey] 由宿主传入：优先是能唯一标识一次播放请求的序号（选集 / 重试都会变），
     * 未传时退化为片源 URL。因此同一 URL 的两次不同播放请求仍被视为新片源，不会被跳过。
     *
     * 返回 false = 同一个片源被重新组合（宿主布局分支切换 / 进出小窗时屏幕最小宽度变化，
     * 播放页在「平板分栏」与「手机竖排」之间切换 → VideoPlayer 被搬到另一分支 → 装载 effect
     * 重跑，但 sourceKey 未变）。此时若照常重新 prepare + seekTo(进入页面时的进度)，
     * 播放位置会被打回页面刚打开时的值，表现为「一切到小窗就从头播放」。
     */
    fun shouldLoadSource(sourceKey: String): Boolean

    /**
     * 把当前承载画面的 View 重新设给 player，不触碰播放状态。
     *
     * 仅用于暂停态视口变化等低频场景：暂停时没有新帧刷新，SurfaceTexture 仍按旧尺寸渲染，
     * 重新 set 一次可让当前帧按新尺寸重绘。换集 / 刷新**不要调用**——
     * setVideoTextureView 内部会替换 output 并同步等待渲染线程确认，是 DETACH_SURFACE / ANR 的来源。
     * 也不再额外 clear（clear 同样会走阻塞路径，set 本身已经完成替换）。
     */
    fun rebindVideoSurface()

    /**
     * 换片源后重建超分（视频特效）管线，仅在画质增强开启时生效。
     *
     * Media3 的 effect graph 与片源 / surface 绑定：换集后复用旧管线时，GL 处理链路可能
     * 不再输出新帧（表现为「画面卡住 / 不更新」）。这里在新源 prepare 后延迟一小段时间
     * 重建一次，避免与 prepare 期间的管线初始化抢资源。
     */
    fun refreshEnhancementForNewSource()

    // ===== 截图 =====
    /** 抓取当前渲染帧并保存到相册目录，返回文件 Uri；失败返回 null。 */
    suspend fun screenshot(): android.net.Uri?

    /**
     * 截图保存目录提供器（由宿主注入）。
     *
     * 为 null（未注入）时回退到应用私有 Pictures 目录。宿主可用它把截图
     * 定向到「用户选择的下载目录 /img」等位置。
     *
     * 每次截图都会调用一次，因此宿主可以在其中重新读取最新的用户设置。
     */
    var screenshotDirProvider: (() -> java.io.File)?

    /**
     * 截图保存成功回调（宿主用于发状态栏通知等），参数为保存的文件与对应 Uri。
     * 注意：在 IO 线程回调，宿主需自行切线程再做 UI 操作。
     */
    var onScreenshotSaved: ((java.io.File, android.net.Uri) -> Unit)?

    // ===== 播放信息层 =====
    val showStats: State<Boolean>
    fun setShowStats(value: Boolean)
    /** 实时播放信息（分辨率 / 编码 / 码率 / 帧率等），供信息层展示。 */
    val playerStats: State<PlayerStats>

    // ===== 进度帧预览 =====
    /** 拖动进度条时预览的目标位置（毫秒）；非拖动时为 null。 */
    val scrubPreviewPositionMs: State<Long?>
    fun setScrubPreviewPositionMs(ms: Long?)

    /** 记录当前片源地址与请求头，供 [loadFramePreview] 取帧；换源时应重新调用。 */
    fun setMediaSource(url: String, headers: Map<String, String>)

    /**
     * 抓取 [positionMs] 处的预览帧（按秒分桶并缓存）。
     * 源不支持或取帧失败返回 null——UI 必须降级为仅显示时间，不能空白等待。
     */
    suspend fun loadFramePreview(positionMs: Long): Bitmap?

    /** 由视频渲染层在创建承载画面的 View（TextureView / SurfaceView）时回调，供截图与变换使用。 */
    fun setVideoSurfaceView(view: View)

    /** 输出 Surface 是否可用；装载特效管线与首次 prepare 都以它为门控。 */
    val outputSurfaceReady: State<Boolean>

    /** 由视频渲染层上报输出 Surface 的可用状态，供 GL 特效管线做挂载门控。 */
    fun setVideoSurfaceReady(ready: Boolean)

    /**
     * 设置画面变换：缩放 [scale]（0.5–4，越界自动收敛）与旋转 [rotationDeg]（度）。
     * 双指手势每帧都会调，因此只做轻量赋值，不重建任何播放资源。
     */
    fun setVideoTransform(scale: Float, rotationDeg: Float)

    /** 画面平移（像素增量）：双指拖动时调用，内部按缩放/视口收敛边界。 */
    fun panVideo(dx: Float, dy: Float)

    /**
     * 以双指中点为锚点应用变换：缩放 [scale]、旋转 [rotationDeg]（目标绝对值）。
     *
     * [prevFocalX]/[prevFocalY] 与 [focalX]/[focalY] 是前后两帧的锚点屏幕坐标
     * （与 pointer position 同坐标系）。锚点处的内容会保持在手指下：缩放围绕锚点进行，
     * 锚点本身的移动即为画面平移。每帧一次调用即可同时完成缩放、旋转与平移。
     */
    fun transformAtFocal(
        scale: Float,
        rotationDeg: Float,
        prevFocalX: Float,
        prevFocalY: Float,
        focalX: Float,
        focalY: Float,
    )

    /** 一键还原：缩放回到 1、旋转回到 0、平移归零（镜像等其它开关不受影响）。 */
    fun resetVideoTransform()
}

interface VideoPlayerControl {
    fun play()
    fun pause()

    fun forward()
    fun rewind()
    fun skip(skipMs: Long)

    fun retry()

    /**
     * 「刷新 / 重播」：只重新播放当前已装载的视频地址，从 [positionMs] 续播。
     * 不重新解析直链、不触发装载 effect、不触碰 surface——与 [retry] 的区别是保留进度并主动续播。
     */
    fun replayCurrent(positionMs: Long)

    fun setFullscreen(value: Boolean)

    /** 在横屏与竖屏之间切换 Activity 方向（底部「横竖屏旋转」按钮）。 */
    fun toggleScreenOrientation()

    fun setVideoResize(mode: ResizeMode)
    fun setPlaybackSpeed(speed: Float)
}

/** 实时播放信息，供播放信息层展示。 */
data class PlayerStats(
    val resolution: String = "—",
    val codec: String = "—",
    val bitrateKbps: Int = 0,
    /** 码率为实测估算值（轨道未声明码率时按分片字节数推算），UI 应加「≈」标注。 */
    val bitrateEstimated: Boolean = false,
    val frameRate: Float = 0f,
)

/** 帧率 / 码率 / 网速采样常量已随指标监听迁入 Media3Kernel；这里只保留状态层自用常量。 */

/** 画质增强自动降级阈值：实测渲染帧率低于此值（且持续一段时间）则自动降一档。 */
private const val LOW_FPS_THRESHOLD = 20f

/** 画质增强低帧率需持续多久（毫秒）才触发自动降级，避免 seek 等瞬时抖动误判。 */
private const val LOW_FPS_SUSTAIN_MS = 3000L

/** 进度帧预览的分桶粒度（毫秒）：同一秒内复用同一张图。 */
private const val PREVIEW_BUCKET_MS = 1000L

/** 单指拖动在双指手势结束后继续让位的时间（毫秒）：覆盖事件间隙，避免手势打架。 */
internal const val TRANSFORM_GESTURE_GRACE_MS = 250L

/** 双指缩放的下限：再小画面就没信息量了。 */
private const val MIN_VIDEO_SCALE = 0.5f

/** 双指缩放的上限：再大单帧绘制开销陡增，且毫无可用性。 */
private const val MAX_VIDEO_SCALE = 4f

/** 平移时允许画面越出视口的余量（像素）：留出一点拖动空间，但不至于把画面拖飞。 */
private const val OFFSET_EDGE_SLACK = 16f

/** 进度帧预览缓存上限（含失败结果）。 */
private const val PREVIEW_CACHE_MAX = 24

/**
 * 本地文件连续取帧失败达到此次数即判定「该文件不支持取帧」，后续直接返回 null，
 * 避免反复解码损坏/特殊编码的本地文件。远程源不计数（本来就禁止走原生 retriever）。
 */
private const val PREVIEW_MAX_CONSECUTIVE_FAILS = 3