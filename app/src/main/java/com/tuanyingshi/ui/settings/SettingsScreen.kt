package com.tuanyingshi.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.CleanHands
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.tuanyingshi.data.remote.backend.BackendAccount
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.components.maxContentWidth
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.ui.onboarding.HighlightOnboardingController
import com.tuanyingshi.ui.onboarding.HighlightTargets
import com.tuanyingshi.ui.onboarding.highlightTarget
import com.tuanyingshi.ui.personalization.PersonalizationSettingsContent
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.DebugPrefs
import com.tuanyingshi.util.ProxyHolder
import com.tuanyingshi.util.ServiceRegionPrefs
import com.tuanyingshi.util.SettingsNavPrefs
import com.tuanyingshi.util.UpdateChecker

/**
 * 设置页 —— 手机端为列表式布局，平板端为左侧分类菜单 + 右侧内容的左右布局。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController,
) {
    if (isTablet()) {
        SettingsTwoPaneScreen(navController)
    } else {
        SettingsListScreen(navController)
    }
}

/** 手机端列表项：图标 + 标题 + 关键词（供搜索过滤）+ 点击行为。 */
private data class SettingEntry(
    val key: String,
    val title: String,
    val icon: ImageVector,
    val keywords: String = "",
    val trailing: (@Composable () -> Unit)? = null,
    val onClick: () -> Unit,
)

/** 手机端分组。 */
private data class SettingGroup(val title: String, val entries: List<SettingEntry>)

/** 平板左菜单项：id 用于右侧内容选中态。 */
private data class SettingsMenuEntry(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val keywords: String = "",
    val onClick: () -> Unit,
)

private data class SettingsMenuGroup(val title: String, val entries: List<SettingsMenuEntry>)

/** 中英文关键词都做包含匹配，搜索框输入「hdr」「杜比」「解码」也能命中设备信息。 */
private fun matchesQuery(query: String, title: String, keywords: String): Boolean {
    if (query.isBlank()) return true
    val q = query.trim().lowercase()
    return title.lowercase().contains(q) || keywords.lowercase().contains(q)
}

/** 从设置页再次启动高亮蒙层引导：蒙层会自动按步骤导航到各页面，无需手动先跳转。 */
private fun replayOnboarding() {
    HighlightOnboardingController.start()
}

/**
 * 可滚动列表内的引导目标辅助：当 [key] 是当前引导步骤的目标时，先把该条目滚入可视区，
 * 再由 [highlightTarget] 上报更新后的窗口坐标，保证高亮挖孔能对准真实按钮而非列表外坐标。
 * [viewportModifier] 挂在滚动容器上，[itemModifier] 挂在目标条目上。
 */
private class OnboardingScrollTarget(
    val viewportModifier: Modifier,
    val itemModifier: Modifier,
)

@Composable
private fun rememberOnboardingScrollTarget(
    key: String,
    scrollState: ScrollState,
): OnboardingScrollTarget {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var viewportTop by remember { mutableStateOf<Float?>(null) }
    var scrolled by remember { mutableStateOf(false) }
    val active by HighlightOnboardingController.active.collectAsStateWithLifecycle()
    LaunchedEffect(active) {
        if (!active) scrolled = false
    }
    val viewportModifier = Modifier.onGloballyPositioned { viewportTop = it.positionInWindow().y }
    val itemModifier = Modifier
        .highlightTarget(key)
        .onGloballyPositioned { coords ->
            if (!HighlightOnboardingController.isTargeting(key) || scrolled) return@onGloballyPositioned
            val top = viewportTop ?: return@onGloballyPositioned
            val margin = with(density) { 96.dp.toPx() }
            val delta = coords.positionInWindow().y - top - margin
            scrolled = true
            if (delta > 0f) {
                scope.launch {
                    scrollState.animateScrollTo((scrollState.value + delta).roundToInt().coerceAtLeast(0))
                }
            }
        }
    return OnboardingScrollTarget(viewportModifier, itemModifier)
}

/**
 * 手机端：列表式设置页。顶部搜索框实时过滤所有设置项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsListScreen(navController: NavController) {
    val debugModeEnabledFlow by DebugPrefs.debugModeEnabled.collectAsStateWithLifecycle()
    // 兜底：本页从关于页返回重新进入组合时，直接重读持久化值，
    // 避免任何 Flow 时序问题导致「已解锁但调试模式入口不出现」
    val debugModeEnabled = debugModeEnabledFlow || remember { DebugPrefs.isDebugModeEnabled() }
    val backendMode by BackendPrefs.enabled.collectAsStateWithLifecycle()
    val user by BackendAccount.userState.collectAsStateWithLifecycle()
    val loggedIn = user != null
    var proxySummary by remember { mutableStateOf(ProxyHolder.summary()) }
    // 新手引导入口易误触：用确认弹窗二次确认，避免一次轻点就全屏弹出引导页
    var showOnboardingConfirm by remember { mutableStateOf(false) }
    // 设置项搜索关键词
    var query by remember { mutableStateOf("") }

    val groups = listOf(
        SettingGroup("应用", buildList {
            // 账号管理依赖后端账号接口，仅后端模式且已登录时才提供
            if (backendMode && loggedIn) {
                add(
                    SettingEntry(
                        key = "account",
                        title = "账号管理",
                        icon = Icons.Filled.Person,
                        keywords = "账号 登录 用户 后端 account",
                        onClick = { navController.navigate(Screen.AccountManage.route) },
                    ),
                )
            }
            add(
                SettingEntry(
                    key = "general",
                    title = "通用",
                    icon = Icons.Filled.CleanHands,
                    keywords = "通用 布局 下载 播放 退出 general",
                    onClick = { navController.navigate(Screen.General.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "notification",
                    title = "消息通知",
                    icon = Icons.Filled.LightMode,
                    keywords = "消息 通知 推送 离线 notification",
                    onClick = { navController.navigate(Screen.Notification.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "personalization",
                    title = "个性功能",
                    icon = Icons.Filled.Tune,
                    keywords = "个性 个性化 主题 外观 屏保 personalization",
                    onClick = { navController.navigate(Screen.Personalization.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "onboarding",
                    title = "新手引导",
                    icon = Icons.Filled.Star,
                    keywords = "新手 引导 蒙层 高亮 教程 onboarding",
                    onClick = { showOnboardingConfirm = true },
                ),
            )
        }),
        SettingGroup("网络与数据", listOf(
            SettingEntry(
                key = "service_region",
                title = "服务区域",
                icon = Icons.Filled.Public,
                keywords = "服务区域 地区 线路 加速 region",
                trailing = {
                    Text(
                        text = ServiceRegionPrefs.region.label,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                onClick = { navController.navigate(Screen.ServiceRegionSettings.route) },
            ),
            SettingEntry(
                key = "proxy",
                title = "代理",
                icon = Icons.Filled.VpnKey,
                keywords = "代理 网络 proxy",
                trailing = {
                    Text(
                        text = proxySummary,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                onClick = { navController.navigate(Screen.ProxySettings.route) },
            ),
            SettingEntry(
                key = "cache",
                title = "缓存",
                icon = Icons.Filled.CleanHands,
                keywords = "缓存 清理 存储 cache",
                onClick = { navController.navigate(Screen.CacheSettings.route) },
            ),
            SettingEntry(
                key = "backup",
                title = "备份与恢复",
                icon = Icons.Filled.Download,
                keywords = "备份 恢复 配置 webdav backup",
                onClick = { navController.navigate(Screen.BackupRestore.route) },
            ),
        )),
        // 后端模式入口始终可见（便于随时开启 / 关闭）；开启后端模式后，
        // 本地播放资源 / 番剧信息 / 弹幕源切换被禁用，入口隐藏（见 SourceHolder / BackendPrefs）。
        SettingGroup("数据", buildList {
            add(
                SettingEntry(
                    key = "backend",
                    title = "后端模式",
                    icon = Icons.Filled.Cloud,
                    keywords = "后端 服务器 模式 backend",
                    trailing = {
                        Text(
                            text = if (backendMode) "已开启" else "未开启",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    onClick = { navController.navigate(Screen.BackendSettings.route) },
                ),
            )
            if (!backendMode) {
                add(
                    SettingEntry(
                        key = "data",
                        title = "播放资源管理",
                        icon = Icons.Filled.Info,
                        keywords = "播放资源 数据源 源 规则 解析 source",
                        onClick = { navController.navigate(Screen.DataSource.route) },
                    ),
                )
                add(
                    SettingEntry(
                        key = "anime_info",
                        title = "番剧信息管理",
                        icon = Icons.Filled.Movie,
                        keywords = "番剧 信息 首页 排行榜 排期表 详情 搜索 弹弹play anime info",
                        onClick = { navController.navigate(Screen.AnimeInfo.route) },
                    ),
                )
                add(
                    SettingEntry(
                        key = "danmaku",
                        title = "弹幕源管理",
                        icon = Icons.Filled.Subtitles,
                        keywords = "弹幕 源 弹幕源 danmaku",
                        onClick = { navController.navigate(Screen.DanmakuData.route) },
                    ),
                )
            }
        }),
        SettingGroup("其他", buildList {
            add(
                SettingEntry(
                    key = "about",
                    title = "关于 团影视",
                    icon = Icons.Filled.Info,
                    keywords = "关于 版本 更新日志 about",
                    onClick = { navController.navigate(Screen.About.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "software_update",
                    title = "软件更新",
                    icon = Icons.Filled.SystemUpdate,
                    keywords = "软件更新 版本 升级 update",
                    trailing = {
                        Text(
                            text = "v${UpdateChecker.currentVersionName}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    onClick = { navController.navigate(Screen.SoftwareUpdate.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "device_info",
                    title = "设备信息",
                    icon = Icons.Filled.Devices,
                    keywords = "设备信息 硬件 解码 解码器 HDR 杜比 视频 音频 codec device",
                    onClick = { navController.navigate(Screen.DeviceInfo.route) },
                ),
            )
            add(
                SettingEntry(
                    key = "app_log",
                    title = "应用日志",
                    icon = Icons.Filled.Article,
                    keywords = "应用日志 日志 导出 清空 log",
                    trailing = {
                        Text(
                            text = "查看 · 导出 · 清空",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    onClick = { navController.navigate(Screen.AppLog.route) },
                ),
            )
            if (debugModeEnabled) {
                add(
                    SettingEntry(
                        key = "debug",
                        title = "调试模式",
                        icon = Icons.Filled.Tune,
                        keywords = "调试 模式 debug",
                        onClick = { navController.navigate(Screen.Debug.route) },
                    ),
                )
            }
        }),
    )

    val visibleGroups = groups
        .map { group -> group.copy(entries = group.entries.filter { matchesQuery(query, it.title, it.keywords) }) }
        .filter { it.entries.isNotEmpty() }

    val listScrollState = rememberScrollState()
    val dataSourceTarget = rememberOnboardingScrollTarget(HighlightTargets.DATA_SOURCE_ENTRY, listScrollState)

    Scaffold(
        // 外层 AppNavigation 的 Scaffold 已按 innerPadding 预留了状态栏/导航栏高度，
        // 这里不能再重复扣除 systemBars（WindowInsets 是屏幕全局值，不会因父布局偏移变小），
        // 否则会出现双重预留，标题被推到状态栏下方很远、顶部产生错位空白带。
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                // 同理：不再重复吃一次 statusBars，避免与外层叠加
                windowInsets = WindowInsets(0),
                title = { Text("设置", color = MaterialTheme.colorScheme.onBackground) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 设置项一多（应用/数据/其他三组 + 调试模式等条件入口）会超出手机屏幕，
                // 必须可滚动，否则底部项（如「其他」里的调试模式入口）被截断且无法触达
                .verticalScroll(listScrollState)
                .then(dataSourceTarget.viewportModifier)
                .widthIn(max = maxContentWidth)
                .padding(innerPadding),
        ) {
            SettingsSearchBar(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            if (visibleGroups.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "没有找到相关设置",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            visibleGroups.forEach { group ->
                SettingsSection(title = group.title) {
                    group.entries.forEachIndexed { index, entry ->
                        if (index > 0) SectionDivider()
                        SettingListItem(
                            icon = entry.icon,
                            title = entry.title,
                            trailing = entry.trailing,
                            modifier = if (entry.key == "data") dataSourceTarget.itemModifier else Modifier,
                            onClick = entry.onClick,
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }

        // 新手引导二次确认弹窗（防止误触）
        if (showOnboardingConfirm) {
            AlertDialog(
                onDismissRequest = { showOnboardingConfirm = false },
                title = { Text("查看新手引导") },
                text = { Text("是否重新查看新手引导？引导会以高亮蒙层带你认识首页、「我的」页的下载与设置入口，以及设置页的数据源入口，点「跳过」即可结束。") },
                confirmButton = {
                    Button(onClick = {
                        showOnboardingConfirm = false
                        replayOnboarding()
                    }) { Text("查看") }
                },
                dismissButton = {
                    TextButton(onClick = { showOnboardingConfirm = false }) { Text("取消") }
                },
            )
        }
    }
}

/**
 * 平板双栏布局进入/返回时的初始选中分区：
 * - 「返回后重置为默认选项」开启 → 恒为「通用」；
 * - 关闭 → 恢复 [SettingsNavPrefs] 记录的上次分区，但该分区当前不可见时
 *   （后端模式隐藏播放资源/番剧信息/弹幕源、未解锁调试模式、未登录账号管理）回退「通用」。
 */
private fun initialSettingsSection(
    resetToDefaultOnReturn: Boolean,
    backendMode: Boolean,
    debugModeEnabled: Boolean,
    loggedIn: Boolean,
): String {
    if (resetToDefaultOnReturn) return "general"
    val available = buildSet {
        add("general")
        add("notification")
        add("personalization")
        add("service_region")
        add("proxy")
        add("cache")
        add("backup")
        add("backend")
        add("device_info")
        add("about")
        add("software_update")
        add("app_log")
        if (!backendMode) {
            add("data")
            add("anime_info")
            add("danmaku")
        }
        if (debugModeEnabled) add("debug")
        if (backendMode && loggedIn) add("account")
    }
    val last = SettingsNavPrefs.currentSection()
    return if (last in available) last else "general"
}

/**
 * 平板端：左侧设置分类菜单 + 右侧内容面板。左菜单同样支持关键词搜索过滤。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTwoPaneScreen(navController: NavController) {
    val debugModeEnabledFlow by DebugPrefs.debugModeEnabled.collectAsStateWithLifecycle()
    // 兜底：同手机端，重进组合时直接重读持久化值
    val debugModeEnabled = debugModeEnabledFlow || remember { DebugPrefs.isDebugModeEnabled() }
    val backendMode by BackendPrefs.enabled.collectAsStateWithLifecycle()
    val user by BackendAccount.userState.collectAsStateWithLifecycle()
    val loggedIn = user != null
    // 「返回后重置为默认选项」开关（通用设置里可改）：开启 = 从二级页返回时回到「通用」；
    // 关闭（默认）= 保持返回前选中的设置分区
    val resetToDefaultOnReturn by SettingsNavPrefs.resetToDefaultOnReturn.collectAsStateWithLifecycle()
    // 新手引导入口易误触：用确认弹窗二次确认
    var showOnboardingConfirm by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // 从二级页面返回后本页会重新组合（remember 状态随之丢失）：
    // selectedId 初始值按偏好决定——开关开启 → 「通用」；关闭 → 恢复上次选中的分区
    // （该分区当前不可见时回退「通用」，如后端模式下恢复「播放资源管理」）。
    var selectedId by remember {
        mutableStateOf(
            initialSettingsSection(
                resetToDefaultOnReturn = resetToDefaultOnReturn,
                backendMode = backendMode,
                debugModeEnabled = debugModeEnabled,
                loggedIn = loggedIn,
            )
        )
    }
    val settingsVm: SettingsViewModel = hiltViewModel()

    // 切换左菜单分区并持久化，供「保持位置」策略在返回时恢复
    fun selectSection(id: String) {
        selectedId = id
        SettingsNavPrefs.setLastSection(id)
    }

    val menuGroups = listOf(
        SettingsMenuGroup("应用", buildList {
            if (backendMode && loggedIn) {
                add(
                    SettingsMenuEntry(
                        id = "account",
                        title = "账号管理",
                        icon = Icons.Filled.Person,
                        keywords = "账号 登录 用户",
                        onClick = { navController.navigate(Screen.AccountManage.route) },
                    ),
                )
            }
            add(SettingsMenuEntry("general", "通用", Icons.Filled.CleanHands, "通用 布局 下载 播放") {
                selectSection("general")
            })
            add(SettingsMenuEntry("notification", "消息通知", Icons.Filled.LightMode, "消息 通知 推送") {
                selectSection("notification")
            })
            add(SettingsMenuEntry("personalization", "个性功能", Icons.Filled.Tune, "个性 主题 外观") {
                selectSection("personalization")
            })
            add(SettingsMenuEntry("onboarding", "新手引导", Icons.Filled.Star, "新手 引导 蒙层 高亮") {
                showOnboardingConfirm = true
            })
        }),
        SettingsMenuGroup("网络与数据", listOf(
            SettingsMenuEntry("service_region", "服务区域", Icons.Filled.Public, "地区 线路") {
                selectSection("service_region")
            },
            SettingsMenuEntry("proxy", "代理", Icons.Filled.VpnKey, "网络 代理") {
                selectSection("proxy")
            },
            SettingsMenuEntry("cache", "缓存", Icons.Filled.CleanHands, "清理 存储") {
                selectSection("cache")
            },
            SettingsMenuEntry("backup", "备份与恢复", Icons.Filled.Download, "备份 恢复 配置") {
                selectSection("backup")
            },
        )),
        // 后端模式入口始终可见；后端模式下禁用播放资源 / 番剧信息 / 弹幕源切换，入口隐藏（见 SourceHolder / BackendPrefs）。
        SettingsMenuGroup("数据", buildList {
            add(SettingsMenuEntry("backend", "后端模式", Icons.Filled.Cloud, "服务器 模式") {
                selectSection("backend")
            })
            if (!backendMode) {
                add(SettingsMenuEntry("data", "播放资源管理", Icons.Filled.Info, "播放资源 源 规则 解析") {
                    selectSection("data")
                })
                add(SettingsMenuEntry("anime_info", "番剧信息管理", Icons.Filled.Movie, "番剧 信息 首页 排行 排期 详情 搜索 弹弹play") {
                    selectSection("anime_info")
                })
                add(SettingsMenuEntry("danmaku", "弹幕源管理", Icons.Filled.Subtitles, "弹幕 源") {
                    selectSection("danmaku")
                })
            }
        }),
        SettingsMenuGroup("其他", buildList {
            add(SettingsMenuEntry("about", "关于", Icons.Filled.Info, "关于 版本") {
                selectSection("about")
            })
            add(SettingsMenuEntry("software_update", "软件更新", Icons.Filled.SystemUpdate, "版本 升级") {
                selectSection("software_update")
            })
            add(SettingsMenuEntry("device_info", "设备信息", Icons.Filled.Devices, "硬件 解码 HDR 杜比 视频 音频") {
                selectSection("device_info")
            })
            add(SettingsMenuEntry("app_log", "应用日志", Icons.Filled.Article, "日志 导出") {
                selectSection("app_log")
            })
            if (debugModeEnabled) {
                add(SettingsMenuEntry("debug", "调试模式", Icons.Filled.Tune, "调试") {
                    navController.navigate(Screen.Debug.route)
                })
            }
        }),
    )

    val visibleMenuGroups = menuGroups
        .map { group -> group.copy(entries = group.entries.filter { matchesQuery(query, it.title, it.keywords) }) }
        .filter { it.entries.isNotEmpty() }

    val menuScrollState = rememberScrollState()
    val dataSourceTarget = rememberOnboardingScrollTarget(HighlightTargets.DATA_SOURCE_ENTRY, menuScrollState)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // 左侧菜单
        Column(
            modifier = Modifier
                .width(280.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(menuScrollState)
                .then(dataSourceTarget.viewportModifier)
                .padding(vertical = 16.dp),
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            SettingsSearchBar(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))

            visibleMenuGroups.forEach { group ->
                MenuSectionTitle(group.title)
                group.entries.forEach { entry ->
                    SettingsMenuItem(
                        id = entry.id,
                        selectedId = selectedId,
                        icon = entry.icon,
                        title = entry.title,
                        modifier = if (entry.id == "data") dataSourceTarget.itemModifier else Modifier,
                        onClick = entry.onClick,
                    )
                }
            }
            if (visibleMenuGroups.isEmpty()) {
                Text(
                    text = "没有找到相关设置",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                )
            }
        }

        // 右侧内容
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            when (selectedId) {
                "general" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    GeneralSettingsContent(navController)
                }
                "notification" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    NotificationSettingsContent()
                }
                "personalization" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    PersonalizationSettingsContent(navController)
                }
                "about" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    AboutSettingsContent()
                }
                "data" -> DataSourceScreenContent(
                    viewModel = settingsVm,
                    onOpenRuleEditor = { ruleId, _ ->
                        navController.navigate(Screen.SourceEditor.create(ruleId))
                    },
                    onAnalyze = { ruleId ->
                        navController.navigate(Screen.SourceAnalysis.create(ruleId))
                    },
                    onNavigateLogin = { pendingSourceId ->
                        navController.navigate(Screen.CycaniLogin.create(pendingSourceId = pendingSourceId))
                    },
                )
                "anime_info" -> AnimeInfoSettingsContent(modifier = Modifier.fillMaxSize())
                "backend" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    BackendSettingsContent(navController)
                }
                "danmaku" -> DanmakuDataScreenContent(modifier = Modifier.fillMaxSize())
                "service_region" -> ServiceRegionSettingsContent(
                    navController = navController,
                    inline = true,
                )
                "proxy" -> ProxySettingsContent(navController = navController, inline = true)
                "cache" -> CacheSettingsContent(navController = navController, inline = true)
                "software_update" -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    SoftwareUpdateContent()
                }
                "backup" -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    BackupRestoreContent()
                }
                "app_log" -> AppLogContent(Modifier.fillMaxSize())
                "device_info" -> DeviceInfoContent(Modifier.fillMaxSize())
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    GeneralSettingsContent(navController)
                }
            }
        }

        // 新手引导二次确认弹窗（防止误触）
        if (showOnboardingConfirm) {
            AlertDialog(
                onDismissRequest = { showOnboardingConfirm = false },
                title = { Text("查看新手引导") },
                text = { Text("是否重新查看新手引导？引导会以高亮蒙层带你认识首页、「我的」页的下载与设置入口，以及设置页的数据源入口，点「跳过」即可结束。") },
                confirmButton = {
                    Button(onClick = {
                        showOnboardingConfirm = false
                        replayOnboarding()
                    }) { Text("查看") }
                },
                dismissButton = {
                    TextButton(onClick = { showOnboardingConfirm = false }) { Text("取消") }
                },
            )
        }
    }
}

/** 设置页搜索框：实时过滤，输入后右侧出现清除按钮。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        placeholder = {
            Text(
                text = "搜索设置项",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "清除搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            null
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        ),
    )
}

/** 平板左侧菜单项。 */
@Composable
private fun SettingsMenuItem(
    id: String,
    selectedId: String,
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val selected = id == selectedId
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .then(modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = textColor,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 单个设置项：图标 + 标题 + (可选尾部) + 右箭头。 */
@Composable
private fun SettingListItem(
    icon: ImageVector,
    title: String,
    trailing: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            trailing()
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 平板左侧菜单分组标题。 */
@Composable
private fun MenuSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}

/**
 * 设置分组：标题 + 圆角卡片容器。
 * 参考样式：分组标题位于卡片上方，卡片内项目以细线分隔。
 */
@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                content()
            }
        }
    }
}

/**
 * 卡片内项目分隔线（左右缩进，与列表项图标/文字对齐）。
 */
@Composable
private fun SectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}
