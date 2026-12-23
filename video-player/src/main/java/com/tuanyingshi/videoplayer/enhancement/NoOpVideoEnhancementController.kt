package com.tuanyingshi.videoplayer.enhancement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 无特效能力内核的空实现。
 *
 * 不支持视频特效的内核（如 IJK / MPV / 系统 MediaPlayer）在
 * [com.tuanyingshi.videoplayer.kernel.PlayerKernel.createEnhancementController] 里返回本对象即可，
 * 状态层与 UI 无需判空。宿主按 kernel.capabilities.supportsVideoEffects 隐藏
 * 画质增强 / 色彩辅助入口（播放器顶栏、更多面板与播放设置页均已接入能力降级）。
 */
class NoOpVideoEnhancementController : VideoEnhancementController {
    private val mutableMode = MutableStateFlow(VideoEnhancementMode.OFF)
    override val mode: StateFlow<VideoEnhancementMode> = mutableMode.asStateFlow()

    override fun setMode(mode: VideoEnhancementMode) { mutableMode.value = mode }
    private val mutableSuperResolution = MutableStateFlow(SuperResolutionConfig.DEFAULT)
    override val superResolution: StateFlow<SuperResolutionConfig> = mutableSuperResolution.asStateFlow()
    override fun setSuperResolution(config: SuperResolutionConfig) { mutableSuperResolution.value = config }
    override fun setColorMode(mode: ColorAssistMode) = Unit
    override fun setViewportSize(width: Int, height: Int) = Unit
    override fun reapply() = Unit
    override fun setPlaybackStarted(started: Boolean) = Unit
    override fun setSurfaceReady(ready: Boolean) = Unit
    override fun close() = Unit
}
