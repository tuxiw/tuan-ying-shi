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
     * 详细 Anime4K 超分配置（模式 A/B/C/A+/B+/C+ × 质量 S/M/L × 线条滤镜）。
     * 非关闭状态优先于 [mode] 的旧四档链；关闭时回退到 [mode] 以兼容既有设置页。
     */
    val superResolution: StateFlow<SuperResolutionConfig>

    fun setSuperResolution(config: SuperResolutionConfig)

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

    /**
     * 通知控制器「承载画面的 View 当前是否拥有有效的输出 Surface」（TextureView.SurfaceTexture / SurfaceView Holder）。
     *
     * 外部 intent 冷启动时，播放器可能在 Activity 窗口 attach、SurfaceTexture 回调到达之前就 prepare / 起播；
     * 若此时通过 [setPlaybackStarted] 的首帧兜底提前挂载 GL 特效，Media3 的 FinalShaderProgramWrapper
     * 会对无效 Surface 调用 eglCreateWindowSurface，抛
     * `IllegalArgumentException: Make sure the SurfaceView or associated SurfaceHolder has a valid Surface`，
     * 最终变成 ExoPlaybackException（播放失败）。
     *
     * 因此特效管线的 preinit 与挂载必须同时满足「首帧已起播」与「[ready]=true」；
     * 为 false 时只保留期望档位，待 Surface 恢复后再统一挂载。
     */
    fun setSurfaceReady(ready: Boolean)
}

/**
 * 创建并启动一个 [VideoEnhancementController]。
 *
 * @param exoPlayer 已创建好的 [ExoPlayer] 实例，增强效果将通过 [ExoPlayer.setVideoEffects] 应用。
 * @param initEffectGraphInAdvance 是否在未启用增强时也提前建立空 effect graph。
 *   默认应传 false：Media3 1.4.x 一旦建立 effect graph 就会永久启用
 *   CompositingVideoSinkProvider 的 GL 输出管线，即使 effect 列表为空；该管线在
 *   TextureView 的 Surface 销毁/重建时存在「已释放 Surface 仍被 EGL 使用」的竞态，
 *   会让没有任何超分设置的外部 intent 播放直接失败。按需启用即可规避。
 * @param onEffectPipelineNeeded 首次真正挂载特效时的回调，用于让内核重建 renderer
 *   激活 GL sink（Media3 1.4.x 在播放中首次 setVideoEffects 不会自动创建 sink）。
 * @param parentCoroutineContext 控制器协程的父上下文（通常与播放页生命周期绑定）。
 */
fun createVideoEnhancementController(
    exoPlayer: ExoPlayer,
    initEffectGraphInAdvance: StateFlow<Boolean>,
    parentCoroutineContext: CoroutineContext,
    onEffectPipelineNeeded: (() -> Unit)? = null,
): VideoEnhancementController {
    return ExoPlayerVideoEnhancementController(
        exoPlayer,
        exoPlayer::setVideoEffects,
        initEffectGraphInAdvance,
        parentCoroutineContext,
        onEffectPipelineNeeded,
    )
}

internal class ExoPlayerVideoEnhancementController(
    private val exoPlayer: ExoPlayer,
    private val setVideoEffects: (List<Effect>) -> Unit,
    preinitVideoEffects: StateFlow<Boolean>,
    parentCoroutineContext: CoroutineContext,
    private val onEffectPipelineNeeded: (() -> Unit)? = null,
) : VideoEnhancementController {
    private val controllerJob = SupervisorJob(parentCoroutineContext[Job])
    private val scope = CoroutineScope(parentCoroutineContext + controllerJob)
    private val mutableMode = MutableStateFlow(VideoEnhancementMode.OFF)
    private val mutableColorMode = MutableStateFlow(ColorAssistMode.OFF)
    private val mutableSuperResolution = MutableStateFlow(SuperResolutionConfig.DEFAULT)
    private val viewportSize = MutableStateFlow<VideoDimensions?>(null)

    override val mode: StateFlow<VideoEnhancementMode> = mutableMode.asStateFlow()
    override val superResolution: StateFlow<SuperResolutionConfig> = mutableSuperResolution.asStateFlow()

    private var appliedMode = VideoEnhancementMode.OFF
    private var appliedColorMode = ColorAssistMode.OFF
    private var appliedSuperResolution = SuperResolutionConfig.DEFAULT
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 当前是否已具备挂载特效的条件（首帧已渲染）。着色器编译很重，首次挂载必须晚于首帧，
     * 否则会抢占 prepare / 渲染线程，导致「首次进入转圈后播放错误」「进入即黑屏」。
     * 普通切集不重置此标志——管线保持原样，避免每集重新编译着色器；
     * 只有增强失败降级等必须换管线的场景才由 [setPlaybackStarted] 置 false 清空管线。
     */
    private var playbackStarted = false

    /**
     * 输出 Surface 是否已就绪。与 [playbackStarted] 共同构成特效挂载门控：
     * 两者都为 true 才允许调用 setVideoEffects 挂着色器，避免冷启动时 GL 管线
     * 先于 SurfaceTexture / SurfaceHolder 建立而触发 eglCreateWindowSurface 失败。
     */
    private var surfaceReady = false

    /** 空 effect graph 是否已建立（仅在 [preinitVideoEffects] 为 true 时才建立）。 */
    private var preinitDone = false

    /**
     * 上一次投递到 renderer 的是否为「非空特效列表」。
     *
     * Media3 1.4.x 在 `videoEffects` 从 null 首次变为非 null 时才会于 `onEnabled` 创建
     * CompositingVideoSinkProvider；播放中直接 `setVideoEffects` 只改字段，不会创建 sink。
     * 因此每当特效从「无」恢复到「有」（首次开启、Surface 错误恢复后重挂、关闭再开启）
     * 都必须触发一次管线激活，不能只在整个 ExoPlayer 生命周期里做一次。
     * 而在「已有特效」时切档（A → A+）无需重载，直接替换列表即可。
     */
    private var lastApplyHadEffects = false

    /** [preinitVideoEffects] 的持有者：延迟到 Surface 就绪后再决定是否同步建立空 graph。 */
    private val shouldPreinitEffectGraph = preinitVideoEffects.value

    /**
     * 裸流起播后等待首帧的最长窗口（毫秒）。Media3 复用 renderer 切源时
     * onRenderedFirstFrame 未必二次上报，用延时兜底复位门控，避免增强永久挂不回来。
     * 取 1200ms：足够覆盖正常首帧，又不会让用户在失败恢复后干等太久。
     */
    private val firstFrameFallbackMs = 1200L

    init {
        // 注意：此处与 setSurfaceReady(true) 都**不能**无条件 setVideoEffects(emptyList())。
        // Media3 1.4.x 一旦建立 effect graph，就会永久启用 CompositingVideoSinkProvider 的 GL 输出管线；
        // 哪怕 effect 列表为空，TextureView 的 Surface 销毁/重建时也会触发
        // "Make sure the SurfaceView ... has a valid Surface" / "Surface has already been released"。
        // 这里保持直通输出，等用户真正启用超分/色彩辅助时再通过 onEffectPipelineNeeded 激活。
        startObserving()
    }

    private fun startObserving() {
        combine(mode, mutableColorMode, mutableSuperResolution, viewportSize) {
                mode, colorMode, superResolution, viewportSize ->
            apply(mode, colorMode, superResolution, viewportSize)
        }.launchIn(scope)
    }

    override fun setMode(mode: VideoEnhancementMode) {
        mutableMode.value = mode
    }

    override fun setSuperResolution(config: SuperResolutionConfig) {
        mutableSuperResolution.value = config
    }

    override fun setColorMode(mode: ColorAssistMode) {
        mutableColorMode.value = mode
    }

    override fun setViewportSize(width: Int, height: Int) {
        viewportSize.value = dimensionsOrNull(width, height)
    }

    override fun reapply() {
        // 首帧还没渲染 / 输出 Surface 还没就绪就别急着挂：
        // 此时 prepare 正忙，着色器编译会把它拖垮，或对无效 Surface 做 EGL 输出。
        // 两个门控凑齐后由 setPlaybackStarted(true) / setSurfaceReady(true) 统一挂载。
        if (!playbackStarted || !surfaceReady) return
        val mode = appliedMode
        val color = appliedColorMode
        val sr = appliedSuperResolution
        if (mode == VideoEnhancementMode.OFF && color == ColorAssistMode.OFF && !sr.enabled) return
        // 先清空（restore 会把 applied* 置为关闭态），下一轮 Looper 消息再按原档位重建：
        // 同一帧内连续替换 effect 列表会令 Media3 播放线程死锁（见 apply() 注释），
        // 故两次调用必须跨消息，而不是紧挨着执行。
        restore()
        mainHandler.post {
            if (!controllerJob.isCancelled) apply(mode, color, sr, viewportSize.value)
        }
    }

    override fun setPlaybackStarted(started: Boolean) {
        if (started == playbackStarted) return
        playbackStarted = started
        if (!started) {
            // 需换管线（增强失败降级）时：清空旧 effect graph，让新源裸流起播。
            // 注意普通切集不会走到这里——那条路径必须保持管线原样，避免每集重编译着色器。
            mainHandler.removeCallbacksAndMessages(null)
            if (surfaceReady) {
                restore()
            } else {
                // Surface 已失效时不要再向播放线程投递 setVideoEffects，只复位记账状态。
                clearAppliedState()
            }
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
        // 首帧已出（或兜底到期）：若 Surface 也有效，才把期望档位真正挂上。
        attachExpectedEffectsIfAny()
    }

    override fun setSurfaceReady(ready: Boolean) {
        if (surfaceReady == ready) return
        traceEnhancement("surfaceReady=$ready playbackStarted=$playbackStarted")
        surfaceReady = ready
        if (!ready) return

        // 仅在显式要求预建时才建立空 effect graph（默认 false，不走这条路）。
        // 若已预建，跨一条 Looper 消息再挂着色器，避免同帧连续替换 effect 列表死锁。
        var didPreinit = false
        if (shouldPreinitEffectGraph && !preinitDone) {
            preinitDone = true
            runCatching { setVideoEffects(emptyList()) }
                .onFailure {
                    preinitDone = false
                    android.util.Log.w("VideoEnhancement", "预建特效管线失败", it)
                }
                .onSuccess { didPreinit = true }
        }
        // 首帧可能已经到达（或首帧兜底已触发），此时补挂期望档位。
        // 若刚刚 preinit 过，跨一条 Looper 消息再 apply，避免同帧连续替换 effect 列表死锁。
        if (playbackStarted) {
            if (didPreinit) {
                mainHandler.post {
                    if (!controllerJob.isCancelled && surfaceReady) attachExpectedEffectsIfAny()
                }
            } else {
                attachExpectedEffectsIfAny()
            }
        }
    }

    /** 首帧与输出 Surface 均就绪时，按当前期望档位挂载特效。 */
    private fun attachExpectedEffectsIfAny() {
        if (!playbackStarted || !surfaceReady) return
        val mode = mutableMode.value
        val color = mutableColorMode.value
        val sr = mutableSuperResolution.value
        if (mode == VideoEnhancementMode.OFF && color == ColorAssistMode.OFF && !sr.enabled) return
        traceEnhancement("attach after first frame mode=$mode color=$color sr=${sr.mode}/${sr.quality}")
        // 与 reapply 同理：restore 与 apply 必须跨消息，避免同帧连续替换列表导致播放线程死锁。
        restore()
        mainHandler.post {
            if (!controllerJob.isCancelled) apply(mode, color, sr, viewportSize.value)
        }
    }

    private fun clearAppliedState() {
        appliedMode = VideoEnhancementMode.OFF
        appliedColorMode = ColorAssistMode.OFF
        appliedSuperResolution = SuperResolutionConfig.DEFAULT
        // renderer 侧特效列表可能被清空（或即将被清空），下次挂特效需保守地重新确认管线激活。
        lastApplyHadEffects = false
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
        superResolution: SuperResolutionConfig,
        viewportSize: VideoDimensions?,
    ) {
        val enhancementOn = superResolution.enabled || mode != VideoEnhancementMode.OFF
        val colorOn = colorMode != ColorAssistMode.OFF

        // 首帧未出或输出 Surface 无效：绝不编译/挂载着色器。
        // mode/color/sr 只是宿主记下的「期望档位」，真正挂载统一推迟到
        // setPlaybackStarted(true) 与 setSurfaceReady(true) 两个门控都满足时。
        // 否则 page entry / 换集时 QUALITY 档会在 prepare 阶段抢渲染线程，
        // 或对无效 Surface 做 EGL 输出，造成转圈后报播放错误 / 首次进入黑屏。
        if (!playbackStarted || !surfaceReady) {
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
        if (mode == appliedMode && colorMode == appliedColorMode && superResolution == appliedSuperResolution) {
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
            val effects = buildList {
                    // 详细超分配置开启时以它为准；关闭时回退到既有四档链，兼容旧设置页。
                    if (superResolution.enabled) {
                        addAll(superResolution.buildEffects())
                    } else {
                        when (mode) {
                            VideoEnhancementMode.OFF -> Unit
                            VideoEnhancementMode.PERFORMANCE -> add(Anime4kRestoreEffect)
                            VideoEnhancementMode.BALANCED -> add(Anime4kRestoreQualityEffect)
                            VideoEnhancementMode.QUALITY -> {
                                add(Anime4kRestoreQualityEffect)
                                add(Anime4kUpscaleQualityEffect)
                            }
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
            }
            // 先通过 setVideoEffects 把特效列表交给 renderer，再在「由无到有」时触发媒体项重载，
            // 让 onEnabled 创建 CompositingVideoSinkProvider；否则只改字段、不会创建 GL sink，
            // 表现为「开关显示已开启，但画面完全没有超分效果」。
            setVideoEffects(effects)
            val hadEffects = effects.isNotEmpty()
            if (hadEffects && !lastApplyHadEffects) {
                onEffectPipelineNeeded?.invoke()
            }
            lastApplyHadEffects = hadEffects
        }.onFailure {
            android.util.Log.w("VideoEnhancement", "特效管线应用失败，已跳过", it)
        }
        traceEnhancement("apply mode=$mode color=$colorMode sr=${superResolution.mode}/${superResolution.quality} enhancementOn=$enhancementOn")
        appliedMode = mode
        appliedColorMode = colorMode
        appliedSuperResolution = superResolution
    }

    private fun restore() {
        if (appliedMode == VideoEnhancementMode.OFF &&
            appliedColorMode == ColorAssistMode.OFF &&
            !appliedSuperResolution.enabled
        ) return
        // Surface 已失效时不要再向播放线程投递 setVideoEffects，只复位记账状态；
        // 否则 GL 线程可能对已销毁的 output 再跑一次渲染/重配。
        if (surfaceReady) {
            runCatching { setVideoEffects(emptyList()) }
                .onFailure { android.util.Log.w("VideoEnhancement", "清空特效失败", it) }
        }
        clearAppliedState()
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
