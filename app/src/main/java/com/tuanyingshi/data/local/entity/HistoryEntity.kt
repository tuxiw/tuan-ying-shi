package com.tuanyingshi.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tuanyingshi.util.HISTORY_TABLE

@Entity(
    tableName = HISTORY_TABLE,
    indices = [Index("detail_url", unique = true)]
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "history_id") val historyId: Long = 0L,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "img_url") val imgUrl: String,
    @ColumnInfo(name = "detail_url") val detailUrl: String,
    @ColumnInfo(name = "source") val source: String,
    /** 使用的具体数据源名称（如「叽哔动漫」「次元城」），供浏览历史页展示来源。 */
    @ColumnInfo(name = "source_name") val sourceName: String = "",
    /**
     * v1.0.2：当时使用的资源源 id（对应 SourceHolder.currentSourceId）。
     * 历史页据此按资源分 Tab，并在与当前资源不一致时引导用户去搜索。
     * 旧记录为空串，由 HistoryViewModel 按 sourceName / detailUrl 域名回填。
     */
    @ColumnInfo(name = "source_id") val sourceId: String = "",
    @ColumnInfo(name = "last_episode_name") val lastEpisodeName: String = "",
    @ColumnInfo(name = "last_episode_url") val lastEpisodeUrl: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis()
)
