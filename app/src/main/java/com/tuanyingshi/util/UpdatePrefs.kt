package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 更新来源。
 * - [OFFICIAL]：官方发布通道（后端模式下走自建后端），用 versionCode 比对版本；
 * - [GITHUB_STABLE]：GitHub 仓库的正式版（prerelease=false）最新 Release；
 * - [GITHUB_PREVIEW]：GitHub 仓库的预览版（prerelease=true）最新 Release。
 *
 * GitHub 通道主动拉取即展示、不强制比对版本，由用户决定是否安装。
 */
enum class UpdateSource {
    OFFICIAL,
    GITHUB_STABLE,
    GITHUB_PREVIEW,
}

/**
 * 更新检查相关偏好。
 *
 * 字段：
 * - [autoCheckUpdate]：是否在每次启动应用时自动检查新版本。默认 true（开启）。
 * - [inAppUpdate]：是否启用「应用内更新」。开启时点击立即下载会在应用内直接下载并安装
 *   对应架构的安装包；关闭时则跳转到发布页 / GitHub 网页下载。默认 true（开启）。
 * - [source]：更新来源（官方 / GitHub 正式版 / GitHub 预览版）。默认 [UpdateSource.OFFICIAL]。
 */
object UpdatePrefs {
    private const val KEY_AUTO_CHECK = "update_auto_check"
    private const val KEY_IN_APP_UPDATE = "update_in_app_update"
    private const val KEY_SOURCE = "update_source"
    /** GitHub 各通道已提示过的 tag，切换版本前不重复弹窗。 */
    private const val KEY_GITHUB_STABLE_SEEN = "update_github_stable_seen_tag"
    private const val KEY_GITHUB_PREVIEW_SEEN = "update_github_preview_seen_tag"

    private val prefs = TuanyingApp.getInstance().preferences

    private val _autoCheckUpdate = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK, true))
    val autoCheckUpdate: StateFlow<Boolean> = _autoCheckUpdate.asStateFlow()

    private val _inAppUpdate = MutableStateFlow(prefs.getBoolean(KEY_IN_APP_UPDATE, true))
    val inAppUpdate: StateFlow<Boolean> = _inAppUpdate.asStateFlow()

    private val _source = MutableStateFlow(loadSource())
    val source: StateFlow<UpdateSource> = _source.asStateFlow()

    private fun loadSource(): UpdateSource = runCatching {
        UpdateSource.valueOf(prefs.getString(KEY_SOURCE, UpdateSource.OFFICIAL.name) ?: UpdateSource.OFFICIAL.name)
    }.getOrDefault(UpdateSource.OFFICIAL)

    /** 同步读取（供非 Compose 场景使用）。 */
    fun isAutoCheckEnabled(): Boolean = _autoCheckUpdate.value

    fun getSource(): UpdateSource = _source.value

    fun setAutoCheckUpdate(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
        _autoCheckUpdate.value = value
    }

    fun setInAppUpdate(value: Boolean) {
        prefs.edit().putBoolean(KEY_IN_APP_UPDATE, value).apply()
        _inAppUpdate.value = value
    }

    fun setSource(value: UpdateSource) {
        prefs.edit().putString(KEY_SOURCE, value.name).apply()
        _source.value = value
    }

    /** 记录某 GitHub 通道已提示过的最新 tag。 */
    fun setGithubSeenTag(channel: GithubReleaseSource.Channel, tag: String) {
        val key = when (channel) {
            GithubReleaseSource.Channel.STABLE -> KEY_GITHUB_STABLE_SEEN
            GithubReleaseSource.Channel.PREVIEW -> KEY_GITHUB_PREVIEW_SEEN
        }
        prefs.edit().putString(key, tag).apply()
    }

    /** 读取某 GitHub 通道上次提示过的 tag；未提示过返回 null。 */
    fun getGithubSeenTag(channel: GithubReleaseSource.Channel): String? {
        val key = when (channel) {
            GithubReleaseSource.Channel.STABLE -> KEY_GITHUB_STABLE_SEEN
            GithubReleaseSource.Channel.PREVIEW -> KEY_GITHUB_PREVIEW_SEEN
        }
        return prefs.getString(key, null)
    }
}
