package com.huelpocket.app.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 课表空白格命中测试。
 *
 * 网格从「91 个可点击 Box」收敛成一个 `Canvas` + `detectTapGestures` 之后，
 * 坐标 → (星期, 行号) 的换算全部落在 [resolveEmptySlotTap] 里，
 * 所以这个纯函数必须逐格对得上，否则会出现「点第 3 节点出第 4 节」的错格 bug。
 */
class ScheduleGridHitTest {

    private val dayWidth = 50f
    private val rowHeight = 68f
    private val rowCount = 13

    @Test
    fun `左上角第一个格子应命中周一第一行`() {
        val hit = resolveEmptySlotTap(
            tapX = 0f,
            tapY = 0f,
            dayColWidthPx = dayWidth,
            rowHeightPx = rowHeight,
            rowCount = rowCount,
        )
        assertEquals("(0,0) 必须是周一第一行", 1 to 0, hit)
    }

    @Test
    fun `周日最后一行的右下角应命中周日最后一行`() {
        val hit = resolveEmptySlotTap(
            tapX = 7f * dayWidth - 0.01f,
            tapY = rowCount * rowHeight - 0.01f,
            dayColWidthPx = dayWidth,
            rowHeightPx = rowHeight,
            rowCount = rowCount,
        )
        assertEquals("右下角必须是周日最后一行", 7 to (rowCount - 1), hit)
    }

    @Test
    fun `格子中心点应在多天多行上准确命中`() {
        // (星期 1..7, 行号 0 until rowCount)
        val cells = listOf(
            1 to 0,
            2 to 4,
            4 to 6,
            6 to 11,
            7 to 12,
        )
        for ((day, row) in cells) {
            val hit = resolveEmptySlotTap(
                tapX = dayWidth * (day - 1) + dayWidth / 2f,
                tapY = rowHeight * row + rowHeight / 2f,
                dayColWidthPx = dayWidth,
                rowHeightPx = rowHeight,
                rowCount = rowCount,
            )
            assertEquals("第 $day 天第 $row 行的中心点必须命中该格", day to row, hit)
        }
    }

    @Test
    fun `格子边界左闭右开不串格`() {
        // 恰好落在第 3 天左边界 → 第 3 天；落在第 4 天左边界 → 第 4 天
        assertEquals(
            "第 3 天左边界必须算第 3 天",
            3 to 2,
            resolveEmptySlotTap(
                tapX = dayWidth * 2f,
                tapY = rowHeight * 2f,
                dayColWidthPx = dayWidth,
                rowHeightPx = rowHeight,
                rowCount = rowCount,
            ),
        )
        assertEquals(
            "第 4 天左边界必须算第 4 天",
            4 to 2,
            resolveEmptySlotTap(
                tapX = dayWidth * 3f,
                tapY = rowHeight * 2f,
                dayColWidthPx = dayWidth,
                rowHeightPx = rowHeight,
                rowCount = rowCount,
            ),
        )
    }

    @Test
    fun `负坐标应返回 null`() {
        assertNull(
            "负 x 不应命中任何格子",
            resolveEmptySlotTap(-0.5f, 10f, dayWidth, rowHeight, rowCount),
        )
        assertNull(
            "负 y 不应命中任何格子",
            resolveEmptySlotTap(10f, -0.5f, dayWidth, rowHeight, rowCount),
        )
    }

    @Test
    fun `超出右边界应返回 null`() {
        assertNull(
            "x 等于网格总宽（第 8 天）不应命中",
            resolveEmptySlotTap(7f * dayWidth, 10f, dayWidth, rowHeight, rowCount),
        )
        assertNull(
            "x 远大于网格总宽不应命中",
            resolveEmptySlotTap(7f * dayWidth + 100f, 10f, dayWidth, rowHeight, rowCount),
        )
    }

    @Test
    fun `超出下边界应返回 null`() {
        assertNull(
            "y 等于网格总高不应命中",
            resolveEmptySlotTap(10f, rowCount * rowHeight, dayWidth, rowHeight, rowCount),
        )
        assertNull(
            "y 远大于网格总高不应命中",
            resolveEmptySlotTap(10f, rowCount * rowHeight + 500f, dayWidth, rowHeight, rowCount),
        )
    }

    @Test
    fun `行数为零应返回 null`() {
        assertNull(
            "rowCount = 0 时没有可点的行",
            resolveEmptySlotTap(10f, 10f, dayWidth, rowHeight, 0),
        )
    }

    @Test
    fun `列宽或行高非正应返回 null`() {
        assertNull(
            "列宽为 0 不应命中",
            resolveEmptySlotTap(10f, 10f, 0f, rowHeight, rowCount),
        )
        assertNull(
            "列宽为负不应命中",
            resolveEmptySlotTap(10f, 10f, -1f, rowHeight, rowCount),
        )
        assertNull(
            "行高为 0 不应命中",
            resolveEmptySlotTap(10f, 10f, dayWidth, 0f, rowCount),
        )
        assertNull(
            "行高为负不应命中",
            resolveEmptySlotTap(10f, 10f, dayWidth, -1f, rowCount),
        )
    }
}
