package com.huelpocket.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.data.prefs.FocusPrefs
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.prefs.PomodoroClockStyle
import com.huelpocket.app.data.prefs.PromptClockStyle
import com.huelpocket.app.data.prefs.PromptForm
import com.huelpocket.app.data.prefs.TimerPreset
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PomodoroEngine
import com.huelpocket.app.focus.PromptEngine
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.TimerUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 不含高频 500ms `timer` tick 的专注页静态状态（偏好、标签、今日汇总与记录、课表候选）。
 *
 * 将 [FocusViewModel.timer] 与静态状态隔离后，计时运行期间 TopAppBar / TagSection /
 * TodayCard / TodayRecords 零重组，只有表盘子组件响应 tick。
 */
@androidx.compose.runtime.Immutable
data class FocusStaticUiState(
    val prefs: FocusPrefs = FocusPrefs(),
    val tags: List<FocusTagEntity> = emptyList(),
    /** 本次要用的标签名；空串 = 未分类 */
    val tagName: String = "",
    val summary: FocusSummary = FocusSummary(),
    val todayRecords: List<FocusRecord> = emptyList(),
    val courseCandidates: List<String> = emptyList(),
)

data class FocusUiState(
    val timer: TimerUi = TimerUi(),
    val prefs: FocusPrefs = FocusPrefs(),
    val tags: List<FocusTagEntity> = emptyList(),
    /** 本次要用的标签名；空串 = 未分类 */
    val tagName: String = "",
    val summary: FocusSummary = FocusSummary(),
    val todayRecords: List<FocusRecord> = emptyList(),
    val courseCandidates: List<String> = emptyList(),
) {
    /** 空闲时按设置里的时长显示，这样改完设置立刻能看到 */
    val displayTotalSeconds: Int
        get() = if (timer.idle) prefs.plannedSeconds(timer.phase) else timer.snapshot.plannedSeconds
}

/**
 * 只依赖“记录”的那部分汇总。
 *
 * 单独一个类型是为了把重计算隔离在 [FocusViewModel.statsFlow] 里：
 * 计时器 tick、偏好变化都不会碰它。
 */
data class FocusStatsBundle(
    val summary: FocusSummary = FocusSummary(),
    val todayRecords: List<FocusRecord> = emptyList(),
)

class FocusViewModel : ViewModel() {

    private val engine: PomodoroEngine = AppGraph.pomodoroEngine
    private val prefsStore: FocusPrefsStore = AppGraph.focusPrefsStore
    private val repo: FocusRepository = AppGraph.focusRepository
    private val scheduleRepo = AppGraph.scheduleRepository

    private val tagName = MutableStateFlow("")
    private val selectedTag = tagName.asStateFlow()

    /** 本学期的课名，排在候选列表最前面（其余学期的放在后面） */
    private val semesterCourseNames = MutableStateFlow<List<String>>(emptyList())

    /**
     * 统计读**全量历史**（从 0 开始）。
     *
     * 以前只查最近 400 天，超过一年的记录会从累计时长里凭空消失。
     * 热力图本身只画 13/53 周（[StudyBoard] 按日期键切片），
     * 所以查全量并不会让界面变慢多少，但累计数字再也不会丢。
     */
    private val records = repo.observeRecords(0L)

    /**
     * 提示音设置页的轻量流：只含本次时长 + 随机提示配置 + 注意事项已读。
     *
     * 那一页用不到番茄钟快照、标签列表、全量历史统计，没理由让它挂在下面那个 5 路 [state] 上 ——
     * 否则番茄钟每 500ms 跳一次，一个静止的设置页也跟着重组、重算。
     */
    val promptForm: StateFlow<PromptForm> = prefsStore.promptFormFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PromptForm())

    /**
     * 全量界面态。
     *
     * ## 为什么拆成两段
     *
     * 统计（[FocusStats.summarize] / [FocusStats.inRange]）每次要遍历全部历史记录，
     * 而它们的输入只有 `allRecords` 与“现在几点”。以前它们和 `engine.state` 写在同一个
     * [combine] 里，于是番茄钟 500ms 一次的 tick 会顺带重算全部历史统计。
     *
     * 现在把“只依赖记录”的那部分单独算好（并 [flowOn] 到 Default 线程），
     * 再和计时器、偏好这些轻量值合成 —— tick 只重建一个 data class，不再遍历历史。
     */
    private val statsFlow: Flow<FocusStatsBundle> = records
        .map { allRecords ->
            val now = System.currentTimeMillis()
            FocusStatsBundle(
                summary = FocusStats.summarize(allRecords, now),
                todayRecords = FocusStats.inRange(
                    allRecords,
                    FocusStats.dayStart(FocusStats.dayKey(now)),
                    FocusStats.dayEnd(FocusStats.dayKey(now)),
                ),
            )
        }
        // 记录集没变就不重算；DB 的 observe 偶尔会因无关写操作重新发射同一个列表
        .distinctUntilChanged()
        // 遍历全部历史记录是纯 CPU 活，不该占主线程。放在 Default，下游合成仍在 Main。
        .flowOn(Dispatchers.Default)

    val staticState: StateFlow<FocusStaticUiState> = combine(
        prefsStore.flow,
        repo.observeTags(),
        statsFlow,
        scheduleRepo.observeCourseNames(),
        semesterCourseNames,
    ) { prefs, tags, stats, names, semNames ->
        FocusStaticUiState(
            prefs = prefs,
            tags = tags.filter { !it.archived },
            summary = stats.summary,
            todayRecords = stats.todayRecords,
            courseCandidates = semNames + names.filterNot { it in semNames },
        )
    }.combine(selectedTag) { ui, selected -> ui.copy(tagName = selected) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FocusStaticUiState())

    val state: StateFlow<FocusUiState> = combine(
        engine.state,
        staticState,
    ) { timer, base ->
        FocusUiState(
            timer = timer,
            prefs = base.prefs,
            tags = base.tags,
            tagName = base.tagName,
            summary = base.summary,
            todayRecords = base.todayRecords,
            courseCandidates = base.courseCandidates,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FocusUiState())

    init {
        viewModelScope.launch {
            // 第一次进来把四个默认标签种好（听课/自习/背单词/写代码）
            repo.ensureDefaultTags()
            // 默认沿用上次用的标签，省一次点击
            val p = prefsStore.current()
            if (p.lastTagName.isNotBlank()) tagName.value = p.lastTagName
        }
        viewModelScope.launch {
            val names = runCatching {
                scheduleRepo.currentSemester()?.let { sem ->
                    scheduleRepo.courses(sem.id).map { it.nameZh }.distinct()
                }
            }.getOrNull()
            semesterCourseNames.value = names.orEmpty()
        }
    }

    /**
     * 引擎的轻量实时态。
     *
     * 首页那张 Bento 卡只要「跑没跑、剩多久」，没理由为了它订阅上面那个 5 路 [state]
     * （含全量历史统计）。直接读引擎，订阅代价降到一次 tick。
     */
    val timer: StateFlow<TimerUi> = engine.state

    // ── 计时操作 ────────────────────────────────────────────────────────

    fun start() {
        val name = tagName.value.trim()
        // 空闲时按钮上写的就是"开始休息"还是"开始专注"，直接跟着 timer.phase 走。
        // 读引擎而不是 [state]：首页长按快捷开始并不订阅 state，用 state 会读到默认的 FOCUS。
        val phase = engine.state.value.phase
        viewModelScope.launch {
            val tag = if (name.isEmpty()) null else repo.ensureTag(name)
            engine.start(
                phase = phase,
                tagId = tag?.id,
                tagName = tag?.name ?: name,
            )
        }
    }

    fun pause() = engine.pause()
    fun resume() = engine.resume()
    fun skip() = engine.skip()
    fun stop() = engine.stop()
    fun extend(minutes: Int) = engine.extend(minutes)
    fun startNext() = engine.startNext()

    /**
     * 首页长按「番茄钟」卡片：空闲就开始一轮专注，否则停掉当前这段。
     *
     * 只做转发 —— 开始/停止的全部逻辑（标签、通知、前台服务、全局状态同步）仍在
     * [start] / [stop] 里，这里不复制任何一份。
     */
    fun toggleQuickPomodoro() {
        if (engine.state.value.idle) start() else stop()
    }

    /**
     * 首页长按「随机提示音」卡片：已在跑就停，没跑就按设置页的参数直接开一段。
     *
     * 参数口径与设置页保持一致（min ≤ max、时长至少比 min 长 1 分钟、微休息夹在合法区间），
     * 这样首页快捷开启不会得到一份「设置页上看不到也改不回来」的配置。
     */
    fun toggleQuickStandalonePrompt(
        replace: Boolean = false,
        onConflict: (StartResult.Conflict) -> Unit = {},
    ) {
        if (promptEngine.standaloneUi.value.active) {
            stopStandalonePrompt()
            return
        }
        viewModelScope.launch {
            val form = prefsStore.promptFormFlow.first()
            val min = form.config.minMinutes.coerceAtLeast(1)
            val max = form.config.maxMinutes.coerceAtLeast(min)
            val dur = form.sessionMinutes.coerceAtLeast(min + 1)
            val rest = form.config.restSeconds
                .coerceIn(RandomPromptConfig.MIN_REST_SECONDS, RandomPromptConfig.MAX_REST_SECONDS)
            val cfg = form.config.copy(
                enabled = true,
                minMinutes = min,
                maxMinutes = max,
                restSeconds = rest,
                soundId = FocusPromptSound.of(form.config.soundId).stableId,
                soundIdSecond = FocusPromptSound.of(form.config.soundIdSecond).stableId,
            )
            startStandalone(
                durationMinutes = dur,
                config = cfg,
                replace = replace,
                onConflict = onConflict,
            )
        }
    }

    // ── 标签 ────────────────────────────────────────────────────────────

    fun selectTag(name: String) {
        tagName.value = name
    }

    fun toggleTag(name: String) {
        tagName.value = if (tagName.value == name) "" else name
    }

    fun createTag(name: String, colorArgb: Int = 0) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val tag = repo.ensureTag(clean, colorArgb)
            if (tag != null) tagName.value = tag.name
        }
    }

    fun renameTag(id: Long, newName: String) = viewModelScope.launch { repo.renameTag(id, newName) }
    fun archiveTag(id: Long) = viewModelScope.launch { repo.archiveTag(id) }

    // ── 设置 ────────────────────────────────────────────────────────────

    fun applyPreset(preset: TimerPreset) = viewModelScope.launch { prefsStore.setPreset(preset) }

    fun saveDurations(focus: Int, short: Int, long: Int, every: Int) = viewModelScope.launch {
        prefsStore.setDurations(focus, short, long, every)
    }

    fun setAutoStart(breakAfterFocus: Boolean, focusAfterBreak: Boolean) = viewModelScope.launch {
        prefsStore.setAutoStart(breakAfterFocus, focusAfterBreak)
    }

    fun setPomodoroClockStyle(style: PomodoroClockStyle) = viewModelScope.launch {
        prefsStore.setPomodoroClockStyle(style)
    }

    fun setPromptClockStyle(style: PromptClockStyle) = viewModelScope.launch {
        prefsStore.setPromptClockStyle(style)
    }

    // ── 随机提示音 ──────────────────────────────────────────────────────

    private val promptEngine: PromptEngine = AppGraph.promptEngine

    /** 音频保障状态：界面如实显示（准备中 / 运行中 / 暂停 / 已降级 / 出错 / 已停止），不粉饰 */
    val promptGuard: StateFlow<PromptGuard> = promptEngine.state

    /**
     * 独立随机提示音会话的实时界面态（剩余时间 / 进度 / 下一条提示）。
     * 暂停、继续、停止都在引擎里，这里只做转发 —— 界面订阅这一个 Flow 就够。
     */
    val standalone: StateFlow<StandaloneUi> = promptEngine.standaloneUi

    /** 仅暴露独立随机提示音的活跃态，避免配置表单页随 1Hz 倒计时重组 */
    val standaloneActive: StateFlow<Boolean> = promptEngine.standaloneUi
        .map { it.active }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            promptEngine.standaloneUi.value.active,
        )

    /** 仅暴露 active/idle 生命周期标记，隔离播放页顶层免受 1Hz 倒计时重组 */
    val standaloneLifecycle: StateFlow<Pair<Boolean, Boolean>> = promptEngine.standaloneUi
        .map { it.active to it.idle }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            promptEngine.standaloneUi.value.let { it.active to it.idle },
        )

    /** 试听单个提示音：传枚举，内部转成 stableId 再交给引擎 */
    fun previewPromptTone(sound: FocusPromptSound) = promptEngine.preview(sound.stableId)

    /** 试听单个提示音（按 stableId，供播放页直接试听当前会话音色） */
    fun previewPromptToneById(soundId: String) = promptEngine.preview(soundId)

    /** 实时切换「触感轻震强度」（0..100，步进 10）：同步持久化到番茄钟与随机提示音 */
    fun setHapticIntensity(intensity: Int) {
        promptEngine.setHapticIntensity(intensity)
        viewModelScope.launch { prefsStore.setHapticIntensity(intensity) }
    }

    /** 播放页一键静音/恢复轻震：保留用户调好的强度档位 */
    fun toggleHapticMute(): Int {
        val form = promptForm.value
        val next = if (form.hapticIntensity > 0) 0 else form.lastNonZeroHapticIntensity.coerceAtLeast(10)
        setHapticIntensity(next)
        return next
    }

    /** 实时切换「提示时轻震」：同时写盘并即时同步给正在运行的随机提示会话 */
    fun setPromptVibrate(enabled: Boolean) {
        val form = promptForm.value
        val next = if (enabled) form.lastNonZeroHapticIntensity.coerceAtLeast(10) else 0
        setHapticIntensity(next)
    }

    fun saveRandomPrompts(config: RandomPromptConfig) = viewModelScope.launch {
        prefsStore.setRandomPrompts(config)
    }

    /**
     * 只保存输入框里的三个数字（本次时长 / 随机间隔 / 微休息）。
     *
     * 与 [saveRandomPrompts] 的区别：不碰 enabled 与两个音色。用户在调参数不等于想开启提示音，
     * 若一并写 enabled=true，改个数字就静默把提示音打开了 —— 那是“故意打断”，不能这样替用户决定。
     */
    fun savePromptInputs(
        sessionMinutes: Int,
        minMinutes: Int,
        maxMinutes: Int,
        restSeconds: Int,
    ) = viewModelScope.launch {
        prefsStore.setPromptInputs(sessionMinutes, minMinutes, maxMinutes, restSeconds)
    }

    /** 试听结束/离开页面时释放 SoundPool，避免一直占着解码后的 PCM 与一个音频输出 */
    fun releasePromptPreview() = promptEngine.releasePreview()

    fun setPromptFollowPomodoro(follow: Boolean) = viewModelScope.launch {
        prefsStore.setPromptFollowPomodoro(follow)
    }

    /** 首次开启时主动展示一次注意事项，之后可以手动再看 */
    fun markRandomPromptsNoticeSeen() = viewModelScope.launch {
        prefsStore.setRandomPromptsNoticeSeen(true)
    }

    /** 独立开始一段随机提示音；冲突时把现有会话信息回调给 UI 让用户选择；[replace] = true 时在锁内原子替换旧会话 */
    fun startStandalone(
        durationMinutes: Int,
        config: RandomPromptConfig,
        replace: Boolean = false,
        onConflict: (StartResult.Conflict) -> Unit,
        onStarted: () -> Unit = {},
    ) = viewModelScope.launch {
        when (val r = promptEngine.startStandalone(durationMinutes * 60, config, replace = replace)) {
            is StartResult.Conflict -> onConflict(r)
            StartResult.Started -> onStarted()
        }
    }

    fun pauseStandalonePrompt() = promptEngine.pauseStandalone()
    fun resumeStandalonePrompt() = promptEngine.resumeStandalone()
    fun stopStandalonePrompt() = promptEngine.stopStandalone()

    // ── 记录 ────────────────────────────────────────────────────────────

    fun deleteRecord(id: Long) = viewModelScope.launch { repo.deleteSession(id) }

    /** 手动补录：忘了开计时器时把这段时间补回去（分钟） */
    fun addManualRecord(minutes: Int, startedAt: Long, note: String = "") {
        if (minutes <= 0) return
        val name = tagName.value.trim()
        viewModelScope.launch {
            val tag = if (name.isEmpty()) null else repo.ensureTag(name)
            repo.addManualSession(
                startedAt = startedAt,
                actualSeconds = minutes * 60,
                tagId = tag?.id,
                tagName = tag?.name ?: name,
                note = note,
            )
        }
    }
}
