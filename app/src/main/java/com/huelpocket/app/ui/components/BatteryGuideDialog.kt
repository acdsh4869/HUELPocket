package com.huelpocket.app.ui.components

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.reminder.BatteryGuideState
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.reminder.batteryGuideCopy
import com.huelpocket.app.reminder.resolveBatteryGuideState
import com.huelpocket.app.reminder.resolveBatteryVendor
import com.huelpocket.app.reminder.shouldShowBatteryGuideDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

/**
 * 抑制根部省电引导弹窗的计数门禁：
 * 当用户正停留在「上课提醒」设置页（页面内已有完整内嵌提示与厂商步骤）时进入抑制态，
 * 避免用户刚打开开关就弹出重复的全局 AlertDialog 或与通知权限弹窗撞车。
 */
internal object BatteryGuideSuppression {
    private val _depth = MutableStateFlow(0)
    val depth: StateFlow<Int> = _depth

    fun enter() {
        _depth.update { it + 1 }
    }

    fun exit() {
        _depth.update { (it - 1).coerceAtLeast(0) }
    }
}

/**
 * 「上课提醒可能收不到」的主动弹窗。
 *
 * 出现条件只有一条：用户开了上课提醒、且本应用**没进**系统电池优化白名单。
 * 真机取证过 —— 闹钟排得上、权限全正常，但进程被冻结后到点叫不醒 App，通知一条都没发出去。
 *
 * 一天最多弹一次（[BatteryGuidePrefs]）：用户点「暂不」后当天不再打扰，第二天开 App 还会再提醒。
 * 已经豁免之后不再弹，只在设置页留一条折叠的厂商步骤 —— 厂商那几项公开 API 读不到，
 * 不能让用户以为"开了电池优化就一定好"。
 */
@Composable
fun BatteryGuideHost(uiPrefs: UiPrefs) {
    val context = LocalContext.current
    val suppressDepth by BatteryGuideSuppression.depth.collectAsStateWithLifecycle()
    val suppressed = suppressDepth > 0

    // 用户很可能点「去电池优化设置」跳到系统、授权完再切回来，或进程后台保活跨天再切回前台：
    // 两者都必须在 ON_RESUME 时刷新，否则状态或 today 会停在旧值。
    var ignoring by remember {
        mutableStateOf(ReminderNotifications.isIgnoringBatteryOptimizations(context))
    }
    var today by remember {
        mutableLongStateOf(LocalDate.now().toEpochDay())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoring = ReminderNotifications.isIgnoringBatteryOptimizations(context)
        today = LocalDate.now().toEpochDay()
    }

    val state = resolveBatteryGuideState(
        reminderEnabled = uiPrefs.classReminderEnabled,
        ignoringBatteryOptimizations = ignoring,
    )
    var dialogOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state, today, suppressed) {
        if (state != BatteryGuideState.NEEDS_EXEMPTION || suppressed) {
            // 刚授权回来 / 刚把提醒关掉 / 正处在提醒设置页内：收掉全局弹窗
            dialogOpen = false
            return@LaunchedEffect
        }
        if (shouldShowBatteryGuideDialog(state, BatteryGuidePrefs.lastDismissedEpochDay(context), today, suppressed)) {
            // 这里**刻意不记账**：弹窗可能刚显示就被状态变化收掉（用户正好在系统里加了白名单），
            // 那种情况下用户根本没看见，不能把当天唯一一次额度白白用掉。
            dialogOpen = true
        }
    }

    if (dialogOpen) {
        val copy = batteryGuideCopy(resolveBatteryVendor(Build.MANUFACTURER))
        BatteryGuideDialog(
            title = copy.title,
            summary = copy.summary,
            steps = copy.steps,
            actionLabel = copy.actionLabel,
            onDismiss = {
                BatteryGuidePrefs.markDismissedToday(context, today)
                dialogOpen = false
            },
            onConfirm = {
                val opened = ReminderNotifications.openBatteryOptimizationSettings(context)
                if (opened) {
                    BatteryGuidePrefs.markDismissedToday(context, today)
                    dialogOpen = false
                } else {
                    Toast.makeText(
                        context,
                        "无法自动打开系统设置，请按上方步骤手动前往设置",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}

/**
 * 引导弹窗本体。
 *
 * 没用 [ScenePermissionDialog]：那个组件的正文写死 `maxLines = 2` + 省略号，
 * 装不下各品牌的三步路径 —— 而这三步恰恰是这个弹窗唯一有用处的信息。
 */
@Composable
fun BatteryGuideDialog(
    title: String,
    summary: String,
    steps: List<String>,
    actionLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            // 小屏上三步路径会把弹窗顶出屏幕，所以正文自己可滚
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                steps.forEachIndexed { index, step ->
                    Text(
                        "${index + 1}. $step",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(actionLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("暂不") }
        },
    )
}

/**
 * 弹窗「今天问过没有」的持久化标记。
 *
 * 记的是**用户处理过**（点了「暂不」/「去电池优化设置」/ 点外面关掉），不是「够条件显示过」。
 * 两者差别很实际：弹窗可能刚显示就被状态变化收掉，用户根本没看见 —— 那种情况不该消耗当天的额度。
 *
 * 只记一个 epochDay；卸载重装后重置。没用 DataStore：这是纯 UI 节流标记，
 * 读它必须在组合里同步拿到（DataStore 首帧是异步的，弹窗会晚一帧甚至闪一下）。
 */
object BatteryGuidePrefs {
    private const val PREFS = "battery_guide"
    private const val KEY_LAST_DISMISSED_DAY = "last_dismissed_epoch_day"

    /** 从没处理过时返回 [Long.MIN_VALUE]，与任何真实日期都不相等。 */
    fun lastDismissedEpochDay(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_DISMISSED_DAY, Long.MIN_VALUE)

    fun markDismissedToday(context: Context, epochDay: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST_DISMISSED_DAY, epochDay).apply()
    }
}
