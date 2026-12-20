package com.huelpocket.app.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 省电白名单引导的纯逻辑单测。
 *
 * 这块没有 Android 依赖，全部能在 JVM 上跑：机型识别、该显示哪种引导、
 * 弹窗当天有没有弹过、各品牌文案是否齐全。
 */
class BatteryGuideTest {

    // ── 机型识别 ──────────────────────────────────────────────────────────

    @Test
    fun `manufacturer maps to vendor group`() {
        assertEquals(BatteryVendor.VIVO, resolveBatteryVendor("vivo"))
        assertEquals(BatteryVendor.VIVO, resolveBatteryVendor("iQOO"))
        assertEquals(BatteryVendor.XIAOMI, resolveBatteryVendor("Xiaomi"))
        assertEquals(BatteryVendor.XIAOMI, resolveBatteryVendor("Redmi"))
        assertEquals(BatteryVendor.XIAOMI, resolveBatteryVendor("POCO"))
        assertEquals(BatteryVendor.HUAWEI, resolveBatteryVendor("HUAWEI"))
        assertEquals(BatteryVendor.HUAWEI, resolveBatteryVendor("HONOR"))
        assertEquals(BatteryVendor.OPPO, resolveBatteryVendor("OPPO"))
        assertEquals(BatteryVendor.OPPO, resolveBatteryVendor("OnePlus"))
        assertEquals(BatteryVendor.OPPO, resolveBatteryVendor("realme"))
        assertEquals(BatteryVendor.SAMSUNG, resolveBatteryVendor("samsung"))
    }

    @Test
    fun `manufacturer match ignores case and surrounding blanks`() {
        assertEquals(BatteryVendor.VIVO, resolveBatteryVendor("  VIVO  "))
        assertEquals(BatteryVendor.XIAOMI, resolveBatteryVendor("xIaOmI"))
    }

    @Test
    fun `unknown or missing manufacturer falls back to generic guide`() {
        assertEquals(BatteryVendor.OTHER, resolveBatteryVendor(null))
        assertEquals(BatteryVendor.OTHER, resolveBatteryVendor(""))
        assertEquals(BatteryVendor.OTHER, resolveBatteryVendor("   "))
        assertEquals(BatteryVendor.OTHER, resolveBatteryVendor("Google"))
        assertEquals(BatteryVendor.OTHER, resolveBatteryVendor("Nothing"))
    }

    // ── 该显示哪种引导 ────────────────────────────────────────────────────

    @Test
    fun `guide is hidden while the reminder switch is off`() {
        assertEquals(
            BatteryGuideState.HIDDEN,
            resolveBatteryGuideState(reminderEnabled = false, ignoringBatteryOptimizations = false),
        )
        assertEquals(
            "已豁免但提醒关着：同样不显示",
            BatteryGuideState.HIDDEN,
            resolveBatteryGuideState(reminderEnabled = false, ignoringBatteryOptimizations = true),
        )
    }

    @Test
    fun `reminder on and not exempted asks for exemption`() {
        assertEquals(
            BatteryGuideState.NEEDS_EXEMPTION,
            resolveBatteryGuideState(reminderEnabled = true, ignoringBatteryOptimizations = false),
        )
    }

    @Test
    fun `exempted keeps the vendor steps instead of going silent`() {
        // 关键一条：厂商的后台高耗电 / 自启动读不到，豁免之后不能整块消失，
        // 否则用户会以为"已经修好了"，而 vivo 仍然继续冻结。
        assertEquals(
            BatteryGuideState.EXEMPTED_VENDOR_STEPS,
            resolveBatteryGuideState(reminderEnabled = true, ignoringBatteryOptimizations = true),
        )
    }

    // ── 弹窗节流 ──────────────────────────────────────────────────────────

    @Test
    fun `dialog keeps showing until the user has dealt with it`() {
        val today = 20_000L
        assertTrue(
            "昨天处理过，今天还要再问",
            shouldShowBatteryGuideDialog(BatteryGuideState.NEEDS_EXEMPTION, today - 1, today),
        )
        assertFalse(
            "今天已经处理过就不该再弹",
            shouldShowBatteryGuideDialog(BatteryGuideState.NEEDS_EXEMPTION, today, today),
        )
    }

    @Test
    fun `dialog shows on first launch when nothing was ever recorded`() {
        assertTrue(
            shouldShowBatteryGuideDialog(
                BatteryGuideState.NEEDS_EXEMPTION,
                lastDismissedEpochDay = Long.MIN_VALUE,
                todayEpochDay = 20_000L,
            ),
        )
    }

    @Test
    fun `dialog never shows once exempted or while the reminder is off`() {
        val today = 20_000L
        assertFalse(
            "已豁免后不应再弹窗",
            shouldShowBatteryGuideDialog(BatteryGuideState.EXEMPTED_VENDOR_STEPS, today - 1, today),
        )
        assertFalse(
            "提醒开关关闭时不应弹窗",
            shouldShowBatteryGuideDialog(BatteryGuideState.HIDDEN, Long.MIN_VALUE, today),
        )
    }

    @Test
    fun `dialog is suppressed while user is inside reminder settings screen`() {
        val today = 20_000L
        assertFalse(
            "处于上课提醒设置页内时必须抑制全局弹窗，避免重复打断与通知权限撞车",
            shouldShowBatteryGuideDialog(
                state = BatteryGuideState.NEEDS_EXEMPTION,
                lastDismissedEpochDay = Long.MIN_VALUE,
                todayEpochDay = today,
                suppressed = true,
            ),
        )
    }

    // ── 文案 ──────────────────────────────────────────────────────────────

    @Test
    fun `every vendor has a usable guide`() {
        BatteryVendor.entries.forEach { vendor ->
            val copy = batteryGuideCopy(vendor)
            assertTrue("$vendor 至少要给出一步路径", copy.steps.isNotEmpty())
            assertTrue("$vendor 标题不能为空", copy.title.isNotBlank())
            assertTrue("$vendor 说明不能为空", copy.summary.isNotBlank())
            assertTrue("$vendor 按钮不能为空", copy.actionLabel.isNotBlank())
            assertTrue("$vendor 豁免后的说明不能为空", copy.exemptedSummary.isNotBlank())
            copy.steps.forEach { step ->
                assertTrue("$vendor 的路径里必须出现应用名：$step", step.contains("口袋财大"))
            }
        }
    }

    @Test
    fun `vivo guide covers the three switches proven to matter on device`() {
        val steps = batteryGuideCopy(BatteryVendor.VIVO).steps.joinToString(" ")
        assertTrue("后台高耗电", steps.contains("后台高耗电"))
        assertTrue("自启动", steps.contains("自启动"))
        assertTrue("最近任务加锁", steps.contains("最近任务"))
    }

    @Test
    fun `generic guide tells the user to search instead of guessing a path`() {
        val steps = batteryGuideCopy(BatteryVendor.OTHER).steps.joinToString(" ")
        assertTrue(steps.contains("搜索"))
        assertTrue("未知品牌不能套用别家的菜单名", !steps.contains("后台高耗电"))
    }

    @Test
    fun `exempted copy names the vendor and does not promise delivery`() {
        val vivo = batteryGuideCopy(BatteryVendor.VIVO).exemptedSummary
        assertTrue(vivo.contains(BatteryVendor.VIVO.label))
        assertTrue("不能承诺开了就一定响", vivo.contains("仍可能"))

        val other = batteryGuideCopy(BatteryVendor.OTHER).exemptedSummary
        assertTrue("未知品牌用中性称呼", other.contains("你的手机"))
        assertFalse(other.contains(BatteryVendor.VIVO.label))
    }
}
