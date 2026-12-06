package com.tuanyingshi.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 轻量 Markdown 渲染：覆盖 GitHub Release 说明里常用的语法（标题、粗体/斜体、
 * 有序/无序列表、表格、链接、行内代码、代码块、引用、分隔线），避免引入额外依赖。
 *
 * 纯文本输入也能安全渲染——未命中 Markdown 语法的行按普通段落输出。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    baseStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val tableBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)

    val lines = markdown.lineSequence().toList()
    Column(modifier) {
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            when {
                line.isBlank() -> {
                    Spacer(Modifier.height(4.dp))
                    index++
                }

                // 代码块 ```
                line.trimStart().startsWith("```") -> {
                    val code = StringBuilder()
                    index++
                    while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                        code.append(lines[index]).append('\n')
                        index++
                    }
                    if (index < lines.size) index++ // 跳过结束 ```
                    Text(
                        text = code.toString().trimEnd(),
                        style = baseStyle.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(codeBackground, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                }

                // 表格：连续以 | 开头的行，第二行常为 |---|---| 分隔行
                isTableRow(line) -> {
                    val rows = ArrayList<List<String>>()
                    while (index < lines.size && isTableRow(lines[index])) {
                        if (!isTableDivider(lines[index])) rows.add(splitTableRow(lines[index]))
                        index++
                    }
                    MarkdownTable(rows, baseStyle, linkColor, tableBackground, lineColor)
                    Spacer(Modifier.height(4.dp))
                }

                // 标题 # / ## / ...
                isHeading(line) -> {
                    val level = line.takeWhile { it == '#' }.length
                    val content = line.dropWhile { it == '#' }.trim()
                    Text(
                        text = inlineMarkdown(content, linkColor),
                        style = when (level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    index++
                }

                // 无序列表
                isBullet(line) -> {
                    val items = ArrayList<String>()
                    while (index < lines.size && isBullet(lines[index])) {
                        items.add(lines[index].drop(1).trim())
                        index++
                    }
                    Column(Modifier.padding(start = 4.dp)) {
                        items.forEach { item ->
                            Text(
                                text = buildAnnotatedString {
                                    append("•  ")
                                    append(inlineMarkdown(item, linkColor))
                                },
                                style = baseStyle,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // 有序列表
                isOrderedItem(line) -> {
                    val items = ArrayList<Pair<String, String>>() // 序号 -> 内容
                    while (index < lines.size && isOrderedItem(lines[index])) {
                        val trimmed = lines[index].trimStart()
                        val dot = trimmed.indexOf('.')
                        items.add(trimmed.substring(0, dot) to trimmed.substring(dot + 1).trim())
                        index++
                    }
                    Column(Modifier.padding(start = 4.dp)) {
                        items.forEach { (number, item) ->
                            Text(
                                text = buildAnnotatedString {
                                    append("$number.  ")
                                    append(inlineMarkdown(item, linkColor))
                                },
                                style = baseStyle,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // 引用
                line.trimStart().startsWith(">") -> {
                    val quote = StringBuilder()
                    while (index < lines.size && lines[index].trimStart().startsWith(">")) {
                        if (quote.isNotEmpty()) quote.append('\n')
                        quote.append(lines[index].trimStart().removePrefix(">").trimStart())
                        index++
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(lineColor.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(quote.toString(), style = baseStyle)
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // 水平线
                isHorizontalRule(line) -> {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = lineColor)
                    index++
                }

                // 普通段落
                else -> {
                    Text(inlineMarkdown(line, linkColor), style = baseStyle)
                    index++
                }
            }
        }
    }
}

@Composable
private fun MarkdownTable(
    rows: List<List<String>>,
    style: TextStyle,
    linkColor: Color,
    background: Color,
    lineColor: Color,
) {
    if (rows.isEmpty()) return
    val columns = rows.maxOf { it.size }
    Column(
        Modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        rows.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                for (column in 0 until columns) {
                    Text(
                        text = inlineMarkdown(row.getOrNull(column).orEmpty().trim(), linkColor),
                        style = if (rowIndex == 0) style.copy(fontWeight = FontWeight.Bold) else style,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (rowIndex == 0) HorizontalDivider(color = lineColor)
        }
    }
}

/** 行内样式：**粗体**、__粗体__、*斜体*、_斜体_、`代码`、[文字](链接)。 */
private fun inlineMarkdown(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(text[i]); i++
                }
            }

            text.startsWith("__", i) -> {
                val end = text.indexOf("__", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(text[i]); i++
                }
            }

            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i]); i++
                }
            }

            text[i] == '[' -> {
                val labelEnd = text.indexOf(']', i + 1)
                if (labelEnd > i + 1 && labelEnd + 1 < text.length && text[labelEnd + 1] == '(') {
                    val urlEnd = text.indexOf(')', labelEnd + 2)
                    if (urlEnd > labelEnd + 2) {
                        val label = text.substring(i + 1, labelEnd)
                        val url = text.substring(labelEnd + 2, urlEnd)
                        withLink(LinkAnnotation.Url(url)) {
                            withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                                append(label)
                            }
                        }
                        i = urlEnd + 1
                    } else {
                        append(text[i]); i++
                    }
                } else {
                    append(text[i]); i++
                }
            }

            text[i] == '*' || text[i] == '_' -> {
                val marker = text[i]
                val end = text.indexOf(marker, i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i]); i++
                }
            }

            else -> {
                append(text[i]); i++
            }
        }
    }
}

private fun isHeading(line: String): Boolean =
    line.startsWith("#") && line.takeWhile { it == '#' }.length <= 6 &&
        line.trimStart().let { it.length > line.takeWhile { c -> c == '#' }.length && it[line.takeWhile { c -> c == '#' }.length] == ' ' }

private fun isBullet(line: String): Boolean {
    val t = line.trimStart()
    return t.length >= 2 && (t[0] == '-' || t[0] == '*' || t[0] == '+') && t[1] == ' '
}

private fun isOrderedItem(line: String): Boolean {
    val t = line.trimStart()
    val dot = t.indexOf('.')
    return dot > 0 && t.substring(0, dot).all { it.isDigit() } && dot + 1 < t.length && t[dot + 1] == ' '
}

private fun isHorizontalRule(line: String): Boolean {
    val t = line.trim().replace(" ", "")
    return t.length >= 3 && (t.all { it == '-' } || t.all { it == '*' } || t.all { it == '_' })
}

private fun isTableRow(line: String): Boolean {
    val t = line.trim()
    return t.length >= 2 && t.startsWith("|") && t.endsWith("|")
}

private fun isTableDivider(line: String): Boolean =
    line.trim().let { t -> t.all { c -> c == '|' || c == '-' || c == ':' || c.isWhitespace() } && t.contains('-') }

private fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|')
