package com.tuanyingshi.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tuanyingshi.ui.settings.PlaybackSettingsContent

/**
 * 平板端「播放设置」面板：从播放页右侧滑出竖栏（不离开播放页，画面在左侧继续可见），
 * 与「更多」面板（[com.tuanyingshi.videoplayer.PlayerMorePanel]）的 sideSheet 判定一致——
 * 播放器区域「宽 ≥ 高」或宽度 ≥ 600dp 时走右侧竖栏，否则（手机竖屏）回退为底部抽屉。
 *
 * 内容直接复用 [PlaybackSettingsContent]（navController 传 null，隐藏需要跳页的「弹幕设置」行），
 * 与手机 / 平板设置页共用同一份设置项，不会出现两边开关不一致。
 */
@Composable
fun PlayerSettingsPanel(onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // 判定「够宽」而不是「是不是平板」：平板分栏时播放器只占左侧一块，此时它仍是「宽 > 高」，
        // 应贴播放器右缘竖排；手机横屏也满足宽 > 高，同样走右侧竖栏（画面不被完全盖住）。
        // 其余（手机竖屏）回退为底部抽屉。
        val sideSheet = maxWidth >= maxHeight || maxWidth >= 600.dp
        // 右侧栏限宽 360dp 且不超过播放器宽度的 42%，保证画面不被完全盖住；
        // 同时保底 240dp，内容区足够容纳设置行。
        val panelWidth = if (sideSheet) {
            minOf(maxWidth, maxOf(240.dp, minOf(360.dp, maxWidth * 0.42f)))
        } else {
            maxWidth
        }
        val panelShape = if (sideSheet) {
            RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
        } else {
            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        }

        // 遮罩：点面板外任意位置关闭。右侧栏不压暗画面（面板是不透明的，视频在旁边继续可见），
        // 仅需承接「点空白处关闭」；底部抽屉则保留半透明压暗。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (sideSheet) Color.Transparent else Color.Black.copy(alpha = 0.48f))
                .clickable(onClick = onDismiss),
        )

        Column(
            modifier = Modifier
                .align(if (sideSheet) Alignment.CenterEnd else Alignment.BottomCenter)
                .then(if (sideSheet) Modifier.fillMaxHeight() else Modifier.fillMaxWidth())
                .width(panelWidth)
                // 先按面板形状裁剪再画背景：任何超出面板的内容一律裁掉，不会画到视频区域上方。
                .clip(panelShape)
                .background(MaterialTheme.colorScheme.surface, panelShape)
                // 吃掉点击事件，避免点面板内部时穿透到遮罩（把面板关掉）
                .clickable(enabled = false, onClick = {})
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "播放设置",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭")
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            // 设置项很多，面板内必须自带滚动（原来由全屏 Scaffold 的 Column 提供）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                PlaybackSettingsContent(navController = null)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
