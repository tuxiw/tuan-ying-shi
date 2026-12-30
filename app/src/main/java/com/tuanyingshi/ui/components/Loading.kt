package com.tuanyingshi.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import coil.compose.AsyncImagePainter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import com.tuanyingshi.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 加载动画：在项目主题色 GIF 旋转动画下方显示可选文案。
 * 用 Coil 解码 raw/loading.gif；若解码失败（极端 ROM）回退到系统圆形进度，保证始终有反馈。
 */
@Composable
fun LoadingAnimation(
    text: String? = null,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 64.dp,
) {
    val painter = rememberAsyncImagePainter(model = R.raw.loading)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (painter.state is AsyncImagePainter.State.Error) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size))
        } else {
            androidx.compose.foundation.Image(
                painter = painter,
                contentDescription = text ?: "加载中",
                modifier = Modifier.size(size),
            )
        }
        if (!text.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 满屏居中的加载动画，替换原先的「加载中/搜索中…」纯文字。 */
@Composable
fun CenteredLoading(
    text: String? = null,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        LoadingAnimation(text = text)
    }
}

/**
 * 骨架闪烁块：用渐变扫光模拟内容加载中的占位，用于「页面先进入、部分 UI 显示加载动画」的场景。
 * 颜色随当前主题自适应（浅色/深色都可读）。
 */
@Composable
fun ShimmerBlock(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(8.dp),
) {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Restart),
        label = "shimmerX",
    )
    val brush = Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x.value - 0.4f, x.value - 0.4f),
        end = Offset(x.value + 0.4f, x.value + 0.4f),
    )
    Box(modifier = modifier.clip(shape).background(brush))
}

/** 居中圆形进度 + 文案，作为某块区域（如视频区）的局部加载动画。 */
@Composable
fun LoadingIndicator(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        LoadingAnimation(text = text, size = 72.dp)
    }
}

/** 选集区局部加载：圆形进度 + 文案 + 底部一排骨架占位，表达「选集正在加载」。 */
@Composable
fun EpisodesLoading(
    text: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 4.dp),
        ) {
            LoadingAnimation(size = 32.dp)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(4) {
                ShimmerBlock(
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(8.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(4) {
                ShimmerBlock(
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(8.dp),
                )
            }
        }
    }
}

/**
 * 详情/播放页信息面板骨架：与详情页真实布局一致的加载占位。
 * 平板采用限宽居中 + 38/62 双栏（左封面 / 播放 / 元信息 / 标签，右简介 / 资源 / 操作 / 选集），
 * 手机保持单栏竖滑，避免骨架与实内容切换时跳版。
 */
@Composable
fun DetailInfoSkeleton(
    modifier: Modifier = Modifier,
    tablet: Boolean = false,
) {
    if (tablet) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = maxContentWidth)
                    .verticalScroll(rememberScrollState()),
            ) {
                // 氛围背景 + 年份/类型/状态标签占位
                ShimmerBlock(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    shape = RoundedCornerShape(0.dp),
                )
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(3) {
                        ShimmerBlock(
                            modifier = Modifier.width(if (it == 0) 64.dp else 52.dp).height(22.dp),
                            shape = RoundedCornerShape(8.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    // 左栏 38%：封面 + 播放按钮 + 元信息 + 标签
                    Column(modifier = Modifier.weight(0.38f)) {
                        ShimmerBlock(
                            modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f),
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth().height(42.dp), shape = RoundedCornerShape(8.dp))
                        Spacer(Modifier.height(6.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth().height(36.dp), shape = RoundedCornerShape(8.dp))
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(4) {
                                Column(modifier = Modifier.weight(1f)) {
                                    ShimmerBlock(modifier = Modifier.fillMaxWidth().height(12.dp))
                                    Spacer(Modifier.height(4.dp))
                                    ShimmerBlock(modifier = Modifier.fillMaxWidth().height(16.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.4f).height(16.dp))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(3) {
                                ShimmerBlock(
                                    modifier = Modifier.width(52.dp).height(24.dp),
                                    shape = RoundedCornerShape(14.dp),
                                )
                            }
                        }
                    }
                    // 右栏 62%：简介 + 播放资源 + 操作栏 + 选集
                    Column(modifier = Modifier.weight(0.62f)) {
                        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.2f).height(18.dp))
                        Spacer(Modifier.height(10.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth().height(96.dp))
                        Spacer(Modifier.height(16.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(12.dp))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(5) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    ShimmerBlock(modifier = Modifier.size(24.dp), shape = RoundedCornerShape(6.dp))
                                    Spacer(Modifier.height(4.dp))
                                    ShimmerBlock(modifier = Modifier.fillMaxWidth(0.7f).height(12.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.2f).height(20.dp))
                        Spacer(Modifier.height(12.dp))
                        repeat(3) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                repeat(4) {
                                    ShimmerBlock(
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        shape = RoundedCornerShape(22.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
            }
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            // 顶部标题 + 标签骨架
            ShimmerBlock(modifier = Modifier.fillMaxWidth(0.75f).height(24.dp).padding(horizontal = 16.dp))
            Spacer(Modifier.height(8.dp))
            ShimmerBlock(modifier = Modifier.fillMaxWidth(0.45f).height(16.dp).padding(horizontal = 16.dp))
            Spacer(Modifier.height(14.dp))
            // 左图右信息骨架（与详情页实际布局一致）
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.width(112.dp)) {
                    ShimmerBlock(modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f), shape = RoundedCornerShape(12.dp))
                    Spacer(Modifier.height(10.dp))
                    ShimmerBlock(modifier = Modifier.fillMaxWidth().height(100.dp), shape = RoundedCornerShape(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    ShimmerBlock(modifier = Modifier.fillMaxWidth(0.25f).height(16.dp))
                    Spacer(Modifier.height(8.dp))
                    ShimmerBlock(modifier = Modifier.fillMaxWidth().height(100.dp))
                    Spacer(Modifier.height(12.dp))
                    ShimmerBlock(modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(12.dp))
                }
            }
            Spacer(Modifier.height(20.dp))
            ShimmerBlock(modifier = Modifier.fillMaxWidth(0.25f).height(20.dp).padding(horizontal = 16.dp))
            Spacer(Modifier.height(10.dp))
            repeat(2) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(4) {
                        ShimmerBlock(modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(8.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** 播放页信息面板骨架：标题/元信息/简介 + 一排选集占位。元数据未到时「先进页面」显示。 */
@Composable
fun PlayerInfoSkeleton(modifier: Modifier = Modifier) {
    Column(modifier.padding(16.dp)) {
        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.7f).height(24.dp))
        Spacer(Modifier.height(10.dp))
        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.4f).height(16.dp))
        Spacer(Modifier.height(14.dp))
        ShimmerBlock(modifier = Modifier.fillMaxWidth().height(80.dp))
        Spacer(Modifier.height(20.dp))
        ShimmerBlock(modifier = Modifier.fillMaxWidth(0.3f).height(18.dp))
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(8) {
                ShimmerBlock(modifier = Modifier.width(72.dp).height(40.dp), shape = RoundedCornerShape(8.dp))
            }
        }
    }
}
