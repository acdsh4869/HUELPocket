package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 启动音（点「开始」立即响一声）的时间轴回归。
 *
 * 关键约束有两条，任何一条破了用户都会立刻听出来：
 * 1. 启动音**不能挤掉**计划内的提示音 —— 原有 offsets 的绝对时刻必须不变；
 * 2. 启动音**不能和第一个提示音重叠** —— 两声叠在一起听起来就是一声怪音。
 *
 * 用例沿用 [PromptTimelineTest] 的几何：提示音在 1000ms 与 3000ms，各 500ms，总长 5000ms。
 */
class PromptTimelineStartClipTest {

    private val startClip = 300L

    private val withStart = PromptTimeline(
        offsetsMs = listOf(1000L, 3000L),
        clipDurationsMs = listOf(500L, 500L),
        totalMs = 5000L,
        startClipMs = startClip,
    )

    private val withoutStart = PromptTimeline(
        offsetsMs = listOf(1000L, 3000L),
        clipDurationsMs = listOf(500L, 500L),
        totalMs = 5000L,
    )

    @Test
    fun `有启动音时条目数多一条`() {
        assertEquals(5, withoutStart.itemCount)
        assertEquals(6, withStart.itemCount)
    }

    @Test
    fun `启动音占第一条且时长就是它自己`() {
        assertEquals(startClip, withStart.itemDurationMs(0))
        // 没有启动音时，第 0 条是第一段静音
        assertEquals(1000L, withoutStart.itemDurationMs(0))
    }

    @Test
    fun `启动音之后的第一段静音被削短但不为零`() {
        // 原本 1000ms 静音，启动音吃掉 300ms，剩 700ms
        assertEquals(700L, withStart.itemDurationMs(1))
        assertEquals(500L, withStart.itemDurationMs(2))
    }

    @Test
    fun `提示音的绝对时刻不因启动音而位移`() {
        // 这是最关键的一条：启动音是「插进开头静音里」，不是「把整条时间轴往后推」
        assertEquals(1000L, startOfClipAt(withStart, 0))
        assertEquals(3000L, startOfClipAt(withStart, 1))
        assertEquals(1000L, startOfClipAt(withoutStart, 0))
        assertEquals(3000L, startOfClipAt(withoutStart, 1))
    }

    @Test
    fun `总长守恒`() {
        var sum = 0L
        for (i in 0 until withStart.itemCount) sum += withStart.itemDurationMs(i)
        assertEquals(5000L, sum)
    }

    @Test
    fun `素材条目索引与奇偶声部对应正确`() {
        // 有启动音时：0=启动音 1=静音 2=clip0 3=静音 4=clip1 5=收尾
        assertFalse(withStart.isClipItem(0))
        assertFalse(withStart.isClipItem(1))
        assertTrue(withStart.isClipItem(2))
        assertFalse(withStart.isClipItem(3))
        assertTrue(withStart.isClipItem(4))
        assertFalse(withStart.isClipItem(5))

        // clipIndex 要指回 offsets 的下标，否则第一声/第二声会错位
        assertEquals(0, withStart.clipIndexAt(2))
        assertEquals(1, withStart.clipIndexAt(4))
    }

    @Test
    fun `无启动音时素材条目索引保持原样`() {
        assertFalse(withoutStart.isClipItem(0))
        assertTrue(withoutStart.isClipItem(1))
        assertEquals(0, withoutStart.clipIndexAt(1))
        assertEquals(1, withoutStart.clipIndexAt(3))
    }

    @Test
    fun `isInsideClip 在有启动音时不会把启动音当成提示音`() {
        // 启动音区间 [0,300)：是声音，但不是「歇一下」那声，不该算 inside clip
        assertFalse(withStart.isInsideClip(100L))
        assertTrue(withStart.isInsideStartClip(100L))
        // 第一声 [1000,1500) 仍然是提示音
        assertTrue(withStart.isInsideClip(1200L))
        assertFalse(withStart.isInsideStartClip(1200L))
    }

    @Test
    fun `启动音比第一段静音长时构造即失败`() {
        // 1000ms 静音里塞 1200ms 启动音 → 会压到第一个提示音，必须在构造时就拦住
        val thrown = runCatching {
            PromptTimeline(
                offsetsMs = listOf(1000L),
                clipDurationsMs = listOf(500L),
                totalMs = 5000L,
                startClipMs = 1200L,
            )
        }.exceptionOrNull()
        assertTrue("应当抛出 IllegalArgumentException", thrown is IllegalArgumentException)
    }

    @Test
    fun `启动音正好等于第一段静音是合法的`() {
        val tl = PromptTimeline(
            offsetsMs = listOf(1000L),
            clipDurationsMs = listOf(500L),
            totalMs = 5000L,
            startClipMs = 1000L,
        )
        // 时间轴：启动音 0..1000 → 零长静音 → clip0 1000..1500 → 收尾 1500..5000
        assertEquals(1000L, tl.itemDurationMs(0))
        assertEquals(0L, tl.itemDurationMs(1))
        assertEquals(500L, tl.itemDurationMs(2))
        assertEquals(3500L, tl.itemDurationMs(3))
        // 总长守恒
        assertEquals(5000L, tl.itemStartMs(3) + tl.itemDurationMs(3))
    }

    @Test
    fun `零时长静音不进播放列表且下标要换算`() {
        // 启动音占满第一段静音时，时间轴里会出现一条 0 时长静音。
        // 它不会被加进播放列表，所以播放列表下标必须比时间轴下标小 —— 不换算就 seek 错位置。
        val tl = PromptTimeline(
            offsetsMs = listOf(1000L),
            clipDurationsMs = listOf(500L),
            totalMs = 5000L,
            startClipMs = 1000L,
        )
        // 时间轴 0(启动音) 1(零静音) 2(clip0) 3(收尾) → 播放列表 0 1 2
        assertEquals(0, tl.playlistIndexAt(0))
        assertEquals(1, tl.playlistIndexAt(1)) // 零长静音 与它后面的 clip0 共用同一个播放列表下标
        assertEquals(1, tl.playlistIndexAt(2))
        assertEquals(2, tl.playlistIndexAt(3))
    }

    @Test
    fun `无零时长条目时播放列表下标与时间轴下标一致`() {
        for (i in 0 until withStart.itemCount) {
            assertEquals(i, withStart.playlistIndexAt(i))
        }
    }

    @Test
    fun `无提示音时不插入启动音`() {
        // offsets 为空 = 本段没有提示可响，这时响一声「已启动」会误导用户
        val tl = PromptTimeline(
            offsetsMs = emptyList(),
            clipDurationsMs = emptyList(),
            totalMs = 5000L,
            startClipMs = 300L,
        )
        // 只有一条收尾静音（启动音被忽略）
        assertEquals(1, tl.itemCount)
        assertEquals(5000L, tl.itemDurationMs(0))
        assertFalse(tl.isClipItem(0))
        assertFalse(tl.isInsideStartClip(100L))
    }

    /** 第 [clipIndex] 个提示音在全局时间轴上的起点 */
    private fun startOfClipAt(tl: PromptTimeline, clipIndex: Int): Long {
        var acc = 0L
        for (i in 0 until tl.itemCount) {
            if (tl.isClipItem(i) && tl.clipIndexAt(i) == clipIndex) return acc
            acc += tl.itemDurationMs(i)
        }
        return -1L
    }
}
