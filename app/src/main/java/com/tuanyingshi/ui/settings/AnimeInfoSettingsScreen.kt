package com.tuanyingshi.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.tuanyingshi.util.AnimeInfoMode
import com.tuanyingshi.util.AnimeInfoPrefs
import com.tuanyingshi.util.AnimeInfoSection
import com.tuanyingshi.util.SourceHolder

/**
 * 番剧信息管理页（独立全屏，手机端由设置列表跳入）。
 * 按模块调整首页 / 排行榜 / 排期表 / 番剧详情 / 搜索 / 分类浏览的番剧信息来源；
 * 默认由播放资源提供，弹弹play 可扩充数据或作为主数据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimeInfoSettingsScreen(navController: NavController) {
    var showResetConfirm by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("番剧信息管理", color = MaterialTheme.colorScheme.onBackground) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { showResetConfirm = true }) {
                        Text("恢复默认")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { inner ->
        AnimeInfoSettingsContent(modifier = Modifier.fillMaxSize().padding(inner))
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("恢复默认设置") },
            text = { Text("将所有模块的番剧信息来源恢复为「播放资源提供」？") },
            confirmButton = {
                TextButton(onClick = {
                    AnimeInfoPrefs.resetAll()
                    showResetConfirm = false
                }) { Text("恢复默认") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 番剧信息管理内容区（供手机独立页与平板设置左右布局右侧共用，不含 TopAppBar）。
 */
@Composable
fun AnimeInfoSettingsContent(modifier: Modifier = Modifier) {
    // revision 变化即触发重组，刷新各模块选中态
    val revision by AnimeInfoPrefs.revision.collectAsStateWithLifecycle()
    val currentSourceId by SourceHolder.currentSourceIdFlow.collectAsStateWithLifecycle()
    val currentSourceName = remember(revision, currentSourceId) {
        SourceHolder.getResourceSource(currentSourceId)?.name ?: "当前播放资源"
    }
    val modes = remember(revision) { AnimeInfoPrefs.allModes() }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        text = "番剧信息来源",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "默认由当前播放资源提供番剧数据。首页 / 排行榜 / 排期表中弹弹play 仅可作主数据（不与播放资源混合）；详情页仅给播放集数补标题，不新增线路；搜索与分类浏览仅去重扩充。弹弹play 仅提供番剧信息与弹幕，视频播放仍由播放资源负责。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "当前播放资源：$currentSourceName",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        items(AnimeInfoSection.entries.size) { index ->
            val section = AnimeInfoSection.entries[index]
            val selected = modes[section] ?: AnimeInfoMode.PLAYER_RESOURCE
            SectionConfigCard(
                icon = section.icon(),
                title = section.label,
                description = section.description,
                allowedModes = section.allowedModes,
                selected = selected,
                onSelect = { AnimeInfoPrefs.setMode(section, it) },
            )
        }

        item {
            Text(
                text = "各模块只显示其支持的弹弹play 角色。调整后返回首页 / 排行榜 / 排期表 / 详情页 / 搜索页会自动刷新；「播放资源管理」中切换播放资源不影响这里的配置。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun SectionConfigCard(
    icon: ImageVector,
    title: String,
    description: String,
    allowedModes: List<AnimeInfoMode>,
    selected: AnimeInfoMode,
    onSelect: (AnimeInfoMode) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Text(
                        text = description,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (selected == AnimeInfoMode.PLAYER_RESOURCE) {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                ) {
                    Text(
                        text = selected.label,
                        color = if (selected == AnimeInfoMode.PLAYER_RESOURCE) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            allowedModes.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(mode) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selected == mode,
                        onClick = { onSelect(mode) },
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = mode.label,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = mode.summary,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

private fun AnimeInfoSection.icon(): ImageVector = when (this) {
    AnimeInfoSection.HOME -> Icons.Filled.VideoLibrary
    AnimeInfoSection.RANKING -> Icons.Filled.Star
    AnimeInfoSection.SCHEDULE -> Icons.Filled.Schedule
    AnimeInfoSection.DETAIL -> Icons.Filled.Movie
    AnimeInfoSection.SEARCH -> Icons.Filled.Search
    AnimeInfoSection.FILTER -> Icons.Filled.Tune
}
