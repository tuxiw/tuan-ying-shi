package com.tuanyingshi.domain.model

/**
 * 播放器完整上下文（对标 LaQoo Video）。
 */
data class Video(
    val title: String,
    val url: String,
    val episodeName: String,
    val episodeUrl: String,
    val lastPlayPosition: Long = 0L,
    val currentEpisodeIndex: Int,
    val episodes: List<Episode>,
    val headers: Map<String, String> = emptyMap(),
    /** 提供本集播放流的来源标识（CSS 规则源 id / 内置源 id），空表示未知。 */
    val sourceId: String = "",
    /** 提供本集播放流的来源名（如某个 CSS 规则源名称 / "次元城"），用于播放器"来源"展示。 */
    val sourceName: String = "",
    /** 来源图标 URL（CSS 规则源才有），空表示使用默认占位图标。 */
    val iconUrl: String = "",
    /** true = 当前播放的是已下载的本地文件（url 为本地绝对路径），用于 UI 高亮与选集区分。 */
    val isLocal: Boolean = false,
    /**
     * 装载序号：每次提交新的播放上下文（选集 / 换源 / 重试 / 本地集）递增。
     *
     * 播放器装载 effect 不能只以 url 为 key：切集或失败重试时解析出的直链可能完全相同，
     * 此时 url 不变、effect 不重跑，播放器停在上一状态不再 prepare（「选集后卡死」）。
     * 序号必须随 [url]/[headers]/[lastPlayPosition] 一起放在本对象里提交——若做成独立
     * StateFlow，Compose 可能在不同帧观察到「新序号 + 旧 Video」，用上一集 url 去 prepare，
     * 表现为「转圈后播放错误」。同源提交才能保证装载参数一致。
     */
    val playbackKey: Long = 0L,
)
