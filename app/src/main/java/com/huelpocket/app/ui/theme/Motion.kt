package com.huelpocket.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring

/** 全 App 统一的动效 token。 */
object AppMotion {
    /** 淡出、按压、小元素（毫秒） */
    const val SHORT = 150

    /** dock 显隐、元素进场（毫秒） */
    const val MEDIUM = 250

    /** 页面推入（毫秒） */
    const val LONG = 350

    const val TAB_FADE_OUT = 90
    const val TAB_FADE_IN = 210
    const val PAGE_POP = 300
    const val DOCK_EXIT = 200

    /** 课表日 / 周切换：新视图等旧视图淡出一段再进 */
    const val VIEW_SWITCH_FADE_IN_DELAY = 60

    /** 骨架占位块单程呼吸时长 */
    const val SKELETON_BREATH = 1000

    const val TAB_ENTER_SCALE = 0.96f
    const val COVERED_PAGE_ALPHA = 0.6f
    const val COVERED_PAGE_OFFSET_DIVISOR = 4
    const val DOCK_PRESSED_SCALE = 0.9f
    const val BUTTON_PRESSED_SCALE = 0.97f
    const val BUTTON_PRESSED_OVERLAY_ALPHA = 0.08f

    /** 常规曲线 */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 进场曲线（快入慢停） */
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 退场曲线（慢起快出） */
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 指示器 / 滑块：临界阻尼，不过冲，可打断 */
    fun <T> indicatorSpring(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 400f)

    /** 与 glass-ui 一致的按压弹簧 */
    fun pressSpring(): FiniteAnimationSpec<Float> =
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)
}
