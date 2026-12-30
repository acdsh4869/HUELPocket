package com.huelpocket.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ScenePermissionDialog 的纯逻辑回归。
 *
 * 弹窗本体是像素活，没法在单测里断言；但「什么状态说什么话」和「该不该弹」这两件事
 * 一旦写错，用户会直接看到「点了没反应」的按钮 —— 所以它们被抽成纯函数单独测。
 */
class ScenePermissionDialogTest {

    // ── resolveScenePermissionCopy：6 个分支 ────────────────────────────

    @Test
    fun camera_firstTime_asksToEnable() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.CAMERA,
            permanentlyDenied = false,
        )
        assertEquals("相机首次申请标题错误", "需要相机权限", copy.title)
        assertEquals("相机首次申请说明错误", "用于图书馆扫码占座/签到与快速扫码洗衣", copy.description)
        assertEquals("相机首次申请取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("相机首次申请确认文案错误", "去开启", copy.confirmLabel)
    }

    @Test
    fun camera_permanentlyDenied_pointsToSettings() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.CAMERA,
            permanentlyDenied = true,
        )
        assertEquals("相机永久拒绝标题错误", "需要相机权限", copy.title)
        assertEquals("相机永久拒绝说明错误", "请在系统设置中开启相机权限", copy.description)
        assertEquals("相机永久拒绝取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("相机永久拒绝确认文案错误", "去设置", copy.confirmLabel)
    }

    @Test
    fun camera_notificationOnlyFlagDoesNotLeakIntoCameraScene() {
        // notificationOnly 只对闹钟场景有意义；相机场景传进来也必须被忽略
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.CAMERA,
            permanentlyDenied = false,
            notificationOnly = true,
        )
        assertEquals("相机场景不应受 notificationOnly 影响", "需要相机权限", copy.title)
        assertEquals("相机场景确认文案不应受 notificationOnly 影响", "去开启", copy.confirmLabel)
    }

    @Test
    fun alarm_firstTime_asksForExactAlarm() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.ALARM,
            permanentlyDenied = false,
        )
        assertEquals("精准闹钟首次申请标题错误", "需要精准闹钟", copy.title)
        assertEquals("精准闹钟首次申请说明错误", "确保番茄钟与提示音准时响铃", copy.description)
        assertEquals("精准闹钟首次申请取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("精准闹钟首次申请确认文案错误", "去开启", copy.confirmLabel)
    }

    @Test
    fun alarm_permanentlyDenied_pointsToSettings() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.ALARM,
            permanentlyDenied = true,
        )
        assertEquals("精准闹钟永久拒绝标题错误", "需要精准闹钟", copy.title)
        assertEquals("精准闹钟永久拒绝说明错误", "请在系统设置中允许精准闹钟", copy.description)
        assertEquals("精准闹钟永久拒绝取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("精准闹钟永久拒绝确认文案错误", "去设置", copy.confirmLabel)
    }

    @Test
    fun alarm_notificationOnly_asksForNotifications() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.ALARM,
            permanentlyDenied = false,
            notificationOnly = true,
        )
        assertEquals("通知权限首次申请标题错误", "需要通知权限", copy.title)
        assertEquals(
            "通知权限首次申请说明错误",
            "用于在状态栏显示计时与响铃提醒",
            copy.description,
        )
        assertEquals("通知权限首次申请取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("通知权限首次申请确认文案错误", "去开启", copy.confirmLabel)
    }

    @Test
    fun alarm_notificationOnlyPermanentlyDenied_pointsToSettings() {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.ALARM,
            permanentlyDenied = true,
            notificationOnly = true,
        )
        assertEquals("通知权限永久拒绝标题错误", "需要通知权限", copy.title)
        assertEquals(
            "通知权限永久拒绝说明错误",
            "请在系统设置中开启通知权限",
            copy.description,
        )
        assertEquals("通知权限永久拒绝取消文案错误", "暂不", copy.cancelLabel)
        assertEquals("通知权限永久拒绝确认文案错误", "去设置", copy.confirmLabel)
    }

    // ── isPermissionPermanentlyDenied ──────────────────────────────────

    @Test
    fun permanentlyDenied_trueOnlyWhenAskedAndNoRationale() {
        assertTrue(
            "问过 + 系统不再给理由框 + 未授权 = 永久拒绝",
            isPermissionPermanentlyDenied(
                askedBefore = true,
                shouldShowRationale = false,
                granted = false,
            ),
        )
    }

    @Test
    fun permanentlyDenied_falseBeforeFirstAsk() {
        // 第一次申请时 shouldShowRationale 同样是 false，但系统还会弹框 —— 不能判成永久拒绝
        assertFalse(
            "没问过就不是永久拒绝",
            isPermissionPermanentlyDenied(
                askedBefore = false,
                shouldShowRationale = false,
                granted = false,
            ),
        )
    }

    @Test
    fun permanentlyDenied_falseWhileRationaleAvailable() {
        assertFalse(
            "系统还愿意解释就不是永久拒绝",
            isPermissionPermanentlyDenied(
                askedBefore = true,
                shouldShowRationale = true,
                granted = false,
            ),
        )
    }

    @Test
    fun permanentlyDenied_falseWhenGranted() {
        assertFalse(
            "已授权就不是永久拒绝",
            isPermissionPermanentlyDenied(
                askedBefore = true,
                shouldShowRationale = false,
                granted = true,
            ),
        )
    }

    // ── shouldShowSceneStatusDot：右上角状态圆点只在相机场景出现 ──────

    @Test
    fun statusDot_shownForCameraScene() {
        assertTrue(
            "相机弹窗应显示右上角状态圆点",
            shouldShowSceneStatusDot(PermissionScene.CAMERA),
        )
    }

    @Test
    fun statusDot_hiddenForAlarmScene() {
        assertFalse(
            "闹钟弹窗不应显示右上角状态圆点",
            shouldShowSceneStatusDot(PermissionScene.ALARM),
        )
    }

    // ── resolveAlarmGateAction ─────────────────────────────────────────

    @Test
    fun alarmGate_proceedsWhenAllPermissionsGranted() {
        assertEquals(
            "权限齐全应直接放行",
            AlarmGateAction.PROCEED,
            resolveAlarmGateAction(
                hasNotification = true,
                canExactAlarm = true,
                skippedThisSession = false,
            ),
        )
    }

    @Test
    fun alarmGate_requestsExactAlarmFirst() {
        assertEquals(
            "缺精准闹钟优先申请精准闹钟",
            AlarmGateAction.REQUEST_EXACT_ALARM,
            resolveAlarmGateAction(
                hasNotification = true,
                canExactAlarm = false,
                skippedThisSession = false,
            ),
        )
        assertEquals(
            "两者都缺时也先申请精准闹钟",
            AlarmGateAction.REQUEST_EXACT_ALARM,
            resolveAlarmGateAction(
                hasNotification = false,
                canExactAlarm = false,
                skippedThisSession = false,
            ),
        )
    }

    @Test
    fun alarmGate_requestsNotificationOnlyWhenExactAlarmAlreadyGranted() {
        assertEquals(
            "精准闹钟已给、只缺通知时应走通知分支",
            AlarmGateAction.REQUEST_NOTIFICATION_ONLY,
            resolveAlarmGateAction(
                hasNotification = false,
                canExactAlarm = true,
                skippedThisSession = false,
            ),
        )
    }

    @Test
    fun alarmGate_skippedSessionNeverBlocks() {
        assertEquals(
            "点过暂不后本次会话不再拦截（即使两者都缺）",
            AlarmGateAction.PROCEED,
            resolveAlarmGateAction(
                hasNotification = false,
                canExactAlarm = false,
                skippedThisSession = true,
            ),
        )
        assertEquals(
            "点过暂不后本次会话不再拦截（只缺通知）",
            AlarmGateAction.PROCEED,
            resolveAlarmGateAction(
                hasNotification = false,
                canExactAlarm = true,
                skippedThisSession = true,
            ),
        )
    }
}
