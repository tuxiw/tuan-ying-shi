package com.tuanyingshi.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.LaunchedEffect
import com.tuanyingshi.ui.player.ExternalPlayerScreen
import com.tuanyingshi.ui.player.BarePlayerScreen
import com.tuanyingshi.util.ExternalIntentBus
import com.tuanyingshi.util.NavIntentBus
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigation.navArgument
import com.tuanyingshi.ui.components.BottomNavBar
import com.tuanyingshi.ui.components.NavigationRailBar
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.detail.DetailScreen
import com.tuanyingshi.ui.home.HomeScreen
import com.tuanyingshi.ui.home.components.HomeQuickDrawerContent
import kotlinx.coroutines.launch
import com.tuanyingshi.ui.schedule.ScheduleScreen
import com.tuanyingshi.ui.mine.MineScreen
import com.tuanyingshi.ui.player.PlayerScreen
import com.tuanyingshi.ui.player.LocalPlayerScreen
import com.tuanyingshi.ui.ranking.RankingScreen
import com.tuanyingshi.ui.settings.SettingsScreen
import com.tuanyingshi.ui.settings.GeneralSettingsScreen
import com.tuanyingshi.ui.settings.LayoutSettingsScreen
import com.tuanyingshi.ui.settings.DownloadSettingsScreen
import com.tuanyingshi.ui.settings.PlaybackSettingsScreen
import com.tuanyingshi.ui.settings.DanmakuSettingsScreen
import com.tuanyingshi.ui.settings.NotificationSettingsScreen
import com.tuanyingshi.ui.settings.ServiceRegionSettingsScreen
import com.tuanyingshi.ui.settings.ProxySettingsScreen
import com.tuanyingshi.ui.settings.CacheSettingsScreen
import com.tuanyingshi.ui.settings.SoftwareUpdateScreen
import com.tuanyingshi.ui.settings.BackupRestoreScreen
import com.tuanyingshi.ui.settings.UsageReportScreen
import com.tuanyingshi.ui.personalization.PersonalizationScreen
import com.tuanyingshi.ui.personalization.SplashCoverSettingsScreen
import com.tuanyingshi.ui.settings.DataSourceScreen
import com.tuanyingshi.ui.settings.AnimeInfoSettingsScreen
import com.tuanyingshi.ui.settings.DanmakuDataScreen
import com.tuanyingshi.ui.settings.BackendSettingsScreen
import com.tuanyingshi.ui.settings.AboutScreen
import com.tuanyingshi.ui.settings.AppLogScreen
import com.tuanyingshi.ui.settings.DeviceInfoScreen
import com.tuanyingshi.ui.settings.source_editor.SourceEditorScreen
import com.tuanyingshi.ui.settings.source_editor.SourceAnalysisScreen
import com.tuanyingshi.ui.settings.ThemeSettingsScreen
import com.tuanyingshi.ui.settings.ThemeStoreScreen
import com.tuanyingshi.ui.settings.UpdateDialogHost
import com.tuanyingshi.ui.settings.diagnostics.DiagnosticsScreen
import com.tuanyingshi.ui.settings.debug.DebugScreen
import com.tuanyingshi.ui.search.SearchScreen
import com.tuanyingshi.ui.history.HistoryScreen
import com.tuanyingshi.ui.netstorage.NetworkBrowserScreen
import com.tuanyingshi.ui.netstorage.NetworkStorageScreen
import com.tuanyingshi.ui.download.DownloadScreen
import com.tuanyingshi.ui.download.DownloadGroupScreen
import com.tuanyingshi.ui.account.LoginScreen
import com.tuanyingshi.ui.cycani.CycaniLoginPage
import com.tuanyingshi.ui.cycani.CycaniRegisterPage
import com.tuanyingshi.ui.account.QrScanScreen
import com.tuanyingshi.ui.account.FavoritesScreen
import com.tuanyingshi.ui.account.LocalFavoritesScreen
import com.tuanyingshi.ui.account.LocalRatingsScreen
import com.tuanyingshi.ui.account.MarksScreen
import com.tuanyingshi.ui.account.MyRatingsScreen
import com.tuanyingshi.ui.account.FeedbackScreen
import com.tuanyingshi.ui.account.AccountManageScreen
import com.tuanyingshi.ui.components.AnnouncementDialog
import com.tuanyingshi.ui.components.BackendAnnouncementDialog
import com.tuanyingshi.data.remote.backend.AnnouncementVO
import com.tuanyingshi.data.remote.backend.BackendClient
import com.tuanyingshi.ui.onboarding.HighlightOnboardingController
import com.tuanyingshi.ui.onboarding.HighlightOnboardingOverlay
import com.tuanyingshi.ui.onboarding.HighlightTargets
import com.tuanyingshi.ui.onboarding.highlightTarget
import com.tuanyingshi.util.AnnouncePrefs
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.OnlineAnnouncementSource
import com.tuanyingshi.util.OnboardingPrefs
import com.tuanyingshi.util.NetworkMonitor
import com.tuanyingshi.util.NotifPrefs
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.tuanyingshi.util.BackendPushPrefs
import com.tuanyingshi.util.CategoryFilterState
import com.tuanyingshi.util.ContentPrefs
import com.tuanyingshi.util.PermissionPrefs
import com.tuanyingshi.util.rememberStorageAccessRequester

@Composable
fun AppNavigation() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = Screen.bottomRoutes.contains(currentRoute)

    // 二级退出确认：首页（根路由）按返回键时，连按两次才退出 App；退出前重置分类浏览筛选。
    val context = LocalContext.current
    val activity = context.findActivity()
    val exitConfirm by ContentPrefs.exitConfirm.collectAsStateWithLifecycle()
    var lastBackPressTime by remember { mutableStateOf(0L) }
    // 首启权限说明弹窗状态（声明提前至此，供下方返回键门控使用；弹出逻辑见后面的 LaunchedEffect）
    var showPermissionIntro by remember { mutableStateOf(false) }
    // 公告弹窗状态（提前声明，供返回键门控与首启顺序使用；弹窗渲染见文件末尾）
    var showAnnounce by remember { mutableStateOf(false) }
    var onlineAnnounce by remember { mutableStateOf<AnnouncementVO?>(null) }
    var backendAnnounce by remember { mutableStateOf<AnnouncementVO?>(null) }
    var announcementDecided by remember { mutableStateOf(false) }
    val announcementBlocking = showAnnounce || onlineAnnounce != null || backendAnnounce != null
    // 更新弹窗状态（提前收集，供下方返回键门控使用；弹窗渲染见文件末尾）
    val updateDialog by com.tuanyingshi.util.UpdateChecker.dialogState.collectAsStateWithLifecycle()
    val forceUpdateBlocking =
        (updateDialog as? com.tuanyingshi.util.UpdateDialogState.Available)?.info?.isForceUpdate == true

    val atRoot = currentRoute == Screen.Home.route
    // 阻断类弹窗（首启权限说明 / 公告 / 强制更新）打开期间禁用根返回逻辑：
    // 这些弹窗禁止返回键关闭（见 DialogProperties），关闭被禁用的返回事件会穿透到根
    // BackHandler，此处屏蔽避免「弹窗开着却弹退出提示或直接退出 App」
    BackHandler(enabled = atRoot && !showPermissionIntro && !forceUpdateBlocking && !announcementBlocking) {
        if (!exitConfirm) {
            CategoryFilterState.reset()
            activity?.finish()
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        if (now - lastBackPressTime <= 2000L) {
            CategoryFilterState.reset()
            activity?.finish()
        } else {
            lastBackPressTime = now
            Toast.makeText(context, "再按一次退出应用", Toast.LENGTH_SHORT).show()
        }
    }

    // 官方模式：启动时拉取在线公告（announcement.json），取展示期内优先级最高的一条。
    // 展示期内存在有效在线公告时，用它替代默认欢迎公告，并标记欢迎公告已处理，
    // 避免展示期结束后再补弹本地「免费说明」公告；网络失败时回退到本地欢迎公告。
    // 后端模式下由后端公告接管，不走在线清单。
    LaunchedEffect(Unit) {
        if (BackendPrefs.isBackendMode()) return@LaunchedEffect
        val active = runCatching { OnlineAnnouncementSource.fetchPopup() }.getOrNull()
        if (active != null) {
            AnnouncePrefs.markShown()
            if (active.forced || !AnnouncePrefs.hasRead(active.id)) {
                onlineAnnounce = active
            }
        } else if (!AnnouncePrefs.hasShown()) {
            showAnnounce = true
        }
        announcementDecided = true
    }

    // 后端模式：启动时拉取后端弹窗公告（forceShow=1 每次都弹，否则同一条只弹一次）
    // 受「后端公告推送」开关约束：关闭后不再自动弹出后端公告。
    LaunchedEffect(Unit) {
        // 与本地公告一致：先出公告再引导（未看引导时公告叠在引导页上，确认后继续引导）
        if (!BackendPrefs.isBackendMode() || !BackendPushPrefs.isAnnouncementPushEnabled()) {
            announcementDecided = true
            return@LaunchedEffect
        }
        val ann = runCatching { BackendClient.api.announcementPopup() }
            .getOrNull()
            ?.takeIf { it.ok }
            ?.data
        if (ann != null && (ann.forced || !AnnouncePrefs.hasRead(ann.id))) {
            backendAnnounce = ann
        }
        announcementDecided = true
    }

    // 首启流程最后一步（固定顺序：公告 → 新手引导 → 权限说明）：引导看完且公告已处理后再弹出
    // 「权限说明」，介绍存储 / 通知权限用途并一次性申请；避免「用到才申请」导致
    // 下载 / 本地播放 / 下载通知异常。相机权限（扫码登录）保持按需申请，不在此处请求。
    val onboardingShown by OnboardingPrefs.shown.collectAsStateWithLifecycle()
    // 首启拉起首页高亮蒙层引导；蒙层挂在最外层，与首页同时可见。
    // 用户看完/跳过后 markShown 会更新 onboardingShown，进而触发下面的权限说明流程。
    LaunchedEffect(Unit) {
        if (!OnboardingPrefs.hasShown()) {
            HighlightOnboardingController.start()
        }
    }
    val tryShowPermissionIntro = {
        if (announcementDecided && onboardingShown && !PermissionPrefs.introShown() && !announcementBlocking) {
            showPermissionIntro = true
        }
    }
    LaunchedEffect(onboardingShown, announcementDecided, announcementBlocking) {
        tryShowPermissionIntro()
    }

    // 通知权限申请器（仅 Android 13+ 会真正弹窗；结果不论授权与否都结束首启流程）
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        PermissionPrefs.markIntroShown()
        showPermissionIntro = false
    }

    // 存储权限申请器：Android 11+ 跳转「所有文件访问」设置页，Android 6~10 申请 READ_EXTERNAL_STORAGE。
    // 存储授权结果返回后，若还需通知权限则继续申请，否则结束首启流程。
    val storageRequester = rememberStorageAccessRequester { granted ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            PermissionPrefs.markIntroShown()
            showPermissionIntro = false
        }
    }

    // 接收「用本 App 打开视频」的系统意图，导航到外部播放页。
    // SharedFlow(replay = 1) 会把最近一次意图回放给后到的收集者，避免冷启动时丢失。
    LaunchedEffect(Unit) {
        ExternalIntentBus.flow.collect { req ->
            navController.navigate(Screen.BarePlayer.create(req.uri.toString(), req.title ?: "")) {
                launchSingleTop = true
            }
        }
    }

    // 接收来自系统通知的「应用内跳转」请求（如「前往查看」下载列表）。
    LaunchedEffect(Unit) {
        for (route in NavIntentBus.channel) {
            navController.navigate(route) {
                launchSingleTop = true
            }
        }
    }

    // 平板/折叠屏：只在底部 4 个主 Tab 页面显示左侧 NavigationRail；
    // 二级页面（详情/播放/设置/搜索等）与手机一致，不显示 Rail，靠返回按钮导航。
    val isRail = isTablet() && Screen.bottomRoutes.contains(currentRoute)

    // 首页头像点开的左侧「快捷设置」抽屉：包裹整页，遮罩能盖住底部导航栏 / 侧边 Rail。
    // 只由点击头像触发，不开启边缘滑动，避免与首页分类横滑、播放器手势互相抢事件。
    //
    // ⚠️ gesturesEnabled 必须「仅在抽屉打开时为 true」：Material3 的 ModalNavigationDrawer 把内置
    // Scrim 的点击关闭回调和 gesturesEnabled 绑在一起（源码里是 `if (gesturesEnabled && …) close()`），
    // 一旦写死 false，点抽屉外的空白处就完全不响应。这里打开时置 true 让遮罩可点关闭，
    // 关闭时置 false 保持「不抢滑动手势」（否则播放器的横滑手势会被抽屉吃掉）。
    val quickDrawerState = rememberDrawerState(DrawerValue.Closed)
    val appScope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
    ModalNavigationDrawer(
        drawerState = quickDrawerState,
        gesturesEnabled = quickDrawerState.isOpen,
        drawerContent = {
            HomeQuickDrawerContent(
                navController = navController,
                onClose = { appScope.launch { quickDrawerState.close() } },
            )
        },
    ) {
    Row(Modifier.fillMaxSize()) {
        if (isRail) {
            Box(Modifier.highlightTarget(HighlightTargets.BOTTOM_NAV)) {
                NavigationRailBar(navController, currentRoute)
            }
        }
        Scaffold(
            bottomBar = {
                if (!isRail && showBottomBar) {
                    Box(Modifier.fillMaxWidth().highlightTarget(HighlightTargets.BOTTOM_NAV)) {
                        BottomNavBar(navController, currentRoute)
                    }
                }
            }
        ) { innerPadding ->
        Column(Modifier.fillMaxSize()) {
            // 离线模式横幅：无网络时提示用户仅可观看已下载内容。
            // 顶部横幅与断网/恢复 Toast 均可在「设置 → 消息通知 → 离线模式」中单独关闭。
            val online by NetworkMonitor.isOnline.collectAsStateWithLifecycle()
            val offlineBanner by NotifPrefs.offlineBannerEnabled.collectAsStateWithLifecycle()

            // 使用途中网络状态发生变化时给一次提示（首帧不提示，避免与启动提示重复）
            var lastOnline by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(online) {
                val prev = lastOnline
                lastOnline = online
                if (prev == null || prev == online) return@LaunchedEffect
                if (!NotifPrefs.isOfflineToastEnabled()) return@LaunchedEffect
                Toast.makeText(
                    context,
                    if (online) {
                        "网络已恢复，已退出离线模式"
                    } else {
                        "网络已断开，已进入离线模式：仅可观看已下载内容"
                    },
                    Toast.LENGTH_LONG,
                ).show()
            }

            if (!online && offlineBanner) {
                Text(
                    text = "离线模式：无网络连接，仅可观看已下载内容",
                    color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFB23A48))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            // 新手引导改为首页之上的高亮蒙层：无论是否看过引导，都从首页进入，
            // 首启时在下面的 LaunchedEffect 里拉起蒙层（原独立引导页不再作为 startDestination）。
            val startDestination = Screen.Home.route
            // 「我的」页顶头图 / 首页·排期表·排行榜的 head_bg 头图区都要 edge-to-edge
            // 铺满屏幕顶部（不给状态栏留空间），故这四个路由不吃状态栏 top padding，
            // 改由页面自身在内容上 statusBarsPadding 避让
            // （这样头图能铺到状态栏之下，而头像/搜索框/标题等控件仍不会被状态栏压住）。
            // 其余页面保持原样，继续依赖 top padding 避让状态栏。
            val navTopPadding = if (
                currentRoute == Screen.Mine.route ||
                currentRoute == Screen.Home.route ||
                currentRoute == Screen.Schedule.route ||
                currentRoute == Screen.Ranking.route
            ) {
                0.dp
            } else {
                innerPadding.calculateTopPadding()
            }
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = androidx.compose.ui.Modifier
                    .fillMaxSize()
                    .padding(
                        start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                        end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                        top = navTopPadding,
                        bottom = innerPadding.calculateBottomPadding(),
                    ),
                // 二级页面（历史/下载/我的各入口/详情/播放等）统一从右侧滑入、返回时向右滑出
                enterTransition = { slideInHorizontally { it } },
                exitTransition = { slideOutHorizontally { -it } },
                popEnterTransition = { slideInHorizontally { -it } },
                popExitTransition = { slideOutHorizontally { it } },
            ) {
            // 底部 4 个 Tab 之间切换保持原地，不做横向滑动
            composable(
                Screen.Home.route,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { HomeScreen(navController, onAvatarClick = { appScope.launch { quickDrawerState.open() } }) }
            composable(
                Screen.Schedule.route,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { ScheduleScreen(navController) }
            composable(
                Screen.Ranking.route,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { RankingScreen(navController) }
            composable(
                Screen.Mine.route,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) { MineScreen(navController) }
            composable(Screen.Settings.route) { SettingsScreen(navController) }
            composable(Screen.General.route) { GeneralSettingsScreen(navController) }
            composable(Screen.LayoutSettings.route) { LayoutSettingsScreen(navController) }
            composable(Screen.DownloadSettings.route) { DownloadSettingsScreen(navController) }
            composable(Screen.PlaybackSettings.route) { PlaybackSettingsScreen(navController) }
            composable(Screen.DanmakuSettings.route) { DanmakuSettingsScreen(navController) }
            composable(Screen.BackupRestore.route) { BackupRestoreScreen(navController) }
            composable(Screen.SoftwareUpdate.route) { SoftwareUpdateScreen(navController) }
            composable(Screen.Notification.route) { NotificationSettingsScreen(navController) }
            composable(Screen.ServiceRegionSettings.route) { ServiceRegionSettingsScreen(navController) }
            composable(Screen.ProxySettings.route) { ProxySettingsScreen(navController) }
            composable(Screen.CacheSettings.route) { CacheSettingsScreen(navController) }
            composable(Screen.Personalization.route) { PersonalizationScreen(navController) }
            composable(Screen.Theme.route) { ThemeSettingsScreen(navController) }
            composable(Screen.ThemeStore.route) { ThemeStoreScreen(navController) }
            composable(Screen.SplashCoverSettings.route) { SplashCoverSettingsScreen(navController) }
            composable(Screen.DataSource.route) { DataSourceScreen(navController) }
            composable(Screen.AnimeInfo.route) { AnimeInfoSettingsScreen(navController) }
            composable(Screen.DanmakuData.route) { DanmakuDataScreen(navController) }
            composable(Screen.BackendSettings.route) { BackendSettingsScreen(navController) }
            composable(
                route = Screen.SourceEditor.route,
                arguments = listOf(
                    navArgument("ruleId") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                    navArgument("engine") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val ruleId = backStack.arguments?.getString("ruleId")
                val engineArg = backStack.arguments?.getString("engine")
                val engine = engineArg?.let { runCatching { com.tuanyingshi.util.source_rule.RuleEngineKind.valueOf(it) }.getOrNull() }
                SourceEditorScreen(navController, ruleId, engine)
            }
            composable(
                route = Screen.SourceAnalysis.route,
                arguments = listOf(
                    navArgument("ruleId") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val ruleId = backStack.arguments?.getString("ruleId")
                SourceAnalysisScreen(navController, ruleId)
            }
            composable(Screen.Diagnostics.route) { DiagnosticsScreen(navController) }
            composable(Screen.Debug.route) { DebugScreen(navController) }
            composable(Screen.AppLog.route) { AppLogScreen(navController) }
            composable(Screen.DeviceInfo.route) { DeviceInfoScreen(navController) }
            composable(Screen.UsageReport.route) { UsageReportScreen(navController) }
            composable(Screen.About.route) { AboutScreen(navController) }
            composable(Screen.Search.route) { SearchScreen(navController) }
            // v1.0.2：从历史记录「资源不一致」引导过来时预填关键词并立即搜索
            composable(
                route = Screen.Search.KEYWORD_ROUTE,
                arguments = listOf(
                    navArgument("keyword") { type = NavType.StringType },
                ),
            ) { backStack ->
                val keyword = android.net.Uri.decode(
                    backStack.arguments?.getString("keyword").orEmpty(),
                )
                SearchScreen(navController, initialKeyword = keyword)
            }
            composable(Screen.History.route) { HistoryScreen(navController) }

            composable(Screen.NetworkStorage.route) { NetworkStorageScreen(navController) }
            composable(
                route = Screen.NetworkBrowser.route,
                arguments = listOf(
                    navArgument("connId") { type = NavType.StringType },
                    navArgument("path") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val connId = backStack.arguments?.getString("connId").orEmpty()
                val path = backStack.arguments?.getString("path").orEmpty()
                NetworkBrowserScreen(navController, connId, path)
            }

            composable(Screen.Login.route) { LoginScreen(navController) }
            composable(
                route = Screen.CycaniLogin.route,
                arguments = listOf(
                    navArgument("username") { type = NavType.StringType; defaultValue = "" },
                    navArgument("pendingSourceId") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStack ->
                CycaniLoginPage(
                    navController = navController,
                    initialUsername = android.net.Uri.decode(backStack.arguments?.getString("username").orEmpty()),
                    pendingSourceId = android.net.Uri.decode(backStack.arguments?.getString("pendingSourceId").orEmpty()),
                )
            }
            composable(
                route = Screen.CycaniRegister.route,
                arguments = listOf(
                    navArgument("email") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStack ->
                CycaniRegisterPage(
                    navController = navController,
                    initialEmail = android.net.Uri.decode(backStack.arguments?.getString("email").orEmpty()),
                )
            }
            composable(Screen.QrScan.route) { QrScanScreen(navController) }
            composable(Screen.Favorites.route) { FavoritesScreen(navController) }
            composable(Screen.Marks.route) { MarksScreen(navController) }
            composable(Screen.MyRatings.route) { MyRatingsScreen(navController) }
            // 纯本地数据源：我的收藏 / 我的评分（不依赖后端登录）
            composable(Screen.LocalFavorites.route) { LocalFavoritesScreen(navController) }
            composable(Screen.LocalRatings.route) { LocalRatingsScreen(navController) }
            composable(Screen.Feedback.route) { FeedbackScreen(navController) }
            composable(Screen.AccountManage.route) { AccountManageScreen(navController) }

            composable(Screen.Downloads.route) { DownloadScreen(navController) }

            composable(
                route = Screen.DownloadGroup.route,
                arguments = listOf(navArgument("detailUrl") { type = NavType.StringType }),
            ) { backStack ->
                val groupDetailUrl = android.net.Uri.decode(backStack.arguments?.getString("detailUrl").orEmpty())
                DownloadGroupScreen(navController, groupDetailUrl)
            }

            composable(
                route = Screen.Detail.route,
                arguments = listOf(
                    navArgument("detailUrl") { type = NavType.StringType },
                    navArgument("sourceId") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStack ->
                val detailUrl = android.net.Uri.decode(backStack.arguments?.getString("detailUrl").orEmpty())
                DetailScreen(navController, detailUrl)
            }

            composable(
                route = Screen.Player.route,
                arguments = listOf(
                    navArgument("detailUrl") { type = NavType.StringType },
                    navArgument("episodeUrl") { type = NavType.StringType },
                    navArgument("sourceId") { type = NavType.StringType; defaultValue = "" },
                    navArgument("sourceDetailUrl") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStack ->
                val detailUrl = android.net.Uri.decode(backStack.arguments?.getString("detailUrl").orEmpty())
                val episodeUrl = android.net.Uri.decode(backStack.arguments?.getString("episodeUrl").orEmpty())
                com.tuanyingshi.ui.theme.PlayerTheme {
                    PlayerScreen(navController, detailUrl, episodeUrl)
                }
            }

            composable(
                route = Screen.LocalPlayer.route,
                arguments = listOf(
                    navArgument("filePath") { type = NavType.StringType },
                    navArgument("detailUrl") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                    navArgument("episodeUrl") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val filePath = android.net.Uri.decode(backStack.arguments?.getString("filePath").orEmpty())
                val groupDetailUrl = android.net.Uri.decode(backStack.arguments?.getString("detailUrl").orEmpty()).ifBlank { "" }
                val groupEpisodeUrl = android.net.Uri.decode(backStack.arguments?.getString("episodeUrl").orEmpty()).ifBlank { "" }
                LocalPlayerScreen(navController, filePath, groupDetailUrl, groupEpisodeUrl)
            }

            composable(
                route = Screen.ExternalPlayer.route,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                    navArgument("returnRoute") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val uri = android.net.Uri.decode(backStack.arguments?.getString("uri").orEmpty())
                val title = backStack.arguments?.getString("title").orEmpty().ifBlank { null }
                val returnRoute = backStack.arguments?.getString("returnRoute").orEmpty()
                com.tuanyingshi.ui.theme.PlayerTheme {
                    ExternalPlayerScreen(navController, uri, title, returnRoute)
                }
            }

            composable(
                route = Screen.BarePlayer.route,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                    navArgument("returnRoute") {
                        type = NavType.StringType
                        defaultValue = ""
                        nullable = true
                    },
                ),
            ) { backStack ->
                val uri = android.net.Uri.decode(backStack.arguments?.getString("uri").orEmpty())
                val title = android.net.Uri.decode(backStack.arguments?.getString("title").orEmpty())
                val returnRoute = backStack.arguments?.getString("returnRoute").orEmpty()
                com.tuanyingshi.ui.theme.PlayerTheme {
                    BarePlayerScreen(navController, uri, title, returnRoute)
                }
            }
        }
        }
    }
    }
    }
    // 新手引导高亮蒙层：覆盖整页（含底部导航栏），目标由首页顶栏/底栏及引导页上报位置
    HighlightOnboardingOverlay(navController)
    }

    if (showAnnounce) {
        AnnouncementDialog(
            onDismiss = {
                AnnouncePrefs.markShown()
                showAnnounce = false
                // 本地公告关闭后，若首启权限说明尚未展示，则紧接着弹出（避免两个弹窗叠在一起）
                tryShowPermissionIntro()
            },
        )
    }

    // 在线公告弹窗（官方 CDN announcement.json；forceShow 的不写已读，保证每次启动都提醒）
    onlineAnnounce?.let { ann ->
        BackendAnnouncementDialog(
            announcement = ann,
            onDismiss = {
                if (!ann.forced) AnnouncePrefs.markRead(ann.id)
                onlineAnnounce = null
                tryShowPermissionIntro()
            },
        )
    }

    // 后端公告弹窗（forceShow 的不写已读，保证每次启动都提醒）
    backendAnnounce?.let { ann ->
        BackendAnnouncementDialog(
            announcement = ann,
            onDismiss = {
                if (!ann.forced) AnnouncePrefs.markRead(ann.id)
                backendAnnounce = null
                tryShowPermissionIntro()
            },
        )
    }

    // 更新检查对话框（全局挂载）：发现新版本 / 手动检查结果都会在此弹窗反馈
    UpdateDialogHost(
        state = updateDialog,
        onDismiss = { com.tuanyingshi.util.UpdateChecker.dismiss() },
    )

    // 首启权限说明弹窗：介绍存储 / 通知权限用途，点击「授权」依次申请
    if (showPermissionIntro) {
        AlertDialog(
            onDismissRequest = {
                // 不会被执行：下方 properties 已禁止点空白处 / 返回键关闭。
                // 首启三步的最后一步必须由用户主动选择「授权」或「暂不」，避免误触跳过
            },
            properties = DialogProperties(
                dismissOnClickOutside = false,
                dismissOnBackPress = false,
            ),
            title = { Text("权限说明") },
            text = {
                Text(
                    "为了给你更完整的功能体验，本应用需要以下权限：\n\n" +
                        "• 存储权限：用于把番剧下载到你指定的文件夹，以及播放手机本地已下载的视频。\n" +
                        "• 通知权限：用于在下载番剧时，在状态栏显示下载进度与完成提醒。\n\n" +
                        "相机权限（扫码登录）将在你实际用到时再申请。",
                )
            },
            confirmButton = {
                Button(onClick = { storageRequester.request() }) { Text("授权") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        PermissionPrefs.markIntroShown()
                        showPermissionIntro = false
                    },
                ) { Text("暂不") }
            },
        )
    }
}

/** 从 Compose 的 Context 向上回溯拿到宿主 Activity（兼容 ContextWrapper 包装）。 */
private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
