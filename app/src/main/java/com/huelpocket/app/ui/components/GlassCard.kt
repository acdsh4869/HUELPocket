package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import com.huelpocket.glassui.GlassCard as UiGlassCard

/**
 * 应用内统一玻璃卡片的轻量封装。
 *
 * 实际材质、圆角、描边、高光和阴影全部来自 glass-ui；应用层只负责把
 * 原有「无内边距卡片」的调用习惯适配到库组件上。
 *
 * 默认 [contentPadding] 是 0 —— 绝大多数调用点自己用 `Modifier.padding(16.dp)`
 * 给内容留白，这里再加一层就会双重留白。需要收紧上下留白的页面（教务系统页、
 * 设置页）显式传 `PaddingValues`，内部行组件再只留纵向 padding。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    UiGlassCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = contentPadding,
    ) {
        Box(content = { content() })
    }
}
