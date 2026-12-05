package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.ui.today.HomeLayoutSheet
import com.huelpocket.app.ui.today.TodayScreen
import com.huelpocket.glassui.GlassSegmentedControl
import java.time.LocalDate

private enum class ScheduleTabView { DAY, WEEK }

/**
 * 课表 Tab：日 / 周一体化入口。
 *
 * 默认按今天是工作日还是周末选择；用户切换只是浏览偏好，不会改变当前教学周计算。
 */
@Composable
fun ScheduleTabScreen(
    onOpenLogin: () -> Unit,
    onOpenOverview: (Int) -> Unit,
    onOpenDisplaySettings: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onOpenStudyBoard: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val defaultView = if (LocalDate.now().dayOfWeek.value in 1..5) {
        ScheduleTabView.DAY
    } else {
        ScheduleTabView.WEEK
    }
    var viewIndex by rememberSaveable {
        mutableIntStateOf(defaultView.ordinal)
    }
    var showHomeLayoutSheet by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // 仅标题与分段切换条保留 16dp 水平页边距，避免嵌入的日/周视图叠加双重 32dp 缩窄内容区
        Column(Modifier.padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            // 固定最小高度 48dp（与 IconButton 最小触控高度对齐），切「日/周」标题行零抽动
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("课表", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (viewIndex == ScheduleTabView.DAY.ordinal) {
                    IconButton(onClick = { showHomeLayoutSheet = true }) {
                        Icon(
                            Icons.Filled.Tune,
                            contentDescription = "首页布局",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GlassSegmentedControl(
                options = listOf("日", "周"),
                selectedIndex = viewIndex,
                onSelectedChange = { viewIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }

        Box(Modifier.weight(1f)) {
            when (viewIndex) {
                ScheduleTabView.DAY.ordinal -> TodayScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenDiagnostics = onOpenDiagnostics,
                    onOpenSchedule = {},
                    onOpenFocus = onOpenFocus,
                    onOpenPrompt = onOpenPrompt,
                    onOpenStudyBoard = onOpenStudyBoard,
                    onOpenHomeLayout = { showHomeLayoutSheet = true },
                    embedded = true,
                )
                else -> ScheduleScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenOverview = onOpenOverview,
                    onOpenDisplaySettings = onOpenDisplaySettings,
                    embedded = true,
                )
            }
        }
    }

    if (showHomeLayoutSheet) {
        // 仅在弹窗打开时订阅偏好，关闭时不给日/周视图带来额外重组
        val uiPrefs by AppGraph.uiPrefsStore.flow
            .collectAsStateWithLifecycle(initialValue = UiPrefs())
        HomeLayoutSheet(
            uiPrefs = uiPrefs,
            onDismiss = { showHomeLayoutSheet = false },
        )
    }
}
