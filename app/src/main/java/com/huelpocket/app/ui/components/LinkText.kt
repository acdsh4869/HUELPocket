package com.huelpocket.app.ui.components

import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

/**
 * 一段文字里的一个可点击片段。
 *
 * 用「展示文本 + 跳转目标」两段式，**展示文本不要求长得像网址** ——
 * 有些地方要显示 `baihejiangnan`，有些要显示 `github.com/acdsh4869/HUELPocket`，
 * 都由调用方决定，组件本身不拼 URL、也不把 URL 打到屏幕上。
 */
data class LinkSpan(val text: String, val url: String)

/**
 * 一段只加粗、不可点的文字。
 *
 * 用在「扫读锚点」上：致谢名单里的 `ZZUPocket` / `择恩 Zeenzeen` / `HarmonyOS Sans`
 * 这类核心名词需要比正文重一档，否则一屏长文里根本抓不住。
 * 和 [LinkSpan] 一样属于「文本片段」，两者可以混在同一个 `segments` 列表里。
 */
data class BoldSpan(val text: String)

/**
 * 带内联链接的一段正文。
 *
 * 显示规则（全项目统一，别再各处自己拼）：
 * - **只渲染 [LinkSpan.text] / [BoldSpan.text]**，绝不把 [LinkSpan.url] 打到屏幕上；
 * - 链接部分用**主题色** + 下划线 + SemiBold —— 下划线是必需的第二重线索：
 *   GLASS 预设的 `primary` 是近白色（深色 #EAEAEA / 浅色 #1A1A1A），
 *   单靠颜色在灰玻璃主题下和正文区分不开；换成 TEAL / BLUE 等彩色预设时颜色自己就足够醒目。
 * - 加粗片段用 SemiBold、保持正文字色 —— 它只承担「扫读锚点」，不承担「可点」语义，
 *   所以不能带主题色或下划线，否则会和链接混淆。
 * - 点击任意一处命中链接字符即跳转，命中非链接字符不响应（避免整段变按钮）。
 *
 * 用 `ClickableText` 而非 `LinkAnnotation`：项目 compose-foundation 1.7.x 两者都可用，
 * 但 `ClickableText` 对「一段文本 + 一处链接」这种最简单形态更直白，也便于统一样式。
 */
@Suppress("DEPRECATION")
@Composable
fun LinkText(
    segments: List<Any>,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    linkColor: Color = MaterialTheme.colorScheme.primary,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current

    // 累积每个链接字符区间对应的 url，点击时按命中位置反查
    val linkRanges = mutableListOf<Pair<IntRange, String>>()
    val annotated = buildAnnotatedString {
        segments.forEach { seg ->
            when (seg) {
                is LinkSpan -> {
                    val start = length
                    withStyle(
                        SpanStyle(
                            color = linkColor,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ) { append(seg.text) }
                    linkRanges += start until length to seg.url
                }

                is BoldSpan -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(seg.text)
                }

                is String -> append(seg)
            }
        }
    }

    ClickableText(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
        onClick = { offset ->
            linkRanges.firstOrNull { offset in it.first }?.let {
                runCatching { uriHandler.openUri(it.second) }
                    .onFailure {
                        android.widget.Toast.makeText(
                            context,
                            "未找到可打开链接的应用",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
            }
        },
    )
}

/**
 * 单链接便捷重载：`prefix` + 链接 + `suffix`。
 *
 * 例：`LinkText("感谢 ", LinkSpan("baihejiangnan", url), " 在 UI 设计上提供的帮助。")`
 */
@Composable
fun LinkText(
    prefix: String,
    link: LinkSpan,
    suffix: String = "",
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    linkColor: Color = MaterialTheme.colorScheme.primary,
) {
    LinkText(
        segments = listOf(prefix, link, suffix),
        modifier = modifier,
        style = style,
        color = color,
        linkColor = linkColor,
    )
}
