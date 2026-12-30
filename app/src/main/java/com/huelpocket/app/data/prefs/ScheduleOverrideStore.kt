package com.huelpocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.scheduleOverrideDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "schedule_overrides",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** 调课覆盖的作用范围 */
@Serializable
enum class ScheduleOverrideScope {
    /** 只作用某一个教学周（临时调课 / 临时停课） */
    SINGLE_WEEK,

    /** 长期：作用该槽位的全部周（可重映射周次） */
    LONG_TERM,
}

/**
 * 一条「本地调课覆盖」。
 *
 * **零 Room 变更**：教务课表（`course_sessions`）原样保留，用户的加课/调课/停课全部记在
 * DataStore 里，读取时由 [com.huelpocket.app.data.repo.ScheduleRepository.applyScheduleOverrides]
 * 叠加到教务原样之上。因此教务重新同步（`refreshCourseTable` 删掉 `source = eas` 再插）
 * **永远不会冲掉**用户的手动调整。
 *
 * 定位键永远是「学期 + 课程代码 + 原始星期 + 原始起始节次」——即使这门课已经被长期改到
 * 别的星期/节次，点开它依然能找到它的原始槽位继续编辑或一键恢复。
 */
@Serializable
data class ScheduleOverride(
    /** 稳定 ID，见 [ScheduleOverrideStore.idOf] */
    val id: String,
    val semesterId: Int,
    val courseCode: String,
    /** 教务原星期（1..7，周一 = 1） */
    val origWeekday: Int,
    /** 教务原起始节次 */
    val origStartUnit: Int,
    val origEndUnit: Int = origStartUnit,
    val origCourseName: String = "",
    val scope: ScheduleOverrideScope,
    /** [ScheduleOverrideScope.SINGLE_WEEK] 时的目标教学周 */
    val targetWeek: Int? = null,
    /** true = 停课 / 取消（该周或该槽位不再出现） */
    val canceled: Boolean = false,
    val newWeekday: Int? = null,
    val newStartUnit: Int? = null,
    val newEndUnit: Int? = null,
    val newRoomText: String? = null,
    val newCourseName: String? = null,
    /** [ScheduleOverrideScope.LONG_TERM] 时重映射的周次；null = 沿用教务原周次 */
    val newWeeks: List<Int>? = null,
    val updatedAt: Long = 0L,
) {
    /** 展示用：单次 = 第 N 周，长期 = 长期 */
    val scopeLabel: String
        get() = when (scope) {
            ScheduleOverrideScope.SINGLE_WEEK -> "第 ${targetWeek ?: 0} 周"
            ScheduleOverrideScope.LONG_TERM -> "长期"
        }
}

/**
 * 本地调课覆盖层持久化（DataStore Preferences + kotlinx.serialization）。
 *
 * 全部覆盖序列化成一段 JSON 存在单个 key 上：条数极少（用户手动调的那几条），
 * 一次性读写最简单，也不会因为「一个 key 一条」而和 DataStore 的 key 命名规则打架。
 *
 * 损坏的 JSON 一律**安全回落空列表**，绝不让课表页因为一条脏数据打不开。
 */
class ScheduleOverrideStore(context: Context) {

    private val store = context.applicationContext.scheduleOverrideDataStore

    /** 全部覆盖（实时流）；JSON 损坏或 IO 异常时回落空列表 */
    val flow: Flow<List<ScheduleOverride>> = store.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs -> decodeOverrides(prefs[KEY]) }

    suspend fun all(): List<ScheduleOverride> = flow.first()

    suspend fun bySemester(semesterId: Int): List<ScheduleOverride> =
        all().filter { it.semesterId == semesterId }

    /** 按 [ScheduleOverride.id] 替换或追加（单次 `edit` 事务） */
    suspend fun upsert(override: ScheduleOverride) {
        store.edit { prefs ->
            val current = decodeOverrides(prefs[KEY])
            val next = current.filterNot { it.id == override.id } + override
            prefs[KEY] = encodeOverrides(next)
        }
    }

    suspend fun deleteById(id: String) {
        store.edit { prefs ->
            val current = decodeOverrides(prefs[KEY])
            val next = current.filterNot { it.id == id }
            if (next.size != current.size) prefs[KEY] = encodeOverrides(next)
        }
    }

    /**
     * 一键恢复某课程某时段的教务原样：
     * 删掉该槽位（学期 + 课程 + 原星期 + 原起始节）的**全部**覆盖（单次 + 长期）。
     */
    suspend fun clearSlot(
        semesterId: Int,
        courseCode: String,
        origWeekday: Int,
        origStartUnit: Int,
    ) {
        store.edit { prefs ->
            val current = decodeOverrides(prefs[KEY])
            val next = current.filterNot {
                it.semesterId == semesterId &&
                    it.courseCode == courseCode &&
                    it.origWeekday == origWeekday &&
                    it.origStartUnit == origStartUnit
            }
            if (next.size != current.size) prefs[KEY] = encodeOverrides(next)
        }
    }

    /** 一键恢复整学期教务原样 */
    suspend fun clearSemester(semesterId: Int) {
        store.edit { prefs ->
            val current = decodeOverrides(prefs[KEY])
            val next = current.filterNot { it.semesterId == semesterId }
            if (next.size != current.size) prefs[KEY] = encodeOverrides(next)
        }
    }

    companion object {
        private val KEY = stringPreferencesKey("overrides_json")

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            encodeDefaults = true
        }

        private val serializer = ListSerializer(ScheduleOverride.serializer())

        /** 纯函数编解码（便于 JVM 单元测试直接验证序列化与损坏兜底） */
        fun decodeOverrides(raw: String?): List<ScheduleOverride> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
        }

        fun encodeOverrides(list: List<ScheduleOverride>): String =
            runCatching { json.encodeToString(serializer, list) }.getOrDefault("[]")

        /**
         * 稳定 ID 规则：
         * - 单次：`"$semesterId|$courseCode|$origWeekday|$origStartUnit|w$targetWeek"`
         * - 长期：`"$semesterId|$courseCode|$origWeekday|$origStartUnit|long"`
         *
         * 同一个槽位的同一周只会有一条单次覆盖（重复保存 = 覆盖旧的那条），
         * 长期同理，因此「再调一次」永远只是替换，不会堆出互相矛盾的记录。
         */
        fun idOf(
            semesterId: Int,
            courseCode: String,
            origWeekday: Int,
            origStartUnit: Int,
            scope: ScheduleOverrideScope,
            targetWeek: Int? = null,
        ): String = when (scope) {
            ScheduleOverrideScope.SINGLE_WEEK ->
                "$semesterId|$courseCode|$origWeekday|$origStartUnit|w${targetWeek ?: 0}"
            ScheduleOverrideScope.LONG_TERM ->
                "$semesterId|$courseCode|$origWeekday|$origStartUnit|long"
        }
    }
}
