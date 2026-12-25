package com.huelpocket.app.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全站结构化设计变量（4/8dp 栅格、固定尺寸档位、同心圆角）回归测试。
 */
class DesignTokensTest {

    @Test
    fun spacingScale_allValuesAreMultiplesOf4Dp() {
        val all = listOf(
            UiTokens.Spacing.Xs,
            UiTokens.Spacing.Sm,
            UiTokens.Spacing.Md,
            UiTokens.Spacing.Lg,
            UiTokens.Spacing.Xl,
        )
        all.forEach { dp ->
            assertTrue("间距 $dp 必须为 4dp 的倍数", dp.value.toInt() % 4 == 0)
        }
    }

    @Test
    fun sizeScale_matchesCompactFourTierLadder() {
        assertEquals("小图标档位应为 16dp", 16.dp, UiTokens.Size.IconSm)
        assertEquals("标准图标档位应为 24dp", 24.dp, UiTokens.Size.IconMd)
        assertEquals("小容器档位应为 32dp", 32.dp, UiTokens.Size.ContainerSm)
        assertEquals("标准图标底托档位应为 40dp", 40.dp, UiTokens.Size.ContainerMd)
    }

    @Test
    fun concentricRadius_subtractsPaddingAndClampsAtZero() {
        assertEquals(
            "外圆角 24dp + 内边距 16dp 应得到同心内圆角 8dp",
            8.dp,
            UiTokens.concentricRadius(outer = 24.dp, padding = 16.dp),
        )
        assertEquals(
            "外圆角 24dp + 紧凑内边距 12dp 应得到同心内圆角 12dp",
            12.dp,
            UiTokens.concentricRadius(outer = 24.dp, padding = 12.dp),
        )
        assertEquals(
            "内边距超过外圆角时应钳制在 0dp，不能出现负圆角",
            0.dp,
            UiTokens.concentricRadius(outer = 12.dp, padding = 16.dp),
        )
        assertEquals("预设 CardInner 必须严格满足同心公式", 8.dp, UiTokens.Radius.CardInner)
    }
}
