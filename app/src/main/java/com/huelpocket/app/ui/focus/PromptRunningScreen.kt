package com.huelpocket.app.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.app.ui.components.GlassCard

/**
 * 独立随机提示音的全屏倒计时页。
 *
 * 只读引擎的 [StandaloneUi]：暂停 / 继续 / 停止都交给 [FocusViewModel] 转发给引擎，
 * 页面本身不持有任何计时状态 —— 所以退出这一页会话照样在后台跑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptRunningScreen(
    onBack: () -> Unit = {},
    onFinished: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.standalone.collectAsStateWithLifecycle()

    // 停止、时长走完都靠这一条回退（返回键不停止会话）。
    // 先等它真的跑起来过：从表单页跳过来时引擎还没构造完快照，此刻的 idle 不能当"已结束"。
    var seenActive by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.active) {
        if (ui.active) seenActive = true
    }
    LaunchedEffect(ui.idle, seenActive) {
        if (seenActive && ui.idle) onFinished()
    }
    // 但真没起来（这段放不下提示 / 素材坏了）也不能把用户卡在空倒计时页
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2_000)
        if (!seenActive && ui.idle) onFinished()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("随机提示音") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(2.dp))

            PromptDial(ui)

            GlassCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = StandaloneUiFactory.nextPromptMinutesText(ui.nextPromptInSeconds),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "提示音：${ui.soundLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "本段专注同样会计入首页统计。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (ui.paused) {
                    Button(onClick = vm::resumeStandalonePrompt, modifier = Modifier.weight(1f)) {
                        Text("继续")
                    }
                } else {
                    Button(onClick = vm::pauseStandalonePrompt, modifier = Modifier.weight(1f)) {
                        Text("暂停")
                    }
                }
                OutlinedButton(onClick = vm::stopStandalonePrompt, modifier = Modifier.weight(1f)) {
                    Text("停止")
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 环形进度 + 大数字；结构与 FocusScreen 的 TimerDial 一致，颜色全走主题 */
@Composable
private fun PromptDial(ui: StandaloneUi) {
    val ringColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(232.dp)) {
            val strokeWidth = 14.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
            if (ui.progress > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * ui.progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = StandaloneUiFactory.formatHms(ui.remainingSeconds),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (ui.paused) "已暂停" else ui.guard.label,
                style = MaterialTheme.typography.titleSmall,
                color = if (ui.paused) MaterialTheme.colorScheme.onSurfaceVariant else ringColor,
            )
        }
    }
}
