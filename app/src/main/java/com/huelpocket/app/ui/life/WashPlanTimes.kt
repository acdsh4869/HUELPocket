package com.huelpocket.app.ui.life

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 每种洗衣模式的默认时长（分钟）+ 用户自定义值。
 *
 * 为什么不用官方的 remainTime：实测 `goods/normal/details` 在机器工作时 remainTime 恒为 0，
 * 订单接口又没有 endTime/payTime，只剩 markMinutes（购买分钟数，且桶自洁给的是 5 分钟）。
 * 所以倒计时改成「按选择的模式走本地时钟」，默认值按官方套餐标称时长，用户可逐项改。
 */
internal object WashPlanTimes {

    /** 官方套餐实测到的模式（goods/normal/skus） */
    val defaults: List<Pair<String, Int>> = listOf(
        "桶自洁" to 6,
        "快洗" to 25,
        "标准洗" to 35,
        "大物洗" to 40,
        "单脱" to 10,
        "单洗" to 20,
        "烘干" to 45,
    )

    private const val PREFS = "wash_plan_times"
    private const val FALLBACK = 30

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * 某模式的分钟数：用户改过 > 官方套餐标称（sku.unit / 订单 markMinutes）> 内置默认 > 30。
     */
    fun minutesOf(context: Context, mode: String, officialMinutes: Int = 0): Int {
        val saved = prefs(context).getInt(key(mode), 0)
        if (saved > 0) return saved
        if (officialMinutes > 0) return officialMinutes
        return defaults.firstOrNull { it.first == mode }?.second ?: FALLBACK
    }

    fun save(context: Context, mode: String, minutes: Int) {
        if (mode.isBlank() || minutes !in 1..180) return
        prefs(context).edit().putInt(key(mode), minutes).apply()
    }

    private fun key(mode: String) = "m_" + mode.take(20)
}

/**
 * 本机洗衣计时（扫码后自己开的倒计时，不依赖官方订单）。
 *
 * 与官方订单互不干扰：官方有单时也能显示，这里只是「我知道我什么时候开始洗的」。
 */
data class LocalWash(
    val id: Long,
    val machineName: String,
    val mode: String,
    val minutes: Int,
    val startAt: Long,
    /** 官方订单号：同一订单全生命周期只建一条计时器（去重键） */
    val orderNo: String = "",
    /** 设备状态异常（remainTime=0 但 code=2），不再重建计时器，UI 显示异常文案 */
    val abnormal: Boolean = false,
) {
    fun endAt(): Long = startAt + minutes * 60_000L
    fun remainSeconds(now: Long): Int = ((endAt() - now) / 1000).toInt().coerceAtLeast(0)
}

internal object WashTimerStore {
    private const val PREFS = "wash_timers"
    private const val KEY = "list"

    /** 已通知去重：`"${'$'}{w.id}:${'$'}{w.endAt()}"` → 时间戳（48 小时后惰性清理） */
    private const val NOTIFIED_PREFS = "wash_notified"
    private const val NOTIFIED_KEY = "list"
    private const val NOTIFIED_TTL = 48 * 60 * 60_000L

    /** 串行化本机计时器列表与已通知去重表的读-改-写（RMW），避免前台 tick 与后台闹钟并发覆盖 */
    private val lock = Any()

    /**
     * 变更版本号：每次 [write] 自增。
     *
     * 首页「洗衣倒计时」卡与生活页读的是同一份自动计时列表，两边都订阅它即可实时同步
     * （不需要事件总线，也不需要把列表塞进 DataStore）。
     */
    private val _changeVersion = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changeVersion.asStateFlow()

    // 行格式：id|machine|mode|minutes|startAt|orderNo|abnormal
    fun read(context: Context): List<LocalWash> = synchronized(lock) {
        readLocked(context)
    }

    private fun readLocked(context: Context): List<LocalWash> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        val list = raw.split("\n").mapNotNull { line ->
            val p = line.split("|")
            if (p.size < 5) return@mapNotNull null
            runCatching {
                LocalWash(
                    id = p[0].toLong(),
                    machineName = p[1],
                    mode = p[2],
                    minutes = p[3].toInt(),
                    startAt = p[4].toLong(),
                    orderNo = p.getOrNull(5).orEmpty(),
                    abnormal = p.getOrNull(6) == "1",
                )
            }.getOrNull()
        }
        return dedupeByOrder(list)
    }

    /**
     * 迁移/清理：同一订单只保留一条（取 startAt 最新的），
     * 没有订单号的旧数据按「机器+模式+开始时间」合并。
     */
    private fun dedupeByOrder(list: List<LocalWash>): List<LocalWash> {
        val byKey = LinkedHashMap<String, LocalWash>()
        list.sortedBy { it.startAt }.forEach { w ->
            val key = if (w.orderNo.isNotBlank()) "o:" + w.orderNo
            else "m:" + w.machineName + "|" + w.mode + "|" + (w.startAt / 60_000L)
            byKey[key] = w
        }
        return byKey.values.toList()
    }

    fun write(context: Context, list: List<LocalWash>) = synchronized(lock) {
        writeLocked(context, list)
    }

    private fun writeLocked(context: Context, list: List<LocalWash>) {
        val raw = dedupeByOrder(list).joinToString("\n") { w ->
            listOf(
                w.id, w.machineName, w.mode, w.minutes, w.startAt, w.orderNo,
                if (w.abnormal) "1" else "0",
            ).joinToString("|")
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, raw).apply()
        _changeVersion.update { it + 1L }
    }

    /** 这个订单是否处理过（查订单台账，唯一判据；台账不随计时器删除） */
    fun hasOrder(context: Context, orderNo: String): Boolean =
        OrderLedger.stateOf(context, orderNo) != null

    /** 新开一条；同一订单/同一台机器的旧记录先清掉 */
    fun start(
        context: Context,
        machineName: String,
        mode: String,
        minutes: Int,
        startAt: Long = System.currentTimeMillis(),
        orderNo: String = "",
    ): LocalWash = synchronized(lock) {
        val now = System.currentTimeMillis()
        val existing = readLocked(context)
        val keep = existing.filter {
            it.orderNo != orderNo && it.machineName != machineName && it.endAt() > now ||
                it.abnormal   // 异常态保留，等机器恢复空闲再清
        }
        // id 用「当前时间」单调递增：同一毫秒内开多台（或补录多单）时
        // 若直接用 now 会撞 id，后写入的记录会覆盖前一条的显示/闹钟状态
        val id = maxOf(now, (existing.maxOfOrNull { it.id } ?: 0L) + 1L)
        val item = LocalWash(
            id = id,
            machineName = machineName,
            mode = mode,
            minutes = minutes,
            startAt = if (startAt > 0) startAt else now,
            orderNo = orderNo,
        )
        writeLocked(context, keep + item)
        item
    }

    /**
     * 用官方 remainTime 校准本地开始时间（显示层以官方为准）。
     *
     * @return `oldEndAt to newEndAt`（毫秒）；没有可校准的计时返回 null。
     *         调用方据此判断是否需要重排闹钟（见 [com.huelpocket.app.reminder.LaundryTimerLogic.shouldRecalibrateAlarm]）。
     */
    fun calibrate(
        context: Context,
        orderNo: String,
        remainSeconds: Int,
        now: Long = System.currentTimeMillis(),
    ): Pair<Long, Long>? = synchronized(lock) {
        if (orderNo.isBlank() || remainSeconds <= 0) return@synchronized null
        var changed: Pair<Long, Long>? = null
        val list = readLocked(context).map { w ->
            if (w.orderNo == orderNo && !w.abnormal) {
                val oldEndAt = w.endAt()
                val next = w.copy(startAt = now - (w.minutes * 60_000L - remainSeconds * 1000L))
                // 校准量级可能极小（轮询抖动），内容没变就不写盘 —— 避免无意义的版本号抖动
                if (next.startAt != w.startAt) changed = oldEndAt to next.endAt()
                next
            } else {
                w
            }
        }
        if (changed != null) writeLocked(context, list)
        changed
    }

    /**
     * 顺延某台自动洗衣机的结束时刻（「+5 分钟」）。
     *
     * 只平移 `startAt`、保留 `minutes`，这样 `endAt()` 精确等于目标时刻，不产生取整误差。
     *
     * @return 顺延后的新项；id 不存在或该项已被标记异常时返回 null（异常单不该再被顺延）
     */
    fun extend(
        context: Context,
        id: Long,
        extraMinutes: Int = 5,
        now: Long = System.currentTimeMillis(),
    ): LocalWash? = synchronized(lock) {
        val extra = extraMinutes.coerceAtLeast(1)
        var updated: LocalWash? = null
        val list = readLocked(context).map { w ->
            if (w.id == id && !w.abnormal) {
                val newEndAt = maxOf(w.endAt(), now) + extra * 60_000L
                val next = w.copy(startAt = newEndAt - w.minutes * 60_000L)
                updated = next
                next
            } else {
                w
            }
        }
        if (updated != null) writeLocked(context, list)
        updated
    }

    fun markAbnormal(context: Context, orderNo: String, abnormal: Boolean = true) = synchronized(lock) {
        val list = readLocked(context).map { if (it.orderNo == orderNo) it.copy(abnormal = abnormal) else it }
        writeLocked(context, list)
    }

    /** 启动迁移：把现存计时器的 orderNo 补写进订单台账（不重置计时器本身） */
    fun migrateToLedger(context: Context) {
        read(context).forEach { w ->
            if (w.orderNo.isNotBlank() && OrderLedger.stateOf(context, w.orderNo) == null) {
                OrderLedger.mark(context, w.orderNo, if (w.abnormal) OrderLedger.ABNORMAL else OrderLedger.STARTED)
            }
        }
    }

    fun remove(context: Context, id: Long) = synchronized(lock) {
        writeLocked(context, readLocked(context).filterNot { it.id == id })
    }

    // ── 已通知去重 ────────────────────────────────────────────────────

    /**
     * 这台洗衣机的**这个结束时刻**是否已经提醒过。
     *
     * 键里带 `endAt()`：顺延 +5 分钟会得到新的结束时刻，因此顺延后仍会正常再提醒一次；
     * 而同一个结束时刻绝不会重复弹通知（闹钟与前台归零可能同时命中）。
     */
    fun isNotified(context: Context, wash: LocalWash): Boolean = synchronized(lock) {
        readNotified(context).containsKey(notifiedKey(wash))
    }

    fun markNotified(context: Context, wash: LocalWash) = synchronized(lock) {
        val map = readNotified(context)
        map[notifiedKey(wash)] = System.currentTimeMillis()
        writeNotified(context, map)
    }

    private fun notifiedKey(wash: LocalWash): String = wash.id.toString() + ":" + wash.endAt()

    /** 读已通知台账，顺手惰性清理 48 小时以上的条目（不额外加定时任务） */
    private fun readNotified(context: Context): MutableMap<String, Long> {
        val raw = context.getSharedPreferences(NOTIFIED_PREFS, Context.MODE_PRIVATE)
            .getString(NOTIFIED_KEY, null) ?: return mutableMapOf()
        val now = System.currentTimeMillis()
        val map = mutableMapOf<String, Long>()
        raw.split("\n").forEach { line ->
            val p = line.split("|")
            if (p.size < 2) return@forEach
            val ts = p[1].toLongOrNull() ?: return@forEach
            if (now - ts > NOTIFIED_TTL) return@forEach
            map[p[0]] = ts
        }
        return map
    }

    private fun writeNotified(context: Context, map: Map<String, Long>) {
        val raw = map.entries.joinToString("\n") { (k, ts) -> k + "|" + ts }
        context.getSharedPreferences(NOTIFIED_PREFS, Context.MODE_PRIVATE).edit()
            .putString(NOTIFIED_KEY, raw).apply()
    }

    /** 清掉已经到点的 */
    /**
     * 只清理计时器显示记录；订单台账（OrderLedger）不受影响。
     *
     * `abnormal` 必须豁免：标记异常的前提就是 `now >= endAt`，若照常删除，
     * 异常行活不过标记它的同一个刷新周期，「设备状态异常·待官方处理」永远显示不出来。
     * 异常行的移除交给 `reconcileTimers()` 第三分支（机器恢复空闲时）。
     */
    fun prune(context: Context, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val current = readLocked(context)
        val alive = current.filter { it.endAt() > now || it.abnormal }
        if (alive.size != current.size) writeLocked(context, alive)
    }
}

/**
 * 订单台账：`orderNo -> state(started/done/abnormal) + 时间戳`。
 *
 * 为什么单独存：计时器到点会被 `WashTimerStore.prune()` 删掉，若把「这个订单处理过没有」
 * 记在计时器上，prune 之后判重就会失效，导致同一笔卡住的订单反复重建计时器（实测 17 号）。
 * 惰性过期：读写时顺手过滤 24 小时以上的条目，不额外加定时任务。
 */
internal object OrderLedger {
    const val STARTED = "started"
    const val DONE = "done"
    const val ABNORMAL = "abnormal"

    private const val PREFS = "handled_orders"
    private const val KEY = "list"
    private const val TTL = 24 * 60 * 60_000L

    private val lock = Any()

    private fun readAll(context: Context): MutableMap<String, Pair<String, Long>> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return mutableMapOf()
        val now = System.currentTimeMillis()
        val map = mutableMapOf<String, Pair<String, Long>>()
        raw.split("\n").forEach { line ->
            val p = line.split("|")
            if (p.size < 3) return@forEach
            val ts = p[2].toLongOrNull() ?: return@forEach
            if (now - ts > TTL) return@forEach   // 惰性清理过期项
            map[p[0]] = p[1] to ts
        }
        return map
    }

    private fun writeAll(context: Context, map: Map<String, Pair<String, Long>>) {
        val raw = map.entries.joinToString("\n") { (k, v) -> k + "|" + v.first + "|" + v.second }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, raw).apply()
    }

    fun stateOf(context: Context, orderNo: String): String? = synchronized(lock) {
        if (orderNo.isBlank()) return@synchronized null
        readAll(context)[orderNo]?.first
    }

    fun mark(context: Context, orderNo: String, state: String) = synchronized(lock) {
        if (orderNo.isBlank()) return@synchronized
        val map = readAll(context)
        map[orderNo] = state to System.currentTimeMillis()
        writeAll(context, map)
    }

    /** dump 用：返回 orderNo=state(时间) 的可读列表 */
    fun dump(context: Context): List<String> = synchronized(lock) {
        readAll(context).map { (k, v) -> k + "=" + v.first + "(" + v.second + ")" }
    }
}
