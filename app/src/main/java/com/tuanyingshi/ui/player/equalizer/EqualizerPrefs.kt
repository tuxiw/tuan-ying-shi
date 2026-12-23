package com.tuanyingshi.ui.player.equalizer

import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.util.preferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 均衡器预设：5 段增益（dB），频点由 Android Equalizer 设备能力决定（常见 60/230/910/3.6k/14k Hz）。 */
data class EqualizerPreset(
    val id: String,
    val label: String,
    val bands: List<Float>,
)

val EQUALIZER_PRESETS: List<EqualizerPreset> = listOf(
    EqualizerPreset("flat", "平直", listOf(0f, 0f, 0f, 0f, 0f)),
    EqualizerPreset("dialogue", "人声", listOf(-3f, -1f, 3f, 6f, 4f)),
    EqualizerPreset("cinema", "影院", listOf(6f, 3f, -1f, 3f, 6f)),
    EqualizerPreset("bass", "低音", listOf(8f, 4f, 0f, 0f, 0f)),
    EqualizerPreset("treble", "高音", listOf(0f, 0f, 2f, 5f, 7f)),
    EqualizerPreset("night", "夜间", listOf(-6f, -3f, 2f, 3f, -5f)),
    EqualizerPreset("pop", "流行", listOf(-1f, 2f, 4f, 2f, -1f)),
    EqualizerPreset("rock", "摇滚", listOf(5f, 2f, -2f, 3f, 5f)),
    EqualizerPreset("jazz", "爵士", listOf(3f, 2f, 0f, 2f, 4f)),
    EqualizerPreset("classical", "古典", listOf(4f, 2f, -1f, 2f, 4f)),
    EqualizerPreset("electronic", "电子", listOf(6f, 3f, 0f, 3f, 6f)),
)

/** 均衡器设置（持久化，跨播放页保持）。 */
data class EqualizerSettings(
    val enabled: Boolean = false,
    val presetId: String = "flat",
    val bands: List<Float> = List(5) { 0f },
    val bassBoost: Int = 0,
    val virtualizer: Int = 0,
)

object EqualizerPrefs {
    private const val KEY_SETTINGS = "player_equalizer_settings"
    private val prefs = TuanyingApp.getInstance().preferences

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<EqualizerSettings> = _settings.asStateFlow()

    private fun load(): EqualizerSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return EqualizerSettings()
        return runCatching {
            val o = org.json.JSONObject(raw)
            val arr = o.optJSONArray("bands")
            val bands = (0 until 5).map { i -> arr?.optDouble(i, 0.0)?.toFloat() ?: 0f }
            EqualizerSettings(
                enabled = o.optBoolean("enabled", false),
                presetId = o.optString("presetId", "flat"),
                bands = bands,
                bassBoost = o.optInt("bassBoost", 0).coerceIn(0, 100),
                virtualizer = o.optInt("virtualizer", 0).coerceIn(0, 100),
            )
        }.getOrDefault(EqualizerSettings())
    }

    fun update(transform: (EqualizerSettings) -> EqualizerSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        val o = org.json.JSONObject().apply {
            put("enabled", next.enabled)
            put("presetId", next.presetId)
            put("bands", org.json.JSONArray(next.bands.map { it.toDouble() }))
            put("bassBoost", next.bassBoost)
            put("virtualizer", next.virtualizer)
        }
        prefs.edit().putString(KEY_SETTINGS, o.toString()).apply()
    }

    fun applyPreset(preset: EqualizerPreset) = update {
        it.copy(presetId = preset.id, bands = preset.bands.take(5).padTo(5, 0f))
    }

    private fun List<Float>.padTo(size: Int, fill: Float): List<Float> =
        if (this.size >= size) take(size) else this + List(size - this.size) { fill }
}
