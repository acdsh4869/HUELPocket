package com.huelpocket.app.ui.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewHostGuardTest {

    @Test
    fun cardTokenInjectionRequiresExactHttpsHost() {
        assertTrue(
            "Official HTTPS card login URL must be accepted",
            isCardLoginUrl("https://yktwx2.huel.edu.cn/plat/login"),
        )
        assertTrue(
            "Official HTTPS card SPA hash login URL must be accepted",
            isCardLoginUrl("https://yktwx2.huel.edu.cn/app/#/plat/login"),
        )
        assertFalse(
            "Evil host with /plat/login path must be rejected",
            isCardLoginUrl("https://evil.com/plat/login"),
        )
        assertFalse(
            "Evil host spoofing card domain in query must be rejected",
            isCardLoginUrl("https://evil.com/plat/login?next=yktwx2.huel.edu.cn"),
        )
        assertFalse(
            "Cleartext HTTP card login URL must be rejected",
            isCardLoginUrl("http://yktwx2.huel.edu.cn/plat/login"),
        )
        assertFalse(
            "UserInfo @ spoofing URL must be rejected",
            isCardTrustedUrl("https://yktwx2.huel.edu.cn@evil.com/plat/home"),
        )
        assertTrue(
            "Official HTTPS card business page must be trusted",
            isCardTrustedUrl("https://yktwx2.huel.edu.cn/plat/home"),
        )
    }

    @Test
    fun easSessionGuardRequiresExactHttpsHost() {
        assertTrue(
            "Official HTTPS EAS login page must be recognized",
            isEasLoginPage("https://xk.huel.edu.cn/jwglxt/xtgl/login_slogin.html"),
        )
        assertTrue(
            "Official HTTPS EAS business page must be recognized",
            isEasJwglxtPage("https://xk.huel.edu.cn/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html"),
        )
        assertFalse(
            "Spoofed host containing xk.huel.edu.cn in query must be rejected",
            isEasJwglxtPage("https://evil.com/jwglxt/?r=xk.huel.edu.cn"),
        )
        assertFalse(
            "Cleartext HTTP EAS URL must be rejected",
            isEasJwglxtPage("http://xk.huel.edu.cn/jwglxt/index"),
        )
    }
}
