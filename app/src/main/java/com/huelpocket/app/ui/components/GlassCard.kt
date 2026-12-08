package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoCardStyle

/**
 * 卡片统一适配入口：底层已切换为全新 [BentoCard]。
 *
 * 保留 `GlassCard` 符号作为渐进迁移期间的兼容壳，让所有页面统一获得清爽 Bento 实体/透光质感。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    BentoCard(
        modifier = modifier,
        style = BentoCardStyle.Surface,
        contentPadding = PaddingValues(0.dp),
        onClick = onClick,
    ) {
        Box(content = { content() })
    }
}
