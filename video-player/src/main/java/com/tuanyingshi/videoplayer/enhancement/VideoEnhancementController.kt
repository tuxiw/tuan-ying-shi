/*
 * 移植自 animeko (OpenAni)，原许可证为 GNU AGPLv3。
 * 原文件：app/shared/video-player/src/commonMain/kotlin/videoenhancement/VideoEnhancementController.kt
 *         app/shared/video-player/src/androidMain/kotlin/videoenhancement/VideoEnhancementController.android.kt
 *
 * 改动：去掉 mediamp / PlayerKernelConfig 依赖，改为直接持有 ExoPlayer，
 *       通过 exoPlayer.setVideoEffects(...) 应用 GlEffect。
 */

@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tuanyingshi.videoplayer.enhancement

import androidx.media3.common.Effect
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlin.coroutines.CoroutineContext

/** 视频画质增强模式。 */
enum class VideoEnhancementMode {
    /** 关闭所有增强。 */
    OFF,

    /** 仅复原（Anime4K Restore CNN S），开销最低，低端机也能流畅使用。 */
    PERFORMANCE,

    /** 仅复原（Anime4K Restore CNN M），不开超分，画质与开销折中，适合大多数设备。 */
    BALANCED,

    /** 复原 + 2x 超分（Anime4K CNN M），画质最佳、开销最高。 */
    QUALITY,
}

interface VideoEnhancementController : AutoCloseable {
    val mode: StateFlow<VideoEnhancementMode>

    fun setMode(mode: VideoEnhancementMode)

    /**
     * 设置色彩辅助模式（色觉辅助 / 灰度 / 高对比）。
     *
     * 与画质增强共用同一条 Media3 特效管线：两者任一开启时都会重建一次 effect 列表，
     * 因此可以叠加（超分 + 色觉校正）而不互相覆盖。
     */
    fun setColorMode(mode: ColorAssistMode)

    fun setViewportSize(width: Int, height: Int)

    /**
     * 换集 / 重绑 surface 后**重建**特效管线（保持当前档位不变）。
     *
     * Media3 的 effect graph 与片源、surface 绑定：换集后沿用旧管线时，GL 处理链路可能
     * 不再输出新帧（表现为「画面卡住 / 不更新 / 黑屏」）。这里清空后重建一次即可恢复出帧。
     *
     * 已关闭增强时为空操作。
     */
    fun reapply()

    /**
     * 通知控制器「当前片源是否已经真正出帧起播」——画质增强 / 色彩辅助的着色器编译很重，
     * 挂载时机必须晚于首帧，否则会抢占 prepare / 渲染线程，表现为「转圈后报播放错误」。
     *
     * 注意：**普通切集不要调用本方法**。着色器只在首次进页编译一次，切集时应保持管线原样，
     * Media3 会自行让 effect graph 跟随新片源 format 重配。本方法只用于「必须换管线」的场景：
     * - [started=false]：增强失败降级、需要重新 prepare 时调用，清空旧管线让新源裸流起播；
     * - [started=true]：首帧渲染后调用，此时才按期望档位重建管线。
     *
     * 考虑到 ExoPlayer 复用 renderer 切源时 onRenderedFirstFrame 未必二次上报，
     * 控制器在置 false 后会用延时兜底自动复位，避免门控永久卡在 false。
     * 未起播期间即使调用 [setMode] / [setColorMode]，也只更新期望档位，不会真正挂载着色器。
     */
    fun setPlaybackStarted(started: Boolean)
}

/**
 * 创建并启动一个 [VideoEnhancementController]。
 *
 * @param exoPlayer 已创建好的 [ExoPlayer] 实例，增强效果将通过 [ExoPlayer.setVideoEffects] 应用。
 * @param initEffectGraphInAdvance 是否在使用者未启用增强时，仍提前设置空 effect 列表。
 *   Media3 要求在首次 prepare 之前就建立 effect graph，才能支持播放中动态切换效果。
 *   用 StateFlow 同步读取：必须在控制器构造时立即决定是否建立，不能异步读取后再投递，
 *   否则可能晚于首帧挂载、把已生效的增强清空。
 * @param parentCoroutineContext 控制器协程的父上下文（通常与播放页生命周期绑定）。
 */
fun createVideoEnhancementController(
    exoPlayer: ExoPlayer,
    initEffectGraphInAdvance: StateFlow<Boolean>,
    parentCoroutineContext: CoroutineContext,
): VideoEnhancementController {
    return ExoPlayerVideoEnhancementController(
        exoPlayer,
        exoPlayer::setVideoEffects,
        initEffectGraphInAdvance,
        parentCoroutineContext,
    )
}

internal class ExoPlayerVideoEnhancementController(
    private val exoPlayer: ExoPlayer,
    private val setVideoEffects: (List<Effect>) -> Unit,
    preinitVideoEffects: StateFlow<Boolean>,
    parentCoroutineContext: CoroutineContext,
) : VideoEnhancementController {
    private val controllerJob = SupervisorJob(parentCoroutineContext[Job])
    private val scope = CoroutineScope(parentCoroutineContext + controllerJob)
    private val mutableMode = MutableStateFlow(VideoEnhancementMode.OFF)
    private val mutableColorMode = MutableStateFlow(ColorAssistMode.OFF)
    private val viewportSize = MutableStateFlow<VideoDimensions?>(null)

    override val mode: StateFlow<VideoEnhancementMode> = mutableMode.asStateFlow()

    private var appliedMode = VideoEnhancementMode.OFF
    private var appliedColorMode = ColorAssistMode.OFF
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 当前是否已具备挂载特效的条件（首帧已渲染）。着色器编译很重，首次挂载必须晚于首帧，
     * 否则会抢占 prepare / 渲染线程，导致「首次进入转圈后播放错误」「进入即黑屏」。
     * 普通切集不重置此标志——管线保持原样，避免每集重新编译着色器；
     * 只有增强失败降级等必须换管线的场景才由 [setPlaybackStarted] 置 false 清空管线。
     */
    private var playbackStarted = false

    /**
     * 裸流起播后等待首帧的最长窗口（毫秒）。Media3 复用 renderer 切源时
     * onRenderedFirstFrame 未必二次上报，用延时兜底复位门控，避免增强永久挂不回来。
     * 取 1200ms：足够覆盖正常首帧，又不会让用户在失败恢复后干等太久。
     */
    private val firstFrameFallbackMs = 1200L

    init {
        // Media3 要求在首次 prepare 之前就存在 effect graph，才能支持播放中切换效果。
        // 这里只挂「空」列表（无着色器编译），真正的增强 Effect 要等首帧之后才挂。
        // 必须同步建立：早期用 scope.launch 异步投递，若它晚于「首帧挂载增强 / 用户切档位」
        // 执行，会把刚挂上的 effect 列表清空，表现为「开关画质增强完全没有效果」。
        // setVideoEffects 本身只是向播放线程投递消息、不阻塞，可直接同步调用。
        if (preinitVideoEffects.value) {
            runCatching { setVideoEffects(emptyList()) }
        }
        startObserving()
    }

    private fun startObserving() {
        combine(mode, mutableColorMode, viewportSize) { mode, colorMode, viewportSize ->
            apply(mode, colorMode, viewportSize)
        }.launchIn(scope)
    }

    override fun setMode(mode: VideoEnhancementMode) {
        mutableMode.value = mode
    }

    override fun setColorMode(mode: ColorAssistMode) {
        mutableColorMode.value = mode
    }

    override fun setViewportSize(width: Int, height: Int) {
        viewportSize.value = dimensionsOrNull(width, height)
    }

    override fun reapply() {
        // 首帧还没渲染就别急着挂：此时 prepare 正忙，着色器编译会把它拖垮。
        // 首帧到达时 setPlaybackStarted(true) 会统一挂载，这里直接让位。
        if (!playbackStarted) return
        val mode = appliedMode
        val color = appliedColorMode
        if (mode == VideoEnhancementMode.OFF && color == ColorAssistMode.OFF) return
        // 先清空（restore 会把 applied* 置为关闭态），下一轮 Looper 消息再按原档位重建：
        // 同一帧内连续替换 effect 列表会令 Media3 播放线程死锁（见 apply() 注释），
        // 故两次调用必须跨消息，而不是紧挨着执行。
        restore()
        mainHandler.post {
            if (!controllerJob.isCancelled) apply(mode, color, viewportSize.value)
        }
    }

    override fun setPlaybackStarted(started: Boolean) {
        if (started == playbackStarted) return
        playbackStarted = started
        if (!started) {
            // 需换管线（增强失败降级）时：清空旧 effect graph，让新源裸流起播。
            // 注意普通切集不会走到这里——那条路径必须保持管线原样，避免每集重编译着色器。
            mainHandler.removeCallbacksAndMessages(null)
            restore()
            // 兜底：首帧回调若不再上报（复用 renderer 切源时常见），延时后自动视作已起播，
            // 否则门控会永久卡在 false，导致之后用户手动切档位也不生效。
            mainHandler.postDelayed({
                if (!controllerJob.isCancelled && !playbackStarted) {
                    traceEnhancement("first-frame fallback fired, attach after $firstFrameFallbackMs ms")
                    setPlaybackStarted(true)
                }
            }, firstFrameFallbackMs)
            return
        }
        // 首帧已出（或兜底到期）：现在才把期望档位真正挂上。
        // combine 早已把 mode/color 记录为期望值，这里读取的是「当前期望档位」。
        val mode = mutableMode.value
        val color = mutableColorMode.value
        if (mode == VideoEnhancementMode.OFF && color == ColorAssistMode.OFF) return
        traceEnhancement("attach after first frame mode=$mode color=$color")
        // 与 reapply 同理：restore 与 apply 必须跨消息，避免同帧连续替换列表导致播放线程死锁。
        restore()
        mainHandler.post {
            if (!controllerJob.isCancelled) apply(mode, color, viewportSize.value)
        }
    }

    private fun traceEnhancement(message: String) {
        android.util.Log.d("PlayerTrace", "EnhancementCtrl $message")
    }

    override fun close() {
        mainHandler.removeCallbacksAndMessages(null)
        restore()
        scope.cancel()
    }

    private fun apply(
        mode: VideoEnhancementMode,
        colorMode: ColorAssistMode,
        viewportSize: VideoDimensions?,
    ) {
        val enhancementOn = mode != VideoEnhancementMode.OFF
        val colorOn = colorMode != ColorAssistMode.OFF

        // 首帧未出：绝不编译/挂载着色器。mode/color 只是宿主记下的「期望档位」，
        // 真正挂载统一推迟到 setPlaybackStarted(true)（首帧回调）里做。
        // 这是「先播放、再增强」的核心门控——否则 page entry / 换集时 QUALITY 档会在
        // prepare 阶段抢渲染线程，造成转圈后报播放错误 / 首次进入黑屏。
        if (!playbackStarted) {
            if (!enhancementOn && !colorOn) restore()
            return
        }

        if (!enhancementOn && !colorOn) {
            restore()
            return
        }

        // 仅模式变化才替换 effect 列表。着色器在 configure() 中接收输入尺寸、scaler 自行跟随视口，
        // 因此元数据变化或视口 resize 都不会重建 effect graph：编译 quality 着色器会卡住播放，
        // 且 Media3 在 effect 列表被快速连续替换时会令播放线程死锁（全屏切换的中间布局尺寸就会触发）。
        if (mode == appliedMode && colorMode == appliedColorMode) {
            return
        }

        // Lanczos 锐化输出恒定等于输入尺寸（视口缩放交给 View transform），
        // effect 不再随 viewportSize 变化，从根本上避免 seek / 全屏切尺寸时
        // 在渲染帧里 release 纹理池破坏帧管线（画面卡住但有声音）。
        val scaler = if (enhancementOn) {
            DesktopStyleLanczosSharpEffect()
        } else {
            null
        }
        // 兜底：effect 列表由我们拼装，一旦某个环节出问题（播放器已释放 / 管线不支持），
        // 宁可放弃这些增益，也不能把整段播放搞崩。
        runCatching {
            setVideoEffects(
                buildList {
                    when (mode) {
                        VideoEnhancementMode.OFF -> Unit
                        VideoEnhancementMode.PERFORMANCE -> add(Anime4kRestoreEffect)
                        VideoEnhancementMode.BALANCED -> add(Anime4kRestoreQualityEffect)
                        VideoEnhancementMode.QUALITY -> {
                            add(Anime4kRestoreQualityEffect)
                            add(Anime4kUpscaleQualityEffect)
                        }
                    }
                    scaler?.let { add(it) }
                    // 色彩辅助放在管线最后：先完成超分/锐化再统一做色彩映射，
                    // 避免色觉校正矩阵被后续的锐化着色器再处理一次而失真。
                    //
                    // 兜底：颜色矩阵由我们手写，尺寸/数值一旦写错，Media3 是在**渲染线程**
                    // 抛 IllegalStateException 的（表现为 ExoPlaybackException「播放出错」，
                    // 整段视频直接播不了）。这里宁可放弃色彩辅助，也不能把播放搞崩。
                    runCatching { colorAssistEffectOrNull(colorMode) }
                        .onFailure {
                            android.util.Log.w("VideoEnhancement", "色彩辅助矩阵构建失败，已跳过", it)
                        }
                        .getOrNull()
                        ?.let { add(it) }
                },
            )
        }.onFailure {
            android.util.Log.w("VideoEnhancement", "特效管线应用失败，已跳过", it)
        }
        traceEnhancement("apply mode=$mode color=$colorMode enhancementOn=$enhancementOn")
        appliedMode = mode
        appliedColorMode = colorMode
    }

    private fun restore() {
        if (appliedMode == VideoEnhancementMode.OFF && appliedColorMode == ColorAssistMode.OFF) return
        runCatching { setVideoEffects(emptyList()) }
            .onFailure { android.util.Log.w("VideoEnhancement", "清空特效失败", it) }
        appliedMode = VideoEnhancementMode.OFF
        appliedColorMode = ColorAssistMode.OFF
    }
}

internal data class VideoDimensions(
    val width: Int,
    val height: Int,
)

private fun dimensionsOrNull(width: Int?, height: Int?): VideoDimensions? =
    if (width != null && height != null && width > 0 && height > 0) {
        VideoDimensions(width, height)
    } else {
        null
    }
