package com.huelpocket.app.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 一级 tab 横向切换方向的纯函数单测。
 *
 * 方向约定：目标在 dock 右侧 = `+1`（新页从左滑入），目标在左侧 = `-1`（新页从右滑入）；
 * 任一端不是 tab（二级页）或同一个 tab = `null`（此时交给二级页淡入淡出）。
 */
class AppNavTransitionTest {

    private val schedule = Destination.SCHEDULE.route
    private val study = Destination.STUDY.route
    private val life = Destination.LIFE.route
    private val mine = Destination.MINE.route

    @Test
    fun `moving right returns positive direction`() {
        assertEquals("课表 → 学习 应向右切换", 1, tabTransitionDirection(schedule, study))
        assertEquals("学习 → 生活 应向右切换", 1, tabTransitionDirection(study, life))
        assertEquals("生活 → 设置 应向右切换", 1, tabTransitionDirection(life, mine))
        assertEquals("课表 → 设置 跨两格也应向右切换", 1, tabTransitionDirection(schedule, mine))
    }

    @Test
    fun `moving left returns negative direction`() {
        assertEquals("设置 → 生活 应向左切换", -1, tabTransitionDirection(mine, life))
        assertEquals("生活 → 学习 应向左切换", -1, tabTransitionDirection(life, study))
        assertEquals("学习 → 课表 应向左切换", -1, tabTransitionDirection(study, schedule))
        assertEquals("设置 → 课表 跨两格也应向左切换", -1, tabTransitionDirection(mine, schedule))
    }

    @Test
    fun `same tab returns null`() {
        assertNull("课表 → 课表 不应触发 tab 切换动效", tabTransitionDirection(schedule, schedule))
        assertNull("学习 → 学习 不应触发 tab 切换动效", tabTransitionDirection(study, study))
        assertNull("生活 → 生活 不应触发 tab 切换动效", tabTransitionDirection(life, life))
        assertNull("设置 → 设置 不应触发 tab 切换动效", tabTransitionDirection(mine, mine))
    }

    @Test
    fun `secondary route endpoints return null`() {
        assertNull("从二级页进入 tab 不应走 tab 动效", tabTransitionDirection("appearance", study))
        assertNull("从 tab 进入二级页不应走 tab 动效", tabTransitionDirection(study, "focus"))
        assertNull("两个二级页之间不应走 tab 动效", tabTransitionDirection("appearance", "focus"))
        assertNull("起点为 null 应安全返回 null", tabTransitionDirection(null, study))
        assertNull("终点为 null 应安全返回 null", tabTransitionDirection(study, null))
        assertNull("两端都为 null 应安全返回 null", tabTransitionDirection(null, null))
    }
}
