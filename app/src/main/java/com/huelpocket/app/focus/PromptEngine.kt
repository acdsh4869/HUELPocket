package com.huelpocket.app.focus

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.media.MediaMetadataRetriever
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.RawResourceDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.prefs.PromptPlanStore
import com.huelpocket.app.domain.PomodoroClock
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.TimerSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val context: Context,
    private val prefs: FocusPrefsStore,
    private val plans: PromptPlanStore,
    private val notifier: PomodoroNotifications,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var plan: PromptPlan? = null

    /** 独立会话的墙钟快照（番茄钟跟随模式的快照由 PomodoroEngine 自管） */
    @Volatile
    private var standalone: StandaloneSnapshot? = null

    private val _state = MutableStateFlow(PromptGuard.OFF)
    val state: StateFlow<PromptGuard> = _state.asStateFlow()

    var lastError: String? = null
        private set

    /** 五款素材时长缓存：同一素材时长恒定，读一次就够 */
    private val clipDurationsMs = HashMap<String, Long>()

    // ── 独立会话 ────────────────────────────────────────────────────────

    /**
     * 独立开启一段随机提示。不写 Pomodoro Session、不进专注统计。
     * 冲突时不静默覆盖：返回 [StartResult.Conflict]，由界面让用户选择。
     */
    suspend fun startStandalone(
        durationSeconds: Int,
        config: RandomPromptConfig,
    ): StartResult {
        val existing = plan
        if (existing != null && existing.sessionId > 0) {
            return StartResult.Conflict(currentOwner = ownerOf(existing), currentSessionId = existing.sessionId)
        }
        beginSession(PromptOwner.STANDALONE, sessionId = nextStandaloneId(), durationSeconds, config)
        return StartResult.Started
    }

    fun pauseStandalone() {
        val s = standalone ?: return
        if (s.running.not() || s.pausedAt > 0) return
        val paused = s.copy(running = false, pausedAt = now())
        standalone = paused
        sendToMedia(FocusMediaService.ACTION_PAUSE)
        _state.value = PromptGuard.PAUSED
    }

    fun resumeStandalone() {
        val s = standalone ?: return
        if (s.running || s.pausedAt <= 0) return
        val extra = (now() - s.pausedAt).coerceAtLeast(0L)
        val resumed = s.copy(running = true, pausedTotalMs = s.pausedTotalMs + extra, pausedAt = 0L)
        standalone = resumed
        val elapsed = resumed.elapsedMs(now())
        sendToMediaSeek(elapsed)
        sendToMedia(FocusMediaService.ACTION_RESUME)
    }

    fun stopStandalone() {
        scope.launch { hardStop() }
        _state.value = PromptGuard.STOPPED
    }

    val standaloneState: StandaloneSnapshot? get() = standalone

    // ── 番茄钟跟随 ──────────────────────────────────────────────────────

    /** 番茄钟 FOCUS 段开始时由 [PomodoroEngine] 调；只有配置了跟随才真的起会话 */
    suspend fun onPomodoroPhase(snapshot: TimerSnapshot) {
        val config = prefs.current()
        if (!config.promptFollowPomodoro || !config.randomPrompts.enabled) {
            if (ownerOf(plan ?: PromptPlan()) == PromptOwner.POMODORO) {
                hardStop()
                _state.value = PromptGuard.OFF
            }
            return
        }
        if (snapshot.phase != Phase.FOCUS) {
            // 休息段绝不响
            if (ownerOf(plan ?: PromptPlan()) == PromptOwner.POMODORO) {
                sendToMedia(FocusMediaService.ACTION_PAUSE)
                _state.value = PromptGuard.PAUSED
            }
            return
        }
        if (plan?.sessionId == snapshot.sessionId) return  // 同段恢复，不重建
        if (plan != null && plan!!.sessionId > 0) {
            // 已有会话（大概率独立会话）：番茄钟不静默抢，停旧的按番茄钟语义走
            // —— 界面层在开跟随模式时已让用户选过；这里直接替换
        }
        beginSession(PromptOwner.POMODORO, snapshot.sessionId, snapshot.plannedSeconds, config.randomPrompts)
    }

    fun onPomodoroPaused() {
        if (ownerOf(plan ?: PromptPlan()) != PromptOwner.POMODORO) return
        sendToMedia(FocusMediaService.ACTION_PAUSE)
        _state.value = PromptGuard.PAUSED
    }

    fun onPomodoroResumed(snapshot: TimerSnapshot) {
        if (ownerOf(plan ?: PromptPlan()) != PromptOwner.POMODORO) return
        val elapsedMs = PomodoroClock.elapsedSeconds(snapshot, now()) * 1000L
        sendToMediaSeek(elapsedMs)
        sendToMedia(FocusMediaService.ACTION_RESUME)
    }

    fun onPomodoroEnded() {
        if (ownerOf(plan ?: PromptPlan()) != PromptOwner.POMODORO) return
        scope.launch { hardStop() }
        _state.value = PromptGuard.OFF
    }

    /** 番茄钟临时加时：重建计划，游标推到当前位置（不重播已过去的提示） */
    suspend fun onPomodoroPlannedChanged(snapshot: TimerSnapshot) {
        if (ownerOf(plan ?: PromptPlan()) != PromptOwner.POMODORO) return
        beginSession(
            PromptOwner.POMODORO,
            snapshot.sessionId,
            snapshot.plannedSeconds,
            plan?.config ?: prefs.current().randomPrompts,
            bumpToken = (plan?.generationToken ?: 0) + 1,
            elapsedMs = PomodoroClock.elapsedSeconds(snapshot, now()) * 1000L,
        )
    }

    // ── 会话核心 ────────────────────────────────────────────────────────

    private suspend fun beginSession(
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
        val seed = RandomPrompts.newSeed(sessionId, bumpToken)
        val offsets = RandomPrompts.offsets(seed, durationSeconds, clean)
        val newPlan = PromptPlan(
            sessionId = sessionId,
            generationToken = bumpToken,
            seed = seed,
            config = clean,
            focusSeconds = durationSeconds,
            offsetsSeconds = offsets,
            nextPromptIndex = RandomPrompts.firstPendingIndex(offsets, (elapsedMs / 1000L).toInt()),
            soundId = clean.soundId,
        )
        this.plan = newPlan
        plans.save(newPlan)

        if (owner == PromptOwner.STANDALONE) {
            standalone = StandaloneSnapshot(
                owner = owner,
                sessionId = sessionId,
                generationToken = bumpToken,
                startedAt = now() - elapsedMs,
                plannedSeconds = durationSeconds,
                running = true,
                config = clean,
            )
        }

        if (offsets.isEmpty()) {
            android.util.Log.i(TAG, "offsets EMPTY: dur=$durationSeconds min=${clean.minMinutes} max=${clean.maxMinutes} seed=$seed")
            _state.value = PromptGuard.STOPPED
            notifier.noteNoRoomForPrompts()
            return
        }

        // 素材时长读取失败 → 如实报 ERROR，不假装在保障
        val durationMs = clipDurationOf(sound) ?: run {
            lastError = "素材时长读取失败：${sound.label}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
            return
        }
        android.util.Log.i(TAG, "offsets=$offsets sound=${sound.stableId} durationMs=$durationMs")

        _state.value = PromptGuard.PREPARING
        lastError = null

        // 启动媒体服务：不吞异常，失败即 ERROR
        val intent = Intent(context, FocusMediaService::class.java)
            .setAction(FocusMediaService.ACTION_START)
            .putExtra(FocusMediaService.EXTRA_RES_ID, sound.res)
            .putIntegerArrayListExtra(FocusMediaService.EXTRA_OFFSETS, ArrayList(offsets))
            .putExtra(FocusMediaService.EXTRA_CLIP_DURATIONS, LongArray(offsets.size) { durationMs })
            .putExtra(FocusMediaService.EXTRA_TOTAL_SECONDS, durationSeconds)
            .putExtra(FocusMediaService.EXTRA_ELAPSED_MS, elapsedMs)
            .putExtra(FocusMediaService.EXTRA_PLAY, true)
        try {
            context.startForegroundService(intent)
        } catch (t: Throwable) {
            lastError = "媒体服务启动失败：${t.message ?: t.javaClass.simpleName}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
        }

        // 兜底闹钟照常排（正常媒体在播时它只校正不发声）
        scheduleNextAlarm(newPlan, elapsedMs)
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
        scope.launch { plans.save(outcome.plan) }
        if (outcome.soundNow) notifier.postFallbackChime()
        if (outcome.skipped > 0) notifier.noteSkippedPrompts(outcome.skipped)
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

    suspend fun deliverFromAlarm(sessionId: Long, generationToken: Int, promptIndex: Int) {
        val p = plan ?: plans.load().also { plan = it }
        if (p.sessionId != sessionId || p.generationToken != generationToken) return
        val elapsedMs = currentElapsedMs(p)
        val elapsedSeconds = (elapsedMs / 1000L).toInt()
        val outcome = RandomPrompts.consumeDue(p, elapsedSeconds, mediaPlaying())
        if (outcome.plan.nextPromptIndex != p.nextPromptIndex) {
            plan = outcome.plan
            plans.save(outcome.plan)
            if (outcome.soundNow) notifier.postFallbackChime()
            if (outcome.skipped > 0) notifier.noteSkippedPrompts(outcome.skipped)
        } else if (p.nextPromptIndex == promptIndex && mediaPlaying()) {
            // 闹钟比媒体慢一步：校正播放位置，免得整体偏移
            sendToMediaSeek(elapsedMs)
        }
        scheduleNextAlarm(outcome.plan, elapsedMs)
    }

    /** 进程恢复：计划还在、会话还活着就把媒体链路拉回来 */
    suspend fun restore() {
        val p = plans.load()
        if (p.sessionId <= 0) {
            _state.value = PromptGuard.OFF
            return
        }
        plan = p
        PromptRuntime.exactAlarmsAllowed = canScheduleExact()
        if (p.config.enabled.not()) {
            _state.value = PromptGuard.OFF
            return
        }
        val elapsedMs = currentElapsedMs(p)
        if (elapsedMs >= p.focusSeconds * 1000L) {
            // 早就走完了：清掉别复活
            hardStop()
            _state.value = PromptGuard.STOPPED
            return
        }
        // 媒体链路重启（Android 允许从后台 FGS 启动吗？—— 从 App 进程启动时通常允许，
        // 拉不起来就走闹钟兜底，状态如实）
        val sound = FocusPromptSound.of(p.soundId)
        val durationMs = clipDurationOf(sound)
        if (durationMs != null) {
            val intent = Intent(context, FocusMediaService::class.java)
                .setAction(FocusMediaService.ACTION_START)
                .putExtra(FocusMediaService.EXTRA_RES_ID, sound.res)
                .putIntegerArrayListExtra(FocusMediaService.EXTRA_OFFSETS, ArrayList(p.offsetsSeconds))
                .putExtra(FocusMediaService.EXTRA_CLIP_DURATIONS, LongArray(p.offsetsSeconds.size) { durationMs })
                .putExtra(FocusMediaService.EXTRA_TOTAL_SECONDS, p.focusSeconds)
                .putExtra(FocusMediaService.EXTRA_ELAPSED_MS, elapsedMs)
                .putExtra(FocusMediaService.EXTRA_PLAY, true)
            try {
                context.startForegroundService(intent)
                _state.value = PromptGuard.PREPARING
            } catch (t: Throwable) {
                _state.value = PromptGuard.DEGRADED
            }
        } else {
            _state.value = PromptGuard.DEGRADED
        }
        scheduleNextAlarm(p, elapsedMs)
    }

    init {
        PromptEngineHolder.engine = this
    }

    /**
     * 试听：直接播同一份 res/raw 素材 —— 和正式提示完全同一条播放路径，
     * 听到的就是专注时会响的那个声（不重采样、不衰减）。
     * 用临时播放器放完就释放，不碰正式媒体会话、不建计划。
     */
    fun preview(soundId: String? = null) {
        val which = FocusPromptSound.of(soundId ?: prefsSnapshotSoundId())
        scope.launch {
            withContext(Dispatchers.Main) {
                previewPlayer?.release()
                val p = ExoPlayer.Builder(context).build()
                p.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                        .build(),
                    true,
                )
                p.addListener(
                    object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state == Player.STATE_ENDED) runCatching { p.release() }
                        }
                    },
                )
                val uri = RawResourceDataSource.buildRawResourceUri(which.res)
                p.setMediaItem(MediaItem.fromUri(uri))
                p.prepare()
                p.play()
                previewPlayer = p
            }
        }
    }

    private fun prefsSnapshotSoundId(): String {
        val p = plan
        return p?.config?.soundId ?: FocusPromptSound.DEFAULT.stableId
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    private var previewPlayer: ExoPlayer? = null

    private suspend fun currentElapsedMs(p: PromptPlan): Long = when (ownerOf(p)) {
        PromptOwner.STANDALONE -> (standalone?.elapsedMs(now()) ?: 0L)
        PromptOwner.POMODORO -> {
            val snap = prefs.snapshot()
            if (snap.idle) 0L else PomodoroClock.elapsedSeconds(snap, now()) * 1000L
        }
    }

    private fun ownerOf(p: PromptPlan): PromptOwner =
        if (standalone?.sessionId == p.sessionId) PromptOwner.STANDALONE else PromptOwner.POMODORO

    private fun nextStandaloneId(): Long = now()  // 时间戳做 id，够唯一

    private fun mediaPlaying(): Boolean = PromptRuntime.mediaActive && FocusMediaService.isAlive

    /** 读取素材时长（毫秒）并缓存；失败返回 null（不静默） */
    private suspend fun clipDurationOf(sound: FocusPromptSound): Long? {
        clipDurationsMs[sound.stableId]?.let { return it }
        val ms = withContext(Dispatchers.IO) {
            runCatching { rawDurationMs(context.resources, sound.res) }.getOrNull()
        }
        if (ms != null && ms > 0) clipDurationsMs[sound.stableId] = ms
        return ms
    }

    private fun rawDurationMs(resources: Resources, resId: Int): Long {
        val retriever = MediaMetadataRetriever()
        try {
            val afd = resources.openRawResourceFd(resId) ?: return -1L
            retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private suspend fun hardStop() {
        alarms().cancelNext()
        sendToMedia(FocusMediaService.ACTION_STOP)
        plans.clear()
        plan = null
        standalone = null
    }

    private suspend fun scheduleNextAlarm(p: PromptPlan, elapsedMs: Long) {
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
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return false
        am.canScheduleExactAlarms()
    }.getOrDefault(false)

    private fun alarms(): PromptAlarmScheduler = PromptAlarmScheduler(context)

    private fun sendToMedia(action: String) {
        val intent = Intent(context, FocusMediaService::class.java).setAction(action)
        runCatching {
            context.startService(intent)
        }
    }

    private fun sendToMediaSeek(elapsedMs: Long) {
        val intent = Intent(context, FocusMediaService::class.java)
            .setAction(FocusMediaService.ACTION_SEEK)
            .putExtra(FocusMediaService.EXTRA_ELAPSED_MS, elapsedMs)
        runCatching { context.startService(intent) }
    }

    companion object {
        const val TAG = "PromptEngine"
    }
}

/** 播放器拿不到引擎实例，用这个极小的 holder 把失败回报回来（进程内单例） */
object PromptEngineHolder {

    @Volatile
    var engine: PromptEngine? = null

    fun reportFailure(reason: String) {
        engine?.onMediaFailure(reason)
    }
}
