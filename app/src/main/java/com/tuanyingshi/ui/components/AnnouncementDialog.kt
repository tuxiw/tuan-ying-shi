package com.tuanyingshi.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * 首次进入 App 的「免费说明 / 官方下载地址」公告弹窗。
 *
 * - 正文可滚动；底部「我知道了」按钮初始禁用，必须滚动到底部后才能点击关闭；
 * - 禁止点击外部关闭，必须主动阅读并确认后才能进入应用。
 */
@Suppress("DEPRECATION")
@Composable
fun AnnouncementDialog(onDismiss: () -> Unit) {
    val scrollState = rememberScrollState()
    val canClose by remember { derivedStateOf { !scrollState.canScrollForward } }
    val uriHandler = LocalUriHandler.current
    val linkColor = MaterialTheme.colorScheme.primary
    val bodyColor = MaterialTheme.colorScheme.onSurface
    val body = remember(linkColor, bodyColor) { buildAnnouncementAnnotated(linkColor, bodyColor) }

    Dialog(onDismissRequest = { /* 必须阅读到底才能关闭，禁止点外部关闭 */ }) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.82f),
        ) {
            Column(Modifier.fillMaxSize()) {
                // 标题
                Text(
                    text = "欢迎使用团影视",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(20.dp),
                )
                DividerLine()

                // 可滚动正文
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(20.dp),
                ) {
                    ClickableText(
                        text = body,
                        onClick = { offset ->
                            body.getStringAnnotations("URL", offset, offset)
                                .firstOrNull()
                                ?.let { runCatching { uriHandler.openUri(it.item) } }
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 22.sp,
                        ),
                    )
                }

                DividerLine()

                // 底部确认按钮：未滚动到底时禁用
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = onDismiss,
                        enabled = canClose,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                            // 浅色强调色下固定白字会与按钮底色糊在一起。
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (canClose) "我知道了" else "请滑动阅读至底部",
                        )
                    }
                }
            }
        }
    }
}

/** 公告正文：GitHub 主下载地址 + Gitee 国内备用地址 + 反馈链接，均可点击。 */
private fun buildAnnouncementAnnotated(linkColor: Color, bodyColor: Color): AnnotatedString {
    // GitHub 为主下载地址，Gitee 为国内备用镜像，二者内容一致。
    val githubUrl = "https://github.com/tuxiw/tuan-ying-shi"
    val giteeUrl = "https://gitee.com/tuxiw/tuan-ying-shi"
    val feedbackUrl = "https://gitee.com/tuxiw/tuan-ying-shi/issues"
    return buildAnnotatedString {
        withStyle(SpanStyle(color = bodyColor)) {
            append("嗨，欢迎来到团影视！很高兴在这里遇见你～\n")
            append("在开始使用前，花一分钟看看下面的说明，能帮你更安心、顺畅地用上我们。\n\n")
            append("【完全免费，请放心用】\n")
            append("团影视是一款完全免费的影视观看工具：没有付费会员、没有内购，也不靠收费项目盈利。看剧、下载，都不需要花一分钱。\n")
            append("只提醒一件事：只有从下面官方地址下载的，才是我们提供的免费团影视。任何要你付费、开会员才能用的同名应用，都不是我们做的，千万别付款下载。\n\n")
            append("【官方免费下载地址】\n")
            append("· 官方主站（GitHub，推荐）：")
            withLink(githubUrl, linkColor)
            append("\n· 国内备用（Gitee，主站不好打开时用）：")
            withLink(giteeUrl, linkColor, "国内备用链接")
            append("\n两个地址内容完全一样，哪个顺畅用哪个，新版本也都在这里发布。请只从官方地址下载和更新，避免从不明渠道装到收费或假冒的 App。\n\n")
            append("【意见反馈与好评】\n")
            append("· 遇到问题或有好点子，欢迎随时告诉我们：")
            withLink(feedbackUrl, linkColor, "去反馈")
            append("\n· 觉得好用，去项目主页点个 Star，就是对我们最大的鼓励：")
            withLink(githubUrl, linkColor, "去支持一下")
            append("\n\n")
            append("【内容来源说明】\n")
            append("应用内的影视数据来自第三方公开站点，仅供个人学习与体验。请在下载后 24 小时内删除，并支持正版内容。\n\n")
            append("【免责声明】\n")
            append("本应用仅作技术演示与学习交流之用，不对所展示内容的版权归属负责。使用本应用所产生的任何后果，均由使用者自行承担。")
        }
    }
}

/** 在光标位置插入一个可点击的链接（指定颜色 + 下划线），随后恢复默认样式。 */
private fun AnnotatedString.Builder.withLink(url: String, color: Color, label: String = url) {
    val id = pushStringAnnotation("URL", url)
    withStyle(SpanStyle(color = color, textDecoration = TextDecoration.Underline)) {
        append(label)
    }
    pop(id)
}

/** 公告弹窗内的细分隔线。 */
@Composable
private fun DividerLine() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)),
    )
}
