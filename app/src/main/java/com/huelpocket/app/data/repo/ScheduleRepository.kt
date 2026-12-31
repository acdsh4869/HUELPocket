package com.huelpocket.app.data.repo

import android.util.Log
import androidx.room.withTransaction
import com.huelpocket.app.core.AppError
import com.huelpocket.app.core.HuelTimetable
import com.huelpocket.app.data.auth.AuthRepository
import com.huelpocket.app.data.db.AppDatabase
import com.huelpocket.app.data.db.CourseEntity
import com.huelpocket.app.data.db.CourseSessionEntity
import com.huelpocket.app.data.db.DisplayOverrideEntity
import com.huelpocket.app.data.db.PeriodEntity
import com.huelpocket.app.data.db.SemesterEntity
import com.huelpocket.app.data.db.RoomOccupancyEntity
import com.huelpocket.app.data.db.TimetableSyncEntity
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.prefs.ExamScheduleStore
import com.huelpocket.app.data.prefs.ScheduleOverride
import com.huelpocket.app.data.prefs.ScheduleOverrideScope
import com.huelpocket.app.data.prefs.ScheduleOverrideStore
import com.huelpocket.app.data.prefs.UiPrefsStore
import com.huelpocket.app.data.prefs.parseZhengFangExamTime
import com.huelpocket.app.domain.RoomOccupation
import com.huelpocket.app.data.eas.ZhengFangEasClient
import com.huelpocket.app.domain.Course
import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.PlanSpec
import com.huelpocket.app.domain.Semester
import com.huelpocket.app.domain.SemesterCatalog
import com.huelpocket.app.domain.Session
import com.huelpocket.app.domain.WeekAlignment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * 课表仓库。
 *
 * 设计要点：**拉一次整学期，之后全部本地算**。切周、课程详情、课程总览都不再发请求，
 * 所以课表页很快而且**离线可用**。
 *
 * 教学周号由服务端下发（每条上课记录自带 `weekIndex`），"今天的课"优先按**真实日期**匹配
 * ——这样学校调休/调课时不需要任何特殊处理。
 */
class ScheduleRepository(
    private val db: AppDatabase,
    private val eas: ZhengFangEasClient,
    private val auth: AuthRepository,
    private val periodSettings: com.huelpocket.app.data.prefs.PeriodSettingsStore,
    /** 本地调课覆盖层（临时加课 / 调课 / 停课 + 长期调整）；null = 未挂载（旧调用方 / 单测） */
    private val scheduleOverrideStore: ScheduleOverrideStore? = null,
    /** 全局偏好仓库（持久化当前启用学期与教务新学期推荐提示）；null = 旧单测调用方 */
    private val uiPrefsStore: UiPrefsStore? = null,
    /** 考试日程本地仓库（教务同步防清空 + 手动添加）；null = 旧单测调用方 */
    private val examScheduleStore: ExamScheduleStore? = null,
) {

    // ── 同步 ─────────────────────────────────────────────────────────────

    /**
     * 拉学期列表，并执行「防教务提前切空学期劫持」保护：
     * 1. 把教务 `<option selected>` 记为 `easRecommendedSemesterId`（供界面显示轻量「有新学期」标签）；
     * 2. 若用户已锁定/启用了某有效学期（`activeSemesterId`）或数据库原当前学期在本地已有课，
     *    **绝不被教务提前切出的空下学期覆盖**；
     * 3. 首次启动无锁定学期时，按自然日历（8月~次年1月为第1学期、2~7月为第2学期）优先匹配真实在读学期。
     */
    suspend fun refreshSemesters() {
        if (!auth.isLoggedIn()) throw AppError.ReLoginRequired()
        val list = eas.fetchSemesterList()

        val easSelectedYear = list.years.firstOrNull { it.selected }?.value ?: list.years.firstOrNull()?.value ?: return
        val easSelectedTerm = list.terms.firstOrNull { it.selected }?.value ?: list.terms.firstOrNull()?.value ?: return

        val easSelectedId = "${easSelectedYear}_${easSelectedTerm}".hashCode()
        val easSelectedYearLabel = list.years.firstOrNull { it.value == easSelectedYear }?.label.orEmpty()
        val easSelectedTermLabel = list.terms.firstOrNull { it.value == easSelectedTerm }?.label.orEmpty()
        val calendarAnchor = com.huelpocket.app.core.HuelSemester.activeTermKeyAt(LocalDate.now())
        val easAnchor = SemesterCatalog.parseTermKey(
            code = "$easSelectedYear-$easSelectedTerm",
            schoolYear = easSelectedYearLabel,
            nameZh = if (easSelectedTermLabel.isNotBlank()) "$easSelectedYearLabel 第${easSelectedTermLabel}学期" else "",
        )
        // 过滤窗口锚点取日历锚点与教务推荐锚点的较大值，确保当前在读学期与刚开放的下学期都在列表里
        val filterAnchor = if (easAnchor != null && easAnchor > calendarAnchor) easAnchor else calendarAnchor

        val needsCalendarRepair = uiPrefsStore != null &&
            uiPrefsStore.calendarRepairVersion() < UiPrefsStore.CURRENT_CALENDAR_REPAIR_VERSION
        val savedActiveId = if (needsCalendarRepair) null else uiPrefsStore?.activeSemesterId()
        val now = System.currentTimeMillis()
        var resolvedActiveId: Int? = null

        db.withTransaction {
            val existingDataIds = semesterIdsWithData()
            val previousCurrentId = db.semesterDao().current()?.id
            val semesters = mutableListOf<SemesterEntity>()
            list.years.forEach { year ->
                list.terms.forEach { term ->
                    val id = "${year.value}_${term.value}".hashCode()
                    val code = "${year.value}-${term.value}"
                    val nameZh = "${year.label} 第${term.label}学期"
                    val isPinned = id == easSelectedId || id == savedActiveId || id == previousCurrentId
                    val keep = SemesterCatalog.shouldInclude(
                        key = SemesterCatalog.parseTermKey(code, year.label, nameZh),
                        isCurrent = isPinned,
                        hasLocalData = id in existingDataIds,
                        isPinned = isPinned,
                        anchor = filterAnchor,
                    )
                    if (keep) {
                        semesters.add(
                            SemesterEntity(
                                id = id,
                                code = code,
                                nameZh = nameZh,
                                schoolYear = year.label,
                                startDate = null,
                                endDate = null,
                                weekStartOnSunday = false,
                                weekIndicesCsv = (1..20).joinToString(","),
                                isCurrent = false,
                                updatedAt = now,
                            ),
                        )
                    }
                }
            }
            db.semesterDao().upsertAll(semesters)
            val allInDb = db.semesterDao().all().map { it.toDomain() }
            resolvedActiveId = resolveProtectedActiveSemesterId(
                available = allInDb,
                savedActiveId = savedActiveId,
                previousCurrentId = previousCurrentId,
                easRecommendedId = easSelectedId,
                semesterIdsWithData = existingDataIds,
                today = LocalDate.now(),
            )
            db.semesterDao().clearCurrent()
            resolvedActiveId?.let { db.semesterDao().markCurrent(it) }
        }

        uiPrefsStore?.setEasRecommendedSemesterId(easSelectedId)
        if ((needsCalendarRepair || savedActiveId == null) && resolvedActiveId != null) {
            uiPrefsStore?.setActiveSemesterId(resolvedActiveId, markCalendarRepaired = true)
        } else if (needsCalendarRepair) {
            uiPrefsStore?.markCalendarRepairDone()
        }
    }

    /** 显式切换全局「当前启用学期」（日视图 / 周视图 / 小组件 / 提醒统一生效并持久化）。 */
    suspend fun setActiveSemester(semesterId: Int) {
        db.withTransaction {
            db.semesterDao().clearCurrent()
            db.semesterDao().markCurrent(semesterId)
        }
        uiPrefsStore?.setActiveSemesterId(semesterId, markCalendarRepaired = true)
    }

    /**
     * 同步指定学期的教务考试安排并安全合并入本地仓库（含防清空保护）。
     *
     * @return 本次从教务成功解析出的考试条数（0 不代表清空本地，仅说明接口暂无/未开放）
     */
    suspend fun refreshExams(semesterId: Int): Int {
        if (!auth.isLoggedIn()) throw AppError.ReLoginRequired()
        val store = examScheduleStore ?: return 0
        val entity = db.semesterDao().all().firstOrNull { it.id == semesterId } ?: return 0
        val parts = entity.code.split("-")
        if (parts.size != 2) return 0

        val dtos = eas.fetchExamSchedule(parts[0], parts[1])
        val now = System.currentTimeMillis()
        val parsed = dtos.mapNotNull { dto ->
            val name = dto.kcmc.trim().ifBlank { dto.ksmc.trim() }
            if (name.isEmpty()) return@mapNotNull null
            val dt = parseZhengFangExamTime(dto.kssj) ?: return@mapNotNull null
            val loc = listOf(dto.xqmc.trim(), dto.cdmc.trim())
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" ")
            ExamItem(
                id = ExamItem.easId(semesterId, name, dt.examDate, dt.startTime),
                semesterId = semesterId,
                courseName = name,
                examDate = dt.examDate,
                startTime = dt.startTime,
                endTime = dt.endTime,
                location = loc,
                seatNo = dto.zwh.trim(),
                source = ExamItem.SOURCE_EAS,
                remindEnabled = true,
                remindLeadMinutes = ExamItem.DEFAULT_EXAM_LEAD_MINUTES,
                updatedAt = now,
            )
        }
        store.mergeEasExams(semesterId, parsed)
        return parsed.size
    }

    /** 各学期本地已缓存课程门数（供学期管理面板轻量展示） */
    suspend fun semesterCourseCounts(): Map<Int, Int> {
        val ids = semesterIdsWithData()
        if (ids.isEmpty()) return emptyMap()
        return ids.associateWith { id ->
            db.courseDao().bySemester(id).size.takeIf { it > 0 }
                ?: db.courseSessionDao().bySemester(id).map { it.courseKey }.distinct().size
        }
    }

    /**
     * 拉整学期课表并落库。
     * 只清理 `source = "eas"` 的记录 —— **自定义日程不能被误删**（P3 起会有）。
     */
    suspend fun refreshCourseTable(semesterId: Int) {
        if (!auth.isLoggedIn()) throw AppError.ReLoginRequired()

        // 直接读 SemesterEntity（它有 code 字段：学年-学期编码，如 "2026-3"）
        val entity = db.semesterDao().all().firstOrNull { it.id == semesterId }
            ?: throw AppError.Parse("学期不存在")
        val parts = entity.code.split("-")
        if (parts.size != 2) throw AppError.Parse("学期编码格式错误")
        val year = parts[0]
        val term = parts[1]

        val response = eas.fetchTimetable(year, term)
        val now = System.currentTimeMillis()

        val parsed = extractEasSessions(semesterId, response, now)
        val sessionEntities = parsed.sessions

        if (com.huelpocket.app.BuildConfig.DEBUG) {
            val skippedTotal = parsed.skippedReasons.values.sum()
            Log.d(
                TAG,
                "课表解析摘要：kbTotal=${parsed.kbTotal} sjkTotal=${parsed.sjkTotal} " +
                    "parsedSessions=${sessionEntities.size} " +
                    "kbSundayItems=${parsed.kbSundayItems} sjkSundayItems=${parsed.sjkSundayItems} " +
                    "sundaySessions=${parsed.sundaySessions} skippedTotal=$skippedTotal " +
                    "skippedReasons=${parsed.skippedReasons}",
            )
        }

        db.withTransaction {
            db.courseSessionDao().deleteEasBySemester(semesterId)
            db.courseDao().deleteBySemester(semesterId)
            db.courseDao().upsertAll(parsed.courses)
            db.courseSessionDao().upsertAll(sessionEntities)
            // 本科也记同步状态：界面要显示"获取于 HH:MM"，缓存优先也要按 TTL 判断
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(
                    source = SOURCE_EAS,
                    semesterId = semesterId,
                    fetchedAt = now,
                    lastError = null,
                    lastErrorAt = null,
                    contentHash = sessionEntities.map { e ->
                        "${e.weekIndex}|${e.weekday}|${e.startUnit}|${e.endUnit}|${e.courseName}|" +
                            "${e.roomText.orEmpty()}|${e.teacherName.orEmpty()}"
                    }.sorted().joinToString("\n").hashCode().toString(),
                    cacheVersion = CACHE_VERSION,
                ),
            )
        }
        logGridCollisions(sessionEntities)
    }

    /** 节次作息表；唯一来源是 [com.huelpocket.app.data.prefs.PeriodSettingsStore]，这里只做读取委托。 */
    suspend fun periods(): List<Period> = periodSettings.periods()

    // ── 读取 ─────────────────────────────────────────────────────────────

    fun observeSemesters(): Flow<List<Semester>> =
        db.semesterDao().observeAll().map { list ->
            val domains = list.map { it.toDomain() }
            // 与 semesters() 同口径：过滤掉未来多年 / 无数据的第3学期，并严格排序
            SemesterCatalog.filterAndSort(
                semesters = domains,
                semesterIdsWithData = semesterIdsWithData(),
            )
        }

    fun observePeriods(): Flow<List<Period>> = periodSettings.periodsFlow

    /** 番茄钟标签候选：课名 */
    fun observeCourseNames(): Flow<List<String>> = db.courseDao().observeAllNames()

    /**
     * 学期列表（已过滤 + 严格排序：学年倒序 → 学期倒序）。
     *
     * @param includeSemesterId 无论如何都要保留的学期（用户当前选中 / 正在查看的）
     */
    suspend fun semesters(includeSemesterId: Int? = null): List<Semester> {
        val all = db.semesterDao().all().map { it.toDomain() }
        return SemesterCatalog.filterAndSort(
            semesters = all,
            semesterIdsWithData = semesterIdsWithData(),
            alwaysKeepIds = setOfNotNull(includeSemesterId),
        )
    }

    /** 本地已有课表数据（上课记录或课程）的学期 ID 集合 */
    private suspend fun semesterIdsWithData(): Set<Int> =
        db.courseSessionDao().semesterIdsWithSessions().toSet() +
            db.courseDao().semesterIdsWithCourses().toSet()

    suspend fun semester(id: Int): Semester? =
        db.semesterDao().all().firstOrNull { it.id == id }?.toDomain()

    suspend fun currentSemester(): Semester? {
        val all = db.semesterDao().all().map { it.toDomain() }
        val needsCalendarRepair = uiPrefsStore != null &&
            uiPrefsStore.calendarRepairVersion() < UiPrefsStore.CURRENT_CALENDAR_REPAIR_VERSION
        if (needsCalendarRepair) {
            if (all.isNotEmpty()) {
                val targetKey = com.huelpocket.app.core.HuelSemester.activeTermKeyAt(LocalDate.now())
                val matched = all.firstOrNull { sem ->
                    SemesterCatalog.parseTermKey(sem.code, sem.schoolYear, sem.nameZh) == targetKey
                }
                if (matched != null) {
                    db.withTransaction {
                        db.semesterDao().clearCurrent()
                        db.semesterDao().markCurrent(matched.id)
                    }
                    uiPrefsStore?.setActiveSemesterId(matched.id, markCalendarRepaired = true)
                    return matched
                }
            }
            uiPrefsStore?.markCalendarRepairDone()
        }
        val savedActiveId = uiPrefsStore?.activeSemesterId()
        if (savedActiveId != null) {
            all.firstOrNull { it.id == savedActiveId }?.let { return it }
        }
        if (all.isNotEmpty()) {
            val targetKey = com.huelpocket.app.core.HuelSemester.activeTermKeyAt(LocalDate.now())
            all.firstOrNull { sem ->
                SemesterCatalog.parseTermKey(sem.code, sem.schoolYear, sem.nameZh) == targetKey
            }?.let { return it }
        }
        return db.semesterDao().current()?.toDomain() ?: semesters().firstOrNull()
    }

    suspend fun courses(semesterId: Int): List<Course> = loadCourses(semesterId)

    private suspend fun loadCourses(semesterId: Int): List<Course> =
        buildCourses(
            db.courseDao().bySemester(semesterId),
            db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId),
        ).withNameOverrides(semesterId)

    private fun buildCourses(
        courses: List<CourseEntity>,
        sessions: List<Session>,
    ): List<Course> {
        val byCode = sessions.groupBy { it.courseCode }
        return courses.map { c ->
            Course(
                key = c.key,
                semesterId = c.semesterId,
                code = c.code,
                nameZh = c.nameZh,
                credits = c.credits,
                openDepartment = c.openDepartment,
                teachers = c.teachersCsv.split(",").filter { it.isNotBlank() },
                sessions = byCode[c.code].orEmpty(),
            )
        }
    }

    // ── 本地计算 ─────────────────────────────────────────────────────────

    /**
     * 由学期起始日推算某一天属于第几教学周；落在学期外（假期）返回 null。
     *
     * 算法在 [WeekAlignment.indexOf]（纯函数、有单测）：对齐到周首再算，
     * 这样即使 startDate 是周中某天也不会错一周。
     */
    fun resolveCurrentWeek(semester: Semester, today: LocalDate = LocalDate.now()): Int? =
        WeekAlignment.indexOf(
            startDate = semester.startDate,
            weekStartOnSunday = semester.weekStartOnSunday,
            weekIndices = semester.weekIndices,
            date = today,
        )

    /**
     * 某一天的课。
     *
     * **优先按真实日期匹配**（教务每条记录都带 date），这样学校调休/调课自动正确；
     * 只有少数记录没有日期时才回退到「星期 + 教学周」。
     */
    suspend fun sessionsOn(
        semesterId: Int,
        date: LocalDate,
        currentWeek: Int? = null,
    ): List<Session> {
        val all = db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }
            .withOverrides(semesterId)
        val iso = date.toString()
        val byDate = all.filter { it.date == iso }
        val wd = date.dayOfWeek.value // ISO: 周一=1 … 周日=7，与教务的 weekday 一致
        val withoutDate = if (currentWeek == null) {
            emptyList()
        } else {
            all.filter { it.date == null && it.weekday == wd && it.weekIndex == currentWeek }
        }
        return (byDate + withoutDate).distinctBy { it.id }.sortedBy { it.startUnit }
    }

    /** 某一教学周的全部课（用于周课表网格） */
    suspend fun sessionsOfWeek(semesterId: Int, weekIndex: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId)
            .map { it.toDomain() }
            // 与 sessionsOfSemester / sessionsOn 同口径：用户改过的课名/教室要一起生效
            .withOverrides(semesterId)
            .filter { it.weekIndex == weekIndex }

    /**
     * 整学期全部课。
     * 界面一次性拿全，翻周时在内存里过滤 —— 这样滑周不会闪空白，也不发请求。
     */
    suspend fun sessionsOfSemester(semesterId: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId)

    suspend fun hasCourseData(semesterId: Int): Boolean =
        db.courseSessionDao().countBySemester(semesterId) > 0

    /**
     * 诊断：**同一个 (周, 星期, 起始节次) 上有多门课**的格子有多少个（`ScheduleGrid` 标签）。
     *
     * 为什么要记：课表页一个格子只会画**第一门**匹配的课（`ScheduleScreen` 里是 `firstOrNull`），
     * 而且被跨节大块覆盖的格子会被整段跳过 —— 学校新加的**补课**如果正好落在已有课的格子，
     * 在网格里就是看不见的。只记格子坐标与条数，**不含课程名/教室**。
     */
    private fun logGridCollisions(rows: List<CourseSessionEntity>) {
        runCatching {
            val dated = rows.filter { it.weekIndex > 0 && it.weekday in 1..7 }
            val collisions = dated
                .groupBy { Triple(it.weekIndex, it.weekday, it.startUnit) }
                .filter { (_, list) -> list.map { it.courseKey }.distinct().size > 1 }
            val dates = rows.mapNotNull { it.date }.distinct().sorted()
            // 星期分布：**周末有没有课**是判断"这个接口给不给补课"的关键 ——
            // 学校自己的课表能显示周六/周日的补课，如果这里一周七天里只有周一到周五，
            // 基本可以断定这个接口只返回常规周课表，补课来自别处。
            val weekdayCounts = (1..7).joinToString(" ") { d ->
                val n = dated.count { it.weekday == d }
                "周${"一二三四五六日"[d - 1]}$n"
            }
            Log.i(
                TAG_GRID,
                "课表入库：${rows.size} 条，日期 ${dates.size} 天（${dates.joinToString(",")}）；" +
                    "星期分布($weekdayCounts)；" +
                    "同格多门课（网格只会画第一门）的格子 ${collisions.size} 个：" +
                    collisions.entries.take(12).joinToString(" ") { (k, v) ->
                        "第${k.first}周${k.second}/${k.third}节×${v.map { it.courseKey }.distinct().size}"
                    },
            )
        }
    }

    // ── 自定义日程 ──────────────────────────────────────────────────────

    /**
     * 一个自定义日程 = 若干周的同一条记录（每周一行），和教务课程一个存法。
     * 这样网格、今天、翻周全都不用改；教务刷新时也只删 source = 'eas' 的行。
     */
    suspend fun customPlans(semesterId: Int): List<Plan> =
        db.courseSessionDao().bySemesterAndSource(semesterId, SOURCE_CUSTOM)
            .groupBy { it.courseKey }
            .map { (courseKey, rows) ->
                val head = rows.minByOrNull { it.weekIndex } ?: rows.first()
                Plan(
                    // 表格里没有单列 courseCode，日程标识就存在 courseKey 里
                    code = courseKey.removePrefix("$semesterId:"),
                    semesterId = semesterId,
                    name = head.courseName,
                    weekday = head.weekday,
                    startUnit = head.startUnit,
                    endUnit = head.endUnit,
                    weeks = rows.map { it.weekIndex }.distinct().sorted(),
                    roomText = head.roomText,
                    colorKey = head.color,
                    teacherName = head.teacherName,
                )
            }
            .sortedWith(compareBy({ it.weekday }, { it.startUnit }))

    /** 新建或改写一个日程；返回它的 code（新建时是刚生成的） */
    suspend fun savePlan(spec: PlanSpec): String {
        val wanted = com.huelpocket.app.domain.PlanKind.codePrefix(spec.kind)
        // 类型记在 code 前缀上：编辑时如果换了类型（日程↔课程），前缀也要跟着换，
        // 否则读回来的 kind 还是旧的（2026-10-25 真机验证时踩到）
        val oldCode = spec.code?.takeIf { it.isNotBlank() }
        val code = oldCode
            ?.let { if (it.startsWith(wanted)) it else wanted + it.drop(1) }
            ?: newPlanCode(spec.kind)

        val periods = periods().associateBy { it.indexNo }
        val startTime = periods[spec.startUnit]?.startText
        val endTime = periods[spec.endUnit]?.endText
        val now = System.currentTimeMillis()
        val rows = spec.weeks.distinct().sorted().map { week ->
            CourseSessionEntity(
                id = sessionIdOf(spec.semesterId, code, week, spec.weekday, spec.startUnit),
                courseKey = courseKeyOf(spec.semesterId, code),
                semesterId = spec.semesterId,
                source = SOURCE_CUSTOM,
                courseName = spec.name.trim(),
                weekIndex = week,
                weekday = spec.weekday,
                startUnit = spec.startUnit,
                endUnit = spec.endUnit,
                // 自定义日程不绑定真实日期：它按"教学周 + 星期"重复，
                // 学校调休时不会跟着跑（那本来也不是这门"课"的事）。
                date = null,
                startTime = startTime,
                endTime = endTime,
                teacherName = spec.teacherName?.trim()?.takeIf { it.isNotEmpty() },
                roomText = spec.roomText?.trim()?.takeIf { it.isNotEmpty() },
                campusText = null,
                color = spec.colorKey,
                updatedAt = now,
            )
        }
        val dao = db.courseSessionDao()
        // 单事务内删旧写新：切换「课程 ↔ 日程」前缀变更时先删原 oldCode，再清目标 code，避免重复残留或中途失败丢数据
        db.withTransaction {
            if (oldCode != null) {
                dao.deleteByCourseKey(courseKeyOf(spec.semesterId, oldCode))
            }
            if (code != oldCode) {
                dao.deleteByCourseKey(courseKeyOf(spec.semesterId, code))
            }
            if (rows.isNotEmpty()) dao.upsertAll(rows)
        }
        return code
    }

    suspend fun deletePlan(semesterId: Int, code: String) =
        db.courseSessionDao().deleteByCourseKey(courseKeyOf(semesterId, code))

    /**
     * 这个日程和哪些教务课程撞了（同一天、周次有交集、节次有重叠）。
     * 只提醒不阻止 —— 有些"撞课"其实是自己想要的重叠安排。
     */
    suspend fun planConflicts(semesterId: Int, spec: PlanSpec): List<Session> {
        val weeks = spec.weeks.toSet()
        if (weeks.isEmpty()) return emptyList()
        return db.courseSessionDao().bySemester(semesterId)
            .filter { it.source == SOURCE_EAS }
            .map { it.toDomain() }
            .withOverrides(semesterId)
            .filter {
                it.weekday == spec.weekday &&
                    it.weekIndex in weeks &&
                    it.startUnit <= spec.endUnit &&
                    spec.startUnit <= it.endUnit
            }
            .distinctBy { it.courseName to it.startUnit }
            .sortedBy { it.startUnit }
    }

    /** 已保存的学号 —— 用来推断入学年（学号前 4 位） */
    suspend fun settingsAccount(): String? = db.settingsDao().get()?.account

    /**
     * 最近一次成功抓取的时间（毫秒）；null = 从没成功过，或缓存结构版本已过时。
     *
     * 版本过时返回 null 的效果是"当作没有缓存、重新拉"，比拿旧结构渲染出错更稳。
     */
    suspend fun lastFetchedAt(source: String, semesterId: Int): Long? {
        val row = db.timetableSyncDao().get(source, semesterId) ?: return null
        if (row.cacheVersion != CACHE_VERSION) return null
        return row.fetchedAt.takeIf { it > 0L }
    }

    /** 记一次失败原因（供「失败但保留缓存」的提示用；不要吞掉调用方的异常） */
    suspend fun markSyncError(source: String, semesterId: Int, error: String) {
        val now = System.currentTimeMillis()
        val existing = db.timetableSyncDao().get(source, semesterId)
        if (existing == null) {
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(source, semesterId, 0L, error.take(200), now),
            )
        } else {
            db.timetableSyncDao().markError(source, semesterId, error.take(200), now)
        }
    }

    /** 某个来源已经缓存了多少节课（判断"有没有缓存可显示"用） */
    suspend fun cachedSessionCount(source: String, semesterId: Int): Int =
        db.courseSessionDao().bySemesterAndSource(semesterId, source).size

    fun observeTimetableSync(source: String, semesterId: Int): Flow<TimetableSyncEntity?> =
        db.timetableSyncDao().observe(source, semesterId)

    private suspend fun overridesOrNull(semesterId: Int): List<DisplayOverrideEntity>? = try {
        db.displayOverrideDao().bySemester(semesterId)
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    private suspend fun scheduleOverridesOrNull(semesterId: Int): List<ScheduleOverride>? = try {
        scheduleOverrideStore?.bySemester(semesterId)
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    /**
     * 读取课表时统一叠加两层覆盖：**显示覆盖（改名/改教室）→ 本地调课覆盖（调课/停课/改周）**。
     *
     * 顺序不能反：显示覆盖按教务原槽位 (weekday, startUnit) 命中，必须先应用；
     * 调课覆盖会把课搬到新星期/节次并清掉 date，放在最后才不会被前一层重新按旧槽位命中。
     */
    private suspend fun List<Session>.withOverrides(semesterId: Int): List<Session> {
        val display = overridesOrNull(semesterId).orEmpty()
        val withDisplay = if (display.isEmpty()) this else applyDisplayOverrides(this, display)
        val schedule = scheduleOverridesOrNull(semesterId).orEmpty()
        if (schedule.isEmpty()) return withDisplay
        return applyScheduleOverrides(withDisplay, schedule)
    }

    // ── 本地调课覆盖层（零 Room 变更，教务刷新永不覆盖）────────────────────

    /** 某学期全部手动调课 / 停课记录 */
    suspend fun scheduleOverrides(semesterId: Int): List<ScheduleOverride> =
        scheduleOverrideStore?.bySemester(semesterId).orEmpty()

    /** 全部手动调课记录（实时流；界面徽标用） */
    fun observeScheduleOverrides(): Flow<List<ScheduleOverride>> =
        scheduleOverrideStore?.flow ?: kotlinx.coroutines.flow.flowOf(emptyList())

    /** 保存一条调课 / 停课覆盖（同 id 覆盖旧值） */
    suspend fun saveScheduleOverride(override: ScheduleOverride) {
        scheduleOverrideStore?.upsert(override)
    }

    suspend fun removeScheduleOverride(id: String) {
        scheduleOverrideStore?.deleteById(id)
    }

    /** 恢复某课程某时段教务原样（清掉该槽位的单次 + 长期覆盖） */
    suspend fun clearSlotOverrides(
        semesterId: Int,
        courseCode: String,
        origWeekday: Int,
        origStartUnit: Int,
    ) {
        scheduleOverrideStore?.clearSlot(semesterId, courseCode, origWeekday, origStartUnit)
    }

    /** 一键恢复整学期教务原样 */
    suspend fun clearSemesterOverrides(semesterId: Int) {
        scheduleOverrideStore?.clearSemester(semesterId)
    }

    /** 课程名覆盖作用于 [Course.nameZh]（详情页/总览的标题） */
    private suspend fun List<Course>.withNameOverrides(semesterId: Int): List<Course> {
        val ovs = overridesOrNull(semesterId)?.filter { it.kind == KIND_NAME } ?: return this
        if (ovs.isEmpty()) return this
        val by = ovs.associate { it.courseCode to it.value }
        return map { c -> by[c.code]?.let { c.copy(nameZh = it) } ?: c }
    }

    // ── 空教室快照（只缓存当天；跨天即失效）────────────────────────────

    /** 写某一天、某校区的教室占用快照（覆盖写，并顺手清掉更早的） */
    suspend fun saveRoomSnapshot(
        date: String,
        campusId: Long,
        rows: List<RoomCacheRow>,
        fetchedAt: Long = System.currentTimeMillis(),
    ) {
        db.withTransaction {
            db.roomOccupancyDao().deleteByDateAndCampus(date, campusId)
            db.roomOccupancyDao().upsertAll(
                rows.map { r ->
                    RoomOccupancyEntity(
                        date = date,
                        roomId = r.roomId,
                        campusId = campusId,
                        code = r.code,
                        buildingId = r.buildingId,
                        buildingName = r.buildingName,
                        campusName = r.campusName,
                        occupations = r.occupations.joinToString(",") {
                            "${it.startTime}-${it.endTime}"
                        },
                        fetchedAt = fetchedAt,
                    )
                },
            )
            // 保留窗口：今天 ~ 今天+6（用户拍定的"七天"= 今天往后看六天）。
            // ⚠️ 必须按**今天**算，不能按"这次抓取的日期"算 —— 否则切到未来某天抓一次，
            // 会把今天的快照顺手删掉（旧实现正是这样）。
            run {
                val today = java.time.LocalDate.now()
                db.roomOccupancyDao().pruneOutside(
                    minDate = today.toString(),
                    maxDate = today.plusDays(ROOM_KEEP_DAYS - 1L).toString(),
                )
            }
        }
    }

    /** 读某一天、某校区的快照；没有返回 null（调用方据此决定"没数据可用"） */
    suspend fun cachedRoomSnapshot(date: String, campusId: Long): CachedRoomSnapshot? {
        val rows = db.roomOccupancyDao().byDateAndCampus(date, campusId)
        if (rows.isEmpty()) return null
        val at = db.roomOccupancyDao().fetchedAt(date, campusId) ?: return null
        return CachedRoomSnapshot(
            fetchedAt = at,
            rows = rows.map { e ->
                RoomCacheRow(
                    roomId = e.roomId,
                    code = e.code,
                    buildingId = e.buildingId,
                    buildingName = e.buildingName,
                    campusName = e.campusName,
                    occupations = e.occupations.split(',')
                        .mapNotNull { part ->
                            val a = part.substringBefore('-').toIntOrNull()
                            val b = part.substringAfter('-', "").toIntOrNull()
                            if (a != null && b != null) RoomOccupation(a, b) else null
                        },
                )
            },
        )
    }

    companion object {
        const val SOURCE_EAS = "eas"
        const val SOURCE_CUSTOM = "custom"

        /** 显示覆盖的类型：课程名（整门课）/ 教室（单时段） */
        const val KIND_NAME = "name"
        const val KIND_ROOM = "room"

        /**
         * 把显示覆盖应用到 Session 列表（纯函数，单测见 DisplayOverrideTest）。
         *
         * 名称覆盖键 = (semesterId, courseCode)，替换 courseName（网格/今天/组件全生效）；
         * 教室覆盖键 = (semesterId, courseCode, weekday, startUnit) + 周次——
         * `weeks == null` 作用该时段全部周；否则只作用 [DisplayOverrideEntity.weeks]
         * 列的教学周（单双周换教室的课拆成两条互不干扰），**精确周优先于全部周**。
         */
        // ── 本地调课覆盖层：纯函数（单测见 ScheduleOverrideTest）────────────────

        /** 槽位定位键：学期 + 课程代码 + **教务原**星期 + **教务原**起始节次 */
        private data class SlotKey(
            val semesterId: Int,
            val courseCode: String,
            val origWeekday: Int,
            val origStartUnit: Int,
        )

        /**
         * 把本地调课覆盖应用到 Session 列表（纯函数）。
         *
         * 规则：
         * - `source == custom` 的自定义课程 / 日程**完全不动**（那是用户自己加的，没有教务原样）；
         * - 按 (semesterId, courseCode, origWeekday, origStartUnit) 分组，优先级
         *   **SINGLE_WEEK > LONG_TERM > 教务原样**；
         * - 长期停课：整槽位隐藏，但某一周若存在「单次不停课」覆盖，该周仍按单次覆盖显示
         *   （解决「停课后卡片消失、再也点不回来」）；
         * - 长期改周次（newWeeks != null）：以该槽位首条教务记录为模板按新周次展开，
         *   再叠加每条单次覆盖（停课则移除该周、调课则覆写该周）；
         * - 其余：逐条教务记录叠加（单次叠在长期之上）；
         * - 星期 / 周次一旦变动就把 `date` 清空 —— 否则 `TodayTimetable.sessionsOn` 会按旧日期
         *   把课匹配到原来的那天；
         * - 所有被覆盖过的 Session 保留 `orig*` 原始槽位信息并写入 `overrideId`，
         *   同时生成新的唯一 id，避免上层 `distinctBy { it.id }` 把不同周误去重。
         */
        fun applyScheduleOverrides(
            sessions: List<Session>,
            overrides: List<ScheduleOverride>,
        ): List<Session> {
            if (sessions.isEmpty() || overrides.isEmpty()) return sessions

            val grouped = HashMap<SlotKey, MutableList<Session>>()
            val order = ArrayList<SlotKey>()
            for (s in sessions) {
                if (s.source == SOURCE_CUSTOM) continue
                val key = SlotKey(s.semesterId, s.courseCode, s.origWeekday, s.origStartUnit)
                val list = grouped.getOrPut(key) { order += key; ArrayList() }
                list += s
            }
            if (grouped.isEmpty()) return sessions

            val overrideBySlot = overrides.groupBy {
                SlotKey(it.semesterId, it.courseCode, it.origWeekday, it.origStartUnit)
            }

            val resolved = HashMap<SlotKey, List<Session>>()
            for (key in order) {
                val ovs = overrideBySlot[key].orEmpty()
                val group = grouped[key].orEmpty()
                resolved[key] = if (ovs.isEmpty()) group else resolveSlot(group, ovs)
            }

            val out = ArrayList<Session>(sessions.size)
            val emitted = HashSet<SlotKey>()
            for (s in sessions) {
                if (s.source == SOURCE_CUSTOM) {
                    out += s
                    continue
                }
                val key = SlotKey(s.semesterId, s.courseCode, s.origWeekday, s.origStartUnit)
                if (!emitted.add(key)) continue
                out += resolved[key].orEmpty()
            }
            return out
        }

        /** 单个槽位的解析：长期停课 / 长期改周次 / 普通叠加 */
        private fun resolveSlot(
            sessions: List<Session>,
            overrides: List<ScheduleOverride>,
        ): List<Session> {
            val long = overrides
                .filter { it.scope == ScheduleOverrideScope.LONG_TERM }
                .maxByOrNull { it.updatedAt }
            val singles = overrides
                .filter { it.scope == ScheduleOverrideScope.SINGLE_WEEK && it.targetWeek != null }
                .groupBy { it.targetWeek!! }
                .mapValues { (_, list) -> list.maxByOrNull { it.updatedAt }!! }
            val template = sessions.minWithOrNull(
                compareBy({ it.weekIndex }, { it.weekday }, { it.startUnit }),
            ) ?: return sessions

            // 1) 长期停课：整槽位隐藏；只有明确「单次不停课」的周仍按单次覆盖显示
            if (long != null && long.canceled) {
                val out = ArrayList<Session>()
                val covered = HashSet<Int>()
                for (s in sessions.sortedBy { it.weekIndex }) {
                    covered += s.weekIndex
                    val single = singles[s.weekIndex] ?: continue
                    if (single.canceled) continue
                    out += applyOverride(s, single)
                }
                // 单次指向教务本来没有的周（临时补课）：同样按模板显示（清空旧日期）
                for ((week, single) in singles) {
                    if (week in covered || single.canceled) continue
                    out += applyOverride(template.copy(weekIndex = week, date = null), single)
                }
                return out.sortedBy { it.weekIndex }
            }

            // 2) 长期改周次：按 newWeeks 重排，再叠加单次覆盖
            if (long != null && long.newWeeks != null) {
                val weeks = long.newWeeks.filter { it > 0 }.distinct().sorted()
                val weekSet = weeks.toHashSet()
                val out = ArrayList<Session>()
                for (week in weeks) {
                    val single = singles[week]
                    if (single?.canceled == true) continue
                    var s = applyOverride(template.copy(weekIndex = week, date = null), long)
                    if (single != null) s = applyOverride(s, single)
                    out += s
                }
                for ((week, single) in singles) {
                    if (week in weekSet || single.canceled) continue
                    val base = applyOverride(template.copy(weekIndex = week, date = null), long)
                    out += applyOverride(base, single)
                }
                return out.sortedBy { it.weekIndex }
            }

            // 3) 普通情形：逐条教务记录叠加（单次 > 长期 > 原样）；若单次覆盖指向原本无课的周，同样补出
            val out = ArrayList<Session>()
            val covered = HashSet<Int>()
            for (s in sessions) {
                covered += s.weekIndex
                val single = singles[s.weekIndex]
                if (single?.canceled == true) continue
                var cur = if (long != null) applyOverride(s, long) else s
                if (single != null) cur = applyOverride(cur, single)
                out += cur
            }
            for ((week, single) in singles) {
                if (week in covered || single.canceled) continue
                var cur = template.copy(weekIndex = week, date = null)
                if (long != null) cur = applyOverride(cur, long)
                out += applyOverride(cur, single)
            }
            return out.sortedWith(compareBy({ it.weekIndex }, { it.weekday }, { it.startUnit }))
        }

        /** 应用单条覆盖（长期 / 单次通用；未指定的字段沿用上游，变动时段同步清旧日期与旧钟点） */
        private fun applyOverride(s: Session, ov: ScheduleOverride): Session {
            val weekday = ov.newWeekday ?: s.weekday
            val start = ov.newStartUnit ?: s.startUnit
            val end = ov.newEndUnit ?: s.endUnit
            val unitsChanged = start != s.startUnit || end != s.endUnit
            val moved = weekday != s.weekday || unitsChanged
            return s.copy(
                id = adjustedSessionId(s, ov),
                courseName = ov.newCourseName?.takeIf { it.isNotBlank() } ?: s.courseName,
                weekday = weekday,
                startUnit = start,
                endUnit = end,
                roomText = when (ov.newRoomText) {
                    null -> s.roomText
                    else -> ov.newRoomText.trim().ifEmpty { null }
                },
                // 星期 / 节次一变，旧日期就属于旧的那天了，必须清掉；
                // 节次一变，旧钟点也不再对应新节次，清掉后由作息表重新推导。
                date = if (moved) null else s.date,
                startTime = if (unitsChanged) null else s.startTime,
                endTime = if (unitsChanged) null else s.endTime,
                overrideId = ov.id,
                origWeekday = s.origWeekday,
                origStartUnit = s.origStartUnit,
                origEndUnit = s.origEndUnit,
                origCourseName = s.origCourseName,
                origRoomText = s.origRoomText,
            )
        }

        /** 覆盖后的唯一 id：同一槽位不同周 / 不同覆盖不会互相去重 */
        private fun adjustedSessionId(s: Session, ov: ScheduleOverride): String =
            "${s.id}@${ov.id}@w${s.weekIndex}-${s.weekday}-${s.startUnit}"

        fun applyDisplayOverrides(
            sessions: List<Session>,
            overrides: List<DisplayOverrideEntity>,
        ): List<Session> {
            if (overrides.isEmpty()) return sessions
            val nameBy = overrides.filter { it.kind == KIND_NAME }
                .associate { (it.semesterId to it.courseCode) to it.value }
            val roomBy = overrides.filter { it.kind == KIND_ROOM && it.weekday != null && it.startUnit != null }
                .groupBy { Triple(it.semesterId, it.courseCode, it.weekday!! to it.startUnit!!) }
            return sessions.map { s ->
                var out = s
                nameBy[s.semesterId to s.courseCode]?.let { out = out.copy(courseName = it) }
                roomBy[Triple(s.semesterId, s.courseCode, s.weekday to s.startUnit)]
                    ?.let { slotOverrides ->
                        val exact = slotOverrides.firstOrNull { parseWeeks(it.weeks)?.contains(s.weekIndex) == true }
                        val anyWeek = slotOverrides.firstOrNull { it.weeks == null }
                        (exact ?: anyWeek)?.let { out = out.copy(roomText = it.value) }
                    }
                out
            }
        }

        /** "1,3,5" → {1,3,5}；null/空/全非法 → null（= 全部周） */
        internal fun parseWeeks(csv: String?): Set<Int>? =
            csv?.takeIf { it.isNotBlank() }
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                ?.takeIf { it.isNotEmpty() }?.toSet()

        // ── 教务响应 → 实体（纯函数，不依赖 Android Context，单测见 EasTimetableExtractTest）──

        /** 课次解析失败时的兜底周次（与 [HuelTimetable.FALLBACK_WEEKS] 同口径） */
        private fun weeksOf(oldzc: String, zcd: String): List<Int> = try {
            HuelTimetable.parseWeeks(oldzc, zcd)
        } catch (e: Exception) {
            HuelTimetable.FALLBACK_WEEKS
        }

        /**
         * 把一次教务课表响应解析成待落库的实体（**纯函数**，不碰 Room / Android）。
         *
         * 关键口径（每一条都对应一次真机上的「课表不显示」）：
         * - `kbList`：绝不按 `1..6` 过滤、绝不截断晚课节次，周次/星期/节次全部交给
         *   [HuelTimetable] 解析；
         * - 课程代码回退链 `kch → jxb_id → kcmc`：空 `kch` 时若继续用空串做主键，
         *   多门课会撞同一个 `courseKey` 互相覆盖（列表里只剩一门）；
         * - `sjkList`（实践/实验/周末集中排课）：**有星期**的（如周日实验课）展开入库并
         *   标 `experiment = true`；**没星期**的纯实践说明计入 `sjk_no_weekday` 跳过
         *   （硬兜底成周一就会凭空多出一节周一课）。
         */
        internal fun extractEasSessions(
            semesterId: Int,
            response: ZhengFangEasClient.TimetableResponse,
            now: Long,
        ): EasParseResult {
            val skipped = LinkedHashMap<String, Int>()
            fun skip(key: String) {
                skipped[key] = (skipped[key] ?: 0) + 1
            }

            val sessions = ArrayList<CourseSessionEntity>()
            val courseByCode = LinkedHashMap<String, CourseEntity>()

            /** 课程代码：`kch` 为空时逐级回退，避免多门课主键撞车 */
            fun codeOf(kch: String, jxbId: String, kcmc: String): String =
                kch.ifBlank { jxbId.ifBlank { kcmc.trim() } }

            fun rememberCourse(code: String, name: String) {
                if (code.isBlank()) return
                courseByCode.getOrPut(code) {
                    CourseEntity(
                        key = courseKeyOf(semesterId, code),
                        semesterId = semesterId,
                        code = code,
                        nameZh = name,
                        credits = 0.0,  // HUEL 接口不提供学分
                        openDepartment = null,
                        teachersCsv = "",
                        updatedAt = now,
                    )
                }
            }

            fun addSessions(
                code: String,
                name: String,
                weekday: Int,
                weeks: List<Int>,
                startUnit: Int,
                endUnit: Int,
                roomText: String,
                campusText: String,
                experiment: Boolean,
            ) {
                weeks.forEach { week ->
                    sessions += CourseSessionEntity(
                        id = sessionIdOf(semesterId, code, week, weekday, startUnit, null),
                        courseKey = courseKeyOf(semesterId, code),
                        semesterId = semesterId,
                        source = SOURCE_EAS,
                        courseName = name,
                        weekIndex = week,
                        weekday = weekday,
                        startUnit = startUnit,
                        endUnit = endUnit,
                        date = null,
                        startTime = null,  // HUEL 接口不提供具体时间
                        endTime = null,
                        teacherName = null,
                        roomText = roomText.ifEmpty { null },
                        campusText = campusText.ifEmpty { null },
                        color = null,
                        experiment = experiment,
                        updatedAt = now,
                    )
                }
            }

            var kbSundayItems = 0
            response.kbList.forEach { course ->
                val name = course.kcmc.trim()
                if (name.isEmpty()) {
                    skip("kb_blank_name")
                    return@forEach
                }
                val code = codeOf(course.kch, course.jxb_id, course.kcmc)
                // xqj → xqjmcMap[xqj] → xqjmc；"0" / "星期日" 都归到 7
                val weekday = HuelTimetable.parseWeekday(
                    course.xqj,
                    course.xqjmc,
                    response.xqjmcMap[course.xqj],
                )
                if (weekday == 7) kbSundayItems++
                val weeks = weeksOf(course.oldzc, course.zcd)
                val (startUnit, endUnit) = HuelTimetable.parseUnits(course.jc, course.jcs)
                rememberCourse(code, name)
                addSessions(
                    code = code,
                    name = name,
                    weekday = weekday,
                    weeks = weeks,
                    startUnit = startUnit,
                    endUnit = endUnit,
                    roomText = course.cdmc,
                    campusText = course.lh,
                    experiment = false,
                )
            }

            var sjkSundayItems = 0
            response.sjkList.forEach { p ->
                val name = p.kcmc.trim()
                if (name.isEmpty()) {
                    skip("sjk_blank_name")
                    return@forEach
                }
                // 纯实践说明没有星期时段：不能硬兜底成周一，否则会凭空多出一节周一课
                val weekday = HuelTimetable.resolveWeekdayOrNull(
                    p.xqj,
                    p.xqjmc,
                    response.xqjmcMap[p.xqj],
                )
                if (weekday == null) {
                    skip("sjk_no_weekday")
                    return@forEach
                }
                if (weekday == 7) sjkSundayItems++
                val code = codeOf(p.kch, p.jxb_id, p.kcmc)
                val weeks = weeksOf(p.oldzc, p.zcd.ifBlank { p.qsjsz })
                val (startUnit, endUnit) = HuelTimetable.parseUnits(p.jc, p.jcs)
                rememberCourse(code, name)
                addSessions(
                    code = code,
                    name = name,
                    weekday = weekday,
                    weeks = weeks,
                    startUnit = startUnit,
                    endUnit = endUnit,
                    roomText = p.cdmc,
                    campusText = p.lh,
                    experiment = true,
                )
            }

            return EasParseResult(
                sessions = sessions,
                courses = courseByCode.values.toList(),
                kbTotal = response.kbList.size,
                sjkTotal = response.sjkList.size,
                kbSundayItems = kbSundayItems,
                sjkSundayItems = sjkSundayItems,
                sundaySessions = sessions.count { it.weekday == 7 },
                skippedReasons = skipped,
            )
        }

        /**
         * 课表缓存结构版本；改字段就 +1，旧缓存会被当作不存在。
         *
         * v2（2026-10-25）：研究生解析修复（一格多条 `<br/>`）会改变同一接口的解析结果，
         * 而缓存 TTL 是 24 小时——不升版本的话，升级后旧解析结果（缺周次）最长滞留一天。
         * v3（2026-10-25）：本科 course-table 改带 `hasExperiment=true`（issue #7 真修复），
         * 实验排课的 experiment 标志来自新响应——旧缓存里全是 false，必须重拉一次。
         * v4（2026-10-28）：HUEL 节次优先按 `jc`/`jcs` 解析，作息表改为 13 节。
         * v5（2026-10-28）：`parseUnits` 去掉节次上限门禁——此前超范围节次被误判成
         * (1,1) 存进缓存，课程全部漂移到第 1 行；升版本强制按新规则重拉重解析。
         * v6（2026-11-xx）：新增 `sjkList`（实践/实验/周末集中排课）入库 + 星期/节次解析
         * 加固（`jcs` 占位符回退 `jc`、末位数字/英文星期）+ 周次基准对齐到周一。
         * 旧缓存里周日实验课根本没有记录，不升版本会继续显示「周日没课」。
         * 升版本的效果：`lastFetchedAt` 视为无缓存 → 立即触发一次后台刷新；
         * 旧缓存仍先显示（内容哈希没变的界面纹丝不动，变了才更新）。
         */
        const val CACHE_VERSION = 6

        /** 空教室快照保留天数（今天 + 往后 6 天） */
        const val ROOM_KEEP_DAYS = 7

        private const val TAG_GRID = "ScheduleGrid"

        private const val TAG = "ScheduleRepo"

        fun courseKeyOf(semesterId: Int, courseCode: String) = "$semesterId:$courseCode"

        /**
         * 稳定主键：同一学期 + 同一门课 + 同一周 + 同一天 + 同一节 + **同一日期** = 同一节课。
         *
         * [date] 必须进主键：学校的**补课**可能和正常课落在同一周同一天同一节
         * （比如把周二的课补在某周周二），不含日期就会互相覆盖，只剩一条。
         * 自定义日程没有日期（按周重复），传 null 即可。
         */
        fun sessionIdOf(
            semesterId: Int,
            courseCode: String,
            weekIndex: Int,
            weekday: Int,
            startUnit: Int,
            date: String? = null,
        ) = "$semesterId:$courseCode:$weekIndex:$weekday:$startUnit:${date.orEmpty()}"

        /** code 前缀记类型：C = 手动补录的课程，P = 普通日程（老数据全是 P） */
        fun newPlanCode(kind: com.huelpocket.app.domain.PlanKind = com.huelpocket.app.domain.PlanKind.EVENT): String =
            com.huelpocket.app.domain.PlanKind.codePrefix(kind) + System.currentTimeMillis().toString(36)
    }
}

// ── 实体 ↔ 领域模型 ─────────────────────────────────────────────────────

/**
 * 一次教务课表响应的解析结果（[ScheduleRepository.extractEasSessions] 的返回值）。
 *
 * 统计字段（`kbTotal` / `*SundayItems` / `skippedReasons`）用于 debug 摘要日志与单测：
 * 「周日有课但课表不显示」这类问题必须能一眼看出是**没拉到**还是**拉到了但解析丢了**。
 */
internal data class EasParseResult(
    val sessions: List<CourseSessionEntity>,
    val courses: List<CourseEntity>,
    /** kbList 原始条数 */
    val kbTotal: Int,
    /** sjkList 原始条数 */
    val sjkTotal: Int,
    /** kbList 里解析为周日的条数 */
    val kbSundayItems: Int,
    /** sjkList 里解析为周日的条数 */
    val sjkSundayItems: Int,
    /** 展开后落到周日的课次条数 */
    val sundaySessions: Int,
    /** 跳过原因 → 条数（如 `sjk_no_weekday`） */
    val skippedReasons: Map<String, Int>,
)

private fun SemesterEntity.toDomain() = Semester(
    id = id,
    nameZh = nameZh,
    schoolYear = schoolYear,
    startDate = startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    endDate = endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    weekStartOnSunday = weekStartOnSunday,
    weekIndices = weekIndicesCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.sorted(),
    isCurrent = isCurrent,
    code = code,
)

private fun CourseSessionEntity.toDomain() = Session(
    id = id,
    semesterId = semesterId,
    source = source,
    courseCode = courseKey.substringAfterLast(':'),
    courseName = courseName,
    weekIndex = weekIndex,
    weekday = weekday,
    startUnit = startUnit,
    endUnit = endUnit,
    date = date,
    startTime = startTime,
    endTime = endTime,
    teacherName = teacherName,
    roomText = roomText,
    campusText = campusText,
    color = color,
    experiment = experiment,
)

private fun PeriodEntity.toDomain() = Period(
    indexNo = indexNo,
    nameZh = nameZh,
    startTime = startTime,
    endTime = endTime,
    dayPart = dayPart,
    segmentIndex = segmentIndex,
)

/** 空教室快照里的一行（原始占用时间段，展示时再按节次表算格子） */
data class RoomCacheRow(
    val roomId: Long,
    val code: String,
    val buildingId: Long,
    val buildingName: String,
    val campusName: String,
    val occupations: List<RoomOccupation>,
)

/** 某天某校区的教室占用快照 */
data class CachedRoomSnapshot(
    val fetchedAt: Long,
    val rows: List<RoomCacheRow>,
)

/**
 * 决策「防教务提前切空学期劫持」后的当前启用学期 ID（纯函数，可单测）。
 *
 * 优先级（严格遵循学校统一校历）：
 * 1. 用户已显式锁定/完成校历对齐的 [savedActiveId]（只要仍在可选列表中，永不被教务覆盖）；
 * 2. 尚未锁定或执行一次性校历自愈时：严格按 [com.huelpocket.app.core.HuelSemester.activeTermKeyAt]
 *    命中当前校历在读学期（即使旧版已被教务误切到未来第 2 学期、或第 2 学期已选课缓存，也自动拉回在读第 1 学期）；
 * 3. 若可选列表里找不到校历匹配项：保留有本地数据的 [previousCurrentId]；
 * 4. 最后回落到教务推荐 [easRecommendedId] 或列表首项。
 */
internal fun resolveProtectedActiveSemesterId(
    available: List<Semester>,
    savedActiveId: Int?,
    previousCurrentId: Int?,
    easRecommendedId: Int?,
    semesterIdsWithData: Set<Int>,
    today: LocalDate,
): Int? {
    if (available.isEmpty()) return null
    val availableIds = available.map { it.id }.toSet()

    if (savedActiveId != null && savedActiveId in availableIds) {
        return savedActiveId
    }
    val calendarAnchor = com.huelpocket.app.core.HuelSemester.activeTermKeyAt(today)
    val calendarMatch = available.firstOrNull { sem ->
        SemesterCatalog.parseTermKey(sem.code, sem.schoolYear, sem.nameZh) == calendarAnchor
    }
    if (calendarMatch != null) return calendarMatch.id
    if (previousCurrentId != null &&
        previousCurrentId in availableIds &&
        previousCurrentId in semesterIdsWithData
    ) {
        return previousCurrentId
    }
    if (easRecommendedId != null && easRecommendedId in availableIds) return easRecommendedId
    return available.first().id
}
