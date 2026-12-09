package com.huelpocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份格式的纯逻辑口径。
 *
 * 这些断言锁住的是**用户手里的文件**：字段名、去重键、合法性判断一变，
 * 已经导出的备份就会失效或翻倍。所以这里不测数据库，只测格式本身。
 */
class FocusBackupTest {

    private fun tag(name: String = "自习", archived: Boolean = false) = FocusBackupTag(
        name = name,
        colorArgb = 0xFF3366CC.toInt(),
        archived = archived,
        sortOrder = 3,
        createdAt = 1_700_000_000_000L,
    )

    private fun session(
        tagName: String = "自习",
        phase: String = "FOCUS",
        startedAt: Long = 1_700_000_000_000L,
        endedAt: Long = 1_700_001_500_000L,
        plannedSeconds: Int = 1500,
        actualSeconds: Int = 1500,
    ) = FocusBackupSession(
        tagName = tagName,
        phase = phase,
        startedAt = startedAt,
        endedAt = endedAt,
        plannedSeconds = plannedSeconds,
        actualSeconds = actualSeconds,
        completed = true,
        sequenceInDay = 2,
        note = "第三章",
        contextRef = "session:42",
    )

    private fun payload() = FocusBackupPayload(
        exportedAt = 1_700_002_000_000L,
        tags = listOf(tag(), tag("写代码", archived = true)),
        sessions = listOf(
            session(),
            session(phase = "SHORT_BREAK", startedAt = 1_700_001_600_000L),
        ),
    )

    @Test
    fun `encode then decode keeps every field`() {
        val original = payload()
        val decoded = FocusBackup.decode(FocusBackup.encode(original))

        assertEquals("导出的备份必须原样读回，标签数量不能变", original.tags, decoded.tags)
        assertEquals("导出的备份必须原样读回，记录数量不能变", original.sessions, decoded.sessions)
        assertEquals("导出时间戳必须保真", original.exportedAt, decoded.exportedAt)
        assertEquals(
            "当前版本号必须写进文件，否则以后无法兼容升级",
            FocusBackup.CURRENT_VERSION,
            decoded.version,
        )
    }

    @Test
    fun `unknown future fields are ignored`() {
        val raw = """
            {
              "version": 1,
              "exportedAt": 1700002000000,
              "futureFlag": true,
              "tags": [
                { "name": "自习", "colorArgb": 0, "futureTagField": "x" }
              ],
              "sessions": [
                {
                  "tagName": "自习",
                  "phase": "FOCUS",
                  "startedAt": 1700000000000,
                  "endedAt": 1700001500000,
                  "plannedSeconds": 1500,
                  "actualSeconds": 1500,
                  "futureSessionField": [1, 2, 3]
                }
              ]
            }
        """.trimIndent()

        val decoded = FocusBackup.decode(raw)

        assertEquals("未知的顶层字段不能让整个文件读不出来", 1, decoded.tags.size)
        assertEquals("未知的嵌套字段不能让记录读不出来", 1, decoded.sessions.size)
        assertEquals("已知字段必须照常解析", "自习", decoded.sessions[0].tagName)
        assertEquals("已知字段必须照常解析", 1500, decoded.sessions[0].actualSeconds)
    }

    @Test
    fun `corrupted json throws cleanly`() {
        val broken = listOf(
            "",
            "not json at all",
            "{ \"version\": 1, \"exportedAt\": ",
            "[1, 2, 3]",
            """{ "version": 1, "sessions": [ { "phase": "FOCUS" } ] }""",
        )
        broken.forEach { raw ->
            val thrown = runCatching { FocusBackup.decode(raw) }.exceptionOrNull()
            assertTrue(
                "损坏或缺少必填字段的 JSON 必须抛 IllegalArgumentException，实际是 $thrown",
                thrown is IllegalArgumentException,
            )
        }
    }

    @Test
    fun `decode rejects non positive version`() {
        val raw = """{ "version": 0, "exportedAt": 1700002000000 }"""
        val thrown = runCatching { FocusBackup.decode(raw) }.exceptionOrNull()
        assertTrue(
            "版本号小于 1 的文件必须被拒绝，实际是 $thrown",
            thrown is IllegalArgumentException,
        )
    }

    @Test
    fun `dedupe key normalizes phase casing`() {
        val lower = FocusBackup.dedupeKey(1_700_000_000_000L, 1500, "focus")
        val upper = FocusBackup.dedupeKey(1_700_000_000_000L, 1500, "FOCUS")
        val mixed = FocusBackup.dedupeKey(1_700_000_000_000L, 1500, "Focus")

        assertEquals("phase 大小写必须归一化，否则同一段会被导入两次", upper, lower)
        assertEquals("phase 大小写必须归一化，否则同一段会被导入两次", upper, mixed)
        assertTrue("归一化后应包含大写的段落名", upper.contains("FOCUS"))
    }

    @Test
    fun `dedupe key distinguishes started at and actual seconds`() {
        val base = FocusBackup.dedupeKey(1_700_000_000_000L, 1500, "FOCUS")
        val otherStart = FocusBackup.dedupeKey(1_700_000_060_000L, 1500, "FOCUS")
        val otherSeconds = FocusBackup.dedupeKey(1_700_000_000_000L, 900, "FOCUS")

        assertFalse("开始时刻不同必须是两条记录", base == otherStart)
        assertFalse("实际时长不同必须是两条记录", base == otherSeconds)
    }

    @Test
    fun `valid session requires finished and non negative durations`() {
        assertTrue("已收尾且时长合法的记录必须接受", FocusBackup.isValidSession(session()))

        assertFalse(
            "进行中（endedAt = 0）的记录不能恢复，否则统计里会多一条永不结束的行",
            FocusBackup.isValidSession(session(endedAt = 0L)),
        )
        assertFalse(
            "开始时刻为 0 的记录是脏数据，必须拒绝",
            FocusBackup.isValidSession(session(startedAt = 0L)),
        )
        assertFalse(
            "实际时长为负的记录必须拒绝",
            FocusBackup.isValidSession(session(actualSeconds = -1)),
        )
        assertFalse(
            "计划时长为负的记录必须拒绝",
            FocusBackup.isValidSession(session(plannedSeconds = -1)),
        )
    }

    @Test
    fun `valid session accepts zero actual seconds when ended`() {
        // 开始即放弃也是合法历史：endedAt 有值、时长 0，应当保留
        assertTrue(
            "已收尾但实际时长为 0 的记录是合法历史，必须接受",
            FocusBackup.isValidSession(session(actualSeconds = 0)),
        )
    }
}
