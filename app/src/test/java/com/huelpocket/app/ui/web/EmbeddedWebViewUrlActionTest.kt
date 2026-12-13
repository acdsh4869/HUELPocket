package com.huelpocket.app.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内嵌 WebView 外部协议分类器 [resolveWebUrlAction] 的纯逻辑回归。
 *
 * 这个函数是 `shouldOverrideUrlLoading` 的唯一决策点，钉死它等于钉死
 * 「哪些链接留在 WebView、哪些拉起外部 App、哪些直接拦截」的对外承诺：
 *  1. http/https 与 WebView 自身协议（about/javascript/data/blob）永不走外部；
 *  2. 支付渠道（微信 H5 / 支付宝 / 云闪付）必须能拉起，失败文案依赖 appLabel；
 *  3. 微信小程序等 App 内无法打开的场景拦截并给提示；
 *  4. 未知自定义 scheme 默认拦截（一卡通 / 图书馆原有策略不退化），
 *     仅在 allowGenericExternalSchemes = true（校园缴费）时放行。
 */
class EmbeddedWebViewUrlActionTest {

    // ── WebView 内部协议 ───────────────────────────────────────────────

    @Test
    fun `http 留在 WebView`() {
        val action = resolveWebUrlAction("http://cwcsf.huel.edu.cn/xysf/", "http")
        assertEquals("http 必须交给 WebView 正常加载", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `https 留在 WebView`() {
        val action = resolveWebUrlAction("https://yktwx2.huel.edu.cn/plat/", "https")
        assertEquals("https 必须交给 WebView 正常加载", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `校园缴费 SPA hash 路由留在 WebView`() {
        val url = "https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/homeMain/MainPageQfShow"
        val action = resolveWebUrlAction(url, "https")
        assertEquals("校园缴费 hash 路由必须留在 WebView", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `about blank 留在 WebView`() {
        val action = resolveWebUrlAction("about:blank", "about")
        assertEquals("about:blank 必须交给 WebView", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `javascript 伪协议留在 WebView`() {
        val action = resolveWebUrlAction("javascript:void(0)", "javascript")
        assertEquals("javascript: 伪协议必须交给 WebView", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `data 协议留在 WebView`() {
        val action = resolveWebUrlAction("data:text/html,<h1>hi</h1>", "data")
        assertEquals("data: 协议必须交给 WebView", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `blob 协议留在 WebView`() {
        val action = resolveWebUrlAction("blob:https://cwcsf.huel.edu.cn/abc", "blob")
        assertEquals("blob: 协议必须交给 WebView", WebUrlAction.LoadInWebView, action)
    }

    @Test
    fun `scheme 为空或 null 时留在 WebView`() {
        assertEquals(
            "scheme 为 null 时应交给 WebView（由 WebView 自行判定）",
            WebUrlAction.LoadInWebView,
            resolveWebUrlAction("https://cwcsf.huel.edu.cn/", null),
        )
        assertEquals(
            "scheme 为空串时应交给 WebView（由 WebView 自行判定）",
            WebUrlAction.LoadInWebView,
            resolveWebUrlAction("https://cwcsf.huel.edu.cn/", ""),
        )
    }

    // ── 支付渠道：微信 / 支付宝 / 云闪付 ──────────────────────────────

    @Test
    fun `微信 H5 支付拉起微信并提示支付`() {
        val action = resolveWebUrlAction(
            "weixin://wap/pay?prepayid=wx123&package=1",
            "weixin",
        )
        assertEquals(
            "微信 H5 支付必须拉起微信",
            WebUrlAction.LaunchExternal(appLabel = "微信", launchToast = "正在拉起微信支付…"),
            action,
        )
    }

    @Test
    fun `微信 H5 支付路径大小写不敏感`() {
        val action = resolveWebUrlAction("weixin://WAP/PAY?prepayid=wx123", "weixin")
        assertTrue(
            "wap/pay 判定必须忽略大小写",
            action is WebUrlAction.LaunchExternal && action.appLabel == "微信",
        )
    }

    @Test
    fun `支付宝 alipays 协议拉起支付宝`() {
        val action = resolveWebUrlAction(
            "alipays://platformapi/startapp?saId=10000007",
            "alipays",
        )
        assertEquals(
            "alipays:// 必须拉起支付宝",
            WebUrlAction.LaunchExternal(appLabel = "支付宝", launchToast = "正在拉起支付宝…"),
            action,
        )
    }

    @Test
    fun `支付宝 alipay 协议拉起支付宝`() {
        val action = resolveWebUrlAction("alipay://platformapi/startapp?appId=20000067", "alipay")
        assertEquals(
            "alipay:// 必须拉起支付宝",
            WebUrlAction.LaunchExternal(appLabel = "支付宝", launchToast = "正在拉起支付宝…"),
            action,
        )
    }

    @Test
    fun `云闪付协议拉起云闪付`() {
        listOf("upwrp", "unionpay", "cloudpay", "uppaywallet").forEach { scheme ->
            val action = resolveWebUrlAction("$scheme://pay?orderId=1", scheme)
            assertEquals(
                "$scheme:// 必须拉起云闪付",
                WebUrlAction.LaunchExternal(appLabel = "云闪付"),
                action,
            )
        }
    }

    // ── 微信系：小程序 / 普通深链 ──────────────────────────────────────

    @Test
    fun `默认模式下微信普通深链被拦截`() {
        val action = resolveWebUrlAction("weixin://dl/business/?ticket=abc", "weixin")
        assertTrue(
            "默认模式下非 wap/pay 的 weixin 深链应拦截",
            action is WebUrlAction.Block,
        )
    }

    @Test
    fun `开放模式下微信普通深链拉起微信`() {
        val action = resolveWebUrlAction(
            url = "weixin://dl/business/?ticket=abc",
            scheme = "weixin",
            allowGenericExternalSchemes = true,
        )
        assertEquals(
            "开放模式下微信普通深链应拉起微信",
            WebUrlAction.LaunchExternal(appLabel = "微信", launchToast = "正在拉起微信…"),
            action,
        )
    }

    @Test
    fun `微信小程序协议被拦截并提示需在微信中打开`() {
        val action = resolveWebUrlAction("wechatMina://pages/index/index?appid=1", "wechatMina")
        assertEquals(
            "微信小程序协议必须拦截并提示在微信中打开",
            WebUrlAction.Block(toastMessage = "该应用需在微信中打开"),
            action,
        )
    }

    @Test
    fun `微信中转页在开放模式下仍被拦截`() {
        val action = resolveWebUrlAction(
            url = "wechatopen://open.weixin.qq.com/connect/oauth2",
            scheme = "wechatopen",
            allowGenericExternalSchemes = true,
        )
        assertEquals(
            "微信系中转协议即使开放模式也必须拦截",
            WebUrlAction.Block(toastMessage = "该应用需在微信中打开"),
            action,
        )
    }

    // ── intent:// 与系统处理器协议 ────────────────────────────────────

    @Test
    fun `intent 协议走 Android Intent 解析`() {
        val action = resolveWebUrlAction(
            "intent://pay#Intent;scheme=unionpay;package=com.unionpay;" +
                "S.browser_fallback_url=https%3A%2F%2Fcwcsf.huel.edu.cn%2F;end",
            "intent",
        )
        assertEquals("intent:// 必须走 parseUri 解析拉起", WebUrlAction.LaunchAndroidIntent, action)
    }

    @Test
    fun `电话与邮件拉起系统应用且无 appLabel`() {
        assertEquals(
            "tel: 应拉起拨号应用（无 appLabel，走通用失败文案）",
            WebUrlAction.LaunchExternal(appLabel = null),
            resolveWebUrlAction("tel:10086", "tel"),
        )
        assertEquals(
            "mailto: 应拉起邮件应用（无 appLabel，走通用失败文案）",
            WebUrlAction.LaunchExternal(appLabel = null),
            resolveWebUrlAction("mailto:a@b.com", "mailto"),
        )
    }

    // ── 未知自定义 scheme ─────────────────────────────────────────────

    @Test
    fun `默认模式下未知银行 scheme 静默拦截`() {
        val action = resolveWebUrlAction("ccbmobilebank://pay?orderId=1", "ccbmobilebank")
        assertEquals(
            "默认模式下未知 scheme 必须静默拦截（保持一卡通策略不退化）",
            WebUrlAction.Block(toastMessage = null),
            action,
        )
    }

    @Test
    fun `开放模式下未知银行 scheme 拉起外部应用`() {
        val action = resolveWebUrlAction(
            url = "ccbmobilebank://pay?orderId=1",
            scheme = "ccbmobilebank",
            allowGenericExternalSchemes = true,
        )
        assertEquals(
            "开放模式下未知 scheme 应交系统拉起（校园缴费多渠道收银台）",
            WebUrlAction.LaunchExternal(appLabel = null),
            action,
        )
    }

    // ── 主文档 HTTP 5xx 识别与友好错误文案 ──────────────────────────────

    @Test
    fun `HTTP 5xx 识别为服务端故障且不误伤 2xx 与 4xx`() {
        assertTrue("HTTP 500 应识别为服务端故障", isServerErrorHttpStatus(500))
        assertTrue("HTTP 502 Bad Gateway 应识别为服务端故障", isServerErrorHttpStatus(502))
        assertTrue("HTTP 503 应识别为服务端故障", isServerErrorHttpStatus(503))
        assertTrue("HTTP 504 应识别为服务端故障", isServerErrorHttpStatus(504))
        assertTrue("HTTP 599 上界应识别为服务端故障", isServerErrorHttpStatus(599))
        assertFalse("HTTP 200 不得识别为服务端故障", isServerErrorHttpStatus(200))
        assertFalse("HTTP 404 不得识别为服务端故障", isServerErrorHttpStatus(404))
        assertFalse("HTTP 499 不得识别为服务端故障", isServerErrorHttpStatus(499))
        assertFalse("HTTP 600 越界不得识别为服务端故障", isServerErrorHttpStatus(600))
    }

    @Test
    fun `命中 HTTP 502 时返回学校服务器暂时不可用文案，无 HTTP 错误时保留默认文案`() {
        val (title502, hint502) = resolveWebFailureCopy(
            httpErrorStatus = 502,
            defaultTitle = "页面加载失败",
            defaultHint = "默认提示",
        )
        assertEquals(
            "502 标题应标明学校服务器暂时不可用及状态码",
            "学校服务器暂时不可用（HTTP 502）",
            title502,
        )
        assertTrue(
            "502 说明应明确提示并非本应用异常",
            hint502.contains("并非本应用异常"),
        )

        val (defaultTitle, defaultHint) = resolveWebFailureCopy(
            httpErrorStatus = null,
            defaultTitle = "页面加载失败",
            defaultHint = "请检查网络",
        )
        assertEquals("无 HTTP 错误码时应保持默认标题", "页面加载失败", defaultTitle)
        assertEquals("无 HTTP 错误码时应保持默认说明", "请检查网络", defaultHint)
    }
}
