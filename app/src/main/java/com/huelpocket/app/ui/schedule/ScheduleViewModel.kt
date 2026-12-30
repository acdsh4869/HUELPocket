package com.huelpocket.app.ui.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppError
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.core.toUserMessage
import com.huelpocket.app.data.auth.AuthRepository
import com.huelpocket.app.data.prefs.ScheduleOverride
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.data.repo.TodayTimetable
import com.huelpocket.app.domain.Course
import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.PlanSpec
import com.huelpocket.app.domain.Semester
import com.huelpocket.app.domain.Session
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.ui.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class ScheduleUiState(
    val started: Boolean = false,
    val loading: Boolean = false,
    val loggedIn: Boolean = false,

    // 教学周参数
    val weekStart: LocalDate? = null,
    val weekTotal: Int? = null,

    // 缓存状态
    val dataFetchedAt: Long? = null,
    val refreshing: Boolean = false,
    val cacheNotice: String? = null,
    val cacheNoticeNeedsLogin: Boolean = false,

    // 学期与课程
    val semesters: List<Semester> = emptyList(),
    val currentSemester: Semester? = null,
    val courses: List<Course> = emptyList(),
    val sessions: List<Session> = emptyList(),
    val periods: List<Period> = emptyList(),

    // 当前周次（浏览中的周；不一定等于今天所在周）
    val currentWeek: Int = 1,

    // 今天真实所在教学周（用于「本周」标注与「回到本周」）
    val realWeek: Int? = null,

    // 学期总周数（周切换器的右边界）
    val totalWeeks: Int = 20,

    // 当前教学周状态（开学前 / 学期内 / 假期）
    val weekStatus: HuelSemester.Status? = null,

    // 本学期的手动调课 / 停课记录（徽标与「调课记录」弹层用）
    val overrides: List<ScheduleOverride> = emptyList(),

    // 错误
    val error: String? = null,
)

class ScheduleViewModel : ViewModel() {

    private val auth: AuthRepository = AppGraph.authRepository
    private val repo: ScheduleRepository = AppGraph.scheduleRepository
    private val uiPrefs = AppGraph.uiPrefsStore
    private val periodSettings = AppGraph.periodSettingsStore

    private val _state = MutableStateFlow(ScheduleUiState())
    val state: StateFlow<ScheduleUiState> = _state.asStateFlow()

    /** 用户正在左右切周浏览；浏览期间禁止用「今天所在周」覆盖 currentWeek */
    private var browsingWeek = false

    /** 用户手动选中的学期 ID（null = 跟随数据库当前学期）；避免回前台 ON_RESUME 被冲回默认学期 */
    private var selectedSemesterId: Int? = null

    /** 上次对准的日期与开学日期：仅在跨日或用户修改开学日期时才重置 browsingWeek */
    private var lastAlignedDate: LocalDate? = null
    private var lastKnownWeekOneStart: LocalDate? = null

    init {
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            _state.update { it.copy(loggedIn = loggedIn) }
        }
    }

    /**
     * 启动加载：先显示缓存，再后台刷新
     */
    fun start() {
        if (_state.value.started) return
        _state.update { it.copy(started = true, loading = true) }

        viewModelScope.launch {
            try {
                // 先加载本地缓存；作息表由 DataStore 提供，离线时同样生效
                loadCachedData()

                // 如果已登录，后台刷新
                val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
                _state.update { it.copy(loggedIn = loggedIn) }
                if (loggedIn) {
                    refreshInBackground()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }

    private suspend fun loadCachedData() {
        // 正在查看的学期即使被过滤规则排到窗口外也要带出来，否则切回去会看不到自己刚看的学期
        val semesters = repo.semesters(includeSemesterId = selectedSemesterId)
        val current = selectedSemesterId?.let { id -> semesters.firstOrNull { it.id == id } }
            ?: selectedSemesterId?.let { id -> repo.semester(id) }
            ?: repo.currentSemester()
        val periods = periodSettings.periods()
        val today = LocalDate.now()
        val weekStatus = com.huelpocket.app.data.repo.TodayTimetable
            .weekStatus(repo, uiPrefs, today, semesterOverride = current)

        val dateChanged = lastAlignedDate != null && lastAlignedDate != today
        val weekStartChanged = lastKnownWeekOneStart != null &&
            lastKnownWeekOneStart != weekStatus.weekOneStart
        if (dateChanged || weekStartChanged) {
            browsingWeek = false
        }
        lastAlignedDate = today
        lastKnownWeekOneStart = weekStatus.weekOneStart

        _state.update {
            val total = weekStatus.totalWeeks.coerceAtLeast(1)
            it.copy(
                semesters = semesters,
                currentSemester = current,
                periods = periods,
                weekStatus = weekStatus,
                realWeek = weekStatus.displayWeek,
                totalWeeks = weekStatus.totalWeeks,
                // 用户正在切周浏览时不要覆盖浏览位置；仅跨日或改开学日期才重置到今天所在周
                currentWeek = if (browsingWeek) {
                    it.currentWeek.coerceIn(1, total)
                } else {
                    weekStatus.displayWeek ?: 1
                },
                loading = false,
            )
        }

        current?.let { semester ->
            val courses = repo.courses(semester.id)
            val sessions = repo.sessionsOfSemester(semester.id)
            val fetchedAt = repo.lastFetchedAt(ScheduleRepository.SOURCE_EAS, semester.id)
            val overrides = repo.scheduleOverrides(semester.id)

            _state.update {
                it.copy(
                    courses = courses,
                    sessions = sessions,
                    dataFetchedAt = fetchedAt,
                    overrides = overrides,
                )
            }
        }
    }

    private suspend fun refreshInBackground(retried: Boolean = false) {
        _state.update { it.copy(refreshing = true) }
        try {
            repo.refreshSemesters()

            // 优先刷新**当前选中/当前学期**：用户切到旧学期或刚重登后，若只刷新数据库
            // 当前学期，选中学期就永远拿不到新数据（“重新同步了但课表还是没变”）。
            val target = selectedSemesterId?.let { id -> repo.semester(id) } ?: repo.currentSemester()
            target?.let { semester ->
                repo.refreshCourseTable(semester.id)
                // 重算周次 + UI（学期可能刚变，开学日期/总周数也要跟着更新）
                loadCachedData()
                // 课表同步成功后立刻刷新桌面小组件，不等 30 分钟周期；
                // 上课提醒依赖课表内容，同一处一并重排闹钟（失败静默，不影响课表刷新主链路）
                AppGraph.appContextOrNull()?.let { ctx ->
                    runBestEffort { Widgets.refreshAll(ctx) }
                    runBestEffort { ClassReminderScheduler.reschedule(ctx) }
                }
            }

            _state.update { it.copy(refreshing = false, cacheNotice = null) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (!retried && isSessionExpired(e)) {
                if (silentRelogin()) {
                    android.util.Log.i(TAG, "教务会话失效，已静默重登；重试课表刷新")
                    refreshInBackground(retried = true)
                    return
                }

                android.util.Log.w(TAG, "教务会话失效，静默重登失败；显示缓存课表", e)
                loadCachedData()
                _state.update {
                    it.copy(
                        refreshing = false,
                        error = null,
                        cacheNotice = "登录已过期，正在显示缓存课表；请重新登录后刷新",
                        cacheNoticeNeedsLogin = true,
                    )
                }
                return
            }

            android.util.Log.w(TAG, "课表刷新失败；显示缓存课表", e)
            _state.update {
                it.copy(
                    refreshing = false,
                    error = null,
                    cacheNotice = "刷新失败：${e.toUserMessage()}",
                )
            }
        }
    }

    private fun isSessionExpired(e: Exception): Boolean {
        if (e is AppError.ReLoginRequired) return true
        if (e !is AppError.Server) return false
        if (e.code == 302) return true
        val message = e.message.orEmpty()
        return message.contains("302") ||
            message.contains("无功能权限") ||
            message.contains("会话已过期")
    }

    /** 用本机加密保存的凭证静默重登一次；没有凭证或需要验证码时不做静默尝试 */
    private suspend fun silentRelogin(): Boolean {
        val credentials = withContext(Dispatchers.IO) {
            AppGraph.refreshCredentialVault.read()
        } ?: return false
        val (account, password) = credentials
        return try {
            when (auth.beginLogin(account, password)) {
                is AuthRepository.LoginStep.Success -> true
                else -> false
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }
    }

    /** P2-2：手动刷新频控（30 秒最小间隔，防连续下拉打接口） */
    private var lastManualRefreshAt = 0L

    /**
     * 手动刷新
     */
    fun refresh() {
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            if (!loggedIn) {
                _state.update { it.copy(loggedIn = false, error = "请先登录") }
                return@launch
            }
            val now = System.currentTimeMillis()
            if (now - lastManualRefreshAt < 30_000L) {
                _state.update { it.copy(cacheNotice = "刚刷新过，稍后再试") }
                return@launch
            }
            lastManualRefreshAt = now
            refreshInBackground()
        }
    }

    /**
     * 切换学期。
     *
     * 体检 #2：不能只换 courses/sessions —— weekStatus/realWeek/currentWeek 也必须
     * 按新学期重算（原实现周次还是数据库当前学期的，翻旧学期时日期全错）。
     */
    fun selectSemester(semester: Semester) {
        selectedSemesterId = semester.id
        viewModelScope.launch {
            _state.update { it.copy(currentSemester = semester, loading = true) }
            val courses = repo.courses(semester.id)
            val sessions = repo.sessionsOfSemester(semester.id)
            val fetchedAt = repo.lastFetchedAt(ScheduleRepository.SOURCE_EAS, semester.id)
            val overrides = repo.scheduleOverrides(semester.id)
            // 与 loadCachedData 同口径，只是目标学期换成用户选中的
            val today = LocalDate.now()
            val weekStatus = TodayTimetable.weekStatus(repo, uiPrefs, today, semester)
            browsingWeek = false // 旧学期的浏览位置没有意义，对准新学期今天所在周
            lastAlignedDate = today
            lastKnownWeekOneStart = weekStatus.weekOneStart
            _state.update {
                it.copy(
                    courses = courses,
                    sessions = sessions,
                    dataFetchedAt = fetchedAt,
                    overrides = overrides,
                    weekStatus = weekStatus,
                    realWeek = weekStatus.displayWeek,
                    totalWeeks = weekStatus.totalWeeks,
                    currentWeek = weekStatus.displayWeek ?: 1,
                    loading = false,
                )
            }
        }
    }

    /** 按 ID 切换学期（课程总览页用） */
    fun selectSemesterById(semesterId: Int) {
        selectedSemesterId = semesterId
        viewModelScope.launch {
            val semester = repo.semester(semesterId) ?: return@launch
            selectSemester(semester)
        }
    }

    /**
     * 从后台 / 登录页 / 设置页回来时调用：
     * 1. 刷新登录态；若刚完成重新登录（或此前有过期横幅），清除过期错误态并自动重拉课表；
     * 2. 保留用户当前选中的学期与浏览周次，仅在跨日或开学日期发生变更时重置回本周；
     * 3. 重读节次 Flow，设置页修改作息后返回课表立即生效。
     */
    fun realignToCurrentWeek() {
        viewModelScope.launch {
            val wasLoggedIn = _state.value.loggedIn
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            val hadExpiredNotice = _state.value.cacheNoticeNeedsLogin
            _state.update { it.copy(loggedIn = loggedIn) }
            loadCachedData()

            if (loggedIn && (hadExpiredNotice || !wasLoggedIn)) {
                // 登录成功返回：过期横幅必须消失，并立即重新拉取课表
                _state.update {
                    it.copy(
                        cacheNotice = null,
                        cacheNoticeNeedsLogin = false,
                        error = null,
                    )
                }
                refreshInBackground()
            }
        }
    }

    /**
     * 切换周次（浏览）。范围钳制在 1..学期总周数；
     * 浏览期间 loadCachedData 不会用「今天所在周」覆盖此值。
     */
    fun selectWeek(week: Int) {
        val total = _state.value.totalWeeks.coerceAtLeast(1)
        browsingWeek = true
        _state.update { it.copy(currentWeek = week.coerceIn(1, total)) }
    }

    /** 回到今天所在的教学周 */
    fun backToCurrentWeek() {
        browsingWeek = false
        val real = _state.value.realWeek ?: 1
        _state.update { it.copy(currentWeek = real.coerceIn(1, _state.value.totalWeeks)) }
    }

    // ── 自定义日程 ──────────────────────────────────────────────────────
    suspend fun customPlans(semesterId: Int): List<Plan> = repo.customPlans(semesterId)

    /**
     * 新建 / 修改自定义日程。
     *
     * 日程也是课表里的一节课（`source = "custom"`），会进「下一节课」的计算，
     * 所以写库成功后必须重排上课提醒 —— 否则新加的日程不会提醒、改过时间的还在按旧时间响。
     */
    suspend fun savePlan(spec: PlanSpec): String {
        val code = repo.savePlan(spec)
        syncAfterWrite()
        return code
    }

    /** 删除自定义日程：删掉的日程不该再提醒，同样重排 */
    suspend fun deletePlan(semesterId: Int, code: String) {
        repo.deletePlan(semesterId, code)
        syncAfterWrite()
    }

    // ── 本地调课覆盖层（临时调课 / 停课 + 长期调整）─────────────────────

    /**
     * 保存一条调课 / 停课覆盖，并**立刻全局联动**：
     * 周课表网格与 `overrides` 徽标（[loadCachedData]）、桌面小组件、上课提醒闹钟。
     */
    suspend fun saveScheduleOverride(override: ScheduleOverride) {
        repo.saveScheduleOverride(override)
        syncAfterWrite()
    }

    /** 删掉一条覆盖（= 该条恢复教务原样），同样立刻联动 */
    suspend fun removeScheduleOverride(id: String) {
        repo.removeScheduleOverride(id)
        syncAfterWrite()
    }

    /** 恢复某课程某时段教务原样（单次 + 长期一起清） */
    suspend fun clearSlotOverrides(
        semesterId: Int,
        courseCode: String,
        origWeekday: Int,
        origStartUnit: Int,
    ) {
        repo.clearSlotOverrides(semesterId, courseCode, origWeekday, origStartUnit)
        syncAfterWrite()
    }

    /** 一键恢复整学期教务原样 */
    suspend fun clearSemesterOverrides(semesterId: Int) {
        repo.clearSemesterOverrides(semesterId)
        syncAfterWrite()
    }

    /**
     * 任何一次课表写入之后的统一收尾：
     * 1. 重读缓存 → 周课表网格与 `overrides` 立即刷新（无需手动下拉）；
     * 2. 桌面小组件重绘（否则桌面还是旧课表）；
     * 3. 上课提醒重排（否则调到新时间的课还在按旧时间响、停掉的课还在提醒）。
     */
    private suspend fun syncAfterWrite() {
        loadCachedData()
        AppGraph.appContextOrNull()?.let { ctx ->
            runBestEffort { Widgets.refreshAll(ctx) }
            runBestEffort { ClassReminderScheduler.reschedule(ctx) }
        }
    }

    private suspend fun runBestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    suspend fun planConflicts(semesterId: Int, spec: PlanSpec): List<Session> =
        repo.planConflicts(semesterId, spec)

    private companion object {
        const val TAG = "HUELPocket"
    }
}
