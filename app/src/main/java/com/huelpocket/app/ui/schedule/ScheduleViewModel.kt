package com.huelpocket.app.ui.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppError
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.core.WeekMath
import com.huelpocket.app.core.WeekSettings
import com.huelpocket.app.core.WeekSource
import com.huelpocket.app.core.WeekStartDay
import com.huelpocket.app.core.toUserMessage
import com.huelpocket.app.data.auth.AuthRepository
import com.huelpocket.app.data.prefs.ExamItem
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
import com.huelpocket.app.reminder.ExamReminderScheduler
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

    // 本学期的考试日程（教务同步防清空 + 手动添加）
    val exams: List<ExamItem> = emptyList(),
    val syncingExams: Boolean = false,

    // 教务最近推荐的学期 ID（仅作「有新学期」轻量微标，绝不劫持当前学期）
    val easRecommendedSemesterId: Int? = null,
    // 各学期本地已缓存课程门数（学期管理面板轻量展示）
    val semesterCourseCounts: Map<Int, Int> = emptyMap(),
    // 是否在周课表中以淡灰显示非本周课程（默认关闭）
    val showNonCurrentWeekCourses: Boolean = false,

    // 错误
    val error: String? = null,
)

class ScheduleViewModel : ViewModel() {

    private val auth: AuthRepository = AppGraph.authRepository
    private val repo: ScheduleRepository = AppGraph.scheduleRepository
    private val uiPrefs = AppGraph.uiPrefsStore
    private val examStore = AppGraph.examScheduleStore
    private val periodSettings = AppGraph.periodSettingsStore

    private val _state = MutableStateFlow(ScheduleUiState())
    val state: StateFlow<ScheduleUiState> = _state.asStateFlow()

    /** 用户正在左右切周浏览；浏览期间禁止用「今天所在周」覆盖 currentWeek */
    private var browsingWeek = false

    /** 当前启用学期 ID（与 UiPrefsStore 全局持久化同步）；切学期即全局生效 */
    private var selectedSemesterId: Int? = null

    /** 上次对准的日期与开学日期：仅在跨日或用户修改开学日期时才重置 browsingWeek */
    private var lastAlignedDate: LocalDate? = null
    private var lastKnownWeekOneStart: LocalDate? = null

    /** 按学期隔离的手动刷新防抖（切到另一学期刷新不再被「刚刷新过」误拦） */
    private val lastManualRefreshBySemester = HashMap<Int, Long>()

    init {
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            _state.update { it.copy(loggedIn = loggedIn) }
        }
        viewModelScope.launch {
            uiPrefs.flow.collect { prefs ->
                _state.update {
                    it.copy(
                        easRecommendedSemesterId = prefs.easRecommendedSemesterId,
                        showNonCurrentWeekCourses = prefs.showNonCurrentWeekCourses,
                    )
                }
            }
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
        val current = selectedSemesterId?.let { id -> repo.semester(id) }
            ?: repo.currentSemester()
        if (current != null) {
            selectedSemesterId = current.id
        }
        // 正在查看的学期即使被过滤规则排到窗口外也要带出来，否则切回去会看不到自己刚看的学期
        val semesters = repo.semesters(includeSemesterId = current?.id)
        val periods = periodSettings.periods()
        val courseCounts = runCatching { repo.semesterCourseCounts() }.getOrDefault(emptyMap())
        val today = LocalDate.now()
        val weekStatus = TodayTimetable.weekStatus(
            repo = repo,
            prefs = uiPrefs,
            date = today,
            semesterOverride = current,
            examStore = examStore,
        )

        val dateChanged = lastAlignedDate != null && lastAlignedDate != today
        val weekStartChanged = lastKnownWeekOneStart != null &&
            lastKnownWeekOneStart != weekStatus.weekOneStart
        if (dateChanged || weekStartChanged) {
            browsingWeek = false
        }
        lastAlignedDate = today
        lastKnownWeekOneStart = weekStatus.weekOneStart

        val courses = current?.let { repo.courses(it.id) }.orEmpty()
        val sessions = current?.let { repo.sessionsOfSemester(it.id) }.orEmpty()
        val fetchedAt = current?.let { repo.lastFetchedAt(ScheduleRepository.SOURCE_EAS, it.id) }
        val overrides = current?.let { repo.scheduleOverrides(it.id) }.orEmpty()
        val exams = current?.let { examStore.bySemester(it.id) }.orEmpty()

        _state.update {
            val total = weekStatus.totalWeeks.coerceAtLeast(1)
            it.copy(
                semesters = semesters,
                currentSemester = current,
                periods = periods,
                weekStatus = weekStatus,
                realWeek = weekStatus.displayWeek,
                totalWeeks = total,
                // 用户正在切周浏览时不要覆盖浏览位置；仅跨日或改开学日期才重置到今天所在周
                currentWeek = if (browsingWeek) {
                    it.currentWeek.coerceIn(1, total)
                } else {
                    weekStatus.displayWeek ?: 1
                },
                courses = courses,
                sessions = sessions,
                dataFetchedAt = fetchedAt,
                overrides = overrides,
                exams = exams,
                semesterCourseCounts = courseCounts,
                loading = false,
            )
        }
    }

    private suspend fun refreshInBackground(
        retried: Boolean = false,
        targetSemesterIdOverride: Int? = null,
    ) {
        _state.update { it.copy(refreshing = true) }
        try {
            repo.refreshSemesters()

            // 优先使用显式目标或经校历防劫持保护后的全局启用学期；绝不被内存旧值或教务未来空学期覆盖
            val desiredId = targetSemesterIdOverride ?: uiPrefs.activeSemesterId() ?: selectedSemesterId
            val target = desiredId?.let { id -> repo.semester(id) } ?: repo.currentSemester()
            if (target != null) {
                selectedSemesterId = target.id
            }
            target?.let { semester ->
                repo.refreshCourseTable(semester.id)
                // 同步拉取该学期考试安排（失败静默，且内置防清空保护）
                runBestEffort { repo.refreshExams(semester.id) }
                // 重算周次 + UI（学期可能刚变，开学日期/总周数也要跟着更新）
                loadCachedData()
                // 课表与考试同步成功后立刻刷新桌面小组件与全部提醒
                AppGraph.appContextOrNull()?.let { ctx ->
                    runBestEffort { Widgets.refreshAll(ctx) }
                    runBestEffort { ClassReminderScheduler.reschedule(ctx) }
                    runBestEffort { ExamReminderScheduler.reschedule(ctx) }
                }
            }

            _state.update { it.copy(refreshing = false, cacheNotice = null) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (!retried && isSessionExpired(e)) {
                if (silentRelogin()) {
                    android.util.Log.i(TAG, "教务会话失效，已静默重登；重试课表刷新")
                    refreshInBackground(retried = true, targetSemesterIdOverride = targetSemesterIdOverride)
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

    /**
     * 手动刷新（按当前学期独立 30 秒防抖，切换学期后可立即同步，不再被「刚刷新过」误拦）
     */
    fun refresh() {
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            if (!loggedIn) {
                _state.update { it.copy(loggedIn = false, error = "请先登录") }
                return@launch
            }
            val semId = selectedSemesterId ?: _state.value.currentSemester?.id ?: 0
            val now = System.currentTimeMillis()
            val prevAt = lastManualRefreshBySemester[semId] ?: 0L
            if (now - prevAt < 30_000L) {
                _state.update { it.copy(cacheNotice = "刚刷新过，稍后再试") }
                return@launch
            }
            lastManualRefreshBySemester[semId] = now
            refreshInBackground(targetSemesterIdOverride = semId.takeIf { it != 0 })
        }
    }

    /**
     * 切换当前启用学期（全局持久化生效：日视图 / 周视图 / 桌面小组件 / 提醒统一切换）。
     *
     * 若目标学期本地尚无课表缓存且已登录，自动静默拉取（不消耗/不受其他学期 30 秒防抖限制）。
     */
    fun selectSemester(semester: Semester) {
        selectedSemesterId = semester.id
        viewModelScope.launch {
            _state.update { it.copy(currentSemester = semester, loading = true, cacheNotice = null) }
            repo.setActiveSemester(semester.id)
            browsingWeek = false
            loadCachedData()
            AppGraph.appContextOrNull()?.let { ctx ->
                runBestEffort { Widgets.refreshAll(ctx) }
                runBestEffort { ClassReminderScheduler.reschedule(ctx) }
                runBestEffort { ExamReminderScheduler.reschedule(ctx) }
            }
            val hasLocal = repo.hasCourseData(semester.id)
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            if (!hasLocal && loggedIn) {
                refreshInBackground(targetSemesterIdOverride = semester.id)
            }
        }
    }

    /** 快捷校准当前启用学期的第 1 周周一（学期管理面板内一步完成） */
    fun setCurrentSemesterWeekOneStart(date: LocalDate) {
        val semester = _state.value.currentSemester ?: return
        viewModelScope.launch {
            val monday = WeekMath.startOfWeek(date, WeekStartDay.MONDAY)
            uiPrefs.saveWeekSettings(
                semester.id,
                WeekSettings(
                    weekOneStart = monday,
                    startDay = WeekStartDay.MONDAY,
                    totalWeeks = _state.value.totalWeeks,
                    confirmed = true,
                    source = WeekSource.USER,
                ),
            )
            browsingWeek = false
            syncAfterWrite()
        }
    }

    fun setShowNonCurrentWeekCourses(enabled: Boolean) {
        viewModelScope.launch {
            uiPrefs.setShowNonCurrentWeekCourses(enabled)
        }
    }

    // ── 考试日程（教务同步 + 手动双通道） ───────────────────────────────

    fun syncExams(onResult: ((String) -> Unit)? = null) {
        val semester = _state.value.currentSemester ?: return
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { auth.isLoggedIn() }
            if (!loggedIn) {
                onResult?.invoke("请先登录教务后再同步考试")
                return@launch
            }
            _state.update { it.copy(syncingExams = true) }
            val msg = try {
                val count = repo.refreshExams(semester.id)
                loadCachedData()
                AppGraph.appContextOrNull()?.let { ctx ->
                    runBestEffort { ExamReminderScheduler.reschedule(ctx) }
                }
                if (count > 0) {
                    "已同步 $count 场教务考试"
                } else if (_state.value.exams.isNotEmpty()) {
                    "当前教务系统暂无本学期考试安排（已保留本地记录）"
                } else {
                    "当前教务系统暂无本学期考试安排"
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (isSessionExpired(e) && silentRelogin()) {
                    runCatching {
                        val count = repo.refreshExams(semester.id)
                        loadCachedData()
                        AppGraph.appContextOrNull()?.let { ctx ->
                            runBestEffort { ExamReminderScheduler.reschedule(ctx) }
                        }
                        if (count > 0) {
                            "已同步 $count 场教务考试"
                        } else if (_state.value.exams.isNotEmpty()) {
                            "当前教务系统暂无本学期考试安排（已保留本地记录）"
                        } else {
                            "当前教务系统暂无本学期考试安排"
                        }
                    }.getOrElse { err -> "同步失败：${err.toUserMessage()}" }
                } else {
                    "同步失败：${e.toUserMessage()}"
                }
            }
            _state.update { it.copy(syncingExams = false) }
            onResult?.invoke(msg)
        }
    }

    fun saveExam(item: ExamItem) {
        viewModelScope.launch {
            examStore.upsert(item.copy(updatedAt = System.currentTimeMillis()))
            loadCachedData()
            AppGraph.appContextOrNull()?.let { ctx ->
                runBestEffort { ExamReminderScheduler.reschedule(ctx) }
            }
        }
    }

    fun deleteExam(id: String) {
        viewModelScope.launch {
            examStore.deleteById(id)
            loadCachedData()
            AppGraph.appContextOrNull()?.let { ctx ->
                runBestEffort { ExamReminderScheduler.reschedule(ctx) }
            }
        }
    }

    fun toggleExamRemind(id: String, enabled: Boolean) {
        viewModelScope.launch {
            examStore.setRemindEnabled(id, enabled)
            loadCachedData()
            AppGraph.appContextOrNull()?.let { ctx ->
                runBestEffort { ExamReminderScheduler.reschedule(ctx) }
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
            runBestEffort { ExamReminderScheduler.reschedule(ctx) }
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
