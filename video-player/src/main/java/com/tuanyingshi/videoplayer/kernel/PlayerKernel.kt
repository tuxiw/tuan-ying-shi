/*
 * 内核抽象层：播放器的所有「操作 / 状态查询 / 事件回调 / 能力声明」都收敛到这里。
 *
 * 设计目标：video-player 的状态层（VideoPlayerStateImpl）与宿主 app 只依赖本文件里的
 * 内核无关类型，不再直接持有 ExoPlayer。更换内核只需新增一个 PlayerKernel 实现，
 * 状态层与 UI 层无需改动。
 *
 * 当前唯一内核实现见 Media3Kernel。
 */
package com.tuanyingshi.videoplayer.kernel

import android.content.Context
import android.view.View
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementController
import kotlin.coroutines.CoroutineContext

/** 内核无关的播放状态（与具体内核的 STATE_* 常量一一映射）。 */
enum class KernelPlaybackState {
    IDLE, BUFFERING, READY, ENDED;

    companion object {
        /** 供日志展示的短名，避免各内核实现各写一套。 */
        fun shortName(state: KernelPlaybackState): String = state.name
    }
}

/** 单集循环 / 列表循环：列表循环的跨集切换仍由宿主处理，内核只需区分「单集循环」。 */
enum class KernelRepeatMode { OFF, ONE, ALL }

/** 唤醒锁策略：仅表达「是否保网络」，具体常量由内核实现映射。 */
enum class KernelWakeMode { NONE, NETWORK }

/** Seek 不连续的原因，用于弹幕等外部模块在跳转后重排时间轴。 */
enum class KernelDiscontinuityReason {
    SEEK, SEEK_ADJUSTMENT, PERIOD_TRANSITION, AUTO_TRANSITION, INTERNAL, UNKNOWN
}

/**
 * 内核无关的视频尺寸。
 *
 * 保留 pixelWidthHeightRatio 是为了兼容原 Media3 VideoSize 的宽高比计算方式，
 * 宿主（弹幕层 / adaptiveLayout）依赖 `width * pixelWidthHeightRatio / height`。
 */
data class KernelVideoSize(
    val width: Int = 0,
    val height: Int = 0,
    val pixelWidthHeightRatio: Float = 1f,
) {
    val aspectRatio: Float
        get() = if (height == 0 || width == 0) 0f else (width * pixelWidthHeightRatio) / height
}

/** 内核上报的轨道静态信息（供播放信息层展示）。 */
data class KernelTrackInfo(
    val resolution: String = "—",
    val codec: String = "—",
    val bitrateKbps: Int = 0,
    val frameRate: Float = 0f,
)

/**
 * 内核无关的播放错误。
 *
 * 替代原先直接暴露的 Media3 PlaybackException：宿主只需 errorCode / message / cause 做日志与
 * 换源决策，不需要知道底层异常类型。特效管线失败也由本类统一识别，供状态层自愈降级。
 */
data class PlaybackError(
    val errorCode: Int,
    val errorCodeName: String,
    val errorMessage: String?,
    val errorCause: Throwable?,
) {
    val message: String? get() = errorMessage
    val cause: Throwable? get() = errorCause

    /** 简洁摘要，用于链路日志。 */
    fun brief(): String =
        "code=$errorCode type=$errorCodeName msg=${errorMessage?.take(200)} " +
            "cause=${errorCause?.javaClass?.simpleName}:${errorCause?.message?.take(160)}"

    /**
     * 是否由视频特效（超分）管线引起：沿 cause 链按类名匹配。
     * 用类名而非类型判断，避免依赖各内核可能变化的内部异常类。
     */
    val isVideoEffectFailure: Boolean
        get() {
            var cause: Throwable? = errorCause
            var depth = 0
            while (cause != null && depth < 16) {
                val name = cause.javaClass.name
                if (name.contains("VideoFrameProcessingException") || name.contains("VideoSinkException")) {
                    return true
                }
                cause = cause.cause
                depth++
            }
            return false
        }
}

/** 内核能力声明：宿主据此隐藏不支持的功能入口（如无 Effect 能力的内核隐藏画质增强）。 */
data class KernelCapabilities(
    /** 是否支持播放中动态挂载视频特效（Anime4K / 色彩辅助）。 */
    val supportsVideoEffects: Boolean = false,
    /** 是否支持实测帧率 / 码率 / 下载速率指标。 */
    val supportsPlaybackMetrics: Boolean = false,
    /** 是否支持 HLS 广告分片过滤（Media3 DataSource 层实现）。 */
    val supportsHlsAdFilter: Boolean = false,
)

/**
 * 本项目统一的播放错误码。
 *
 * 各内核把自身错误码映射到这些稳定值；VM / 宿主只认 [PlaybackError]，
 * 显示文案与换源决策不依赖 Media3 / MediaPlayer 的具体数字。
 */
object KernelError {
    const val UNKNOWN = 1000
    /** 片源地址非法 / 新建数据源失败（含 content 文件不可读）。 */
    const val SOURCE_INVALID = 1001
    /** 网络 / IO 类失败（含 DNS、连接中断、读超时）。 */
    const val IO = 1002
    /** 解析 / 解码失败（容器不支持、编解码器不可用）。 */
    const val DECODE = 1003
    /** 加载超时。 */
    const val TIMEOUT = 1004
    /** 内核不支持该片源 / 当前设备能力不足。 */
    const val UNSUPPORTED = 1005
}

/**
 * 统一事件监听器。所有内核必须把自身回调转换成这些内核无关事件。
 *
 * 默认空实现，调用方按需覆写；状态层实现本接口，宿主的弹幕等模块也可注册进来。
 */
interface KernelEventListener {
    fun onIsPlayingChanged(isPlaying: Boolean, positionMs: Long, state: KernelPlaybackState) = Unit
    fun onPlaybackStateChanged(state: KernelPlaybackState, durationMs: Long, positionMs: Long) = Unit
    fun onVideoSizeChanged(size: KernelVideoSize) = Unit
    fun onPlayerError(error: PlaybackError, positionMs: Long) = Unit
    fun onRenderedFirstFrame(positionMs: Long, state: KernelPlaybackState) = Unit
    fun onTracksChanged(info: KernelTrackInfo) = Unit

    /** 实测帧率（fps），由内核的渲染帧监听估算；不支持的内核不上报。 */
    fun onFrameRateSampled(fps: Float) = Unit
    /** 实测码率（kbps），由内核的流量监听估算；不支持的内核不上报。 */
    fun onBitrateSampled(kbps: Long) = Unit
    /** 实时下载速率（字节/秒），空闲时内核应回落到 0。 */
    fun onDownloadSpeedSampled(bps: Long) = Unit

    /** 倍速变化（长按 / 设置 / 手势），弹幕层据此同步。 */
    fun onPlaybackSpeedChanged(speed: Float) = Unit
    /** 位置不连续（seek 等），弹幕层据此按新位置重排。 */
    fun onPositionDiscontinuity(reason: KernelDiscontinuityReason, positionMs: Long) = Unit

    /** 内嵌文字轨道列表变化（供「字幕」面板显示内嵌字幕入口）。 */
    fun onTextTracksChanged(labels: List<String>) = Unit
    /** 内嵌字幕当前 cue 文本变化（由 Media3 TextRenderer 上报）。 */
    fun onTextCuesChanged(cues: List<String>) = Unit
}

/**
 * 播放器内核接口。
 *
 * 约定：
 * - 所有单位统一为毫秒 / 字节 / 度，避免各内核单位不同造成上层换算；
 * - setVideoSource 只负责「装载片源」，不自动 prepare / play，时序由状态层掌控；
 * - setVideoSurface 由画面层创建 TextureView 时调用，换集期间**不得**重绑 surface；
 * - 事件通过 [addListener] 广播，状态层是默认监听者，宿主可追加自己的监听者。
 */
interface PlayerKernel {
    val capabilities: KernelCapabilities

    fun addListener(listener: KernelEventListener)
    fun removeListener(listener: KernelEventListener)

    val isPlaying: Boolean
    val currentPositionMs: Long
    val durationMs: Long
    val bufferedPositionMs: Long
    val playbackState: KernelPlaybackState
    val playbackSpeed: Float
    var playWhenReady: Boolean

    fun prepare()
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setPlaybackSpeed(speed: Float)
    fun setRepeatMode(mode: KernelRepeatMode)
    fun setWakeMode(mode: KernelWakeMode)

    /** 装载片源（本地绝对路径 / http(s) / content 等由内核自行分流）。 */
    fun setVideoSource(url: String, headers: Map<String, String>, forceAdFilter: Boolean = false)

    /** 绑定承载画面的 View（TextureView / SurfaceView）。 */
    fun setVideoSurface(view: View)
    /** 解除画面 View 绑定（仅 View 销毁时调用，换集不要调用）。 */
    fun clearVideoSurface(view: View)

    /** 清空帧率 / 码率 / 网速等采样窗口，换集时由状态层调用。 */
    fun resetMetrics()

    /** 当前音频会话 id，供音频均衡器 / 音效挂载；不支持时为 -1。 */
    val audioSessionId: Int

    /** 读取一份实时播放诊断快照（编解码、帧率、丢帧、缓冲、下载速率等）。 */
    fun getDiagnostics(): KernelDiagnostics

    /**
     * 创建画质增强控制器；不支持特效的内核返回空实现（NoOp），保证上层无需判空。
     */
    fun createEnhancementController(parentCoroutineContext: CoroutineContext): VideoEnhancementController

    fun release()
}
