package com.huelpocket.app.domain

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学情看板的纯逻辑口径。这些数字会直接出现在首页大字号和堆叠条上，
 * 算错比崩溃更糟 —— 用户不会怀疑代码，只会怀疑自己的记录。
 */
class StudyBoardTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun record(
        id: Long,
        tagId: Long?,
        tagName: String,
        seconds: Int,
        startedAt: Long,
        phase: Phase = Phase.FOCUS,
    ) = FocusRecord(
        id = id,
        tagId = tagId,
        tagName = tagName,
        phase = phase,
        startedAt = startedAt,
        endedAt = startedAt + seconds * 1000L,
        actualSeconds = seconds,
        completed = false,
        contextRef = "",
        note = "",
    )

    /** 某天某点的毫秒时间戳，用固定时区避免 CI 机器时区不同导致结果飘 */
    private fun at(day: LocalDate, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(day, java.time.LocalTime.of(hour, minute), zone).toInstant().toEpochMilli()

    private val day: LocalDate = LocalDate.of(2025, 3, 14)

    // ── subjects ─────────────────────────────────────────────────────────

    @Test
    fun `subjects 超过 limit 时合并成其他`() {
        val records = (1..6).map { i ->
            record(i.toLong(), i.toLong(), "科目$i", i * 600, at(day, 9))
        }
        val slices = StudyBoard.subjects(records, limit = 4)
        assertEquals(5, slices.size)
        assertEquals("其他", slices.last().name)
        // byTag 按秒数降序：前 4 个是 6/5/4/3，剩下 1+2 = 3 个（各 600、1200 秒）
        val expectedRest = records
            .sortedByDescending { it.actualSeconds }
            .drop(4)
            .sumOf { it.actualSeconds }
        assertEquals(expectedRest, slices.last().seconds)
    }

    @Test
    fun `subjects 空记录返回空列表`() {
        assertTrue(StudyBoard.subjects(emptyList()).isEmpty())
    }

    @Test
    fun `subjects 取色走 colorOf 映射`() {
        val records = listOf(record(1, 7L, "高数", 600, at(day, 9)))
        val slices = StudyBoard.subjects(
            records = records,
            colorOf = { tagId -> if (tagId == 7L) 0xFF00FF00.toInt() else 0 },
        )
        assertEquals(1, slices.size)
        assertEquals(0xFF00FF00.toInt(), slices[0].colorArgb)
    }

    // ── bySlot ───────────────────────────────────────────────────────────

    @Test
    fun `bySlot 按开始时刻归属且凌晨算上午`() {
        val records = listOf(
            record(1, null, "a", 600, at(day, 9)),
            record(2, null, "b", 600, at(day, 14)),
            record(3, null, "c", 600, at(day, 21)),
            record(4, null, "d", 600, at(day, 2)),
        )
        val slots = StudyBoard.bySlot(records, zone)
        // 09:00 与 02:00 都归上午
        assertEquals(1200, slots[DaySlot.MORNING])
        assertEquals(600, slots[DaySlot.AFTERNOON])
        assertEquals(600, slots[DaySlot.EVENING])
    }

    @Test
    fun `bySlot 忽略休息段`() {
        val records = listOf(
            record(1, null, "专注", 600, at(day, 9)),
            record(2, null, "短休息", 300, at(day, 10), phase = Phase.SHORT_BREAK),
        )
        val slots = StudyBoard.bySlot(records, zone)
        assertEquals(600, slots[DaySlot.MORNING])
    }

    @Test
    fun `busiestSlot 全零返回 null`() {
        assertNull(StudyBoard.busiestSlot(emptyList(), zone))
    }

    @Test
    fun `busiestSlot 返回最长的时段`() {
        val records = listOf(
            record(1, null, "a", 600, at(day, 9)),
            record(2, null, "b", 3600, at(day, 21)),
        )
        assertEquals(DaySlot.EVENING, StudyBoard.busiestSlot(records, zone))
    }

    // ── movieQuip ────────────────────────────────────────────────────────

    @Test
    fun `movieQuip 零秒返回空串`() {
        assertEquals("", StudyBoard.movieQuip(0))
    }

    @Test
    fun `movieQuip 满一部提到 1 部`() {
        assertTrue(StudyBoard.movieQuip(558 * 60).contains("1 部"))
    }

    @Test
    fun `movieQuip 不足一部提示再攒`() {
        assertTrue(StudyBoard.movieQuip(279 * 60).contains("再攒"))
    }

    // ── bigDuration ──────────────────────────────────────────────────────

    @Test
    fun `bigDuration 四档`() {
        assertEquals("0 分钟", StudyBoard.bigDuration(0))
        assertEquals("59 分钟", StudyBoard.bigDuration(3599))
        assertEquals("1 小时", StudyBoard.bigDuration(3600))
        assertEquals("45.5 小时", StudyBoard.bigDuration(45 * 3600 + 30 * 60))
    }

    // ── percentages ──────────────────────────────────────────────────────

    @Test
    fun `percentages 三等分必须凑成 100`() {
        val p = StudyBoard.percentages(listOf(1, 1, 1))
        assertEquals(100, p.sum())
        // 不能是 33/33/33：那样加起来是 99
        assertTrue(p.contains(34))
    }

    @Test
    fun `percentages 整除时保持原值`() {
        assertEquals(listOf(40, 30, 30), StudyBoard.percentages(listOf(40, 30, 30)))
    }

    @Test
    fun `percentages 全零不崩`() {
        assertEquals(listOf(0, 0), StudyBoard.percentages(listOf(0, 0)))
        assertTrue(StudyBoard.percentages(emptyList()).isEmpty())
    }

    @Test
    fun `percentages 两项也凑成 100`() {
        val p = StudyBoard.percentages(listOf(1, 2))
        assertEquals(100, p.sum())
    }

    // ── 明细行的类型标签 ──────────────────────────────────────────────

    private fun rec(contextRef: String = "", completed: Boolean = true) = FocusRecord(
        id = 1,
        tagId = null,
        tagName = "高数",
        phase = Phase.FOCUS,
        startedAt = 0,
        endedAt = 60_000,
        actualSeconds = 60,
        completed = completed,
        contextRef = contextRef,
    )

    @Test
    fun `contextRef 命中提示音常量才算随机提示音`() {
        assertEquals(RecordKind.PROMPT, StudyBoard.recordKind(rec("prompt"), "prompt"))
        assertEquals(RecordKind.POMODORO, StudyBoard.recordKind(rec(""), "prompt"))
        // 空 contextRef 不能被当成提示音（否则番茄钟全被误标）
        assertEquals(RecordKind.POMODORO, StudyBoard.recordKind(rec(""), ""))
        assertEquals(RecordKind.POMODORO, StudyBoard.recordKind(rec("prompt"), ""))
    }

    @Test
    fun `未完成只影响标签文案不影响类型`() {
        // "中断" 是 UI 层拼在标签后面的，类型本身只有两种
        assertEquals(RecordKind.POMODORO, StudyBoard.recordKind(rec(completed = false), "prompt"))
        assertEquals(RecordKind.PROMPT, StudyBoard.recordKind(rec("prompt", completed = false), "prompt"))
    }
}
