/*
 * Media3 ExoPlayer 内核实现。
 *
 * 所有 Media3 / ExoPlayer 专有类型都被限制在本文件与 Utils.kt（数据源组装）、
 * enhancement 包（Anime4K 特效）内部；状态层与宿主 app 只看到 kernel 包下的内核无关类型。
 */
package com.tuanyingshi.videoplayer.kernel

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementController
import com.tuanyingshi.videoplayer.enhancement.createVideoEnhancementController
import com.tuanyingshi.videoplayer.loadControlCreator
import com.tuanyingshi.videoplayer.setVideoUrl
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * 创建默认 Media3 内核。
 *
 * [config] 保留原 ExoPlayer.Builder 配置钩子，供需要定制缓冲 / seek 增量的场景使用；
 * 它只在本函数内部生效，不会泄漏到状态层接口。
 */
@OptIn(UnstableApi::class)
fun createMedia3Kernel(
    context: Context,
    config: ExoPlayer.Builder.() -> Unit = {},
): Media3Kernel {
    val builder = ExoPlayer.Builder(context).apply {
        setLoadControl(loadControlCreator())
        setSeekForwardIncrementMs(15 * 1000)
        setSeekBackIncrementMs(15 * 1000)
        // 少数场景（暂停态切全屏 / 进出小窗重组）仍需重绑 surface，Media3 替换 video output
        // 时会同步阻塞主线程等待渲染线程确认，默认 2s 在慢设备上偶发不够。放宽到 3s 作为兜底。
        // 不能再大——主线程阻塞超过约 5s 会被系统判为 ANR。
        // 换集 / 刷新已不再重绑 surface，不会走到这条阻塞路径。
        setDetachSurfaceTimeoutMs(3_000)
    }
    // 宿主自定义配置（如解码器设置）在基础默认值之后应用
    builder.config()
    return Media3Kernel(builder.build(), context)
}

/** Media3 ExoPlayer 内核。详见 [PlayerKernel] 的接口约定。 */
@OptIn(UnstableApi::class)
class Media3Kernel internal constructor(
    private val exoPlayer: ExoPlayer,
    private val context: Context,
) : PlayerKernel {

    override val capabilities = KernelCapabilities(
        supportsVideoEffects = true,
        supportsPlaybackMetrics = true,
        supportsHlsAdFilter = true,
    )

    private val listeners = CopyOnWriteArrayList<KernelEventListener>()
    private val mainHandler = Handler(Looper.getMainLooper())

    // ===== 实测指标（原 VideoPlayerStateImpl 内的 Media3 监听器整体迁入内核） =====

    /** 实测渲染帧率兜底：HLS / 部分封装不上报 Format.frameRate，用真实渲染帧间隔估算。 */
    private val frameRateMeter = object : VideoFrameMetadataListener {
        private val samples = LongArray(FRAME_RATE_SAMPLE_COUNT)
        private var filled = 0
        private var cursor = 0
        private var lastPublishMs = 0L

        override fun onVideoFrameAboutToBeRendered(
            presentationTimeUs: Long,
            releaseTimeNs: Long,
            format: androidx.media3.common.Format,
            mediaFormat: MediaFormat?,
        ) {
            samples[cursor] = presentationTimeUs
            cursor = (cursor + 1) % FRAME_RATE_SAMPLE_COUNT
            if (filled < FRAME_RATE_SAMPLE_COUNT) filled++
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastPublishMs < FRAME_RATE_PUBLISH_INTERVAL_MS || filled < 2) return
            lastPublishMs = nowMs
            val newest = samples[(cursor - 1 + FRAME_RATE_SAMPLE_COUNT) % FRAME_RATE_SAMPLE_COUNT]
            val oldest = samples[if (filled < FRAME_RATE_SAMPLE_COUNT) 0 else cursor]
            val spanUs = newest - oldest
            if (spanUs <= 0) return
            val fps = (filled - 1).toFloat() * 1_000_000f / spanUs
            if (fps < 1f || fps > 240f) return // 异常值（seek 等）直接丢弃
            // 回调跑在播放线程，收敛到主线程后再广播，避免高频改 Compose 状态拖累渲染。
            mainHandler.post { emit { it.onFrameRateSampled(fps) } }
        }

        fun reset() {
            filled = 0
            cursor = 0
            lastPublishMs = 0L
        }
    }

    /** 实测码率：按「分片字节数 / 分片媒体时长」滑动平均，HLS 与 mp4 都能估出真实码率。 */
    private val bitrateMeter = object : AnalyticsListener {
        private val samples = LongArray(BITRATE_SAMPLE_COUNT)
        private var filled = 0
        private var cursor = 0
        private var lastLoadPosMs = -1L

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
            val type = mediaLoadData.trackType
            if (type != C.TRACK_TYPE_VIDEO && type != C.TRACK_TYPE_DEFAULT && type != C.TRACK_TYPE_UNKNOWN) return
            val durMs = mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs
            val kbps = if (durMs > 0) {
                (loadEventInfo.bytesLoaded * 8L) / durMs
            } else {
                // progressive（mp4 直链 / 本地文件）不上报分片时间，
                // 用「两次 load 之间实际播过的时长」作分母估算。
                val pos = exoPlayer.currentPosition
                val prev = lastLoadPosMs
                lastLoadPosMs = pos
                if (prev < 0 || !exoPlayer.isPlaying) return
                val played = pos - prev
                if (played < BITRATE_MIN_WINDOW_MS || played > BITRATE_MAX_WINDOW_MS) return
                (loadEventInfo.bytesLoaded * 8L) / played
            }
            if (kbps < BITRATE_MIN_KBPS || kbps > BITRATE_MAX_KBPS) return
            samples[cursor] = kbps
            cursor = (cursor + 1) % BITRATE_SAMPLE_COUNT
            if (filled < BITRATE_SAMPLE_COUNT) filled++
            var sum = 0L
            for (i in 0 until filled) sum += samples[i]
            val avg = (sum / filled).toInt()
            mainHandler.post { emit { it.onBitrateSampled(avg.toLong()) } }
        }

        fun reset() {
            filled = 0
            cursor = 0
            lastLoadPosMs = -1L
            mainHandler.post { emit { it.onBitrateSampled(0L) } }
        }
    }

    /** 实时下载速率：2.5s 滑动窗内媒体字节量 / 时间，空闲自然回落到 0。 */
    private val speedMeter = object : AnalyticsListener {
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private val windowMs = 2500L

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
            val bytes = loadEventInfo.bytesLoaded
            if (bytes <= 0) return
            val stamp = SystemClock.elapsedRealtime() to bytes
            mainHandler.post { recordAndPublish(stamp) }
        }

        private val decayRunnable: Runnable = Runnable {
            prune(SystemClock.elapsedRealtime())
            publish()
            if (samples.isNotEmpty()) mainHandler.postDelayed(decayRunnable, windowMs)
        }

        private fun recordAndPublish(sample: Pair<Long, Long>) {
            samples.addLast(sample)
            prune(SystemClock.elapsedRealtime())
            publish()
            mainHandler.removeCallbacks(decayRunnable)
            mainHandler.postDelayed(decayRunnable, windowMs)
        }

        private fun prune(now: Long) {
            while (samples.isNotEmpty() && now - samples.first().first > windowMs) {
                samples.removeFirst()
            }
        }

        private fun publish() {
            val now = SystemClock.elapsedRealtime()
            prune(now)
            val bps = if (samples.isEmpty()) {
                0L
            } else {
                val spanMs = (now - samples.first().first).coerceAtLeast(1)
                (samples.sumOf { it.second } * 1000L) / spanMs
            }
            emit { it.onDownloadSpeedSampled(bps) }
        }

        fun reset() {
            mainHandler.removeCallbacks(decayRunnable)
            samples.clear()
            mainHandler.post { emit { it.onDownloadSpeedSampled(0L) } }
        }
    }

    /** 播放诊断采集：解码器、格式、丢帧、带宽估计等 Media3 Analytics 指标。 */
    private var videoDecoderName = "—"
    private var audioDecoderName = "—"
    private var droppedFrames = 0
    private var droppedElapsedMs = 0L
    private var bandwidthEstimateBps = 0L
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var containerMimeType = "—"
    private var measuredFrameRate = 0f
    private var measuredBitrateKbps = 0L
    private var downloadSpeedBps = 0L

    private val diagnosticsMeter = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            videoDecoderName = decoderName
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            audioDecoderName = decoderName
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            this@Media3Kernel.droppedFrames += droppedFrames
            this@Media3Kernel.droppedElapsedMs += elapsedMs
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            videoFormat = format
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            audioFormat = format
        }

        override fun onDownstreamFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            mediaLoadData: MediaLoadData,
        ) {
            mediaLoadData.trackFormat?.containerMimeType?.takeIf { it.isNotBlank() }?.let {
                containerMimeType = it
            }
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            bandwidthEstimateBps = bitrateEstimate
        }

        fun reset() {
            droppedFrames = 0
            droppedElapsedMs = 0L
            bandwidthEstimateBps = 0L
            videoFormat = null
            audioFormat = null
            containerMimeType = "—"
        }
    }

    /** Media3 原生回调 → 内核无关事件的唯一转换点。 */
    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            emit { it.onIsPlayingChanged(isPlaying, exoPlayer.currentPosition, mapState(exoPlayer.playbackState)) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val state = mapState(playbackState)
            emit { it.onPlaybackStateChanged(state, exoPlayer.duration, exoPlayer.currentPosition) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            emit {
                it.onVideoSizeChanged(
                    KernelVideoSize(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            emit {
                it.onPlayerError(mapError(error), exoPlayer.currentPosition)
            }
        }

        override fun onRenderedFirstFrame() {
            emit { it.onRenderedFirstFrame(exoPlayer.currentPosition, mapState(exoPlayer.playbackState)) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            // 与原行为一致：轨道变化时丢弃上一片源的帧率 / 码率采样，避免旧值污染新轨道统计。
            frameRateMeter.reset()
            bitrateMeter.reset()
            diagnosticsMeter.reset()
            val textTracks = tracks.groups
                .filter { it.type == C.TRACK_TYPE_TEXT }
                .flatMap { group ->
                    (0 until group.length).mapNotNull { i ->
                        val f = group.mediaTrackGroup.getFormat(i)
                        f.label ?: f.language ?: "字幕"
                    }
                }
            emit { it.onTracksChanged(mapTracks(tracks)) }
            emit { it.onTextTracksChanged(textTracks) }
        }

        override fun onCues(cueGroup: CueGroup) {
            emit {
                it.onTextCuesChanged(
                    cueGroup.cues.mapNotNull { cue -> cue.text?.toString()?.trim() }.filter { it.isNotEmpty() }
                )
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
            emit { it.onPlaybackSpeedChanged(playbackParameters.speed) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val mapped = when (reason) {
                Player.DISCONTINUITY_REASON_SEEK -> KernelDiscontinuityReason.SEEK
                Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> KernelDiscontinuityReason.SEEK_ADJUSTMENT
                Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> KernelDiscontinuityReason.AUTO_TRANSITION
                Player.DISCONTINUITY_REASON_INTERNAL -> KernelDiscontinuityReason.INTERNAL
                else -> KernelDiscontinuityReason.UNKNOWN
            }
            emit { it.onPositionDiscontinuity(mapped, newPosition.positionMs) }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        exoPlayer.setVideoFrameMetadataListener(frameRateMeter)
        exoPlayer.addAnalyticsListener(bitrateMeter)
        exoPlayer.addAnalyticsListener(speedMeter)
        exoPlayer.addAnalyticsListener(diagnosticsMeter)
        // 诊断快照需要本地缓存采样值，同时仍向外部监听器广播
        addListener(object : KernelEventListener {
            override fun onFrameRateSampled(fps: Float) { measuredFrameRate = fps }
            override fun onBitrateSampled(kbps: Long) { measuredBitrateKbps = kbps }
            override fun onDownloadSpeedSampled(bps: Long) { downloadSpeedBps = bps }
        })
    }

    private inline fun emit(block: (KernelEventListener) -> Unit) {
        for (listener in listeners) {
            runCatching { block(listener) }
        }
    }

    /**
     * Media3 错误 → 本项目统一错误：数字码映射到 [KernelError] 稳定值，
     * 原始 errorCodeName / message / cause 保留供日志与特效失败识别使用。
     */
    private fun mapError(error: PlaybackException): PlaybackError {
        val name = error.errorCodeName.orEmpty()
        val code = when {
            name.startsWith("ERROR_CODE_IO_") || name.contains("NETWORK") -> KernelError.IO
            name == "ERROR_CODE_TIMEOUT" -> KernelError.TIMEOUT
            name.startsWith("ERROR_CODE_DECOD") || name.startsWith("ERROR_CODE_PARSING") -> KernelError.DECODE
            name.startsWith("ERROR_CODE_UNSUPPORTED") -> KernelError.UNSUPPORTED
            else -> KernelError.UNKNOWN
        }
        return PlaybackError(
            errorCode = code,
            errorCodeName = name.ifEmpty { "UNKNOWN" },
            errorMessage = error.message,
            errorCause = error.cause,
        )
    }

    private fun mapState(state: Int): KernelPlaybackState = when (state) {
        Player.STATE_IDLE -> KernelPlaybackState.IDLE
        Player.STATE_BUFFERING -> KernelPlaybackState.BUFFERING
        Player.STATE_READY -> KernelPlaybackState.READY
        Player.STATE_ENDED -> KernelPlaybackState.ENDED
        else -> KernelPlaybackState.IDLE
    }

    private fun mapTracks(tracks: Tracks): KernelTrackInfo {
        val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
        val format = if (group != null && group.mediaTrackGroup.length > 0) {
            group.mediaTrackGroup.getFormat(0)
        } else null
        val resolution = if (format != null && format.width > 0 && format.height > 0) {
            "${format.width}x${format.height}"
        } else "—"
        val codec = format?.codecs ?: format?.sampleMimeType ?: "—"
        val bitrateKbps = when {
            format == null -> 0
            format.averageBitrate > 0 -> format.averageBitrate / 1000
            format.peakBitrate > 0 -> format.peakBitrate / 1000
            format.bitrate > 0 -> format.bitrate / 1000
            else -> 0
        }
        val frameRate = if (format != null && format.frameRate > 0f) format.frameRate else 0f
        return KernelTrackInfo(resolution, codec, bitrateKbps, frameRate)
    }

    // ===== PlayerKernel 接口实现 =====

    override fun addListener(listener: KernelEventListener) {
        if (listener !in listeners) listeners.add(listener)
    }

    override fun removeListener(listener: KernelEventListener) {
        listeners.remove(listener)
    }

    override val isPlaying: Boolean get() = exoPlayer.isPlaying
    override val currentPositionMs: Long get() = exoPlayer.currentPosition
    override val durationMs: Long get() = exoPlayer.duration
    override val bufferedPositionMs: Long get() = exoPlayer.bufferedPosition
    override val playbackState: KernelPlaybackState get() = mapState(exoPlayer.playbackState)
    override val playbackSpeed: Float get() = exoPlayer.playbackParameters.speed
    override var playWhenReady: Boolean
        get() = exoPlayer.playWhenReady
        set(value) { exoPlayer.playWhenReady = value }

    override fun prepare() = exoPlayer.prepare()
    override fun play() = exoPlayer.play()
    override fun pause() = exoPlayer.pause()
    override fun seekTo(positionMs: Long) = exoPlayer.seekTo(positionMs)
    override fun setPlaybackSpeed(speed: Float) = exoPlayer.setPlaybackSpeed(speed)

    override fun setRepeatMode(mode: KernelRepeatMode) {
        exoPlayer.repeatMode = when (mode) {
            KernelRepeatMode.OFF -> Player.REPEAT_MODE_OFF
            KernelRepeatMode.ONE -> Player.REPEAT_MODE_ONE
            KernelRepeatMode.ALL -> Player.REPEAT_MODE_ALL
        }
    }

    override fun setWakeMode(mode: KernelWakeMode) {
        exoPlayer.setWakeMode(
            when (mode) {
                KernelWakeMode.NONE -> C.WAKE_MODE_NONE
                KernelWakeMode.NETWORK -> C.WAKE_MODE_NETWORK
            }
        )
    }

    override fun setVideoSource(url: String, headers: Map<String, String>, forceAdFilter: Boolean) {
        exoPlayer.setVideoUrl(url, headers, context, forceAdFilter)
    }

    override fun setVideoSurface(view: View) {
        when (view) {
            is TextureView -> exoPlayer.setVideoTextureView(view)
            is SurfaceView -> exoPlayer.setVideoSurfaceView(view)
        }
    }

    override fun clearVideoSurface(view: View) {
        when (view) {
            is TextureView -> exoPlayer.clearVideoTextureView(view)
            is SurfaceView -> exoPlayer.clearVideoSurfaceView(view)
        }
    }

    override fun resetMetrics() {
        frameRateMeter.reset()
        bitrateMeter.reset()
        speedMeter.reset()
        diagnosticsMeter.reset()
        measuredFrameRate = 0f
        measuredBitrateKbps = 0L
        downloadSpeedBps = 0L
    }

    override val audioSessionId: Int get() = exoPlayer.audioSessionId

    override fun getDiagnostics(): KernelDiagnostics = KernelDiagnostics(
        playbackState = mapState(exoPlayer.playbackState),
        positionMs = exoPlayer.currentPosition,
        durationMs = exoPlayer.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
        bufferedPositionMs = exoPlayer.bufferedPosition,
        totalBufferedDurationMs = exoPlayer.totalBufferedDuration,
        containerMimeType = containerMimeType,
        videoCodec = videoFormat?.codecs ?: videoFormat?.sampleMimeType ?: "—",
        videoResolution = if ((videoFormat?.width ?: 0) > 0 && (videoFormat?.height ?: 0) > 0) {
            "${videoFormat!!.width}x${videoFormat!!.height}"
        } else "—",
        videoBitrateKbps = (videoFormat?.averageBitrate?.takeIf { it > 0 }
            ?: videoFormat?.bitrate?.takeIf { it > 0 } ?: 0) / 1000,
        videoFrameRate = videoFormat?.frameRate?.takeIf { it > 0f } ?: 0f,
        measuredFrameRate = measuredFrameRate,
        measuredBitrateKbps = measuredBitrateKbps,
        videoDecoder = videoDecoderName,
        audioCodec = audioFormat?.codecs ?: audioFormat?.sampleMimeType ?: "—",
        audioSampleRateHz = audioFormat?.sampleRate ?: 0,
        audioChannelCount = audioFormat?.channelCount ?: 0,
        audioBitrateKbps = (audioFormat?.averageBitrate?.takeIf { it > 0 }
            ?: audioFormat?.bitrate?.takeIf { it > 0 } ?: 0) / 1000,
        audioDecoder = audioDecoderName,
        droppedFrames = droppedFrames,
        droppedElapsedMs = droppedElapsedMs,
        downloadSpeedBps = downloadSpeedBps,
        bandwidthEstimateBps = bandwidthEstimateBps,
        audioSessionId = exoPlayer.audioSessionId,
    )

    override fun createEnhancementController(parentCoroutineContext: CoroutineContext): VideoEnhancementController =
        createVideoEnhancementController(
            exoPlayer = exoPlayer,
            initEffectGraphInAdvance = MutableStateFlow(false),
            parentCoroutineContext = parentCoroutineContext,
            // Media3 1.4.1 只在 renderer 的 onEnabled 阶段根据 videoEffects != null 创建
            // CompositingVideoSinkProvider；播放中首次调用 setVideoEffects 只设置字段，不会
            // 激活 GL sink。因此在首次真正需要特效时重载当前媒体项（保留进度），让 renderer
            // onReset → onEnabled 激活合成管线。未启用特效时不重载，播放全程走直通输出，
            // 彻底避开 CompositingVideoSinkProvider 在 Surface 重建时的 released Surface 竞态。
            onEffectPipelineNeeded = { reloadCurrentSourceForEffects() },
        )

    /** 保留当前进度重载媒体项，使新建的 videoEffects 在 renderer 重新启用时生效。 */
    private fun reloadCurrentSourceForEffects() {
        val item = exoPlayer.currentMediaItem ?: return
        val position = exoPlayer.currentPosition
        val wasPlaying = exoPlayer.isPlaying
        mainHandler.post {
            runCatching {
                exoPlayer.setMediaItem(item, position)
                exoPlayer.prepare()
                exoPlayer.playWhenReady = wasPlaying
            }.onFailure { android.util.Log.w("VideoEnhancement", "激活特效管线重载失败", it) }
        }
    }

    override fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        exoPlayer.release()
    }
}

private const val BITRATE_SAMPLE_COUNT = 6
private const val BITRATE_MIN_KBPS = 32L
private const val BITRATE_MAX_KBPS = 200_000L
private const val BITRATE_MIN_WINDOW_MS = 200L
private const val BITRATE_MAX_WINDOW_MS = 5000L
private const val FRAME_RATE_SAMPLE_COUNT = 24
private const val FRAME_RATE_PUBLISH_INTERVAL_MS = 1000L
