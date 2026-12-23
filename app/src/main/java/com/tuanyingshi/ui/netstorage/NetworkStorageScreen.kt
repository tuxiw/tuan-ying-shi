package com.tuanyingshi.ui.netstorage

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.tuanyingshi.ui.components.CenteredLoading
import com.tuanyingshi.ui.components.CenteredMessage
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.util.netstorage.RemoteItem
import com.tuanyingshi.util.netstorage.RemoteStorage
import com.tuanyingshi.util.netstorage.StorageConnection
import com.tuanyingshi.util.netstorage.StorageConnections
import com.tuanyingshi.util.netstorage.StorageProtocol
import com.tuanyingshi.util.netstorage.isVideoFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 网络存储连接管理页：列出已保存的 WebDAV/SMB/FTP 连接，可新增/编辑/删除/测试/浏览。
 * 状态直接持有在 Composable（数据量小、无跨页共享需求），避免为一个设置类页面引入 ViewModel/Hilt。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkStorageScreen(navController: NavController) {
    var connections by remember { mutableStateOf(StorageConnections.all()) }
    var editing by remember { mutableStateOf<StorageConnection?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() { connections = StorageConnections.all() }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("网络存储", color = MaterialTheme.colorScheme.onBackground) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        editing = null
                        showEditor = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "新增连接")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = "连接 WebDAV / SMB / FTP 服务器，浏览并直接播放其中的视频。凭据仅保存在本机。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            if (connections.isEmpty()) {
                CenteredMessage("还没有连接，点右上角 + 添加")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(connections, key = { it.id }) { conn ->
                        ConnectionCard(
                            conn = conn,
                            onOpen = { navController.navigate(Screen.NetworkBrowser.create(conn.id)) },
                            onEdit = { editing = conn; showEditor = true },
                            onDelete = {
                                StorageConnections.delete(conn.id)
                                refresh()
                            },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        ConnectionEditorDialog(
            initial = editing,
            onDismiss = { showEditor = false },
            onSave = { conn ->
                StorageConnections.upsert(conn)
                refresh()
                showEditor = false
            },
        )
    }
}

@Composable
private fun ConnectionCard(
    conn: StorageConnection,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(conn.name.ifBlank { conn.host }, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${conn.protocol.label} · ${conn.host}:${conn.port}" +
                        if (conn.protocol == StorageProtocol.SMB && conn.share.isNotBlank()) " · ${conn.share}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Filled.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** 新增/编辑连接对话框。 */
@Composable
private fun ConnectionEditorDialog(
    initial: StorageConnection?,
    onDismiss: () -> Unit,
    onSave: (StorageConnection) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var protocol by remember { mutableStateOf(initial?.protocol ?: StorageProtocol.WEBDAV) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: StorageProtocol.WEBDAV.defaultPort).toString()) }
    var user by remember { mutableStateOf(initial?.user ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var domain by remember { mutableStateOf(initial?.domain ?: "") }
    var share by remember { mutableStateOf(initial?.share ?: "") }
    var basePath by remember { mutableStateOf(initial?.basePath ?: "") }
    var https by remember { mutableStateOf(initial?.https ?: true) }
    var showPass by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增连接" else "编辑连接") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StorageProtocol.entries.forEach { p ->
                        FilterChipCompat(
                            selected = protocol == p,
                            label = p.label,
                            onClick = {
                                protocol = p
                                port = p.defaultPort.toString()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(host, { host = it }, label = { Text("地址（域名或 IP）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(port, { port = it }, label = { Text("端口") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(user, { user = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    password, { password = it }, label = { Text("密码") }, singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showPass = !showPass }) {
                            Text(if (showPass) "隐藏" else "显示")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (protocol == StorageProtocol.SMB) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(share, { share = it }, label = { Text("共享名（如 media）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(domain, { domain = it }, label = { Text("域名/工作组（可空）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(basePath, { basePath = it }, label = { Text("起始目录（可空）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (protocol == StorageProtocol.WEBDAV) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = https, onCheckedChange = {
                            https = it
                            port = if (it) 443.toString() else 80.toString()
                        })
                        Text("使用 HTTPS")
                    }
                }
                if (message != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(message!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    testing = true
                    message = null
                    val conn = buildConn(initial, name, protocol, host, port, user, password, domain, share, basePath, https)
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { RemoteStorage.test(conn) }
                        testing = false
                        message = result.fold(
                            onSuccess = { "连接成功" },
                            onFailure = { "连接失败：${it.message ?: "未知错误"}" },
                        )
                    }
                }, enabled = !testing) { Text(if (testing) "测试中…" else "测试") }
                Button(onClick = {
                    if (host.isBlank()) { message = "请填写地址"; return@Button }
                    onSave(buildConn(initial, name, protocol, host, port, user, password, domain, share, basePath, https))
                }) { Text("保存") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun buildConn(
    initial: StorageConnection?,
    name: String, protocol: StorageProtocol, host: String, port: String,
    user: String, password: String, domain: String, share: String, basePath: String, https: Boolean,
): StorageConnection = StorageConnection(
    id = initial?.id ?: StorageConnections.newId(),
    name = name.trim(),
    protocol = protocol,
    host = host.trim(),
    port = port.trim().toIntOrNull() ?: protocol.defaultPort,
    user = user.trim(),
    password = password,
    domain = domain.trim(),
    share = share.trim(),
    basePath = basePath.trim(),
    https = https,
)

/** 轻量筛选胶囊（避免额外依赖 material3 FilterChip 的实验标记差异）。 */
@Composable
private fun FilterChipCompat(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/**
 * 远端文件浏览页：目录导航 + 视频点击播放（经本机代理 → 外部播放器）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkBrowserScreen(
    navController: NavController,
    connId: String,
    initialPath: String,
) {
    val context = LocalContext.current
    val conn = remember(connId) { StorageConnections.get(connId) }
    // 目录位置用 rememberSaveable：旋屏 / 重建后仍停留在当前远端文件夹
    var path by rememberSaveable(initialPath) { mutableStateOf(initialPath) }
    var items by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun load() {
        if (conn == null) { error = "连接不存在"; loading = false; return }
        loading = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { RemoteStorage.list(conn, path) } }
            loading = false
            result.onSuccess { items = it }
                .onFailure { error = it.message ?: "加载失败" }
        }
    }

    LaunchedEffect(connId, path) { load() }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Column {
                        Text(conn?.name ?: "网络存储", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (path.isBlank()) "/" else "/$path",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (path.isBlank()) navController.popBackStack()
                        else path = path.substringBeforeLast('/', "")
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上级")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
            when {
                conn == null -> CenteredMessage("连接不存在或已被删除")
                loading -> CenteredLoading("加载中…")
                error != null -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CenteredMessage(error!!)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { load() }) { Text("重试") }
                }
                items.isEmpty() -> CenteredMessage("此目录为空")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp),
                ) {
                    // key 带上下标兜底：远端返回的 path 偶有重复（WebDAV 重复 href / FTP 乱码同名），
                    // 单用 path 作 key 会直接抛「Key ... was already used」崩溃
                    itemsIndexed(items, key = { index, item -> "${index}_${item.path}" }) { _, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (item.isDirectory) {
                                        path = item.path
                                    } else if (isVideoFile(item.name)) {
                                        val url = com.tuanyingshi.util.netstorage.NetworkStreamProxy
                                            .register(conn, item.path, item.name)
                                        // 把当前所在文件夹作为播放页的返回目标：退出播放后回到这里，
                                        // 即使播放全屏触发旋屏重建或在深层目录进入也不会丢目录位置。
                                        navController.navigate(
                                            Screen.BarePlayer.create(
                                                uri = url,
                                                title = item.name,
                                                returnRoute = Screen.NetworkBrowser.create(conn.id, path),
                                            )
                                        )
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (item.isDirectory) Icons.Filled.Folder else Icons.Filled.VideoFile,
                                contentDescription = null,
                                tint = if (item.isDirectory) MaterialTheme.colorScheme.primary
                                       else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                if (!item.isDirectory && item.size > 0) {
                                    Text(
                                        formatSize(item.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (!item.isDirectory && isVideoFile(item.name)) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = "播放",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSize(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> String.format("%.1f KB", size / 1024.0)
    size < 1024L * 1024 * 1024 -> String.format("%.1f MB", size / (1024.0 * 1024))
    else -> String.format("%.2f GB", size / (1024.0 * 1024 * 1024))
}
