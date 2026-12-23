package com.tuanyingshi.videoplayer.kernel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内核契约的纯 JVM 回归测试：不依赖 Android / 具体内核，
 * 验证状态层与宿主共同依赖的统一数据模型不会在换内核时漂移。
 */
class KernelContractTest {

    @Test
    fun `effect failure detected through nested cause chain`() {
        val innermost = VideoFrameProcessingException("shader compile failed")
        val wrapped = RuntimeException("wrapped", innermost)
        val error = PlaybackError(
            errorCode = KernelError.DECODE,
            errorCodeName = "ERROR_CODE_DECODING_FAILED",
            errorMessage = "playback failed",
            errorCause = wrapped,
        )
        assertTrue("特效失败必须能被状态层识别以触发自动降级", error.isVideoEffectFailure)
    }

    @Test
    fun `ordinary io failure is not mistaken for effect failure`() {
        val error = PlaybackError(KernelError.IO, "MEDIA_ERROR_IO", "timeout", java.io.IOException())
        assertFalse(error.isVideoEffectFailure)
    }

    @Test
    fun `video size computes aspect ratio from pixel ratio`() {
        assertEquals(16f / 9f, KernelVideoSize(1920, 1080).aspectRatio, 0.001f)
        assertEquals(4f / 3f, KernelVideoSize(1000, 1000, 4f / 3f).aspectRatio, 0.001f)
        assertEquals(0f, KernelVideoSize().aspectRatio, 0f)
    }

    @Test
    fun `default kernel capabilities carry no video effects`() {
        // Media3 是唯一内核，其能力由 Media3Kernel 显式声明；此处校验默认空实现语义不变。
        assertFalse(KernelCapabilities().supportsVideoEffects)
        assertFalse(KernelCapabilities().supportsPlaybackMetrics)
        assertFalse(KernelCapabilities().supportsHlsAdFilter)
    }

    @Test
    fun `kernel error codes are stable and distinct`() {
        val codes = listOf(
            KernelError.UNKNOWN, KernelError.SOURCE_INVALID, KernelError.IO,
            KernelError.DECODE, KernelError.TIMEOUT, KernelError.UNSUPPORTED,
        )
        assertEquals(codes.size, codes.toSet().size)
        assertNotEquals(KernelError.IO, KernelError.DECODE)
    }

    /** 模拟 Media3 特效异常的类名（状态层按类名匹配，不依赖具体类型）。 */
    private class VideoFrameProcessingException(message: String) : Exception(message)
}
