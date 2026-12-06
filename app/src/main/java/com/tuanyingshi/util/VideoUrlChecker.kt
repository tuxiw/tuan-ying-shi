package com.tuanyingshi.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 直播/点播直链可访问性软校验：用与播放一致的代理配置（动态 ProxySelector）探测视频直链。
 * - m3u8：GET 读取清单首行，须以 `#EXTM3U` 开头才算 HLS 可播
 * - 其它（mp4 等）：仅检查响应头 2xx，不下载正文
 *
 * 重要：本工具已退化为「后台诊断」——调用方（PlayerViewModel）只用它写日志，
 * 绝不用它的结论阻断播放或触发换源（首行判定等存在假阴性，且探测耗时不可控）。
 * 因此这里采用短超时、单次探测，绝不重试，避免长时间占用线程/连接。
 */
object VideoUrlChecker {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxySelector(dynamicProxySelector())
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /** 单次预检尝试。本地文件由调用方短路，这里只处理远程直链。 */
    private fun attemptPlay(url: String, headers: Map<String, String>, isM3u8: Boolean): Boolean {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
        headers.forEach { (k, v) -> requestBuilder.header(k, v) }

        return client.newCall(requestBuilder.build()).execute().use { resp ->
            if (isM3u8) {
                // HLS 清单：响应头 2xx 且首行是 #EXTM3U
                val firstLine = resp.body?.byteStream()?.bufferedReader()?.use { it.readLine()?.trim() }
                val ok = resp.isSuccessful && firstLine?.startsWith("#EXTM3U") == true
                "canPlay: code=${resp.code} firstLine=${firstLine?.take(48)} ok=$ok".log("VideoUrlChecker")
                ok
            } else {
                // 普通直链（mp4 等）：只读响应头即关闭，不下载正文
                "canPlay: code=${resp.code} isSuccessful=${resp.isSuccessful}".log("VideoUrlChecker")
                resp.isSuccessful
            }
        }
    }

    /** 软校验直链是否可访问。headers 与真实播放保持一致（如 Referer）。仅单次探测、不重试。 */
    suspend fun canPlay(url: String, headers: Map<String, String> = emptyMap()): Boolean =
        withContext(Dispatchers.IO) {
            if (url.startsWith("/")) return@withContext true // 本地文件始终可播
            val t0 = System.currentTimeMillis()
            val isM3u8 = url.contains(".m3u8", ignoreCase = true)
            "canPlay: 软校验开始 url=${url.take(160)} isM3u8=$isM3u8 headers=${headers.size}".log("VideoUrlChecker")
            val result = runCatching { attemptPlay(url, headers, isM3u8) }.getOrDefault(false)
            "canPlay: 结论=$result cost=${System.currentTimeMillis() - t0}ms".log("VideoUrlChecker")
            result
        }
}
