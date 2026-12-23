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
 * 预览版界面上改成「1.2.1 预览版」这种标签形式，不再露出英文后缀；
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
 * v1.2.1-preview 及更早版本的内容已归档到 docs/更新日志.md，不再在应用内逐条列出。
 */
private val changeLogs = listOf(
    ChangeLog(
        version = BuildConfig.VERSION_NAME,
        note = "当前是预览版，可能有BUG",
        changes = listOf(
            "播放器界面：截图按钮可在「编辑播放器」中关闭隐藏；超分入口移到底栏并新增详细设置入口；「跳过」改为图标按钮；底部新增横竖屏旋转按钮，「更多」面板新增「播放工具」分区",
            "外部字幕：支持导入 SRT / VTT / ASS / SSA 字幕（本地文件、SAF、网络地址），可调整时间轴偏移、字号、描边、颜色、背景与底距，并兼容内嵌字幕",
            "弹幕源：支持导入本地与网络弹幕（XML / ASS / SRT / JSON），自定义弹幕与自动匹配可共存",
            "解码器设置：新增硬件 / 软件 / 混合解码模式与性能预设，统一作用于全部播放页",
            "播放诊断：新增实时诊断面板，查看解码、帧率、缓冲与渲染指标并支持一键复制",
            "音频均衡器：新增 11 种预设、5 段频率增益及低音增强 / 虚拟环绕",
            "详细超分设置：提供 Anime4K 7 档模式、S/M/L 质量与线条加深 / 细化 / 去模糊，支持记忆超分；4K / 8K 视频自动禁用",
            "独立播放页：网络存储视频与外部调用播放改用独立播放页，仅保留画面与标准播放控件，无选集等外围 UI",
            "修复：外部调用播放时的 GL Surface 时序报错，以及「已开启超分但画面无效果」的问题",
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
