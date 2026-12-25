package com.huelpocket.app.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全站结构化设计变量（尺寸档位 / 4-8dp 栅格间距 / 同心圆角）。
 *
 * 原则：通过清晰克制的几何秩序提升界面质感，不依赖额外渐变、玻璃或 3D 装饰：
 * 1. 尺寸：收敛到少量固定档位（16 / 24 / 32 / 40），同类图标与容器统一尺寸；
 * 2. 间距：严格使用 4 或 8 的倍数，同级元素保持等距；
 * 3. 圆角：嵌套圆角遵循同心公式 `内圆角 = max(0, 外圆角 - 内边距)`；
 * 4. 对齐：整页同级卡片共用一条左对齐线，行内图标与文字首行垂直中心对齐。
 */
object UiTokens {

    object Spacing {
        val Xs: Dp = 4.dp
        val Sm: Dp = 8.dp
        val Md: Dp = 12.dp
        val Lg: Dp = 16.dp
        val Xl: Dp = 24.dp
    }

    object Size {
        val IconSm: Dp = 16.dp
        val IconMd: Dp = 24.dp
        val ContainerSm: Dp = 32.dp
        val ContainerMd: Dp = 40.dp
    }

    object Radius {
        /** 与 GlassRadius.Card 保持一致（24dp） */
        val CardOuter: Dp = 24.dp

        /** 外卡 24dp + 标准内边距 16dp → 同心内圆角 8dp */
        val CardInner: Dp = concentricRadius(CardOuter, Spacing.Lg)

        /** 外卡 24dp + 紧凑内边距 12dp → 同心内圆角 12dp */
        val CardInnerCompact: Dp = concentricRadius(CardOuter, Spacing.Md)

        val Pill: Dp = 999.dp
    }

    /** 同心圆角公式：内圆角半径 = max(0, 外圆角半径 - 内边距)。 */
    fun concentricRadius(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(0.dp)
}
