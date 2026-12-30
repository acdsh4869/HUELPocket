package com.huelpocket.app.focus

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.huelpocket.app.HUELPocketApp
import com.huelpocket.app.data.prefs.FocusPrefs
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.PhaseEvent
import com.huelpocket.app.domain.PomodoroClock
import com.huelpocket.app.domain.PomodoroFlow
import com.huelpocket.app.domain.TimerSnapshot
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 界面直接消费的状态：快照 + 每半秒刷新的剩余时间 */
data class TimerUi(
    val snapshot: TimerSnapshot = TimerSnapshot(),
    val remainingSeconds: Int = 0,
    val progress: Float = 0f,
    /** 计划时长已经走完，等用户处理 */
    val reachedZero: Boolean = false,
) {
    val idle: Boolean get() = snapshot.idle
    val running: Boolean get() = !snapshot.idle && snapshot.running
    val paused: Boolean get() = snapshot.paused
    val phase: Phase get() = snapshot.phase
}

/**
 * 番茄钟引擎（单例）。
 *
 * 设计要点：
 *  1. **唯一状态源是一份持久化快照**（开始时刻 + 累计暂停），剩余时间用墙钟算。
 *     所以进程被杀、手机深度休眠、系统省电限频都不会让计时走偏。
 *  2. 所有协程都跑在主线程上（`Dispatchers.Main.immediate`），天然串行，不用锁。
 *  3. 计时器到点时由 [ticker] 触发段落流转；如果进程在到点前就被杀了，
 *     恢复后第一帧就会算出"早就到点了"，于是立刻补上这次流转。
 */
class PomodoroEngine(
    private val context: Context,
    private val prefs: FocusPrefsStore,
    private val repo: FocusRepository,
    private val notifier: PomodoroNotifications,
    private val prompt: PromptEngine? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e(TAG, "Uncaught coroutine exception in PomodoroEngine", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

    /**
     * 已结算过的段（按 sessionId 记）。
     *
     * ticker、音轨播完、AlarmReceiver 三条路都可能触发结算，只有第一次为真 ——
     * 否则一次专注会被记两笔、弹两次通知、进两次下一阶段。
     */
    private val settled = HashSet<String>()

    private val _state = MutableStateFlow(TimerUi())
    val state: StateFlow<TimerUi> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PhaseEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PhaseEvent> = _events.asSharedFlow()

    @Volatile
    private var cachedPrefs: FocusPrefs = FocusPrefs()

    private var ticker: Job? = null

    @Volatile
    private var restored = false
    private val restoreMutex = Mutex()

    /** 串行化 start / pause / resume / skip / stop / extend / onPhaseComplete，杜绝双击并发写重复会话或连跳两段 */
    private val transitionMutex = Mutex()

    init {
        scope.launch {
            prefs.flow.collect {
                cachedPrefs = it
                PromptRuntime.updateHapticIntensity(it.hapticIntensity)
            }
        }
    }

    /** 给前台服务用（非挂起，通知里要显示轮次） */
    fun longBreakEvery(): Int = cachedPrefs.longBreakEvery

    fun prefsSnapshot(): FocusPrefs = cachedPrefs

    // ── 恢复 ────────────────────────────────────────────────────────────

    /**
     * 进程启动时调用一次。
     *
     * 上次进程被杀时，进行中的那条数据库记录 endedAt 还是 0；
     * 如果它还对应着快照里那一段，就留着继续用；对不上的残留记录直接收尾封存。
     */
    suspend fun restore(canStartForeground: Boolean = true) = restoreMutex.withLock {
        if (restored) {
            if (canStartForeground) {
                withContext(Dispatchers.Main.immediate) {
                    transitionMutex.withLock {
                        if (!_state.value.idle && !PomodoroService.isForegroundActive) {
                            ensureService()
                        }
                    }
                }
            }
            return@withLock
        }
        cachedPrefs = prefs.current()
        val nowMs = now()
        val snapshot = prefs.snapshot()

        // 上次进程被杀时留下的"进行中"记录：对不上快照的一律封存，
        // 能对上快照的那一条留着接着跑。
        repo.closeUnfinished(nowMs, exceptId = snapshot.sessionId)

        if (snapshot.idle) {
            _state.value = idleUi(Phase.FOCUS, round = 0, tagId = null, tagName = "", contextRef = "")
            prefs.clearSnapshot()
            restored = true
            return@withLock
        }

        if (snapshot.sessionId > 0 && !repo.exists(snapshot.sessionId)) {
            // 记录已经不存在了（比如用户清理过数据），干净地收场
            _state.value = idleUi(Phase.FOCUS, snapshot.focusRound, snapshot.tagId, snapshot.tagName, snapshot.contextRef)
            prefs.clearSnapshot()
            restored = true
            return@withLock
        }

        withContext(Dispatchers.Main.immediate) {
            transitionMutex.withLock {
                applySnapshot(snapshot)
                startTicker()
                if (canStartForeground) {
                    ensureService()
                }
            }
        }
        // 进程被杀后重启：计划、音轨、闹钟都按持久化状态接回去，不重新随机
        prompt?.restore(canStartForeground = canStartForeground)
        restored = true
    }

    /**
     * 应用进入前台时调用：若此前进程由后台广播/小组件冷启动而跳过 FGS 拉起，
     * 或服务在后台被回收但计时仍在进行，在此安全补齐前台服务。
     */
    fun ensureForegroundServiceIfRunning() {
        scope.launch {
            if (!restored) {
                restore(canStartForeground = true)
            } else {
                transitionMutex.withLock {
                    if (!_state.value.idle && !PomodoroService.isForegroundActive) {
                        ensureService()
                    }
                }
            }
        }
    }

    // ── 外部操作 ────────────────────────────────────────────────────────

    fun start(
        phase: Phase = Phase.FOCUS,
        tagId: Long? = null,
        tagName: String = "",
        contextRef: String = "",
    ) {
        scope.launch {
            transitionMutex.withLock {
                if (!_state.value.idle) return@withLock
                beginPhaseLocked(
                    phase = phase,
                    tagId = tagId,
                    tagName = tagName,
                    contextRef = contextRef,
                    round = _state.value.snapshot.focusRound,
                )
            }
        }
    }

    /** 从"刚刚结束一段"的提示里直接开始下一段 */
    fun startNext() {
        scope.launch {
            transitionMutex.withLock {
                if (!_state.value.idle) return@withLock
                val s = _state.value.snapshot
                beginPhaseLocked(
                    phase = s.phase,
                    tagId = s.tagId,
                    tagName = s.tagName,
                    contextRef = s.contextRef,
                    round = s.focusRound,
                )
            }
        }
    }

    fun pause() {
        scope.launch {
            transitionMutex.withLock {
                val s = _state.value.snapshot
                if (s.idle || !s.running) return@withLock
                val nowMs = now()
                val updated = s.copy(running = false, pausedAt = nowMs)
                applySnapshot(updated)
                prompt?.onPomodoroPaused()
                prefs.saveSnapshot(updated)
            }
        }
    }

    fun resume() {
        scope.launch {
            transitionMutex.withLock {
                val s = _state.value.snapshot
                if (s.idle || s.running) return@withLock
                val nowMs = now()
                val extra = if (s.pausedAt > 0) (nowMs - s.pausedAt).coerceAtLeast(0L) else 0L
                val updated = s.copy(
                    running = true,
                    pausedTotalMs = s.pausedTotalMs + extra,
                    pausedAt = 0L,
                )
                applySnapshot(updated)
                prompt?.onPomodoroResumed(updated)
                prefs.saveSnapshot(updated)
                ensureService()
                startTicker()
            }
        }
    }

    /** 跳过当前这一段：记录成"没走完"，直接开始下一段 */
    fun skip() {
        val targetSessionId = _state.value.snapshot.sessionId
        scope.launch {
            transitionMutex.withLock {
                val s = _state.value.snapshot
                if (s.idle) return@withLock
                if (targetSessionId > 0L && s.sessionId != targetSessionId) return@withLock
                val nowMs = now()
                repo.finishSession(
                    id = s.sessionId,
                    endedAt = nowMs,
                    actualSeconds = PomodoroClock.elapsedSeconds(s, nowMs),
                    completed = false,
                )
                val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, cachedPrefs.longBreakEvery)
                beginPhaseLocked(plan.next, s.tagId, s.tagName, s.contextRef, plan.nextRound)
            }
        }
    }

    /** 放弃当前这一段：记录成中断，回到空闲 */
    fun stop() {
        val targetSessionId = _state.value.snapshot.sessionId
        scope.launch {
            transitionMutex.withLock {
                val s = _state.value.snapshot
                if (s.idle) return@withLock
                if (targetSessionId > 0L && s.sessionId != targetSessionId) return@withLock
                val nowMs = now()
                val actual = PomodoroClock.elapsedSeconds(s, nowMs)
                repo.finishSession(s.sessionId, nowMs, actual, completed = false)
                _events.tryEmit(PhaseEvent(s.phase, completed = false, next = null))
                val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, cachedPrefs.longBreakEvery)
                goIdleLocked(plan.next, plan.nextRound, s.tagId, s.tagName, s.contextRef)
            }
        }
    }

    /** 临时加时（"我再多写 5 分钟"） */
    fun extend(minutes: Int) {
        if (minutes <= 0) return
        scope.launch {
            transitionMutex.withLock {
                val s = _state.value.snapshot
                if (s.idle) return@withLock
                val updated = s.copy(plannedSeconds = s.plannedSeconds + minutes * 60)
                applySnapshot(updated)
                prefs.saveSnapshot(updated)
                // 加时让旧随机计划整条作废并重建：游标直接推到当前位置，所以不重播旧提示
                prompt?.onPomodoroPlannedChanged(updated)
            }
        }
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    private suspend fun beginPhaseLocked(
        phase: Phase,
        tagId: Long?,
        tagName: String,
        contextRef: String,
        round: Int,
        cancelAlarm: Boolean = true,
        canStartForeground: Boolean = true,
    ) {
        val startedAt = now()
        val planned = cachedPrefs.plannedSeconds(phase)
        // 只有专注段兜底：休息段不进统计，写什么都不影响，保持现状最省事
        val effectiveName = if (phase == Phase.FOCUS) {
            tagName.trim().ifBlank { FocusStats.DEFAULT_SUBJECT }
        } else {
            tagName
        }
        // 从课表/日程直接开计时的话只有名字、还没有标签 —— 在这里补建一次，
        // 免得统计里出现一堆"有名字但没标签"的记录。
        val resolvedTagId = tagId ?: effectiveName.takeIf { it.isNotBlank() }
            ?.let { repo.ensureTag(it)?.id }
        val sessionId = repo.startSession(
            phase = phase,
            tagId = resolvedTagId,
            tagName = effectiveName,
            plannedSeconds = planned,
            startedAt = startedAt,
            contextRef = contextRef,
        )
        val snapshot = TimerSnapshot(
            phase = phase,
            running = true,
            startedAt = startedAt,
            plannedSeconds = planned,
            tagId = resolvedTagId,
            tagName = effectiveName,
            sessionId = sessionId,
            focusRound = round,
            contextRef = contextRef,
        )
        applySnapshot(snapshot)
        prefs.saveSnapshot(snapshot)
        prompt?.onPomodoroPhase(snapshot)
        if (phase == Phase.FOCUS && effectiveName.isNotBlank()) {
            prefs.rememberTag(resolvedTagId, effectiveName)
        }
        if (cancelAlarm) notifier.cancelAlarm()
        startTicker()
        if (canStartForeground) {
            ensureService()
        }
    }

    private fun applySnapshot(snapshot: TimerSnapshot) {
        val nowMs = now()
        _state.value = TimerUi(
            snapshot = snapshot,
            remainingSeconds = PomodoroClock.remainingSeconds(snapshot, nowMs),
            progress = PomodoroClock.progress(snapshot, nowMs),
            reachedZero = PomodoroClock.isFinished(snapshot, nowMs),
        )
    }

    private fun idleUi(
        next: Phase,
        round: Int,
        tagId: Long?,
        tagName: String,
        contextRef: String,
    ): TimerUi {
        val planned = cachedPrefs.plannedSeconds(next)
        return TimerUi(
            snapshot = TimerSnapshot(
                phase = next,
                running = false,
                startedAt = 0L,
                plannedSeconds = planned,
                tagId = tagId,
                tagName = tagName,
                focusRound = round,
                contextRef = contextRef,
            ),
            remainingSeconds = planned,
            progress = 0f,
            reachedZero = false,
        )
    }

    private suspend fun goIdleLocked(
        next: Phase,
        round: Int,
        tagId: Long?,
        tagName: String,
        contextRef: String,
    ) {
        _state.value = idleUi(next, round, tagId, tagName, contextRef)
        prefs.clearSnapshot()
        prompt?.onPomodoroEnded()
        ticker?.cancel()
        ticker = null
        stopService()
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val ui = _state.value
                if (ui.idle) break
                applySnapshot(ui.snapshot)
                val fresh = _state.value
                // 随机提示只在这里记账与校正（且仅专注段有效，休息段绝不消费），定时由媒体时间轴和闹钟负责
                if (ui.phase == Phase.FOCUS) {
                    prompt?.onTick(PomodoroClock.elapsedSeconds(ui.snapshot, now()))
                }
                if (fresh.running && fresh.reachedZero) {
                    onPhaseComplete(allowForegroundStart = HUELPocketApp.isAppInForeground || PomodoroService.isForegroundActive)
                }
                delay(TICK_MS)
            }
            ticker = null
        }
    }

    /**
     * 计划时长走完。
     *
     * 这里**按计划时长结算**（而不是按墙钟实际经过），因为走了 25 分钟就是走了 25 分钟，
     * 中途进程被杀过也不该多算。
     */
    private suspend fun onPhaseComplete(allowForegroundStart: Boolean = true) = transitionMutex.withLock {
        val s = _state.value.snapshot
        if (s.idle) return@withLock
        // 幂等：ticker、音轨播完、AlarmReceiver 都调进来，只有第一次真的结算
        val key = RandomPrompts.settlementKey(s.sessionId, SETTLE_DONE)
        if (!RandomPrompts.shouldSettle(settled, key)) return@withLock
        if (settled.size > SETTLE_MEMORY) settled.clear()
        settled += key

        val nowMs = now()
        repo.finishSession(s.sessionId, nowMs, s.plannedSeconds, completed = true)

        val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, cachedPrefs.longBreakEvery)
        _events.tryEmit(PhaseEvent(s.phase, completed = true, next = plan.next))
        val autoNext = if (s.phase == Phase.FOCUS) cachedPrefs.autoStartBreak else cachedPrefs.autoStartFocus
        // 自动进入下一段时不附带「开始下一段」操作按钮，且 beginPhaseLocked 不撤销刚发出的完成提醒通知
        notifier.notifyPhaseDone(
            finishedPhase = s.phase,
            next = plan.next,
            tagName = s.tagName,
            showNextAction = !autoNext,
        )
        // 独立触感三连震：看网课/静音/横幅折叠时不打断视频、不漏过阶段结束
        PromptHaptics.vibratePomodoroDone(context, cachedPrefs.hapticIntensity)

        if (autoNext) {
            beginPhaseLocked(
                phase = plan.next,
                tagId = s.tagId,
                tagName = s.tagName,
                contextRef = s.contextRef,
                round = plan.nextRound,
                cancelAlarm = false,
                canStartForeground = allowForegroundStart,
            )
        } else {
            // 停下来等用户点一下，界面上的按钮会变成"开始休息"
            goIdleLocked(plan.next, plan.nextRound, s.tagId, s.tagName, s.contextRef)
        }
    }

    /**
     * 兜底闹钟叫醒时用：切到引擎主线程后先按当前墙钟刷新快照，到点了就结算，没到点什么都不做。
     *
     * 结算走的是同一个幂等入口，所以不会出现"闹钟和 ticker 各结算一次"。
     */
    suspend fun settleIfDueFromAlarm() = withContext(Dispatchers.Main.immediate) {
        if (!restored) restore(canStartForeground = false)
        val current = _state.value
        if (current.idle || !current.running) return@withContext
        applySnapshot(current.snapshot)
        val fresh = _state.value
        if (fresh.idle || !fresh.running || !fresh.reachedZero) return@withContext
        onPhaseComplete(allowForegroundStart = HUELPocketApp.isAppInForeground || PomodoroService.isForegroundActive)
    }

    private fun ensureService() {
        if (_state.value.idle || PomodoroService.isForegroundActive) return
        val intent = Intent(context, PomodoroService::class.java).setAction(PomodoroService.ACTION_SYNC)
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    private fun stopService() {
        runCatching { context.stopService(Intent(context, PomodoroService::class.java)) }
    }

    private companion object {
        const val TAG = "PomodoroEngine"
        const val TICK_MS = 500L

        /** 结算去重用的固定"代"：一段 = 一条 session 记录，sessionId 本身就够唯一 */
        const val SETTLE_DONE = 0
        const val SETTLE_MEMORY = 64
    }
}
