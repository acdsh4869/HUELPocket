package com.huelpocket.app.ui.life

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PangguaiOtpTest {

    @Test
    fun `extractPangguaiOtp handles plain 4 digits and surrounding whitespace`() {
        assertEquals("2468", extractPangguaiOtp("2468"))
        assertEquals("0319", extractPangguaiOtp("  0319 \n"))
    }

    @Test
    fun `extractPangguaiOtp extracts 4 digit code from full Chinese SMS`() {
        assertEquals(
            "2468",
            extractPangguaiOtp("【胖乖生活】您的验证码为2468，请在5分钟内输入，请勿泄露给他人。"),
        )
        assertEquals(
            "9527",
            extractPangguaiOtp("验证码：9527，有效期5分钟"),
        )
    }

    @Test
    fun `extractPangguaiOtp ignores non-4-digit numbers and invalid inputs`() {
        assertNull(extractPangguaiOtp("123"))
        assertNull(extractPangguaiOtp("123456"))
        assertNull(extractPangguaiOtp("今天没有验证码"))
        assertNull(extractPangguaiOtp(""))
    }
}
