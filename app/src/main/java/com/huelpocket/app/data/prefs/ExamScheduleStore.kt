package com.huelpocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huelpocket.app.core.WeekMath
import com.huelpocket.app.core.WeekStartDay
import com.huelpocket.app.domain.Period
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.examScheduleDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "exam_schedule",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 考试安排条目（独立 DataStore + JSON 持久化，不动 Room schema）。
 *
 * 双通道来源：
 * - [SOURCE_EAS]：从正方教务自动同步（支持防清空保护：教务期末关接口/切空表绝不清空已落盘考试）；
 * - [SOURCE_MANUAL]：用户手动新增/编辑（随堂考、四六级、补考等，教务刷新永不覆盖）。
 */
@Serializable
data class ExamItem(
    val id: String,
    val semesterId: Int,
    val courseName: String,
    /** 考试日期 `yyyy-MM-dd` */
    val examDate: String,
    /** 开始时间 `HH:mm` */
    val startTime: String,
    /** 结束时间 `HH:mm` */
    val endTime: String,
    /** 考场/教室 */
    val location: String = "",
    /** 座位号（如 `18` 或 `18座`） */
    val seatNo: String = "",
    /** 来源：[SOURCE_EAS] 或 [SOURCE_MANUAL] */
    val source: String = SOURCE_MANUAL,
    /** 是否开启考前提醒（默认开启） */
    val remindEnabled: Boolean = true,
    /** 考前提前提醒分钟数（默认 60 分钟） */
    val remindLeadMinutes: Int = DEFAULT_EXAM_LEAD_MINUTES,
    val updatedAt: Long = 0L,
) {
    fun parsedDate(): LocalDate? = runCatching { LocalDate.parse(examDate.trim()) }.getOrNull()
    fun parsedStartTime(): LocalTime? = parseExamClock(startTime)
    fun parsedEndTime(): LocalTime? = parseExamClock(endTime)

    fun startEpochMillis(zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        val d = parsedDate() ?: return null
        val t = parsedStartTime() ?: return null
        return d.atTime(t).atZone(zoneId).toInstant().toEpochMilli()
    }

    fun endEpochMillis(zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        val d = parsedDate() ?: return null
        val t = parsedEndTime() ?: parsedStartTime()?.plusHours(2) ?: return null
        return d.atTime(t).atZone(zoneId).toInstant().toEpochMilli()
    }

    /** 格式化座位显示（已有「座」字不重复追加） */
    fun formattedSeat(): String {
        val clean = seatNo.trim()
        if (clean.isEmpty()) return ""
        return if (clean.endsWith("座")) clean else "${clean}座"
    }

    /** 地点 + 座位合并展示 */
    fun locationSummary(): String {
        val loc = location.trim()
        val seat = formattedSeat()
        return when {
            loc.isNotEmpty() && seat.isNotEmpty() -> "$loc · $seat"
            loc.isNotEmpty() -> loc
            seat.isNotEmpty() -> seat
            else -> ""
        }
    }

    companion object {
        const val SOURCE_EAS = "eas"
        const val SOURCE_MANUAL = "manual"
        const val DEFAULT_EXAM_LEAD_MINUTES = 60

        fun newManualId(): String = "manual_${UUID.randomUUID().toString().take(8)}"

        fun easId(semesterId: Int, courseName: String, examDate: String, startTime: String): String {
            val key = "${semesterId}|${courseName.trim()}|${examDate.trim()}|${startTime.trim()}"
            return "eas_${key.hashCode().toUInt().toString(16)}"
        }
    }
}

/** 解析出的正方考试日期与时间段 */
internal data class ParsedExamDateTime(
    val examDate: String,
    val startTime: String,
    val endTime: String,
)

private val EXAM_DATE_TIME_PAREN =
    Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?\s*[（(]?\s*(\d{1,2}:\d{2})\s*[-~—至到]\s*(\d{1,2}:\d{2})\s*[）)]?""")
private val EXAM_CLOCK_PATTERN = Regex("""^(\d{1,2}):(\d{2})$""")

internal fun parseExamClock(raw: String?): LocalTime? {
    val clean = raw?.trim() ?: return null
    val match = EXAM_CLOCK_PATTERN.matchEntire(clean) ?: return null
    val h = match.groupValues[1].toIntOrNull() ?: return null
    val m = match.groupValues[2].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return LocalTime.of(h, m)
}

private fun pad2(v: Int): String = v.toString().padStart(2, '0')

/**
 * 解析正方教务 `kssj` 字段（纯函数，可单测）。
 *
 * 兼容全部常见正方格式：
 * - `"2027-01-02(09:00-11:00)"`
 * - `"2027-01-02 09:00-11:00"`
 * - `"2027年1月2日（9:00~11:00）"`
 */
internal fun parseZhengFangExamTime(rawKssj: String?): ParsedExamDateTime? {
    val text = rawKssj?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val m = EXAM_DATE_TIME_PAREN.find(text) ?: return null
    val y = m.groupValues[1].toIntOrNull() ?: return null
    val mo = m.groupValues[2].toIntOrNull() ?: return null
    val d = m.groupValues[3].toIntOrNull() ?: return null
    val date = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null
    val s = parseExamClock(m.groupValues[4]) ?: return null
    val e = parseExamClock(m.groupValues[5]) ?: return null
    return ParsedExamDateTime(
        examDate = date.toString(),
        startTime = "${pad2(s.hour)}:${pad2(s.minute)}",
        endTime = "${pad2(e.hour)}:${pad2(e.minute)}",
    )
}

/**
 * 合并教务同步到的考试列表（纯函数，含**防清空保护**）：
 * 1. 若本次教务返回空列表（常见于期末提前关闭接口或切空下学期），**绝不清空**本地已落盘的旧考试；
 * 2. 若返回非空列表，保留所有手动考试（`SOURCE_MANUAL`）及其他学期考试，替换本学期的教务考试，
 *    同时继承同 ID 旧记录的 `remindEnabled` / `remindLeadMinutes` 用户偏好。
 */
internal fun mergeSyncedEasExams(
    existing: List<ExamItem>,
    semesterId: Int,
    fetched: List<ExamItem>,
): List<ExamItem> {
    if (fetched.isEmpty()) return existing
    val previousById = existing
        .filter { it.semesterId == semesterId && it.source == ExamItem.SOURCE_EAS }
        .associateBy { it.id }
    val preserved = existing.filterNot {
        it.semesterId == semesterId && it.source == ExamItem.SOURCE_EAS
    }
    val mergedFetched = fetched.distinctBy { it.id }.map { item ->
        val prev = previousById[item.id]
        if (prev != null) {
            item.copy(
                remindEnabled = prev.remindEnabled,
                remindLeadMinutes = prev.remindLeadMinutes,
            )
        } else {
            item
        }
    }
    return (preserved + mergedFetched).sortedWith(
        compareBy<ExamItem>({ it.examDate }, { it.startTime }, { it.courseName }),
    )
}

/** 计算一场考试落在第几教学周（基于该学期第 1 周周一）；日期无效返回 null。 */
internal fun examWeekIndex(exam: ExamItem, weekOneStart: LocalDate?): Int? {
    val start = weekOneStart ?: return null
    val date = exam.parsedDate() ?: return null
    val week = WeekMath.weekIndexAt(start, date)
    return week.takeIf { it >= 1 }
}

/** 考试星期几（ISO 1=周一..7=周日）。 */
internal fun examWeekday(exam: ExamItem): Int? = exam.parsedDate()?.dayOfWeek?.value

/** 距离考试还剩多少天（0 = 今天，1 = 明天，<0 = 已结束）。 */
internal fun daysUntilExam(exam: ExamItem, today: LocalDate): Long? {
    val date = exam.parsedDate() ?: return null
    return ChronoUnit.DAYS.between(today, date)
}

/**
 * 将考试的起止时间映射到最贴近的课表节次范围 `(startUnit, endUnit)`（纯函数，可单测）。
 *
 * 规则：优先取所有与 `[startMin, endMin]` 有时间重叠的节次；
 * 若考试恰好落在午休/课间空白（无重叠），吸附到开始时间最接近的节次并按时长推算跨度（通常 2 节）。
 */
internal fun mapExamToUnitRange(exam: ExamItem, periods: List<Period>): Pair<Int, Int> {
    val sorted = periods.sortedBy { it.indexNo }
    if (sorted.isEmpty()) return 1 to 2
    val start = exam.parsedStartTime() ?: return sorted.first().indexNo to sorted.first().indexNo
    val end = exam.parsedEndTime() ?: start.plusHours(2)
    val startMin = start.hour * 60 + start.minute
    val endMin = (end.hour * 60 + end.minute).coerceAtLeast(startMin + 30)

    val overlapping = sorted.filter { p -> p.startTime < endMin && p.endTime > startMin }
    if (overlapping.isNotEmpty()) {
        return overlapping.first().indexNo to overlapping.last().indexNo
    }
    val nearestIdx = sorted.indices.minByOrNull { idx ->
        kotlin.math.abs(sorted[idx].startTime - startMin)
    } ?: 0
    val spanUnits = ((endMin - startMin) / 55).coerceIn(1, 3)
    val endIdx = (nearestIdx + spanUnits - 1).coerceAtMost(sorted.lastIndex)
    return sorted[nearestIdx].indexNo to sorted[endIdx].indexNo
}

/**
 * 考试安排本地仓库（独立 DataStore，零 Room 变更）。
 */
class ExamScheduleStore(
    context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val store = context.applicationContext.examScheduleDataStore

    private val safeData: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    val allFlow: Flow<List<ExamItem>> = safeData.map { prefs -> decode(prefs[KEY_EXAMS]) }

    suspend fun all(): List<ExamItem> = allFlow.first()

    suspend fun bySemester(semesterId: Int): List<ExamItem> =
        all().filter { it.semesterId == semesterId }

    suspend fun upcoming(
        semesterId: Int?,
        today: LocalDate = LocalDate.now(),
    ): List<ExamItem> = all()
        .filter { item ->
            (semesterId == null || item.semesterId == semesterId) &&
                (item.parsedDate()?.let { !it.isBefore(today) } ?: false)
        }
        .sortedWith(compareBy({ it.examDate }, { it.startTime }, { it.courseName }))

    suspend fun upsert(item: ExamItem) {
        store.edit { prefs ->
            val current = decode(prefs[KEY_EXAMS]).filterNot { it.id == item.id }
            val next = (current + item).sortedWith(
                compareBy({ it.examDate }, { it.startTime }, { it.courseName }),
            )
            prefs[KEY_EXAMS] = json.encodeToString(next)
        }
    }

    suspend fun deleteById(id: String) {
        store.edit { prefs ->
            val next = decode(prefs[KEY_EXAMS]).filterNot { it.id == id }
            prefs[KEY_EXAMS] = json.encodeToString(next)
        }
    }

    suspend fun setRemindEnabled(id: String, enabled: Boolean) {
        store.edit { prefs ->
            val next = decode(prefs[KEY_EXAMS]).map { item ->
                if (item.id == id) item.copy(remindEnabled = enabled) else item
            }
            prefs[KEY_EXAMS] = json.encodeToString(next)
        }
    }

    /** 合并教务同步结果（含防清空保护） */
    suspend fun mergeEasExams(semesterId: Int, fetched: List<ExamItem>): List<ExamItem> {
        var result: List<ExamItem> = emptyList()
        store.edit { prefs ->
            val current = decode(prefs[KEY_EXAMS])
            val merged = mergeSyncedEasExams(current, semesterId, fetched)
            prefs[KEY_EXAMS] = json.encodeToString(merged)
            result = merged.filter { it.semesterId == semesterId }
        }
        return result
    }

    private fun decode(raw: String?): List<ExamItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ExamItem>>(raw) }.getOrDefault(emptyList())
    }

    private companion object {
        val KEY_EXAMS = stringPreferencesKey("exam_items_json_v1")
    }
}
