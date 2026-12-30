package com.tuanyingshi.ui.download

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.tuanyingshi.ui.components.CenteredMessage
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.components.maxContentWidth
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.util.LocalScanPrefs
import com.tuanyingshi.util.LocalVideoScanResult
import com.tuanyingshi.util.rememberStorageAccessRequester
import java.io.File

/**
 * 我的下载页：按番剧分组展示（同一 detailUrl 为一组），
 * 点击组进入「组详情页」查看每集进度。
 * 顶部第一个按钮（下载图标）跳转到「下载设置」页（设置 → 通用 → 下载设置），
 * 在那里集中管理下载位置 / 同时下载 / 下载线程数。
 *
 * 进入页面（及每次回到页面）时会只读扫描下载位置（含子目录），
 * 若发现 `<番名> - 第NN集.ts` 这类尚未纳入下载的番剧视频，
 * 顶部提示用户可「扫描导入」进入「我的下载」直接播放。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(
    navController: NavController,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val totalSpeedBps by viewModel.totalSpeedBps.collectAsStateWithLifecycle()
    val localScan by viewModel.localScan.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 二级确认弹窗：清理缓存 / 删除某个番剧组 / 扫描导入结果
    var pendingClear by remember { mutableStateOf(false) }
    var pendingDeleteGroup by remember { mutableStateOf<DownloadGroupUi?>(null) }
    var pendingImport by remember { mutableStateOf<LocalImportResult?>(null) }
    var dismissedFingerprint by remember { mutableStateOf<String?>(null) }

    val storageRequester = rememberStorageAccessRequester { viewModel.refreshLocalScan() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshLocalScan() }

    val scanFingerprint = localScan?.let { if (it.needsPermission) "need_permission" else it.fingerprint }
    LaunchedEffect(scanFingerprint) { dismissedFingerprint = LocalScanPrefs.dismissedFingerprint }
    val showScanBanner = localScan != null &&
        (!localScan!!.isEmpty || localScan!!.needsPermission) &&
        dismissedFingerprint != scanFingerprint

    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("我的下载") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 总下载速度（MB/s、KB/s）：有传输时才显示
                    if (totalSpeedBps > 0) {
                        Text(
                            text = DownloadManager.formatSpeed(totalSpeedBps),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                    if (groups.any { it.failedCount > 0 }) {
                        IconButton(onClick = { viewModel.retryFailed() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "重试全部失败项")
                        }
                    }
                    // 第一个图标：进入下载设置（下载位置 / 同时下载 / 下载线程数）
                    IconButton(onClick = { navController.navigate(Screen.DownloadSettings.route) }) {
                        Icon(Icons.Filled.Settings, contentDescription = "下载设置")
                    }
                    if (groups.any { g -> g.doneCount > 0 || g.failedCount > 0 }) {
                        IconButton(onClick = { pendingClear = true }) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = "清空已完成")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0),
            )
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxContentWidth)
                .padding(inner),
        ) {
            if (showScanBanner) {
                LocalScanBanner(
                    scan = localScan!!,
                    onImport = {
                        viewModel.importLocalVideos { result ->
                            if (result.needsPermission) {
                                storageRequester.request()
                            } else if (result.importedCount == 0) {
                                Toast.makeText(context, "未发现可导入的番剧视频", Toast.LENGTH_SHORT).show()
                            } else {
                                pendingImport = result
                            }
                        }
                    },
                    onDismiss = {
                        scanFingerprint?.let { viewModel.dismissLocalScan(it) }
                        dismissedFingerprint = scanFingerprint
                    },
                    onGrantPermission = { storageRequester.request() },
                )
                Spacer(Modifier.height(12.dp))
            }

            if (groups.isEmpty()) {
                CenteredMessage(
                    text = "还没有下载任务",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else if (isTablet()) {
                // 平板端：两列网格展示下载分组，充分利用横向空间
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups, key = { it.detailUrl }) { group ->
                        DownloadGroupCard(
                            group = group,
                            onClick = { navController.navigate(Screen.DownloadGroup.create(group.detailUrl)) },
                            onPlay = { playFirstDone(group, navController) },
                            onOpenDetail = {
                                if (group.detailUrl.isNotBlank() && !DownloadManager.isLocalScanUrl(group.detailUrl)) {
                                    navController.navigate(Screen.Detail.create(group.detailUrl))
                                }
                            },
                            onSearch = {
                                if (group.animeTitle.isNotBlank()) {
                                    navController.navigate(Screen.Search.create(group.animeTitle))
                                }
                            },
                            onDelete = { pendingDeleteGroup = group },
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups, key = { it.detailUrl }) { group ->
                        DownloadGroupCard(
                            group = group,
                            onClick = { navController.navigate(Screen.DownloadGroup.create(group.detailUrl)) },
                            onPlay = { playFirstDone(group, navController) },
                            onOpenDetail = {
                                if (group.detailUrl.isNotBlank() && !DownloadManager.isLocalScanUrl(group.detailUrl)) {
                                    navController.navigate(Screen.Detail.create(group.detailUrl))
                                }
                            },
                            onSearch = {
                                if (group.animeTitle.isNotBlank()) {
                                    navController.navigate(Screen.Search.create(group.animeTitle))
                                }
                            },
                            onDelete = { pendingDeleteGroup = group },
                        )
                    }
                }
            }
        }
    }

    if (pendingClear) {
        ConfirmDialog(
            title = "清理缓存",
            text = "确定清理所有已完成 / 已失败的下载缓存吗？该操作不可恢复。",
            confirmText = "清理",
            onConfirm = { viewModel.clearFinished() },
            onDismiss = { pendingClear = false },
        )
    }

    if (pendingDeleteGroup != null) {
        val g = pendingDeleteGroup!!
        val scanned = DownloadManager.isLocalScanUrl(g.detailUrl)
        ConfirmDialog(
            title = "删除下载",
            text = if (scanned) {
                "《${g.animeTitle}》为扫描导入的本地视频，移除只会删除下载记录，不会删除设备上的原文件。确定移除吗？"
            } else {
                "确定删除《${g.animeTitle}》的全部下载（共 ${g.total} 集）吗？该操作不可恢复。"
            },
            confirmText = if (scanned) "移除记录" else "删除",
            onConfirm = { viewModel.removeGroup(g.detailUrl) },
            onDismiss = { pendingDeleteGroup = null },
        )
    }

    pendingImport?.let { result ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("扫描完成") },
            text = {
                Text(
                    "已导入 ${result.groupCount} 部番剧、共 ${result.importedCount} 集本地视频到「我的下载」，" +
                        "原文件保持不变，可直接离线播放。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = result.firstDetailUrl
                    pendingImport = null
                    if (target != null) navController.navigate(Screen.DownloadGroup.create(target))
                }) { Text("进入查看") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("知道了") }
            },
        )
    }
}

/** 下载位置发现未导入番剧视频时的提示横幅（只读扫描，导入不会改动原文件）。 */
@Composable
private fun LocalScanBanner(
    scan: LocalVideoScanResult,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
    onGrantPermission: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (scan.needsPermission) {
                    "下载位置有番剧视频待扫描"
                } else {
                    "发现 ${scan.videos.size} 个本地番剧视频"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "忽略提示",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (scan.needsPermission) {
                "需要「所有文件访问」权限才能扫描下载目录中的番剧视频并导入「我的下载」。"
            } else {
                val sample = scan.firstTitle
                "下载目录中发现《$sample》等 ${scan.groupCount} 部番剧、共 ${scan.videos.size} 集视频，" +
                    "可扫描导入后直接离线播放。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = if (scan.needsPermission) onGrantPermission else onImport,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (scan.needsPermission) "授予文件访问权限" else "扫描导入")
            }
            if (!scan.needsPermission) {
                TextButton(onClick = onDismiss) { Text("暂不") }
            }
        }
    }
}

@Composable
private fun DownloadGroupCard(
    group: DownloadGroupUi,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onSearch: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 封面
        if (group.animeImg.isNotBlank()) {
            AsyncImage(
                model = group.animeImg,
                contentDescription = group.animeTitle,
                modifier = Modifier.size(56.dp, 75.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                Modifier.size(56.dp, 75.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.animeTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (group.allDone) "已全部下载完成" else "${group.doneCount}/${group.total} 集 · ${group.overallProgress}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (group.overallProgress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        IconButton(onClick = onOpenDetail) {
            Icon(
                Icons.Filled.Info,
                contentDescription = "番剧详情",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onSearch) {
            Icon(
                Icons.Filled.Search,
                contentDescription = "换源搜索",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Filled.DeleteSweep,
                contentDescription = "删除组",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 有已完成的集时，显示播放按钮（离线本地播放第一集已完成的内容）
        if (group.doneCount > 0) {
            IconButton(onClick = onPlay) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "播放",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 播放分组内第一集已下载完成的视频（离线本地播放）。 */
private fun playFirstDone(group: DownloadGroupUi, navController: NavController) {
    val first = group.items.firstOrNull { it.status == DownloadState.DONE } ?: return
    val file = File(first.savePath, first.saveName)
    navController.navigate(Screen.LocalPlayer.create(file.absolutePath, first.detailUrl, first.episodeUrl))
}
