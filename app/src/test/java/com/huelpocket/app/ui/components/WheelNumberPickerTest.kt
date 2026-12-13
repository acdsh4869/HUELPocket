package com.huelpocket.app.ui.components

import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.ui.focus.PromptParamField
import com.huelpocket.app.ui.focus.normalizePromptParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 仿苹果滚轮的纯逻辑回归。
 *
 * 滚轮本体是像素 + 手势活，单测断言不了；但「取哪些值」「停在哪个下标」「双列怎么夹紧」
 * 「距离中心多远长什么样」这四件事一错，用户看到的就是拨不到目标值或两列互相打架，
 * 所以它们被抽成纯函数单独测。
 */
class WheelNumberPickerTest {

    // ── buildWheelValues ────────────────────────────────────────────────

    @Test
    fun buildWheelValues_with_step() {
        assertEquals("步长 5 应生成等差序列", listOf(0, 5, 10, 15), buildWheelValues(0, 15, 5))
    }

    @Test
    fun buildWheelValues_step_one_includes_both_ends() {
        assertEquals("步长 1 应首尾都含", listOf(1, 2, 3, 4), buildWheelValues(1, 4))
    }

    @Test
    fun buildWheelValues_non_positive_step_falls_back_to_one() {
        assertEquals("step=0 应按 1 处理", listOf(2, 3, 4), buildWheelValues(2, 4, 0))
        assertEquals("step=-3 应按 1 处理", listOf(2, 3, 4), buildWheelValues(2, 4, -3))
    }

    @Test
    fun buildWheelValues_max_less_than_min_returns_single_item() {
        assertEquals("max < min 时应退化为单项", listOf(7), buildWheelValues(7, 3))
        assertEquals("max == min 时应只有一项", listOf(7), buildWheelValues(7, 7))
    }

    @Test
    fun buildWheelValues_never_empty_and_ascending() {
        val values = buildWheelValues(3, 30, 2)
        assertTrue("滚轮值不能为空", values.isNotEmpty())
        assertEquals("升序序列首项应为 min", 3, values.first())
        assertTrue("升序序列末项不应超过 max", values.last() <= 30)
    }

    @Test
    fun buildWheelValues_huge_step_terminates() {
        assertEquals("超大步长不应导致死循环", listOf(1), buildWheelValues(1, 10, Int.MAX_VALUE))
    }

    // ── nearestWheelIndex ───────────────────────────────────────────────

    @Test
    fun nearestWheelIndex_exact_hit() {
        val values = buildWheelValues(1, 10)
        assertEquals("命中精确值应返回该下标", 4, nearestWheelIndex(values, 5))
    }

    @Test
    fun nearestWheelIndex_middle_value_snaps_to_nearest() {
        val values = listOf(0, 10, 20, 30)
        assertEquals("13 更接近 10", 1, nearestWheelIndex(values, 13))
        assertEquals("18 更接近 20", 2, nearestWheelIndex(values, 18))
    }

    @Test
    fun nearestWheelIndex_out_of_bounds_clamps_to_ends() {
        val values = listOf(5, 10, 15)
        assertEquals("低于下限应夹到首项", 0, nearestWheelIndex(values, Int.MIN_VALUE))
        assertEquals("高于上限应夹到末项", 2, nearestWheelIndex(values, Int.MAX_VALUE))
    }

    @Test
    fun nearestWheelIndex_empty_list_returns_zero() {
        assertEquals("空列表应返回 0", 0, nearestWheelIndex(emptyList(), 42))
    }

    // ── clampRangePair ──────────────────────────────────────────────────

    @Test
    fun clampRangePair_normal_pair_untouched() {
        assertEquals("合法区间应原样返回", 3 to 8, clampRangePair(3, 8, changedMin = true, boundsMin = 1, boundsMax = 10))
    }

    @Test
    fun clampRangePair_left_over_right_raises_right() {
        val (lo, hi) = clampRangePair(9, 4, changedMin = true, boundsMin = 1, boundsMax = 10)
        assertEquals("改左列越界时右列应被抬高", 9, lo)
        assertEquals("改左列越界时右列应被抬到左列值", 9, hi)
    }

    @Test
    fun clampRangePair_right_below_left_lowers_left() {
        val (lo, hi) = clampRangePair(9, 4, changedMin = false, boundsMin = 1, boundsMax = 10)
        assertEquals("改右列越界时左列应被拉低", 4, lo)
        assertEquals("改右列越界时右列保持不变", 4, hi)
    }

    @Test
    fun clampRangePair_out_of_bounds_is_clamped() {
        val (lo, hi) = clampRangePair(-5, 99, changedMin = true, boundsMin = 1, boundsMax = 10)
        assertEquals("左值应夹进 bounds", 1, lo)
        assertEquals("右值应夹进 bounds", 10, hi)
    }

    @Test
    fun clampRangePair_reversed_bounds_still_safe() {
        val (lo, hi) = clampRangePair(5, 5, changedMin = true, boundsMin = 10, boundsMax = 2)
        assertEquals("bounds 传反时应整理为 2..10", 5, lo)
        assertEquals("bounds 传反时右值仍应等于左值", 5, hi)
    }

    @Test
    fun clampRangePair_invariant_holds() {
        val cases = listOf(
            Triple(4, 2, true),
            Triple(4, 2, false),
            Triple(-100, 1000, true),
            Triple(1000, -100, false),
        )
        cases.forEach { (a, b, changedMin) ->
            val (lo, hi) = clampRangePair(a, b, changedMin, boundsMin = 1, boundsMax = 240)
            assertTrue("区间必须满足 lo >= 1（输入 $a,$b）", lo >= 1)
            assertTrue("区间必须满足 lo <= hi（输入 $a,$b）", lo <= hi)
            assertTrue("区间必须满足 hi <= 240（输入 $a,$b）", hi <= 240)
        }
    }

    // ── wheelItemVisuals ────────────────────────────────────────────────

    @Test
    fun wheelItemVisuals_center_is_identity() {
        val center = wheelItemVisuals(0f)
        assertEquals("中心项应满不透明", 1f, center.alpha, 0.0001f)
        assertEquals("中心项应原尺寸", 1f, center.scale, 0.0001f)
        assertEquals("中心项不应倾斜", 0f, center.rotationXDeg, 0.0001f)
    }

    @Test
    fun wheelItemVisuals_one_row_away() {
        val top = wheelItemVisuals(-1f)
        val bottom = wheelItemVisuals(1f)
        assertEquals("±1 行缩放应约为 0.86", 0.86f, top.scale, 0.02f)
        assertEquals("±1 行缩放应左右对称", top.scale, bottom.scale, 0.0001f)
        assertEquals("±1 行透明度应约为 0.48", 0.48f, top.alpha, 0.02f)
        assertEquals("±1 行透明度应上下对称", top.alpha, bottom.alpha, 0.0001f)
        assertEquals("顶部行应向上倾斜(rotationX > 0)", 22f, top.rotationXDeg, 0.5f)
        assertEquals("底部行应向下倾斜(rotationX < 0)", -22f, bottom.rotationXDeg, 0.5f)
    }

    @Test
    fun wheelItemVisuals_two_rows_away() {
        val top = wheelItemVisuals(-2f)
        val bottom = wheelItemVisuals(2f)
        assertEquals("±2 行缩放应约为 0.72", 0.72f, top.scale, 0.02f)
        assertEquals("±2 行透明度应约为 0.22", 0.22f, top.alpha, 0.02f)
        assertEquals("±2 行透明度应上下对称", top.alpha, bottom.alpha, 0.0001f)
        assertEquals("±2 行旋转应约为 44°", 44f, top.rotationXDeg, 1f)
        assertEquals("±2 行旋转方向应相反", -44f, bottom.rotationXDeg, 1f)
    }

    @Test
    fun wheelItemVisuals_far_rows_fade_to_floor() {
        listOf(2.5f, 3f, 10f, 1000f).forEach { distance ->
            val visuals = wheelItemVisuals(distance)
            assertTrue("远距离 alpha 不应低于 0.08f（d=$distance）", visuals.alpha >= 0.08f)
            assertTrue("alpha 不应超过 1f（d=$distance）", visuals.alpha <= 1f)
            assertTrue("scale 不应低于 0.5f（d=$distance）", visuals.scale >= 0.5f)
            assertTrue("scale 不应超过 1f（d=$distance）", visuals.scale <= 1f)
            assertTrue("旋转角不应超过 60°（d=$distance）", abs(visuals.rotationXDeg) <= 60f)
        }
        assertEquals("超 2.2 行后 alpha 应降到下限", 0.08f, wheelItemVisuals(3f).alpha, 0.0001f)
    }

    @Test
    fun wheelItemVisuals_monotonic_fade() {
        val near = wheelItemVisuals(0.5f)
        val far = wheelItemVisuals(1.5f)
        assertTrue("越远应越小", far.scale < near.scale)
        assertTrue("越远应越暗", far.alpha < near.alpha)
    }

    // ── normalizePromptParams ───────────────────────────────────────────

    @Test
    fun normalizePromptParams_duration_too_small_pulls_min_down() {
        val out = normalizePromptParams(
            duration = 1,
            minMinutes = 8,
            maxMinutes = 12,
            restSeconds = 10,
            changed = PromptParamField.DURATION,
        )
        assertEquals("时长下限应夹到 2 分钟", 2, out.duration)
        assertEquals("最短间隔应降到 时长-1", 1, out.minMinutes)
        assertEquals("最长间隔保持合法", 12, out.maxMinutes)
    }

    @Test
    fun normalizePromptParams_min_at_or_above_duration_raises_duration() {
        val out = normalizePromptParams(
            duration = 10,
            minMinutes = 20,
            maxMinutes = 30,
            restSeconds = 10,
            changed = PromptParamField.INTERVAL,
        )
        assertEquals("时长应被抬到 最短+1", 21, out.duration)
        assertEquals("最短间隔保持", 20, out.minMinutes)
        assertEquals("最长间隔保持", 30, out.maxMinutes)
    }

    @Test
    fun normalizePromptParams_interval_min_capped_below_max_minutes() {
        val out = normalizePromptParams(
            duration = RandomPromptConfig.MAX_MINUTES,
            minMinutes = RandomPromptConfig.MAX_MINUTES,
            maxMinutes = RandomPromptConfig.MAX_MINUTES,
            restSeconds = 10,
            changed = PromptParamField.INTERVAL,
        )
        assertEquals("最短间隔上限应留 1 分钟给时长", RandomPromptConfig.MAX_MINUTES - 1, out.minMinutes)
        assertEquals("最长间隔可到上限", RandomPromptConfig.MAX_MINUTES, out.maxMinutes)
        assertTrue(
            "必须始终留得下一个间隔",
            out.duration >= out.minMinutes + 1,
        )
        assertTrue("时长不应越过上限", out.duration <= RandomPromptConfig.MAX_MINUTES)
    }

    @Test
    fun normalizePromptParams_rest_is_clamped() {
        val low = normalizePromptParams(
            duration = 60,
            minMinutes = 5,
            maxMinutes = 10,
            restSeconds = 0,
            changed = PromptParamField.REST,
        )
        assertEquals("微休息下限应夹到 2 秒", RandomPromptConfig.MIN_REST_SECONDS, low.restSeconds)

        val high = normalizePromptParams(
            duration = 60,
            minMinutes = 5,
            maxMinutes = 10,
            restSeconds = 9999,
            changed = PromptParamField.REST,
        )
        assertEquals("微休息上限应夹到 300 秒", RandomPromptConfig.MAX_REST_SECONDS, high.restSeconds)
    }

    @Test
    fun normalizePromptParams_dirty_range_is_repaired() {
        val out = normalizePromptParams(
            duration = 90,
            minMinutes = 40,
            maxMinutes = 10,
            restSeconds = 10,
            changed = PromptParamField.INTERVAL,
        )
        assertTrue("倒挂的区间应被修成 lo <= hi", out.minMinutes <= out.maxMinutes)
        assertTrue("仍然要留得下一个间隔", out.duration >= out.minMinutes + 1)
    }

    @Test
    fun normalizePromptParams_is_idempotent_on_valid_input() {
        val first = normalizePromptParams(
            duration = 60,
            minMinutes = 5,
            maxMinutes = 12,
            restSeconds = 10,
            changed = PromptParamField.DURATION,
        )
        val second = normalizePromptParams(
            duration = first.duration,
            minMinutes = first.minMinutes,
            maxMinutes = first.maxMinutes,
            restSeconds = first.restSeconds,
            changed = PromptParamField.DURATION,
        )
        assertEquals("合法输入再整理应不变（时长）", first.duration, second.duration)
        assertEquals("合法输入再整理应不变（最短）", first.minMinutes, second.minMinutes)
        assertEquals("合法输入再整理应不变（最长）", first.maxMinutes, second.maxMinutes)
        assertEquals("合法输入再整理应不变（微休息）", first.restSeconds, second.restSeconds)
    }

    private fun abs(value: Float): Float = if (value < 0f) -value else value
}
