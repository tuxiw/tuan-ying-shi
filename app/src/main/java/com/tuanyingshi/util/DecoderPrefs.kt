package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.videoplayer.kernel.VideoDecoderMode
import com.tuanyingshi.videoplayer.kernel.VideoDecoderPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 解码器设置偏好：解码方式与预设，在每次创建 Media3 内核时应用。 */
object DecoderPrefs {
    private const val KEY_MODE = "player_decoder_mode"
    private const val KEY_PRESET = "player_decoder_preset"

    private val prefs = TuanyingApp.getInstance().preferences

    private val _mode = MutableStateFlow(
        runCatching { VideoDecoderMode.valueOf(prefs.getString(KEY_MODE, VideoDecoderMode.HARDWARE_PLUS.name) ?: "") }
            .getOrDefault(VideoDecoderMode.HARDWARE_PLUS),
    )
    val mode: StateFlow<VideoDecoderMode> = _mode.asStateFlow()

    private val _preset = MutableStateFlow(
        runCatching { VideoDecoderPreset.valueOf(prefs.getString(KEY_PRESET, VideoDecoderPreset.FAST.name) ?: "") }
            .getOrDefault(VideoDecoderPreset.FAST),
    )
    val preset: StateFlow<VideoDecoderPreset> = _preset.asStateFlow()

    fun setMode(mode: VideoDecoderMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _mode.value = mode
    }

    fun setPreset(preset: VideoDecoderPreset) {
        prefs.edit().putString(KEY_PRESET, preset.name).apply()
        _preset.value = preset
    }
}
