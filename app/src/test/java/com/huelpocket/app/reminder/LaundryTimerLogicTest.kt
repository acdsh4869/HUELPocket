package com.huelpocket.app.reminder

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动洗衣提醒的纯逻辑单测（多机链式排程 / 合并窗口 / 校准防抖 / 通知文案 / 格式化）。
 *
 * 所有时间都写成「固定 now + 固定偏移」，不读系统时钟 ——
 * 合并窗口、到期容差这类边界一旦依赖真实时间就会偶发失败。
 */
class LaundryTimerLogicTest {

    /** 固定基准时刻：2026-03-02 12:00:00（Asia/Shanghai） */
    private val now: Long = java.time.LocalDateTime.of(2026, 3, 2, 12, 0)
        .atZone(ZoneId.of("Asia/Shanghai"))
        .toInstant()
        .toEpochMilli()

    // ── mm:ss 格式化 ────────────────────────────────────────────────────

    @Test
    fun `countdown format pads minutes and seconds`() {
        assertEquals("0 秒应显示 00:00", "00:00", LaundryTimerLogic.formatCountdown(0))
        assertEquals("负数按 0 处理", "00:00", LaundryTimerLogic.formatCountdown(-5))

        // 不足 10 分钟：分钟位补零
        assertEquals("9 分 5 秒应补零", "09:05", LaundryTimerLogic.formatCountdown(9 * 60 + 5))
        assertEquals("1 秒显示 00:01", "00:01", LaundryTimerLogic.formatCountdown(1))
        assertEquals("59 秒显示 00:59", "00:59", LaundryTimerLogic.formatCountdown(59))

        // 超过 60 分钟不回绕
        assertEquals("95 分钟不回绕成 35 分", "95:00", LaundryTimerLogic.formatCountdown(95 * 60))
        assertEquals("65 分 30 秒", "65:30", LaundryTimerLogic.formatCountdown(65 * 60 + 30))
    }

    // ── 完成时刻格式化 ──────────────────────────────────────────────────

    @Test
    fun `end clock formats as hh mm in the given zone`() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-03-02 12:00 + 35 分钟 = 12:35
        assertEquals(
            "完成时刻按 HH:mm 显示",
            "12:35",
            LaundryTimerLogic.formatEndClock(now + 35 * 60_000L, zone),
        )
        assertEquals(
            "0 点补零",
            "00:05",
            LaundryTimerLogic.formatEndClock(now - 12 * 60 * 60_000L + 5 * 60_000L, zone),
        )
    }

    // ── 自动洗衣：多机链式排程 ──────────────────────────────────────

    private fun autoWash(
        id: Long,
        endAt: Long,
        machine: String = "${id}号机",
        mode: String = "标准洗",
        abnormal: Boolean = false,
        notified: Boolean = false,
    ) = AutoWashItem(
        id = id,
        machineName = machine,
        mode = mode,
        endAtEpochMillis = endAt,
        abnormal = abnormal,
        notified = notified,
    )

    @Test
    fun `plan picks the earliest machine first`() {
        val washes = listOf(
            autoWash(1, now + 40 * 60_000L),
            autoWash(2, now + 20 * 60_000L),
            autoWash(3, now + 30 * 60_000L),
        )
        val batch = LaundryTimerLogic.planNextAutoWashReminder(washes, now)
        assertEquals("应选中最早结束的那台", now + 20 * 60_000L, batch?.triggerAtMillis)
        assertEquals("该批只包含最早一台", listOf(2L), batch?.items?.map { it.id })
    }

    @Test
    fun `plan chains to the next machine after the first is notified`() {
        val washes = listOf(
            autoWash(1, now + 20 * 60_000L, notified = true),
            autoWash(2, now + 30 * 60_000L),
            autoWash(3, now + 40 * 60_000L),
        )
        val batch = LaundryTimerLogic.planNextAutoWashReminder(washes, now)
        assertEquals("已通知的第一台应被跳过", now + 30 * 60_000L, batch?.triggerAtMillis)
        assertEquals("链式指向第二台", listOf(2L), batch?.items?.map { it.id })

        // 全部标记已通知 → 没有下一批
        val allDone = washes.map { it.copy(notified = true) }
        assertEquals(
            "全部已通知后不再排闹钟",
            null,
            LaundryTimerLogic.planNextAutoWashReminder(allDone, now),
        )
    }

    @Test
    fun `plan merges machines finishing within the merge window`() {
        val washes = listOf(
            autoWash(1, now + 20 * 60_000L, machine = "B机"),
            autoWash(2, now + 20 * 60_000L + 15_000L, machine = "A机"),
            autoWash(3, now + 20 * 60_000L + 15_001L, machine = "C机"),
        )
        val batch = LaundryTimerLogic.planNextAutoWashReminder(washes, now)
        assertEquals("触发时刻取最早结束", now + 20 * 60_000L, batch?.triggerAtMillis)
        assertEquals(
            "窗口内（含边界）的两台合并为同一批，按结束时刻/机器名排序",
            listOf(1L, 2L),
            batch?.items?.map { it.id },
        )
        assertEquals(
            "窗口外的第三台留给下一批",
            listOf(3L),
            LaundryTimerLogic.planNextAutoWashReminder(
                washes.map { if (it.id == 1L || it.id == 2L) it.copy(notified = true) else it },
                now,
            )?.items?.map { it.id },
        )
    }

    @Test
    fun `plan skips abnormal and expired machines`() {
        val washes = listOf(
            autoWash(1, now - 1_000L),                       // 已过期
            autoWash(2, now + 10 * 60_000L, abnormal = true), // 异常
            autoWash(3, now + 25 * 60_000L),
        )
        val batch = LaundryTimerLogic.planNextAutoWashReminder(washes, now)
        assertEquals("只留下正常且未到期的", listOf(3L), batch?.items?.map { it.id })
        assertEquals("触发时刻是那台的结束时刻", now + 25 * 60_000L, batch?.triggerAtMillis)
    }

    @Test
    fun `plan returns null when nothing is pending`() {
        assertEquals("空列表返回 null", null, LaundryTimerLogic.planNextAutoWashReminder(emptyList(), now))
        assertEquals(
            "全部已过期返回 null",
            null,
            LaundryTimerLogic.planNextAutoWashReminder(
                listOf(autoWash(1, now - 60_000L), autoWash(2, now - 1L)),
                now,
            ),
        )
        assertEquals(
            "全部异常返回 null",
            null,
            LaundryTimerLogic.planNextAutoWashReminder(
                listOf(autoWash(1, now + 60_000L, abnormal = true)),
                now,
            ),
        )
        assertEquals(
            "全部已通知返回 null",
            null,
            LaundryTimerLogic.planNextAutoWashReminder(
                listOf(autoWash(1, now + 60_000L, notified = true)),
                now,
            ),
        )
    }

    @Test
    fun `plan treats exactly-now as expired and the next instant as pending`() {
        assertEquals(
            "结束时刻恰好等于 now 视为已过期",
            null,
            LaundryTimerLogic.planNextAutoWashReminder(listOf(autoWash(1, now)), now),
        )
        assertEquals(
            "结束时刻比 now 大 1 毫秒即待提醒",
            listOf(1L),
            LaundryTimerLogic.planNextAutoWashReminder(listOf(autoWash(1, now + 1L)), now)
                ?.items?.map { it.id },
        )
    }

    // ── 30 秒校准防抖 ────────────────────────────────────────────────

    @Test
    fun `recalibrate is false for jitter within the threshold`() {
        assertEquals("常量应为 30 秒", 30_000L, LAUNDRY_ALARM_RECALIBRATE_DEBOUNCE_MS)
        assertFalse(
            "无偏差不重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now),
        )
        assertFalse(
            "15 秒偏差不重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 15_000L),
        )
        assertFalse(
            "偏差恰好 30 秒（边界）也不重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 30_000L),
        )
        assertFalse(
            "负方向恰好 30 秒也不重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now - 30_000L),
        )
    }

    @Test
    fun `recalibrate is true once the shift exceeds the threshold`() {
        assertTrue(
            "偏差 30001 毫秒应重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 30_001L),
        )
        assertTrue(
            "偏差 60 秒应重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 60_000L),
        )
        assertTrue(
            "负方向偏差 30001 毫秒同样重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now - 30_001L),
        )
        assertTrue(
            "负方向偏差 60 秒同样重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now - 60_000L),
        )
        assertTrue(
            "自定义阈值生效",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 5_000L, thresholdMillis = 1_000L),
        )
        assertFalse(
            "自定义阈值内不重排",
            LaundryTimerLogic.shouldRecalibrateAlarm(now, now + 500L, thresholdMillis = 1_000L),
        )
    }

    // ── 到期查找与通知文案 ──────────────────────────────────────────

    @Test
    fun `findDueAutoWashes honours tolerance and filters`() {
        val washes = listOf(
            autoWash(1, now - 60_000L),
            autoWash(2, now + 5_000L),
            autoWash(3, now + 10_000L),                     // 恰好落在默认容差边界
            autoWash(4, now + 10_001L),                     // 超出容差
            autoWash(5, now - 1_000L, abnormal = true),
            autoWash(6, now - 1_000L, notified = true),
        )
        assertEquals(
            "默认 10 秒容差内到期、未异常、未通知的项",
            listOf(1L, 2L, 3L),
            LaundryTimerLogic.findDueAutoWashes(washes, now).map { it.id },
        )
        assertEquals(
            "零容差只看真正到期的",
            listOf(1L),
            LaundryTimerLogic.findDueAutoWashes(washes, now, toleranceMillis = 0L).map { it.id },
        )
        assertEquals(
            "没有到期项时返回空列表",
            emptyList<Long>(),
            LaundryTimerLogic.findDueAutoWashes(
                listOf(autoWash(1, now + 60 * 60_000L)),
                now,
            ).map { it.id },
        )
    }

    @Test
    fun `auto wash notification text for a single machine`() {
        val (title, body) = LaundryTimerLogic.formatAutoWashNotification(
            listOf(autoWash(1, now + 60_000L, machine = "3号机", mode = "快洗")),
        )
        assertEquals("单台标题", "洗衣完成 · 请及时取衣", title)
        assertEquals("单台正文为「机器 · 模式」", "3号机 · 快洗", body)
    }

    @Test
    fun `auto wash notification text for multiple machines`() {
        val items = listOf(
            autoWash(1, now + 60_000L, machine = "3号机", mode = "快洗"),
            autoWash(2, now + 60_000L, machine = "5号机", mode = "标准洗"),
        )
        val (title, body) = LaundryTimerLogic.formatAutoWashNotification(items)
        assertEquals("多台标题带数量", "2 台洗衣完成 · 请及时取衣", title)
        assertTrue("正文包含第一台机器名", body.contains("3号机"))
        assertTrue("正文包含第一台模式", body.contains("快洗"))
        assertTrue("正文包含第二台机器名", body.contains("5号机"))
        assertTrue("正文包含第二台模式", body.contains("标准洗"))

        val (threeTitle, threeBody) = LaundryTimerLogic.formatAutoWashNotification(
            items + autoWash(3, now + 60_000L, machine = "7号机", mode = "强力洗"),
        )
        assertEquals("三台标题带数量", "3 台洗衣完成 · 请及时取衣", threeTitle)
        assertTrue("正文包含第三台", threeBody.contains("7号机"))
    }

    @Test
    fun `auto wash notification with empty list falls back to a safe title`() {
        val (title, body) = LaundryTimerLogic.formatAutoWashNotification(emptyList())
        assertEquals("空列表也给出可用标题", "洗衣完成 · 请及时取衣", title)
        assertEquals("空列表正文为空串", "", body)
    }
}
