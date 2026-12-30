package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp

/**
 * 本地番剧视频扫描提示偏好：记录用户「忽略」时的文件集合指纹。
 * 文件集合未变时不再反复提示；一旦下载目录新增/变动视频，提示会重新出现。
 * 属于设备本地状态，不纳入配置备份。
 */
object LocalScanPrefs {
    private const val KEY_DISMISSED_FINGERPRINT = "local_scan_dismissed_fingerprint"
    private val prefs = TuanyingApp.getInstance().preferences

    var dismissedFingerprint: String?
        get() = prefs.getString(KEY_DISMISSED_FINGERPRINT, null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove(KEY_DISMISSED_FINGERPRINT).apply()
            else prefs.edit().putString(KEY_DISMISSED_FINGERPRINT, value).apply()
        }

    fun isDismissed(fingerprint: String): Boolean =
        fingerprint.isNotBlank() && fingerprint == dismissedFingerprint

    fun markDismissed(fingerprint: String) {
        dismissedFingerprint = fingerprint
    }

    fun clearDismissed() {
        dismissedFingerprint = null
    }
}
