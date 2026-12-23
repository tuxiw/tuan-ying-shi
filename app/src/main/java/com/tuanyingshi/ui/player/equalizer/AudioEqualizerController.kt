package com.tuanyingshi.ui.player.equalizer

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 音频均衡器控制器：把 [EqualizerPrefs] 绑定到 ExoPlayer 的 audioSessionId。
 *
 * - 用 Android 原生 `android.media.audiofx` 音效，系统混音器级生效，无需改 Media3 音频管线；
 * - 部分设备 / 音频会话不支持这些效果，所有调用均做兜底，失败只记日志并标记 [available]=false；
 * - 频点直接读取设备实际支持的值（常见 60/230/910/3.6k/14k Hz），滑块范围按设备 millibel 范围收敛。
 */
@Suppress("DEPRECATION") // Virtualizer 自 API 31 起废弃，但仍是 API 24+ 上唯一原生的虚拟环绕实现
object AudioEqualizerController {
    private const val TAG = "AudioEqualizer"
    private const val EFFECT_PRIORITY = 0

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var attachedSession = -1

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val _bandFrequenciesHz = MutableStateFlow<List<Int>>(listOf(60, 230, 910, 3600, 14000))
    val bandFrequenciesHz: StateFlow<List<Int>> = _bandFrequenciesHz.asStateFlow()

    private val _minDb = MutableStateFlow(-15f)
    val minDb: StateFlow<Float> = _minDb.asStateFlow()

    private val _maxDb = MutableStateFlow(15f)
    val maxDb: StateFlow<Float> = _maxDb.asStateFlow()

    /** 绑定音频会话；重复调用相同 session 不会重建效果。 */
    fun attach(sessionId: Int): Boolean {
        if (sessionId < 0) return false
        if (attachedSession == sessionId && _available.value) return true
        release()
        attachedSession = sessionId
        return runCatching {
            val eq = Equalizer(EFFECT_PRIORITY, sessionId)
            val range = eq.bandLevelRange // millibels, e.g. [-1500, 1500]
            _minDb.value = (range[0] / 100f).coerceAtMost(-15f)
            _maxDb.value = (range[1] / 100f).coerceAtLeast(15f)
            _bandFrequenciesHz.value = (0 until eq.numberOfBands.toInt()).map { eq.getCenterFreq(it.toShort()) / 1000 }
            equalizer = eq
            bassBoost = runCatching { BassBoost(EFFECT_PRIORITY, sessionId) }.getOrNull()
            virtualizer = runCatching { Virtualizer(EFFECT_PRIORITY, sessionId) }.getOrNull()
            _available.value = true
            applyAll()
            true
        }.getOrElse {
            Log.w(TAG, "attach audio session $sessionId failed: ${it.message}")
            release()
            false
        }
    }

    fun applyAll() {
        val s = EqualizerPrefs.settings.value
        setEnabled(s.enabled)
        s.bands.forEachIndexed { index, db -> setBand(index, db) }
        setBass(s.bassBoost)
        setVirtual(s.virtualizer)
    }

    fun setEnabled(enabled: Boolean) {
        runCatching {
            equalizer?.enabled = enabled
            bassBoost?.enabled = enabled
            virtualizer?.enabled = enabled
        }.onFailure { Log.w(TAG, "setEnabled failed", it) }
    }

    fun setBand(index: Int, db: Float) {
        val eq = equalizer ?: return
        val count = runCatching { eq.numberOfBands.toInt() }.getOrDefault(0)
        if (index !in 0 until count) return
        val minMb = runCatching { eq.bandLevelRange[0].toInt() }.getOrDefault(-1500)
        val maxMb = runCatching { eq.bandLevelRange[1].toInt() }.getOrDefault(1500)
        val level = (db * 100f).toInt().coerceIn(minMb, maxMb).toShort()
        runCatching { eq.setBandLevel(index.toShort(), level) }
            .onFailure { Log.w(TAG, "setBand $index failed", it) }
    }

    fun setBass(value: Int) {
        val bb = bassBoost ?: return
        // Android BassBoost 强度范围固定为 0..1000
        val strength = (value.coerceIn(0, 100) * 10).toShort()
        runCatching { bb.setStrength(strength) }
            .onFailure { Log.w(TAG, "setBass failed", it) }
    }

    fun setVirtual(value: Int) {
        val v = virtualizer ?: return
        // Android Virtualizer 强度范围固定为 0..1000
        val strength = (value.coerceIn(0, 100) * 10).toShort()
        runCatching { v.setStrength(strength) }
            .onFailure { Log.w(TAG, "setVirtual failed", it) }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        attachedSession = -1
        _available.value = false
    }
}
