package com.huelpocket.app.focus

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.media.AudioAttributes as SoundPoolAudioAttributes
import android.media.MediaMetadataRetriever
import android.media.SoundPool
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.prefs.PromptPlanStore
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.PomodoroClock
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.TimerSnapshot
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** 谁拥有当前的提示会话：独立使用，还是跟着番茄钟 */
enum class PromptOwner { STANDALONE, POMODORO }

/** 提示会话的稳定标识：owner + sessionId + generationToken */
data class PromptSessionKey(
    val owner: PromptOwner,
    val sessionId: Long,
    val generationToken: Int = 0,
) {
    val id: String get() = "${owner.name}#$sessionId#$generationToken"
}

/** startSession 的结果：冲突时明确告诉界面现在占着的是谁，让用户选择 */
sealed interface StartResult {
    data object Started : StartResult
    data class Conflict(
        val currentOwner: PromptOwner,
        val currentSessionId: Long,
    ) : StartResult
}

/** 独立会话的快照（pausedElapsedMs = 已走的专注时间，暂停不推进） */
@kotlinx.serialization.Serializable
data class StandaloneSnapshot(
    val owner: PromptOwner = PromptOwner.STANDALONE,
    val sessionId: Long = 0L,
    val generationToken: Int = 0,
    val startedAt: Long = 0L,
    val plannedSeconds: Int = 0,
    val pausedTotalMs: Long = 0L,
    val pausedAt: Long = 0L,
    val running: Boolean = false,
    val config: RandomPromptConfig = RandomPromptConfig(),
    /**
     * 对应 `focus_sessions.id` 的行；0 = 这条会话还没写进统计（或写完已收尾）。
     *
     * 刻意和 [sessionId] 分开：sessionId 是提示引擎内部的会话号（= 开始时刻的毫秒），
     * 直接当数据库主键会和番茄钟的记录撞车。
     */
    val focusSessionId: Long = 0L,
) {
    val idle: Boolean get() = sessionId <= 0L

    fun elapsedMs(nowMs: Long): Long {
        if (startedAt <= 0) return 0L
        var paused = pausedTotalMs
        if (pausedAt > 0) paused += (nowMs - pausedAt).coerceAtLeast(0L)
        return (nowMs - startedAt - paused).coerceAtLeast(0L)
    }
}

/**
 * 共享的提示引擎：番茄钟与独立随机提示音只提供会话事件，
 * 计划、媒体序列、播放、闹钟兜底、去重、状态都只有这一份实现。
 *
 * 主链路 = Media3 原始媒体序列（静音条目 + res/raw 素材交替）。
 * 旧 PromptPlan 里的 trackName/trackBytes 字段不再使用，读取时容忍缺省，不崩。
 */
class PromptEngine(
    context: Context,
    private val prefs: FocusPrefsStore,
    private val plans: PromptPlanStore,
    private val notifier: PomodoroNotifications,
    /** 写专注记录用。null = 不记账（单元测试与纯逻辑场景），生产环境由 AppGraph 注入 */
    private val repo: FocusRepository? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 统一持有 applicationContext，彻底消除 StaticFieldLeak 与潜在 Activity 泄漏 */
    private val appContext: Context = context.applicationContext

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e(TAG, "Uncaught coroutine exception in PromptEngine", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    @Volatile
    private var plan: PromptPlan? = null

    /**
     * 独立会话的墙钟快照（番茄钟跟随模式的快照由 PomodoroEngine 自管）。
     *
     * 底层是 StateFlow：界面要能订阅它才会随暂停/恢复/停止立刻刷新 ——
     * 之前这里是普通字段，Compose 拿不到变更，于是「退出页面就失去掌控感」。
     */
    private val _standalone = MutableStateFlow<StandaloneSnapshot?>(null)
    val standaloneSnapshot: StateFlow<StandaloneSnapshot?> = _standalone.asStateFlow()

    private var standalone: StandaloneSnapshot?
        get() = _standalone.value
        set(value) {
            _standalone.value = value
        }

    private val _state = MutableStateFlow(PromptGuard.OFF)
    val state: StateFlow<PromptGuard> = _state.asStateFlow()

    /** 独立会话的界面态（剩余时间 / 进度 / 下一条提示），全 App 共用这一份 */
    private val _standaloneUi = MutableStateFlow(StandaloneUi())
    val standaloneUi: StateFlow<StandaloneUi> = _standaloneUi.asStateFlow()

    /** 每响一条提示音就 +1；界面据此做一次微交互（边缘微光） */
    private val _beats = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val beats: SharedFlow<Int> = _beats.asSharedFlow()

    private var standaloneTicker: Job? = null

    @Volatile
    private var restored = false

    /** 已发起 FocusMediaService 启动但尚未收到播放器就绪回报的会话 ID（用于熔断启动死循环） */
    @Volatile
    private var pendingBootSessionId: Long = 0L

    var lastError: String? = null
        private set

    /** 会话启停与恢复的串行互斥锁（防 stopStandalone 异步 hardStop 与新会话 beginSession 竞态） */
    private val sessionLock = Mutex()

    /** 已结算过的独立专注记录 ID 集合（防停止/自然结束/闹钟/番茄钟接管竞态导致重复写库） */
    private val settledFocusIds = HashSet<Long>()

    /** 五款素材时长缓存：同一素材时长恒定，读一次就够 */
    private val clipDurationsMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // ── 独立会话 ────────────────────────────────────────────────────────

    /**
     * 独立开启一段随机提示。不写 Pomodoro Session，但**会写一条 focus_sessions**——
     * 否则随机提示音产生的专注时间在热力图里根本不存在。
     * 冲突时不静默覆盖：返回 [StartResult.Conflict]，由界面让用户选择；
     * 传入 [replace] = true 时在互斥锁内原子结算并清理旧会话再启动，避免异步停止与新建竞态。
     */
    suspend fun startStandalone(
        durationSeconds: Int,
        config: RandomPromptConfig,
        replace: Boolean = false,
    ): StartResult = sessionLock.withLock {
        val existing = plan
        if (existing != null && existing.sessionId > 0) {
            if (!replace) {
                return@withLock StartResult.Conflict(
                    currentOwner = ownerOf(existing),
                    currentSessionId = existing.sessionId,
                )
            }
            val oldStandalone = standalone
            if (oldStandalone?.idle == false) {
                settleFocusRecordNow(oldStandalone)
            }
            hardStopLocked()
        }
        beginSessionLocked(PromptOwner.STANDALONE, sessionId = nextStandaloneId(), durationSeconds, config)
        StartResult.Started
    }

    fun pauseStandalone() {
        scope.launch {
            sessionLock.withLock {
                val s = standalone ?: return@withLock
                if (s.running.not() || s.pausedAt > 0) return@withLock
                val paused = s.copy(running = false, pausedAt = now())
                standalone = paused
                plans.saveStandalone(paused)
                alarms().cancelNext()
                if (FocusMediaService.isAlive) {
                    sendToMedia(FocusMediaService.ACTION_PAUSE)
                }
                _state.value = PromptGuard.PAUSED
                publishStandaloneUi()
            }
        }
    }

    fun resumeStandalone() {
        scope.launch {
            sessionLock.withLock {
                val s = standalone ?: return@withLock
                if (s.running || s.pausedAt <= 0) return@withLock
                val extra = (now() - s.pausedAt).coerceAtLeast(0L)
                val resumed = s.copy(running = true, pausedTotalMs = s.pausedTotalMs + extra, pausedAt = 0L)
                standalone = resumed
                plans.saveStandalone(resumed)
                val elapsed = resumed.elapsedMs(now())
                val currentPlan = plan
                if (FocusMediaService.isAlive) {
                    sendToMediaSeek(elapsed)
                    sendToMedia(FocusMediaService.ACTION_RESUME)
                    if (currentPlan != null && currentPlan.sessionId == resumed.sessionId) {
                        scheduleNextAlarm(currentPlan, elapsed)
                    }
                } else if (currentPlan != null && currentPlan.sessionId == resumed.sessionId) {
                    startMediaServiceForPlanLocked(currentPlan, elapsed, startClipMs = 0L, play = true)
                    scheduleNextAlarm(currentPlan, elapsed)
                }
                // 不在这里自称为 RUNNING：真在播由播放器回报（init 里已接上 PromptRuntime.guard）
                publishStandaloneUi()
            }
        }
    }

    /** 实时切换「触感轻震强度」（0..100，步进 10）：无需重启音频服务即刻生效 */
    fun setHapticIntensity(intensity: Int) {
        val clean = PromptHaptics.normalizeIntensity(intensity)
        PromptRuntime.updateHapticIntensity(clean)
        val enabled = clean > 0
        scope.launch {
            sessionLock.withLock {
                val curStandalone = standalone
                if (curStandalone != null && !curStandalone.idle) {
                    val updated = curStandalone.copy(config = curStandalone.config.copy(vibrateOnPrompt = enabled))
                    standalone = updated
                    plans.saveStandalone(updated)
                }
                val curPlan = plan
                if (curPlan != null && curPlan.sessionId > 0L) {
                    val updatedPlan = curPlan.copy(config = curPlan.config.copy(vibrateOnPrompt = enabled))
                    plan = updatedPlan
                    plans.save(updatedPlan)
                }
                if (standalone?.idle == false) {
                    publishStandaloneUi()
                }
            }
        }
    }

    /** 实时切换「提示时轻震」：无需重启音频服务即可立即对下一次提示生效 */
    fun setVibrateOnPrompt(enabled: Boolean) {
        setHapticIntensity(if (enabled) PromptHaptics.DEFAULT_HAPTIC_INTENSITY else 0)
    }

    fun stopStandalone() {
        val targetSessionId = standalone?.sessionId ?: plan?.sessionId ?: 0L
        scope.launch {
            sessionLock.withLock {
                val s = standalone
                if (s != null && targetSessionId > 0L && s.sessionId != targetSessionId) {
                    return@withLock
                }
                standaloneTicker?.cancel()
                standaloneTicker = null
                standalone = null
                _standaloneUi.value = StandaloneUi()
                _state.value = PromptGuard.STOPPED
                settleFocusRecordNow(s)
                // 仅在当前仍是这段独立会话（或已无活跃会话）时执行清理，避免误杀刚启动的新会话
                val curPlan = plan
                if (curPlan == null || (targetSessionId > 0L && curPlan.sessionId == targetSessionId)) {
                    hardStopLocked()
                } else {
                    plans.clearStandalone()
                }
            }
        }
    }

    // ── 番茄钟跟随 ──────────────────────────────────────────────────────

    /** 番茄钟 FOCUS 段开始时由 [PomodoroEngine] 调；只有配置了跟随才真的起会话 */
    suspend fun onPomodoroPhase(snapshot: TimerSnapshot) = sessionLock.withLock {
        val config = prefs.current()
        if (!config.promptFollowPomodoro) {
            if (hasPomodoroPlan()) {
                hardStopLocked()
                _state.value = PromptGuard.OFF
            }
            return@withLock
        }
        if (snapshot.phase != Phase.FOCUS) {
            // 休息段绝不响：直接彻底收尾专注段的跟随计划与前台服务，避免休息段暂停/恢复/加时/重启把旧计划复活
            if (hasPomodoroPlan()) {
                hardStopLocked()
                _state.value = PromptGuard.OFF
            }
            return@withLock
        }
        if (plan?.sessionId == snapshot.sessionId) return@withLock  // 同段恢复，不重建
        val followConfig = config.randomPrompts.copy(enabled = true)
        beginSessionLocked(PromptOwner.POMODORO, snapshot.sessionId, snapshot.plannedSeconds, followConfig)
    }

    fun onPomodoroPaused() {
        if (!hasPomodoroPlan()) return
        alarms().cancelNext()
        if (FocusMediaService.isAlive) {
            sendToMedia(FocusMediaService.ACTION_PAUSE)
        }
        _state.value = PromptGuard.PAUSED
    }

    fun onPomodoroResumed(snapshot: TimerSnapshot) {
        if (snapshot.phase != Phase.FOCUS) return
        if (!hasPomodoroPlan()) return
        val currentPlan = plan ?: return
        if (currentPlan.sessionId != snapshot.sessionId) return
        val elapsedMs = PomodoroClock.elapsedSeconds(snapshot, now()) * 1000L
        if (FocusMediaService.isAlive) {
            sendToMediaSeek(elapsedMs)
            sendToMedia(FocusMediaService.ACTION_RESUME)
            scope.launch { scheduleNextAlarm(currentPlan, elapsedMs) }
        } else {
            scope.launch {
                sessionLock.withLock {
                    if (!hasPomodoroPlan()) return@withLock
                    val active = plan ?: return@withLock
                    val freshElapsed = PomodoroClock.elapsedSeconds(snapshot, now()) * 1000L
                    startMediaServiceForPlanLocked(active, freshElapsed, startClipMs = 0L, play = true)
                    scheduleNextAlarm(active, freshElapsed)
                }
            }
        }
    }

    fun onPomodoroEnded() {
        if (!hasPomodoroPlan()) return
        val endedSessionId = plan?.sessionId ?: 0L
        _state.value = PromptGuard.OFF
        scope.launch {
            sessionLock.withLock {
                if (hasPomodoroPlan() && plan?.sessionId == endedSessionId) {
                    hardStopLocked()
                }
            }
        }
    }

    /** 番茄钟临时加时：重建计划，游标推到当前位置（不重播已过去的提示） */
    suspend fun onPomodoroPlannedChanged(snapshot: TimerSnapshot) = sessionLock.withLock {
        if (snapshot.phase != Phase.FOCUS) return@withLock
        if (!hasPomodoroPlan() || plan?.sessionId != snapshot.sessionId) return@withLock
        beginSessionLocked(
            PromptOwner.POMODORO,
            snapshot.sessionId,
            snapshot.plannedSeconds,
            plan?.config ?: prefs.current().randomPrompts,
            bumpToken = (plan?.generationToken ?: 0) + 1,
            elapsedMs = PomodoroClock.elapsedSeconds(snapshot, now()) * 1000L,
        )
    }

    // ── 会话核心 ────────────────────────────────────────────────────────

    private suspend fun beginSessionLocked(
        owner: PromptOwner,
        sessionId: Long,
        durationSeconds: Int,
        config: RandomPromptConfig,
        bumpToken: Int = 0,
        elapsedMs: Long = 0L,
    ) {
        android.util.Log.i(TAG, "beginSession owner=$owner sid=$sessionId dur=$durationSeconds cfg=$config token=$bumpToken elapsed=$elapsedMs")
        val clean = config.sanitized()
        val sound = FocusPromptSound.of(clean.soundId)
        val soundSecond = FocusPromptSound.of(clean.soundIdSecond)

        // 先校验素材时长，并按第一声时长对微休息秒数做下限兜底，防止 PromptTimeline 判定提示音重叠崩溃
        val firstMs = clipDurationOf(sound) ?: run {
            lastError = "素材时长读取失败：${sound.label}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
            return
        }
        val secondMs = clipDurationOf(soundSecond) ?: run {
            lastError = "素材时长读取失败：${soundSecond.label}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
            return
        }
        val minRestForFirst = ((firstMs + 999L) / 1000L).toInt().coerceAtLeast(RandomPromptConfig.MIN_REST_SECONDS)
        val effectiveConfig = if (clean.restSeconds < minRestForFirst) {
            clean.copy(restSeconds = minRestForFirst)
        } else {
            clean
        }

        val seed = RandomPrompts.newSeed(sessionId, bumpToken)
        val offsets = RandomPrompts.offsets(
            seed = seed,
            focusSeconds = durationSeconds,
            config = effectiveConfig,
            microBreakSeconds = effectiveConfig.restSeconds,
        )
        if (offsets.isEmpty()) {
            android.util.Log.i(TAG, "offsets EMPTY: dur=$durationSeconds min=${effectiveConfig.minMinutes} max=${effectiveConfig.maxMinutes} seed=$seed")
            _state.value = PromptGuard.STOPPED
            notifier.noteNoRoomForPrompts()
            return
        }

        val newPlan = PromptPlan(
            owner = owner,
            sessionId = sessionId,
            generationToken = bumpToken,
            seed = seed,
            config = effectiveConfig,
            focusSeconds = durationSeconds,
            offsetsSeconds = offsets,
            nextPromptIndex = RandomPrompts.firstPendingIndex(offsets, (elapsedMs / 1000L).toInt()),
            soundId = effectiveConfig.soundId,
            soundIdSecond = effectiveConfig.soundIdSecond,
        )
        this.plan = newPlan
        plans.save(newPlan)

        if (owner == PromptOwner.STANDALONE) {
            // 随机提示音也进专注统计：没有这条记录，首页热力图永远不会因为提示音变亮
            val tag = effectiveConfig.tagName.trim()
            val focusId = runCatching {
                repo?.startSession(
                    phase = Phase.FOCUS,
                    tagId = effectiveConfig.tagId.takeIf { it > 0L },
                    tagName = tag.ifBlank { FocusStats.DEFAULT_SUBJECT },
                    plannedSeconds = durationSeconds,
                    startedAt = now() - elapsedMs,
                    contextRef = CONTEXT_REF_PROMPT,
                )
            }.getOrNull() ?: 0L

            val snapshot = StandaloneSnapshot(
                owner = owner,
                sessionId = sessionId,
                generationToken = bumpToken,
                startedAt = now() - elapsedMs,
                plannedSeconds = durationSeconds,
                running = true,
                config = effectiveConfig,
                focusSessionId = focusId,
            )
            standalone = snapshot
            plans.saveStandalone(snapshot)
            // 独立会话没有番茄钟的 ticker 替它记账，只能自己起一个
            startStandaloneTicker()
        } else if (standalone?.idle == false) {
            // 番茄钟接管了：独立会话的倒计时已经没有意义，立即收掉，
            // 但已经走的那段时间是真学了的，要结算进记录，不能连记录一起删。
            val old = standalone
            abandonStandaloneLocked(dropFocusRecord = false)
            settleFocusRecordNow(old)
        }

        // 启动音：只有“真正新开的独立会话”才响，恢复时 elapsedMs > 0 不响
        val startClipMs = if (owner == PromptOwner.STANDALONE && elapsedMs == 0L) secondMs else 0L

        android.util.Log.i(
            TAG,
            "offsets=$offsets first=${sound.stableId}/${firstMs}ms second=${soundSecond.stableId}/${secondMs}ms " +
                "startClip=${startClipMs}ms",
        )
        logMediaVolumeHint("beginSession")
        PromptRuntime.exactAlarmsAllowed = canScheduleExact()
        lastError = null

        startMediaServiceForPlanLocked(
            p = newPlan,
            elapsedMs = elapsedMs,
            startClipMs = startClipMs,
            play = true,
            firstMsOverride = firstMs,
            secondMsOverride = secondMs,
        )

        // 兜底闹钟照常排（正常媒体在播时它只校正不发声）
        scheduleNextAlarm(newPlan, elapsedMs)
        publishStandaloneUi()
    }

    private suspend fun startMediaServiceForPlanLocked(
        p: PromptPlan,
        elapsedMs: Long,
        startClipMs: Long = 0L,
        play: Boolean = true,
        firstMsOverride: Long? = null,
        secondMsOverride: Long? = null,
        degradeOnFailure: Boolean = false,
    ): Boolean {
        val sound = FocusPromptSound.of(p.soundId)
        val soundSecond = FocusPromptSound.of(p.soundIdSecond)
        val firstMs = firstMsOverride ?: clipDurationOf(sound)
        val secondMs = secondMsOverride ?: if (firstMs != null) clipDurationOf(soundSecond) else null
        if (firstMs == null || secondMs == null) {
            lastError = "素材时长读取失败"
            _state.value = if (degradeOnFailure) PromptGuard.DEGRADED else PromptGuard.ERROR
            if (!degradeOnFailure) notifier.promptTrackFailed()
            return false
        }
        val clipDurations = LongArray(p.offsetsSeconds.size) { if (it % 2 == 0) firstMs else secondMs }
        val resolvedIntensity = runCatching { prefs.current().hapticIntensity }
            .getOrDefault(if (p.config.vibrateOnPrompt) PromptRuntime.hapticIntensity else 0)
        PromptRuntime.updateHapticIntensity(resolvedIntensity)
        _state.value = PromptGuard.PREPARING
        val intent = Intent(appContext, FocusMediaService::class.java)
            .setAction(FocusMediaService.ACTION_START)
            .putExtra(FocusMediaService.EXTRA_RES_ID, sound.res)
            .putExtra(FocusMediaService.EXTRA_RES_ID_SECOND, soundSecond.res)
            .putIntegerArrayListExtra(FocusMediaService.EXTRA_OFFSETS, ArrayList(p.offsetsSeconds))
            .putExtra(FocusMediaService.EXTRA_CLIP_DURATIONS, clipDurations)
            .putExtra(FocusMediaService.EXTRA_TOTAL_SECONDS, p.focusSeconds)
            .putExtra(FocusMediaService.EXTRA_START_CLIP_MS, startClipMs)
            .putExtra(FocusMediaService.EXTRA_ELAPSED_MS, elapsedMs)
            .putExtra(FocusMediaService.EXTRA_PLAY, play)
            .putExtra(FocusMediaService.EXTRA_VIBRATE, resolvedIntensity > 0)
            .putExtra(FocusMediaService.EXTRA_HAPTIC_INTENSITY, resolvedIntensity)
        pendingBootSessionId = p.sessionId
        runCatching { plans.markMediaBootPending(p.sessionId) }
        return try {
            appContext.startForegroundService(intent)
            true
        } catch (t: Throwable) {
            pendingBootSessionId = 0L
            runCatching { plans.clearMediaBootPending() }
            lastError = "媒体服务启动失败：${t.message ?: t.javaClass.simpleName}"
            _state.value = if (degradeOnFailure) PromptGuard.DEGRADED else PromptGuard.ERROR
            if (!degradeOnFailure) notifier.promptTrackFailed()
            false
        }
    }

    /**
     * 引擎心跳（由 ticker / 恢复流程调用）：记账与校正。
     * 到点的提示推进 nextPromptIndex；媒体在播就不补响，去重只有这一个入口。
     */
    fun onTick(elapsedSeconds: Int) {
        val p = plan ?: return
        if (p.offsetsSeconds.isEmpty()) return
        val outcome = RandomPrompts.consumeDue(p, elapsedSeconds, mediaPlaying())
        if (outcome.plan.nextPromptIndex == p.nextPromptIndex) return
        plan = outcome.plan
        scope.launch {
            sessionLock.withLock {
                if (plan?.sessionId == outcome.plan.sessionId) {
                    plans.save(outcome.plan)
                }
            }
        }
        if (outcome.soundNow) notifier.postFallbackChime()
        if (outcome.skipped > 0) notifier.noteSkippedPrompts(outcome.skipped)
        // 至少有一条提示被消费了：让界面做一次微交互
        _beats.tryEmit(outcome.plan.nextPromptIndex)
    }

    /** 播放器已进入就绪/播放态：清除启动熔断标记，后续进程被杀恢复不受影响 */
    fun onMediaReady() {
        if (pendingBootSessionId == 0L) return
        pendingBootSessionId = 0L
        scope.launch { runCatching { plans.clearMediaBootPending() } }
    }

    /** 播放器报错 / 被系统停掉：如实降级并立刻排兜底闹钟 */
    fun onMediaFailure(reason: String) {
        PromptRuntime.mediaActive = false
        lastError = reason
        val p = plan
        if (p == null || p.sessionId <= 0) {
            _state.value = PromptGuard.OFF
            return
        }
        _state.value = PromptGuard.ERROR
        scope.launch {
            val elapsed = currentElapsedMs(p)
            scheduleNextAlarm(p, elapsed)
        }
    }

    // ── 闹钟兜底入口 ────────────────────────────────────────────────────

    suspend fun deliverFromAlarm(sessionId: Long, generationToken: Int, promptIndex: Int) = sessionLock.withLock {
        if (!restored) restoreLocked(canStartForeground = false)
        val p = plan ?: plans.load().also { plan = it }
        if (p.sessionId != sessionId || p.generationToken != generationToken) return@withLock
        if (isPlanPaused(p)) return@withLock
        val elapsedMs = currentElapsedMs(p)
        val elapsedSeconds = (elapsedMs / 1000L).toInt()
        val outcome = RandomPrompts.consumeDue(p, elapsedSeconds, mediaPlaying())
        if (outcome.plan.nextPromptIndex != p.nextPromptIndex) {
            plan = outcome.plan
            plans.save(outcome.plan)
            if (outcome.soundNow) {
                notifier.postFallbackChime()
                val intensity = runCatching { prefs.current().hapticIntensity }
                    .getOrDefault(if (p.config.vibrateOnPrompt) PromptRuntime.hapticIntensity else 0)
                if (intensity > 0) {
                    PromptHaptics.vibratePrompt(
                        context = appContext,
                        isFirstChime = promptIndex % 2 == 0,
                        intensityPercent = intensity,
                    )
                }
                // 兜底触发时挂起等待短提示音播完并立即释放 SoundPool，防止 BroadcastReceiver 提前 finish 截断或泄漏资源
                val toneId = if (promptIndex % 2 == 0) p.soundId else p.soundIdSecond
                runCatching { playAlarmToneAndRelease(toneId) }
            }
            if (outcome.skipped > 0) notifier.noteSkippedPrompts(outcome.skipped)
        } else if (p.nextPromptIndex == promptIndex && mediaPlaying()) {
            // 闹钟比媒体慢一步：校正播放位置，免得整体偏移
            sendToMediaSeek(elapsedMs)
        }
        scheduleNextAlarm(outcome.plan, elapsedMs)
    }

    /** 兜底结束闹钟唤醒时，若当前是独立提示音会话且已到期，则幂等结算 */
    suspend fun settleStandaloneIfDueFromAlarm(sessionId: Long) = sessionLock.withLock {
        if (!restored) restoreLocked(canStartForeground = false)
        val s = standalone ?: return@withLock
        if (s.idle || !s.running) return@withLock
        if (sessionId > 0L && s.sessionId != sessionId) return@withLock
        if (s.elapsedMs(now()) < s.plannedSeconds * 1000L) return@withLock
        standalone = null
        _standaloneUi.value = StandaloneUi()
        _state.value = PromptGuard.STOPPED
        // 先等待 Room 落盘完成再清 DataStore 快照，防止 BroadcastReceiver 提前 finish() 导致专注时长永久丢失
        settleFocusRecordNow(s)
        hardStopLocked()
    }

    /**
     * 进程恢复：计划还在、会话还活着就把媒体链路拉回来。
     * [canStartForeground] 为 false（后台广播/小组件冷启动）时只恢复快照与闹钟兜底，不拉起 FGS；
     * 应用进入前台时由 [ensureForegroundServiceIfRunning] 安全补齐。
     */
    suspend fun restore(canStartForeground: Boolean = true) = sessionLock.withLock {
        restoreLocked(canStartForeground)
    }

    /** 应用切回前台时调用：若当前有活跃未暂停的提示计划且媒体服务尚未存活，安全拉起 FocusMediaService */
    fun ensureForegroundServiceIfRunning() {
        scope.launch {
            sessionLock.withLock {
                if (!restored) {
                    restoreLocked(canStartForeground = true)
                } else {
                    promoteMediaServiceIfRunningLocked()
                }
            }
        }
    }

    private suspend fun promoteMediaServiceIfRunningLocked() {
        val p = plan ?: return
        if (p.sessionId <= 0L || !p.config.enabled) return
        if (FocusMediaService.isAlive) return
        if (pendingBootSessionId == p.sessionId) return
        if (isPlanPaused(p)) return
        val elapsedMs = currentElapsedMs(p)
        if (elapsedMs >= p.focusSeconds * 1000L) return
        startMediaServiceForPlanLocked(
            p = p,
            elapsedMs = elapsedMs,
            startClipMs = 0L,
            play = true,
            degradeOnFailure = true,
        )
        publishStandaloneUi()
    }

    private suspend fun restoreLocked(canStartForeground: Boolean = true) {
        // 番茄钟启动时会调一次、App 启动时又调一次，只该真正做一次
        if (restored) {
            if (canStartForeground) {
                promoteMediaServiceIfRunningLocked()
            }
            return
        }
        restored = true
        PromptRuntime.exactAlarmsAllowed = canScheduleExact()

        // 启动死循环熔断：若上一次拉起媒体服务前记下的 sessionId 至今未被播放器就绪回调清除，
        // 说明该会话在启动媒体服务时异常崩溃/中止；冷启动不再重试拉起，直接安全清理。
        val persistedPlan = runCatching { plans.load() }.getOrNull() ?: PromptPlan()
        val pendingBootSid = runCatching { plans.loadPendingMediaBootSessionId() }.getOrDefault(0L)
        if (PromptRestoreGuard.shouldAbortRestore(persistedPlan.sessionId, pendingBootSid)) {
            abortBrokenRestoreLocked(persistedPlan)
            return
        }
        if (pendingBootSid != 0L) {
            runCatching { plans.clearMediaBootPending() }
        }

        // 先接独立会话：它自己带墙钟起点，不需要媒体链路也能算准剩余时间
        restoreStandaloneLocked()
        val p = runCatching { plans.load() }.getOrNull() ?: PromptPlan()
        if (p.sessionId <= 0) {
            _state.value = PromptGuard.OFF
            return
        }
        // 独立会话若在 restoreStandaloneLocked 里已被清理但残留了旧计划，不再复活成幽灵 FGS
        if (p.owner == PromptOwner.STANDALONE && standalone?.sessionId != p.sessionId) {
            plans.clear()
            plan = null
            _state.value = PromptGuard.OFF
            return
        }
        // 番茄钟跟随计划必须对应当前仍在运行的同一段 FOCUS 会话；若番茄钟已结束或已进入休息段则直接清理孤儿计划
        if (p.owner == PromptOwner.POMODORO) {
            val snap = runCatching { prefs.snapshot() }.getOrNull()
            if (snap == null || snap.idle || snap.phase != Phase.FOCUS || snap.sessionId != p.sessionId) {
                hardStopLocked()
                _state.value = PromptGuard.OFF
                return
            }
        }
        plan = p
        if (p.config.enabled.not()) {
            _state.value = PromptGuard.OFF
            return
        }
        val elapsedMs = currentElapsedMs(p)
        if (elapsedMs >= p.focusSeconds * 1000L) {
            // 早就走完了：清掉别复活
            hardStopLocked()
            _state.value = PromptGuard.STOPPED
            return
        }
        // 暂停态恢复：绝不强制 EXTRA_PLAY=true 开播，也不排闹钟，保留暂停态等用户点继续
        if (isPlanPaused(p)) {
            PromptRuntime.vibrateOnPrompt = p.config.vibrateOnPrompt
            alarms().cancelNext()
            _state.value = PromptGuard.PAUSED
            publishStandaloneUi()
            return
        }
        if (canStartForeground) {
            startMediaServiceForPlanLocked(
                p = p,
                elapsedMs = elapsedMs,
                startClipMs = 0L,
                play = true,
                degradeOnFailure = true,
            )
        } else if (!FocusMediaService.isAlive) {
            // 后台冷启动不触发 startForegroundService，先由闹钟兜底，回到前台时自动拉起媒体通道
            _state.value = PromptGuard.DEGRADED
        }
        scheduleNextAlarm(p, elapsedMs)
        // 独立会话的倒计时也跟着状态变化刷新（例如准备中 → 运行中）
        publishStandaloneUi()
    }

    init {
        PromptEngineHolder.engine = this
        // 音频保障的真相在播放器那头（[PromptRuntime]），引擎自己只知道"我下了什么指令"。
        // 不把这层桥接起来，界面就会一直停在"准备中"—— 用户看到的必须是播放器的真实状态。
        scope.launch {
            PromptRuntime.guard.collect { g ->
                val cur = _state.value
                // 播放器只对"准备中/运行中/暂停/出错/降级"有发言权：
                // OFF / STOPPED 都是引擎自己收尾后的终态（或当前无活跃计划），都不该被延迟到达的播放器状态覆盖
                if (cur == PromptGuard.OFF || cur == PromptGuard.STOPPED || plan == null || g == PromptGuard.STOPPED) {
                    return@collect
                }
                if (g != cur) {
                    _state.value = g
                    if (standalone?.idle == false) publishStandaloneUi()
                }
            }
        }
    }

    /**
     * 试听：直接播同一份 res/raw 素材 —— 和正式提示完全同一条声源，
     * 听到的就是专注时会响的那个音（不重采样、不衰减）。
     *
     * ## 为什么不用 ExoPlayer
     *
     * 试听素材只有 0.25–1.65 秒。而 `ExoPlayer.Builder().build()` + `prepare()` 要建
     * 渲染器、解封装、准备解码器 —— 几十毫秒的同步开销。之前这里放在 `Dispatchers.Main` 上，
     * 又恰好是「下拉选中音色就立即试听」的触发点，于是每次选音色都掉一次帧（实测 99th 53ms）。
     *
     * SoundPool 专为短音效设计：加载时解码一次，播放只是把已解码的 PCM 提交给音频输出，
     * 调用本身是异步的，不阻塞主线程；也天然支持「换音效时停掉上一个」。
     *
     * ## 线程与并发
     *
     * - [scope] 是 IO，加载与加载完成回调都在它上面跑；
     * - 真正的 `play()` 回到主线程（SoundPool 并不强制要求，但和 UI 触发同一条线更好排错）；
     * - 全部读写在 [previewLock] 内 —— 下拉里快速连点会并发进来，
     *   否则可能同一个 soundId 被 `play()` 两次（叠成双声）或重复 `load()`。
     *
     * @param soundId 要试听的素材 stableId（调用方从枚举取，不传空）
     */
    fun preview(soundId: String) {
        val which = FocusPromptSound.of(soundId)
        logMediaVolumeHint("preview(${which.stableId})")
        scope.launch {
            val loaded = obtainPreviewSoundId(which) ?: run {
                android.util.Log.w(TAG, "preview ${which.stableId} 加载失败或超时，无声")
                return@launch
            }
            val (id, gen) = loaded
            withContext(Dispatchers.Main) {
                synchronized(previewStateLock) {
                    // releasePreview 递增过 generation：旧 soundId 绝不播在新池上
                    if (previewGeneration != gen) return@synchronized
                    val pool = previewPool ?: return@synchronized
                    previewStreamId?.let { runCatching { pool.stop(it) } }
                    previewStreamId = runCatching {
                        pool.play(id, PREVIEW_VOLUME, PREVIEW_VOLUME, 1, 0, 1f)
                    }.getOrNull()?.takeIf { it != 0 }
                    if (previewStreamId == null) {
                        android.util.Log.w(TAG, "preview ${which.stableId} play() 返回 0，未出声")
                    }
                    schedulePreviewIdleReleaseLocked(gen)
                }
            }
        }
    }

    /**
     * 后台兜底闹钟专用发声：挂起等待加载与短提示音播完（总上限 ~2.5s），并在 finally 中立即释放独立 SoundPool，
     * 避免 BroadcastReceiver 提前 finish() 截断提示音，也绝不在后台进程永久泄漏 SoundPool 原生资源。
     */
    suspend fun playAlarmToneAndRelease(soundId: String) {
        val which = FocusPromptSound.of(soundId)
        logMediaVolumeHint("alarmTone(${which.stableId})")
        val clipMs = (clipDurationOf(which) ?: 1_200L).coerceIn(300L, 2_000L)
        val pool = runCatching {
            SoundPool.Builder()
                .setMaxStreams(PREVIEW_MAX_STREAMS)
                .setAudioAttributes(
                    SoundPoolAudioAttributes.Builder()
                        .setUsage(SoundPoolAudioAttributes.USAGE_MEDIA)
                        .setContentType(SoundPoolAudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .build()
        }.getOrNull() ?: return
        try {
            val loadedSampleId = withTimeoutOrNull(ALARM_TONE_LOAD_TIMEOUT_MS) {
                suspendCancellableCoroutine<Int?> { cont ->
                    val lock = Any()
                    var expectedSampleId = 0
                    var earlySuccess: Boolean? = null
                    pool.setOnLoadCompleteListener { _, sampleId, status ->
                        val ok = status == 0
                        val shouldResume = synchronized(lock) {
                            if (expectedSampleId == 0) {
                                earlySuccess = ok
                                false
                            } else {
                                sampleId == expectedSampleId
                            }
                        }
                        if (shouldResume && cont.isActive) {
                            cont.resume(if (ok) sampleId else null)
                        }
                    }
                    val sid = runCatching { pool.load(appContext, which.res, 1) }.getOrDefault(0)
                    if (sid == 0) {
                        if (cont.isActive) cont.resume(null)
                        return@suspendCancellableCoroutine
                    }
                    val readyNow = synchronized(lock) {
                        expectedSampleId = sid
                        earlySuccess
                    }
                    if (readyNow != null && cont.isActive) {
                        cont.resume(if (readyNow) sid else null)
                    }
                }
            } ?: return
            val streamId = runCatching {
                pool.play(loadedSampleId, PREVIEW_VOLUME, PREVIEW_VOLUME, 1, 0, 1f)
            }.getOrDefault(0)
            if (streamId != 0) {
                delay((clipMs + 250L).coerceAtMost(ALARM_TONE_MAX_PLAY_MS))
            }
        } finally {
            runCatching { pool.autoPause() }
            runCatching { pool.release() }
        }
    }

    /**
     * 取（必要时加载）某款素材在 SoundPool 里的 (soundId, generation)；
     * 加载失败、被 releasePreview 中断或超过 3 秒超时返回 null，绝不挂死 [previewLock]。
     */
    private suspend fun obtainPreviewSoundId(sound: FocusPromptSound): Pair<Int, Int>? =
        previewLock.withLock {
            val expectedGen: Int
            synchronized(previewStateLock) {
                expectedGen = previewGeneration
                previewLoaded[sound.stableId]?.let { cached ->
                    return@withLock cached to expectedGen
                }
            }

            val loadedId = withTimeoutOrNull(PREVIEW_LOAD_TIMEOUT_MS) {
                suspendCancellableCoroutine<Int?> { cont ->
                    var immediateResult: Boolean? = null
                    var sampleId = 0
                    synchronized(previewStateLock) {
                        if (previewGeneration != expectedGen) {
                            cont.resume(null)
                            return@suspendCancellableCoroutine
                        }
                        val pool = ensurePreviewPoolLocked(expectedGen)
                        if (pool == null) {
                            cont.resume(null)
                            return@suspendCancellableCoroutine
                        }
                        // load() 与 previewLoadCallbacks 注册在同一把锁内完成，
                        // 即使 OnLoadCompleteListener 抢先到达也会落在 previewCompletedEarly，杜绝丢失唤醒。
                        sampleId = runCatching { pool.load(appContext, sound.res, 1) }.getOrDefault(0)
                        if (sampleId == 0) {
                            cont.resume(null)
                            return@suspendCancellableCoroutine
                        }
                        val early = previewCompletedEarly.remove(sampleId)
                        if (early != null) {
                            immediateResult = early
                        } else {
                            previewLoadCallbacks[sampleId] = { success ->
                                if (cont.isActive) cont.resume(if (success) sampleId else null)
                            }
                        }
                    }
                    if (immediateResult != null) {
                        if (cont.isActive) cont.resume(if (immediateResult == true) sampleId else null)
                    } else {
                        cont.invokeOnCancellation {
                            synchronized(previewStateLock) {
                                previewLoadCallbacks.remove(sampleId)
                                previewCompletedEarly.remove(sampleId)
                            }
                        }
                    }
                }
            }

            if (loadedId != null) {
                synchronized(previewStateLock) {
                    if (previewGeneration != expectedGen) return@withLock null
                    previewLoaded[sound.stableId] = loadedId
                }
                loadedId to expectedGen
            } else {
                null
            }
        }

    /** 惰性建 SoundPool；必须在 [previewStateLock] 临界区内调用 */
    private fun ensurePreviewPoolLocked(gen: Int): SoundPool? {
        previewPool?.let { return it }
        val pool = runCatching {
            SoundPool.Builder()
                .setMaxStreams(PREVIEW_MAX_STREAMS)
                .setAudioAttributes(
                    SoundPoolAudioAttributes.Builder()
                        // USAGE_MEDIA + SONIFICATION：与正式提示同一套音频属性，
                        // 走媒体音量而不是铃声/通知音量 —— 用户按音量键调的就是它
                        .setUsage(SoundPoolAudioAttributes.USAGE_MEDIA)
                        .setContentType(SoundPoolAudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .build()
        }.getOrNull() ?: return null
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            val ok = status == 0
            val callback = synchronized(previewStateLock) {
                if (previewGeneration != gen) return@setOnLoadCompleteListener
                val cb = previewLoadCallbacks.remove(sampleId)
                if (cb == null) {
                    previewCompletedEarly[sampleId] = ok
                }
                cb
            }
            callback?.invoke(ok)
        }
        previewPool = pool
        return pool
    }

    /** 空闲自动释放试听 SoundPool（8 秒无新试听则自动回收，防止未显式调用 releasePreview 时长期占坑） */
    private fun schedulePreviewIdleReleaseLocked(expectedGen: Int) {
        previewIdleReleaseJob?.cancel()
        previewIdleReleaseJob = scope.launch {
            delay(PREVIEW_IDLE_RELEASE_MS)
            val shouldRelease = synchronized(previewStateLock) {
                previewGeneration == expectedGen && previewPool != null
            }
            if (shouldRelease) {
                releasePreview()
            }
        }
    }

    /**
     * 释放试听资源。由界面在离开时调用（[PromptEngine.preview] 的对称操作）：
     * 递增 generation、唤醒所有挂起的加载等待（防 previewLock 永久死锁）后再释放 SoundPool。
     */
    fun releasePreview() {
        val poolToRelease: SoundPool?
        val pendingCallbacks: List<(Boolean) -> Unit>
        synchronized(previewStateLock) {
            previewIdleReleaseJob?.cancel()
            previewIdleReleaseJob = null
            previewGeneration++
            poolToRelease = previewPool
            previewPool = null
            previewStreamId = null
            previewLoaded.clear()
            previewCompletedEarly.clear()
            pendingCallbacks = previewLoadCallbacks.values.toList()
            previewLoadCallbacks.clear()
        }
        pendingCallbacks.forEach { runCatching { it(false) } }
        poolToRelease?.let { pool ->
            runCatching { pool.autoPause() }
            runCatching { pool.release() }
        }
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    // 试听专用：与正式播放链路（FocusMediaService）完全分开，互不干扰
    private val previewStateLock = Any()
    private var previewPool: SoundPool? = null
    private var previewStreamId: Int? = null
    private var previewGeneration: Int = 0
    private var previewIdleReleaseJob: Job? = null
    private val previewLoaded = HashMap<String, Int>()
    private val previewLoadCallbacks = HashMap<Int, (Boolean) -> Unit>()
    private val previewCompletedEarly = HashMap<Int, Boolean>()
    private val previewLock = Mutex()

    private suspend fun currentElapsedMs(p: PromptPlan): Long = when (ownerOf(p)) {
        PromptOwner.STANDALONE -> (standalone?.elapsedMs(now()) ?: 0L)
        PromptOwner.POMODORO -> {
            val snap = prefs.snapshot()
            if (snap.idle) 0L else PomodoroClock.elapsedSeconds(snap, now()) * 1000L
        }
    }

    private suspend fun isPlanPaused(p: PromptPlan): Boolean = when (ownerOf(p)) {
        PromptOwner.STANDALONE -> {
            val s = standalone ?: return true
            s.pausedAt > 0L || !s.running
        }
        PromptOwner.POMODORO -> {
            val snap = prefs.snapshot()
            snap.idle || snap.paused
        }
    }

    private fun ownerOf(p: PromptPlan): PromptOwner =
        if (p.owner == PromptOwner.STANDALONE || (p.sessionId > 0L && standalone?.sessionId == p.sessionId)) {
            PromptOwner.STANDALONE
        } else {
            PromptOwner.POMODORO
        }

    /** 仅当存在真实的番茄钟跟随计划时返回 true，空计划绝不误判为 POMODORO */
    private fun hasPomodoroPlan(): Boolean =
        plan?.let { it.sessionId > 0L && ownerOf(it) == PromptOwner.POMODORO } == true

    private fun nextStandaloneId(): Long = now()  // 时间戳做 id，够唯一

    private fun mediaPlaying(): Boolean = PromptRuntime.mediaActive && FocusMediaService.isAlive

    /**
     * 把当前媒体音量打进日志。
     *
     * 排查「没声音」时最费时间的一步是分不清「代码没播」还是「音量太小」。
     * 实测 15 档音量下第 5 档只有约 2% 的线性幅度（-33dB）—— 提示音本身又短，
     * 很容易被当成 Bug。所以每次开始会话/试听都把档位和百分比记一笔。
     */
    private fun logMediaVolumeHint(tag: String) {
        runCatching {
            val am = appContext.getSystemService(android.content.Context.AUDIO_SERVICE)
                as? android.media.AudioManager ?: return@runCatching
            val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            val pct = if (max > 0) cur * 100 / max else 0
            android.util.Log.i(TAG, "$tag mediaVolume=$cur/$max (${pct}%)")
            if (pct < VOLUME_LOW_WARN_PERCENT) {
                android.util.Log.w(
                    TAG,
                    "媒体音量仅 $pct%：提示音可能小到听不见，请按音量键调高媒体音量",
                )
            }
        }
    }

    /** 读取素材时长（毫秒）并缓存；失败返回 null（不静默） */
    private suspend fun clipDurationOf(sound: FocusPromptSound): Long? {
        clipDurationsMs[sound.stableId]?.let { return it }
        val ms = withContext(Dispatchers.IO) {
            runCatching { rawDurationMs(appContext.resources, sound.res) }.getOrNull()
        }
        if (ms != null && ms > 0) clipDurationsMs[sound.stableId] = ms
        return ms
    }

    private fun rawDurationMs(resources: Resources, resId: Int): Long {
        val retriever = MediaMetadataRetriever()
        try {
            val afd = resources.openRawResourceFd(resId) ?: return -1L
            afd.use {
                retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private suspend fun abortBrokenRestoreLocked(brokenPlan: PromptPlan) {
        android.util.Log.w(
            TAG,
            "Aborting prompt restore for sid=${brokenPlan.sessionId} (owner=${brokenPlan.owner}): " +
                "previous media boot never reached READY; clearing persisted prompt state",
        )
        runCatching { alarms().cancelNext() }
        if (brokenPlan.owner == PromptOwner.STANDALONE) {
            val saved = runCatching { plans.loadStandalone() }.getOrNull()
            if (saved != null && saved.sessionId == brokenPlan.sessionId && saved.focusSessionId > 0L) {
                if (claimFocusSettlement(saved.focusSessionId)) {
                    when (val settle = StandaloneUiFactory.settle(saved, now())) {
                        StandaloneSettle.Drop -> runCatching { repo?.deleteSession(saved.focusSessionId) }
                        is StandaloneSettle.Close -> runCatching {
                            repo?.finishSession(saved.focusSessionId, now(), settle.actualSeconds, completed = false)
                        }
                    }
                }
            }
            runCatching { plans.clearStandalone() }
            standaloneTicker?.cancel()
            standaloneTicker = null
            standalone = null
            _standaloneUi.value = StandaloneUi()
        }
        runCatching { plans.clear() }
        runCatching { plans.clearMediaBootPending() }
        pendingBootSessionId = 0L
        plan = null
        lastError = "上次随机提示音启动异常，已自动重置"
        _state.value = PromptGuard.OFF
    }

    private suspend fun hardStopLocked() {
        alarms().cancelNext()
        if (FocusMediaService.isAlive) {
            sendToMedia(FocusMediaService.ACTION_STOP)
        }
        pendingBootSessionId = 0L
        plans.clear()
        plans.clearStandalone()
        runCatching { plans.clearMediaBootPending() }
        plan = null
        standalone = null
        val curJob = currentCoroutineContext()[Job]
        if (standaloneTicker != curJob) {
            standaloneTicker?.cancel()
        }
        standaloneTicker = null
        _standaloneUi.value = StandaloneUi()
    }

    // ── 独立会话的心跳与界面态 ──────────────────────────────────────────

    /**
     * 独立会话的 1 秒心跳：推进计划游标 + 刷新界面态 + 时长走完自动收尾。
     * 与 [PomodoroEngine] 的 ticker 同一种写法（CoroutineScope + delay）。
     */
    private fun startStandaloneTicker() {
        if (standaloneTicker?.isActive == true) return
        standaloneTicker = scope.launch {
            while (isActive) {
                val s = standalone
                if (s == null || s.idle) break
                // 计划已被别的会话（番茄钟跟随）接管：本段的倒计时已经没有意义了，
                // 但不能去动那份计划 —— 游标是共用的
                if (plan?.sessionId != s.sessionId) {
                    // 已经走过的那段要结算进记录，不能白学
                    sessionLock.withLock {
                        val cur = standalone
                        if (cur != null && cur.sessionId == s.sessionId && plan?.sessionId != cur.sessionId) {
                            abandonStandaloneLocked(dropFocusRecord = false)
                            settleFocusRecordNow(cur)
                        }
                    }
                    break
                }
                val nowMs = now()
                val elapsedSec = (s.elapsedMs(nowMs) / 1000L).toInt()
                // 暂停时时间不推进，也就不该消费提示
                if (s.running) onTick(elapsedSec)
                publishStandaloneUi()
                if (elapsedSec >= s.plannedSeconds) {
                    finishStandalone(expectedSessionId = s.sessionId)
                    break
                }
                delay(STANDALONE_TICK_MS)
            }
            standaloneTicker = null
        }
    }

    private fun publishStandaloneUi() {
        val s = standalone
        if (s == null || s.idle) {
            _standaloneUi.value = StandaloneUi()
            return
        }
        // 媒体真的在播时不该继续显示"准备中"：界面说的是事实，不是刚发出的指令
        val guard = if (_state.value == PromptGuard.PREPARING && mediaPlaying()) {
            PromptGuard.RUNNING
        } else {
            _state.value
        }
        _standaloneUi.value = StandaloneUiFactory.of(s, plan, now()).copy(guard = guard)
    }

    /** 计划时长走完：语义等同用户点停止，只是由时间触发，并在 sessionLock 内串行收尾 */
    private suspend fun finishStandalone(expectedSessionId: Long) = sessionLock.withLock {
        val s = standalone ?: return@withLock
        if (s.idle || s.sessionId != expectedSessionId) return@withLock
        standalone = null
        _standaloneUi.value = StandaloneUi()
        _state.value = PromptGuard.STOPPED
        settleFocusRecordNow(s)
        val cur = plan
        if (cur == null || cur.sessionId == expectedSessionId) {
            hardStopLocked()
        } else {
            plans.clearStandalone()
        }
    }

    /** 幂等占位：同一 focusSessionId 最多只允许结算一次，防多路径竞态重复更新/删除 */
    private fun claimFocusSettlement(focusSessionId: Long): Boolean {
        if (focusSessionId <= 0L) return false
        synchronized(settledFocusIds) {
            if (settledFocusIds.size > SETTLED_FOCUS_MEMORY) settledFocusIds.clear()
            return settledFocusIds.add(focusSessionId)
        }
    }

    /**
     * 把独立会话结算成一条已完成的专注记录（挂起版，幂等去重）。
     *
     * `completed` 恒为 false：这个字段只被 [FocusStats.totals] 用来数"番茄个数"，
     * 随机提示音不是番茄，标成完成会让首页的"N 个番茄"虚高。
     * 但 `actualSeconds` 照记 —— 时长才是热力图和科目分布要的东西。
     *
     * 具体该记多少秒由 [StandaloneUiFactory.settle] 算，口径见那里。
     */
    private suspend fun settleFocusRecordNow(s: StandaloneSnapshot?) {
        val id = s?.focusSessionId ?: 0L
        if (id <= 0L) return
        if (!claimFocusSettlement(id)) return
        val endMs = now()
        when (val settle = StandaloneUiFactory.settle(s, endMs)) {
            // 一秒都没走完就结束（点错了 / 素材坏了）：不留记录
            StandaloneSettle.Drop -> runCatching { repo?.deleteSession(id) }
            is StandaloneSettle.Close -> runCatching {
                repo?.finishSession(id, endMs, settle.actualSeconds, completed = false)
            }
        }
    }

    /** 会话没能真正跑起来或被接管：在 [sessionLock] 内清掉快照，别留空转的倒计时 */
    private suspend fun abandonStandaloneLocked(dropFocusRecord: Boolean = true) {
        val abandonedId = standalone?.sessionId ?: 0L
        val focusId = standalone?.focusSessionId ?: 0L
        val curJob = currentCoroutineContext()[Job]
        if (standaloneTicker != curJob) {
            standaloneTicker?.cancel()
        }
        standaloneTicker = null
        standalone = null
        _standaloneUi.value = StandaloneUi()
        plans.clearStandalone()
        // 刚建的那条专注记录如果一秒都没走，直接删掉 —— 留着就是一条永远"进行中"的僵尸。
        // 但用户主动停止或被番茄钟接管时不能删：那条记录正是马上要按实际时长结算的那条。
        if (dropFocusRecord && focusId > 0L && claimFocusSettlement(focusId)) {
            runCatching { repo?.deleteSession(focusId) }
        }
        // 计划也属于这段会话的话一并清掉：留着它，下次启动 restore()
        // 会为一个已经不存在的会话重建媒体序列
        if (abandonedId > 0L && plan?.sessionId == abandonedId) {
            pendingBootSessionId = 0L
            plan = null
            plans.clear()
            runCatching { plans.clearMediaBootPending() }
        }
    }

    /** 进程重启后把独立会话接回来；早就走完的直接清掉（连带清理对应计划，防止复活成幽灵 FGS） */
    private suspend fun restoreStandaloneLocked() {
        val saved = runCatching { plans.loadStandalone() }.getOrNull() ?: return
        // 番茄钟快照还在 = 那个会话才是当前主角，独立会话让位
        if (runCatching { prefs.snapshot() }.getOrNull()?.idle == false) {
            plans.clearStandalone()
            return
        }
        if (saved.owner != PromptOwner.STANDALONE || saved.idle) {
            plans.clearStandalone()
            return
        }
        if (saved.elapsedMs(now()) >= saved.plannedSeconds * 1000L) {
            // 进程被杀期间已经走完：补上结算，不然这段专注就从统计里蒸发了
            runCatching {
                val id = saved.focusSessionId
                if (id > 0L && claimFocusSettlement(id)) {
                    repo?.finishSession(
                        id = id,
                        endedAt = saved.startedAt + saved.plannedSeconds * 1000L,
                        actualSeconds = saved.plannedSeconds,
                        completed = false,
                    )
                }
            }
            plans.clearStandalone()
            if (runCatching { plans.load() }.getOrNull()?.sessionId == saved.sessionId) {
                plans.clear()
            }
            return
        }
        // 计划没了只剩倒计时 = 不会响也不该留：宁可当成没跑过
        val savedPlan = runCatching { plans.load() }.getOrNull()
        if (savedPlan == null || savedPlan.sessionId != saved.sessionId) {
            // 同理：已经走过的那段时长别丢，按实际结算
            runCatching {
                val id = saved.focusSessionId
                val actual = (saved.elapsedMs(now()) / 1000L).toInt()
                    .coerceIn(0, saved.plannedSeconds)
                if (id > 0L && claimFocusSettlement(id)) {
                    if (actual > 0) {
                        repo?.finishSession(id, now(), actual, completed = false)
                    } else {
                        repo?.deleteSession(id)
                    }
                }
            }
            plans.clearStandalone()
            return
        }
        // 记录已经被 closeUnfinished() 封了（进程被杀时番茄钟先一步 restore 了）：
        // 这时不能把倒计时接回来 —— 否则界面上在跑、统计里已经结束，两边对不上
        val stillOpen = runCatching { repo?.isOpen(saved.focusSessionId) ?: true }.getOrDefault(true)
        if (!stillOpen) {
            plans.clearStandalone()
            plans.clear()
            return
        }
        plan = savedPlan
        standalone = saved
        publishStandaloneUi()
        startStandaloneTicker()
    }

    private suspend fun scheduleNextAlarm(p: PromptPlan, elapsedMs: Long) {
        PromptRuntime.exactAlarmsAllowed = canScheduleExact()
        val nowMs = now()
        val elapsedSeconds = (elapsedMs / 1000L).toInt()
        val next = p.nextOffsetSeconds
        val remaining = (p.focusSeconds - elapsedSeconds).coerceAtLeast(0)
        alarms().schedule(
            promptAt = next?.let { nowMs + (it - elapsedSeconds).coerceAtLeast(0) * 1000L },
            phaseEndAt = if (remaining > 0) nowMs + remaining * 1000L else null,
            sessionId = p.sessionId,
            generationToken = p.generationToken,
            promptIndex = next?.let { p.nextPromptIndex } ?: -1,
        )
    }

    private fun canScheduleExact(): Boolean = runCatching {
        val am = appContext.getSystemService(android.app.AlarmManager::class.java) ?: return false
        am.canScheduleExactAlarms()
    }.getOrDefault(false)

    private fun alarms(): PromptAlarmScheduler = PromptAlarmScheduler(appContext)

    private fun sendToMedia(action: String) {
        val intent = Intent(appContext, FocusMediaService::class.java).setAction(action)
        runCatching {
            appContext.startService(intent)
        }
    }

    private fun sendToMediaSeek(elapsedMs: Long) {
        val intent = Intent(appContext, FocusMediaService::class.java)
            .setAction(FocusMediaService.ACTION_SEEK)
            .putExtra(FocusMediaService.EXTRA_ELAPSED_MS, elapsedMs)
        runCatching { appContext.startService(intent) }
    }

    companion object {
        const val TAG = "PromptEngine"

        /** 独立提示音会话写进 focus_sessions 时打的标记，界面据此区分"不是番茄" */
        const val CONTEXT_REF_PROMPT = "prompt_standalone"

        /** 独立会话的心跳间隔；与 PomodoroEngine 的 500ms 不同：这里只需要秒级精度 */
        private const val STANDALONE_TICK_MS = 1_000L

        /**
         * 试听用的 SoundPool 参数。
         *
         * maxStreams = 1：试听永远只听一个音，多开的流只会在连点时叠成双声；
         * 音量 1.0f：不额外衰减，听到的就是正式提示的音量（用户按音量键调媒体音量）。
         */
        private const val PREVIEW_MAX_STREAMS = 1
        private const val PREVIEW_VOLUME = 1.0f
        private const val PREVIEW_LOAD_TIMEOUT_MS = 3_000L
        private const val PREVIEW_IDLE_RELEASE_MS = 8_000L
        private const val ALARM_TONE_LOAD_TIMEOUT_MS = 1_500L
        private const val ALARM_TONE_MAX_PLAY_MS = 2_250L
        private const val SETTLED_FOCUS_MEMORY = 64

        /** 媒体音量低于这个百分比就在日志里告警（15 档下约第 9 档） */
        private const val VOLUME_LOW_WARN_PERCENT = 60
    }
}

/** 播放器拿不到引擎实例，用这个极小的 holder 把失败回报回来（进程内单例） */
object PromptEngineHolder {

    @Volatile
    var engine: PromptEngine? = null

    fun reportReady() {
        engine?.onMediaReady()
    }

    fun reportFailure(reason: String) {
        engine?.onMediaFailure(reason)
    }
}
