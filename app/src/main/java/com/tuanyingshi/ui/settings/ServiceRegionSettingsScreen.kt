package com.tuanyingshi.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.util.NetworkProbe
import com.tuanyingshi.util.ServiceRegion
import com.tuanyingshi.util.ServiceRegionPrefs

/**
 * 服务区域设置页（独立页面，手机端使用）。
 * 四个单选项：自动 / 中国大陆 / 海外地区 / 全球加速，选择即时保存。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceRegionSettingsScreen(navController: NavController) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("服务区域", color = MaterialTheme.colorScheme.onBackground) },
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
        ServiceRegionSettingsContent(
            navController = navController,
            inline = false,
            modifier = Modifier.fillMaxSize().padding(inner),
        )
    }
}

/** 自动探测状态：闲 / 探测中 / 完成（含探测到的区域与耗时）。 */
private sealed interface AutoDetectState {
    data object Idle : AutoDetectState
    data object Detecting : AutoDetectState
    data class Done(val region: ServiceRegion, val detail: String) : AutoDetectState
}

/**
 * 服务区域内容区（手机独立页与平板内嵌共用）。
 * - inline=false：选择后返回上一页（手机独立页）；
 * - inline=true：仅提示，不返回（平板内嵌于右侧面板）。
 */
@Composable
fun ServiceRegionSettingsContent(
    navController: NavController,
    inline: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val current by ServiceRegionPrefs.regionFlow.collectAsStateWithLifecycle()

    var detectState by remember { mutableStateOf<AutoDetectState>(AutoDetectState.Idle) }
    var detectTick by remember { mutableStateOf(0) }

    // 选中「自动」时忽略代理、强制直连探测网络位置：www.google.com/generate_204 返回 204 → 海外地区，失败 → 中国大陆。
    // 该域名在大陆被屏蔽，比 gstatic 可靠；探测的是本地网络物理位置，不受 App 内代理配置干扰。
    // 结果仅作展示，不改写用户偏好（region 仍保持 AUTO）。
    LaunchedEffect(current, detectTick) {
        if (current == ServiceRegion.AUTO) {
            detectState = AutoDetectState.Detecting
            val result = NetworkProbe.testDirect()
            val detected = if (result.reachable) ServiceRegion.OVERSEAS else ServiceRegion.MAINLAND
            detectState = AutoDetectState.Done(
                region = detected,
                detail = "${result.message}（探针 ${NetworkProbe.REGION_PROBE_URL}）",
            )
        } else {
            detectState = AutoDetectState.Idle
        }
    }

    fun onSelect(region: ServiceRegion) {
        if (region == current) return
        ServiceRegionPrefs.setRegion(region)
        if (inline) {
            Toast.makeText(context, "服务区域已切换为「${region.label}」", Toast.LENGTH_SHORT).show()
        } else {
            navController.popBackStack()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "选择服务区域，应用将按所选区域优化连接。选择「自动」时会忽略代理、直连探测当前网络位置并展示建议区域。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        ServiceRegion.entries.forEach { region ->
            RegionOptionCard(
                selected = current == region,
                title = region.label,
                desc = region.description,
                onClick = { onSelect(region) },
                trailing = if (region == ServiceRegion.AUTO && current == ServiceRegion.AUTO) {
                    { AutoDetectBadge(state = detectState, onRetry = { detectTick++ }) }
                } else {
                    null
                },
            )
        }
    }
}

/** 「自动」选项内的探测结果徽标（含重新检测入口）。 */
@Composable
private fun AutoDetectBadge(state: AutoDetectState, onRetry: () -> Unit) {
    Spacer(Modifier.width(8.dp))
    when (state) {
        AutoDetectState.Idle -> Unit
        AutoDetectState.Detecting -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.width(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
            Text("检测中…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        is AutoDetectState.Done -> Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "检测到：${state.region.label}",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
            )
            TextButton(onClick = onRetry) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "重新检测",
                    modifier = Modifier.width(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("重新检测", fontSize = 11.sp)
            }
        }
    }
}

/** 服务区域单选项卡片。 */
@Composable
private fun RegionOptionCard(
    selected: Boolean,
    title: String,
    desc: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(12.dp),
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 15.sp,
            )
            Text(
                text = desc,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
        trailing?.invoke()
    }
}
