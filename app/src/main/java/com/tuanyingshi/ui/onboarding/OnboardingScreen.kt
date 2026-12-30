package com.tuanyingshi.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.util.OnboardingPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** 高亮目标 key：由各页面/控件用 [Modifier.highlightTarget] 上报位置。 */
object HighlightTargets {
    const val SEARCH = "onboarding_search"
    const val CATEGORIES = "onboarding_categories"
    const val BOTTOM_NAV = "onboarding_bottom_nav"
    // 「我的」页真实入口：功能网格「我的下载」、头图右上角设置图标
    const val MINE_DOWNLOAD_ENTRY = "onboarding_mine_download_entry"
    const val MINE_SETTINGS_ENTRY = "onboarding_mine_settings_entry"
    // 设置页真实入口：「数据」分组下的「播放资源管理」
    const val DATA_SOURCE_ENTRY = "onboarding_data_source_entry"
}

/**
 * 一步引导：
 * - [route]：该步应停留的页面；进入该步时若不在该路由，蒙层会自动导航过去；
 * - [targetKey]：该步高亮的目标，null 表示居中展示（无挖孔）。
 */
private data class GuideStep(
    val route: String,
    val targetKey: String?,
    val title: String,
    val desc: String,
)

/**
 * 引导步骤：认识首页（搜索 / 分类 / 底部导航）后，分别高亮「我的」页的「我的下载」、
 * 设置图标，以及设置页的「播放资源管理」入口，最后回首页结束。
 * 不再带用户逛排期表 / 排行榜 / 下载 / 观看历史与设置页的整页内容。
 */
private val GUIDE_STEPS = listOf(
    GuideStep(
        route = Screen.Home.route,
        targetKey = null,
        title = "欢迎使用 团影视",
        desc = "接下来带你快速认识常用功能与入口。随时可以点右上角「跳过」。",
    ),
    GuideStep(
        route = Screen.Home.route,
        targetKey = HighlightTargets.SEARCH,
        title = "搜索想看的内容",
        desc = "在首页点这里搜索番剧或剧集，聚合多个数据源的结果，找到后一键追番。",
    ),
    GuideStep(
        route = Screen.Home.route,
        targetKey = HighlightTargets.CATEGORIES,
        title = "分类浏览",
        desc = "在「推荐 / TV番组 / 剧场番组」之间切换，按类型快速发现好番。",
    ),
    GuideStep(
        route = Screen.Home.route,
        targetKey = HighlightTargets.BOTTOM_NAV,
        title = "四个主页面在底部",
        desc = "底部标签可切换首页、排期表、排行榜和「我的」，按需自行探索。",
    ),
    GuideStep(
        route = Screen.Mine.route,
        targetKey = HighlightTargets.MINE_DOWNLOAD_ENTRY,
        title = "下载入口在「我的」",
        desc = "在「我的」页点这个「我的下载」，可查看已下载番剧与进度，离线也能看。",
    ),
    GuideStep(
        route = Screen.Mine.route,
        targetKey = HighlightTargets.MINE_SETTINGS_ENTRY,
        title = "设置入口在「我的」",
        desc = "「我的」页右上角这个图标就是设置，播放、弹幕、数据源等偏好都在这里调整。",
    ),
    GuideStep(
        route = Screen.Settings.route,
        targetKey = HighlightTargets.DATA_SOURCE_ENTRY,
        title = "播放资源入口在设置页",
        desc = "在「设置 → 数据 → 播放资源管理」中管理 / 切换视频源；在「番剧信息管理」中可调整首页、排行等番剧数据来源（开启后端模式时由后端提供内容）。",
    ),
    GuideStep(
        route = Screen.Home.route,
        targetKey = null,
        title = "准备就绪",
        desc = "常用入口都介绍完了，现在开始你的追番之旅吧！",
    ),
)

/**
 * 新手引导状态中枢。用单例 StateFlow 而非局部 remember，是为了让各页面控件与最外层蒙层
 * 能跨 Composable 树共享「当前步骤 / 目标矩形 / 是否激活」。
 */
object HighlightOnboardingController {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _stepIndex = MutableStateFlow(0)
    val stepIndex: StateFlow<Int> = _stepIndex.asStateFlow()

    private val _targets = MutableStateFlow<Map<String, Rect>>(emptyMap())
    val targets: StateFlow<Map<String, Rect>> = _targets.asStateFlow()

    /** 拉起引导（首次启动或设置「再看一次」）。 */
    fun start() {
        _stepIndex.value = 0
        _active.value = true
    }

    fun next() {
        if (_stepIndex.value < GUIDE_STEPS.lastIndex) {
            _stepIndex.value++
        } else {
            finish()
        }
    }

    /** 看完或跳过都写入「已展示」标记，避免下次启动重复弹出。 */
    fun finish() {
        _active.value = false
        OnboardingPrefs.markShown()
    }

    fun skip() = finish()

    /** 当前步骤是否正聚焦到 [key]；供可滚动列表把目标条目自动滚入可视区。 */
    fun isTargeting(key: String): Boolean =
        _active.value && GUIDE_STEPS.getOrNull(_stepIndex.value)?.targetKey == key

    /** 由高亮目标控件在布局完成后上报其在窗口中的像素矩形。 */
    fun registerTarget(key: String, rect: Rect) {
        val old = _targets.value[key]
        if (old != null &&
            abs(old.left - rect.left) < 1f && abs(old.top - rect.top) < 1f &&
            abs(old.right - rect.right) < 1f && abs(old.bottom - rect.bottom) < 1f
        ) {
            return
        }
        _targets.value = _targets.value + (key to rect)
    }
}

/** 给任意控件打高亮标记：布局后自动上报窗口坐标。 */
fun Modifier.highlightTarget(key: String): Modifier = this.onGloballyPositioned { coords ->
    val pos = coords.positionInWindow()
    val size = coords.size
    HighlightOnboardingController.registerTarget(
        key,
        Rect(pos.x, pos.y, pos.x + size.width, pos.y + size.height),
    )
}

/**
 * 兼容旧调用：若仍有代码导航到 onboarding 路由，则直接拉起高亮引导。
 * 正常首启流程已改为「首页 + 蒙层」，不再把本页作为 startDestination。
 */
@Composable
fun OnboardingScreen(navController: NavController) {
    LaunchedEffect(Unit) { HighlightOnboardingController.start() }
    HighlightOnboardingOverlay(navController)
}

/**
 * 高亮蒙层引导：半透明遮罩 + 圆角挖孔 + 跟随目标的提示气泡，并按步骤自动导航各页面。
 * 挂在 AppNavigation 最外层，覆盖整个屏幕（含底部导航栏）。
 */
@Composable
fun HighlightOnboardingOverlay(
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    val active by HighlightOnboardingController.active.collectAsStateWithLifecycle()
    if (!active) return

    val stepIndex by HighlightOnboardingController.stepIndex.collectAsStateWithLifecycle()
    val step = GUIDE_STEPS[stepIndex.coerceIn(GUIDE_STEPS.indices)]
    val targets by HighlightOnboardingController.targets.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    // 结束引导：回首页并清栈，避免把引导途中浏览过的二级页面留在返回栈里
    fun exitTour() {
        HighlightOnboardingController.finish()
        navController.navigate(Screen.Home.route) {
            popUpTo(Screen.Home.route) { inclusive = true }
            launchSingleTop = true
        }
    }

    // 引导期间拦截返回键：按返回等同「跳过」，避免用户退回后台页面导致蒙层悬空
    BackHandler(enabled = true) { exitTour() }

    // 进入某一步时自动导航到该步所属页面（已在目标页则不重复入栈）
    LaunchedEffect(stepIndex) {
        val route = step.route
        if (navController.currentDestination?.route != route) {
            navController.navigate(route) {
                launchSingleTop = true
                popUpTo(Screen.Home.route) { inclusive = false }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val contentMaxWidth = maxWidth
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { overlayOrigin = it.positionInWindow() }
                // 吃掉所有落到遮罩上的点击，防止引导期间误触背后的真实控件；
                // 子级按钮仍能正常接收点击（clickable 只消费落在自身命中区域的事件）
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            // 目标窗口坐标 → 相对蒙层坐标（蒙层根节点一般就是窗口原点，这里仍做减法以兼容 inset 偏移）
            val targetRect = step.targetKey
                ?.let { targets[it] }
                ?.let { r ->
                    Rect(
                        r.left - overlayOrigin.x,
                        r.top - overlayOrigin.y,
                        r.right - overlayOrigin.x,
                        r.bottom - overlayOrigin.y,
                    )
                }
                ?.takeIf { it.width > 1f && it.height > 1f }

            val holePadding = with(density) { 8.dp.toPx() }
            val corner = with(density) { 16.dp.toPx() }

            // 遮罩 + 挖孔 + 高亮描边（高亮色跟随全局主题强调色）
            val accent = MaterialTheme.colorScheme.primary
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val path = Path().apply {
                    addRect(Rect(0f, 0f, size.width, size.height))
                    if (targetRect != null) {
                        addRoundRect(
                            RoundRect(
                                left = targetRect.left - holePadding,
                                top = targetRect.top - holePadding,
                                right = targetRect.right + holePadding,
                                bottom = targetRect.bottom + holePadding,
                                cornerRadius = CornerRadius(corner, corner),
                            ),
                        )
                        // 偶奇规则：内圈成为透明孔，透出下方真实 UI
                        fillType = PathFillType.EvenOdd
                    }
                }
                drawPath(path, Color.Black.copy(alpha = 0.68f))

                if (targetRect != null) {
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(targetRect.left - holePadding, targetRect.top - holePadding),
                        size = Size(
                            targetRect.width + holePadding * 2,
                            targetRect.height + holePadding * 2,
                        ),
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // 右上角固定「跳过」
            Text(
                text = "跳过",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 40.dp, end = 20.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable { exitTour() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )

            // 提示气泡：有挖孔时优先放目标下方，空间不足放上方；无挖孔时居中
            val cardMaxWidth = minOf(320.dp, contentMaxWidth - 32.dp).coerceAtLeast(200.dp)
            val cardWidthPx = with(density) { cardMaxWidth.toPx() }
            val cardHeightPx = with(density) { 200.dp.toPx() }
            val marginPx = with(density) { 16.dp.toPx() }
            val gapPx = with(density) { 18.dp.toPx() }

            val cardX = if (targetRect != null) {
                (targetRect.center.x - cardWidthPx / 2f)
                    .coerceIn(marginPx, (screenW - cardWidthPx - marginPx).coerceAtLeast(marginPx))
            } else {
                (screenW - cardWidthPx) / 2f
            }
            val cardY = when {
                targetRect == null -> (screenH - cardHeightPx) / 2f
                targetRect.bottom + gapPx + cardHeightPx < screenH -> targetRect.bottom + gapPx
                targetRect.top - gapPx - cardHeightPx > 0f -> targetRect.top - gapPx - cardHeightPx
                else -> (screenH - cardHeightPx) / 2f
            }

            Column(
                modifier = Modifier
                    .offset { IntOffset(cardX.roundToInt(), cardY.roundToInt()) }
                    .width(cardMaxWidth)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 页码小圆点
                Row(verticalAlignment = Alignment.CenterVertically) {
                    repeat(GUIDE_STEPS.size) { index ->
                        Box(
                            modifier = Modifier
                                .size(if (index == stepIndex) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (index == stepIndex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                ),
                        )
                        if (index != GUIDE_STEPS.lastIndex) Spacer(Modifier.width(5.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = step.desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stepIndex < GUIDE_STEPS.lastIndex) {
                        TextButton(onClick = { exitTour() }) {
                            Text("跳过", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    Button(
                        onClick = {
                            if (stepIndex == GUIDE_STEPS.lastIndex) exitTour()
                            else HighlightOnboardingController.next()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Text(
                            text = if (stepIndex == GUIDE_STEPS.lastIndex) "开始体验" else "下一步",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}
