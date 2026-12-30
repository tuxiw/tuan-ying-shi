package com.tuanyingshi.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tuanyingshi.util.UpdateChecker
import com.tuanyingshi.util.UpdateDialogState
import com.tuanyingshi.util.UpdateDownloadStage
import com.tuanyingshi.util.UpdateDownloadState
import com.tuanyingshi.util.UpdateDownloader
import com.tuanyingshi.util.UpdateInfo
import com.tuanyingshi.util.UpdatePrefs

/**
 * 更新检查对话框宿主：根据 [state] 渲染「有更新 / 已是最新 / 失败」三类弹窗。
 * 在 [AppNavigation] 顶部挂载一次即可全局响应。
 */
@Composable
fun UpdateDialogHost(
    state: UpdateDialogState?,
    onDismiss: () -> Unit,
) {
    when (state) {
        is UpdateDialogState.Available -> UpdateAvailableDialog(state.info, onDismiss)
        is UpdateDialogState.NoUpdate -> UpdateInfoDialog(
            title = "已是最新版本",
            message = "当前已是最新版本 ${UpdateChecker.formatVersion(state.versionName)}",
            onDismiss = onDismiss,
        )
        is UpdateDialogState.Failed -> UpdateInfoDialog(
            title = "检查更新失败",
            message = state.message,
            onDismiss = onDismiss,
        )
        null -> { /* 不渲染 */ }
    }
}

/**
 * 发现新版本弹窗。
 *
 * 普通更新：可「立即更新」或「稍后再说」，点击后立即关闭弹窗转后台下载。
 * 强制更新（[UpdateInfo.isForceUpdate]）：显示醒目提示，禁止返回键 / 点空白关闭、
 * 隐藏「稍后再说」，点击「立即更新」后弹窗保持显示并跟进下载进度，
 * 直到用户完成安装升级；下载失败或需手动选渠道时可重试，无法跳过。
 */
@Composable
private fun UpdateAvailableDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val force = info.isForceUpdate
    val expectedVersion = UpdateChecker.formatVersion(info.version)
    val dlState by UpdateDownloader.downloadState.collectAsStateWithLifecycle()
    // 只展示与当前目标版本匹配的下载状态，避免历史版本残留状态误导
    val activeDownload = dlState.takeIf {
        force && it.version == expectedVersion && it.stage != UpdateDownloadStage.IDLE
    }
    // 点击「立即更新」后弹出渠道选择（发布页 / GitHub），不再直接打开 APK 直链。
    var showChannelPicker by remember { mutableStateOf(false) }
    var openedChannelUrl by remember { mutableStateOf<String?>(null) }

    fun startUpdate() {
        if (UpdatePrefs.inAppUpdate.value) {
            val target = UpdateChecker.pickInAppUpdate(info, context)
            if (target != null) {
                // 本地已存在该版本的安装包 → 跳过下载直接安装，避免重复下载
                val existing = UpdateDownloader.findExistingApk(context, target.fileName)
                if (existing != null) {
                    UpdateDownloader.install(context, existing)
                    if (force) {
                        UpdateDownloader.setDownloadState(
                            UpdateDownloadState(
                                stage = UpdateDownloadStage.COMPLETED,
                                percent = 100,
                                version = expectedVersion,
                                fileName = existing.name,
                            ),
                        )
                    }
                } else {
                    // 应用内更新：后台下载 + 通知栏进度（不受本弹窗关闭影响），
                    // 下载完成后由 UpdateDownloadService 自动打开安装器
                    UpdateDownloader.startBackgroundDownload(
                        context,
                        target.url,
                        target.fileName,
                        target.channel,
                        expectedVersion,
                        force = force,
                    )
                }
            } else {
                // 应用内无对应安装包：回退到网页下载页
                val web = UpdateChecker.pickFallbackWebUrl(info)
                if (web != null) {
                    openUrl(context, web)
                    openedChannelUrl = web
                } else if (force) {
                    showChannelPicker = true
                }
            }
        } else {
            showChannelPicker = true
        }
        if (!force) onDismiss()
    }

    AlertDialog(
        onDismissRequest = { if (!force) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !force,
            dismissOnClickOutside = !force,
        ),
        confirmButton = {
            when {
                force && activeDownload?.stage == UpdateDownloadStage.DOWNLOADING -> {
                    TextButton(onClick = {}) { Text("下载中…") }
                }
                force && activeDownload?.stage == UpdateDownloadStage.COMPLETED -> {
                    TextButton(onClick = {
                        val file = UpdateDownloader.findExistingApk(context, activeDownload.fileName)
                        if (file != null) UpdateDownloader.install(context, file) else startUpdate()
                    }) { Text("安装更新") }
                }
                force && activeDownload?.stage == UpdateDownloadStage.FAILED -> {
                    TextButton(onClick = { startUpdate() }) { Text("重试下载") }
                }
                force && !UpdatePrefs.inAppUpdate.value && openedChannelUrl != null -> {
                    TextButton(onClick = { openUrl(context, openedChannelUrl!!) }) { Text("打开下载页") }
                }
                else -> TextButton(onClick = { startUpdate() }) { Text("立即更新") }
            }
        },
        dismissButton = if (force) {
            null
        } else {
            { TextButton(onClick = onDismiss) { Text("稍后再说") } }
        },
        title = {
            Text(
                if (force) "强制更新 · 发现新版本 $expectedVersion"
                else "发现新版本 $expectedVersion",
            )
        },
        text = {
            Column {
                if (force) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "强制更新：此版本必须升级后才能继续使用，无法跳过。",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    info.updateNote?.let {
                        // GitHub Release 说明是 Markdown，需渲染标题/列表/表格/粗体等，不能原样输出
                        MarkdownText(it, baseStyle = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                    }
                    val features = info.changelog?.features.orEmpty()
                    val fixes = info.changelog?.fixes.orEmpty()
                    if (features.isNotEmpty()) {
                        Text(
                            "新功能",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        features.forEach {
                            Text("· $it", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (fixes.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "修复",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        fixes.forEach {
                            Text("· $it", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (activeDownload != null) {
                    Spacer(Modifier.height(10.dp))
                    when (activeDownload.stage) {
                        UpdateDownloadStage.DOWNLOADING -> {
                            val pct = activeDownload.percent
                            Text(
                                if (pct >= 0) "正在下载更新包… $pct%" else "正在下载更新包…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            if (pct >= 0) {
                                LinearProgressIndicator(
                                    progress = { pct / 100f },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                )
                            }
                        }
                        UpdateDownloadStage.COMPLETED -> Text(
                            "更新包已下载完成，请点击「安装更新」完成升级。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        UpdateDownloadStage.FAILED -> Text(
                            "更新包下载失败，请点击「重试下载」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        UpdateDownloadStage.IDLE -> Unit
                    }
                }
            }
        },
    )

    if (showChannelPicker) {
        ChannelPickerDialog(
            website = info.website,
            github = info.github,
            force = force,
            onPick = { url ->
                openUrl(context, url)
                openedChannelUrl = url
                showChannelPicker = false
                if (!force) onDismiss()
            },
            onDismiss = { showChannelPicker = false },
        )
    }
}

/**
 * 「立即更新」二级弹窗：让用户选择去发布页下载还是 GitHub 下载。
 * 两个渠道地址来自 [website] / [github]（服务端配置），为空则该渠道不展示。
 */
@Composable
private fun ChannelPickerDialog(
    website: String?,
    github: String?,
    force: Boolean,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!force) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !force,
            dismissOnClickOutside = !force,
        ),
        confirmButton = {
            if (!force) {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        title = { Text("选择下载渠道") },
        text = {
            val siteUrl = website?.takeIf { it.isNotBlank() }
            val ghUrl = github?.takeIf { it.isNotBlank() }
            Column {
                if (siteUrl != null) {
                    TextButton(onClick = { onPick(siteUrl) }) {
                        Text("发布页下载")
                    }
                }
                if (ghUrl != null) {
                    TextButton(onClick = { onPick(ghUrl) }) {
                        Text("GitHub 下载")
                    }
                }
                if (siteUrl == null && ghUrl == null) {
                    Text(
                        "暂未配置任何下载渠道，请联系开发者。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

/** 普通信息弹窗（已是最新 / 失败）。 */
@Composable
private fun UpdateInfoDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
        title = { Text(title) },
        text = {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

/** 在浏览器中打开指定链接（失败则提示）。 */
private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        android.widget.Toast.makeText(context, "无法打开链接：$url", android.widget.Toast.LENGTH_SHORT).show()
    }
}
