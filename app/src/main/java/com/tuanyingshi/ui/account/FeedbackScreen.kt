package com.tuanyingshi.ui.account

import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.BuildConfig
import com.tuanyingshi.data.remote.backend.BackendClient
import com.tuanyingshi.data.remote.backend.FeedbackRequestDTO
import com.tuanyingshi.util.BackendPrefs
import kotlinx.coroutines.launch

/** 非后端模式展示的问卷星入口页（移动端 H5）。 */
private const val APP_FEEDBACK_URL = "https://tuanyingshi.tuxiwan.cn/app-feedback.html"

/**
 * 帮助与反馈：
 * - 开启后端模式：原生表单提交到后端 `/ops/feedback`；
 * - 未开启后端模式：内嵌 WebView 打开 [APP_FEEDBACK_URL]，由问卷星问卷承接。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackScreen(navController: NavController) {
    val backendMode by BackendPrefs.enabled.collectAsStateWithLifecycle()
    var activeWebView by remember { mutableStateOf<WebView?>(null) }

    fun navigateBack() {
        if (activeWebView?.canGoBack() == true) {
            activeWebView?.goBack()
        } else {
            navController.popBackStack()
        }
    }

    BackHandler(enabled = !backendMode) { navigateBack() }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("帮助反馈", color = MaterialTheme.colorScheme.onBackground) },
                navigationIcon = {
                    IconButton(onClick = { navigateBack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { inner ->
        if (backendMode) {
            BackendFeedbackForm(navController, inner)
        } else {
            WebViewFeedbackPage(inner, onWebViewReady = { activeWebView = it })
        }
    }
}

/** 后端模式：提交内容到后端 /ops/feedback。 */
@Composable
private fun BackendFeedbackForm(navController: NavController, inner: PaddingValues) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var content by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(inner)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text("反馈内容") },
            placeholder = { Text("请描述你遇到的问题或建议") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
        )
        OutlinedTextField(
            value = contact,
            onValueChange = { contact = it },
            label = { Text("联系方式（可选）") },
            placeholder = { Text("邮箱 / 微信，方便我们回复") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = category,
            onValueChange = { category = it },
            label = { Text("分类（可选）") },
            placeholder = { Text("如：播放问题 / 资源错误 / 功能建议") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                if (content.isBlank()) {
                    error = "反馈内容不能为空"
                    return@Button
                }
                if (BackendPrefs.apiBaseUrl.isBlank()) {
                    error = "请先配置后端地址"
                    return@Button
                }
                loading = true
                error = null
                scope.launch {
                    runCatching {
                        BackendClient.api.submitFeedback(
                            FeedbackRequestDTO(
                                content = content.trim(),
                                contact = contact.trim().ifBlank { null },
                                category = category.trim().ifBlank { null },
                                // 客户端环境：后台反馈详情的「客户端」列 = appVersion · deviceInfo
                                deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                                appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            ),
                        )
                    }.onSuccess {
                        if (it.ok) {
                            Toast.makeText(context, "已提交，感谢反馈", Toast.LENGTH_SHORT).show()
                            navController.popBackStack()
                        } else {
                            error = it.message ?: "提交失败"
                        }
                    }.onFailure { error = it.message ?: "提交失败" }
                    loading = false
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text("提交反馈")
            }
        }
    }
}

/** 非后端模式：内嵌 WebView 打开问卷页，并把当前 App 明暗模式与强调色传给 H5。 */
@Composable
private fun WebViewFeedbackPage(inner: PaddingValues, onWebViewReady: (WebView?) -> Unit) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val accentHex = String.format("#%06X", 0xFFFFFF and MaterialTheme.colorScheme.primary.toArgb())
    val url = remember(dark, accentHex) {
        Uri.parse(APP_FEEDBACK_URL).buildUpon()
            .appendQueryParameter("theme", if (dark) "dark" else "light")
            .appendQueryParameter("accent", accentHex)
            .build()
            .toString()
    }

    var progress by remember { mutableStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val webView = remember(context.applicationContext) {
        WebView(context.applicationContext).also { wv ->
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.javaScriptCanOpenWindowsAutomatically = true
            wv.settings.cacheMode = WebSettings.LOAD_DEFAULT
            wv.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    loadError = null
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        loadError = error?.description?.toString() ?: "网页加载失败，请检查网络后重试"
                    }
                }

                @Suppress("DEPRECATION")
                override fun onReceivedError(
                    view: WebView?,
                    errorCode: Int,
                    description: String?,
                    failingUrl: String?,
                ) {
                    if (android.os.Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                        loadError = description ?: "网页加载失败，请检查网络后重试"
                    }
                }
            }
            wv.webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress = newProgress
                }

                // 问卷星个别跳转会调用 window.open：直接在当前 WebView 中打开，避免无响应
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?,
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = wv
                    resultMsg.sendToTarget()
                    return true
                }
            }
        }
    }

    DisposableEffect(webView) {
        onWebViewReady(webView)
        onDispose {
            onWebViewReady(null)
            webView.stopLoading()
            webView.destroy()
        }
    }

    LaunchedEffect(url) {
        webView.loadUrl(url)
    }

    Box(modifier = Modifier.fillMaxSize().padding(inner)) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (progress in 1 until 100) {
                @Suppress("DEPRECATION")
                LinearProgressIndicator(
                    progress = progress / 100f,
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize().weight(1f),
                onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
            )
        }
        loadError?.let { msg ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "页面加载失败",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                TextButton(onClick = {
                    loadError = null
                    webView.reload()
                }) { Text("重试") }
            }
        }
    }
}
