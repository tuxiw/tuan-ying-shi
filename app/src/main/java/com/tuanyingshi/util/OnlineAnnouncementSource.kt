package com.tuanyingshi.util

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tuanyingshi.data.remote.backend.AnnouncementVO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 在线公告数据源（官方静态发布通道）。
 *
 * 数据文件为 `https://tuanyingshi.pages.dev/v1/announcement.json`（与 UpdateChecker.UPDATE_URL
 * 同域），结构为 `{ code, message, data: AnnouncementVO 数组, website, github, gitee, publishTime }`。
 * 字段与后端 `AnnouncementVO` 一致，因此直接复用其模型与公告弹窗，避免维护两套结构。
 *
 * 展示规则：
 * - `enabled != 0`（启用）；
 * - `popup != 0`（允许弹窗）；
 * - 处于 startTime 至 endTime 展示期内（缺省时间端不限制）；
 * - 按 `sort` / `id` 倒序取优先级最高的一条；
 * - `forceShow == 1` 每次启动都弹，否则同一个 `id` 只弹一次（见 [AnnouncePrefs]）。
 *
 * 启动时若存在展示期内的有效在线公告，调用方应用它替代默认欢迎公告（见 AppNavigation）。
 */
object OnlineAnnouncementSource {
    /** 在线公告清单地址（官方发布 CDN）。 */
    const val ANNOUNCEMENT_URL: String = "https://tuanyingshi.pages.dev/v1/announcement.json"

    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    private val gson = Gson()
    private val responseType = object : TypeToken<OnlineAnnouncementResponse>() {}.type

    /** 独立 OkHttpClient（不带代理），直连发布 CDN；与更新检查保持一致的超时口径。 */
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /** 进程内原始公告缓存（时间戳 → 原始列表）；展示期过滤在每次读取时基于当前时间进行。 */
    @Volatile
    private var cached: Pair<Long, List<AnnouncementVO>>? = null

    private class OnlineAnnouncementResponse(
        val code: Int = 200,
        val message: String? = null,
        val data: List<AnnouncementVO>? = null,
    )

    /** 拉取当前启用且在展示期内的公告列表，按 sort / id 倒序（供「关于」页展示）。 */
    suspend fun fetchAll(forceRefresh: Boolean = false): List<AnnouncementVO> =
        fetchRaw(forceRefresh).filter { it.enabled != 0 && it.isWithinPeriod() }.sortedByPriority()

    /**
     * 拉取当前应弹窗的在线公告（优先级最高的一条）；无有效公告时返回 null。
     * 展示期与已读过滤分开，便于「关于」页与调试页复用。
     */
    suspend fun fetchPopup(forceRefresh: Boolean = false): AnnouncementVO? =
        fetchRaw(forceRefresh)
            .filter { it.enabled != 0 && it.popup != 0 && it.isWithinPeriod() }
            .sortedByPriority()
            .firstOrNull()

    private suspend fun fetchRaw(forceRefresh: Boolean): List<AnnouncementVO> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cached?.let { (at, list) ->
                if (now - at < CACHE_TTL_MS) return@withContext list
            }
        }
        val request = Request.Builder().url(ANNOUNCEMENT_URL).build()
        val list = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw RuntimeException("HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            val resp = gson.fromJson<OnlineAnnouncementResponse>(body, responseType)
                ?: throw IllegalStateException("公告清单为空")
            if (resp.code != 200 && resp.code != 0) {
                throw RuntimeException(resp.message ?: "公告接口返回 ${resp.code}")
            }
            resp.data.orEmpty()
        }
        cached = now to list
        list
    }

    private fun List<AnnouncementVO>.sortedByPriority(): List<AnnouncementVO> =
        sortedWith(compareByDescending<AnnouncementVO> { it.sort ?: 0 }.thenByDescending { it.id ?: 0 })
}

/** 公告是否处于 `[startTime, endTime]` 展示期内；缺省或无法解析的时间端不限制。 */
fun AnnouncementVO.isWithinPeriod(now: Long = System.currentTimeMillis()): Boolean {
    val start = parseAnnouncementTime(startTime)
    val end = parseAnnouncementTime(endTime)
    if (start != null && now < start) return false
    if (end != null && now > end) return false
    return true
}

/**
 * 解析公告时间字段，兼容 `yyyy-MM-dd HH:mm:ss`、ISO `yyyy-MM-ddTHH:mm:ss[.SSS][Z|±HH:mm]`、
 * `yyyy-MM-dd HH:mm` 与 `yyyy-MM-dd`。无时区后缀按设备本地时间处理。
 */
fun parseAnnouncementTime(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    val normalized = raw.trim().replace('T', ' ')
    for (pattern in TIME_PATTERNS) {
        val format = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
        runCatching { format.parse(normalized)?.time }.getOrNull()?.let { return it }
    }
    return null
}

private val TIME_PATTERNS = listOf(
    "yyyy-MM-dd HH:mm:ss.SSSXXX",
    "yyyy-MM-dd HH:mm:ssXXX",
    "yyyy-MM-dd HH:mm:ss.SSS",
    "yyyy-MM-dd HH:mm:ss",
    "yyyy-MM-dd HH:mm",
    "yyyy-MM-dd",
)
