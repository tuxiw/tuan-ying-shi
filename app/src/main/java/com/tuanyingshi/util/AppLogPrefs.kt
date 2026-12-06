package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 「APP 日志」开关。默认开启：日志写在应用私有目录，不申请任何存储权限。
 * 关闭时清空既有日志并停止写入（崩溃日志除外）。
 */
object AppLogPrefs {
    private const val KEY_ENABLED = "app_log_enabled"

    private val prefs = TuanyingApp.getInstance().preferences
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun isEnabled(): Boolean = _enabled.value

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        _enabled.value = value
        if (!value) AppLog.clear()
    }
}
