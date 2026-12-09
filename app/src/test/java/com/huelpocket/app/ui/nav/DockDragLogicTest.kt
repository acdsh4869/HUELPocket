package com.huelpocket.app.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DockDragLogicTest {

    @Test
    fun `slotAt maps coordinates into clamped tab indices`() {
        assertEquals("左侧越界应钳位到 0", 0, DockDragLogic.slotAt(-20f, 400f, 4))
        assertEquals("第一格", 0, DockDragLogic.slotAt(50f, 400f, 4))
        assertEquals("第二格", 1, DockDragLogic.slotAt(150f, 400f, 4))
        assertEquals("第三格", 2, DockDragLogic.slotAt(250f, 400f, 4))
        assertEquals("第四格", 3, DockDragLogic.slotAt(350f, 400f, 4))
        assertEquals("右侧越界应钳位到末尾", 3, DockDragLogic.slotAt(500f, 400f, 4))
    }

    @Test
    fun `fractionAt centers indicator smoothly across slots`() {
        assertEquals("第一格中心应为 0f", 0f, DockDragLogic.fractionAt(50f, 400f, 4), 1e-4f)
        assertEquals("第二格中心应为 1f", 1f, DockDragLogic.fractionAt(150f, 400f, 4), 1e-4f)
        assertEquals("左边界应钳位到 0f", 0f, DockDragLogic.fractionAt(0f, 400f, 4), 1e-4f)
        assertEquals("右边界应钳位到 3f", 3f, DockDragLogic.fractionAt(400f, 400f, 4), 1e-4f)
    }

    @Test
    fun `resolveCommitSlot commits target once when dragged across multiple tabs`() {
        val committed = DockDragLogic.resolveCommitSlot(
            startSlot = 0,
            hoveredSlot = 3,
            totalDragPx = 300f,
            velocityPxPerSec = 100f,
            flingThresholdPxPerSec = 1200f,
            count = 4,
        )
        assertEquals("从 0 滑过 1、2 到 3 松手应仅提交目标 3", 3, committed)
    }

    @Test
    fun `resolveCommitSlot returns null when returning to start slot without fling`() {
        val committed = DockDragLogic.resolveCommitSlot(
            startSlot = 1,
            hoveredSlot = 1,
            totalDragPx = 10f,
            velocityPxPerSec = 200f,
            flingThresholdPxPerSec = 1200f,
            count = 4,
        )
        assertNull("停在原格且无快甩时不应触发切页", committed)
    }

    @Test
    fun `resolveCommitSlot steps one slot on fast short fling`() {
        val rightFling = DockDragLogic.resolveCommitSlot(
            startSlot = 1,
            hoveredSlot = 1,
            totalDragPx = 25f,
            velocityPxPerSec = 1800f,
            flingThresholdPxPerSec = 1200f,
            count = 4,
        )
        assertEquals("向右快甩应补切到下一格", 2, rightFling)

        val leftFling = DockDragLogic.resolveCommitSlot(
            startSlot = 1,
            hoveredSlot = 1,
            totalDragPx = -25f,
            velocityPxPerSec = -1800f,
            flingThresholdPxPerSec = 1200f,
            count = 4,
        )
        assertEquals("向左快甩应补切到上一格", 0, leftFling)

        val edgeFling = DockDragLogic.resolveCommitSlot(
            startSlot = 0,
            hoveredSlot = 0,
            totalDragPx = -25f,
            velocityPxPerSec = -1800f,
            flingThresholdPxPerSec = 1200f,
            count = 4,
        )
        assertNull("已在最左格向左甩不应触发切页", edgeFling)
    }

    @Test
    fun `bottom dock destinations match ordered four titles`() {
        assertEquals(
            "底部导航栏四个标题与顺序必须为 课表/学习/生活/设置",
            listOf("课表", "学习", "生活", "设置"),
            Destination.entries.map { it.label },
        )
        assertEquals(
            "底部导航栏四个路由顺序必须依次对应 课表/学习/生活/设置",
            listOf(AppRoutes.SCHEDULE, AppRoutes.STUDY, AppRoutes.LIFE, AppRoutes.MINE),
            Destination.entries.map { it.route },
        )
    }
}
