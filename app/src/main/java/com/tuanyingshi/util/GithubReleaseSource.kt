package com.tuanyingshi.util

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * GitHub Release 更新源。
 *
 * 以 GitHub 官方 API 拉取仓库 `tuxiw/tuan-ying-shi` 的 Release 列表，按「正式版 / 预览版」
 * 过滤（GitHub 用 `prerelease` 字段区分），取该通道最新一条，并把它的 APK 资产按当前设备
 * ABI 选包后映射成 [UpdateInfo]，从而完全复用现有的更新弹窗与应用内下载流程。
 *
 * 与官方 CDN 更新源的区别：
 * - 官方 CDN（`update.json`）含 versionCode，可做「高于当前版本才提示」的比对；
 * - GitHub Release 只有 tag 版本号、无 versionCode，因此 GitHub 通道**主动拉取即展示**，
 *   不强制比对版本，由用户决定装不装（支持换通道 / 降级，如预览版回正式版）。
 */
object GithubReleaseSource {

    /** 固定仓库（与项目 update.json / README 中的地址一致）。 */
    const val REPO = "tuxiw/tuan-ying-shi"
    const val API_URL = "https://api.github.com/repos/$REPO/releases?per_page=100"
    const val RELEASES_URL = "https://github.com/$REPO/releases"

    /** 更新通道：对应 GitHub 的 prerelease 标记。 */
    enum class Channel(val prerelease: Boolean, val label: String) {
        STABLE(false, "正式版"),
        PREVIEW(true, "预览版"),
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * 独立客户端：遵循 App 代理（走 [dynamicProxySelector] + [ProxyHolder.proxyAuthenticator]），
     * 但不套 [applyProxy] 的全局 Hosts DNS 覆盖——GitHub API 域名必须走系统 DNS，
     * 避免用户自定义 Hosts 把 api.github.com 解析到错误 IP 导致拉取失败。
     */
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .proxySelector(dynamicProxySelector())
        .proxyAuthenticator { route, response ->
            ProxyHolder.proxyAuthenticator()?.authenticate(route, response)
        }
        .build()

    /**
     * 拉取指定通道的最新 Release 并转成 [UpdateInfo]。
     * 网络/解析失败抛异常（由调用方按手动/自动检查决定反馈方式）；
     * 该通道无 Release 或无可用的 APK 资产时返回 null。
     */
    suspend fun fetch(channel: Channel): UpdateInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "TuanyingApp")
            .build()
        val releases: List<GithubRelease> = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw RuntimeException("GitHub API HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            json.decodeFromString<List<GithubRelease>>(body)
        }

        // API 默认按发布时间倒序；这里再按 publishedAt 显式排序，确保取到最新一条
        val release = releases
            .asSequence()
            .filter { !it.draft && it.prerelease == channel.prerelease }
            .sortedByDescending { it.publishedAt.orEmpty() }
            .firstOrNull() ?: return@withContext null

        val apk = pickApk(release.assets)
            ?: return@withContext null // 该 Release 未附带可用 APK

        val version = release.tagName.removePrefix("v").removePrefix("V")
        val item = DownloadItem(
            url = apk.browserDownloadUrl,
            size = runCatching { "${apk.size / 1024 / 1024} MB" }.getOrNull(),
            description = apk.name,
        )
        // 只把选中的 APK 放进 github 渠道的 android 包；pickInAppUpdate 会按 ABI 选中它。
        // 同时作为 website 兜底，应用内更新不可用时打开发布页。
        val android = AndroidDownloads(universal = item)
        val channelPkg = ChannelDownloads(android = android)
        val page = release.htmlUrl.ifBlank { RELEASES_URL }
        UpdateInfo(
            version = version,
            versionCode = 0, // GitHub 无 versionCode；本通道不参与版本比较
            isForceUpdate = false,
            updateNote = release.body,
            changelog = null,
            downloads = Downloads(github = channelPkg),
            website = page,
            github = page,
        )
    }

    /** 按当前设备 ABI 选 APK：优先精确架构 → universal → 任意 apk。 */
    private fun pickApk(assets: List<GithubAsset>): GithubAsset? {
        val candidates = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) &&
                it.state.equals("uploaded", ignoreCase = true) &&
                it.browserDownloadUrl.isNotBlank()
        }
        if (candidates.isEmpty()) return null
        val abi = Build.SUPPORTED_ABIS.firstOrNull()?.lowercase() ?: ""
        val keyword = when {
            abi.contains("arm64") -> "arm64-v8a"
            abi.contains("armeabi") || abi.contains("armv7") -> "armeabi-v7a"
            abi.contains("x86_64") -> "x86_64"
            else -> null
        }
        return if (keyword != null) {
            candidates.firstOrNull { it.name.contains(keyword, ignoreCase = true) }
                ?: candidates.firstOrNull { it.name.contains("universal", ignoreCase = true) }
                ?: candidates.firstOrNull()
        } else {
            candidates.firstOrNull { it.name.contains("universal", ignoreCase = true) }
                ?: candidates.firstOrNull()
        }
    }
}

// ───────── GitHub API 数据模型（只声明用到的字段） ─────────

@Serializable
data class GithubRelease(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val body: String? = null,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
data class GithubAsset(
    val name: String = "",
    val state: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)
