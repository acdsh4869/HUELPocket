package com.huelpocket.app.focus

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 独立会话快照的落盘兼容性。
 *
 * `rp_standalone` 这个键里已经躺着旧版本的 JSON —— 加字段必须**只加带默认值的**，
 * 否则升级后用户的会话直接消失（表现为"我明明在跑，一更新就没了"）。
 */
class StandaloneRecordTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Test
    fun `focusSessionId 能往返序列化`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1_700_000_000_000L,
            startedAt = 1_700_000_000_000L,
            plannedSeconds = 300,
            running = true,
            focusSessionId = 7L,
        )
        val text = json.encodeToString(StandaloneSnapshot.serializer(), snapshot)
        val back = json.decodeFromString(StandaloneSnapshot.serializer(), text)
        assertEquals(7L, back.focusSessionId)
        assertEquals(300, back.plannedSeconds)
        assertTrue(back.running)
    }

    @Test
    fun `旧 JSON 没有 focusSessionId 时默认 0`() {
        // 模拟上一版写下的数据：完全没有 focusSessionId 字段
        val legacy = """
            {"owner":"STANDALONE","sessionId":1700000000000,"generationToken":1,
             "startedAt":1700000000000,"plannedSeconds":300,"pausedTotalMs":0,
             "pausedAt":0,"running":true,
             "config":{"enabled":true,"minMinutes":3,"maxMinutes":8,"soundId":"ding_dong"}}
        """.trimIndent()
        val back = json.decodeFromString(StandaloneSnapshot.serializer(), legacy)
        assertEquals(0L, back.focusSessionId)
        assertEquals(1_700_000_000_000L, back.startedAt)
        assertTrue(back.running)
    }

    @Test
    fun `暂停不推进 elapsedMs`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1L,
            startedAt = 1_000_000L,
            plannedSeconds = 300,
            running = false,
            pausedAt = 1_060_000L,
        )
        // 暂停后无论过了多久，已走的都只有 60 秒
        assertEquals(60_000L, snapshot.elapsedMs(9_999_999L))
    }

    // ── 结算口径（settleFocusRecord 用的就是它） ────────────────

    @Test
    fun `结算按实际走的秒数而不是计划时长`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1L,
            startedAt = 1_000_000L,
            plannedSeconds = 300,
            running = true,
            focusSessionId = 9L,
        )
        // 只走了 88 秒就手动停了：统计里就该是 88，不能按 300 记
        assertEquals(StandaloneSettle.Close(88), StandaloneUiFactory.settle(snapshot, 1_088_000L))
    }

    @Test
    fun `结算不能超过计划时长`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1L,
            startedAt = 1_000_000L,
            plannedSeconds = 300,
            running = true,
            focusSessionId = 9L,
        )
        // 墙钟过了 10 分钟（比如设备休眠后才发现），但本段只计划 5 分钟
        assertEquals(StandaloneSettle.Close(300), StandaloneUiFactory.settle(snapshot, 1_600_000L))
    }

    @Test
    fun `结算扣掉暂停时间`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1L,
            startedAt = 1_000_000L,
            plannedSeconds = 300,
            running = true,
            pausedTotalMs = 30_000L,
            focusSessionId = 9L,
        )
        assertEquals(StandaloneSettle.Close(70), StandaloneUiFactory.settle(snapshot, 1_100_000L))
    }

    @Test
    fun `一秒都没走完就结束时不写记录`() {
        val snapshot = StandaloneSnapshot(
            sessionId = 1L,
            startedAt = 1_000_000L,
            plannedSeconds = 300,
            running = true,
            focusSessionId = 9L,
        )
        assertEquals(StandaloneSettle.Drop, StandaloneUiFactory.settle(snapshot, 1_000_400L))
    }

    @Test
    fun `没写进统计的会话结算时什么都不做`() {
        val snapshot = StandaloneSnapshot(sessionId = 1L, startedAt = 1_000_000L, plannedSeconds = 300)
        // focusSessionId = 0 说明当时 startSession 就失败了，这里不能去 delete(0)
        assertEquals(StandaloneSettle.Drop, StandaloneUiFactory.settle(snapshot, 1_100_000L))
    }
}
