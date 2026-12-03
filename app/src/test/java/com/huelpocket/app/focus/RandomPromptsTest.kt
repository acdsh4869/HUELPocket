package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    // ── 微休息秒数（restSeconds）────────────────────────────────────

    @Test
    fun `微休息默认 10 秒，与旧常量一致`() {
        // 旧版本没存过这项，升级后行为必须不变
        assertEquals(10, RandomPromptConfig().restSeconds)
        assertEquals(10, RandomPrompts.MICRO_BREAK_SECONDS)
    }

    @Test
    fun `微休息从配置生效，组内间隔跟着变`() {
        val c = RandomPromptConfig(enabled = true, minMinutes = 5, maxMinutes = 5, restSeconds = 25)
        val offsets = RandomPrompts.offsets(seed = 7L, focusSeconds = 30 * 60, config = c)
        assertEquals(listOf(300, 325, 625, 650, 950, 975, 1275, 1300, 1600, 1625), offsets)
    }

    @Test
    fun `微休息秒数被归一化到 1 到 300`() {
        assertEquals(RandomPromptConfig.MIN_REST_SECONDS, RandomPromptConfig(restSeconds = 0).sanitized().restSeconds)
        assertEquals(RandomPromptConfig.MIN_REST_SECONDS, RandomPromptConfig(restSeconds = -30).sanitized().restSeconds)
        assertEquals(RandomPromptConfig.MIN_REST_SECONDS, RandomPromptConfig(restSeconds = 1).sanitized().restSeconds)
        assertEquals(300, RandomPromptConfig(restSeconds = 9999).sanitized().restSeconds)
        assertEquals(45, RandomPromptConfig(restSeconds = 45).sanitized().restSeconds)
    }

    @Test
    fun `微休息变长会少响几组但不越界`() {
        val focus = 30 * 60
        val short = RandomPrompts.offsets(1L, focus, RandomPromptConfig(minMinutes = 3, maxMinutes = 3, restSeconds = 5))
        val long = RandomPrompts.offsets(1L, focus, RandomPromptConfig(minMinutes = 3, maxMinutes = 3, restSeconds = 60))
        assertTrue("微休息越长，同样的专注时长里能放下的组数越少", long.size < short.size)
        long.forEach { at -> assertTrue("at=$at", at + RandomPrompts.PROMPT_SECONDS <= focus) }
    }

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
    fun `七款音源都能按 stableId 取回`() {
        FocusPromptSound.entries.forEach { sound ->
            assertEquals(sound, FocusPromptSound.of(sound.stableId))
        }
        // 默认是空灵；未知 / 空 / null 一律回退，绝不崩
        assertEquals(FocusPromptSound.KONGLING, FocusPromptSound.DEFAULT)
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
    fun `默认搭配是舒缓经典，且与预设常量一致`() {
        // 默认配置必须落在某个预设上，否则用户一进来就看到「自定义」很困惑
        val d = RandomPromptConfig()
        assertEquals(PromptPairPreset.CLASSIC.first.stableId, d.soundId)
        assertEquals(PromptPairPreset.CLASSIC.second.stableId, d.soundIdSecond)
        assertEquals(PromptPairPreset.CLASSIC, PromptPairPreset.of(d.soundId, d.soundIdSecond))
        // 集中常量与默认值必须一致，否则两处会打架
        assertEquals(PromptPairPreset.CLASSIC.first, RandomPrompts.FIXED_FIRST_SOUND)
        assertEquals(PromptPairPreset.CLASSIC.second, RandomPrompts.FIXED_SECOND_SOUND)
        // 七款素材一个都不能少（本轮 UI 全部可选）
        assertEquals(7, FocusPromptSound.entries.size)
    }

    @Test
    fun `预设组的两声必须音色不同`() {
        // 用户闭着眼靠音色分辨「该歇」还是「该干活」，两声相同就失去意义
        PromptPairPreset.entries.forEach { p ->
            assertTrue("${p.label} 的两声不能相同", p.first != p.second)
        }
    }

    @Test
    fun `手动改任一声后不再命中任何预设`() {
        val c = PromptPairPreset.CLASSIC
        assertEquals(c, PromptPairPreset.of(c.first.stableId, c.second.stableId))
        // 只改第一声
        assertNull(PromptPairPreset.of(FocusPromptSound.MAOPAO.stableId, c.second.stableId))
        // 只改第二声
        assertNull(PromptPairPreset.of(c.first.stableId, FocusPromptSound.FENGQIN.stableId))
    }

    @Test
    fun `旧配置的 legacy 音源 id 被映射到新素材`() {
        // 升级后不能因为老 id 不存在就崩，也不能退化成默认值
        assertNotNull(FocusPromptSound.of("ding_dong"))
        assertNotNull(FocusPromptSound.of("chime"))
        // 未知 id 才回退默认
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of("nonexistent"))
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of(null))
    }
}
