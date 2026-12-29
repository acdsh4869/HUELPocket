package com.huelpocket.app.focus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 兜底闹钟的唯一入口。
 *
 * 一切判定都不在这里做，只把"哪一段、哪一代、第几条"交给
 * [PromptEngine.deliverFromAlarm] —— 因为去重规则必须只有一份，
 * 否则媒体和闹钟各判各的，就会出现同一声响两次。
 *
 * 申请短暂 PARTIAL_WAKE_LOCK（最长 10 秒）并在 finally 释放，
 * 防止息屏 Doze 下异步协程尚未播完提示音/写盘就被系统重新挂起。
 */
class PromptAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PromptAlarmScheduler.ACTION) return
        val kind = intent.getIntExtra(PromptAlarmScheduler.EXTRA_KIND, -1)
        val sessionId = intent.getLongExtra(PromptAlarmScheduler.EXTRA_SESSION_ID, -1L)
        val token = intent.getIntExtra(PromptAlarmScheduler.EXTRA_TOKEN, -1)
        val index = intent.getIntExtra(PromptAlarmScheduler.EXTRA_INDEX, -1)

        val wakeLock = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HUELPocket:PromptAlarm")?.apply {
                setReferenceCounted(false)
                acquire(10_000L)
            }
        }.getOrNull()

        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                if (kind == PromptAlarmScheduler.KIND_PHASE_END) {
                    // 结束提醒：番茄钟与独立随机提示均走各自幂等结算入口，不自己发通知
                    AppGraph.pomodoroEngine.settleIfDueFromAlarm()
                    AppGraph.promptEngine.settleStandaloneIfDueFromAlarm(sessionId)
                } else {
                    AppGraph.promptEngine.deliverFromAlarm(sessionId, token, index)
                }
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
                pending.finish()
            }
        }
    }
}
