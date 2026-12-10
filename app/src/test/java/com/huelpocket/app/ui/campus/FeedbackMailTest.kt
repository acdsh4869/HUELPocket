package com.huelpocket.app.ui.campus

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 意见反馈入口的纯逻辑回归。
 *
 * 邮箱写错一个字，用户的反馈就石沉大海；主题少了版本号，收到的邮件也无从判断
 * 对方用的是哪一版。两件事都抽成常量/纯函数，在这里钉死。
 */
class FeedbackMailTest {

    @Test
    fun feedbackEmail_isDeveloperInbox() {
        assertEquals("反馈邮箱写错了", "vin985@qq.com", FEEDBACK_EMAIL)
    }

    @Test
    fun subject_includesVersionWhenPresent() {
        assertEquals(
            "有版本号时主题应带上 v 前缀",
            "[HUELPocket 反馈] v0.17.0",
            feedbackEmailSubject("0.17.0"),
        )
    }

    @Test
    fun subject_fallsBackWithoutVersion() {
        assertEquals(
            "版本号为空时主题只保留固定前缀",
            "[HUELPocket 反馈]",
            feedbackEmailSubject(""),
        )
        assertEquals(
            "纯空白版本号同样回退",
            "[HUELPocket 反馈]",
            feedbackEmailSubject("   "),
        )
    }
}
