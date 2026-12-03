package com.huelpocket.app.focus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 兜底闹钟的唯一入口。
 *
 * 一切判定都不在这里做，只把"哪一段、哪一代、第几条"交给
 * [RandomPromptCoordinator.deliverFromAlarm] —— 因为去重规则必须只有一份，
 * 否则媒体和闹钟各判各的，就会出现同一声响两次。
 *
 * 参数对不上当前计划（旧会话 / 已暂停 / 已停止 / 已过期）一律直接丢弃，
 * 所以用户强行停止 App 之后残留的闹钟不会乱响。
 */
class PromptAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PromptAlarmScheduler.ACTION) return
        val kind = intent.getIntExtra(PromptAlarmScheduler.EXTRA_KIND, -1)
        val sessionId = intent.getLongExtra(PromptAlarmScheduler.EXTRA_SESSION_ID, -1L)
        val token = intent.getIntExtra(PromptAlarmScheduler.EXTRA_TOKEN, -1)
        val index = intent.getIntExtra(PromptAlarmScheduler.EXTRA_INDEX, -1)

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
                pending.finish()
            }
        }
    }
}
