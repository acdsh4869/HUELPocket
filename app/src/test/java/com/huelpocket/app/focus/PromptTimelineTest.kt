package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 媒体时间轴的回归：条目切分、全局↔条目映射、跨条目 seek、加时。
 *
 * 用例假设：两条提示音，时长 500ms，位于 1000ms 与 3000ms；会话总长 5000ms。
 * 期望条目：静音[0,1000) → clip0[1000,1500) → 静音[1500,3000) → clip1[3000,3500) → 收尾[3500,5000)
 */
class PromptTimelineTest {

    private val timeline = PromptTimeline(
        offsetsMs = listOf(1000L, 3000L),
        clipDurationsMs = listOf(500L, 500L),
        totalMs = 5000L,
    )

    @Test
    fun `条目结构为静音提示交替加收尾`() {
        assertEquals(5, timeline.itemCount)
        assertEquals(1000L, timeline.itemDurationMs(0))
        assertEquals(500L, timeline.itemDurationMs(1))
        assertEquals(1500L, timeline.itemDurationMs(2))
        assertEquals(500L, timeline.itemDurationMs(3))
        assertEquals(1500L, timeline.itemDurationMs(4))
        // 总长守恒
        var acc = 0L
        for (i in 0 until timeline.itemCount) acc += timeline.itemDurationMs(i)
        assertEquals(5000L, acc)
    }

    @Test
    fun `全局位置映射到条目内位置`() {
        assertEquals(0 to 0L, timeline.locate(0))
        assertEquals(0 to 999L, timeline.locate(999))
        assertEquals(1 to 0L, timeline.locate(1000))
        assertEquals(1 to 250L, timeline.locate(1250))
        assertEquals(2 to 0L, timeline.locate(1500))
        assertEquals(3 to 100L, timeline.locate(3100))
        assertEquals(4 to 1499L, timeline.locate(4999))
        // 越界收敛到最后一格
        assertEquals(4 to 1499L, timeline.locate(999999))
    }

    @Test
    fun `反向映射与正向互逆`() {
        for (elapsed in listOf(0L, 999L, 1000L, 1250L, 2999L, 3500L, 4999L)) {
            val (index, pos) = timeline.locate(elapsed)
            assertEquals(elapsed, timeline.elapsedAt(index, pos))
        }
    }

    @Test
    fun `提示音是否正在响按条目奇偶判断`() {
        assertTrue(timeline.isInsideClip(1250))
        assertTrue(timeline.isInsideClip(3300))
        assertFalse(timeline.isInsideClip(500))
        assertFalse(timeline.isInsideClip(4000))
    }

    @Test
    fun `没有提示时整段就是一条静音`() {
        val empty = PromptTimeline(offsetsMs = emptyList(), clipDurationsMs = emptyList(), totalMs = 60000L)
        assertEquals(1, empty.itemCount)
        assertEquals(60000L, empty.itemDurationMs(0))
        assertEquals(0 to 59999L, empty.locate(59999))
        assertFalse(empty.isInsideClip(30000))
    }

    @Test
    fun `首条提示在零点也成立`() {
        val t = PromptTimeline(offsetsMs = listOf(0L), clipDurationsMs = listOf(400L), totalMs = 2000L)
        assertEquals(3, t.itemCount)
        assertEquals(0L, t.itemDurationMs(0))
        assertEquals(400L, t.itemDurationMs(1))
        assertEquals(1 to 0L, t.locate(0))
    }

    @Test
    fun `临时加时重建后旧位置仍可换算`() {
        // 旧会话 5000ms；加时后 8000ms：offsets 不变，收尾静音变长
        val extended = PromptTimeline(
            offsetsMs = listOf(1000L, 3000L),
            clipDurationsMs = listOf(500L, 500L),
            totalMs = 8000L,
        )
        assertEquals(4500L, extended.itemDurationMs(4))
        assertEquals(4 to 4499L, extended.locate(7999))
        // elapsedAt 是"条目起点+条目内偏移"：条目起点不随加时变，公式两边一致
        assertEquals(4499L, extended.elapsedAt(4, 999))
        assertEquals(4499L, timeline.elapsedAt(4, 999))
        assertEquals(4499L, extended.elapsedAt(4, 999))
    }
}
