package com.huelpocket.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 一级 Tab 内容区共用的二级分组标题（对齐设置页规范）。
 *
 * 字号克制（`titleSmall`），颜色绑定 `MaterialTheme.colorScheme.primary`，
 * 随外观调色盘实时切换。
 */
@Composable
fun SectionGroupTitle(
    text: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = 18.dp,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = topPadding, bottom = 6.dp),
    )
}
