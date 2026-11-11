package com.huelpocket.app.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** 轻触感：用于 tab 切换、分段选择。Android 14+ 用 SEGMENT_TICK，之前用 CLOCK_TICK。 */
fun View.tick() = performHapticFeedback(
    if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
)
