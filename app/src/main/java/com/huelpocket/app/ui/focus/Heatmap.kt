package com.huelpocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huelpocket.app.domain.FocusHeatmap
import com.huelpocket.app.domain.FocusStats
import java.time.LocalDate

/**
 * 热力格边长。
 *
 * 跟随 labelSmall 字号（这样换字体/字号时格子与旁边文字比例不变），但**封顶 20dp** ——
 * 系统字体放大到 1.6× 时 12sp 会变成 28dp 格，一屏只剩 4 列，热力图就失去「看趋势」的意义。
 * 格子与图例必须共用这一份，否则图例与格子大小不一致。
 */
@Composable
@ReadOnlyComposable
private fun heatCellSize(): Dp = with(LocalDensity.current) {
    (MaterialTheme.typography.labelSmall.fontSize.toDp() * 1.5f).coerceIn(12.dp, 20.dp)
}

/**
 * 打卡热力图：一列一周、周一在上，横滑 53 周。
 *
 * 底色常驻、强度用主题色叠加 —— 没学的那天也留一块底色，
 * 这样才看得出"这个月基本没动"和"这个月天天都有"的差别。
 */
@Composable
fun FocusHeatmap(
    secondsByDay: Map<LocalDate, Int>,
    today: LocalDate,
    modifier: Modifier = Modifier,
    weeks: Int = FocusHeatmap.DEFAULT_WEEKS,
    selectedDay: LocalDate? = null,
    onDayClick: ((LocalDate) -> Unit)? = null,
) {
    val labelStyle = MaterialTheme.typography.labelSmall
    val cell = heatCellSize()
    val gap = cell / 6
    val headerHeight = cell * 1.2f
    val shape = RoundedCornerShape(cell / 5)
    // 热力格的底色/叠色只有这一处定义，图例（HeatmapLegend）也读它 ——
    // 以前两处各写一遍，改一处忘另一处就会出现「图例与格子不同色」
    val baseColor = HeatmapColors.base
    val overlayColor = HeatmapColors.overlay
    val todayRing = MaterialTheme.colorScheme.outline
    val selectedRing = MaterialTheme.colorScheme.primary

    val grid = remember(today, weeks) { FocusHeatmap.build(today, weeks) }
    // 打开时直接停在最近的几周，不用手动滑半天
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (grid.size - 5).coerceAtLeast(0),
    )

    Row(modifier) {
        Column(
            modifier = Modifier.padding(top = headerHeight),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            listOf("一", "", "三", "", "五", "", "日").forEach { label ->
                Box(Modifier.height(cell), contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = labelStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            itemsIndexed(grid) { _, week ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(headerHeight), contentAlignment = Alignment.Center) {
                        FocusHeatmap.monthLabel(week)?.let { label ->
                            Text(
                                text = label,
                                style = labelStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        week.days.forEach { day ->
                            if (day == null) {
                                // 未来的日子：同样大的透明占位，不然最后一列会矮一截
                                Box(Modifier.size(cell))
                            } else {
                                val tier = FocusStats.heatTier(secondsByDay[day] ?: 0)
                                val ring = when {
                                    day == selectedDay -> selectedRing
                                    day == today -> todayRing
                                    else -> null
                                }
                                Box(
                                    Modifier
                                        .size(cell)
                                        .heatCell(tier, baseColor, overlayColor, shape)
                                        .then(
                                            if (ring != null) {
                                                Modifier.border(
                                                    width = if (day == selectedDay) 1.5.dp else 1.dp,
                                                    color = ring,
                                                    shape = shape,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .then(
                                            if (onDayClick != null) {
                                                Modifier.clickable { onDayClick(day) }
                                            } else {
                                                Modifier
                                            },
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 热力格的底色与叠色：格子与图例共用这一份。
 *
 * 必须是 @Composable getter —— 主题色只能在组合里读。
 *
 * 全部取自 `colorScheme.primary`，不写死任何色值：
 *  - 底色：主题色 7% 透明，只给空格子一点隐约的着色，看得出「这里有一格」；
 *  - 叠色：主题色本体，档位差异全靠 `FocusHeatmap.intensity()` 的 alpha 阶（0/20/40/70/100%）。
 *
 * ⚠️ 曾经这里有一份写死的青色兜底（`Color(0xFF00838F)`），理由是「灰阶主题下灰叠灰读不出强度」。
 * 实测是误判：GLASS 浅色下 #1A1A1A 以 0.2/0.4/0.7/1.0 叠在浅灰底上，得到
 * #CCCDCE → #9FA0A2 → #5D5E60 → #1A1A1A；深色下 #EAEAEA 叠在深底上得到 #3F3F41 → #EAEAEA，
 * 五档亮度差足够分辨。而写死青色反而让「灰玻璃」这个默认主题的热力图变成一片青绿，
 * 既不符合灰玻璃的黑白灰设计语言，也让「切换主题热力图跟着变」这条直接失效。
 */
private object HeatmapColors {
    /** 空格子的底色：主题色极淡的一层，让「这天没学」和「背景」能分开 */
    val base: Color
        @Composable @ReadOnlyComposable get() =
            MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)

    /** 叠色：直接用主题色，档位深浅全部靠 alpha 阶 */
    val overlay: Color
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
}

/**
 * 热力格的绘制：底色 + 按档位叠主题色。
 *
 * 格子（[FocusHeatmap]）与图例（[HeatmapLegend]）必须共用这一份 ——
 * 上一版就是两处各自 `+ 0.2f`，导致实际色阶与设计值对不上，且随时会再分叉。
 * 顺序不能变：clip 必须在 background 之前，否则圆角外的底色会溢出来。
 */
private fun Modifier.heatCell(
    tier: Int,
    baseColor: Color,
    overlayColor: Color,
    shape: Shape,
): Modifier = this
    .clip(shape)
    .background(baseColor)
    .then(
        if (tier > 0) {
            Modifier.background(overlayColor.copy(alpha = FocusHeatmap.intensity(tier)))
        } else {
            Modifier
        },
    )

/**
 * 图例专用字号：12sp 的字面尺寸，但**不随系统字体缩放**。
 *
 * 图例是唯一一处「两段文字必须挤在同一行两端」的地方：左边「少 ▢▢▢▢▢ 多」、
 * 右边「1 格 ≈ 半小时」。两者宽度都随字号线性增长，系统字体 1.6× 时提示语会从
 * ~75dp 涨到 ~120dp，与左侧色阶相加超出卡片内宽，于是断在词中间
 * （「1 格 ≈ 半 / 小时」）。
 *
 * 所以这一行把字号锁死：字体族 / 字重 / 字距仍取 labelSmall（维护五级字号规范），
 * 只把 fontSize 换成 `Dp.toSp()` 的换算值 —— 它先除掉 fontScale，渲染回来正好是
 * 12dp 字面高度，与系统字号设置无关。**仅图例这一行这么做**，其余文字照常缩放。
 */
@Composable
@ReadOnlyComposable
private fun legendTextStyle(): TextStyle {
    val density = LocalDensity.current
    val base = MaterialTheme.typography.labelSmall
    return base.copy(
        fontSize = with(density) { 12.dp.toSp() },
        lineHeight = with(density) { 17.dp.toSp() },
    )
}

/**
 * 强度图例：`少 ▢▢▢▢▢ 多` 与 `1 格 ≈ 半小时` 两端对齐。
 *
 * 首页卡片与详情页共用这一个 —— 两处各写一份就会出现「图例与格子不同色」那种分叉。
 */
@Composable
fun HeatmapLegend(modifier: Modifier = Modifier) {
    val labelStyle = legendTextStyle()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    val cell = heatCellSize()
    val gap = cell / 6
    val shape = RoundedCornerShape(cell / 5)
    val legendBaseColor = HeatmapColors.base
    val legendOverlayColor = HeatmapColors.overlay

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        // 两端对齐：色阶贴左、说明贴右，中间留白自适应
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            Text("少", style = labelStyle, color = labelColor, maxLines = 1, softWrap = false)
            (0..4).forEach { tier ->
                Box(
                    Modifier
                        .size(cell)
                        // 与 FocusHeatmap 的格子同源：baseColor / overlayColor 两处取同一组主题色
                        .heatCell(tier, legendBaseColor, legendOverlayColor, shape),
                )
            }
            Text("多", style = labelStyle, color = labelColor, maxLines = 1, softWrap = false)
        }
        Text(
            text = "1 格 ≈ 半小时",
            style = labelStyle,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

