package com.huelpocket.app.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebView 池淘汰策略的纯逻辑回归。
 *
 * `selectIdleEvictionKeys` 是 `obtain`（压到 MAX_POOLED_WEBVIEWS）与 `trimIdle`
 * （后台 / 低内存）共用的唯一决策点，所以这里钉死它的三条对外承诺：
 *  1. **正在展示的 key 永不被淘汰** —— 否则前台直接白屏；
 *  2. 空闲 key 按 LRU 顺序（最旧在前）淘汰，保留最近的若干个；
 *  3. `maxRetainedIdle = 0` 返回全部空闲 key，空池返回空。
 */
class EmbeddedWebViewPoolTest {

    @Test
    fun `淘汰_从不返回正在展示的key`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b", "c"),
            attached = setOf("a", "c"),
            maxRetainedIdle = 0,
        )
        assertEquals("正在展示的 key 必须全部保留，只能淘汰空闲的 b", listOf("b"), result)
    }

    @Test
    fun `淘汰_全部都在展示时返回空`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b"),
            attached = setOf("a", "b"),
            maxRetainedIdle = 0,
        )
        assertTrue("全部 key 都在展示时不应淘汰任何实例", result.isEmpty())
    }

    @Test
    fun `淘汰_按LRU顺序从最旧的开始`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("oldest", "middle", "newest"),
            attached = emptySet(),
            maxRetainedIdle = 0,
        )
        assertEquals(
            "maxRetainedIdle = 0 时应按 LRU 顺序返回全部空闲 key",
            listOf("oldest", "middle", "newest"),
            result,
        )
    }

    @Test
    fun `淘汰_保留上限个空闲实例`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b", "c", "d"),
            attached = emptySet(),
            maxRetainedIdle = 2,
        )
        assertEquals("只保留最近的 2 个空闲实例，最旧的两个淘汰", listOf("a", "b"), result)
    }

    @Test
    fun `淘汰_空闲数不超过上限时不淘汰`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b"),
            attached = emptySet(),
            maxRetainedIdle = 2,
        )
        assertTrue("空闲实例数已达上限但未超过，不应淘汰", result.isEmpty())
    }

    @Test
    fun `淘汰_跳过展示中的key后仍按LRU保留`() {
        // 池内 a(最旧, 空闲) b(展示中) c(空闲) d(最新, 空闲)；保留 1 个空闲（d）→ 淘汰最旧的两个空闲 a、c
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b", "c", "d"),
            attached = setOf("b"),
            maxRetainedIdle = 1,
        )
        assertEquals("展示中的 b 不参与淘汰，保留最新空闲 d，淘汰最旧的两个空闲 key a、c", listOf("a", "c"), result)
    }

    @Test
    fun `淘汰_空池返回空`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = emptyList(),
            attached = emptySet(),
            maxRetainedIdle = 0,
        )
        assertTrue("空池不应产生任何淘汰 key", result.isEmpty())
    }

    @Test
    fun `淘汰_负上限按0处理`() {
        val result = EmbeddedWebViewPool.selectIdleEvictionKeys(
            lruKeys = listOf("a", "b"),
            attached = emptySet(),
            maxRetainedIdle = -5,
        )
        assertEquals("负数上限等价于 0（全部空闲回收）", listOf("a", "b"), result)
    }

    @Test
    fun `上限_常量与池容量一致`() {
        assertEquals("池上限固定为 2 个 WebView", 2, EmbeddedWebViewPool.MAX_POOLED_WEBVIEWS)
    }
}
