package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 独立会话界面态的回归。
 *
 * 钉的是"界面看到的数字必须和墙钟一致"：剩余时间、进度、下一条提示都只由
 * [StandaloneSnapshot.elapsedMs] 与 [PromptPlan.nextPromptIndex] 推出来，
 * 不再另存一份计时器 —— 所以暂停不推进、走完不为负、没有快照就一定是 idle。
 */
class StandaloneUiTest {

    private val cfg = RandomPromptConfig(enabled = true, minMinutes = 3, maxMinutes = 8)

    private fun snapshot(
        plannedSeconds: Int,
        startedAt: Long,
        pausedTotalMs: Long = 0L,
        pausedAt: Long = 0L,
        running: Boolean = true,
    ) = StandaloneSnapshot(
        owner = PromptOwner.STANDALONE,
        sessionId = 1L,
        startedAt = startedAt,
        plannedSeconds = plannedSeconds,
        pausedTotalMs = pausedTotalMs,
        pausedAt = pausedAt,
        running = running,
        config = cfg,
    )

    // ── 时间格式化 ──────────────────────────────────────────────────────

    @Test
    fun `formatHms 零点与跨小时`() {
        assertEquals("00:00", StandaloneUiFactory.formatHms(0))
        assertEquals("1:30:00", StandaloneUiFactory.formatHms(5400))
        assertEquals("01:29", StandaloneUiFactory.formatHms(89))
        // 负数（时钟回拨等极端情况）不显示成 "-1:-1"
        assertEquals("00:00", StandaloneUiFactory.formatHms(-5))
    }

    // ── 剩余与进度 ──────────────────────────────────────────────────────

    @Test
    fun `九十分钟走三十分钟`() {
        val now = 1_700_000_000_000L
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(plannedSeconds = 90 * 60, startedAt = now - 30 * 60 * 1000L),
            plan = null,
            nowMs = now,
        )
        assertTrue(ui.active)
        assertFalse(ui.paused)
        assertEquals(90 * 60, ui.totalSeconds)
        assertEquals(3600, ui.remainingSeconds)
        assertEquals(1f / 3f, ui.progress, 0.001f)
    }

    @Test
    fun `暂停中剩余时间不再变化`() {
        val pausedAt = 1_700_000_000_000L
        val s = snapshot(
            plannedSeconds = 90 * 60,
            startedAt = pausedAt - 30 * 60 * 1000L,
            pausedAt = pausedAt,
            running = false,
        )
        val a = StandaloneUiFactory.of(s, plan = null, nowMs = pausedAt)
        // 暂停 10 分钟后再看：墙钟在走，但计时不该走
        val b = StandaloneUiFactory.of(s, plan = null, nowMs = pausedAt + 10 * 60 * 1000L)
        assertTrue(a.paused)
        assertEquals(a.remainingSeconds, b.remainingSeconds)
        assertEquals(a.progress, b.progress, 0.0001f)
    }

    @Test
    fun `恢复后按已扣暂停的时长继续`() {
        val startedAt = 1_700_000_000_000L
        val now = startedAt + 20 * 60 * 1000L
        // 走过 10 分钟，中间暂停了 10 分钟 → 实际只走了 10 分钟
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(
                plannedSeconds = 90 * 60,
                startedAt = startedAt,
                pausedTotalMs = 10 * 60 * 1000L,
            ),
            plan = null,
            nowMs = now,
        )
        assertEquals(90 * 60 - 10 * 60, ui.remainingSeconds)
    }

    // ── 下一条提示 ──────────────────────────────────────────────────────

    @Test
    fun `已过时刻的提示偏移不为负数`() {
        val now = 1_700_000_000_000L
        val plan = PromptPlan(
            sessionId = 1L,
            config = cfg,
            focusSeconds = 90 * 60,
            offsetsSeconds = listOf(180, 600, 1200),
            nextPromptIndex = 0,
        )
        // 已经走过 400 秒，但游标还停在 180 —— 只可能是不返回负数
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(plannedSeconds = 90 * 60, startedAt = now - 400 * 1000L),
            plan = plan,
            nowMs = now,
        )
        assertEquals(0, ui.nextPromptInSeconds)
    }

    @Test
    fun `下一条提示倒计时按偏移减已过秒数`() {
        val now = 1_700_000_000_000L
        val plan = PromptPlan(
            sessionId = 1L,
            config = cfg,
            focusSeconds = 90 * 60,
            offsetsSeconds = listOf(180, 600, 1200),
            nextPromptIndex = 1,
        )
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(plannedSeconds = 90 * 60, startedAt = now - 100 * 1000L),
            plan = plan,
            nowMs = now,
        )
        assertEquals(500, ui.nextPromptInSeconds)
        assertEquals("距离下次提示音预计还有 9 分钟", StandaloneUiFactory.nextPromptMinutesText(500))
    }

    @Test
    fun `提示全部消费后下一条为 null`() {
        val now = 1_700_000_000_000L
        val plan = PromptPlan(
            sessionId = 1L,
            config = cfg,
            focusSeconds = 90 * 60,
            offsetsSeconds = listOf(180, 600),
            nextPromptIndex = 2,
        )
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(plannedSeconds = 90 * 60, startedAt = now - 700 * 1000L),
            plan = plan,
            nowMs = now,
        )
        assertNull(ui.nextPromptInSeconds)
        assertEquals("本段已没有待播放的提示音", StandaloneUiFactory.nextPromptMinutesText(null))
    }

    @Test
    fun `别的会话的计划不参与计算`() {
        val now = 1_700_000_000_000L
        val plan = PromptPlan(
            sessionId = 999L,
            config = cfg,
            focusSeconds = 90 * 60,
            offsetsSeconds = listOf(180),
            nextPromptIndex = 0,
        )
        val ui = StandaloneUiFactory.of(
            snapshot = snapshot(plannedSeconds = 90 * 60, startedAt = now),
            plan = plan,
            nowMs = now,
        )
        assertNull(ui.nextPromptInSeconds)
    }

    // ── idle ────────────────────────────────────────────────────────────

    @Test
    fun `没有快照或快照 idle 时返回空态`() {
        assertTrue(StandaloneUiFactory.of(null, plan = null, nowMs = 1_700_000_000_000L).idle)
        assertTrue(
            StandaloneUiFactory.of(
                StandaloneSnapshot(),
                plan = null,
                nowMs = 1_700_000_000_000L,
            ).idle,
        )
    }

    @Test
    fun `提示音中文名跟着配置走`() {
        val now = 1_700_000_000_000L
        val s = snapshot(plannedSeconds = 600, startedAt = now).copy(
            config = cfg.copy(
                soundId = FocusPromptSound.MAOPAO.stableId,
                soundIdSecond = FocusPromptSound.MAOPAO_DING.stableId,
            ),
        )
        assertEquals("冒泡 → 冒泡叮", StandaloneUiFactory.of(s, null, now).soundLabel)
    }

    @Test
    fun `微休息窗口与已响次数准确推进`() {
        val startedAt = 1_700_000_000_000L
        val plan = PromptPlan(
            sessionId = 1L,
            config = cfg.copy(tagName = "高等数学", restSeconds = 10, vibrateOnPrompt = false),
            focusSeconds = 90 * 60,
            // 第 1 组：180s..190s；第 2 组：600s..610s
            offsetsSeconds = listOf(180, 190, 600, 610),
            nextPromptIndex = 0,
        )
        val snap = snapshot(plannedSeconds = 90 * 60, startedAt = startedAt).copy(
            config = plan.config,
        )

        // 还没响第一声（175s）
        val before = StandaloneUiFactory.of(snap, plan, nowMs = startedAt + 175_000L)
        assertEquals("高等数学", before.subjectLabel)
        assertFalse(before.vibrateOnPrompt)
        assertEquals(0, before.firedChimeCount)
        assertNull(before.microBreakRemainingSeconds)

        // 正在第 1 组微休息窗口内（183s → 还剩 7s）
        val inBreak = StandaloneUiFactory.of(snap, plan, nowMs = startedAt + 183_000L)
        assertEquals(1, inBreak.firedChimeCount)
        assertEquals(7, inBreak.microBreakRemainingSeconds)

        // 走完第 1 组（195s），未到第 2 组
        val afterFirst = StandaloneUiFactory.of(snap, plan, nowMs = startedAt + 195_000L)
        assertEquals(1, afterFirst.firedChimeCount)
        assertNull(afterFirst.microBreakRemainingSeconds)

        // 进入第 2 组微休息（604s → 还剩 6s，已响 2 次）
        val secondBreak = StandaloneUiFactory.of(snap, plan, nowMs = startedAt + 604_000L)
        assertEquals(2, secondBreak.firedChimeCount)
        assertEquals(6, secondBreak.microBreakRemainingSeconds)
    }
}
