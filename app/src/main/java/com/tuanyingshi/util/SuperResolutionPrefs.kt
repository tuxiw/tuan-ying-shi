package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.videoplayer.enhancement.Anime4kMode
import com.tuanyingshi.videoplayer.enhancement.Anime4kQuality
import com.tuanyingshi.videoplayer.enhancement.SuperResolutionConfig
import com.tuanyingshi.videoplayer.enhancement.VideoEnhancementMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 详细 Anime4K 超分设置（对齐参考播放器 SuperResolutionService）。
 *
 * 持久化键：
 * - `super_resolution_last_mode` / `super_resolution_last_quality`：最近一次手动选的模式与质量；
 * - `super_resolution_remember`：记忆超分模式（默认关闭，开启后自动应用上次设置到所有视频）；
 * - `super_resolution_darken` / `thin` / `deblur`：线条处理，全局持久化、不受记忆开关影响。
 *
 * 与既有 [PlayerEnhancementPrefs.enhancementMode] 的关系：
 * 未开启记忆时，每次进入播放页回到设置页的全局画质增强档位（默认关闭），
 * 避免旧设置页的「画质增强」被详细面板静默覆盖；开启记忆后以最近一次超分设置为准。
 */
object SuperResolutionPrefs {
    private const val KEY_LAST_MODE = "super_resolution_last_mode"
    private const val KEY_LAST_QUALITY = "super_resolution_last_quality"
    private const val KEY_REMEMBER = "super_resolution_remember"
    private const val KEY_DARKEN = "super_resolution_darken"
    private const val KEY_THIN = "super_resolution_thin"
    private const val KEY_DEBLUR = "super_resolution_deblur"

    private val prefs = TuanyingApp.getInstance().preferences

    private val _lastMode = MutableStateFlow(parseMode(prefs.getString(KEY_LAST_MODE, null)))
    private val _lastQuality = MutableStateFlow(parseQuality(prefs.getString(KEY_LAST_QUALITY, null)))
    private val _remember = MutableStateFlow(prefs.getBoolean(KEY_REMEMBER, false))
    private val _darken = MutableStateFlow(prefs.getBoolean(KEY_DARKEN, false))
    private val _thin = MutableStateFlow(prefs.getBoolean(KEY_THIN, false))
    private val _deblur = MutableStateFlow(prefs.getBoolean(KEY_DEBLUR, false))

    private val _mode = MutableStateFlow(if (_remember.value) _lastMode.value else Anime4kMode.OFF)
    private val _quality = MutableStateFlow(if (_remember.value) _lastQuality.value else Anime4kQuality.BALANCED)

    val mode: StateFlow<Anime4kMode> = _mode.asStateFlow()
    val quality: StateFlow<Anime4kQuality> = _quality.asStateFlow()
    val remember: StateFlow<Boolean> = _remember.asStateFlow()
    val darken: StateFlow<Boolean> = _darken.asStateFlow()
    val thin: StateFlow<Boolean> = _thin.asStateFlow()
    val deblur: StateFlow<Boolean> = _deblur.asStateFlow()
    val lastMode: StateFlow<Anime4kMode> = _lastMode.asStateFlow()
    val lastQuality: StateFlow<Anime4kQuality> = _lastQuality.asStateFlow()

    private val _config = MutableStateFlow(currentConfig())
    /** 当前生效的完整超分配置，直接喂给播放器状态层。 */
    val config: StateFlow<SuperResolutionConfig> = _config.asStateFlow()

    private fun currentConfig(): SuperResolutionConfig = SuperResolutionConfig(
        mode = _mode.value,
        quality = _quality.value,
        darken = _darken.value,
        thin = _thin.value,
        deblur = _deblur.value,
    )

    private fun refreshConfig() {
        _config.value = currentConfig()
    }

    fun setMode(mode: Anime4kMode) {
        _mode.value = mode
        _lastMode.value = mode
        prefs.edit().putString(KEY_LAST_MODE, mode.id).apply()
        refreshConfig()
    }

    fun setQuality(quality: Anime4kQuality) {
        _quality.value = quality
        _lastQuality.value = quality
        prefs.edit().putString(KEY_LAST_QUALITY, quality.suffix).apply()
        refreshConfig()
    }

    fun setRemember(value: Boolean) {
        if (_remember.value == value) return
        _remember.value = value
        prefs.edit().putBoolean(KEY_REMEMBER, value).apply()
        if (value) {
            _mode.value = _lastMode.value
            _quality.value = _lastQuality.value
        } else {
            _mode.value = Anime4kMode.OFF
            _quality.value = Anime4kQuality.BALANCED
        }
        refreshConfig()
    }

    fun setDarken(value: Boolean) {
        _darken.value = value
        prefs.edit().putBoolean(KEY_DARKEN, value).apply()
        refreshConfig()
    }

    fun setThin(value: Boolean) {
        _thin.value = value
        prefs.edit().putBoolean(KEY_THIN, value).apply()
        refreshConfig()
    }

    fun setDeblur(value: Boolean) {
        _deblur.value = value
        prefs.edit().putBoolean(KEY_DEBLUR, value).apply()
        refreshConfig()
    }

    /** 进入播放页：未开启记忆时按设置页的全局画质增强档位重置本次会话。 */
    fun enterPlayer() {
        if (!_remember.value) {
            setFromLegacyMode(PlayerEnhancementPrefs.enhancementMode.value)
        }
    }

    /** 设置页修改旧四档画质增强时同步详细配置（不改写「上次超分设置」，不污染记忆）。 */
    fun setFromLegacyMode(mode: VideoEnhancementMode) {
        if (_remember.value) return
        when (mode) {
            VideoEnhancementMode.OFF -> {
                _mode.value = Anime4kMode.OFF
                _quality.value = Anime4kQuality.BALANCED
            }
            VideoEnhancementMode.PERFORMANCE -> {
                _mode.value = Anime4kMode.A
                _quality.value = Anime4kQuality.FAST
            }
            VideoEnhancementMode.BALANCED -> {
                _mode.value = Anime4kMode.A
                _quality.value = Anime4kQuality.BALANCED
            }
            VideoEnhancementMode.QUALITY -> {
                _mode.value = Anime4kMode.A
                _quality.value = Anime4kQuality.HIGH
            }
        }
        refreshConfig()
    }

    private fun parseMode(raw: String?): Anime4kMode =
        Anime4kMode.entries.firstOrNull { it.id == raw } ?: Anime4kMode.OFF

    private fun parseQuality(raw: String?): Anime4kQuality =
        Anime4kQuality.entries.firstOrNull { it.suffix.equals(raw, ignoreCase = true) }
            ?: Anime4kQuality.BALANCED
}
