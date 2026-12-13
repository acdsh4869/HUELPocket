package com.huelpocket.app.ui.web

import com.huelpocket.app.data.auth.CampusCredentials
import com.huelpocket.app.data.auth.resolveEffectiveCasCredentials
import com.huelpocket.app.ui.campus.AccountCenterSnapshot
import com.huelpocket.app.ui.campus.accountAvatarInitial
import com.huelpocket.app.ui.campus.buildAccountCardStatusLine
import com.huelpocket.app.ui.campus.buildAccountCenterSummary
import com.huelpocket.app.ui.campus.formatCardRemainingDuration
import com.huelpocket.app.ui.campus.formatProfileSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebView 会话 Cookie 跨更新持久化、统一凭证推导、登录页一键填入与账号中心汇总的纯逻辑单测。
 */
class WebCookieAndAutofillTest {

    // ── WebCookiePersistence ─────────────────────────────────────────────

    @Test
    fun parseCookieHeader_parses_trims_filters_empty_and_deduplicates() {
        val parsed = parseCookieHeader(" TGC=tgt-1 ; empty= ; UID=42 ; TGC=tgt-2 ; badsegment ")
        assertEquals("应去重并过滤空值，保留 2 项", 2, parsed.size)
        assertEquals("同名 Cookie 应保留最新值", "tgt-2", parsed.first { it.name == "TGC" }.value)
        assertEquals("UID 应正确解析", "42", parsed.first { it.name == "UID" }.value)
    }

    @Test
    fun parseCookieHeader_rejects_crlf_injection() {
        val parsed = parseCookieHeader("safe=ok; evil=a\r\nSet-Cookie: x=1")
        assertEquals("含换行符的非法 Cookie 应被丢弃", listOf(CookiePair("safe", "ok")), parsed)
    }

    @Test
    fun buildPersistentSetCookieHeader_formats_max_age_path_and_secure() {
        val header = buildPersistentSetCookieHeader(
            pair = CookiePair("TGC", "TGT-123"),
            path = "/cas",
            maxAgeSeconds = 3600L,
            secure = true,
        )
        assertEquals(
            "持久化 Set-Cookie 头应包含 Path、Max-Age 和 Secure",
            "TGC=TGT-123; Path=/cas; Max-Age=3600; Secure",
            header,
        )
    }

    @Test
    fun persistentCookieTargetsForUrl_matches_campus_business_pages_and_skips_login_or_external() {
        val libTargets = persistentCookieTargetsForUrl("https://v1.chaoxing.com/wechatAuth/appDetail?appid=1")
        assertTrue("图书馆落地页应包含 CAS 与超星目标", libTargets.any { it.url.contains("cas.huel.edu.cn") })
        assertTrue("图书馆落地页应包含 v1.chaoxing.com", libTargets.any { it.url.contains("v1.chaoxing.com") })

        val payTargets = persistentCookieTargetsForUrl("https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1")
        assertTrue("校园缴费落地页应包含 cwcsf 目标", payTargets.any { it.url.contains("cwcsf.huel.edu.cn") })

        assertTrue(
            "教务登录页不应持久化未登录 Cookie",
            persistentCookieTargetsForUrl("https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html").isEmpty(),
        )
        assertTrue(
            "一卡通登录页不应持久化未登录 Cookie",
            persistentCookieTargetsForUrl("https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5").isEmpty(),
        )
        assertTrue(
            "外部第三方站点绝不触碰 Cookie",
            persistentCookieTargetsForUrl("https://pay.weixin.qq.com/checkout").isEmpty(),
        )
    }

    @Test
    fun sessionCookieDetectors_recognize_chaoxing_and_cas_keys() {
        assertTrue("存在 UID 应判定为有超星会话", hasChaoxingSessionCookies("foo=1; UID=12345"))
        assertFalse("仅有无关 Cookie 不应误判超星会话", hasChaoxingSessionCookies("foo=1; theme=dark"))
        assertTrue("存在 TGC 应判定为有 CAS 会话", hasCasSessionCookies("TGC=TGT-abc"))
        assertFalse("空串不应判定为有 CAS 会话", hasCasSessionCookies(null))
    }

    @Test
    fun resolveLibraryStartUrl_prefers_seat_entry_when_session_exists() {
        val seat = "https://v1.chaoxing.com/seat"
        val cas = "https://cas.huel.edu.cn/cas/login"
        assertEquals("有会话时应直达预约页", seat, resolveLibraryStartUrl(true, seat, cas))
        assertEquals("无会话时应走 CAS 登录页", cas, resolveLibraryStartUrl(false, seat, cas))
    }

    // ── CampusCredentialVault ────────────────────────────────────────────

    @Test
    fun resolveEffectiveCasCredentials_respects_sameAsEas_flag() {
        val eas = "20230001" to "easPass"
        val own = CampusCredentials(casAccount = "20230001", casPassword = "casPass", casSameAsEas = true)
        assertEquals("开启复用时优先使用教务账密", eas, resolveEffectiveCasCredentials(own, eas))

        val separate = own.copy(casSameAsEas = false)
        assertEquals(
            "关闭复用时必须使用独立 CAS 凭证",
            "20230001" to "casPass",
            resolveEffectiveCasCredentials(separate, eas),
        )

        val separateEmpty = CampusCredentials(casSameAsEas = false)
        assertNull(
            "关闭复用且未填独立凭证时绝不擅自回退教务密码",
            resolveEffectiveCasCredentials(separateEmpty, eas),
        )
    }

    // ── WebAutofill ──────────────────────────────────────────────────────

    @Test
    fun detectAutofillSite_identifies_four_campus_login_pages() {
        assertEquals(
            "应识别正方教务登录页",
            WebAutofillSite.EAS,
            detectAutofillSite("https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html"),
        )
        assertEquals(
            "应识别学校 CAS 登录页",
            WebAutofillSite.CAS,
            detectAutofillSite("https://cas.huel.edu.cn/cas/login?service=https://zhstsg-jx.5read.com"),
        )
        assertEquals(
            "应识别一卡通官方登录页",
            WebAutofillSite.CARD,
            detectAutofillSite("https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5"),
        )
        assertEquals(
            "应识别校园缴费登录页",
            WebAutofillSite.CAMPUS_PAY,
            detectAutofillSite("https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx#/login"),
        )
        assertNull(
            "业务主页不应弹出登录一键填入",
            detectAutofillSite("https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html"),
        )
    }

    @Test
    fun maskAccount_hides_middle_characters_safely() {
        assertEquals("10 位学号应保留前 4 后 2", "2023***56", maskAccount("2023123456"))
        assertEquals("短账号应安全打码", "a***", maskAccount("abc"))
        assertEquals("空串应返回空", "", maskAccount("   "))
    }

    @Test
    fun escapeJsString_and_buildAutofillJs_escape_special_chars_and_respect_card_keyboard() {
        val raw = "a'b\"c\\d\n<script>"
        val escaped = escapeJsString(raw)
        assertFalse("转义后不应残留裸单引号", escaped.contains("(?<!\\\\)'".toRegex()))
        assertFalse("转义后不应残留裸换行", escaped.contains('\n'))
        assertFalse("转义后不应残留尖括号", escaped.contains('<'))

        val cardJs = buildAutofillJs(WebAutofillSite.CARD, "2023123456", "secret_should_not_appear")
        assertTrue("一卡通填入脚本应包含账号", cardJs.contains("2023123456"))
        assertFalse(
            "一卡通官方页使用安全键盘，脚本绝不应携带明文密码",
            cardJs.contains("secret_should_not_appear"),
        )

        val casJs = buildAutofillJs(WebAutofillSite.CAS, "2023123456", "p'w")
        assertTrue("CAS 填入脚本应正确转义密码中的单引号", casJs.contains("p\\'w"))
    }

    @Test
    fun autofillFeedbackMessage_returns_accurate_guidance() {
        assertTrue(
            "双填成功应提示核对验证码",
            autofillFeedbackMessage(WebAutofillSite.CAS, "\"u1p1\"").contains("账号和密码"),
        )
        assertTrue(
            "一卡通仅填账号应提示使用安全键盘",
            autofillFeedbackMessage(WebAutofillSite.CARD, "\"u1p0\"").contains("安全键盘"),
        )
        assertTrue(
            "未命中输入框应友好提示",
            autofillFeedbackMessage(WebAutofillSite.EAS, "\"u0p0\"").contains("尚未加载"),
        )
    }

    // ── AccountCenterSheet pure helpers ──────────────────────────────────

    @Test
    fun accountCenterSummary_and_remaining_duration_format_cleanly() {
        val snap = AccountCenterSnapshot(
            easLoggedIn = true,
            cardSessionActive = true,
            cardExpired = false,
            cardRemainingMillis = 5 * 3600_000L,
            librarySessionActive = true,
            pangguaiLoggedIn = false,
        )
        assertEquals("应统计 3 个已保活账号", 3, snap.activeAccountCount)
        assertEquals(
            "副标题应展示已保活数量",
            "已保活 3/4 项 · 统一凭证与一键填入",
            buildAccountCenterSummary(snap),
        )
        assertEquals("5 小时应格式化为约 5 小时", "约 5 小时", formatCardRemainingDuration(5 * 3600_000L))
        assertEquals("30 分钟应格式化为约 30 分钟", "约 30 分钟", formatCardRemainingDuration(30 * 60_000L))
        assertEquals("已过期应返回已过期", "已过期", formatCardRemainingDuration(0L))
    }

    @Test
    fun unifiedAccountCard_helpers_format_avatar_profile_and_status_line() {
        assertEquals("中文姓名应取姓氏首字", "韩", accountAvatarInitial("韩文奇"))
        assertNull("空白姓名应返回 null 回退图标", accountAvatarInitial("   "))
        assertEquals(
            "学院专业班级年级应以中点拼接",
            "会计学院 · 审计学 · 24审计02班 · 2024 级",
            formatProfileSubtitle("会计学院", "审计学", "24审计02班", "2024"),
        )
        assertEquals(
            "缺字段时不应出现多余分隔符",
            "会计学院 · 2024 级",
            formatProfileSubtitle("会计学院", "", null, "2024"),
        )
        val full = AccountCenterSnapshot(
            easLoggedIn = true,
            cardSessionActive = true,
            cardExpired = false,
            librarySessionActive = true,
            pangguaiLoggedIn = true,
        )
        assertEquals(
            "四项全保活时应展示 4/4 摘要",
            "已保活 4/4 项 · 凭证与免登管理",
            buildAccountCardStatusLine(full),
        )
        assertEquals(
            "零保活时应展示引导语",
            "查看一卡通 / 图书馆 / 胖乖与免登凭证",
            buildAccountCardStatusLine(AccountCenterSnapshot()),
        )
    }
}
