package com.huelpocket.app.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.HomeModule
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.prefs.UiPrefsStore
import com.huelpocket.app.data.prefs.isDefaultHomeLayout
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.LiquidInkSwitch
import kotlinx.coroutines.launch

/** 模块在弹窗里的展示信息（图标 / 标题 / 一句话说明）。 */
private data class HomeModuleMeta(
    val icon: ImageVector,
    val title: String,
    val desc: String,
)

private fun HomeModule.meta(): HomeModuleMeta = when (this) {
    HomeModule.FOCUS -> HomeModuleMeta(
        Icons.Filled.Timer,
        "专注",
        "番茄钟、随机提示音与今日专注进度",
    )
    HomeModule.STUDY_HEATMAP -> HomeModuleMeta(
        Icons.Filled.Route,
        "专注足迹",
        "学习热力图与学情看板入口",
    )
    HomeModule.TODAY_TIMELINE -> HomeModuleMeta(
        Icons.Filled.CalendarMonth,
        "今日安排",
        "推荐核心模块 · 今日课程、考试与专注记录",
    )
    HomeModule.CUSTOM_SCHEDULE -> HomeModuleMeta(
        Icons.Filled.EditCalendar,
        "今天的日程",
        "当天有自定义日程时自动显示",
    )
    HomeModule.LAUNDRY_TIMER -> HomeModuleMeta(
        Icons.Filled.LocalLaundryService,
        "洗衣倒计时",
        "洗衣服时自动浮出，到点通知取衣",
    )
    HomeModule.UPCOMING_EXAMS -> HomeModuleMeta(
        Icons.AutoMirrored.Filled.EventNote,
        "近期考试",
        "有即将到来的考试时自动显示倒计时",
    )
}

/**
 * 「首页布局」底部弹窗：调整「日」视图卡片的**顺序**与**显示/隐藏**。
 *
 * 课表日视图右上角的布局按钮与「设置 → 课表与外观 → 首页布局」共用这一个弹窗，
 * 每次操作都即时写入 [UiPrefsStore]，首页立刻响应（不用关弹窗就能看到顺序变化）。
 *
 * 未登录时的登录提示卡是固定置顶的，不参与排序与隐藏 —— 副标题里写明这一点，
 * 免得用户以为这里能把它关掉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeLayoutSheet(
    uiPrefs: UiPrefs,
    onDismiss: () -> Unit,
    store: UiPrefsStore = AppGraph.uiPrefsStore,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val hidden = uiPrefs.hiddenHomeModules
    val order = uiPrefs.homeModuleOrder
    val atDefault = isDefaultHomeLayout(order, hidden)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                // 手势导航栏会压住最后一条：底部再补一层导航栏留白
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("首页布局", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { scope.launch { store.resetHomeLayout() } },
                    enabled = !atDefault,
                ) {
                    Text("恢复默认")
                }
            }
            Text(
                text = "调整卡片显示与顺序",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            order.forEachIndexed { index, module ->
                key(module) {
                    HomeModuleRow(
                        module = module,
                        hidden = module in hidden,
                        canMoveUp = index > 0,
                        canMoveDown = index < order.lastIndex,
                        onMoveUp = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { store.moveHomeModule(module, -1) }
                        },
                        onMoveDown = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { store.moveHomeModule(module, 1) }
                        },
                        onToggle = { visible ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { store.setHomeModuleHidden(module, !visible) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeModuleRow(
    module: HomeModule,
    hidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val meta = module.meta()
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 隐藏态只淡化「内容」，右侧控件保持全不透明度，避免看起来像禁用
            Row(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (hidden) 0.55f else 1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    meta.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(meta.title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (hidden) "已隐藏 · ${meta.desc}" else meta.desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                Icon(
                    Icons.Filled.KeyboardArrowUp,
                    contentDescription = "上移",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "下移",
                    modifier = Modifier.size(20.dp),
                )
            }
            LiquidInkSwitch(checked = !hidden, onCheckedChange = onToggle)
        }
    }
}
