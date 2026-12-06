package com.tuanyingshi.ui.settings

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.util.AppLog
import com.tuanyingshi.util.AppLogCategory
import com.tuanyingshi.util.AppLogEntry
import com.tuanyingshi.util.AppLogPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LogFilter(val label: String) {
    ALL("全部"), PLAYER("播放器"), RESOURCE("资源"), APP("应用"), ERROR("仅错误");

    fun matches(entry: AppLogEntry): Boolean = when (this) {
        ALL -> true
        PLAYER -> entry.category == AppLogCategory.PLAYER.label
        RESOURCE -> entry.category == AppLogCategory.RESOURCE.label
        APP -> entry.category == AppLogCategory.APP.label
        ERROR -> entry.level == "E"
    }
}

/** 应用日志页（手机端整页）。平板设置双栏用 [AppLogContent] 直接嵌入右侧。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLogScreen(navController: NavController) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("应用日志") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { inner ->
        AppLogContent(Modifier.fillMaxSize().padding(inner))
    }
}

/**
 * 应用日志内容区：记录开关 + 分类筛选 + 刷新 / 导出 / 清空。
 * 日志持久化在应用私有目录，进程重启与崩溃后仍可查看。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLogContent(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by AppLogPrefs.enabled.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf(LogFilter.ALL) }
    var refreshTick by remember { mutableStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<AppLogEntry>()) }

    LaunchedEffect(refreshTick) {
        // 只看最近 1000 条，避免日志积累多时一次性把全部文件读进内存；导出仍是全量
        entries = withContext(Dispatchers.IO) { AppLog.readEntries(1000) }
    }
    val shown = remember(entries, filter) { entries.filter(filter::matches) }

    Column(modifier.fillMaxSize()) {
        SwitchRow(
            icon = Icons.Filled.Article,
            title = "记录应用日志",
            desc = "记录播放器异常、资源加载/搜索/播放、App 自身异常（含崩溃）。日志仅保存在本机，保留最近 7 天",
            checked = enabled,
            onCheckedChange = {
                AppLogPrefs.setEnabled(it)
                refreshTick++
            },
        )

        // 5 个筛选标签在窄屏一行放不下，必须可横向滚动，否则末尾的「仅错误」会被裁掉
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogFilter.values().forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = { Text(item.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${shown.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { refreshTick++ }) { Text("刷新") }
            TextButton(onClick = {
                scope.launch {
                    val file = withContext(Dispatchers.IO) { AppLog.exportFile(context) }
                    if (file == null) {
                        Toast.makeText(context, "暂无日志可导出", Toast.LENGTH_SHORT).show()
                    } else {
                        val uri = FileProvider.getUriForFile(
                            context, "${context.packageName}.fileprovider", file,
                        )
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(
                            Intent.createChooser(send, "导出应用日志")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }) { Text("导出") }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = {
                AppLog.clear()
                refreshTick++
                Toast.makeText(context, "日志已清空", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Filled.DeleteSweep, contentDescription = "清空日志")
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        ) {
            itemsIndexed(shown, key = { index, entry -> "${index}_${entry.time}_${entry.message.take(20)}" }) { _, entry ->
                Text(
                    text = entry.raw(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = if (entry.level == "E") {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}
