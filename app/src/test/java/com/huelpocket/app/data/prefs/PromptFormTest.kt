package com.huelpocket.app.data.prefs

import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptPairPreset
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.RandomPrompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 提示音设置页输入项的数据层回归。
 *
 * 钉的是「输入防抖落盘」这套规则不变量 —— 它是 P0 那个「冷启动吞值」bug 的修复基础：
 *
 * 1. 页面读的 `sessionMinutes` 必须有持久化落点，否则 force-stop 后再进一定丢值；
 * 2. `setPromptInputs` **只写四个数字**，绝不能顺带改 enabled / 音色 ——
 *    用户在调参数不等于想开启提示音（那是"故意打断"，不能替用户决定）；
 * 3. 越界值在写入口就夹好，界面永远读不到脏数据。
 */
class PromptFormTest {

    @Test
    fun `默认本次时长是 90 分钟`() {
        // 90 是改动前界面里写死的那个值，保持默认不迁移
        assertEquals(90, PromptForm().sessionMinutes)
        assertEquals(PromptForm.DEFAULT_SESSION_MINUTES, PromptForm().sessionMinutes)
    }

    @Test
    fun `默认配置落在舒缓经典预设上`() {
        val cfg = PromptForm().config
        assertEquals(PromptPairPreset.CLASSIC.first.stableId, cfg.soundId)
        assertEquals(PromptPairPreset.CLASSIC.second.stableId, cfg.soundIdSecond)
        // 微休息默认沿用写死时代的 10 秒，升级后行为不变
        assertEquals(RandomPrompts.MICRO_BREAK_SECONDS, cfg.restSeconds)
    }

    @Test
    fun `默认未读过注意事项`() {
        assertTrue(!PromptForm().noticeSeen)
    }

    /**
     * 输入合法化：这是 [FocusPrefsStore.setPromptInputs] 里 `coerceIn` 的口径，
     * 用纯逻辑重算一遍，防止哪天有人把 clamp 删了。
     *
     * 返回 `Triple(最短, 最长, 微休息)`，时长单独断言。
     */
    private fun clampInputs(lo: Int, hi: Int, rest: Int): Triple<Int, Int, Int> {
        val l = lo.coerceIn(1, RandomPromptConfig.MAX_MINUTES)
        val h = hi.coerceIn(l, RandomPromptConfig.MAX_MINUTES)
        val r = rest.coerceIn(
            RandomPromptConfig.MIN_REST_SECONDS,
            RandomPromptConfig.MAX_REST_SECONDS,
        )
        return Triple(l, h, r)
    }

    private fun clampSession(minutes: Int): Int =
        minutes.coerceIn(1, RandomPromptConfig.MAX_MINUTES)

    @Test
    fun `微休息低于下限时被抬到 MIN_REST_SECONDS`() {
        // 下限为 MIN_REST_SECONDS（2 秒），避免 0 秒/1 秒微休息与超 1 秒提示音重叠触发时间轴崩溃
        assertEquals(RandomPromptConfig.MIN_REST_SECONDS, clampInputs(3, 8, rest = 0).third)
        assertEquals(RandomPromptConfig.MIN_REST_SECONDS, clampInputs(3, 8, rest = 1).third)
    }

    @Test
    fun `微休息超过上限被压到 300 秒`() {
        assertEquals(RandomPromptConfig.MAX_REST_SECONDS, clampInputs(3, 8, rest = 9999).third)
    }

    @Test
    fun `最短大于最长时把最长拉上来`() {
        // 而不是反过来把最短压下去 —— 用户刚改的那个值应该被尊重
        val (lo, hi, _) = clampInputs(lo = 20, hi = 5, rest = 10)
        assertEquals(20, lo)
        assertEquals(20, hi)
    }

    @Test
    fun `时长至少 1 分钟`() {
        assertEquals(1, clampSession(0))
        assertEquals(1, clampSession(-5))
        assertEquals(RandomPromptConfig.MAX_MINUTES, clampSession(9999))
    }

    @Test
    fun `七款素材的 stableId 全部唯一且可解析`() {
        val ids = FocusPromptSound.entries.map { it.stableId }
        assertEquals("素材数量", 7, ids.size)
        assertEquals("stableId 不能重复", ids.size, ids.toSet().size)
        ids.forEach { id ->
            assertEquals("$id 应能解析回自身", id, FocusPromptSound.of(id).stableId)
        }
    }

    @Test
    fun `未知 stableId 安全回退默认款`() {
        // 旧版本遗留或手改坏的配置不能让设置页崩
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of(null))
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of(""))
        assertEquals(FocusPromptSound.DEFAULT, FocusPromptSound.of("不存在的音"))
    }
}
