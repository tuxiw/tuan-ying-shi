package com.tuanyingshi.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.tuanyingshi.BuildConfig
import com.tuanyingshi.data.local.AppDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

/**
 * 「我的使用报告」数据采集 / 编码 / 二维码生成。
 *
 * 设计要点：
 * - 二维码容量有限，故**不传输全量明细**，只在本机把 DAO / Prefs 聚合成紧凑 JSON
 *   （短键名，与 web/usage-report/index.html 的数据协议严格一致），再 base64url 编码
 *   放进分享链接的 `#d=` 片段。网站端解析该片段即可还原统计，全程不上传服务器。
 * - [REPORT_URL] 是报告网站地址；实际链接形如 `https://.../index.html#d=<base64url>`。
 *
 * 隐私：链接里只含聚合统计（次数 / 时长 / 分布 / 设置偏好），不含番剧 URL、封面、账号令牌。
 */
object UsageReport {

    /** 报告网站在线地址。部署后把此处替换为实际域名即可，无需改其它代码。 */
    const val REPORT_URL = "https://fenxi-ezm.pages.dev/"

    data class Report(
        val json: JSONObject,
        val shareUrl: String,
        val keyCount: Int,
    )

    /** 采集本机数据并生成分享链接。需在 IO 线程调用（含多次数据库查询）。 */
    suspend fun build(context: Context): Report {
        val db = AppDatabase.getInstance(context.applicationContext)
        val prefs = context.preferences

        val histories = db.historyDao().getAll()
        val episodes = db.historyDao().getAllEpisodes()
        val favorites = db.favoriteDao().getAll()
        val ratings = db.ratingDao().getAll()
        val downloads = db.downloadDao().getAll()
        val marks = db.userStatusDao().getAll()

        // ---- 观影行为 ----
        val eps = episodes.size
        val anime = histories.size
        // 观看时长：各集最后播放位置之和（近似，仅统计有进度记录的集）
        val mins = episodes.sumOf { it.lastPosition } / 60_000L

        // 活跃日期（按天去重）：以每部番剧的最近观看时间为准
        val cal = Calendar.getInstance(Locale.getDefault())
        val dayKey = { ms: Long ->
            cal.timeInMillis = ms
            "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.MONTH)}-${cal.get(Calendar.DAY_OF_MONTH)}"
        }
        val activeDays = histories.map { dayKey(it.updatedAt) }.toSet()
        val days = activeDays.size
        val streak = longestStreak(activeDays)

        // 时段分布（24）：按每部番剧最近观看时间取整点
        val hours = IntArray(24)
        // 星期分布（7，下标 0=周日）：按每部番剧最近观看时间
        val week = IntArray(7)
        histories.forEach { h ->
            cal.timeInMillis = h.updatedAt
            hours[cal.get(Calendar.HOUR_OF_DAY)]++
            week[cal.get(Calendar.DAY_OF_WEEK) - 1]++ // 0=周日
        }

        // 最近 14 天观看（每天更新的番剧数）
        val recent = IntArray(14)
        val today = java.time.LocalDate.now()
        val dateOf = { ms: Long -> java.time.Instant.ofEpochMilli(ms)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
        histories.forEach { h ->
            val d = java.time.temporal.ChronoUnit.DAYS.between(dateOf(h.updatedAt), today)
            if (d in 0 until 14) recent[13 - d.toInt()]++
        }

        // ---- 内容偏好 ----
        // 每部番观看次数 = 其 episode 数
        val episodeCountByHistory = episodes.groupingBy { it.historyId }.eachCount()
        val top = histories
            .map { h -> (h.title.ifBlank { "未命名" }) to (episodeCountByHistory[h.historyId] ?: 0) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(6)
        // 数据源偏好
        val src = histories
            .map { it.sourceName.ifBlank { it.source.ifBlank { "未知来源" } } }
            .groupingBy { it }.eachCount()
            .toList().sortedByDescending { it.second }.take(6)
        // 评分分布（1★..5★，四舍五入到整数星）
        val stars = IntArray(5)
        var ratingSum = 0.0
        ratings.forEach { r ->
            val s = max(1, minOf(5, Math.round(r.rating)))
            stars[s - 1]++
            ratingSum += r.rating
        }
        val avg = if (ratings.isNotEmpty()) String.format(Locale.US, "%.1f", ratingSum / ratings.size) else "—"

        // ---- 库藏数据 ----
        // ---- 使用习惯（读取主 prefs 中已存在的键）----
        val kernel = prefs.getString("playback_kernel_type", "MEDIA3") ?: "MEDIA3"
        val speed = prefs.getFloat("playback_default_speed", 1.0f)
        val themeMode = prefs.getString("theme_mode", "system") ?: "system"
        val themeLabel = when (themeMode) {
            "dark" -> "深色"
            "light" -> "浅色"
            else -> "跟随系统"
        }
        val speedStr = String.format(Locale.US, "%.1f", speed)

        // ---- 组装紧凑 JSON（短键名，协议见网站端注释）----
        val root = JSONObject().apply {
            put("v", 1)
            put("ts", System.currentTimeMillis())
            put("app", "团影视 ${BuildConfig.VERSION_NAME}")
            put("w", JSONObject().apply {
                put("eps", eps)
                put("anime", anime)
                put("mins", mins)
                put("days", days)
                put("streak", streak)
                put("hours", JSONArray().apply { hours.forEach { put(it) } })
                put("week", JSONArray().apply { week.forEach { put(it) } })
                put("recent", JSONArray().apply { recent.forEach { put(it) } })
            })
            put("p", JSONObject().apply {
                put("top", JSONArray().apply {
                    top.forEach { put(JSONArray().apply { put(it.first); put(it.second) }) }
                })
                put("src", JSONArray().apply {
                    src.forEach { put(JSONArray().apply { put(it.first); put(it.second) }) }
                })
                put("stars", JSONArray().apply { stars.forEach { put(it) } })
                put("avg", avg)
            })
            put("l", JSONObject().apply {
                put("fav", favorites.size)
                put("mark", marks.size)
                put("dl", downloads.size)
                put("rate", ratings.size)
                put("hist", histories.size)
            })
            put("h", JSONObject().apply {
                put("kernel", kernel)
                put("speed", speedStr)
                put("autoNext", prefs.getBoolean("playback_auto_next", true))
                put("danmaku", prefs.getBoolean("playback_danmaku_default_on", false))
                put("bg", prefs.getBoolean("playback_background_play", false))
                put("incog", prefs.getBoolean("playback_incognito_mode", false))
                put("theme", themeLabel)
                put("smart", prefs.getBoolean("smart_source_enabled", true))
                put("proxy", prefs.getString("proxy_mode", "off") != "off")
            })
        }

        val payload = android.util.Base64.encodeToString(
            root.toString().toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP,
        )
        return Report(root, "$REPORT_URL#d=$payload", root.length())
    }

    /** 生成二维码位图（含二维码静区）。需在 IO 线程调用。 */
    fun qrBitmap(text: String, sizePx: Int = 1024): Bitmap {
        val hints = mapOf<EncodeHintType, Any>(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.rgb(0x0b, 0x0f, 0x1a) else Color.WHITE)
            }
        }
        return bmp
    }

    /** 最长连续活跃天数（yyyy-M-d 字符串集合）。 */
    private fun longestStreak(dayKeys: Set<String>): Int {
        if (dayKeys.isEmpty()) return 0
        val dates = dayKeys.mapNotNull {
            val p = it.split("-")
            runCatching { java.time.LocalDate.of(p[0].toInt(), p[1].toInt() + 1, p[2].toInt()) }.getOrNull()
        }.distinct().sorted()
        var best = 0
        var cur = 0
        var prev: java.time.LocalDate? = null
        for (d in dates) {
            cur = if (prev != null && java.time.temporal.ChronoUnit.DAYS.between(prev, d) == 1L) cur + 1 else 1
            best = max(best, cur)
            prev = d
        }
        return best
    }
}
