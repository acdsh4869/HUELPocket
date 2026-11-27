package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.huelpocket.app.focus.PROMPT_PRINCIPLES
import com.huelpocket.app.focus.PROMPT_USAGE_TEXT
import com.huelpocket.app.ui.theme.HarmonySans

/**
 * 「原理」+「使用方法」说明卡片，随机提示音的两处入口共用一份。
 *
 * 独立提示音页（`PromptStandaloneScreen`）与番茄钟设置弹窗（`FocusScreen`）都要放这段说明，
 * 抽成一个组件而不是复制两遍 —— 否则下次改文案必然只改一处。
 *
 * 排版口径：
 * - 卡片标题（原理 / 使用方法）用 `titleSmall` 15sp Medium；
 * - 正文统一 `bodyMedium` **14sp**，行高 21sp（1.5×），符合全局字号层级；
 * - 原理条目「名称加粗 + 说明」在同一个 Text 里用 AnnotatedString 拼，
 *   这样换行时名称和说明是一个段落，不会各占一行。
 */
@Composable
fun PromptHelpCard(modifier: Modifier = Modifier) {
    GlassCard(modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "原理",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            PROMPT_PRINCIPLES.forEach { p ->
                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontFamily = HarmonySans,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        ) { append("· ${p.name}：") }
                        append(p.detail)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = "使用方法",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 4.dp),
            )
            PROMPT_USAGE_TEXT.forEachIndexed { i, line ->
                Text(
                    text = "${i + 1}. $line",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
