package com.huelpocket.app.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 专注记录的本地备份载荷。
 *
 * 刻意只做**纯数据 + 纯函数**：序列化、去重键、合法性判断都在这里，
 * 落库/读库交给 [com.huelpocket.app.data.repo.FocusRepository]。
 * 这样备份格式能被单测固定下来 —— 一旦改了字段名，用户手里的旧备份就废了。
 */
@Serializable
data class FocusBackupTag(
    val name: String,
    val colorArgb: Int = 0,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
)

@Serializable
data class FocusBackupSession(
    val tagName: String = "",
    val phase: String,
    val startedAt: Long,
    val endedAt: Long = 0,
    val plannedSeconds: Int,
    val actualSeconds: Int = 0,
    val completed: Boolean = false,
    val sequenceInDay: Int = 0,
    val note: String = "",
    val contextRef: String = "",
)

@Serializable
data class FocusBackupPayload(
    val version: Int = FocusBackup.CURRENT_VERSION,
    val exportedAt: Long,
    val tags: List<FocusBackupTag> = emptyList(),
    val sessions: List<FocusBackupSession> = emptyList(),
)

/** 导入结果：导进去了多少、因为重复跳过了多少、新建了几个标签 */
data class FocusBackupImportResult(
    val importedSessions: Int,
    val skippedDuplicates: Int,
    val importedTags: Int,
)

object FocusBackup {

    /** 备份格式版本。加字段可以不升版本（ignoreUnknownKeys），改语义必须升。 */
    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(payload: FocusBackupPayload): String = json.encodeToString(payload)

    /**
     * 解析备份。格式不对就抛 [IllegalArgumentException]，
     * 让调用方能给用户一句"这不是有效的备份文件"，而不是一个序列化内部异常。
     */
    fun decode(rawJson: String): FocusBackupPayload {
        val payload = try {
            json.decodeFromString<FocusBackupPayload>(rawJson)
        } catch (e: IllegalArgumentException) {
            // SerializationException 本身就继承 IllegalArgumentException；
            // 这里统一补一句人话，保留 cause 便于排查。
            throw IllegalArgumentException("备份文件格式无效，无法解析", e)
        }
        require(payload.version >= 1) { "备份文件版本无效：${payload.version}" }
        return payload
    }

    /**
     * 同一条记录的判定键。
     *
     * 用「开始时刻 + 实际秒数 + 段落」三元组：重复导入同一个文件时不会翻倍，
     * 但同一天两次时长不同的专注仍然算两条。phase 大小写归一化，
     * 免得 `focus` / `FOCUS` 被当成两段。
     */
    fun dedupeKey(startedAt: Long, actualSeconds: Int, phase: String): String =
        "$startedAt:$actualSeconds:${phase.uppercase()}"

    /** 只恢复已经收尾、时长非负的记录：进行中(endedAt=0)的残行导进来只会污染统计 */
    fun isValidSession(s: FocusBackupSession): Boolean =
        s.startedAt > 0L && s.plannedSeconds >= 0 && s.actualSeconds >= 0 && s.endedAt > 0L
}
