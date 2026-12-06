package com.tuanyingshi.data.remote.dandanplay

import com.tuanyingshi.domain.model.Comment
import com.tuanyingshi.util.AppLog
import com.tuanyingshi.util.AppLogCategory
import com.tuanyingshi.util.log
import com.tuanyingshi.util.source_rule.RuleExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 弹弹play「作品短评 / 吐槽」仓库。
 *
 * 数据来自 [DandanplayApi.getBangumiComments]，本身只读、无需用户登录。
 * 本层负责两件 UI 不关心的事：
 * 1. **标题 → bangumiId**：弹弹play 源可直接从 URL 解出；其它源用 `/api/v2/search/anime`
 *    反查，逻辑与弹幕反查（DandanplaySource.resolveEpisode）保持一致，结果按标题做内存缓存，
 *    避免每次进播放页 / 翻页都重复搜索。
 * 2. **统一映射**为领域模型 [Comment]（头像、评分、来源、相对时间）。
 *
 * 注意：短评是**作品级**数据，不随切集变化；因此 bangumiId 用进页时的 detailUrl /
 * episodeUrl 解析即可，不要跟着当前播放集变。
 */
object DandanplayCommentRepository {
    private const val TAG = "DandanComments"

    private val resolveMutex = Mutex()
    private val bangumiIdCache = ConcurrentHashMap<String, String>()

    /** 从「弹弹play 源」的 URL 直接取出 bangumiId；其它源返回 null，交由标题反查。 */
    fun extractBangumiId(detailUrl: String, episodeUrl: String): String? = when {
        // 集地址约定：dandanplay://{bangumiId}/{episodeId}/{encode(番名)}/{encode(集名)}
        episodeUrl.startsWith("dandanplay://") ->
            episodeUrl.removePrefix("dandanplay://").substringBefore("/").takeIf { it.isNotBlank() }
        // 详情地址：bangumi/{bangumiId}
        detailUrl.startsWith("bangumi/") ->
            detailUrl.removePrefix("bangumi/").substringBefore("/").takeIf { it.isNotBlank() }
        else -> null
    }

    /**
     * 按番剧标题反查 bangumiId。
     *
     * 与弹幕反查同口径：信任 search/anime 的相关度排序，仅当首条相似度低于 45
     * 时才用本地 matchRate 兜底重排；最终相似度低于 30 视为没找到，避免挂错作品的短评。
     * 结果只做进程内缓存（VM 重建后重新搜），不持久化，避免源站作品库更新后拿到旧 id。
     */
    suspend fun resolveBangumiId(title: String): String? = withContext(Dispatchers.IO) {
        val key = title.trim()
        if (key.isBlank()) return@withContext null
        bangumiIdCache[key]?.let { return@withContext it }
        resolveMutex.withLock {
            bangumiIdCache[key]?.let { return@withLock it }
            val animes = runCatching { DandanplayApi.searchAnime(key) }
                .onFailure { it.log(TAG, "resolveBangumiId searchAnime failed") }
                .getOrDefault(emptyList())
            if (animes.isEmpty()) {
                AppLog.i(AppLogCategory.RESOURCE, TAG, "短评反查无结果 title=$key")
                return@withLock null
            }
            val top = animes.first()
            val chosen = if (RuleExecutor.matchRate(top.animeTitle, key) >= 45) {
                top
            } else {
                animes.maxByOrNull { RuleExecutor.matchRate(it.animeTitle, key) } ?: top
            }
            if (RuleExecutor.matchRate(chosen.animeTitle, key) < 30) {
                AppLog.i(AppLogCategory.RESOURCE, TAG, "短评反查相似度不足 title=$key best=${chosen.animeTitle}")
                return@withLock null
            }
            val id = chosen.bangumiId.takeIf { it.isNotBlank() } ?: return@withLock null
            bangumiIdCache[key] = id
            AppLog.i(AppLogCategory.RESOURCE, TAG, "短评反查成功 title=$key bangumiId=$id matched=${chosen.animeTitle}")
            id
        }
    }

    /** 拉取指定作品的第 [page] 页短评（page 从 0 起）。 */
    suspend fun loadPage(bangumiId: String, page: Int): BangumiCommentPage? =
        DandanplayApi.getBangumiComments(bangumiId, page)

    /** 清掉标题缓存（切换弹弹play API 地址 / 手动重试时可用）。 */
    fun clearCache() {
        bangumiIdCache.clear()
    }
}

/** 短评 DTO → 领域评论模型。id 加前缀避免与后端评论 id 撞车。 */
fun DandanplayApi.BangumiComment.toDomainComment(): Comment {
    val name = userName.trim().ifBlank { "匿名用户" }
    return Comment(
        id = "dandan_$id",
        username = name,
        avatarLabel = name.firstOrNull()?.toString() ?: "匿",
        content = text.trim(),
        likes = 0, // 接口不返回点赞数，UI 会按 source 隐藏点赞行
        timeText = formatDandanTime(updatedTime),
        avatarUrl = imageUrl.trim().takeIf { it.isNotBlank() },
        rating = rating.coerceIn(0, 10),
        source = source.trim().ifBlank { "弹弹play" },
    )
}

/**
 * `2026-11-04T04:24:27.897` / `2025-12-16T14:40:00` → 相对时间。
 * 服务端时间无时区后缀，按系统时区解析；解析失败时退回日期前缀，绝不抛异常。
 */
private fun formatDandanTime(raw: String): String {
    if (raw.isBlank()) return ""
    val datePart = raw.take(10)
    val millis = runCatching {
        val clean = raw.substringBefore('.').replace('T', ' ').trim()
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(clean)?.time
    }.getOrNull() ?: return datePart
    val diff = System.currentTimeMillis() - millis
    return when {
        diff < 0 -> datePart
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        diff < 30L * 86_400_000 -> "${diff / 86_400_000} 天前"
        else -> datePart
    }
}
