package com.huelpocket.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.data.prefs.FocusPrefs
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.prefs.TimerPreset
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.focus.PomodoroEngine
import com.huelpocket.app.focus.PromptEngine
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.PromptRuntime
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.TimerUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

class FocusViewModel : ViewModel() {

    private val engine: PomodoroEngine = AppGraph.pomodoroEngine
    private val prefsStore: FocusPrefsStore = AppGraph.focusPrefsStore
    private val repo: FocusRepository = AppGraph.focusRepository
    private val scheduleRepo = AppGraph.scheduleRepository

    private val tagName = MutableStateFlow("")
    private val selectedTag = tagName.asStateFlow()

    /** 本学期的课名，排在候选列表最前面（其余学期的放在后面） */
    private val semesterCourseNames = MutableStateFlow<List<String>>(emptyList())

    /** 统计要往前看多久：热力图最久 53 周，多留一点余量 */
    private val recordsSince = FocusStats.dayStart(
        FocusStats.dayKey(System.currentTimeMillis()).minusDays(400),
    )

    private val records = repo.observeRecords(recordsSince)

    val state: StateFlow<FocusUiState> = combine(
        engine.state,
        prefsStore.flow,
        repo.observeTags(),
        records,
        scheduleRepo.observeCourseNames(),
    ) { timer, prefs, tags, allRecords, names ->
        val now = System.currentTimeMillis()
        FocusUiState(
            timer = timer,
            prefs = prefs,
            tags = tags.filter { !it.archived },
            summary = FocusStats.summarize(allRecords, now),
            todayRecords = FocusStats.inRange(
                allRecords,
                FocusStats.dayStart(FocusStats.dayKey(now)),
                FocusStats.dayEnd(FocusStats.dayKey(now)),
            ),
            courseCandidates = semesterCourseNames.value +
                names.filterNot { it in semesterCourseNames.value },
        )
    }.combine(selectedTag) { ui, selected -> ui.copy(tagName = selected) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FocusUiState())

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

    // ── 计时操作 ────────────────────────────────────────────────────────

    fun start() {
        val name = tagName.value.trim()
        // 空闲时按钮上写的就是"开始休息"还是"开始专注"，直接跟着 timer.phase 走
        val phase = state.value.timer.phase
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

    // ── 随机提示音 ──────────────────────────────────────────────────────

    private val promptEngine: PromptEngine = AppGraph.promptEngine

    /** 音频保障状态：界面如实显示（准备中 / 运行中 / 暂停 / 已降级 / 出错 / 已停止），不粉饰 */
    val promptGuard: StateFlow<PromptGuard> = promptEngine.state

    /**
     * 独立随机提示音会话的实时界面态（剩余时间 / 进度 / 下一条提示）。
     * 暂停、继续、停止都在引擎里，这里只做转发 —— 界面订阅这一个 Flow 就够。
     */
    val standalone: StateFlow<StandaloneUi> = promptEngine.standaloneUi

    /** 试听：直接播同一份 raw 素材，和正式提示同一条路径；[soundId] 空则用当前选的 */
    fun previewPromptTone(soundId: String? = null) = promptEngine.preview(soundId)

    fun saveRandomPrompts(config: RandomPromptConfig) = viewModelScope.launch {
        prefsStore.setRandomPrompts(config)
    }

    fun setPromptFollowPomodoro(follow: Boolean) = viewModelScope.launch {
        prefsStore.setPromptFollowPomodoro(follow)
    }

    /** 首次开启时主动展示一次注意事项，之后可以手动再看 */
    fun markRandomPromptsNoticeSeen() = viewModelScope.launch {
        prefsStore.setRandomPromptsNoticeSeen(true)
    }

    /** 独立开始一段随机提示音；冲突时把现有会话信息回调给 UI 让用户选择 */
    fun startStandalone(
        durationMinutes: Int,
        config: RandomPromptConfig,
        onConflict: (StartResult.Conflict) -> Unit,
        onStarted: () -> Unit = {},
    ) = viewModelScope.launch {
        when (val r = promptEngine.startStandalone(durationMinutes * 60, config)) {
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
