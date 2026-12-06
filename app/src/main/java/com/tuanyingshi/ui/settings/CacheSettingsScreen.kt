package com.tuanyingshi.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.CleanHands
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.ui.player.formatFileSize
import com.tuanyingshi.util.CachePrefs
import com.tuanyingshi.util.SearchResultCache
import com.tuanyingshi.videoplayer.PlayerCacheConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 缓存设置页（独立页面，手机端使用）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheSettingsScreen(navController: NavController) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("缓存", color = MaterialTheme.colorScheme.onBackground) },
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
    ) { inner ->
        CacheSettingsContent(
            navController = navController,
            inline = false,
            modifier = Modifier.fillMaxSize().padding(inner),
        )
    }
}

/**
 * 缓存内容区（手机独立页与平板内嵌共用）。
 * 列出各类缓存的当前占用、是否启用开关与单项清理，底部提供一键清理。
 */
@Composable
fun CacheSettingsContent(
    navController: NavController,
    inline: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val imageEnabled by CachePrefs.imageFlow.collectAsStateWithLifecycle()
    val hlsEnabled by CachePrefs.hlsFlow.collectAsStateWithLifecycle()
    val searchEnabled by CachePrefs.searchFlow.collectAsStateWithLifecycle()

    // 各类占用（字节），搜索缓存为内存条目数单独显示
    var imageBytes by remember { mutableLongStateOf(0L) }
    var hlsBytes by remember { mutableLongStateOf(0L) }
    var externalBytes by remember { mutableLongStateOf(0L) }
    var otherBytes by remember { mutableLongStateOf(0L) }
    var searchCount by remember { mutableLongStateOf(0L) }
    var refreshKey by remember { mutableLongStateOf(0L) }

    suspend fun refreshSizes() {
        withContext(Dispatchers.IO) {
            val cacheDir = context.cacheDir
            val img = File(cacheDir, CachePrefs.IMAGE_CACHE_DIR)
            val hls = File(cacheDir, PlayerCacheConfig.HLS_PREVIEW_DIR)
            val ext = File(cacheDir, "ext_video")
            val keep = setOf(CachePrefs.IMAGE_CACHE_DIR, PlayerCacheConfig.HLS_PREVIEW_DIR, "ext_video")
            val other = (cacheDir.listFiles() ?: emptyArray()).filter { it.name !in keep }
            imageBytes = dirSize(img)
            hlsBytes = dirSize(hls)
            externalBytes = dirSize(ext)
            otherBytes = other.sumOf { if (it.isDirectory) dirSize(it) else it.length() }
            searchCount = SearchResultCache.size().toLong()
        }
    }

    androidx.compose.runtime.LaunchedEffect(refreshKey) { refreshSizes() }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "查看各类缓存占用，并决定哪些内容需要缓存。关闭开关后该类缓存不再写入，已占用空间可随时清理。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )

        CacheTypeCard(
            icon = Icons.Filled.Image,
            title = "图片缓存",
            desc = "封面、海报等图片的磁盘与内存缓存",
            usage = formatFileSize(imageBytes),
            enabled = imageEnabled,
            onToggle = {
                CachePrefs.setImageEnabled(!imageEnabled, context)
                toast(if (!imageEnabled) "已开启图片缓存" else "已关闭图片缓存")
                refreshKey++
            },
            onClear = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        val size = dirSize(File(context.cacheDir, CachePrefs.IMAGE_CACHE_DIR))
                        CachePrefs.clearImageCache(context)
                        size
                    }
                    toast("已清理 ${formatFileSize(freed)}")
                    refreshKey++
                }
            },
        )

        CacheTypeCard(
            icon = Icons.Filled.VideoFile,
            title = "视频预览缓存",
            desc = "拖动进度条时显示的预览帧分片",
            usage = formatFileSize(hlsBytes),
            enabled = hlsEnabled,
            onToggle = {
                CachePrefs.setHlsPreviewEnabled(!hlsEnabled, context)
                toast(if (!hlsEnabled) "已开启视频预览缓存" else "已关闭视频预览缓存")
                refreshKey++
            },
            onClear = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        PlayerCacheConfig.clearHlsPreviewCache(context)
                    }
                    toast("已清理 ${formatFileSize(freed)}")
                    refreshKey++
                }
            },
        )

        CacheTypeCard(
            icon = Icons.Filled.Search,
            title = "搜索结果缓存",
            desc = "短时间内重复搜索直接复用结果，省流量",
            usage = "$searchCount 条（内存）",
            enabled = searchEnabled,
            onToggle = {
                CachePrefs.setSearchEnabled(!searchEnabled)
                toast(if (!searchEnabled) "已开启搜索结果缓存" else "已关闭搜索结果缓存")
                refreshKey++
            },
            onClear = {
                SearchResultCache.clear()
                toast("已清空搜索结果缓存")
                refreshKey++
            },
        )

        // 以下两类为运行必需的临时缓存，不提供关闭开关，仅可清理
        CacheClearOnlyCard(
            icon = Icons.Filled.VideoFile,
            title = "外部视频临时文件",
            desc = "打开外部分享视频时的临时副本，清理不影响功能",
            usage = formatFileSize(externalBytes),
            onClear = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "ext_video")
                        val size = dirSize(dir)
                        runCatching { dir.deleteRecursively() }
                        size
                    }
                    toast("已清理 ${formatFileSize(freed)}")
                    refreshKey++
                }
            },
        )

        CacheClearOnlyCard(
            icon = Icons.Filled.WebAsset,
            title = "其他系统缓存",
            desc = "WebView、网络请求等运行时生成的缓存",
            usage = formatFileSize(otherBytes),
            onClear = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        val keep = setOf(CachePrefs.IMAGE_CACHE_DIR, PlayerCacheConfig.HLS_PREVIEW_DIR, "ext_video")
                        var total = 0L
                        (context.cacheDir.listFiles() ?: emptyArray()).filter { it.name !in keep }.forEach { f ->
                            total += if (f.isDirectory) dirSize(f) else f.length()
                            runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
                        }
                        total
                    }
                    toast("已清理 ${formatFileSize(freed)}")
                    refreshKey++
                }
            },
        )

        Spacer(Modifier.height(4.dp))
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { CachePrefs.clearGenerated(context) }
                    toast("缓存已全部清理")
                    refreshKey++
                }
            },
        ) {
            Icon(Icons.Filled.CleanHands, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("一键清理全部缓存")
        }

        if (!inline) {
            TextButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { navController.popBackStack() },
            ) { Text("返回") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** 带开关的缓存类型卡片。 */
@Composable
private fun CacheTypeCard(
    icon: ImageVector,
    title: String,
    desc: String,
    usage: String,
    enabled: Boolean,
    onToggle: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = MaterialTheme.colorScheme.onBackground, fontSize = 15.sp)
                    Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Switch(checked = enabled, onCheckedChange = { onToggle() })
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "已占用 $usage",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) { Text("清理") }
            }
        }
    }
}

/** 仅可清理、不可关闭的缓存类型卡片。 */
@Composable
private fun CacheClearOnlyCard(
    icon: ImageVector,
    title: String,
    desc: String,
    usage: String,
    onClear: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = MaterialTheme.colorScheme.onBackground, fontSize = 15.sp)
                    Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "已占用 $usage",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) { Text("清理") }
            }
        }
    }
}
