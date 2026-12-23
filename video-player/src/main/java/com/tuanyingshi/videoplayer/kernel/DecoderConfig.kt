package com.tuanyingshi.videoplayer.kernel

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/** 解码方式（对齐参考播放器的自动 / 硬解 / 硬解+ / 软解）。 */
enum class VideoDecoderMode(val label: String, val description: String) {
    AUTO("自动", "由系统选择解码器，硬件解码失败时自动回退软解"),
    HARDWARE("硬解", "仅使用硬件解码器，功耗低，但部分编码可能不支持"),
    HARDWARE_PLUS("硬解+", "优先硬件解码，异常时自动回退到软件解码"),
    SOFTWARE("软解", "仅使用软件解码器，兼容性最好，功耗较高"),
}

/** 解码预设（影响异步队列、帧合并与软/硬解码器排序）。 */
enum class VideoDecoderPreset(val label: String, val description: String) {
    FAST("快速", "允许视频帧合并，降低解码开销"),
    STANDARD("标准", "均衡的解码与缓冲策略（默认）"),
    HIGH_QUALITY("高清", "关闭视频帧合并，优先保持画质与流畅度"),
    LOW_LATENCY("低延迟", "强制异步解码队列，缩短首帧与 seek 等待"),
    SOFTWARE_FAST("软解快速", "在软解模式下优先轻量解码器"),
}

/**
 * 按 [mode] 与 [preset] 组装 Media3 的 RenderersFactory，应用到 ExoPlayer.Builder。
 *
 * 通过自定义 [MediaCodecSelector] 过滤 / 排序系统解码器列表：
 * - 硬解 / 软解分别只保留对应类型（使用 Media3 封装的 [MediaCodecInfo.hardwareAccelerated] /
 *   [MediaCodecInfo.softwareOnly]，无需区分 Android 版本）；
 * - 硬解+ 保留全部并让硬件解码器排在前面，配合 `setEnableDecoderFallback(true)` 实现自动回退。
 */
@OptIn(UnstableApi::class)
fun ExoPlayer.Builder.applyDecoderConfig(
    context: Context,
    mode: VideoDecoderMode,
    preset: VideoDecoderPreset,
): ExoPlayer.Builder {
    val renderersFactory = DefaultRenderersFactory(context).apply {
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        setEnableDecoderFallback(mode != VideoDecoderMode.HARDWARE)
        setMediaCodecSelector(ConfigurableMediaCodecSelector(mode, preset))
        when (preset) {
            VideoDecoderPreset.LOW_LATENCY -> forceEnableMediaCodecAsynchronousQueueing()
            VideoDecoderPreset.FAST, VideoDecoderPreset.SOFTWARE_FAST ->
                setAllowedVideoJoiningTimeMs(0L)
            VideoDecoderPreset.HIGH_QUALITY -> setAllowedVideoJoiningTimeMs(2_500L)
            VideoDecoderPreset.STANDARD -> Unit
        }
    }
    return setRenderersFactory(renderersFactory)
}

@OptIn(UnstableApi::class)
private class ConfigurableMediaCodecSelector(
    private val mode: VideoDecoderMode,
    private val preset: VideoDecoderPreset,
) : MediaCodecSelector {

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(
            mimeType, requiresSecureDecoder, requiresTunnelingDecoder,
        )
        val filtered = when (mode) {
            VideoDecoderMode.AUTO, VideoDecoderMode.HARDWARE_PLUS -> all
            VideoDecoderMode.HARDWARE -> all.filter { isHardware(it) }
            VideoDecoderMode.SOFTWARE -> all.filterNot { isHardware(it) }
        }
        val sorted = when {
            mode == VideoDecoderMode.HARDWARE_PLUS ||
                preset == VideoDecoderPreset.HIGH_QUALITY ->
                filtered.sortedByDescending { isHardware(it) }
            mode == VideoDecoderMode.SOFTWARE && preset == VideoDecoderPreset.SOFTWARE_FAST ->
                filtered.sortedByDescending { isLightSoftware(it) }
            else -> filtered
        }
        // 过滤后为空时回退到原始列表：避免用户选了「硬解」但某编码无硬解时直接播不了，
        // 由上层 onPlaybackError 走换源逻辑，而不是在 decoder 查询阶段硬失败。
        return sorted.ifEmpty { all }
    }

    private fun isHardware(info: MediaCodecInfo): Boolean {
        return info.hardwareAccelerated || !info.softwareOnly
    }

    private fun isLightSoftware(info: MediaCodecInfo): Boolean {
        val name = info.name.lowercase()
        return name.contains("ffmpeg") || name.contains("google") || name.contains("c2.android")
    }
}
