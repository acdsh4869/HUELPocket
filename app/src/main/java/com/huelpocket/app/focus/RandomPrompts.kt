package com.huelpocket.app.focus

import java.util.Random
import kotlinx.serialization.Serializable
import com.huelpocket.app.domain.FocusStats

/**
 * 随机提示的配置 —— 设置页改的就是这三个值。
 *
 * 默认关闭：随机提示本质是"故意打断"，只对主动开启它的人存在。
 */
@Serializable
data class RandomPromptConfig(
    val enabled: Boolean = false,
    val minMinutes: Int = 3,
    val maxMinutes: Int = 8,
    /** 用哪一款提示音（[FocusPromptSound.stableId]）；未知 id 在读取时回退默认款 */
    val soundId: String = FocusPromptSound.DEFAULT.stableId,
    /** 本次学习科目（对应 focus_tags）；0 = 还没选，落记录时用 [FocusStats.DEFAULT_SUBJECT] */
    val tagId: Long = 0L,
    val tagName: String = "",
) {
    /** 1 ≤ min ≤ max 才算合法配置；脏数据一律先 [sanitized] 再生成计划 */
    val valid: Boolean get() = minMinutes in 1..maxMinutes

    fun sanitized(): RandomPromptConfig {
        val lo = minMinutes.coerceIn(1, MAX_MINUTES)
        val hi = maxMinutes.coerceIn(lo, MAX_MINUTES)
        return copy(minMinutes = lo, maxMinutes = hi)
    }

    companion object {
        const val MAX_MINUTES = 240
    }
}

/**
 * 一段专注的随机提示计划。
 *
 * 关键是**只把"能重算序列的最小输入"当作真相**（seed + 配置 + 时长）：
 * [offsetsSeconds] 也落盘，但它是 seed 的纯函数结果，进程恢复后重算必然逐个相等 ——
 * 所以不会因为"又随机了一次"而提前、重复或漏响。
 *
 * [generationToken] 每次重建计划都 +1，兜底闹钟带着它投递回来时，
 * 对不上当前 token 的一律当过期事件丢掉。
 */
@Serializable
data class PromptPlan(
    val sessionId: Long = 0L,
    val generationToken: Int = 0,
    val seed: Long = 0L,
    val config: RandomPromptConfig = RandomPromptConfig(),
    /** 生成计划时的专注时长；与快照的 plannedSeconds 不一致就说明该重建了 */
    val focusSeconds: Int = 0,
    val offsetsSeconds: List<Int> = emptyList(),
    /** 下一个还没消费的提示下标；等于 size 表示本段已经没有提示可响 */
    val nextPromptIndex: Int = 0,
    /** 本次会话用哪款提示音（[FocusPromptSound.stableId]）；重建后仍是同款 */
    val soundId: String = FocusPromptSound.DEFAULT.stableId,
    // 旧版本的音轨字段已废弃：trackName/trackBytes/trackDurationSeconds 不再使用。
    // 保留默认值以兼容反序列化旧数据，读到也不崩。
    val trackName: String = "",
    val trackBytes: Long = 0L,
    val trackDurationSeconds: Int = 0,
) {
    val idle: Boolean get() = sessionId <= 0L || offsetsSeconds.isEmpty()
    val allConsumed: Boolean get() = nextPromptIndex >= offsetsSeconds.size

    /** 下一个待响提示的时刻；没有则 null */
    val nextOffsetSeconds: Int? get() = offsetsSeconds.getOrNull(nextPromptIndex)
}

/** [consumeDue] 的结果：新计划 + 该不该现在由兜底发声 + 被跳过的条数 */
data class PromptOutcome(
    val plan: PromptPlan,
    /** true = 媒体时间轴没赶上（进程死过/音频被抢），由兜底补响一条 */
    val soundNow: Boolean,
    /** 因为太旧而明确跳过的条数（不补响一串） */
    val skipped: Int,
)

/**
 * 随机提示的纯逻辑。全部无 Android 依赖，回归见 RandomPromptsTest。
 */
object RandomPrompts {

    /** 单条提示音占用的时长：末尾那条必须连它一起留在专注结束之前 */
    const val PROMPT_SECONDS = 2

    /** 迟到这里算"过期"：明确跳过，不再补响（响一个 20 分钟前的提示毫无意义） */
    const val STALE_SECONDS = 5 * 60

    /**
     * 由 seed 派生提示时刻（相对段开始的秒数，升序）。
     *
     * 间隔在 [min, max] 分钟内**闭区间**均匀抽样；最后一个提示保证
     * `offset + promptSeconds <= focusSeconds`，所以音轨末尾不会越界。
     * 专注短到连一个间隔都放不下时返回空列表（界面据此提示"这段不会有提示"）。
     */
    fun offsets(
        seed: Long,
        focusSeconds: Int,
        config: RandomPromptConfig,
        promptSeconds: Int = PROMPT_SECONDS,
    ): List<Int> {
        val c = config.sanitized()
        val lo = c.minMinutes * 60
        val hi = maxOf(lo, c.maxMinutes * 60)
        val lastAllowed = focusSeconds - promptSeconds
        if (lastAllowed <= 0) return emptyList()

        val rnd = Random(seed)
        val out = ArrayList<Int>()
        var at = 0
        while (true) {
            val gap = if (hi == lo) lo else lo + rnd.nextInt(hi - lo + 1)
            at += gap
            if (at > lastAllowed) break
            out += at
        }
        return out
    }

    /**
     * 新 seed：只保证同一台机器上不同段/不同代不撞车；
     * 可复现性由调用方**持久化 seed** 负责，不靠这里的混合强度。
     */
    fun newSeed(sessionId: Long, generationToken: Int): Long {
        val mixed = sessionId xor (generationToken.toLong() shl 32) xor System.nanoTime()
        return ((mixed * 0x5DEECE66DL) ushr 11) or 1L  // 保持非零，日志里一眼能看出"没生成过"
    }

    /**
     * 墙钟走过的秒数 → 音轨里应该已经播到哪个位置。
     *
     * 专注时间由 [com.huelpocket.app.domain.PomodoroClock] 的快照算（已扣暂停），
     * 音轨 offset 与它**同一个口径**，所以暂停/恢复后不会出现"音轨比计时快"的漂移。
     */
    fun trackOffsetSeconds(elapsedSeconds: Int): Int = elapsedSeconds.coerceAtLeast(0)

    /** 已经过去的提示下标（= 第一个还没到点的下标）；加时重建后用它跳过旧提示 */
    fun firstPendingIndex(offsetsSeconds: List<Int>, elapsedSeconds: Int): Int {
        var i = 0
        while (i < offsetsSeconds.size && offsetsSeconds[i] <= elapsedSeconds) i++
        return i
    }

    /**
     * 消费所有"到点"的提示，并决定兜底要不要补响 —— 这是媒体链路与闹钟链路的**唯一去重入口**。
     *
     * 规则：
     *  - 到点的提示一律推进 [PromptPlan.nextPromptIndex]，谁先推进谁负责，另一个必然看到"已消费"；
     *  - `mediaPlaying = true` 时不补响：声音本来就烧在音轨里，播放进度经过即已发声；
     *  - `mediaPlaying = false`（进程死过、音频被抢、服务没起来）才补响，且**只补最近一条**；
     *  - 迟过 [STALE_SECONDS] 的当作过期直接跳过，不补响一串。
     */
    fun consumeDue(plan: PromptPlan, elapsedSeconds: Int, mediaPlaying: Boolean): PromptOutcome {
        if (plan.offsetsSeconds.isEmpty()) return PromptOutcome(plan, soundNow = false, skipped = 0)

        var i = plan.nextPromptIndex
        var due = -1
        while (i < plan.offsetsSeconds.size && plan.offsetsSeconds[i] <= elapsedSeconds) {
            due = i
            i++
        }
        if (due < 0) return PromptOutcome(plan, soundNow = false, skipped = 0)

        val advanced = plan.copy(nextPromptIndex = i)
        val overdueSeconds = elapsedSeconds - plan.offsetsSeconds[due]
        val sound = !mediaPlaying && overdueSeconds <= STALE_SECONDS
        val skipped = (i - plan.nextPromptIndex) - (if (sound) 1 else 0)
        return PromptOutcome(advanced, soundNow = sound, skipped = skipped.coerceAtLeast(0))
    }

    /** 阶段结算的去重键：同一段 + 同一代只允许结算一次 */
    fun settlementKey(sessionId: Long, generationToken: Int): String = "$sessionId#$generationToken"

    /**
     * 幂等结算判定 —— ticker、音轨播完、AlarmReceiver 三个入口都走这里。
     *
     * 纯函数（把已结算集合当参数传进来）是为了单测能直接构造"重复调用"的场景；
     * 真正的集合作由引擎持有，返回 true 的那一次才允许记账/发通知/进下一阶段。
     */
    fun shouldSettle(settled: Set<String>, key: String): Boolean = key !in settled
}
