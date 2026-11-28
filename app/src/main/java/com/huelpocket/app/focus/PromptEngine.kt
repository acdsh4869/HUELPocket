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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val context: Context,
    private val prefs: FocusPrefsStore,
    private val plans: PromptPlanStore,
    private val notifier: PomodoroNotifications,
    /** 写专注记录用。null = 不记账（单元测试与纯逻辑场景），生产环境由 AppGraph 注入 */
    private val repo: FocusRepository? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    var lastError: String? = null
        private set

    /** 五款素材时长缓存：同一素材时长恒定，读一次就够 */
    private val clipDurationsMs = HashMap<String, Long>()

    // ── 独立会话 ────────────────────────────────────────────────────────

    /**
     * 独立开启一段随机提示。不写 Pomodoro Session，但**会写一条 focus_sessions**——
     * 否则随机提示音产生的专注时间在热力图里根本不存在。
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
        persistStandalone(paused)
        sendToMedia(FocusMediaService.ACTION_PAUSE)
        _state.value = PromptGuard.PAUSED
        publishStandaloneUi()
    }

    fun resumeStandalone() {
        val s = standalone ?: return
        if (s.running || s.pausedAt <= 0) return
        val extra = (now() - s.pausedAt).coerceAtLeast(0L)
        val resumed = s.copy(running = true, pausedTotalMs = s.pausedTotalMs + extra, pausedAt = 0L)
        standalone = resumed
        persistStandalone(resumed)
        val elapsed = resumed.elapsedMs(now())
        sendToMediaSeek(elapsed)
        sendToMedia(FocusMediaService.ACTION_RESUME)
        // 不在这里自称为 RUNNING：真在播由播放器回报（init 里已接上 PromptRuntime.guard）
        publishStandaloneUi()
    }

    fun stopStandalone() {
        // 用户点了停止就该立刻从界面上消失，不等 hardStop 的异步清理
        val s = standalone
        // 不能丢专注记录：这里要按实际走了多久结算，让 abandon 删了就没得结算了
        abandonStandalone(dropFocusRecord = false)
        settleFocusRecord(s, naturalEnd = false)
        _state.value = PromptGuard.STOPPED
        scope.launch { hardStop() }
    }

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
        val soundSecond = FocusPromptSound.of(clean.soundIdSecond)
        val seed = RandomPrompts.newSeed(sessionId, bumpToken)
        val offsets = RandomPrompts.offsets(seed, durationSeconds, clean, microBreakSeconds = clean.restSeconds)
        val newPlan = PromptPlan(
            sessionId = sessionId,
            generationToken = bumpToken,
            seed = seed,
            config = clean,
            focusSeconds = durationSeconds,
            offsetsSeconds = offsets,
            nextPromptIndex = RandomPrompts.firstPendingIndex(offsets, (elapsedMs / 1000L).toInt()),
            soundId = clean.soundId,
            soundIdSecond = clean.soundIdSecond,
        )
        this.plan = newPlan
        plans.save(newPlan)

        if (owner == PromptOwner.STANDALONE) {
            // 随机提示音也进专注统计：没有这条记录，首页热力图永远不会因为提示音变亮
            val tag = clean.tagName.trim()
            val focusId = runCatching {
                repo?.startSession(
                    phase = Phase.FOCUS,
                    tagId = clean.tagId.takeIf { it > 0L },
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
                config = clean,
                focusSessionId = focusId,
            )
            standalone = snapshot
            plans.saveStandalone(snapshot)
            // 独立会话没有番茄钟的 ticker 替它记账，只能自己起一个
            startStandaloneTicker()
        } else if (standalone?.idle == false) {
            // 番茄钟接管了：独立会话的倒计时已经没有意义，立即收掉，
            // 否则界面上会同时出现两个倒计时。
            // 但已经走的那段时间是真学了的，要结算进记录，不能连记录一起删。
            val old = standalone
            abandonStandalone(dropFocusRecord = false)
            settleFocusRecord(old, naturalEnd = false)
        }

        if (offsets.isEmpty()) {
            android.util.Log.i(TAG, "offsets EMPTY: dur=$durationSeconds min=${clean.minMinutes} max=${clean.maxMinutes} seed=$seed")
            _state.value = PromptGuard.STOPPED
            notifier.noteNoRoomForPrompts()
            // 独立会话没有提示可响就不该留一个空转的倒计时给用户
            if (owner == PromptOwner.STANDALONE) abandonStandalone()
            return
        }

        // 素材时长读取失败 → 如实报 ERROR，不假装在保障
        val firstMs = clipDurationOf(sound) ?: run {
            lastError = "素材时长读取失败：${sound.label}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
            if (owner == PromptOwner.STANDALONE) abandonStandalone()
            return
        }
        val secondMs = clipDurationOf(soundSecond) ?: run {
            lastError = "素材时长读取失败：${soundSecond.label}"
            _state.value = PromptGuard.ERROR
            notifier.promptTrackFailed()
            if (owner == PromptOwner.STANDALONE) abandonStandalone()
            return
        }
        // 展开后的 offsets 是成对的：偶数下标第一声、奇数下标第二声
        val clipDurations = LongArray(offsets.size) { if (it % 2 == 0) firstMs else secondMs }

        // ── 启动音：点「开始」立即响一声，让用户当场确认音量够不够 ──
        // 只有“真正新开的会话”才响：从磁盘恢复（进程重建/开机）时 elapsedMs 已是正数，
        // 那时用户不在期待“已启动”的反馈，再响一声反而是莫名其妙的噪音。
        // 用第二声的音色（清亮、不像“该休息了”的提示）。
        val startClipMs = if (owner == PromptOwner.STANDALONE && elapsedMs == 0L) secondMs else 0L

        android.util.Log.i(
            TAG,
            "offsets=$offsets first=${sound.stableId}/${firstMs}ms second=${soundSecond.stableId}/${secondMs}ms " +
                "startClip=${startClipMs}ms",
        )
        logMediaVolumeHint("beginSession")

        _state.value = PromptGuard.PREPARING
        lastError = null

        // 启动媒体服务：不吞异常，失败即 ERROR
        val intent = Intent(context, FocusMediaService::class.java)
            .setAction(FocusMediaService.ACTION_START)
            .putExtra(FocusMediaService.EXTRA_RES_ID, sound.res)
            .putExtra(FocusMediaService.EXTRA_RES_ID_SECOND, soundSecond.res)
            .putIntegerArrayListExtra(FocusMediaService.EXTRA_OFFSETS, ArrayList(offsets))
            .putExtra(FocusMediaService.EXTRA_CLIP_DURATIONS, clipDurations)
            .putExtra(FocusMediaService.EXTRA_TOTAL_SECONDS, durationSeconds)
            .putExtra(FocusMediaService.EXTRA_START_CLIP_MS, startClipMs)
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
        publishStandaloneUi()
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
        // 至少有一条提示被消费了：让界面做一次微交互
        _beats.tryEmit(outcome.plan.nextPromptIndex)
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
        // 番茄钟启动时会调一次、App 启动时又调一次，只该真正做一次
        if (restored) return
        restored = true
        // 先接独立会话：它自己带墙钟起点，不需要媒体链路也能算准剩余时间
        restoreStandalone()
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
        val soundSecond = FocusPromptSound.of(p.soundIdSecond)
        val firstMs = clipDurationOf(sound)
        val secondMs = if (firstMs != null) clipDurationOf(soundSecond) else null
        if (firstMs != null && secondMs != null) {
            val clipDurations = LongArray(p.offsetsSeconds.size) { if (it % 2 == 0) firstMs else secondMs }
            val intent = Intent(context, FocusMediaService::class.java)
                .setAction(FocusMediaService.ACTION_START)
                .putExtra(FocusMediaService.EXTRA_RES_ID, sound.res)
                .putExtra(FocusMediaService.EXTRA_RES_ID_SECOND, soundSecond.res)
                .putIntegerArrayListExtra(FocusMediaService.EXTRA_OFFSETS, ArrayList(p.offsetsSeconds))
                .putExtra(FocusMediaService.EXTRA_CLIP_DURATIONS, clipDurations)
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
                // OFF 是引擎的"没有会话"，STOPPED 是引擎自己的收尾，都不该被它覆盖
                if (cur == PromptGuard.OFF || g == PromptGuard.STOPPED) return@collect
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
            val id = obtainPreviewSoundId(which)
            if (id == null) {
                android.util.Log.w(TAG, "preview ${which.stableId} 加载失败，无声")
                return@launch
            }
            withContext(Dispatchers.Main) {
                val pool = previewPool ?: return@withContext
                // 先停掉上一个：连点两个音色时不应该听到两个音叠在一起
                previewStreamId?.let { runCatching { pool.stop(it) } }
                previewStreamId = runCatching {
                    pool.play(id, PREVIEW_VOLUME, PREVIEW_VOLUME, 1, 0, 1f)
                }.getOrNull()?.takeIf { it != 0 }
                // play() 返回 0 表示没播（流数超限/参数非法），别当成功
                if (previewStreamId == null) {
                    android.util.Log.w(TAG, "preview ${which.stableId} play() 返回 0，未出声")
                }
            }
        }
    }

    /**
     * 取（必要时加载）某款素材在 SoundPool 里的 soundId；加载失败返回 null（不静默报错）。
     *
     * 加载完成前不播 —— 宁可不响也不要播个半成品。同一素材只加载一次：
     * 七款素材共 88KB，全部缓存也就几百 KB 的解码后内存，比反复 load 便宜。
     */
    private suspend fun obtainPreviewSoundId(sound: FocusPromptSound): Int? =
        previewLock.withLock {
            previewLoaded[sound.stableId]?.let { return@withLock it }
            val pool = ensurePreviewPool() ?: return@withLock null
            // load 是异步的：这里同步等它的完成回调，避免「刚点就播但还没解码好」
            val loaded = suspendCancellableCoroutine<Int?> { cont ->
                val ok = runCatching {
                    pool.load(context, sound.res, 1)
                }.getOrDefault(0)
                if (ok == 0) {
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                // 回调可能在 load 返回前就到达，用标记防止 resume 两次
                var resumed = false
                previewLoadCallbacks[ok] = callback@{ success ->
                    if (resumed) return@callback
                    resumed = true
                    previewLoadCallbacks.remove(ok)
                    cont.resume(if (success) ok else null)
                }
            }
            if (loaded != null) previewLoaded[sound.stableId] = loaded
            loaded
        }

    /** 惰性建 SoundPool；只在主线程碰它（[releasePreview] 与这里都在 Main） */
    private fun ensurePreviewPool(): SoundPool? {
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
            previewLoadCallbacks[sampleId]?.invoke(status == 0)
        }
        previewPool = pool
        return pool
    }

    /**
     * 释放试听资源。由界面在离开时调用（[PromptEngine.preview] 的对称操作），
     * 不释放会一直占着解码后的 PCM 与一个音频输出。
     */
    fun releasePreview() {
        previewPool?.let { pool ->
            runCatching { pool.autoPause() }
            runCatching { pool.release() }
        }
        previewPool = null
        previewLoaded.clear()
        previewStreamId = null
        previewLoadCallbacks.clear()
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    // 试听专用：与正式播放链路（FocusMediaService）完全分开，互不干扰
    private var previewPool: SoundPool? = null
    private var previewStreamId: Int? = null
    private val previewLoaded = HashMap<String, Int>()
    private val previewLoadCallbacks = HashMap<Int, (Boolean) -> Unit>()
    private val previewLock = Mutex()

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

    /**
     * 把当前媒体音量打进日志。
     *
     * 排查「没声音」时最费时间的一步是分不清「代码没播」还是「音量太小」。
     * 实测 15 档音量下第 5 档只有约 2% 的线性幅度（-33dB）—— 提示音本身又短，
     * 很容易被当成 Bug。所以每次开始会话/试听都把档位和百分比记一笔。
     */
    private fun logMediaVolumeHint(tag: String) {
        runCatching {
            val am = context.getSystemService(android.content.Context.AUDIO_SERVICE)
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
        plans.clearStandalone()
        plan = null
        standalone = null
        standaloneTicker?.cancel()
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
                    abandonStandalone(dropFocusRecord = false)
                    settleFocusRecord(s, naturalEnd = false)
                    break
                }
                val nowMs = now()
                val elapsedSec = (s.elapsedMs(nowMs) / 1000L).toInt()
                // 暂停时时间不推进，也就不该消费提示
                if (s.running) onTick(elapsedSec)
                publishStandaloneUi()
                if (elapsedSec >= s.plannedSeconds) {
                    finishStandalone()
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

    /** 计划时长走完：语义等同用户点停止，只是由时间触发 */
    private fun finishStandalone() {
        val s = standalone
        // 调用方就是 ticker 自己：这里不 cancel 它，循环随后 break 并清空句柄
        standalone = null
        _standaloneUi.value = StandaloneUi()
        _state.value = PromptGuard.STOPPED
        settleFocusRecord(s, naturalEnd = true)
        scope.launch { hardStop() }
    }

    /**
     * 把独立会话结算成一条已完成的专注记录。
     *
     * `completed` 恒为 false：这个字段只被 [FocusStats.totals] 用来数"番茄个数"，
     * 随机提示音不是番茄，标成完成会让首页的"N 个番茄"虚高。
     * 但 `actualSeconds` 照记 —— 时长才是热力图和科目分布要的东西。
     *
     * 具体该记多少秒由 [StandaloneUiFactory.settle] 算，口径见那里。
     */
    private fun settleFocusRecord(s: StandaloneSnapshot?, naturalEnd: Boolean) {
        val id = s?.focusSessionId ?: 0L
        if (id <= 0L) return
        val endMs = now()
        when (val settle = StandaloneUiFactory.settle(s, endMs)) {
            // 一秒都没走完就结束（点错了 / 素材坏了）：不留记录
            StandaloneSettle.Drop -> scope.launch { runCatching { repo?.deleteSession(id) } }
            is StandaloneSettle.Close -> scope.launch {
                runCatching { repo?.finishSession(id, endMs, settle.actualSeconds, completed = false) }
            }
        }
    }
    private fun persistStandalone(snapshot: StandaloneSnapshot?) {
        scope.launch { plans.saveStandalone(snapshot) }
    }

    /** 会话没能真正跑起来（无提示可响 / 素材坏了）：清掉快照，别留空转的倒计时 */
    private fun abandonStandalone(dropFocusRecord: Boolean = true) {
        val abandonedId = standalone?.sessionId ?: 0L
        val focusId = standalone?.focusSessionId ?: 0L
        standaloneTicker?.cancel()
        standaloneTicker = null
        standalone = null
        _standaloneUi.value = StandaloneUi()
        scope.launch {
            plans.clearStandalone()
            // 刚建的那条专注记录如果一秒都没走，直接删掉 —— 留着就是一条永远"进行中"的僵尸。
            // 但用户主动停止时不能删：那条记录正是马上要按实际时长结算的那条。
            if (dropFocusRecord && focusId > 0L) runCatching { repo?.deleteSession(focusId) }
            // 计划也属于这段会话的话一并清掉：留着它，下次启动 restore()
            // 会为一个已经不存在的会话重建媒体序列
            if (abandonedId > 0L && plan?.sessionId == abandonedId) {
                plan = null
                plans.clear()
            }
        }
    }

    /** 进程重启后把独立会话接回来；早就走完的直接清掉，不复活 */
    private suspend fun restoreStandalone() {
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
                if (id > 0L) {
                    repo?.finishSession(
                        id = id,
                        endedAt = saved.startedAt + saved.plannedSeconds * 1000L,
                        actualSeconds = saved.plannedSeconds,
                        completed = false,
                    )
                }
            }
            plans.clearStandalone()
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
                if (id > 0L && actual > 0) {
                    repo?.finishSession(id, now(), actual, completed = false)
                } else if (id > 0L) {
                    repo?.deleteSession(id)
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
            return
        }
        plan = savedPlan
        standalone = saved
        publishStandaloneUi()
        startStandaloneTicker()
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

        /** 媒体音量低于这个百分比就在日志里告警（15 档下约第 9 档） */
        private const val VOLUME_LOW_WARN_PERCENT = 60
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
