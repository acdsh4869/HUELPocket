package com.huelpocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.TimerSnapshot
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptHaptics
import com.huelpocket.app.focus.PromptPairPreset
import com.huelpocket.app.focus.PromptPlan
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.RandomPrompts
import com.huelpocket.app.focus.StandaloneSnapshot
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 番茄钟预设。
 *
 * 经典档是番茄工作法原版；深度档给需要长时间不被打断的活（写代码、写报告）；
 * 冲刺档给刷题/模拟考这类本来就要坐很久的场景。
 */
enum class TimerPreset(
    val label: String,
    val focusMinutes: Int,
    val shortBreakMinutes: Int,
    val longBreakMinutes: Int,
    val longBreakEvery: Int,
) {
    CLASSIC("经典 25/5", 25, 5, 15, 4),
    DEEP("深度 50/10", 50, 10, 20, 3),
    ENDURANCE("长跑 90/15", 90, 15, 30, 2),
    CUSTOM("自定义", 25, 5, 15, 4),
    ;

    companion object {
        fun of(name: String?): TimerPreset? = entries.firstOrNull { it.name == name }
    }
}

/** 番茄钟表盘风格（支持一键切换并自动记忆）。 */
enum class PomodoroClockStyle(val label: String) {
    PIXEL_PETAL("有机花瓣"),
    FLIP_DECK("机械翻页"),
    ;

    fun toggle(): PomodoroClockStyle = when (this) {
        PIXEL_PETAL -> FLIP_DECK
        FLIP_DECK -> PIXEL_PETAL
    }

    companion object {
        fun of(name: String?): PomodoroClockStyle =
            entries.firstOrNull { it.name == name } ?: PIXEL_PETAL
    }
}

/** 随机提示音播放页时钟风格（支持一键切换并自动记忆）。 */
enum class PromptClockStyle(val label: String) {
    ACOUSTIC_BLOOM("呼吸花环"),
    PULSE_HORIZON("脉冲声波"),
    ;

    fun toggle(): PromptClockStyle = when (this) {
        ACOUSTIC_BLOOM -> PULSE_HORIZON
        PULSE_HORIZON -> ACOUSTIC_BLOOM
    }

    companion object {
        fun of(name: String?): PromptClockStyle =
            entries.firstOrNull { it.name == name } ?: ACOUSTIC_BLOOM
    }
}

data class FocusPrefs(
    val preset: TimerPreset = TimerPreset.CLASSIC,
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    /** 几个番茄之后进长休息 */
    val longBreakEvery: Int = 4,
    /** 专注结束后自动开始休息 */
    val autoStartBreak: Boolean = true,
    /** 休息结束后自动开始下一个专注 */
    val autoStartFocus: Boolean = false,
    /** 上一次用的标签，下次默认选中 —— 减少每次都要点一下的摩擦 */
    val lastTagId: Long? = null,
    val lastTagName: String = "",
    /** 随机提示音。默认关：这是"故意打断"，只对主动开启它的人存在 */
    val randomPrompts: RandomPromptConfig = RandomPromptConfig(),
    /** 用户是否已经看过随机提示的注意事项（首次开启时主动展示一次） */
    val randomPromptsNoticeSeen: Boolean = false,
    /** 跟随番茄钟：开着 = 提示引擎只在 FOCUS 段运行，跟随暂停/恢复/阶段切换 */
    val promptFollowPomodoro: Boolean = false,
    /** 番茄钟表盘风格 */
    val pomodoroClockStyle: PomodoroClockStyle = PomodoroClockStyle.PIXEL_PETAL,
    /** 随机提示音表盘风格 */
    val promptClockStyle: PromptClockStyle = PromptClockStyle.ACOUSTIC_BLOOM,
    /** 番茄钟与随机提示音共用的触感轻震强度（0..100，步进 10；0 = 关闭） */
    val hapticIntensity: Int = PromptHaptics.DEFAULT_HAPTIC_INTENSITY,
    /** 记住上次非零轻震强度，方便播放页一键静音后再恢复原强度 */
    val lastNonZeroHapticIntensity: Int = PromptHaptics.DEFAULT_HAPTIC_INTENSITY,
) {
    val focusSeconds: Int get() = focusMinutes * 60
    val shortBreakSeconds: Int get() = shortBreakMinutes * 60
    val longBreakSeconds: Int get() = longBreakMinutes * 60

    fun plannedSeconds(phase: Phase): Int = when (phase) {
        Phase.FOCUS -> focusSeconds
        Phase.SHORT_BREAK -> shortBreakSeconds
        Phase.LONG_BREAK -> longBreakSeconds
    }
}

/**
 * 提示音设置页要的那一小撮偏好。
 *
 * 单独一个类型而不是复用 [FocusPrefs]：这一页只用到「本次时长 / 随机提示配置 / 注意事项已读」，
 * 拿整份 [FocusPrefs] 会让订阅面变大 —— 页面上任何无关偏好变化都会触发它重组。
 */
data class PromptForm(
    /** 「本次时长」，独立会话自己的时长，和番茄钟的 focusMinutes 不是一回事 */
    val sessionMinutes: Int = DEFAULT_SESSION_MINUTES,
    val config: RandomPromptConfig = RandomPromptConfig(),
    val noticeSeen: Boolean = false,
    val clockStyle: PromptClockStyle = PromptClockStyle.ACOUSTIC_BLOOM,
    val hapticIntensity: Int = PromptHaptics.DEFAULT_HAPTIC_INTENSITY,
    val lastNonZeroHapticIntensity: Int = PromptHaptics.DEFAULT_HAPTIC_INTENSITY,
) {
    companion object {
        /** 90 分钟：独立提示音最常用的单段时长，也是改动前写死的那个值 */
        const val DEFAULT_SESSION_MINUTES = 90
    }
}

private val Context.focusPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "focus_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

private fun DataStore<Preferences>.safeData(): Flow<Preferences> =
    data.catch { err ->
        if (err is IOException) emit(emptyPreferences()) else throw err
    }

/**
 * 番茄钟设置 + **正在跑的那一段**。
 *
 * 后者必须落盘：进程被系统杀掉之后要能接着走，不能白丢一个番茄。
 */
class FocusPrefsStore(context: Context, private val json: Json) {

    private val store = context.applicationContext.focusPrefsStore

    val flow: Flow<FocusPrefs> = store.safeData().map { p ->
        FocusPrefs(
            preset = TimerPreset.of(p[KEY_PRESET]) ?: presetOfMinutes(p[KEY_FOCUS]),
            focusMinutes = p[KEY_FOCUS] ?: 25,
            shortBreakMinutes = p[KEY_SHORT] ?: 5,
            longBreakMinutes = p[KEY_LONG] ?: 15,
            longBreakEvery = (p[KEY_LONG_EVERY] ?: 4).coerceIn(1, 12),
            autoStartBreak = p[KEY_AUTO_BREAK] ?: true,
            autoStartFocus = p[KEY_AUTO_FOCUS] ?: false,
            lastTagId = p[KEY_LAST_TAG_ID],
            lastTagName = p[KEY_LAST_TAG_NAME].orEmpty(),
            randomPrompts = p.toRandomPromptConfig(),
            randomPromptsNoticeSeen = p[KEY_RP_SEEN] ?: false,
            promptFollowPomodoro = p[KEY_RP_FOLLOW] ?: false,
            pomodoroClockStyle = PomodoroClockStyle.of(p[KEY_POMO_CLOCK_STYLE]),
            promptClockStyle = PromptClockStyle.of(p[KEY_PROMPT_CLOCK_STYLE]),
            hapticIntensity = p.resolveHapticIntensity(),
            lastNonZeroHapticIntensity = p.resolveLastNonZeroHapticIntensity(),
        )
    }

    /**
     * 提示音设置页的轻量流：只读它真正用到的那几项。
     *
     * 和 [flow] 的区别不只是少 map 几个字段 —— 订阅 [flow] 意味着番茄钟快照、
     * 时长预设等无关偏好一变，这一页就跟着重组；而这个页面一个都用不到。
     */
    val promptFormFlow: Flow<PromptForm> = store.safeData().map { p ->
        PromptForm(
            sessionMinutes = p[KEY_RP_SESSION_MINUTES] ?: PromptForm.DEFAULT_SESSION_MINUTES,
            config = p.toRandomPromptConfig(),
            noticeSeen = p[KEY_RP_SEEN] ?: false,
            clockStyle = PromptClockStyle.of(p[KEY_PROMPT_CLOCK_STYLE]),
            hapticIntensity = p.resolveHapticIntensity(),
            lastNonZeroHapticIntensity = p.resolveLastNonZeroHapticIntensity(),
        )
    }

    private fun Preferences.resolveHapticIntensity(): Int {
        val stored = this[KEY_HAPTIC_INTENSITY]
        if (stored != null) return PromptHaptics.normalizeIntensity(stored)
        // 兼容旧开关：曾手动关闭过轻震则映射为 0，否则默认 60%
        return if (this[KEY_RP_VIBRATE] == false) 0 else PromptHaptics.DEFAULT_HAPTIC_INTENSITY
    }

    private fun Preferences.resolveLastNonZeroHapticIntensity(): Int {
        val stored = this[KEY_HAPTIC_LAST_NON_ZERO]
        return if (stored != null && stored > 0) {
            PromptHaptics.normalizeIntensity(stored)
        } else {
            PromptHaptics.DEFAULT_HAPTIC_INTENSITY
        }
    }

    /**
     * 随机提示配置的唯一解析口径。
     *
     * [flow] 与 [promptFormFlow] 都走它 —— 分开写两份，迟早有一处忘了加默认值，
     * 于是「设置页显示 10 秒、引擎按别的值跑」这类漂移又回来了。
     */
    private fun Preferences.toRandomPromptConfig(): RandomPromptConfig = RandomPromptConfig(
        enabled = this[KEY_RP_ENABLED] ?: false,
        minMinutes = this[KEY_RP_MIN] ?: 3,
        maxMinutes = this[KEY_RP_MAX] ?: 8,
        // 旧版本没存过这项，默认 10 秒（与以前写死的常量一致，升级后行为不变）
        restSeconds = this[KEY_RP_REST] ?: RandomPrompts.MICRO_BREAK_SECONDS,
        soundId = this[KEY_RP_SOUND] ?: PromptPairPreset.CLASSIC.first.stableId,
        soundIdSecond = this[KEY_RP_SOUND_2] ?: PromptPairPreset.CLASSIC.second.stableId,
        vibrateOnPrompt = this.resolveHapticIntensity() > 0,
    )

    val snapshotFlow: Flow<TimerSnapshot> = store.safeData().map { p ->
        p[KEY_SNAPSHOT]?.let { raw ->
            runCatching { json.decodeFromString<TimerSnapshot>(raw) }.getOrNull()
        } ?: TimerSnapshot()
    }

    suspend fun current(): FocusPrefs = flow.first()

    suspend fun setPreset(preset: TimerPreset) = store.edit { p ->
        p[KEY_PRESET] = preset.name
        if (preset != TimerPreset.CUSTOM) {
            p[KEY_FOCUS] = preset.focusMinutes
            p[KEY_SHORT] = preset.shortBreakMinutes
            p[KEY_LONG] = preset.longBreakMinutes
            p[KEY_LONG_EVERY] = preset.longBreakEvery
        }
    }

    /** 手动改任意一项 → 预设自动变成"自定义" */
    suspend fun setDurations(focus: Int, short: Int, long: Int, every: Int) = store.edit { p ->
        p[KEY_PRESET] = TimerPreset.CUSTOM.name
        p[KEY_FOCUS] = focus.coerceIn(1, 240)
        p[KEY_SHORT] = short.coerceIn(1, 120)
        p[KEY_LONG] = long.coerceIn(1, 180)
        p[KEY_LONG_EVERY] = every.coerceIn(1, 12)
    }

    suspend fun setAutoStart(breakAfterFocus: Boolean, focusAfterBreak: Boolean) = store.edit { p ->
        p[KEY_AUTO_BREAK] = breakAfterFocus
        p[KEY_AUTO_FOCUS] = focusAfterBreak
    }

    suspend fun rememberTag(id: Long?, name: String) = store.edit { p ->
        if (id == null || name.isBlank()) {
            p.remove(KEY_LAST_TAG_ID)
            p.remove(KEY_LAST_TAG_NAME)
        } else {
            p[KEY_LAST_TAG_ID] = id
            p[KEY_LAST_TAG_NAME] = name
        }
    }

    suspend fun saveSnapshot(s: TimerSnapshot) = store.edit { p ->
        p[KEY_SNAPSHOT] = json.encodeToString(s)
    }

    suspend fun clearSnapshot() = store.edit { it.remove(KEY_SNAPSHOT) }

    suspend fun snapshot(): TimerSnapshot = snapshotFlow.first()

    /** 随机提示配置：非法区间在写入口就夹好，界面拿到的永远是可用值 */
    suspend fun setRandomPrompts(config: RandomPromptConfig) = store.edit { p ->
        val clean = config.sanitized()
        p[KEY_RP_ENABLED] = clean.enabled
        p[KEY_RP_MIN] = clean.minMinutes
        p[KEY_RP_MAX] = clean.maxMinutes
        p[KEY_RP_REST] = clean.restSeconds
        p[KEY_RP_SOUND] = clean.soundId
        p[KEY_RP_SOUND_2] = clean.soundIdSecond
        p[KEY_RP_VIBRATE] = clean.vibrateOnPrompt
    }

    suspend fun setPromptVibrate(enabled: Boolean) = store.edit { p ->
        val fallback = p[KEY_HAPTIC_LAST_NON_ZERO]?.takeIf { it > 0 }
            ?: PromptHaptics.DEFAULT_HAPTIC_INTENSITY
        val nextIntensity = if (enabled) PromptHaptics.normalizeIntensity(fallback) else 0
        p[KEY_RP_VIBRATE] = enabled
        p[KEY_HAPTIC_INTENSITY] = nextIntensity
    }

    suspend fun setHapticIntensity(intensity: Int) = store.edit { p ->
        val clean = PromptHaptics.normalizeIntensity(intensity)
        p[KEY_HAPTIC_INTENSITY] = clean
        p[KEY_RP_VIBRATE] = clean > 0
        if (clean > 0) {
            p[KEY_HAPTIC_LAST_NON_ZERO] = clean
        }
    }

    suspend fun setPomodoroClockStyle(style: PomodoroClockStyle) = store.edit { p ->
        p[KEY_POMO_CLOCK_STYLE] = style.name
    }

    suspend fun setPromptClockStyle(style: PromptClockStyle) = store.edit { p ->
        p[KEY_PROMPT_CLOCK_STYLE] = style.name
    }

    /**
     * 只写输入框那几项（本次时长 / 随机间隔 / 微休息）。
     *
     * 单独一个入口是给输入框防抖落盘用的：**用户在调参数不等于开启了提示音**，
     * 所以这里刻意不碰 enabled 与两个音色 —— 否则改个数字就把提示音悄悄打开了。
     * 越界值在这里夹一次，界面永远读不到脏数据。
     */
    suspend fun setPromptInputs(
        sessionMinutes: Int,
        minMinutes: Int,
        maxMinutes: Int,
        restSeconds: Int,
    ) = store.edit { p ->
        val lo = minMinutes.coerceIn(1, RandomPromptConfig.MAX_MINUTES)
        val hi = maxMinutes.coerceIn(lo, RandomPromptConfig.MAX_MINUTES)
        p[KEY_RP_SESSION_MINUTES] = sessionMinutes.coerceIn(1, RandomPromptConfig.MAX_MINUTES)
        p[KEY_RP_MIN] = lo
        p[KEY_RP_MAX] = hi
        p[KEY_RP_REST] = restSeconds.coerceIn(
            RandomPromptConfig.MIN_REST_SECONDS,
            RandomPromptConfig.MAX_REST_SECONDS,
        )
    }

    suspend fun setPromptFollowPomodoro(follow: Boolean) = store.edit { it[KEY_RP_FOLLOW] = follow }

    suspend fun setRandomPromptsNoticeSeen(seen: Boolean) = store.edit { p ->
        if (seen) p[KEY_RP_SEEN] = true else p.remove(KEY_RP_SEEN)
    }

    /** 老的（或格式坏掉的）快照：focusMinutes 落在预设值上就认为是那个预设 */
    private fun presetOfMinutes(focus: Int?): TimerPreset =
        TimerPreset.entries.firstOrNull { it != TimerPreset.CUSTOM && it.focusMinutes == focus }
            ?: TimerPreset.CUSTOM

    private companion object {
        val KEY_PRESET = stringPreferencesKey("preset")
        val KEY_FOCUS = intPreferencesKey("focus_minutes")
        val KEY_SHORT = intPreferencesKey("short_minutes")
        val KEY_LONG = intPreferencesKey("long_minutes")
        val KEY_LONG_EVERY = intPreferencesKey("long_break_every")
        val KEY_AUTO_BREAK = booleanPreferencesKey("auto_start_break")
        val KEY_AUTO_FOCUS = booleanPreferencesKey("auto_start_focus")
        val KEY_LAST_TAG_ID = longPreferencesKey("last_tag_id")
        val KEY_LAST_TAG_NAME = stringPreferencesKey("last_tag_name")
        val KEY_SNAPSHOT = stringPreferencesKey("timer_snapshot")
        val KEY_RP_ENABLED = booleanPreferencesKey("rp_enabled")
        val KEY_RP_MIN = intPreferencesKey("rp_min_minutes")
        val KEY_RP_MAX = intPreferencesKey("rp_max_minutes")
        val KEY_RP_SEEN = booleanPreferencesKey("rp_notice_seen")
        val KEY_RP_SOUND = stringPreferencesKey("rp_sound_id")
        val KEY_RP_SOUND_2 = stringPreferencesKey("rp_sound_id_second")

        /** 微休息秒数（两声之间的间隔）。没存过时读默认 10 秒。 */
        val KEY_RP_REST = intPreferencesKey("rp_rest_seconds")
        val KEY_RP_SESSION_MINUTES = intPreferencesKey("rp_session_minutes")
        val KEY_RP_FOLLOW = booleanPreferencesKey("rp_follow_pomodoro")
        val KEY_RP_PLAN = stringPreferencesKey("rp_plan")
        val KEY_RP_VIBRATE = booleanPreferencesKey("rp_vibrate")
        val KEY_HAPTIC_INTENSITY = intPreferencesKey("focus_haptic_intensity")
        val KEY_HAPTIC_LAST_NON_ZERO = intPreferencesKey("focus_haptic_last_nonzero")
        val KEY_POMO_CLOCK_STYLE = stringPreferencesKey("pomodoro_clock_style")
        val KEY_PROMPT_CLOCK_STYLE = stringPreferencesKey("prompt_clock_style")
    }
}

/**
 * 当前这段专注的随机提示计划。
 *
 * 刻意和 [TimerSnapshot] 存在同一个 DataStore：两者必须一起恢复 ——
 * 只恢复了计时、没恢复计划，就会出现"计时在走但提示整段消失"这种最难查的问题。
 *
 * 计划里真正当真相用的是 seed + 配置 + 游标；[PromptPlan.offsetsSeconds] 虽然也落盘，
 * 但它是 seed 的纯函数，恢复后重算必然逐个相等，所以不会因为"又随机一次"而错位。
 */
class PromptPlanStore(context: Context, private val json: Json) {

    private val store = context.applicationContext.focusPrefsStore

    suspend fun load(): PromptPlan = raw() ?: PromptPlan()

    suspend fun save(plan: PromptPlan) = store.edit { it[KEY_PLAN] = json.encodeToString(plan) }

    suspend fun clear() = store.edit { it.remove(KEY_PLAN) }

    // ── 独立会话快照 ──────────────────────────────────────────────────

    /**
     * 独立随机提示音会话的快照。
     *
     * 计划（[PromptPlan]）只说明"什么时候该响"，快照才说明"这段从什么时候开始、暂停了多久"。
     * 不落盘的话，进程一被杀倒计时就凭空消失 —— 用户回来看到的是"没跑过"。
     */
    suspend fun loadStandalone(): StandaloneSnapshot? = store.safeData().map { p ->
        p[KEY_STANDALONE]?.let { runCatching { json.decodeFromString<StandaloneSnapshot>(it) }.getOrNull() }
    }.first()

    suspend fun saveStandalone(s: StandaloneSnapshot?) = store.edit { p ->
        if (s == null) p.remove(KEY_STANDALONE) else p[KEY_STANDALONE] = json.encodeToString(s)
    }

    suspend fun clearStandalone() = store.edit { it.remove(KEY_STANDALONE) }

    // ── 媒体服务启动熔断标记（防启动死循环） ─────────────────────────

    /** 上一次拉起 FocusMediaService 后尚未收到就绪回报的 sessionId；0 = 无未确认启动 */
    suspend fun loadPendingMediaBootSessionId(): Long = store.safeData().map { p ->
        p[KEY_PENDING_BOOT_SID] ?: 0L
    }.first()

    suspend fun markMediaBootPending(sessionId: Long) = store.edit { p ->
        if (sessionId > 0L) p[KEY_PENDING_BOOT_SID] = sessionId else p.remove(KEY_PENDING_BOOT_SID)
    }

    suspend fun clearMediaBootPending() = store.edit { it.remove(KEY_PENDING_BOOT_SID) }

    private suspend fun raw(): PromptPlan? = store.safeData().map { p ->
        p[KEY_PLAN]?.let { runCatching { json.decodeFromString<PromptPlan>(it) }.getOrNull() }
    }.first()

    private companion object {
        // 与 FocusPrefsStore 共用同一个 DataStore 文件，但键各自声明：
        // 那边的 companion 是 private，跨类看不见
        val KEY_PLAN = stringPreferencesKey("rp_plan")
        val KEY_STANDALONE = stringPreferencesKey("rp_standalone")
        val KEY_PENDING_BOOT_SID = longPreferencesKey("rp_pending_boot_sid")
    }
}