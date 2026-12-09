package com.huelpocket.app.ui.today

import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.TimerSnapshot
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.TimerUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 首页 Bento 双卡的文案规则回归。
 *
 * 只测纯函数：这些字符串是用户唯一能看到的"建议"，边界写错比布局错更难被发现。
 */
class FocusBentoTest {

    // ── 夹具 ────────────────────────────────────────────────────────────

    private fun course(start: Int, end: Int, title: String = "课") =
        TimelineEntry(TimelineKind.COURSE, start, end, title = title)

    private fun focus(start: Int, end: Int, title: String = "自习") =
        TimelineEntry(TimelineKind.FOCUS, start, end, title = title)

    private fun running(
        remainingSeconds: Int,
        phase: Phase = Phase.FOCUS,
        paused: Boolean = false,
    ) = TimerUi(
        snapshot = TimerSnapshot(
            phase = phase,
            plannedSeconds = 1500,
            startedAt = 1_000L,
            running = !paused,
            pausedAt = if (paused) 2_000L else 0L,
        ),
        remainingSeconds = remainingSeconds,
        progress = 0.4f,
    )

    private val idleTimer = TimerUi()

    // ── minutesUntilNextCourse ──────────────────────────────────────────

    @Test
    fun `没有课程时返回 null`() {
        assertNull(minutesUntilNextCourse(emptyList(), 600))
        assertNull(minutesUntilNextCourse(listOf(focus(600, 660)), 600))
    }

    @Test
    fun `正在上课时返回 null`() {
        val entries = listOf(course(600, 645), course(700, 745))
        assertNull(minutesUntilNextCourse(entries, 600))
        assertNull(minutesUntilNextCourse(entries, 644))
    }

    @Test
    fun `下课后返回距离下一节课的分钟数`() {
        val entries = listOf(course(600, 645), course(700, 745))
        assertEquals(55, minutesUntilNextCourse(entries, 645))
        assertEquals(100, minutesUntilNextCourse(entries, 500))
    }

    @Test
    fun `今天没有后续课程时返回 null`() {
        val entries = listOf(course(600, 645))
        assertNull(minutesUntilNextCourse(entries, 646))
    }

    @Test
    fun `只统计 COURSE 忽略 FOCUS 与 GAP`() {
        val entries = listOf(
            focus(600, 660),
            TimelineEntry(TimelineKind.GAP, 660, 700),
            course(720, 765),
        )
        assertEquals(60, minutesUntilNextCourse(entries, 660))
    }

    @Test
    fun `多节课时取最近的那一节`() {
        val entries = listOf(course(700, 745), course(800, 845), course(900, 945))
        assertEquals(40, minutesUntilNextCourse(entries, 660))
    }

    // ── pomodoroBentoSubtitle：运行中 ────────────────────────────────────

    @Test
    fun `专注中显示时钟`() {
        assertEquals(
            "专注中 · 25:00",
            pomodoroBentoSubtitle(running(1500), null, 0),
        )
    }

    @Test
    fun `暂停时显示已暂停与剩余时间`() {
        assertEquals(
            "已暂停 · 05:07",
            pomodoroBentoSubtitle(running(307, paused = true), null, 0),
        )
    }

    @Test
    fun `休息阶段显示休息中`() {
        assertEquals(
            "休息中 · 05:00",
            pomodoroBentoSubtitle(running(300, phase = Phase.SHORT_BREAK), null, 0),
        )
    }

    @Test
    fun `运行中不看今日专注也不看课程`() {
        // 正在上课 + 已专注 30 分钟，但计时器在跑：只报时钟
        assertEquals(
            "专注中 · 00:42",
            pomodoroBentoSubtitle(running(42), 5, 1800),
        )
    }

    // ── pomodoroBentoSubtitle：空闲 ─────────────────────────────────────

    @Test
    fun `课前 35 分钟及以上建议专注一轮`() {
        assertEquals("课前可专注 1 轮", pomodoroBentoSubtitle(idleTimer, 35, 0))
        assertEquals("课前可专注 1 轮", pomodoroBentoSubtitle(idleTimer, 120, 600))
    }

    @Test
    fun `课前 15 到 34 分钟建议微专注`() {
        assertEquals("适合 15 分钟微专注", pomodoroBentoSubtitle(idleTimer, 15, 0))
        assertEquals("适合 15 分钟微专注", pomodoroBentoSubtitle(idleTimer, 34, 0))
    }

    @Test
    fun `课前不足 15 分钟退回今日专注`() {
        assertEquals("今日专注 0 分钟", pomodoroBentoSubtitle(idleTimer, 14, 0))
        assertEquals("今日专注 25 分钟", pomodoroBentoSubtitle(idleTimer, 1, 1500))
    }

    @Test
    fun `没有下一节课时按今日专注描述`() {
        assertEquals("今日专注 0 分钟", pomodoroBentoSubtitle(idleTimer, null, 0))
        assertEquals("今日不到 1 分钟", pomodoroBentoSubtitle(idleTimer, null, 45))
        assertEquals("今日专注 25 分钟", pomodoroBentoSubtitle(idleTimer, null, 1500))
    }

    @Test
    fun `负的今日专注也按 0 分钟说`() {
        assertEquals("今日专注 0 分钟", pomodoroBentoSubtitle(idleTimer, null, -5))
    }

    @Test
    fun `整小时专注按小时加分钟描述`() {
        assertEquals("今日专注 1 小时 30 分", pomodoroBentoSubtitle(idleTimer, null, 5400))
    }

    // ── promptBentoSubtitle ─────────────────────────────────────────────

    @Test
    fun `提示音未开启`() {
        assertEquals("未开启", promptBentoSubtitle(StandaloneUi()))
    }

    @Test
    fun `提示音运行中`() {
        assertEquals("运行中", promptBentoSubtitle(StandaloneUi(active = true)))
    }

    @Test
    fun `提示音已暂停`() {
        assertEquals("已暂停", promptBentoSubtitle(StandaloneUi(active = true, paused = true)))
    }
}
