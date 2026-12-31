package com.huelpocket.app.reminder

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 闹钟校准防抖阈值（毫秒）：官方 remainTime 每轮轮询都会小幅抖动，
 * 偏差不超过 30 秒就不重排闹钟，避免每 15 秒一次无意义的 AlarmManager 写操作。
 */
const val LAUNDRY_ALARM_RECALIBRATE_DEBOUNCE_MS = 30_000L

/** 多台几乎同时洗完时的合并窗口（毫秒）：窗口内的洗衣机合成一条通知，不连弹三条 */
const val AUTO_WASH_MERGE_WINDOW_MS = 15_000L

/**
 * 一台自动识别的洗衣机（胖乖订单反推），与 Android 无关，便于单测。
 *
 * @param endAtEpochMillis 预计洗完的时刻（epoch ms）
 * @param abnormal 设备状态异常（remainTime=0 但 code=2）：永不提醒，避免误报
 * @param notified 这个结束时刻已经发过通知（去重）
 */
data class AutoWashItem(
    val id: Long,
    val machineName: String,
    val mode: String,
    val endAtEpochMillis: Long,
    val abnormal: Boolean = false,
    val notified: Boolean = false,
)

/** 下一批要响的自动洗衣提醒：触发时刻 + 该批包含的洗衣机 */
data class AutoWashReminderBatch(
    val triggerAtMillis: Long,
    val items: List<AutoWashItem>,
)

/**
 * 自动洗衣提醒的纯逻辑：链式排程、到期查找、通知文案与时间格式化。
 *
 * 全部是纯函数（不碰 Android、不读系统时钟），所有时间点都由调用方传入，
 * 这样多机链式排程与合并窗口的边界都能被单测精确覆盖。
 */
object LaundryTimerLogic {

    /**
     * 校准防抖：只有预计结束时刻的**偏差严格大于**阈值时才需要重排闹钟。
     *
     * 阈值取 `>` 而不是 `>=`：正好 30 秒的抖动属于「无意义重排」范围。
     */
    fun shouldRecalibrateAlarm(
        oldEndAtMillis: Long,
        newEndAtMillis: Long,
        thresholdMillis: Long = LAUNDRY_ALARM_RECALIBRATE_DEBOUNCE_MS,
    ): Boolean = kotlin.math.abs(newEndAtMillis - oldEndAtMillis) > thresholdMillis

    /** 还该提醒的自动洗衣机：跳过异常、已通知、已过期的项 */
    private fun activeAutoWashes(washes: List<AutoWashItem>, nowMillis: Long): List<AutoWashItem> =
        washes.filter { !it.abnormal && !it.notified && it.endAtEpochMillis > nowMillis }

    /**
     * 算出**下一批**要响的自动洗衣提醒（链式排程的核心：一次只预约最近的一台）。
     *
     * 1. 过滤异常 / 已通知 / 已过期；
     * 2. 取最早的结束时刻 `minEnd`，把 `[minEnd, minEnd + mergeWindow]` 内的机器归为同一批；
     * 3. 按结束时刻、机器名排序，保证结果稳定（单测可预期）。
     *
     * @return 没有待提醒的机器时返回 null
     */
    fun planNextAutoWashReminder(
        washes: List<AutoWashItem>,
        nowMillis: Long,
        mergeWindowMillis: Long = AUTO_WASH_MERGE_WINDOW_MS,
    ): AutoWashReminderBatch? {
        val active = activeAutoWashes(washes, nowMillis)
        if (active.isEmpty()) return null
        val minEnd = active.minOf { it.endAtEpochMillis }
        val window = mergeWindowMillis.coerceAtLeast(0L)
        val batch = active
            .filter { it.endAtEpochMillis <= minEnd + window }
            .sortedWith(compareBy({ it.endAtEpochMillis }, { it.machineName }))
        return AutoWashReminderBatch(triggerAtMillis = minEnd, items = batch)
    }

    /** 当前已经到期（含 [toleranceMillis] 容差）且还没提醒过的自动洗衣机 */
    fun findDueAutoWashes(
        washes: List<AutoWashItem>,
        nowMillis: Long,
        toleranceMillis: Long = 10_000L,
    ): List<AutoWashItem> {
        val cutoff = nowMillis + toleranceMillis.coerceAtLeast(0L)
        return washes
            .filter { !it.abnormal && !it.notified && it.endAtEpochMillis <= cutoff }
            .sortedWith(compareBy({ it.endAtEpochMillis }, { it.machineName }))
    }

    /**
     * 自动洗衣完成通知的 (title, body)。
     *
     * 单台：「洗衣完成，记得及时取衣」+「机器 · 模式」；
     * 多台：「N 台洗衣机已完成，记得取衣」+ 各机器名与模式依次拼接。
     */
    fun formatAutoWashNotification(items: List<AutoWashItem>): Pair<String, String> {
        if (items.isEmpty()) return "洗衣完成 · 请及时取衣" to ""
        if (items.size == 1) {
            val item = items.first()
            return "洗衣完成 · 请及时取衣" to (item.machineName + " · " + item.mode)
        }
        val title = "${items.size} 台洗衣完成 · 请及时取衣"
        val body = items.joinToString("；") { it.machineName + " · " + it.mode }
        return title to body
    }

    /** `mm:ss`；超过 60 分钟不回绕（95 分钟显示 `95:00`），不足 10 分钟补零 */
    fun formatCountdown(remainingSeconds: Int): String {
        val safe = remainingSeconds.coerceAtLeast(0)
        val minutes = safe / 60
        val seconds = safe % 60
        return "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    }

    /** 预计完成时刻 `HH:mm`（按 [zoneId] 时区，默认本机时区） */
    fun formatEndClock(
        endAtEpochMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = END_CLOCK_FORMAT.withZone(zoneId).format(Instant.ofEpochMilli(endAtEpochMillis))

    private val END_CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
}
