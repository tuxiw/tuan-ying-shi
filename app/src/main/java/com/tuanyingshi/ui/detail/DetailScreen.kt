package com.tuanyingshi.ui.detail

import android.Manifest
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.tuanyingshi.ui.components.CenteredMessage
import com.tuanyingshi.ui.components.DetailInfoSkeleton
import com.tuanyingshi.ui.components.EpisodesLoading
import com.tuanyingshi.ui.components.ExpandableText
import com.tuanyingshi.ui.components.MediaSourceSheet
import com.tuanyingshi.ui.components.EpisodeGrid
import com.tuanyingshi.ui.components.SourceSwitchCard
import com.tuanyingshi.ui.components.isTablet
import com.tuanyingshi.ui.components.maxContentWidth
import com.tuanyingshi.ui.detail.hanime1.Hanime1DetailContent
import com.tuanyingshi.domain.model.AnimeDetail
import com.tuanyingshi.domain.model.Episode
import com.tuanyingshi.ui.components.LocalUserStatusRepository
import com.tuanyingshi.ui.components.NsfwBlockedScaffold
import com.tuanyingshi.ui.detail.DownloadSheet
import com.tuanyingshi.ui.download.DownloadViewModel
import com.tuanyingshi.ui.navigation.Screen
import com.tuanyingshi.util.ContentPrefs
import com.tuanyingshi.ui.components.effectiveDetailColumns
import com.tuanyingshi.util.NotifPrefs
import com.tuanyingshi.util.isNsfw
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    navController: NavController,
    detailUrl: String,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val episodes by viewModel.episodes.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val channelNames by viewModel.channelNames.collectAsStateWithLifecycle()
    val selectedChannel by viewModel.selectedChannel.collectAsStateWithLifecycle()
    val sourceName by viewModel.sourceName.collectAsStateWithLifecycle()
    val iconUrl by viewModel.iconUrl.collectAsStateWithLifecycle()
    // 当前生效数据源 id：播放页导航带上它，保证两页按同一个源解析
    val currentSourceId by viewModel.currentSourceId.collectAsStateWithLifecycle()
    val selectedSourceDetailUrl by viewModel.selectedSourceDetailUrl.collectAsStateWithLifecycle()
    val sourceCandidates by viewModel.sourceCandidates.collectAsStateWithLifecycle()
    val queryStates by viewModel.queryStates.collectAsStateWithLifecycle()
    val queriedCount by viewModel.queriedCount.collectAsStateWithLifecycle()
    val queryTotal by viewModel.queryTotal.collectAsStateWithLifecycle()
    val channelsLoading by viewModel.channelsLoading.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isFavorite.collectAsStateWithLifecycle()
    val userRating by viewModel.userRating.collectAsStateWithLifecycle()
    val actionMessage by viewModel.message.collectAsStateWithLifecycle()
    val lastWatched by viewModel.lastWatched.collectAsStateWithLifecycle()
    // 布局设置中的详情页列表列数：自适应开启时按屏幕宽度实时算，否则用手动值（2-6，默认 3）
    val detailColumns = effectiveDetailColumns()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 评分 / 报错的后端结果统一用 Snackbar 反馈；展示后清空，保证同样的文案下次还能再弹
    LaunchedEffect(actionMessage) {
        actionMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    // 「番剧信息管理」调整详情来源后，按当前番剧重新拉取详情与选集
    val infoRevision by viewModel.infoRevision.collectAsStateWithLifecycle()
    LaunchedEffect(infoRevision) { viewModel.refreshIfInfoChanged() }

    val downloadViewModel: DownloadViewModel = hiltViewModel()
    val context = LocalContext.current
    val online by com.tuanyingshi.util.NetworkMonitor.isOnline.collectAsStateWithLifecycle()
    // 抛弃状态（通过 CompositionLocal 注入的仓储；未注入则恒为 false，不显示抛弃入口）
    val userStatusRepo = LocalUserStatusRepository.current
    val isAbandoned by (userStatusRepo?.observeAbandoned(detailUrl) ?: flowOf(false))
        .collectAsStateWithLifecycle(initialValue = false)
    // 通知权限请求（Android 13+ 需要运行时授权才能显示下载进度通知）
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 授权结果不阻塞下载；未授权则下载通知不显示 */ }

    var showRating by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    var showSourceSheet by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    actionColor = MaterialTheme.colorScheme.primary,
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        detail?.title ?: "详情",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                // 抛弃 / 取消抛弃（长按列表卡片亦可触发，此处提供明确的顶栏入口）
                actions = {
                    if (userStatusRepo != null) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    if (isAbandoned) {
                                        userStatusRepo.removeAbandoned(detailUrl)
                                    } else {
                                        userStatusRepo.setAbandoned(
                                            detailUrl = detailUrl,
                                            title = detail?.title ?: "",
                                            imgUrl = detail?.img ?: "",
                                        )
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = if (isAbandoned) "取消抛弃" else "抛弃",
                                tint = if (isAbandoned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                // 顶栏底色与正文统一为 background，消除 surface 浅色带
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                windowInsets = WindowInsets(0),
            )
        }
    ) { inner ->
        // Hanime1 主数据源：整页切换到 Han1meViewer 风格详情（横版封面 / 标签 / 系列 / 推荐）。
        if (com.tuanyingshi.util.SourceHolder.currentSourceMode == com.tuanyingshi.util.SourceMode.Hanime1) {
            Hanime1DetailContent(
                navController = navController,
                detailUrl = detailUrl,
                modifier = Modifier.padding(inner),
            )
            return@Scaffold
        }
        val anime = detail
        if (anime == null) {
            if (!online) {
                CenteredMessage(
                    "离线模式：无法联网加载，请前往「我的下载」观看已下载内容",
                    Modifier.fillMaxSize().padding(inner),
                )
            } else {
                // 元数据未到：先渲染页面骨架（带加载动画），用户「先进页面」而非整页阻塞
                DetailInfoSkeleton(
                    modifier = Modifier.fillMaxSize().padding(inner),
                    tablet = isTablet(),
                )
            }
            return@Scaffold
        }
        // NSFW 直达屏蔽：开启屏蔽且番剧命中 NSFW 标签时，不展示任何内容（含封面/选集/播放入口）
        if (ContentPrefs.isNsfwBlocked() && isNsfw(anime.tags)) {
            NsfwBlockedScaffold(navController = navController)
            return@Scaffold
        }
        // 参考「霓虹紫境」详情页：顶部标题与状态标签 + 左封面右信息，播放资源 / 操作栏 / 选集通栏。
        val tablet = isTablet()
        val continueEpisode = lastWatched?.lastEpisodeUrl?.let { url ->
            episodes.find { it.url == url }
        } ?: episodes.firstOrNull()
        var metaExpanded by remember { mutableStateOf(false) }

        val playEpisode: (Episode) -> Unit = { ep ->
            navController.navigate(Screen.Player.create(detailUrl, ep.url, currentSourceId, selectedSourceDetailUrl))
        }
        val markWatched: () -> Unit = {
            scope.launch { snackbarHostState.showSnackbar("已标记为已看") }
        }
        val openSourceSheet: () -> Unit = {
            viewModel.loadSourceCandidates()
            showSourceSheet = true
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = if (tablet) Alignment.TopCenter else Alignment.TopStart,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = maxContentWidth),
            ) {
                // 平板单屏适配：按可用高度收紧氛围背景 / 封面 / 简介行数，
                // 「封面 + 简介 + 播放资源 + 操作栏 + 选集」整页一屏可见；
                // 仅当标签或选集过多时才在各自区块内部滚动，不再整页上下滚动。
                val availableHeight = maxHeight
                val compactTablet = availableHeight < 720.dp

                // 播放资源 / 操作栏 / 选集：手机通栏，平板置于右栏；两处共用同一份实现
                val lowerSections: @Composable (Modifier) -> Unit = { sectionModifier ->
                    Column(modifier = sectionModifier) {
                        Spacer(Modifier.height(6.dp))
                        SourceSwitchCard(
                            sourceName = sourceName,
                            iconUrl = iconUrl,
                            onClick = openSourceSheet,
                        )
                        Spacer(Modifier.height(8.dp))
                        DetailActionBar(
                            userRating = userRating,
                            isFavorite = isFavorite,
                            onRating = { showRating = true },
                            onFavorite = viewModel::toggleFavorite,
                            onDownload = { showDownloadSheet = true },
                            onReport = { showReport = true },
                            onSource = openSourceSheet,
                        )
                        Spacer(Modifier.height(6.dp))
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                "选集",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            val epCount = if (anime.totalEpisodes > 0) anime.totalEpisodes else episodes.size
                            if (epCount > 0) {
                                Text(
                                    "共 $epCount 话",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (channels.size > 1) {
                            ChannelTabs(
                                names = channelNames,
                                selected = selectedChannel,
                                onSelect = viewModel::selectChannel,
                                horizontalPadding = 0.dp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (channelsLoading && episodes.isEmpty()) {
                            // 选集（CSS 线路）后台补全中：仅此区域显示加载动画，其余元数据已真实显示
                            EpisodesLoading(
                                "选集加载中…",
                                modifier = Modifier.padding(vertical = 10.dp),
                                horizontalPadding = 0.dp,
                            )
                        } else {
                            EpisodeGrid(
                                episodes = episodes,
                                columns = detailColumns,
                                // 上次看到的一集高亮（与播放页当前集高亮同款）
                                currentEpisodeUrl = lastWatched?.lastEpisodeUrl,
                                onPlay = playEpisode,
                            )
                        }
                    }
                }

                if (tablet) {
                    // 平板：限宽居中 + 38/62 双栏，左栏封面 / 播放 / 元信息 / 标签，右栏简介 / 资源 / 操作 / 选集
                    Column(Modifier.fillMaxSize()) {
                        // 顶部淡化封面氛围背景，标签浮在其上；紧凑横屏压低高度把空间让给选集
                        val bannerHeight = if (compactTablet) 44.dp else 140.dp
                        Box(Modifier.fillMaxWidth()) {
                            AsyncImage(
                                model = anime.img,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().height(bannerHeight).alpha(0.16f),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(bannerHeight)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, MaterialTheme.colorScheme.background),
                                            startY = 30f,
                                        ),
                                    ),
                            )
                            // 标题由顶部 TopAppBar 展示，此处不再重复；仅保留年份 / 类型 / 状态标签
                            DetailHeaderChips(
                                anime = anime,
                                modifier = Modifier.padding(
                                    horizontal = 20.dp,
                                    vertical = if (compactTablet) 6.dp else 10.dp,
                                ),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(0.38f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    // 封面高度随可用高度收缩，宽度按 3:4 反推，不改裁切比例
                                    val coverHeight = (availableHeight * 0.50f)
                                        .coerceIn(130.dp, 300.dp)
                                    val coverWidth = (coverHeight * 0.75f).coerceAtMost(maxWidth)
                                    Box(
                                        modifier = Modifier
                                            .width(coverWidth)
                                            .height(coverHeight)
                                            .clip(RoundedCornerShape(16.dp)),
                                    ) {
                                        AsyncImage(
                                            model = anime.img,
                                            contentDescription = anime.title,
                                            modifier = Modifier.fillMaxWidth(),
                                            contentScale = ContentScale.Crop,
                                        )
                                        if (continueEpisode != null) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(12.dp)
                                                    .size(52.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(MaterialTheme.colorScheme.primary)
                                                    .clickable { playEpisode(continueEpisode) },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.PlayArrow,
                                                    contentDescription = "继续观看",
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(28.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                DetailPlayButtons(
                                    continueEpisode = continueEpisode,
                                    horizontal = true,
                                    onPlay = playEpisode,
                                    onMarkWatched = markWatched,
                                )
                                Spacer(Modifier.height(10.dp))
                                DetailMetaStrip(anime = anime)
                                Spacer(Modifier.height(10.dp))
                                // 标签过多时仅在本区块内部滚动，不把整页撑出屏幕
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                ) {
                                    DetailTagSection(anime.tags)
                                }
                            }
                            Column(modifier = Modifier.weight(0.62f)) {
                                DetailSectionLabel("简介")
                                ExpandableText(
                                    text = anime.desc.ifBlank { "暂无简介" },
                                    modifier = Modifier.fillMaxWidth(),
                                    collapsedMaxLines = if (compactTablet) 3 else 8,
                                    expandLabel = "展开全文 ∨",
                                    collapseLabel = "收起 ∧",
                                )
                                lowerSections(
                                    Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }
                } else {
                    // 手机：左栏封面 + 概要信息卡 + 播放按钮，右栏简介 + 标签
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        // 标题由顶部 TopAppBar 展示，此处不再重复；仅保留年份 / 类型 / 状态标签
                        DetailHeaderChips(
                            anime = anime,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.width(112.dp)) {
                                AsyncImage(
                                    model = anime.img,
                                    contentDescription = anime.title,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(3f / 4f)
                                        .clip(RoundedCornerShape(12.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                                Spacer(Modifier.height(8.dp))
                                DetailMetaCard(
                                    anime = anime,
                                    expanded = metaExpanded,
                                    onToggleExpand = { metaExpanded = !metaExpanded },
                                )
                                Spacer(Modifier.height(8.dp))
                                DetailPlayButtons(
                                    continueEpisode = continueEpisode,
                                    horizontal = false,
                                    onPlay = playEpisode,
                                    onMarkWatched = markWatched,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                DetailSectionLabel("简介")
                                ExpandableText(
                                    text = anime.desc.ifBlank { "暂无简介" },
                                    modifier = Modifier.fillMaxWidth(),
                                    collapsedMaxLines = 7,
                                    expandLabel = "展开全文 ∨",
                                    collapseLabel = "收起 ∧",
                                )
                                Spacer(Modifier.height(12.dp))
                                DetailTagSection(anime.tags)
                            }
                        }
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            lowerSections(Modifier.fillMaxWidth())
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    // 评分对话框
    if (showRating) {
        var ratingInput by remember(showRating) { mutableStateOf(userRating?.toInt() ?: 0) }
        AlertDialog(
            onDismissRequest = { showRating = false },
            title = { Text("为《${detail?.title ?: ""}》评分") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    StarRatingRow(rating = ratingInput, onRatingChanged = { ratingInput = it })
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (ratingInput > 0) "您选择了 $ratingInput 星" else "点击星星选择评分",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (ratingInput > 0) viewModel.setUserRating(ratingInput.toFloat())
                    showRating = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showRating = false }) { Text("取消") }
            },
        )
    }

    // 报错对话框
    if (showReport) {
        val reportOptions = listOf("播放卡顿/无法播放", "资源失效/链接错误", "剧情信息有误", "其他")
        var selected by remember(showReport) { mutableStateOf(reportOptions[0]) }
        AlertDialog(
            onDismissRequest = { showReport = false },
            title = { Text("反馈问题") },
            text = {
                Column {
                    Text("请选择问题类型：", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    reportOptions.forEach { opt ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { selected = opt }
                                .padding(4.dp),
                        ) {
                            RadioButton(selected = selected == opt, onClick = { selected = opt })
                            Text(opt, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.submitReport(selected)
                    showReport = false
                }) { Text("提交") }
            },
            dismissButton = {
                TextButton(onClick = { showReport = false }) { Text("取消") }
            },
        )
    }

    if (showDownloadSheet) {
        DownloadSheet(
            episodes = episodes,
            onDismiss = { showDownloadSheet = false },
            onConfirm = { selected ->
                // Android 13+：若开启下载通知且尚未授权，则请求 POST_NOTIFICATIONS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && NotifPrefs.isDownloadNotificationEnabled()
                    && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                downloadViewModel.enqueue(detail?.title ?: "", selected, detailUrl, detail?.img ?: "")
                showDownloadSheet = false
                scope.launch {
                    snackbarHostState.showSnackbar("已加入下载队列（${selected.size}）")
                }
            },
        )
    }

    if (showSourceSheet) {
        MediaSourceSheet(
            candidates = sourceCandidates,
            currentSourceId = currentSourceId,
            currentChannelIndex = selectedChannel,
            queryStates = queryStates,
            queriedCount = queriedCount,
            queryTotal = queryTotal,
            searchTitle = viewModel.currentSearchTitle(),
            onSelect = { candidate, line ->
                viewModel.selectDetailSource(candidate, line)
                showSourceSheet = false
            },
            onRequery = { title, aliases ->
                viewModel.loadSourceCandidates(titleOverride = title, aliases = aliases, force = true)
            },
            onRefresh = { viewModel.loadSourceCandidates(force = true) },
            onDismiss = { showSourceSheet = false },
        )
    }
}


@Composable
private fun DetailActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(4.dp, 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 顶部标题下方的年份 / 类型 / 状态胶囊标签（年份高亮，参考详情页设计稿）。 */
@Composable
private fun DetailHeaderChips(anime: AnimeDetail, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (anime.year > 0) DetailMetaChip("${anime.year}年", highlighted = true)
        DetailMetaChip(anime.type.label)
        DetailMetaChip(anime.status.label)
    }
}

/** 手机左栏概要信息卡：标签在左、值右对齐，「查看详细信息」可展开更多条目。 */
@Composable
private fun DetailMetaCard(
    anime: AnimeDetail,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val rows = buildList {
        val epCount = if (anime.totalEpisodes > 0) anime.totalEpisodes else anime.episodes.size
        if (epCount > 0) add("话数" to "${epCount}话")
        if (anime.rating > 0) add("评分" to "%.1f".format(anime.rating))
        add("状态" to anime.status.label)
        if (anime.year > 0) add("年份" to "${anime.year}年")
        if (expanded) {
            add("地区" to anime.region.label)
            add("类型" to anime.type.label)
            if (anime.latestEpisodeLabel.isNotBlank()) add("更新" to anime.latestEpisodeLabel)
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            rows.forEach { (label, value) -> DetailMetaRow(label, value) }
            Row(
                modifier = Modifier
                    .clickable(onClick = onToggleExpand)
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded) "收起详细信息" else "查看详细信息",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(34.dp),
            maxLines = 1,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 平板右栏横向信息条：话数 / 评分 / 状态 / 年份（标签在上、数值在下）。 */
@Composable
private fun DetailMetaStrip(anime: AnimeDetail, modifier: Modifier = Modifier) {
    val epCount = if (anime.totalEpisodes > 0) anime.totalEpisodes else anime.episodes.size
    val items = listOf(
        "话数" to if (epCount > 0) "${epCount}话" else "-",
        "评分" to if (anime.rating > 0) "%.1f".format(anime.rating) else "-",
        "状态" to anime.status.label,
        "年份" to if (anime.year > 0) "${anime.year}年" else "-",
    )
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items.forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 继续观看 / 已看按钮组：手机竖排于左栏，平板可横排或竖排于右栏。 */
@Composable
private fun DetailPlayButtons(
    continueEpisode: Episode?,
    horizontal: Boolean,
    onPlay: (Episode) -> Unit,
    onMarkWatched: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playContent: @Composable RowScope.() -> Unit = {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            if (continueEpisode != null) "继续观看" else "暂无选集",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (horizontal) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { continueEpisode?.let(onPlay) },
                enabled = continueEpisode != null,
                modifier = Modifier.weight(1.4f).height(42.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                content = playContent,
            )
            OutlinedButton(
                onClick = onMarkWatched,
                modifier = Modifier.weight(1f).height(42.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.Filled.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("已看", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    } else {
        Column(modifier) {
            Button(
                onClick = { continueEpisode?.let(onPlay) },
                enabled = continueEpisode != null,
                modifier = Modifier.fillMaxWidth().height(40.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                content = playContent,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onMarkWatched,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Icon(Icons.Filled.BookmarkBorder, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("已看", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/** 标签区块：标题带数量，胶囊流式排布。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailTagSection(tags: List<String>, modifier: Modifier = Modifier) {
    if (tags.isEmpty()) return
    Column(modifier) {
        DetailSectionLabel("标签 (${tags.size})")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tags.forEach { tag -> DetailTagChip(tag) }
        }
    }
}

/** 通栏操作栏：评分 / 收藏 / 下载 / 报错 / 换源。 */
@Composable
private fun DetailActionBar(
    userRating: Float?,
    isFavorite: Boolean,
    onRating: () -> Unit,
    onFavorite: () -> Unit,
    onDownload: () -> Unit,
    onReport: () -> Unit,
    onSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        DetailActionItem(
            icon = if (userRating != null) Icons.Filled.Star else Icons.Filled.StarBorder,
            label = userRating?.let { "我评 %.1f".format(it) } ?: "评分",
            tint = if (userRating != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = onRating,
            modifier = Modifier.weight(1f),
        )
        DetailActionItem(
            icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            label = if (isFavorite) "已收藏" else "收藏",
            tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = onFavorite,
            modifier = Modifier.weight(1f),
        )
        DetailActionItem(
            icon = Icons.Filled.Download,
            label = "下载",
            onClick = onDownload,
            modifier = Modifier.weight(1f),
        )
        DetailActionItem(
            icon = Icons.Filled.Report,
            label = "报错",
            onClick = onReport,
            modifier = Modifier.weight(1f),
        )
        DetailActionItem(
            icon = Icons.Filled.Language,
            label = "换源",
            onClick = onSource,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 带竖线装饰的分区标题（如「| 简介」「| 标签 (26)」）。 */
@Composable
private fun DetailSectionLabel(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = 6.dp),
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 15.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DetailMetaChip(text: String, highlighted: Boolean = false) {
    val container = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val content = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(8.dp), color = container) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailTagChip(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun StarRatingRow(
    rating: Int,
    onRatingChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.Center) {
        for (i in 1..5) {
            IconButton(onClick = { onRatingChanged(i) }) {
                Icon(
                    imageVector = if (i <= rating) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = "$i 星",
                    tint = if (i <= rating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 详情页 / 播放器通用：多线路切换 Tab（线路数 > 1 时显示）。 */
@Composable
fun ChannelTabs(
    names: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    LazyRow(
        modifier = modifier.padding(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(names, key = { index, _ -> index }) { index, name ->
            val isSelected = index == selected
            Box(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable { onSelect(index) }
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.shapes.small,
                    )
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    name,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * 数据源快捷卡片已上移到 `ui/components/SourceSwitchCard.kt`（播放页换源入口共用同一组件）。
 */

