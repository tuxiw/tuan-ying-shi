package com.tuanyingshi.util

/**
 * 媒体链接判定：外部资源（CSS/XPATH 规则源）解析播放地址时，
 * 站点正则可能命中网页链接（如中转页、播放页本身）而非真实视频流。
 *
 * 这里给出统一的判定口径，供 [com.tuanyingshi.util.source_rule.RuleExecutor] 的
 * 后置「继续解析」与 WebView 拦截共用，避免把网页地址当直链交给播放器。
 */
object MediaUrlUtil {

    /** 常见可直接播放的媒体扩展名（HLS /  progressive / DASH）。 */
    private val MEDIA_EXTENSIONS = arrayOf(
        ".m3u8", ".mp4", ".mkv", ".webm", ".flv", ".avi", ".mov", ".m4v", ".mpd", ".mp3", ".m4a",
    )

    /** 明确是网页/文档（非媒体）的扩展名。 */
    private val WEB_EXTENSIONS = arrayOf(
        ".html", ".htm", ".shtml", ".php", ".php3", ".asp", ".aspx", ".jsp", ".jspx", ".do", ".cgi", ".txt",
    )

    /** 去掉查询串与锚点后的小写路径。 */
    private fun pathOf(url: String): String =
        url.trim().substringBefore('?').substringBefore('#').lowercase()

    /**
     * 是否是可直接交给播放器的媒体直链（按 URL 路径的扩展名判定，保守口径）。
     *
     * 注意：部分站点视频流 URL 无扩展名（如 `/api/play?id=1`，靠 Content-Type 返回 m3u8），
     * 这类无法从 URL 判断，返回 false → 交给「继续解析」再做一层拦截处理。
     */
    fun isMediaUrl(url: String): Boolean {
        val path = pathOf(url)
        if (path.isBlank()) return false
        return MEDIA_EXTENSIONS.any { path.endsWith(it) }
    }

    /**
     * 是否是明确的网页/文档链接（非媒体）。
     *
     * 命中它表示「地址还需继续解析」；不命中不代表一定是媒体——
     * 无扩展名的中转 API 也需继续解析，由调用方对 [isMediaUrl] 也取反后一并处理。
     */
    fun isWebPageUrl(url: String): Boolean {
        val path = pathOf(url)
        if (path.isBlank()) return false
        return WEB_EXTENSIONS.any { path.endsWith(it) }
    }

    /**
     * 是否需要继续解析：命中明确网页扩展名。
     *
     * 这是播放地址后置校验的核心口径。这里刻意**不**把「非媒体扩展名 / 无扩展名」
     * 纳入：不少站点的视频流是无扩展名的 API（如 `/api/play?id=1`，靠 Content-Type
     * 返回 m3u8），站点正则能命中即说明站点配置认可它是视频，应予以信任，
     * 否则再套一层 WebView 拦截只会白白超时几十秒。
     */
    fun needsFurtherResolve(url: String): Boolean = isWebPageUrl(url)
}
