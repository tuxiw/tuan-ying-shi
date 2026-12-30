package com.tuanyingshi.ui.navigation

import android.net.Uri

sealed class Screen(val route: String) {
    object Home : Screen("home")
    /** 新手引导：首次启动或设置「再看一次」时展示的多页图文引导。 */
    object Onboarding : Screen("onboarding")
    object Schedule : Screen("schedule")
    object Ranking : Screen("ranking")
    object Mine : Screen("mine")

    object Settings : Screen("settings")
    object General : Screen("general")
    /** 布局设置：首页 / 详情页列表每行列数（2-6，默认 4）。 */
    object LayoutSettings : Screen("layout_settings")
    /** 下载设置（下载位置 / 同时下载 / 下载线程数）。 */
    object DownloadSettings : Screen("download_settings")
    /** 播放设置（自动换集等）。 */
    object PlaybackSettings : Screen("playback_settings")
    /** 弹幕设置（屏蔽 / 显示 / 样式 等）。由 PlaybackSettings 进入。 */
    object DanmakuSettings : Screen("danmaku_settings")
    /** 备份与恢复：用户配置导出 / 导入（恢复）。 */
    object BackupRestore : Screen("backup_restore")
    /** 使用报告：聚合本机观影数据统计，生成二维码供扫码在网页端查看分析。 */
    object UsageReport : Screen("usage_report")
    /** 软件更新：检查更新 / 自动检查开关。 */
    object SoftwareUpdate : Screen("software_update")
    object Notification : Screen("notification")
    /** 服务区域（自动 / 中国大陆 / 海外地区 / 全球加速），当前仅保存偏好。 */
    object ServiceRegionSettings : Screen("service_region_settings")
    object ProxySettings : Screen("proxy_settings")
    /** 缓存：各类缓存占用、开关与清理。 */
    object CacheSettings : Screen("cache_settings")
    object Personalization : Screen("personalization")
    object SplashCoverSettings : Screen("splash_cover_settings")
    object Theme : Screen("theme_settings")
    /** 主题套装商店：下载并应用 B 站装扮风格主题（需先把资源下载到本地才能使用）。 */
    object ThemeStore : Screen("theme_store")
    object DataSource : Screen("data_source")
    /** 番剧信息管理：按模块配置首页 / 排行榜 / 排期表 / 详情 / 搜索等番剧信息来源。 */
    object AnimeInfo : Screen("anime_info")
    /** 弹幕源管理：展示并配置弹幕资源（弹弹play 等）。 */
    object DanmakuData : Screen("danmaku_data")
    /** 后端模式设置：开启后全部内容走自建后端 API，并禁用本地数据源 / 弹幕源切换。 */
    object BackendSettings : Screen("backend_settings")
    object SourceEditor : Screen("source_editor?ruleId={ruleId}&engine={engine}") {
        /**
         * 构造跳转路由。⚠️ 查询参数必须整体拼在**一个** `?` 之后：
         * 旧实现在 ruleId 为空时直接 `"source_editor&engine=..."`（缺 `?`），
         * 深链接无法匹配已注册路由，navigate 直接抛
         * IllegalArgumentException「Navigation destination ... cannot be found」。
         * ruleId / engine 均可空（新增规则源时二者为空），空则不出现在查询串里。
         */
        fun create(ruleId: String? = null, engine: com.tuanyingshi.util.source_rule.RuleEngineKind? = null): String {
            val params = buildList {
                if (ruleId != null) add("ruleId=${Uri.encode(ruleId)}")
                if (engine != null) add("engine=${engine.name}")
            }
            return if (params.isEmpty()) "source_editor" else "source_editor?${params.joinToString("&")}"
        }
    }
    /** 调试模式专用：CSS 数据源测试分析工具（仅 Debug 构建入口可达）。 */
    object SourceAnalysis : Screen("source_analysis?ruleId={ruleId}") {
        fun create(ruleId: String? = null) =
            if (ruleId == null) "source_analysis" else "source_analysis?ruleId=${Uri.encode(ruleId)}"
    }
    object Diagnostics : Screen("diagnostics")
    object Debug : Screen("debug")
    /** v1.0.2 应用日志：持久化记录播放器异常 / 资源加载 / App 自身异常，支持查看 / 导出 / 清空。 */
    object AppLog : Screen("app_log")
    /** 设备信息：本机设备参数、HDR / 杜比 / 音视频解码器支持情况（纯本机检测）。 */
    object DeviceInfo : Screen("device_info")
    object About : Screen("about")

    object Search : Screen("search") {
        /**
         * v1.0.2：带初始关键词的搜索路由（历史记录所用资源与当前源不一致时引导过来）。
         * 这里单独注册一条必填 keyword 的路由，而不是把基础路由改成可选参数，
         * 避免影响底部导航 / 侧栏已有的 `Screen.Search.route`("search") 匹配。
         */
        const val KEYWORD_ROUTE = "search?keyword={keyword}"
        fun create(keyword: String = ""): String =
            if (keyword.isBlank()) "search" else "search?keyword=${Uri.encode(keyword)}"
    }

    object History : Screen("history")

    /** 网络存储：管理 WebDAV/SMB/FTP 连接并浏览远端文件。 */
    object NetworkStorage : Screen("network_storage")
    /** 网络存储文件浏览：connId 指定连接，path 为远端目录（可空）。 */
    object NetworkBrowser : Screen("network_browser/{connId}?path={path}") {
        fun create(connId: String, path: String = ""): String =
            "network_browser/${Uri.encode(connId)}?path=${Uri.encode(path)}"
    }

    object Downloads : Screen("downloads")

    /** 下载番剧组详情页：展示同一番剧下每集的下载进度。 */
    object DownloadGroup : Screen("download_group/{detailUrl}") {
        fun create(detailUrl: String) = "download_group/${Uri.encode(detailUrl)}"
    }

    /** 后端模式：登录 / 注册（双 Tab）页。 */
    object Login : Screen("login")
    /** 次元城源站登录页（全页面，替代旧登录弹窗）；pendingSourceId 非空表示登录成功后自动切到该源。 */
    object CycaniLogin : Screen("cycani_login?username={username}&pendingSourceId={pendingSourceId}") {
        fun create(username: String = "", pendingSourceId: String = "") =
            "cycani_login?username=${Uri.encode(username)}&pendingSourceId=${Uri.encode(pendingSourceId)}"
    }
    /** 次元城源站注册页（邮箱验证码，全页面）。 */
    object CycaniRegister : Screen("cycani_register?email={email}") {
        fun create(email: String = "") = "cycani_register?email=${Uri.encode(email)}"
    }
    /** 后端模式：我的收藏。 */
    object Favorites : Screen("favorites")
    /** 后端模式：我的追番（在看 / 看过 / 抛弃）。 */
    object Marks : Screen("marks")
    /** 后端模式：我的评分。 */
    object MyRatings : Screen("my_ratings")
    /** 纯本地数据源：我的收藏（本机收藏表）。 */
    object LocalFavorites : Screen("local_favorites")
    /** 纯本地数据源：我的评分（本机评分表）。 */
    object LocalRatings : Screen("local_ratings")
    /** 帮助与反馈：后端模式提交 /ops/feedback，非后端模式内嵌问卷星入口页。 */
    object Feedback : Screen("feedback")
    /** 后端模式：账号管理（头像 / 昵称 / 签名 / 修改密码）。 */
    object AccountManage : Screen("account_manage")
    /** 扫码登录的扫码端：相机扫码并确认（需后端模式 + 已登录）。 */
    object QrScan : Screen("qr_scan")

    object Detail : Screen("detail/{detailUrl}?sourceId={sourceId}") {
        fun create(detailUrl: String, sourceId: String = "") =
            "detail/${Uri.encode(detailUrl)}" + if (sourceId.isNotBlank()) "?sourceId=${Uri.encode(sourceId)}" else ""
    }

    /**
     * 播放页：携带 sourceId（详情页当前生效的 CSS 规则源 / 资源源）与
     * sourceDetailUrl（该源自己的详情地址），保证播放页按**同一个源**解析详情与选集，
     * 不会静默回退聚合源。
     */
    object Player : Screen("player/{detailUrl}/{episodeUrl}?sourceId={sourceId}&sourceDetailUrl={sourceDetailUrl}") {
        fun create(
            detailUrl: String,
            episodeUrl: String,
            sourceId: String = "",
            sourceDetailUrl: String = "",
        ) = "player/${Uri.encode(detailUrl)}/${Uri.encode(episodeUrl)}" +
            "?sourceId=${Uri.encode(sourceId)}&sourceDetailUrl=${Uri.encode(sourceDetailUrl)}"
    }

    /** 本地文件播放（下载完成后离线观看）。filePath 为文件绝对路径。 */
    object LocalPlayer : Screen("local_player/{filePath}?detailUrl={detailUrl}&episodeUrl={episodeUrl}") {
        /**
         * 构造跳转路由。⚠️ 与 [SourceEditor.create] 同坑：查询参数必须整体拼在一个 `?` 之后，
         * 逐个条件拼接会在 detailUrl 为空而 episodeUrl 非空时产出 `...&episodeUrl=`（缺 `?`）导致 navigate 崩溃。
         */
        fun create(filePath: String, detailUrl: String = "", episodeUrl: String = ""): String {
            val params = buildList {
                if (detailUrl.isNotBlank()) add("detailUrl=${Uri.encode(detailUrl)}")
                if (episodeUrl.isNotBlank()) add("episodeUrl=${Uri.encode(episodeUrl)}")
            }
            return "local_player/${Uri.encode(filePath)}" +
                if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        }
    }

    /**
     * 外部打开的视频播放（系统/文件管理器「用本 App 打开」）。
     * uri 为 content:// / file:// / http(s):// 等；
     * title 为可选的展示标题（缺失时回退到文件名/路径片段）。
     * returnRoute 为可选的「退出播放后返回的目标路由」：网络存储从某个远端文件夹进入播放时
     * 带上该文件夹的 NetworkBrowser 路由，保证退出播放仍停在进入播放时所在的文件夹，
     * 不受旋屏全屏 / Activity 重建导致浏览页目录状态丢失的影响。
     */
    object ExternalPlayer : Screen("external/{uri}?title={title}&returnRoute={returnRoute}") {
        fun create(uri: String, title: String = "", returnRoute: String? = null): String {
            val params = buildList {
                add("title=${Uri.encode(title)}")
                if (!returnRoute.isNullOrBlank()) add("returnRoute=${Uri.encode(returnRoute)}")
            }
            return "external/${Uri.encode(uri)}?${params.joinToString("&")}"
        }
    }

    /**
     * 纯净播放器页：整屏只有视频画面，无任何控制栏 / 标题 / 菜单，靠手势与系统返回键操作。
     * 用于网络存储视频播放与「用本 App 打开」的外部视频播放。
     * 参数语义与 [ExternalPlayer] 一致（title 保留以便将来扩展，当前不展示）。
     */
    object BarePlayer : Screen("bare_player/{uri}?title={title}&returnRoute={returnRoute}") {
        fun create(uri: String, title: String = "", returnRoute: String? = null): String {
            val params = buildList {
                add("title=${Uri.encode(title)}")
                if (!returnRoute.isNullOrBlank()) add("returnRoute=${Uri.encode(returnRoute)}")
            }
            return "bare_player/${Uri.encode(uri)}?${params.joinToString("&")}"
        }
    }

    companion object {
        // 底部 4 项：首页 / 排期表 / 排行榜 / 我的
        // ⚠️ 必须 lazy：companion 的 <clinit> 早于嵌套对象 Home/Schedule/... 的初始化，
        // 若在此直接引用 Home.route 等，在「类首次初始化发生在访问嵌套对象前」的场景
        // （如 TuanyingshiTheme 启动期经由 ThemePackAssets.buildAssets 触达 Screen）会 NPE。
        val bottomRoutes: List<String> by lazy {
            listOf(Home.route, Schedule.route, Ranking.route, Mine.route)
        }
    }
}