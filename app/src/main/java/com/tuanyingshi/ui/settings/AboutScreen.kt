package com.tuanyingshi.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.BuildConfig
import com.tuanyingshi.R
import com.tuanyingshi.data.remote.backend.AnnouncementVO
import com.tuanyingshi.data.remote.backend.BackendClient
import com.tuanyingshi.util.BackendPrefs
import com.tuanyingshi.util.DebugPrefs

/** 项目主页（Gitee 开放下载仓库）。点击 logo 跳转浏览器打开。 */
private const val DEV_HOMEPAGE = "https://gitee.com/tuxiw/tuan-ying-shi"

/** 意见反馈（Gitee Issues）。 */
private const val FEEDBACK_ISSUES = "https://gitee.com/tuxiw/tuan-ying-shi/issues"

/** GitHub 仓库地址。 */
private const val GITHUB_REPO = "https://github.com/tuxiw/tuan-ying-shi/"

/**
 * 展示用版本号：BuildConfig.VERSION_NAME 仍保留 `-preview` 后缀（更新检查依赖它），
 * 预览版界面上改成「1.0.12 预览版」这种标签形式，不再露出英文后缀；
 * 正式版（如 1.1.2）则直接按版本号展示。
 */
private fun displayVersion(raw: String): String {
    val preview = raw.contains("preview", ignoreCase = true)
    val base = raw.substringBefore('-').ifBlank { raw }
    return if (preview) "$base 预览版" else base
}

/**
 * 关于页面：点击真实应用图标打开开发者主页。
 * 不展示开发人员 / 开源地址 / 联系方式等显式信息行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(navController: NavController) {
    Scaffold(
        // 与外层 AppNavigation 约定一致：不再重复吃 systemBars inset
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Text("关于 团影视", color = MaterialTheme.colorScheme.onBackground)
                },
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
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            AboutSettingsContent()
        }
    }
}

/**
 * 关于页内容区（供手机页与平板左右布局右侧共用）。
 */
@Composable
fun AboutSettingsContent() {
    val context = LocalContext.current
    // 连点版本号开启开发者选项：默认隐藏，需连点达到阈值。
    // 计数在 DebugPrefs 落盘（切页 / 旋转 / 重启都不丢），避免「点了没反应、入口消失」。
    val debugModeEnabled by DebugPrefs.debugModeEnabled.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))

        // 真实应用图标（mipmap 自适应资源，AGP 按设备密度自动选）——点击
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable {
                    // 用户点击 logo，自动用浏览器打开开发者主页
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(DEV_HOMEPAGE)),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                // 用 drawable 里的 PNG 位图：painterResource 不支持 adaptive icon XML（mipmap-anydpi-v26）
                painter = painterResource(R.drawable.ic_launcher_image),
                contentDescription = "团影视",
                modifier = Modifier.fillMaxSize(),
            )
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "团影视",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "聚合追番 · 在线播放 · 离线下载",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "版本 ${displayVersion(BuildConfig.VERSION_NAME)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                // 版本号文字很细，扩大可点区域，避免用户点不到就以为入口没了
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    // 已开启时不走计数逻辑，直接给出明确提示（避免误显示「再点击 0 次」）
                    val alreadyEnabled = DebugPrefs.isDebugModeEnabled()
                    val unlocked = !alreadyEnabled && DebugPrefs.registerVersionTap()
                    val message = when {
                        alreadyEnabled || unlocked -> "开发者选项已开启，入口：设置 → 其他 → 调试模式"
                        else -> "再点击 ${DebugPrefs.versionTapsRemaining()} 次开启开发者选项"
                    }
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }
                .padding(horizontal = 18.dp, vertical = 14.dp),
        )

        // 已解锁后给出常驻可见标识，避免用户不知道入口在哪
        if (debugModeEnabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                "开发者选项已开启 · 设置 → 其他 → 调试模式",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // 后端公告（仅后端模式展示）
        Spacer(Modifier.height(28.dp))
        AnnouncementSection()

        // 更新日志（最近一次更新内容）
        Spacer(Modifier.height(24.dp))
        UpdateLogCard()

        // 支持与反馈：赏个好评 / 意见反馈
        Spacer(Modifier.height(24.dp))
        FeedbackSection(context = context)

        Spacer(Modifier.height(32.dp))
        Text(
            "© 2026 团影视 · 仅供学习交流，请勿用于商业用途",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
    }
}

/** 单条版本更新记录。 */
private data class ChangeLog(
    val version: String,
    val changes: List<String>,
    /** 版本级重要提示，单独高亮展示（如新旧版本不共享数据）。 */
    val note: String? = null,
)

/**
 * 更新日志：仅当前版本一项（版本号随 BuildConfig.VERSION_NAME 自动同步）。
 * v1.0.5-preview 与 v1.0.12-preview 的内容已合并缩减进本版本，不再单独列出历史版本。
 */
private val changeLogs = listOf(
    ChangeLog(
        version = BuildConfig.VERSION_NAME,
        note = "升级安装后新旧版本作为两个独立应用存在，数据不自动共享，请先迁移数据再卸载旧版。",
        changes = listOf(
            "播放器稳定性：修复画质增强后切集转圈 / 播放错误、连续快速切集卡死、全屏切换后画面尺寸异常、连续播放后卡顿与音画不同步；切集独立装载并复用已编译的增强效果，退出播放页时完整释放播放器",
            "双指手势：修复旋转失效，缩放 / 旋转改为围绕双指中点进行，放大后支持双指拖动平移，不再只能以中心放大",
            "播放设置与进度：默认 / 长按倍速、方向键跳转、跳过片头片尾、控制栏自动隐藏、自动跳转、禁用动画、隐身模式与 HLS 广告过滤全部生效；续播进度与当前集绑定，隐身模式不写进度",
            "已下载内容：播放页直接播放已下载集，下载完成或删除自动刷新「已下载」分区；离线播放支持弹幕匹配并在网络恢复后重试；已下载与在线选集高亮不再冲突",
            "下载体验：播放页「更多」新增下载入口并默认勾选当前集；显示实时总速度与单集速度；失败 / 暂停项支持一键批量重试；按集数排序；更换下载位置可选迁移；可打开详情页或按番名换源搜索",
            "外部资源：修复网页链接被当作播放地址导致黑屏、切集无法播放、选源后回退聚合源；规则按集地址协议绑定，直链缓存按源隔离",
            "搜索：空态新增「搜索历史」与「热搜榜」，历史词可一键清空，热词取排行榜标题，点击即搜",
            "网络与数据：新增「网络与数据」分类，集中管理服务区域 / 代理 / 缓存 / 备份恢复，「网络代理」更名「代理」；新增自动 / 中国大陆 / 海外地区 / 全球加速四档服务区域，自动模式直连探测并给出建议；代理与区域页提供 generate_204 连通性测试",
            "缓存：新增缓存设置页，分类展示图片 / 视频预览 / 搜索结果 / 外部视频临时文件等占用；三类缓存可独立开关、单项清理与一键清理，入口从「通用」迁入",
            "软件更新：新增官方 / GitHub 正式版 / GitHub 预览版三种来源，GitHub 通道按设备架构自动选包并支持应用内安装；更新弹窗支持 Markdown 渲染",
            "应用标识：包名统一为 com.tuanyingshi，新旧版本作为两个独立应用存在，数据不自动共享（见上方重要提示）",
            "界面细节：播放器「更多」面板改为不透明深色背景并提亮文字，解决发灰与白底白字看不清的问题",
        ),
    ),
)

/**
 * 后端公告列表（仅后端模式展示）：拉取 `GET /ops/announcement/list`。
 * 加载中或接口不可用时静默不展示，避免影响关于页其它内容。
 */
@Composable
private fun AnnouncementSection() {
    val backendMode by BackendPrefs.enabled.collectAsStateWithLifecycle()
    if (!backendMode) return

    var items by remember { mutableStateOf<List<AnnouncementVO>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(backendMode) {
        runCatching { BackendClient.api.announcements() }
            .onSuccess { resp ->
                if (resp.ok) items = resp.data.orEmpty() else error = resp.message ?: "公告加载失败"
            }
            .onFailure { error = it.message }
    }

    // 还在加载：先不占位，避免关于页出现空卡片
    if (items == null && error == null) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "公告",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                when {
                    error != null -> Text(
                        error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )

                    items.isNullOrEmpty() -> Text(
                        "暂无公告",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> items!!.forEachIndexed { index, ann ->
                        if (index > 0) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)),
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        Text(
                            text = ann.title?.takeIf { it.isNotBlank() } ?: "公告",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = ann.content.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val time = ann.createdAt?.take(10)
                        if (!time.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = time,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 更新日志卡片：展示当前版本；若将来保留了历史版本，可展开查看。 */
@Composable
private fun UpdateLogCard() {
    var expanded by remember { mutableStateOf(false) }
    val visibleLogs = if (expanded) changeLogs else changeLogs.take(1)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "更新日志",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                visibleLogs.forEachIndexed { index, log ->
                    Text(
                        "v${displayVersion(log.version)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    log.note?.let { note ->
                        Text(
                            "重要提示：$note",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    log.changes.forEach { line ->
                        Text(
                            "· $line",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                    }
                    if (index != visibleLogs.lastIndex) {
                        Spacer(Modifier.height(10.dp))
                    }
                }

                if (changeLogs.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded = !expanded }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = if (expanded) "收起" else "查看历史版本",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                imageVector = if (expanded) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.KeyboardArrowDown
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 支持与反馈区：赏个好评（Gitee 仓库）/ 意见反馈（Gitee Issues）/ GitHub 仓库。 */
@Composable
private fun FeedbackSection(context: android.content.Context) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "支持与反馈",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(Modifier.fillMaxWidth()) {
                FeedbackRow(
                    icon = Icons.Filled.ThumbUp,
                    title = "赏个好评",
                    onClick = { openUrl(context, DEV_HOMEPAGE) },
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)),
                )
                FeedbackRow(
                    icon = Icons.Filled.Email,
                    title = "意见反馈",
                    onClick = { openUrl(context, FEEDBACK_ISSUES) },
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)),
                )
                FeedbackRow(
                    icon = Icons.Filled.Code,
                    title = "GitHub 仓库",
                    onClick = { openUrl(context, GITHUB_REPO) },
                )
            }
        }
    }
}

/** 单行反馈项（图标 + 标题 + 右箭头）。 */
@Composable
private fun FeedbackRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 在浏览器中打开指定链接（失败则提示）。 */
private fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        android.widget.Toast.makeText(context, "无法打开链接：$url", android.widget.Toast.LENGTH_SHORT).show()
    }
}
