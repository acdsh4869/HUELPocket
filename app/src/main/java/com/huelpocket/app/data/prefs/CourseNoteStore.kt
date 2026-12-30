package com.huelpocket.app.data.prefs

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huelpocket.app.domain.Session
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Context.courseNoteDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "course_notes",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 课程备注持久化存储（DataStore Preferences）。
 *
 * 按「学期 + 课程编码（或课程名）+ 星期 + 起止节次」稳定键存储，
 * 同一门课在同一时段跨越多个教学周共用一条备注；留空保存即清除。
 *
 * 读写托管在应用级长生命周期 IO 作用域内：
 * - [notesState] 保持热快照，切换日/周视图不闪空角标；
 * - [saveNoteAsync] / [saveNote] 均不因 Composable 退出或切换视图被取消丢盘。
 */
class CourseNoteStore(context: Context) {

    private val store = context.applicationContext.courseNoteDataStore
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "CourseNoteStore background coroutine failed", throwable)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    val notesState: StateFlow<Map<String, String>> = store.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            buildMap {
                prefs.asMap().forEach { (key, value) ->
                    val text = (value as? String)?.trim()
                    if (!text.isNullOrEmpty()) {
                        put(key.name, text)
                    }
                }
            }
        }
        .stateIn(
            scope = ioScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyMap(),
        )

    val notesFlow: Flow<Map<String, String>> get() = notesState

    /** 在应用级长生命周期 IO 作用域中保存或清空一条课程备注，不因页面切走而取消写入。 */
    fun saveNoteAsync(key: String, note: String) {
        ioScope.launch {
            try {
                saveNote(key, note)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "saveNoteAsync failed for key=$key", e)
            }
        }
    }

    /** 保存或清空一条课程备注；空白文本会移除对应键。 */
    suspend fun saveNote(key: String, note: String) = withContext(NonCancellable + Dispatchers.IO) {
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
        private const val TAG = "CourseNoteStore"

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
