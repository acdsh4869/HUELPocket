package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 常驻通知文案的回归。
 *
 * ## 两条不能退让的产品约束
 *
 * 1. **等待阶段绝不剧透下一次提示**。间隔是随机的，把倒计时摆出来就等于把
 *    「随机打断、别惦记」变成「盯着数字等」。这里用 `usesChronometer` 锁住：
 *    等待阶段必须只显示已专注时长。
 * 2. **通知必须静默**。每秒重发通知如果带了提示音，就变成每秒钟响一下。
 */
class PromptNotifContentTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `等待阶段显示已专注并交给系统走表`() {
        val c = PromptNotifContent.of(
            elapsedMs = 125_000L, // 2 分 5 秒
            microBreakRemainingMs = null,
            paused = false,
            nowMs = now,
        )
        assertEquals("随机提示运行中", c.title)
        assertTrue("等待阶段必须用系统计时器走表", c.usesChronometer)
        // 走表基准 = 现在 - 已专注：SystemUI 显示 now - whenMs = 2:05
        assertEquals(now - 125_000L, c.whenMs)
        // 正文不该出现任何「下一次」字样
        assertFalse(c.text.contains("下一"))
        assertFalse(c.text.contains("分钟"))
    }

    @Test
    fun `微休息显示秒级倒数且不走表`() {
        val c = PromptNotifContent.of(
            elapsedMs = 500_000L,
            microBreakRemainingMs = 9_400L,
            paused = false,
            nowMs = now,
        )
        assertEquals("微休息中", c.title)
        assertFalse("倒数不该用走表（会显示成已专注时长）", c.usesChronometer)
        // 9400ms 向上取整到 10 秒：不能显示 9 秒让用户以为提前了
        assertEquals("闭眼休息 · 约 10 秒后继续", c.text)
    }

    @Test
    fun `倒数最后不足一秒也至少显示一秒`() {
        val c = PromptNotifContent.of(
            elapsedMs = 500_000L,
            microBreakRemainingMs = 120L,
            paused = false,
            nowMs = now,
        )
        assertEquals("闭眼休息 · 约 1 秒后继续", c.text)
    }

    @Test
    fun `暂停优先于微休息且不显示走表`() {
        // 暂停时刚好卡在微休息窗口里：不该继续倒数（时间没在走）
        val c = PromptNotifContent.of(
            elapsedMs = 500_000L,
            microBreakRemainingMs = 8_000L,
            paused = true,
            nowMs = now,
        )
        assertEquals("随机提示已暂停", c.title)
        assertFalse(c.usesChronometer)
        assertTrue(c.text.contains("计时已停"))
        assertFalse(c.text.contains("秒后继续"))
    }

    @Test
    fun `暂停时正文带累计时长`() {
        val c = PromptNotifContent.of(
            elapsedMs = 3_725_000L, // 1 小时 2 分 5 秒
            microBreakRemainingMs = null,
            paused = true,
            nowMs = now,
        )
        assertTrue("超过一小时要用 h:mm:ss", c.text.contains("1:02:05"))
    }

    @Test
    fun `负数时长不炸`() {
        val c = PromptNotifContent.of(-500L, null, paused = false, nowMs = now)
        assertEquals("随机提示运行中", c.title)
        assertEquals(now, c.whenMs)
    }
}

/**
 * 微休息窗口的边界。
 *
 * 这个窗口算错的后果很直接：要么「微休息中」提前出现在第一声还在响的时候，
 * 要么倒数显示错误的秒数，用户按着错的节奏睁眼。
 */
class MicroBreakWindowTest {

    /** 第一声 1000ms 起、长 500ms；第二声 3000ms 起、长 500ms；总长 10000ms */
    private val tl = PromptTimeline(
        offsetsMs = listOf(1000L, 3000L),
        clipDurationsMs = listOf(500L, 500L),
        totalMs = 10_000L,
    )

    @Test
    fun `第一声还在响时不算微休息`() {
        // [1000,1500) 是第一声本身：这时说「微休息中」会让用户提前闭眼
        assertNull(tl.microBreakRemainingMs(1000L))
        assertNull(tl.microBreakRemainingMs(1200L))
        assertNull(tl.microBreakRemainingMs(1499L))
    }

    @Test
    fun `第一声结束后进入微休息`() {
        // [1500,3000) 才是微休息
        assertEquals(1500L, tl.microBreakRemainingMs(1500L))
        assertEquals(500L, tl.microBreakRemainingMs(2500L))
    }

    @Test
    fun `第二声响起即退出微休息`() {
        assertNull(tl.microBreakRemainingMs(3000L))
        assertNull(tl.microBreakRemainingMs(3200L))
    }

    @Test
    fun `微休息之前与之后都不算`() {
        assertNull(tl.microBreakRemainingMs(0L))
        assertNull(tl.microBreakRemainingMs(5000L))
        assertNull(tl.microBreakRemainingMs(9999L))
    }

    @Test
    fun `多组提示时每组各有自己的窗口`() {
        // 两组：1000/3000 与 5000/7000，每组各 500ms 素材
        val multi = PromptTimeline(
            offsetsMs = listOf(1000L, 3000L, 5000L, 7000L),
            clipDurationsMs = listOf(500L, 500L, 500L, 500L),
            totalMs = 10_000L,
        )
        assertEquals(1500L, multi.microBreakRemainingMs(1500L)) // 第一组
        assertEquals(1500L, multi.microBreakRemainingMs(5500L)) // 第二组
        // 组与组之间（第二声之后到下一组第一声之前）不是微休息
        assertNull(multi.microBreakRemainingMs(3500L))
    }

    @Test
    fun `没有微休息间隙时返回 null`() {
        // 两条提示首尾相接：中间没有静音，不该报出一个 0 长度的窗口
        val tight = PromptTimeline(
            offsetsMs = listOf(1000L, 1500L),
            clipDurationsMs = listOf(500L, 500L),
            totalMs = 5000L,
        )
        assertNull(tight.microBreakRemainingMs(1500L))
    }

    @Test
    fun `播放列表下标能反查回时间轴下标`() {
        // 启动音正好占满第一段静音 → 时间轴里出现 0 时长静音条目，播放列表跳过它
        val tl2 = PromptTimeline(
            offsetsMs = listOf(1000L),
            clipDurationsMs = listOf(500L),
            totalMs = 5000L,
            startClipMs = 1000L,
        )
        // 时间轴：0 启动音 / 1 零静音 / 2 clip / 3 收尾
        // 播放列表：0 启动音 / 1 clip / 2 收尾
        assertEquals(0, tl2.timelineIndexAt(0))
        assertEquals(2, tl2.timelineIndexAt(1))
        assertEquals(3, tl2.timelineIndexAt(2))
        // 只对「有独立播放列表槽位」的条目验证往返：
        // 零长静音本来就不占槽位，它和后面的素材共用同一个下标，不可往返。
        for (i in 0 until tl2.itemCount) {
            if (tl2.itemDurationMs(i) > 0) {
                assertEquals(i, tl2.timelineIndexAt(tl2.playlistIndexAt(i)))
            }
        }
    }

    @Test
    fun `无零长条目时两个下标一致`() {
        for (i in 0 until tl.itemCount) {
            assertEquals(i, tl.timelineIndexAt(i))
            assertEquals(i, tl.playlistIndexAt(i))
        }
    }

    @Test
    fun `越界下标不抛异常`() {
        assertNotNull(tl.timelineIndexAt(999))
        assertEquals(tl.itemCount - 1, tl.timelineIndexAt(999))
    }
}
