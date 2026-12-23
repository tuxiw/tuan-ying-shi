package com.tuanyingshi.videoplayer.kernel

/**
 * 播放诊断快照（内核无关）。由 [PlayerKernel.getDiagnostics] 按需读取，
 * 供「播放诊断」面板每秒采样一次并给出健康提示。
 */
data class KernelDiagnostics(
    val playbackState: KernelPlaybackState = KernelPlaybackState.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val totalBufferedDurationMs: Long = 0L,
    val containerMimeType: String = "—",
    val videoCodec: String = "—",
    val videoResolution: String = "—",
    val videoBitrateKbps: Int = 0,
    val videoFrameRate: Float = 0f,
    val measuredFrameRate: Float = 0f,
    val measuredBitrateKbps: Long = 0L,
    val videoDecoder: String = "—",
    val audioCodec: String = "—",
    val audioSampleRateHz: Int = 0,
    val audioChannelCount: Int = 0,
    val audioBitrateKbps: Int = 0,
    val audioDecoder: String = "—",
    val droppedFrames: Int = 0,
    val droppedElapsedMs: Long = 0L,
    val downloadSpeedBps: Long = 0L,
    val bandwidthEstimateBps: Long = 0L,
    val audioSessionId: Int = -1,
)
