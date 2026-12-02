package com.huelpocket.app.ui.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 教务 WebView「自动重登是否会冲掉用户输入」的判定口径。
 *
 * 回归背景（红米 + 百度输入法实测）：EasWebViewScreen 原先在 onPageFinished 里
 * 无条件静默重登并 view.loadUrl(url)。beginLogin 网络往返 1–3 秒，正好落在用户
 * 开始打字之后 → 重载清空输入框、丢焦点、收起键盘，表现为「刚输入的字符突然消失」。
 *
 * 这里锁住 [shouldAutoReload] 的判定，防止再退回「无条件重载」。
 */
class WebLoginGuardTest {

    @Test
    fun `用户已在可见输入框里打字时不重载`() {
        assertFalse(
            shouldAutoReload(
                isLoginPage = true,
                sessionReloading = false,
                autoReloginTried = false,
                hasVault = true,
                hasUserInput = true,
            ),
        )
    }

    @Test
    fun `用户没输入且会话可续登时允许重载免登`() {
        assertTrue(
            shouldAutoReload(
                isLoginPage = true,
                sessionReloading = false,
                autoReloginTried = false,
                hasVault = true,
                hasUserInput = false,
            ),
        )
    }

    @Test
    fun `不是登录页时绝不重载`() {
        assertFalse(
            shouldAutoReload(
                isLoginPage = false,
                sessionReloading = false,
                autoReloginTried = false,
                hasVault = true,
                hasUserInput = false,
            ),
        )
    }

    @Test
    fun `没有可续登凭证时不重载`() {
        assertFalse(
            shouldAutoReload(
                isLoginPage = true,
                sessionReloading = false,
                autoReloginTried = false,
                hasVault = false,
                hasUserInput = false,
            ),
        )
    }

    @Test
    fun `重载进行中不重复触发`() {
        assertFalse(
            shouldAutoReload(
                isLoginPage = true,
                sessionReloading = true,
                autoReloginTried = false,
                hasVault = true,
                hasUserInput = false,
            ),
        )
    }

    @Test
    fun `本屏已尝试过自动重登则不再重载`() {
        // 密码已改 / 会话服务异常时，避免无限重载循环
        assertFalse(
            shouldAutoReload(
                isLoginPage = true,
                sessionReloading = false,
                autoReloginTried = true,
                hasVault = true,
                hasUserInput = false,
            ),
        )
    }

    /**
     * 「是否读到了用户输入」的解析口径：JS 返回 '1' = 有输入，其余（含 null/'0'）
     * 都按「无输入」处理；只有 null（WebView 未就绪）才按「有输入」保守处理。
     */
    @Test
    fun `JS 返回 1 表示有输入`() {
        assertTrue(parseTypingResult("\"1\""))
    }

    @Test
    fun `JS 返回 0 表示无输入`() {
        assertFalse(parseTypingResult("\"0\""))
    }

    @Test
    fun `JS 读取失败时保守按有输入处理`() {
        // null = WebView 未就绪/已销毁：宁可放弃本次免登，也不冲掉用户输入
        assertTrue(parseTypingResult(null))
    }

    @Test
    fun `从 Cookie 头精确提取 JSESSIONID`() {
        val header = "route=abc123; XJSESSIONID=wrong; JSESSIONID=VALID_ID_999; path=/jwglxt"
        org.junit.Assert.assertEquals("VALID_ID_999", extractCookieValue(header, "JSESSIONID"))
    }

    @Test
    fun `Cookie 头缺失或空值时返回 null`() {
        org.junit.Assert.assertNull(extractCookieValue(null, "JSESSIONID"))
        org.junit.Assert.assertNull(extractCookieValue("JSESSIONID= ; route=1", "JSESSIONID"))
        org.junit.Assert.assertNull(extractCookieValue("route=1", "JSESSIONID"))
    }

    @Test
    fun `教务业务页拿到新会话时允许采纳回 TokenStore`() {
        assertTrue(
            "业务页新会话应被采纳",
            shouldAdoptWebSession(
                url = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html",
                webSessionId = "NEW_SESSION",
                storedSessionId = "OLD_SESSION",
            ),
        )
    }

    @Test
    fun `登录页本身的未登录会话绝不采纳`() {
        assertFalse(
            "登录页会话不应覆盖已存会话",
            shouldAdoptWebSession(
                url = "https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html",
                webSessionId = "GUEST_SESSION",
                storedSessionId = "OLD_SESSION",
            ),
        )
    }

    @Test
    fun `与已存会话相同时不重复采纳`() {
        assertFalse(
            "相同会话无需重复写盘",
            shouldAdoptWebSession(
                url = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html",
                webSessionId = "SAME_SESSION",
                storedSessionId = "SAME_SESSION",
            ),
        )
    }
}
