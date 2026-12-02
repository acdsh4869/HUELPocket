package com.huelpocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huelpocket.app.domain.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.courseNoteDataStore: DataStore<Preferences> by preferencesDataStore(name = "course_notes")

/**
 * 课程备注持久化存储（DataStore Preferences）。
 *
 * 按「学期 + 课程编码（或课程名）+ 星期 + 起止节次」稳定键存储，
 * 同一门课在同一时段跨越多个教学周共用一条备注；留空保存即清除。
 */
class CourseNoteStore(context: Context) {

    private val store = context.applicationContext.courseNoteDataStore

    val notesFlow: Flow<Map<String, String>> = store.data.map { prefs ->
        buildMap {
            prefs.asMap().forEach { (key, value) ->
                val text = (value as? String)?.trim()
                if (!text.isNullOrEmpty()) {
                    put(key.name, text)
                }
            }
        }
    }

    /** 保存或清空一条课程备注；空白文本会移除对应键。 */
    suspend fun saveNote(key: String, note: String) {
        val trimmed = note.trim()
        val prefKey = stringPreferencesKey(key)
        store.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(prefKey)
            } else {
                prefs[prefKey] = trimmed
            }
        }
    }

    companion object {
        /**
         * 生成稳定的「课程 + 时段」键（不含 weekIndex，保证跨周共享备注；
         * 不同星期/节次的同门课可分别记录不同提醒）。
         */
        fun keyOf(
            semesterId: Int,
            courseCode: String,
            courseName: String,
            weekday: Int,
            startUnit: Int,
            endUnit: Int,
        ): String {
            val coursePart = courseCode.trim().ifEmpty { courseName.trim() }
            return "$semesterId:$coursePart:$weekday:$startUnit:$endUnit"
        }

        fun keyOf(session: Session): String = keyOf(
            semesterId = session.semesterId,
            courseCode = session.courseCode,
            courseName = session.courseName,
            weekday = session.weekday,
            startUnit = session.startUnit,
            endUnit = session.endUnit,
        )
    }
}
