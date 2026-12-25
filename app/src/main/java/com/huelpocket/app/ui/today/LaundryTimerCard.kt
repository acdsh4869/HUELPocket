package com.huelpocket.app.ui.today

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.huelpocket.app.reminder.LaundryReminderScheduler
import com.huelpocket.app.reminder.LaundryTimerLogic
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.life.LocalWash
import com.huelpocket.app.ui.life.WashTimerStore
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用级 IO 作用域：到点结算不能绑定在 composable 的 [rememberCoroutineScope] 上——
 * 最后一台机器结束时 `LaundryTimerCard` 会立即从组合里消失，若用 composable 作用域，
 * 结算协程会被连带取消，导致「结束提醒」丢失。
 */
private val washCompletionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * 首页「洗衣倒计时」卡片：**纯全自动**，只读胖乖自动识别的运行中洗衣机。
 *
 * - 数据源只有一处：[WashTimerStore]（订单反推的本机计时）。首页与生活页订阅同一个
 *   `changes` 版本号，任一侧顺延或结束都会立刻同步。
 * - **没有运行中/异常洗衣机时直接 `return`**：不渲染、不占位，与
 *   [TodayCustomScheduleCard] 一致的「有条件才浮出」语义。
 * - 有机器时才显示：机器名 / 模式 / 实时 `mm:ss` / 预计 `HH:mm` 完成 /「+5 分钟」/「结束」，
 *   外加 [ReminderStatusLine] 的到点提醒状态。
 *
 * 每秒 tick 只在 RESUMED 前台且确有运行中机器时跑（[repeatOnLifecycle]）；到点顺手调
 * [LaundryReminderScheduler.completeAndNotifyDueAutoWashes] 兜底，退后台则完全靠 4303 闹钟。
 */
@Composable
fun LaundryTimerCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current

    // 同一份自动计时列表：每次 write() 版本号自增，这里跟着重读
    val changeVersion by WashTimerStore.changes.collectAsStateWithLifecycle()
    val allWashes = remember(changeVersion) { WashTimerStore.read(context) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val running = allWashes.filter { !it.abnormal && it.endAt() > now }
    val abnormal = allWashes.filter { it.abnormal }

    // 没在洗衣服：完全不渲染，一个像素都不占
    if (running.isEmpty() && abnormal.isEmpty()) return

    // 到点结算只做一次（按 id + endAt 去重），既不反复重排闹钟，也不阻断下一次新计时
    val handledZero = remember { mutableStateMapOf<Long, Long>() }
    val runningState = rememberUpdatedState(running)

    LaunchedEffect(lifecycleOwner, running.isNotEmpty()) {
        if (runningState.value.isEmpty()) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val current = System.currentTimeMillis()
                now = current
                val due = runningState.value.filter {
                    it.endAt() <= current && handledZero[it.id] != it.endAt()
                }
                if (due.isNotEmpty()) {
                    due.forEach { handledZero[it.id] = it.endAt() }
                    washCompletionScope.launch {
                        withContext(NonCancellable) {
                            runCatching {
                                LaundryReminderScheduler.completeAndNotifyDueAutoWashes(
                                    context = appContext,
                                    toleranceMs = 0L,
                                )
                            }
                        }
                    }
                }
                delay(1_000L)
            }
        }
    }

    GlassCard(modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(UiTokens.Spacing.Lg).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.LocalLaundryService,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
                Spacer(Modifier.width(UiTokens.Spacing.Sm))
                Text("洗衣倒计时", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    "到点通知取衣",
                    style = MaterialTheme.typography.labelSmall,
                    color = GlassTheme.colors.textTertiary,
                )
            }

            running.forEach { wash ->
                AutoWashRow(
                    wash = wash,
                    now = now,
                    onExtend = { extendWash(context, wash) },
                    onEnd = { endWash(context, wash) },
                )
            }
            abnormal.forEach { wash ->
                AbnormalWashRow(wash = wash, onEnd = { endWash(context, wash) })
            }
            ReminderStatusLine()
        }
    }
}

/** 顺延一台自动计时：改结束时刻后立即重排自动洗衣闹钟 */
private fun extendWash(context: Context, wash: LocalWash) {
    WashTimerStore.extend(context, wash.id, 5)
    LaundryReminderScheduler.rescheduleAutoWashes(context)
}

/** 结束一台自动计时：清掉记录并立即重排闹钟 */
private fun endWash(context: Context, wash: LocalWash) {
    WashTimerStore.remove(context, wash.id)
    LaundryReminderScheduler.rescheduleAutoWashes(context)
}

/** 一台运行中的胖乖洗衣机：剩余 `mm:ss` + 预计 `HH:mm` + 顺延 / 结束 */
@Composable
private fun AutoWashRow(
    wash: LocalWash,
    now: Long,
    onExtend: () -> Unit,
    onEnd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                wash.machineName + " · " + wash.mode,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = GlassTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                LaundryTimerLogic.formatCountdown(wash.remainSeconds(now)),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = GlassTheme.colors.accent,
            )
        }
        Text(
            "预计 " + LaundryTimerLogic.formatEndClock(wash.endAt()) + " 完成",
            style = MaterialTheme.typography.labelSmall,
            color = GlassTheme.colors.textTertiary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(
                onClick = onExtend,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text("+5 分钟", style = MaterialTheme.typography.labelMedium)
            }
            GlassButton(
                onClick = onEnd,
                style = GlassButtonStyle.Destructive,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp),
            ) {
                Text("结束", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 异常单：不给倒计时也不给顺延，只能结束（与生活页文案保持一致） */
@Composable
private fun AbnormalWashRow(wash: LocalWash, onEnd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                wash.machineName + " · " + wash.mode,
                style = MaterialTheme.typography.bodyMedium,
                color = GlassTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "设备状态异常 · 待官方处理",
                style = MaterialTheme.typography.labelSmall,
                color = GlassTheme.colors.danger,
            )
        }
        GlassButton(
            onClick = onEnd,
            style = GlassButtonStyle.Destructive,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            modifier = Modifier.height(36.dp),
        ) {
            Text("结束", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * 「到点提醒已开启」状态行。
 *
 * 缺通知权限 / 缺精确闹钟权限时降级为一行轻量去授权链接：
 * 提醒能力不足要说清楚，但不能变成一个挡路的弹窗。
 */
@Composable
private fun ReminderStatusLine() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var canNotify by remember {
        mutableStateOf(ReminderNotifications.hasNotificationPermission(context))
    }
    var canExact by remember {
        mutableStateOf(ReminderNotifications.canScheduleExactAlarms(context))
    }
    val needsRuntimeNotifPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canNotify = ReminderNotifications.hasNotificationPermission(context)
        val exactNow = ReminderNotifications.canScheduleExactAlarms(context)
        if (exactNow != canExact) {
            canExact = exactNow
            if (exactNow) {
                scope.launch { runCatching { LaundryReminderScheduler.restoreOrPrune(context) } }
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        canNotify = ReminderNotifications.hasNotificationPermission(context)
    }
    if (canNotify && canExact) {
        Text(
            "到点提醒已开启",
            style = MaterialTheme.typography.labelSmall,
            color = GlassTheme.colors.positive,
        )
        return
    }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            if (!canNotify) "未开启通知权限，到点可能收不到提醒" else "未开启精确闹钟，息屏时可能延迟",
            style = MaterialTheme.typography.labelSmall,
            color = GlassTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        if (!canNotify) {
            TextButton(
                onClick = {
                    if (needsRuntimeNotifPermission) {
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                },
                            )
                        }
                    }
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Text("去开启", style = MaterialTheme.typography.labelMedium)
            }
        } else if (!canExact) {
            val intent = ReminderNotifications.exactAlarmSettingsIntent(context)
            if (intent != null) {
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text("去开启", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
