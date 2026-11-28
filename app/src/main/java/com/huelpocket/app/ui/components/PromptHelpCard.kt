package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.focus.PROMPT_PRINCIPLES
import com.huelpocket.app.focus.PROMPT_USAGE_TEXT

/**
 * 「原理」+「使用方法」说明卡片，随机提示音的两处入口共用一份。
 *
 * 独立提示音页（`PromptStandaloneScreen`）与番茄钟设置弹窗（`FocusScreen`）都要放这段说明，
 * 抽成一个组件而不是复制两遍 —— 否则下次改文案必然只改一处。
 *
 * 排版口径：
 * - 卡片内边距 20dp，与设置卡片一致，两块卡左右边缘才对得齐；
 * - 「原理」与「使用方法」之间用**分割线 + 16dp** 彻底隔开 ——
 *   这两部分是「为什么」和「怎么做」，读者通常只关心其中一个，
 *   整块文字连成一片会让人放弃阅读；
 * - 每组内部条目间距 **12dp**，靠间距差（16 vs 12）建立层级；
 * - 正文统一 `bodyMedium` **14sp**、行高 21sp（**1.5×**）—— 长段中文密度高，
 *   1.5 倍行高读起来最舒服，也正好是全局五级字号规范里 bodyMedium 的自然值；
 * - 原理条目「名称加粗 + 说明」在同一个 Text 里用 AnnotatedString 拼，
 *   这样换行时名称和说明是一个段落，不会各占一行。
 */
@Composable
fun PromptHelpCard(modifier: Modifier = Modifier) {
    // 每组内部条目间距
    val itemGap = 12.dp
    // 两个大段之间的间距
    val sectionGap = 16.dp
    // 1.5 倍行高（14sp × 1.5 = 21sp）
    val bodyLineHeight = 21.sp

    GlassCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {

            // ── 原理 ─────────────────────────────────────────────
            Text(
                text = "原理",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(itemGap))
            Column(verticalArrangement = Arrangement.spacedBy(itemGap)) {
                PROMPT_PRINCIPLES.forEach { p ->
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                append(p.name)
                            }
                            append("：")
                            append(p.detail)
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = bodyLineHeight),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(sectionGap))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(sectionGap))

            // ── 使用方法 ─────────────────────────────────────────
            Text(
                text = "使用方法",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(itemGap))
            Column(verticalArrangement = Arrangement.spacedBy(itemGap)) {
                PROMPT_USAGE_TEXT.forEachIndexed { i, line ->
                    StepRow(
                        number = i + 1,
                        text = line,
                        lineHeight = bodyLineHeight,
                    )
                }
            }
        }
    }
}

/**
 * 一条步骤：序号 + 正文。
 *
 * 序号用固定宽度的独立列，而不是在文本里拼 `1. ` —— 拼字符的话，
 * 长句换行后第二行会顶到序号下面，正文左右边缘对不齐。
 */
@Composable
private fun StepRow(number: Int, text: String, lineHeight: androidx.compose.ui.unit.TextUnit) {
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
        Text(
            text = "$number",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 2.dp, end = 10.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = lineHeight),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}
