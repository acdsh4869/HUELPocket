package com.huelpocket.app.ui.web

import android.webkit.WebViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNavigationGuardTest {

    @Test
    fun redirectLoopDetector_allowsNormalBackAndForthBrowsingForever() {
        val detector = RedirectLoopDetector(windowMs = 6_000L, threshold = 4)
        val listUrl = "https://office.chaoxing.com/front/third/apps/seat/list?deptIdEnc=abc"
        var now = 1_000L

        // 模拟用户反复「列表 → 进房间 → 返回列表」20 次，绝不能误判死循环
        repeat(20) { i ->
            assertFalse("Returning to list #$i must never trigger loop failure", detector.onPageFinished(listUrl, now))
            now += 1_200L
            assertFalse("Entering room #$i must never trigger loop failure", detector.onPageFinished("https://office.chaoxing.com/seat/$i", now))
            now += 1_200L
        }
    }

    @Test
    fun redirectLoopDetector_catchesGenuineRapidSelfLoopAndResetsCleanly() {
        val detector = RedirectLoopDetector(windowMs = 6_000L, threshold = 4)
        val loopUrl = "https://cas.huel.edu.cn/cas/login"

        assertFalse("1st hit should not fail", detector.onPageFinished(loopUrl, 1_000L))
        assertFalse("2nd hit should not fail", detector.onPageFinished(loopUrl, 1_800L))
        assertFalse("3rd hit should not fail", detector.onPageFinished(loopUrl, 2_600L))
        assertTrue("4th consecutive hit within 6s must trigger loop detection", detector.onPageFinished(loopUrl, 3_400L))

        detector.reset()
        assertFalse("After reset, 1st hit should be clean again", detector.onPageFinished(loopUrl, 3_600L))
        // 超过 6 秒窗口后不再连累计
        assertFalse("After 6s window expires, counter resets", detector.onPageFinished(loopUrl, 11_000L))
    }

    @Test
    fun classifyMainFrameError_handlesAborts302RedirectsAbandonedAndCacheMiss() {
        assertEquals(
            "ERR_ABORTED during rapid back-navigation must be ignored",
            WebMainFrameErrorAction.IGNORE,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_UNKNOWN,
                description = "net::ERR_ABORTED",
                failingUrl = "https://office.chaoxing.com/seat/select",
                currentActiveUrl = "https://office.chaoxing.com/seat/select",
                alreadyRetriedCacheMiss = false,
            ),
        )

        assertEquals(
            "Stale error for previous URL after page settled must be ignored",
            WebMainFrameErrorAction.IGNORE,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_CONNECT,
                description = "net::ERR_CONNECTION_ABORTED",
                failingUrl = "https://office.chaoxing.com/old",
                currentActiveUrl = "https://office.chaoxing.com/new",
                alreadyRetriedCacheMiss = false,
                isPageLoading = false,
            ),
        )

        assertEquals(
            "Error from URL just left via Back must be ignored even while loading previous page",
            WebMainFrameErrorAction.IGNORE,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_TIMEOUT,
                description = "net::ERR_TIMED_OUT",
                failingUrl = "https://cwcsf.huel.edu.cn/xysf/detail",
                currentActiveUrl = "https://cwcsf.huel.edu.cn/xysf/home",
                alreadyRetriedCacheMiss = false,
                isPageLoading = true,
                abandonedUrl = "https://cwcsf.huel.edu.cn/xysf/detail",
            ),
        )

        assertEquals(
            "Genuine network failure on 302-redirected destination while loading must show failure card",
            WebMainFrameErrorAction.SHOW_FAILURE,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_HOST_LOOKUP,
                description = "net::ERR_NAME_NOT_RESOLVED",
                failingUrl = "https://office.chaoxing.com/front/third/apps/seat/index",
                currentActiveUrl = "https://v1.chaoxing.com/wechatAuth/appDetail?appid=123",
                alreadyRetriedCacheMiss = false,
                isPageLoading = true,
            ),
        )

        assertEquals(
            "First ERR_CACHE_MISS on POST back-navigation should auto-reload",
            WebMainFrameErrorAction.RECOVER_BY_RELOAD,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_UNKNOWN,
                description = "net::ERR_CACHE_MISS",
                failingUrl = "https://xk.huel.edu.cn/jwglxt/query",
                currentActiveUrl = "https://xk.huel.edu.cn/jwglxt/query",
                alreadyRetriedCacheMiss = false,
            ),
        )

        assertEquals(
            "Second consecutive ERR_CACHE_MISS must fall back to failure card",
            WebMainFrameErrorAction.SHOW_FAILURE,
            classifyMainFrameError(
                errorCode = WebViewClient.ERROR_UNKNOWN,
                description = "net::ERR_CACHE_MISS",
                failingUrl = "https://xk.huel.edu.cn/jwglxt/query",
                currentActiveUrl = "https://xk.huel.edu.cn/jwglxt/query",
                alreadyRetriedCacheMiss = true,
            ),
        )
    }

    @Test
    fun shouldTreatHttpErrorAsFailure_filtersStale5xxAndCatchesActive5xx() {
        assertFalse(
            "HTTP 404 is not a 5xx server outage",
            shouldTreatHttpErrorAsFailure(
                statusCode = 404,
                failingUrl = "https://xk.huel.edu.cn/jwglxt/x",
                currentActiveUrl = "https://xk.huel.edu.cn/jwglxt/x",
                isPageLoading = true,
            ),
        )
        assertFalse(
            "Delayed HTTP 502 from abandoned back URL must not overwrite restored page",
            shouldTreatHttpErrorAsFailure(
                statusCode = 502,
                failingUrl = "https://xk.huel.edu.cn/jwglxt/slow",
                currentActiveUrl = "https://xk.huel.edu.cn/jwglxt/home",
                isPageLoading = false,
                abandonedUrl = "https://xk.huel.edu.cn/jwglxt/slow",
            ),
        )
        assertTrue(
            "Active HTTP 503 on EAS must show friendly outage card",
            shouldTreatHttpErrorAsFailure(
                statusCode = 503,
                failingUrl = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html",
                currentActiveUrl = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html",
                isPageLoading = true,
            ),
        )
    }

    @Test
    fun isTransientTransitUrl_identifiesAuthPaymentAndTicketShims() {
        assertTrue("WeChat Pay transit host must be transient", isTransientTransitUrl("https://wx.tenpay.com/cgi-bin/mmpayweb-bin/checkmweb?prepay_id=1"))
        assertTrue("Alipay transit host must be transient", isTransientTransitUrl("https://mclient.alipay.com/cashier/main"))
        assertTrue("CAS single-use ticket URL must be transient", isTransientTransitUrl("https://zhstsg-jx.5read.com/home?ticket=ST-12345-abc"))
        assertTrue("Chaoxing WeChat auth shim must be transient", isTransientTransitUrl("https://v1.chaoxing.com/wechatAuth/appDetail?appid=abc"))
        assertTrue("Chaoxing scanner shim must be transient", isTransientTransitUrl("https://office.chaoxing.com/api/wx/front/apps/reserve/scanner?redirect_uri=x"))
        assertFalse("Real seat page is not transient", isTransientTransitUrl("https://office.chaoxing.com/front/third/apps/seat/index"))
        assertFalse("Real campus pay page is not transient", isTransientTransitUrl("https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/homeMain/MainPageQfShow"))
        assertFalse("Real EAS page is not transient", isTransientTransitUrl("https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html"))
    }

    @Test
    fun resolveBackNavigationSteps_skipsCasTicketsLoginPagesAndPaymentShimsAcrossAllSites() {
        // 1. 图书馆：从座位首页返回时跳过 wechatAuth + 过期 CAS ticket + CAS 登录页 → 返回 0 直接退出
        val libraryRootHistory = listOf(
            "https://cas.huel.edu.cn/cas/login?service=xxx",
            "https://zhstsg-jx.5read.com/clogin/login?type=xxt&ticket=ST-999",
            "https://v1.chaoxing.com/wechatAuth/appDetail?appid=9f1e",
            "https://office.chaoxing.com/front/third/apps/seat/index",
        )
        assertEquals(
            "Back from library seat home should exit cleanly instead of hitting expired CAS ticket",
            0,
            resolveBackNavigationSteps(3, libraryRootHistory),
        )

        // 图书馆：从阅览室子页返回时正常退 1 步到座位首页
        val librarySubHistory = libraryRootHistory + "https://office.chaoxing.com/front/third/apps/seat/select?roomId=7"
        assertEquals(
            "Back from library room should step -1 to seat home",
            -1,
            resolveBackNavigationSteps(4, librarySubHistory),
        )

        // 2. 一卡通：已登录后从主页按返回跳过 /plat/login → 直接退出；从电费子页按返回退 1 步到主页
        val cardHistory = listOf(
            "https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5",
            "https://yktwx2.huel.edu.cn/plat/",
            "https://yktwx2.huel.edu.cn/plat/electric",
        )
        assertEquals("Back from card electric subpage steps -1 to card home", -1, resolveBackNavigationSteps(2, cardHistory))
        assertEquals("Back from card home skips /plat/login and exits cleanly", 0, resolveBackNavigationSteps(1, cardHistory))

        // 一卡通：登录流程内的「忘记密码」子页按返回应正常回到 /plat/login（绝不误跳过）
        val cardForgotHistory = listOf(
            "https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5",
            "https://yktwx2.huel.edu.cn/plat/forgetPassword",
        )
        assertEquals("Back from forgot-password subpage must return to login page", -1, resolveBackNavigationSteps(1, cardForgotHistory))

        // 3. 教务系统：自动重登后历史栈为 [login_slogin.html, index_initMenu.html, grade.html]
        val easHistory = listOf(
            "https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html",
            "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html",
            "https://xk.huel.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html",
        )
        assertEquals("Back from EAS grade page steps -1 to EAS home", -1, resolveBackNavigationSteps(2, easHistory))
        assertEquals("Back from EAS home skips login_slogin.html to avoid relogin bounce loop", 0, resolveBackNavigationSteps(1, easHistory))

        // 4. 校园缴费：支付完切回后若停在 wx.tenpay.com 中转页，按返回直接回订单详情页；若中间夹杂支付中转页也直接跨过
        val payHistory = listOf(
            "https://cas.huel.edu.cn/cas/login?service=cwcsf",
            "https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/homeMain/MainPageQfShow",
            "https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/payOrder",
            "https://wx.tenpay.com/cgi-bin/mmpayweb-bin/checkmweb?prepay_id=abc",
            "https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/payResult",
        )
        assertEquals("Back from payResult skips wx.tenpay.com (-2) to payOrder", -2, resolveBackNavigationSteps(4, payHistory))
        assertEquals("Back from wx.tenpay.com steps -1 to payOrder", -1, resolveBackNavigationSteps(3, payHistory))
        assertEquals("Back from campus pay home skips CAS and exits cleanly", 0, resolveBackNavigationSteps(1, payHistory))
    }
}
