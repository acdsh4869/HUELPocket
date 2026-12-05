package com.huelpocket.app.ui.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 教务 WebView「首开是否重复 loadUrl」的判定口径。
 *
 * 回归背景：进入 EasWebViewScreen 时 `LifecycleEventEffect(ON_RESUME)` 与
 * `LaunchedEffect` 会各调一次 `ensureSessionThenLoad()`。首帧 `webView.url` 仍为 null，
 * 旧实现两处都直接 `loadUrl` → 双请求、白闪、onPageFinished 竞态（内嵌 WebView 闪屏）。
 *
 * 这里锁住 [shouldDispatchEasLoad]，防止再退回「无条件 loadUrl」。
 */
class EasWebViewLoadGuardTest {

    private val target = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html"

    @Test
    fun `首次加载 webView 尚无 url 时发起加载`() {
        assertTrue(
            "首帧 webView.url == null 且未派发过 → 必须加载",
            shouldDispatchEasLoad(
                currentWebViewUrl = null,
                lastDispatchedUrl = null,
                targetUrl = target,
                sessionChanged = false,
            ),
        )
    }

    @Test
    fun `首开 ON_RESUME 与 LaunchedEffect 连续调用只派发一次`() {
        // 第一次：webView.url 仍为 null、未派发过 → 放行并记录
        val first = shouldDispatchEasLoad(
            currentWebViewUrl = null,
            lastDispatchedUrl = null,
            targetUrl = target,
            sessionChanged = false,
        )
        assertTrue("第一次调用应放行", first)

        // 第二次：webView.url 仍为 null（首帧还没回填），但已派发同一 URL → 必须挡住
        val second = shouldDispatchEasLoad(
            currentWebViewUrl = null,
            lastDispatchedUrl = target,
            targetUrl = target,
            sessionChanged = false,
        )
        assertFalse("同一目标 URL 不得二次 loadUrl（双请求/白闪根因）", second)
    }

    @Test
    fun `页面已加载且会话未变时绝不重刷`() {
        assertFalse(
            "已停在业务页且会话没换 → 不重载（保滚动位置与表单输入）",
            shouldDispatchEasLoad(
                currentWebViewUrl = target,
                lastDispatchedUrl = target,
                targetUrl = target,
                sessionChanged = false,
            ),
        )
    }

    @Test
    fun `新会话覆盖登录页时触发重刷`() {
        assertTrue(
            "会话换新且当前停在登录页 → 需要重新加载以恢复免登",
            shouldDispatchEasLoad(
                currentWebViewUrl = "https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html",
                lastDispatchedUrl = target,
                targetUrl = target,
                sessionChanged = true,
            ),
        )
    }

    @Test
    fun `会话变化但不在登录页时不重刷`() {
        assertFalse(
            "会话变化 + 已在业务页 → 不打扰用户当前页面",
            shouldDispatchEasLoad(
                currentWebViewUrl = target,
                lastDispatchedUrl = target,
                targetUrl = target,
                sessionChanged = true,
            ),
        )
    }

    @Test
    fun `登录页但会话未变时不重刷`() {
        assertFalse(
            "会话没换说明无需覆盖登录页（用户可能正在手动登录）",
            shouldDispatchEasLoad(
                currentWebViewUrl = "https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html",
                lastDispatchedUrl = target,
                targetUrl = target,
                sessionChanged = false,
            ),
        )
    }

    @Test
    fun `webView 无 url 但目标 URL 变化时重新派发`() {
        assertTrue(
            "目标 URL 切换（例如换学期入口）仍需加载",
            shouldDispatchEasLoad(
                currentWebViewUrl = null,
                lastDispatchedUrl = "https://xk.huel.edu.cn/jwglxt/other.html",
                targetUrl = target,
                sessionChanged = false,
            ),
        )
    }
}
