package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 番剧信息来源模式：
 * - [PLAYER_RESOURCE]：默认，仅由当前选中的播放资源提供该模块的番剧数据；
 * - [DANDANPLAY_EXPAND]：播放资源为主，弹弹play 仅做扩充（不替代播放资源）；
 * - [DANDANPLAY_PRIMARY]：弹弹play 为主数据，播放资源仅在主数据源不可用时兜底。
 *
 * 每个模块允许的弹弹play 角色不同，见 [AnimeInfoSection.allowedModes]。
 * 弹弹play 只提供番剧信息与弹幕，视频播放始终由播放资源负责。
 */
enum class AnimeInfoMode(val label: String, val summary: String) {
    PLAYER_RESOURCE("播放资源提供", "仅由当前播放资源提供番剧数据（默认）"),
    DANDANPLAY_EXPAND("弹弹play扩充数据", "播放资源为主，弹弹play 仅补充缺失内容"),
    DANDANPLAY_PRIMARY("弹弹play为主数据", "弹弹play 作为该模块唯一主数据，播放资源兜底"),
}

/**
 * 可独立配置番剧信息来源的业务模块，以及每个模块允许的弹弹play 角色：
 * - 首页 / 排行榜 / 排期表：弹弹play **只能做主数据**（不与播放资源合并）；
 * - 番剧详情 / 搜索 / 分类浏览：弹弹play **只能扩充**（播放资源为主，不追加独立线路、结果不重复）。
 */
enum class AnimeInfoSection(
    val key: String,
    val label: String,
    val description: String,
    val allowedModes: List<AnimeInfoMode>,
) {
    HOME(
        "home", "首页", "热播推荐、新番速递；弹弹play 仅可作主数据",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_PRIMARY),
    ),
    RANKING(
        "ranking", "排行榜", "TV番组 / 剧场番组 / 新番热播等榜单；弹弹play 仅可作主数据",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_PRIMARY),
    ),
    SCHEDULE(
        "schedule", "排期表", "按星期展示的新番放送表；弹弹play 仅可作主数据",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_PRIMARY),
    ),
    DETAIL(
        "detail", "番剧详情", "弹弹play 仅补充播放集数的标题名称，不新增独立线路",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_EXPAND),
    ),
    SEARCH(
        "search", "搜索", "关键词搜索结果；弹弹play 仅去重扩充",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_EXPAND),
    ),
    FILTER(
        "filter", "分类浏览", "按年份 / 题材 / 地区等条件筛选；弹弹play 仅补充不重复的番剧",
        listOf(AnimeInfoMode.PLAYER_RESOURCE, AnimeInfoMode.DANDANPLAY_EXPAND),
    ),
}

/**
 * 「番剧信息管理」偏好：按模块保存番剧信息来源模式。
 *
 * 与 [SourceHolder]（播放资源）完全解耦：切换播放资源不会改变这里的配置，
 * 修改这里的配置也不影响当前播放资源，只改变番剧元数据 / 榜单 / 搜索等的来源。
 * 通过 SharedPreferences 持久化，并用 [revision] 通知关心番剧数据的页面刷新。
 */
object AnimeInfoPrefs {
    private const val KEY_PREFIX = "anime_info_mode_"
    private val prefs = TuanyingApp.getInstance().preferences

    private val _revision = MutableStateFlow(0)
    /** 任一模块配置变更后自增，供 ViewModel / 缓存识别配置变化。 */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /**
     * 将模式归一化为该模块允许的角色；兼容旧版本中「扩充 / 主数据」混用的历史配置：
     * 被禁用的弹弹play 模式映射到该模块允许的另一种弹弹play 模式，尽量保留「已启用」的意图。
     */
    private fun normalize(section: AnimeInfoSection, mode: AnimeInfoMode): AnimeInfoMode {
        if (mode in section.allowedModes) return mode
        if (mode == AnimeInfoMode.PLAYER_RESOURCE) return AnimeInfoMode.PLAYER_RESOURCE
        return AnimeInfoMode.DANDANPLAY_EXPAND.takeIf { it in section.allowedModes }
            ?: AnimeInfoMode.DANDANPLAY_PRIMARY
    }

    /** 读取某模块的信息来源模式，缺省为 [AnimeInfoMode.PLAYER_RESOURCE]。 */
    fun modeOf(section: AnimeInfoSection): AnimeInfoMode {
        val stored = prefs.getString(KEY_PREFIX + section.key, null) ?: return AnimeInfoMode.PLAYER_RESOURCE
        val parsed = runCatching { AnimeInfoMode.valueOf(stored) }.getOrDefault(AnimeInfoMode.PLAYER_RESOURCE)
        return normalize(section, parsed)
    }

    fun setMode(section: AnimeInfoSection, mode: AnimeInfoMode) {
        val target = normalize(section, mode)
        if (modeOf(section) == target) return
        prefs.edit().putString(KEY_PREFIX + section.key, target.name).apply()
        // 搜索结果缓存按 (源, 关键词, 页码) 索引，来源模式变更后必须失效
        SearchResultCache.clear()
        _revision.value += 1
    }

    /** 恢复全部模块为「播放资源提供」。 */
    fun resetAll() {
        prefs.edit().apply {
            AnimeInfoSection.entries.forEach { remove(KEY_PREFIX + it.key) }
        }.apply()
        SearchResultCache.clear()
        _revision.value += 1
    }

    fun allModes(): Map<AnimeInfoSection, AnimeInfoMode> =
        AnimeInfoSection.entries.associateWith { modeOf(it) }
}
