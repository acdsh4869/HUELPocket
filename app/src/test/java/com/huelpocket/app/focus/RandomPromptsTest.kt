package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 随机提示纯逻辑的回归。
 *
 * 钉的是对外承诺：同一 seed 必须重算出同一条序列（否则进程恢复就会提前/重复/漏响），
 * 末尾提示不越界，以及媒体链路与闹钟链路的去重规则。
 */
class RandomPromptsTest {

    private val cfg = RandomPromptConfig(enabled = true, minMinutes = 3, maxMinutes = 8)

    // ── 可复现性 ────────────────────────────────────────────────────────

    @Test
    fun `固定 seed 可重建同一序列`() {
        val a = RandomPrompts.offsets(seed = 42L, focusSeconds = 90 * 60, config = cfg)
        val b = RandomPrompts.offsets(seed = 42L, focusSeconds = 90 * 60, config = cfg)
        assertEquals(a, b)
        assertTrue(a.isNotEmpty())
        // 换个 seed 就该是另一条节奏
        assertTrue(a != RandomPrompts.offsets(43L, 90 * 60, cfg))
    }

    @Test
    fun `组间隔落在 min 到 max 闭区间，组内固定 10 秒`() {
        val offsets = RandomPrompts.offsets(seed = 42L, focusSeconds = 2 * 60 * 60, config = cfg)
        assertTrue("至少要有两组", offsets.size >= 4)
        assertEquals("offset 必须成对", 0, offsets.size % 2)
        // 组内：第二声 = 第一声 + 10 秒
        for (i in offsets.indices step 2) {
            assertEquals("第 ${i / 2} 组组内间隔", 10, offsets[i + 1] - offsets[i])
        }
        // 组间：下一组第一声 - 上一组第二声
        for (i in 2 until offsets.size step 2) {
            val gap = offsets[i] - offsets[i - 1]
            assertTrue("gap=$gap", gap in 3 * 60..8 * 60)
        }
    }

    @Test
    fun `min 等于 max 时是固定间隔`() {
        val offsets = RandomPrompts.offsets(
            seed = 7L,
            focusSeconds = 30 * 60,
            config = RandomPromptConfig(minMinutes = 5, maxMinutes = 5),
        )
        // 每组：第一声、10 秒后第二声；下一组在上一组第二声之后 300 秒
        assertEquals(
            listOf(300, 310, 610, 620, 920, 930, 1230, 1240, 1540, 1550),
            offsets,
        )
    }

    // ── 边界与脏配置 ────────────────────────────────────────────────────

    @Test
    fun `末尾提示连同音长不越过专注结束`() {
        val offsets = RandomPrompts.offsets(seed = 123L, focusSeconds = 25 * 60, config = cfg)
        offsets.forEach { at ->
            assertTrue("at=$at", at + RandomPrompts.PROMPT_SECONDS <= 25 * 60)
        }
    }

    @Test
    fun `最后一声连同音长不越过专注结束`() {
        val focus = 10 * 60
        val offsets = RandomPrompts.offsets(seed = 3L, focusSeconds = focus, config = cfg)
        assertTrue(offsets.isNotEmpty())
        val last = offsets.last()
        assertTrue("last=$last", last + RandomPrompts.PROMPT_SECONDS <= focus)
        // 倒数第二个是第一声，它后面还有 10 秒微休息
        assertTrue(offsets[offsets.size - 2] + RandomPrompts.MICRO_BREAK_SECONDS <= last)
    }

    @Test
    fun `专注短到放不下就一条都没有`() {
        // 最短间隔 3 分钟 + 提示音 2 秒 > 180 秒专注时长
        assertEquals(emptyList<Int>(), RandomPrompts.offsets(1L, 180, cfg))
        assertEquals(emptyList<Int>(), RandomPrompts.offsets(1L, 0, cfg))
    }

    @Test
    fun `非法配置先归一化不抛异常`() {
        val dirty = RandomPromptConfig(enabled = true, minMinutes = 0, maxMinutes = -5)
        val clean = dirty.sanitized()
        assertEquals(1, clean.minMinutes)
        assertTrue(clean.valid)
        // min > max 时把 max 抬到 min，而不是反过来把下限压没
        assertEquals(9, RandomPromptConfig(minMinutes = 9, maxMinutes = 2).sanitized().maxMinutes)
        val offsets = RandomPrompts.offsets(5L, 25 * 60, dirty)
        assertTrue(offsets.isNotEmpty())
    }

    // ── 暂停 / 恢复 / 加时 ─────────────────────────────────────────────

    @Test
    fun `音轨偏移与墙钟同一口径`() {
        assertEquals(0, RandomPrompts.trackOffsetSeconds(-10))
        assertEquals(600, RandomPrompts.trackOffsetSeconds(600))
    }

    @Test
    fun `恢复后从到点之后继续不重放旧提示`() {
        val offsets = listOf(180, 420, 900, 1200)
        assertEquals(2, RandomPrompts.firstPendingIndex(offsets, elapsedSeconds = 500))
        assertEquals(0, RandomPrompts.firstPendingIndex(offsets, elapsedSeconds = 0))
        assertEquals(4, RandomPrompts.firstPendingIndex(offsets, elapsedSeconds = 5000))
    }

    @Test
    fun `加时重建后旧计划的结算键失效`() {
        val before = RandomPrompts.settlementKey(sessionId = 9L, generationToken = 1)
        val after = RandomPrompts.settlementKey(sessionId = 9L, generationToken = 2)
        assertFalse(before == after)
        val settled = mutableSetOf(before)
        // 加时把 token 推进了，旧闹钟回来时不该被当成"已结算"吞掉，也不该重复结算
        assertTrue(RandomPrompts.shouldSettle(settled, after))
        assertFalse(RandomPrompts.shouldSettle(settled, before))
    }

    // ── 阶段结束幂等 ────────────────────────────────────────────────────

    @Test
    fun `同一段同一代只结算一次`() {
        val key = RandomPrompts.settlementKey(3L, 0)
        val settled = HashSet<String>()
        assertTrue(RandomPrompts.shouldSettle(settled, key))
        settled += key
        // ticker、音轨播完、AlarmReceiver 三条路都调进来，只有第一次为真
        assertFalse(RandomPrompts.shouldSettle(settled, key))
        assertFalse(RandomPrompts.shouldSettle(settled, key))
    }

    // ── 闹钟与媒体去重 ──────────────────────────────────────────────────

    private fun plan(offsets: List<Int>, index: Int = 0) = PromptPlan(
        sessionId = 1L,
        seed = 1L,
        config = cfg,
        focusSeconds = 90 * 60,
        offsetsSeconds = offsets,
        nextPromptIndex = index,
    )

    @Test
    fun `媒体在播时闹钟只推进不重复发声`() {
        val p = plan(listOf(180, 420))
        val media = RandomPrompts.consumeDue(p, elapsedSeconds = 200, mediaPlaying = true)
        assertEquals(1, media.plan.nextPromptIndex)
        assertFalse(media.soundNow)

        // 闹钟随后投递过来：同一个提示已被消费，绝不再响一次
        val alarm = RandomPrompts.consumeDue(media.plan, elapsedSeconds = 205, mediaPlaying = false)
        assertFalse(alarm.soundNow)
        assertEquals(1, alarm.plan.nextPromptIndex)
    }

    @Test
    fun `媒体没起来时兜底补响且只补一条`() {
        // 进程死了很久，醒来发现 3 条都到点：只补最近的一条，其余算跳过
        val p = plan(listOf(180, 420, 900))
        val out = RandomPrompts.consumeDue(p, elapsedSeconds = 950, mediaPlaying = false)
        assertTrue(out.soundNow)
        assertEquals(3, out.plan.nextPromptIndex)
        assertEquals(2, out.skipped)
    }

    @Test
    fun `迟得过期的提示明确跳过`() {
        val p = plan(listOf(180))
        val out = RandomPrompts.consumeDue(
            p,
            elapsedSeconds = 180 + RandomPrompts.STALE_SECONDS + 60,
            mediaPlaying = false,
        )
        assertFalse(out.soundNow)
        assertEquals(1, out.plan.nextPromptIndex)
        assertEquals(1, out.skipped)
    }

    @Test
    fun `还没到点时什么都不动`() {
        val p = plan(listOf(600, 1200))
        val out = RandomPrompts.consumeDue(p, elapsedSeconds = 100, mediaPlaying = false)
        assertEquals(p, out.plan)
        assertFalse(out.soundNow)
        assertEquals(0, out.skipped)
    }

    // ── 音源选择 ────────────────────────────────────────────────────────

    @Test
    fun `五款音源都能按 stableId 取回`() {
        FocusPromptSound.entries.forEach { sound ->
            assertEquals(sound, FocusPromptSound.of(sound.stableId))
        }
        // 默认是柔和双铃；未知 / 空 / 旧版本遗留 id 一律回退，绝不崩
        assertEquals(FocusPromptSound.DING_DONG, FocusPromptSound.DEFAULT)
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of("no_such_sound"))
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of(""))
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of(null))
    }

    @Test
    fun `配置里的音源 id 随对象一起保留`() {
        val picked = cfg.copy(soundId = "chime", soundIdSecond = "message_4")
        assertEquals("chime", picked.soundId)
        assertEquals("message_4", picked.soundIdSecond)
        // sanitized 只夹间隔，不动音源
        assertEquals("chime", picked.sanitized().soundId)
        assertEquals("message_4", picked.sanitized().soundIdSecond)
        // 计划拷贝保留配置（恢复/兜底重建靠它保持同一组声音）
        val p = PromptPlan(
            sessionId = 1L,
            seed = 1L,
            config = picked,
            focusSeconds = 90 * 60,
            offsetsSeconds = listOf(120, 130),
        )
        assertEquals(picked, p.config)
    }

    @Test
    fun `本轮固定低音单铃配清亮 Chime`() {
        // 默认配置就是双声配对：第一声低沉、第二声清亮
        val d = RandomPromptConfig()
        assertEquals(FocusPromptSound.LOW_DING.stableId, d.soundId)
        assertEquals(FocusPromptSound.CHIME.stableId, d.soundIdSecond)
        // 集中常量与默认值必须一致，否则后期放开时会两处打架
        assertEquals(FocusPromptSound.LOW_DING, RandomPrompts.FIXED_FIRST_SOUND)
        assertEquals(FocusPromptSound.CHIME, RandomPrompts.FIXED_SECOND_SOUND)
        // 五款素材一个都不能少（本轮不选，但不能删）
        assertEquals(5, FocusPromptSound.entries.size)
    }
}
