package com.huelpocket.app.ui.schedule

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.prefs.UiPrefsStore
import com.huelpocket.app.reminder.BatteryGuideState
import com.huelpocket.app.reminder.CLASS_REMINDER_LEAD_OPTIONS
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.reminder.LiveActivityNotifications
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.reminder.batteryGuideCopy
import com.huelpocket.app.reminder.resolveBatteryGuideState
import com.huelpocket.app.reminder.resolveBatteryVendor
import com.huelpocket.app.ui.components.BatteryGuidePrefs
import com.huelpocket.app.ui.components.BatteryGuideSuppression
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.LiquidInkSwitch
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 「上课提醒」设置区。
 *
 * [ClassReminderContent] 是唯一的提醒设置 UI，由 [ClassReminderCard] 嵌在
 * 「设置 → 课表与外观 → 课表设置」页里；不再有底部弹窗版本，避免同一设置两处入口。
 *
 * 所有改动都是**即时生效**的：写 [UiPrefsStore] → 立刻重排闹钟，
 * 没有"保存"按钮（开关类设置多一步确认只会让人以为没生效）。
 */
@Composable
fun ClassReminderCard(
    uiPrefs: UiPrefs,
    modifier: Modifier = Modifier,
    store: UiPrefsStore = AppGraph.uiPrefsStore,
) {
    GlassCard(modifier = modifier.fillMaxWidth()) {
        ClassReminderContent(
            uiPrefs = uiPrefs,
            store = store,
            modifier = Modifier.padding(16.dp),
        )
    }
}

/**
 * 提醒设置的核心内容。
 *
 * 权限状态用 [LifecycleEventEffect] 在回前台时重新读一次：用户很可能点「去授权」跳到系统设置、
 * 授权完再切回来，这时界面必须自己变，不能等下次冷启动。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClassReminderContent(
    uiPrefs: UiPrefs,
    modifier: Modifier = Modifier,
    store: UiPrefsStore = AppGraph.uiPrefsStore,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var notificationGranted by remember {
        mutableStateOf(ReminderNotifications.hasNotificationPermission(context))
    }
    var exactAlarmAllowed by remember {
        mutableStateOf(ReminderNotifications.canScheduleExactAlarms(context))
    }
    var batteryExempted by remember {
        mutableStateOf(ReminderNotifications.isIgnoringBatteryOptimizations(context))
    }
    var liveUpdatesAllowed by remember {
        mutableStateOf(LiveActivityNotifications.canPostLiveUpdates(context))
    }
    var vendorStepsExpanded by remember { mutableStateOf(false) }

    // 当前页已完整展示内嵌省电引导：停留期间抑制根部 BatteryGuideDialog，避免重复弹窗或撞车
    DisposableEffect(Unit) {
        BatteryGuideSuppression.enter()
        onDispose { BatteryGuideSuppression.exit() }
    }

    /** 每次授权状态变化后都重排一次：刚拿到精确闹钟权限时，原来那条"可能延迟"的闹钟该换成精确的 */
    fun reschedule() {
        scope.launch { runCatching { ClassReminderScheduler.reschedule(context) } }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationGranted = ReminderNotifications.hasNotificationPermission(context)
        exactAlarmAllowed = ReminderNotifications.canScheduleExactAlarms(context)
        batteryExempted = ReminderNotifications.isIgnoringBatteryOptimizations(context)
        liveUpdatesAllowed = LiveActivityNotifications.canPostLiveUpdates(context)
        reschedule()
    }

    // Android 13+ 的通知权限：只有用户主动打开开关时才申请（不在进页面时偷袭式弹窗）
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        notificationGranted = ReminderNotifications.hasNotificationPermission(context)
        reschedule()
    }

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled) {
            // 用户正在当前页直面内嵌的省电引导，记为今日已触达，避免返回首页瞬间又被重复弹窗打断
            BatteryGuidePrefs.markDismissedToday(context, LocalDate.now().toEpochDay())
        }
        scope.launch {
            store.setClassReminderEnabled(enabled)
            runCatching { ClassReminderScheduler.reschedule(context) }
        }
        if (enabled) requestNotificationPermissionIfNeeded()
    }

    fun setLead(minutes: Int) {
        scope.launch {
            store.setClassReminderLeadMinutes(minutes)
            runCatching { ClassReminderScheduler.reschedule(context) }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("上课提醒", style = MaterialTheme.typography.titleMedium)
                Text(
                    "按节次时间提前提醒，点通知直达课表",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LiquidInkSwitch(
                checked = uiPrefs.classReminderEnabled,
                onCheckedChange = { enabled -> setEnabled(enabled) },
            )
        }

        if (uiPrefs.classReminderEnabled) {
            Text(
                "提前时间",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CLASS_REMINDER_LEAD_OPTIONS.forEach { minutes ->
                    FilterChip(
                        selected = uiPrefs.classReminderLeadMinutes == minutes,
                        onClick = { setLead(minutes) },
                        label = { Text("$minutes 分钟") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }

            // 非快捷档位（旧版本存下来的 25/45 等）也如实告诉用户，别让人以为设置丢了
            if (uiPrefs.classReminderLeadMinutes !in CLASS_REMINDER_LEAD_OPTIONS) {
                Text(
                    "当前提前 ${uiPrefs.classReminderLeadMinutes} 分钟",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!notificationGranted) {
                PermissionHint(
                    text = "通知权限没开，提醒发不出来。去系统设置允许「口袋财大」发送通知即可。",
                    actionLabel = "去开启通知权限",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            },
                        )
                    }
                }
            }

            if (!exactAlarmAllowed) {
                val intent = ReminderNotifications.exactAlarmSettingsIntent(context)
                if (intent != null) {
                    PermissionHint(
                        text = "未开启精确闹钟权限，息屏时提醒可能延迟数分钟。",
                        actionLabel = "去授权",
                    ) {
                        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
            }

            if (LiveActivityNotifications.isSupported()) {
                if (!liveUpdatesAllowed) {
                    PermissionHint(
                        text = "开启系统「实时动态通知（实况胶囊）」后，课前、考前、番茄钟与洗衣倒计时可直接显示在状态栏/灵动岛。",
                        actionLabel = "去开启实况胶囊",
                    ) {
                        runCatching {
                            context.startActivity(LiveActivityNotifications.settingsIntent(context))
                        }
                    }
                } else {
                    Text(
                        "实况胶囊（Android 16 Live Updates）已开启：课前、考前、番茄钟与洗衣倒计时将自动上岛展示",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // ── 省电白名单：闹钟排得上但进程被冻结，到点叫不醒 App，提醒一条都发不出 ──
            val guideCopy = batteryGuideCopy(resolveBatteryVendor(Build.MANUFACTURER))
            when (resolveBatteryGuideState(uiPrefs.classReminderEnabled, batteryExempted)) {
                BatteryGuideState.NEEDS_EXEMPTION -> {
                    PermissionHint(
                        text = "系统会把后台应用冻结，到点可能叫不醒本应用，提醒就发不出来。",
                        actionLabel = guideCopy.actionLabel,
                    ) {
                        if (!ReminderNotifications.openBatteryOptimizationSettings(context)) {
                            vendorStepsExpanded = true
                            Toast.makeText(
                                context,
                                "无法自动打开系统设置，请按下方步骤手动设置",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    VendorStepsBlock(
                        vendorLabel = guideCopy.vendor.label,
                        steps = guideCopy.steps,
                        expanded = vendorStepsExpanded,
                        onExpandedChange = { vendorStepsExpanded = it },
                    )
                }

                BatteryGuideState.EXEMPTED_VENDOR_STEPS -> {
                    Text(
                        guideCopy.exemptedSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    VendorStepsBlock(
                        vendorLabel = guideCopy.vendor.label,
                        steps = guideCopy.steps,
                        expanded = vendorStepsExpanded,
                        onExpandedChange = { vendorStepsExpanded = it },
                    )
                }

                BatteryGuideState.HIDDEN -> Unit
            }
        } else {
            Text(
                "每节课前发送通知",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 本机后台放行路径，默认折叠。
 *
 * 折叠是刻意的：日常进来只是扫一眼状态，三步路径展开会把这个设置区撑得很长；
 * 真要照着做的人点一下就能看全。
 */
@Composable
private fun VendorStepsBlock(
    vendorLabel: String,
    steps: List<String>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TextButton(
            onClick = { onExpandedChange(!expanded) },
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
        ) {
            Text(
                if (expanded) "收起本机设置路径" else "查看本机设置路径（$vendorLabel）",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (expanded) {
            steps.forEachIndexed { index, step ->
                Text(
                    "${index + 1}. $step",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 温和的权限提示条。
 *
 * 刻意不用 error 色：缺权限不是用户的错、也不是错误状态，红色只会制造焦虑。
 * 用次级色 + 一个明确的按钮就够了。
 */
@Composable
private fun PermissionHint(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onAction,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
        ) {
            Text(actionLabel, style = MaterialTheme.typography.labelLarge)
        }
    }
}
