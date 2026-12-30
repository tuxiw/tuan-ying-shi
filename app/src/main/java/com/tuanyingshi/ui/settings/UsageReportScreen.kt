package com.tuanyingshi.ui.settings

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.util.UsageReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 使用报告页：聚合本机数据 → 生成二维码 → 用另一台设备 / 浏览器扫码打开报告网站分析。
 *
 * 二维码内容是一个指向报告网站的链接，数据以 base64url 编码放在 URL 的 `#d=` 片段中，
 * 网站端仅在本机浏览器解析，不上传服务器。隐私与协议见 [UsageReport]。
 *
 * 布局：手机端默认直接展示内嵌报告网页，二维码默认收起，可展开查看 / 分享；
 * 平板（sw>=600dp）左右分栏——左侧二维码，右侧内嵌 WebView 直接打开同一份报告链接。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageReportScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var report by remember { mutableStateOf<UsageReport.Report?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showData by remember { mutableStateOf(false) }
    var qrExpanded by remember { mutableStateOf(false) }

    suspend fun refresh() {
        loading = true
        error = null
        val r = withContext(Dispatchers.IO) { runCatching { UsageReport.build(context) } }
        r.onSuccess { rep ->
            val bmp = withContext(Dispatchers.IO) { runCatching { UsageReport.qrBitmap(rep.shareUrl) } }
            bmp.onSuccess { report = rep; qrBitmap = it }
            bmp.onFailure { error = "二维码生成失败：${it.message}" }
        }.onFailure { error = "数据采集失败：${it.message}" }
        loading = false
    }

    LaunchedEffect(Unit) { refresh() }

    val tablet = isTablet()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("我的使用报告", color = MaterialTheme.colorScheme.onBackground) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        if (tablet) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ReportQrContent(
                        qrBitmap = qrBitmap,
                        loading = loading,
                        error = error,
                        qrSize = 200.dp,
                        onShare = { shareReport(context, report) },
                        onShowData = { showData = true },
                        onRefresh = { scope.launch { refresh() } },
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val url = report?.shareUrl
                    if (url != null) {
                        ReportPreviewPanel(url = url)
                    } else {
                        ReportPreviewPlaceholder(error = error, onRetry = { scope.launch { refresh() } })
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "扫码分享报告",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { qrExpanded = !qrExpanded }) {
                        Text(if (qrExpanded) "收起二维码" else "展开二维码")
                    }
                }
                if (qrExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ReportQrContent(
                            qrBitmap = qrBitmap,
                            loading = loading,
                            error = error,
                            qrSize = 220.dp,
                            onShare = { shareReport(context, report) },
                            onShowData = { showData = true },
                            onRefresh = { scope.launch { refresh() } },
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val url = report?.shareUrl
                    if (url != null) {
                        ReportPreviewPanel(url = url, title = "观影报告", horizontalPadding = 0.dp)
                    } else {
                        ReportPreviewPlaceholder(error = error, onRetry = { scope.launch { refresh() } })
                    }
                }
            }
        }
    }

    if (showData && report != null) {
        AlertDialog(
            onDismissRequest = { showData = false },
            title = { Text("报告数据（JSON）") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(report!!.json.toString(2), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showData = false }) { Text("关闭") } },
        )
    }
}

/** 二维码面板内容：标题 + 二维码 + 操作按钮 + 说明（平板左侧常驻，手机可展开）。 */
@Composable
private fun ReportQrContent(
    qrBitmap: Bitmap?,
    loading: Boolean,
    error: String?,
    qrSize: Dp,
    onShare: () -> Unit,
    onShowData: () -> Unit,
    onRefresh: () -> Unit,
) {
    Text(
        text = "扫码查看你的专属观影报告",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = "用另一台手机的相机或浏览器扫描下方二维码，即可打开报告网页，查看观影行为、内容偏好、库藏与使用习惯。数据仅在本机浏览器解析，不会上传。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(20.dp))

    when {
        loading -> {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text("正在整理你的数据…", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error != null -> {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()) {
                Text(error, modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRefresh) { Text("重试") }
        }
        qrBitmap != null -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "使用报告二维码",
                        modifier = Modifier.size(qrSize),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("扫码打开报告", color = Color(0xFF0B0F1A),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) { Text("分享链接") }
                OutlinedButton(onClick = onShowData, modifier = Modifier.weight(1f)) { Text("查看数据") }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                Text("刷新二维码")
            }
        }
    }

    Spacer(Modifier.height(20.dp))
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("说明", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "• 报告包含观看时长、活跃时段、内容偏好、库藏数量与设置习惯等聚合统计。\n" +
                "• 数据以编码形式附在链接中，仅统计数值，不含具体播放地址或账号信息。\n" +
                "• 需要能访问互联网才能打开报告网站；链接可长期保存，扫码时数据为生成当时的快照。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 报告尚未生成或生成失败时的占位（加载中 / 错误）。 */
@Composable
private fun ReportPreviewPlaceholder(error: String?, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (error != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(16.dp),
            ) {
                Text(error, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRetry) { Text("重试") }
            }
        } else {
            CircularProgressIndicator()
        }
    }
}

/** 内嵌 WebView 直接打开报告链接，带加载进度与刷新/浏览器打开操作。 */
@Composable
private fun ReportPreviewPanel(
    url: String,
    title: String = "报告预览",
    horizontalPadding: Dp = 12.dp,
) {
    val context = LocalContext.current
    var progress by remember { mutableStateOf(0) }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true // 网站靠 JS 解析 #d= 片段
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress = newProgress
                }
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    LaunchedEffect(url) {
        // 刷新后若只有 #d= 片段变化，loadUrl 对同文档只做锚点跳转、不会重跑页面脚本，
        // 先置空文档强制重新加载，确保新数据被解析渲染。
        webView.loadUrl("about:blank")
        webView.loadUrl(url)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { webView.reload() }) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新网页")
            }
            TextButton(onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }) { Text("浏览器打开") }
        }
        if (progress in 1 until 100) {
            LinearProgressIndicator(
                progress = progress / 100f,
                modifier = Modifier.fillMaxWidth().height(3.dp),
            )
        }
        Card(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
            )
        }
    }
}

private fun shareReport(context: Context, report: UsageReport.Report?) {
    val url = report?.shareUrl ?: return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(intent, "分享报告链接"))
}
