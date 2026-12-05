package com.huelpocket.app.ui.schedule

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import com.huelpocket.app.reminder.CLASS_REMINDER_LEAD_OPTIONS
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.ui.components.GlassCard
import kotlinx.coroutines.launch

/**
 * 「上课提醒」设置区。
 *
 * 同一个核心内容 [ClassReminderContent] 有两个外壳，避免两处设置项各写一遍、日后走形：
 * - [ClassReminderCard]：嵌在「课表设置」页里（设置 → 课表与外观 → 节次时间与开学日期）；
 * - [ClassReminderSheet]：从「校园」页「上课提醒」条目弹出的底部弹窗。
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

/** 底部弹窗外壳（「校园 → 课表与外观 → 上课提醒」用） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassReminderSheet(
    uiPrefs: UiPrefs,
    onDismiss: () -> Unit,
    store: UiPrefsStore = AppGraph.uiPrefsStore,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            ClassReminderContent(uiPrefs = uiPrefs, store = store)
        }
    }
}

/**
 * 提醒设置的核心内容（两个入口共用）。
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

    /** 每次授权状态变化后都重排一次：刚拿到精确闹钟权限时，原来那条"可能延迟"的闹钟该换成精确的 */
    fun reschedule() {
        scope.launch { runCatching { ClassReminderScheduler.reschedule(context) } }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationGranted = ReminderNotifications.hasNotificationPermission(context)
        exactAlarmAllowed = ReminderNotifications.canScheduleExactAlarms(context)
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
                Text("课前提醒", style = MaterialTheme.typography.titleMedium)
                Text(
                    "按节次时间提前提醒，点通知直达课表",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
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
