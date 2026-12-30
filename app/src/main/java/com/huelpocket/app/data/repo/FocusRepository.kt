package com.huelpocket.app.data.repo

import androidx.room.withTransaction
import com.huelpocket.app.data.db.AppDatabase
import com.huelpocket.app.data.db.FocusSessionEntity
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusBackup
import com.huelpocket.app.domain.FocusBackupImportResult
import com.huelpocket.app.domain.FocusBackupPayload
import com.huelpocket.app.domain.FocusBackupSession
import com.huelpocket.app.domain.FocusBackupTag
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.focus.PromptEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 数据库实体 → 统计/界面用的领域模型 */
fun FocusSessionEntity.toRecord(): FocusRecord = FocusRecord(
    id = id,
    tagId = tagId,
    tagName = tagName,
    phase = Phase.fromDb(phase),
    startedAt = startedAt,
    endedAt = endedAt,
    actualSeconds = actualSeconds,
    completed = completed,
    contextRef = contextRef,
    note = note,
)

/**
 * 番茄钟的持久化。标签删除用的是**归档**而不是真删 ——
 * 历史记录里的 tagName 是冗余存的，但标签本身留着便于以后恢复。
 */
class FocusRepository(
    private val db: AppDatabase,
    private val onDataMutated: () -> Unit = {},
) {

    private val tagDao = db.focusTagDao()
    private val sessionDao = db.focusSessionDao()

    // ── 标签 ────────────────────────────────────────────────────────────

    fun observeTags(): Flow<List<FocusTagEntity>> = tagDao.observeAll()

    suspend fun tags(): List<FocusTagEntity> = tagDao.active()

    /**
     * 第一次用时写进四个默认标签：听课 / 自习 / 背单词 / 写代码。
     *
     * 只在**一张标签都没有过**的时候种一次 —— 用户全删光之后不该被重新塞回来。
     * 种下去之后它们就是普通标签，能改名也能删。
     */
    suspend fun ensureDefaultTags(): List<FocusTagEntity> {
        if (tagDao.count() > 0) return tagDao.active()
        val now = System.currentTimeMillis()
        DEFAULT_TAGS.forEachIndexed { index, name ->
            tagDao.insert(FocusTagEntity(name = name, sortOrder = index + 1, createdAt = now))
        }
        return tagDao.active()
    }

    /**
     * 按名字找标签，没有就建一个。
     * 前后空格、大小写都归一化 —— 免得"高数"和"高数 "变成两个标签。
     */
    suspend fun ensureTag(name: String, colorArgb: Int = 0): FocusTagEntity? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        tagDao.byName(clean)?.let { existing ->
            if (existing.archived) {
                tagDao.update(existing.copy(archived = false))
                onDataMutated()
            }
            return existing.copy(archived = false)
        }
        val id = tagDao.insert(
            FocusTagEntity(
                name = clean,
                colorArgb = colorArgb,
                sortOrder = (tagDao.maxSortOrder() ?: 0) + 1,
                createdAt = System.currentTimeMillis(),
            ),
        )
        onDataMutated()
        return tagDao.active().firstOrNull { it.id == id }
    }

    suspend fun renameTag(id: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        tagDao.byId(id)?.let {
            tagDao.update(it.copy(name = clean))
            onDataMutated()
        }
    }

    suspend fun setTagColor(id: Long, colorArgb: Int) {
        tagDao.byId(id)?.let {
            tagDao.update(it.copy(colorArgb = colorArgb))
            onDataMutated()
        }
    }

    suspend fun archiveTag(id: Long) {
        tagDao.archive(id)
        onDataMutated()
    }

    // ── 专注记录 ────────────────────────────────────────────────────────

    fun observeRecords(sinceMs: Long): Flow<List<FocusRecord>> =
        sessionDao.observeSince(sinceMs).map { list -> list.map { it.toRecord() } }

    suspend fun records(): List<FocusRecord> = sessionDao.all().map { it.toRecord() }

    suspend fun recordsSince(sinceMs: Long): List<FocusRecord> =
        sessionDao.since(sinceMs).map { it.toRecord() }

    /** 开始一段；返回数据库里的 id */
    suspend fun startSession(
        phase: Phase,
        tagId: Long?,
        tagName: String,
        plannedSeconds: Int,
        startedAt: Long,
        contextRef: String = "",
        note: String = "",
    ): Long {
        val sequence = if (phase == Phase.FOCUS) {
            val day = FocusStats.dayKey(startedAt)
            sessionDao.completedFocusCount(
                FocusStats.dayStart(day),
                FocusStats.dayEnd(day),
            ) + 1
        } else {
            0
        }
        return sessionDao.insert(
            FocusSessionEntity(
                tagId = tagId,
                tagName = tagName.trim(),
                phase = phase.dbValue,
                startedAt = startedAt,
                endedAt = 0,
                plannedSeconds = plannedSeconds,
                actualSeconds = 0,
                completed = false,
                sequenceInDay = sequence,
                note = note,
                contextRef = contextRef,
            ),
        )
    }

    /** 收尾：写入实际时长与是否走完 */
    suspend fun finishSession(
        id: Long,
        endedAt: Long,
        actualSeconds: Int,
        completed: Boolean,
    ) {
        if (id <= 0L) return
        val row = sessionDao.byId(id) ?: return
        sessionDao.update(
            row.copy(
                endedAt = endedAt,
                actualSeconds = actualSeconds.coerceAtLeast(0),
                completed = completed,
            ),
        )
        onDataMutated()
    }

    suspend fun updateNote(id: Long, note: String) {
        val row = sessionDao.byId(id) ?: return
        sessionDao.update(row.copy(note = note))
        onDataMutated()
    }

    suspend fun deleteSession(id: Long) {
        sessionDao.delete(id)
        onDataMutated()
    }

    /** 手动补录（忘了开计时器时用）：直接写一条已完成的记录 */
    suspend fun addManualSession(
        startedAt: Long,
        actualSeconds: Int,
        tagId: Long?,
        tagName: String,
        note: String = "",
    ): Long = startSession(
        phase = Phase.FOCUS,
        tagId = tagId,
        tagName = tagName,
        plannedSeconds = actualSeconds,
        startedAt = startedAt,
        note = note,
    ).also { id ->
        finishSession(
            id = id,
            endedAt = startedAt + actualSeconds * 1000L,
            actualSeconds = actualSeconds,
            completed = true,
        )
    }

    suspend fun unfinished(): List<FocusRecord> = sessionDao.unfinished().map { it.toRecord() }

    suspend fun exists(id: Long): Boolean = sessionDao.exists(id) > 0

    /**
     * 这条记录是不是还在跑（`endedAt == 0`）。
     *
     * 恢复会话前必须查一下：`closeUnfinished()` 可能已经把那条记录封了，
     * 再根据旧快照把倒计时接回来，就会出现"界面上在跑、数据库里已结束"的矛盾。
     */
    suspend fun isOpen(id: Long): Boolean =
        id > 0L && sessionDao.byId(id)?.let { it.endedAt == 0L } == true

    /**
     * 把上一次进程没来得及收尾的记录关掉。
     *
     * 进程被系统杀掉时，进行中的那条记录 endedAt 还是 0。
     * 用"计划时长"封顶，避免出现一条永远在跑的记录污染统计。
     * [exceptId] 用来跳过"快照里还在跑的那一段"—— 它是要接着跑的，不能封掉。
     *
     * 随机提示音的记录也跳过：它们的真实时长要扣掉暂停，而这个函数只能用
     * 墙钟差算（会多算）。交给 [com.huelpocket.app.focus.PromptEngine.restore]
     * 用快照里的 `pausedTotalMs` 结算才准。
     */
    suspend fun closeUnfinished(now: Long, exceptId: Long = 0L): Int {
        var n = 0
        sessionDao.unfinished().forEach { row ->
            if (row.id == exceptId) return@forEach
            if (row.contextRef == PromptEngine.CONTEXT_REF_PROMPT) return@forEach
            val elapsed = ((now - row.startedAt) / 1000L).coerceAtLeast(0L).toInt()
            val actual = minOf(elapsed, row.plannedSeconds)
            sessionDao.update(
                row.copy(
                    endedAt = row.startedAt + actual * 1000L,
                    actualSeconds = actual,
                    completed = false,
                ),
            )
            n++
        }
        if (n > 0) onDataMutated()
        return n
    }

    suspend fun completedFocusCount(from: Long, to: Long): Int =
        sessionDao.completedFocusCount(from, to)

    // ── 本地备份 / 恢复 ──────────────────────────────────────────────────

    /**
     * 把标签 + 已收尾的记录导成一份 JSON。
     *
     * 只导 `endedAt > 0` 的行：进行中的记录没有实际时长，导出去再导回来只会多一条脏数据。
     * 标签**全量**导出（含归档），否则恢复后历史记录会指向不存在的标签。
     */
    suspend fun exportBackupJson(exportedAt: Long = System.currentTimeMillis()): String {
        val tags = tagDao.observeAll().first()
        val sessions = sessionDao.all()
        val payload = FocusBackupPayload(
            exportedAt = exportedAt,
            tags = tags.map {
                FocusBackupTag(
                    name = it.name,
                    colorArgb = it.colorArgb,
                    archived = it.archived,
                    sortOrder = it.sortOrder,
                    createdAt = it.createdAt,
                )
            },
            sessions = sessions.filter { it.endedAt > 0L }.map {
                FocusBackupSession(
                    tagName = it.tagName,
                    phase = it.phase,
                    startedAt = it.startedAt,
                    endedAt = it.endedAt,
                    plannedSeconds = it.plannedSeconds,
                    actualSeconds = it.actualSeconds,
                    completed = it.completed,
                    sequenceInDay = it.sequenceInDay,
                    note = it.note,
                    contextRef = it.contextRef,
                )
            },
        )
        return FocusBackup.encode(payload)
    }

    /**
     * 从备份 JSON 恢复记录。
     *
     * **只增不删**：已存在的标签不覆盖（用户的改名/换色优先），已存在的记录靠
     * [FocusBackup.dedupeKey] 跳过。所以重复导入同一个文件是安全的，
     * 也不会因为一次误操作把现有数据清掉。
     */
    suspend fun importBackupJson(rawJson: String): FocusBackupImportResult {
        val payload = FocusBackup.decode(rawJson)

        return db.withTransaction {
            val tagIdByName = HashMap<String, Long>()
            var importedTags = 0
            payload.tags.forEach { tag ->
                val clean = tag.name.trim()
                if (clean.isEmpty()) return@forEach
                val existing = tagDao.byName(clean)
                if (existing != null) {
                    tagIdByName[clean] = existing.id
                    return@forEach
                }
                val insertedId = tagDao.insert(
                    FocusTagEntity(
                        name = clean,
                        colorArgb = tag.colorArgb,
                        archived = tag.archived,
                        sortOrder = tag.sortOrder,
                        createdAt = tag.createdAt,
                    ),
                )
                tagIdByName[clean] = insertedId
                importedTags++
            }

            val existingKeys = HashSet<String>()
            sessionDao.all().forEach {
                existingKeys.add(FocusBackup.dedupeKey(it.startedAt, it.actualSeconds, it.phase))
            }

            var importedSessions = 0
            var skippedDuplicates = 0
            payload.sessions.forEach { s ->
                if (!FocusBackup.isValidSession(s)) return@forEach
                val key = FocusBackup.dedupeKey(s.startedAt, s.actualSeconds, s.phase)
                if (!existingKeys.add(key)) {
                    skippedDuplicates++
                    return@forEach
                }
                val cleanTag = s.tagName.trim()
                val resolvedTagId = if (cleanTag.isEmpty()) {
                    null
                } else {
                    tagIdByName[cleanTag]
                        ?: tagDao.byName(cleanTag)?.id?.also { tagIdByName[cleanTag] = it }
                }
                sessionDao.insert(
                    FocusSessionEntity(
                        id = 0,
                        tagId = resolvedTagId,
                        tagName = cleanTag,
                        phase = Phase.fromDb(s.phase).dbValue,
                        startedAt = s.startedAt,
                        endedAt = s.endedAt,
                        plannedSeconds = s.plannedSeconds,
                        actualSeconds = s.actualSeconds,
                        completed = s.completed,
                        sequenceInDay = s.sequenceInDay,
                        note = s.note,
                        contextRef = s.contextRef,
                    ),
                )
                importedSessions++
            }

            FocusBackupImportResult(
                importedSessions = importedSessions,
                skippedDuplicates = skippedDuplicates,
                importedTags = importedTags,
            )
        }
    }

    companion object {
        val DEFAULT_TAGS = listOf("听课", "自习", "背单词", "写代码")
    }
}
