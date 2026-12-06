package com.tuanyingshi.domain.model

/**
 * 一个 CSS 规则源对某部番剧提供的选集数据（animeko 中对应一个 WebSource：
 * 其 channels 即为「线路」）。供详情页「数据源」与播放器「换源」选择器使用。
 */
data class SourceCandidate(
    /** 源标识（CSS 规则源 id）。 */
    val sourceId: String,
    /** 源名称（如某个 CSS 规则源名称）。 */
    val sourceName: String,
    /** 源图标 URL（CSS 规则源才有）。 */
    val iconUrl: String,
    /** 各线路（key=线路序号）对应的选集。 */
    val channels: Map<Int, List<Episode>>,
    /** 各线路名称（与 channels 排序后 key 对齐）。 */
    val channelNames: List<String>,
    /**
     * 该源下番剧本身的详情地址（规则站 URL）。
     * 详情页选源后跳播放页时带上它，播放页才能重新解析出**同一源**的选集；
     * 为空表示调用方没有该地址（如聚合源兜底候选），播放页回退使用原 detailUrl。
     */
    val detailUrl: String = "",
    /**
     * 该源实际匹配到的番剧标题（可能与主搜索名不同，如译名/别名差异）。
     * 供「选择数据源 → 详细模式」资源列表展示，空表示未知（回退显示查询标题）。
     */
    val animeTitle: String = "",
)
