package com.tuanyingshi.ui.ranking.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuanyingshi.ui.ranking.RankingCategory

/**
 * 排行榜分类 tab 行（项数由 [categories] 决定：常规源 = TV番组/剧场番组，Hanime1 = 里番/泡面番）。
 * 与外层 HorizontalPager 联动：点击 tab 通过 [onSelect] 触发 pager 滑动，选中态由 [selectedIndex] 决定。
 *
 * @param overImage 本行是否被 head_bg 头图覆盖。为 true 时改白色配色
 *   （未选中白 72% / 选中纯白，指示器白色）；否则选中文字与短下划线均使用主题强调色 primary，
 *   与首页分类标签行、排期表星期切换条保持一致。
 */
@Composable
fun RankingTabs(
    categories: List<RankingCategory>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    overImage: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // 图上模式：未选中白色 72%（常规模式沿用 onSurfaceVariant）
    val unselectedColor = if (overImage) {
        Color.White.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val selectedColor = if (overImage) Color.White else MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        categories.forEachIndexed { index, cat ->
            val isSelected = index == selectedIndex

            Column(
                modifier = Modifier
                    .padding(end = 18.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = cat.label,
                    fontSize = 15.sp,
                    color = if (isSelected) selectedColor else unselectedColor,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
                )
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .width(24.dp)
                            .height(3.dp)
                            .background(selectedColor, RoundedCornerShape(1.5.dp)),
                    )
                } else {
                    // 占位让选中/非选中行高一致，避免切换时整行高度跳动
                    Box(modifier = Modifier.padding(top = 4.dp).height(3.dp))
                }
            }
        }
    }
}
