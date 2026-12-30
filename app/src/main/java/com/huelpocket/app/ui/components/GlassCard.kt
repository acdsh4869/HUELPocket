package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.huelpocket.glassui.GlassCard as UiGlassCard

/**
 * 应用内统一玻璃卡片的轻量封装（全应用默认统一液态玻璃质感）。
 *
 * 实际材质、圆角、描边、高光和阴影全部来自 `glass-ui`；应用层保留默认无内边距
 * （`contentPadding = 0.dp`）的调用约定，由各页面自行控制留白。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    shadow: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    UiGlassCard(
        modifier = modifier,
        onClick = onClick,
        shadow = shadow,
        contentPadding = contentPadding,
        onLongClick = onLongClick,
    ) {
        Box(content = { content() })
    }
}
