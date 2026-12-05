package com.huelpocket.app.focus

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptRestoreGuardTest {

    @Test
    fun `同一会话存在未确认启动标记时触发恢复熔断`() {
        assertTrue(
            "上次启动尚未就绪即退出时应熔断恢复",
            PromptRestoreGuard.shouldAbortRestore(planSessionId = 42L, pendingBootSessionId = 42L),
        )
    }

    @Test
    fun `启动已就绪清空标记后允许正常恢复`() {
        assertFalse(
            "pendingBootSessionId 为 0 时应正常恢复会话",
            PromptRestoreGuard.shouldAbortRestore(planSessionId = 42L, pendingBootSessionId = 0L),
        )
    }

    @Test
    fun `残留标记属于更早会话时不误伤当前会话`() {
        assertFalse(
            "不同 sessionId 的旧标记不应熔断当前会话",
            PromptRestoreGuard.shouldAbortRestore(planSessionId = 42L, pendingBootSessionId = 41L),
        )
    }

    @Test
    fun `无效会话 ID 不触发熔断`() {
        assertFalse(
            "sessionId <= 0 时不应误报熔断",
            PromptRestoreGuard.shouldAbortRestore(planSessionId = 0L, pendingBootSessionId = 0L),
        )
        assertFalse(
            "负数 sessionId 时不应误报熔断",
            PromptRestoreGuard.shouldAbortRestore(planSessionId = -1L, pendingBootSessionId = -1L),
        )
    }

    @Test
    fun `仅有 WAKE_LOCK 权限时才启用本地唤醒锁模式`() {
        assertTrue(PromptRestoreGuard.shouldUseLocalWakeMode(hasWakeLockPermission = true))
        assertFalse(PromptRestoreGuard.shouldUseLocalWakeMode(hasWakeLockPermission = false))
    }

    @Test
    fun `仅媒体按键广播交由 MediaSessionService 父类处理`() {
        assertTrue(PromptRestoreGuard.shouldDelegateToSuperOnStartCommand("android.intent.action.MEDIA_BUTTON"))
        assertFalse(PromptRestoreGuard.shouldDelegateToSuperOnStartCommand(FocusMediaService.ACTION_START))
        assertFalse(PromptRestoreGuard.shouldDelegateToSuperOnStartCommand(FocusMediaService.ACTION_STOP))
        assertFalse(PromptRestoreGuard.shouldDelegateToSuperOnStartCommand(null))
    }
}
