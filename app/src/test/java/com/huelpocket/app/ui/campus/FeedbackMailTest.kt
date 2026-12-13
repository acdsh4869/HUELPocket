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

    @Test
    fun copiedMessage_includesDeveloperInbox() {
        assertEquals(
            "复制成功提示应展示完整反馈邮箱",
            "已复制反馈邮箱：vin985@qq.com",
            feedbackEmailCopiedMessage(copied = true),
        )
        assertEquals(
            "复制失败兜底提示也应保留邮箱便于手动输入",
            "复制失败，请手动记录：vin985@qq.com",
            feedbackEmailCopiedMessage(copied = false),
        )
    }
}
