package com.huelpocket.app.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 说明文案的回归测试。
 *
 * 这些字符串本身没有逻辑，但**它们是用户唯一能看到的解释**，改错一个字都可能让用户
 * 误以为要等到「休息」才有提示音、或者以为这 10 秒是番茄钟的休息。
 * 所以把几条硬性事实钉成断言：数字、顺序、不提无关概念。
 */
class PromptCopyTest {

    @Test
    fun `原理三条按指定顺序排列`() {
        assertEquals(
            listOf("神经重放", "变比率强化", "蔡格尼克效应"),
            PROMPT_PRINCIPLES.map { it.name },
        )
    }

    @Test
    fun `每条原理都有非空说明`() {
        PROMPT_PRINCIPLES.forEach { p ->
            assertTrue("${p.name} 说明为空", p.detail.isNotBlank())
        }
    }

    @Test
    fun `使用方法恰好三步`() {
        assertEquals(3, PROMPT_USAGE_TEXT.size)
    }

    @Test
    fun `第一步写明默认间隔是 3 到 8 分钟`() {
        // 默认值改了这里必须跟着改，否则用户按文案设定会拿到意外间隔
        assertTrue(PROMPT_USAGE_TEXT[0].contains("3–8 分钟"))
    }

    @Test
    fun `第一步提到试听`() {
        assertTrue(PROMPT_USAGE_TEXT[0].contains("试听"))
    }

    @Test
    fun `第三步写明音频保障运行中再息屏`() {
        // 这条是引擎真正拿到播放器的时刻，早于此息屏可能被系统掐掉媒体链路
        assertTrue(PROMPT_USAGE_TEXT[2].contains("音频保障运行中"))
        assertTrue(PROMPT_USAGE_TEXT[2].contains("息屏"))
    }

    @Test
    fun `文案里不出现被废弃的旧说法`() {
        val all = PROMPT_PRINCIPLES.map { it.detail } + PROMPT_USAGE_TEXT
        all.forEach { line ->
            // 「两声一组」是当前实现：不再承诺单声，也不再提音源选择
            assertTrue("残留音源选择措辞: $line", !line.contains("音源"))
            assertTrue("残留单声措辞: $line", !line.contains("响一声"))
        }
    }
}
