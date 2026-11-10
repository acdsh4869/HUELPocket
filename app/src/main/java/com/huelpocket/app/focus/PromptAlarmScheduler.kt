package com.huelpocket.app.focus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 随机提示与阶段结束的兜底闹钟。
 *
 * 定位说清楚：它是**兜底**，不是主链路。主链路是媒体时间轴（见 [FocusMediaService]）。
 * 它存在的意义是"进程被系统回收/媒体被抢走之后，事情仍然有人接着办"。
 *
 * 有精确闹钟权限时用 `setExactAndAllowWhileIdle`；没有就退回 `setAndAllowWhileIdle`
 * 并把 [PromptRuntime.exactAlarmsAllowed] 标成 false，让界面如实写"可能延迟"。
 */
class PromptAlarmScheduler(private val context: Context) {

    private val am: AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    fun schedule(
        promptAt: Long?,
        phaseEndAt: Long?,
        sessionId: Long,
        generationToken: Int,
        promptIndex: Int,
    ) {
        val manager = am ?: return
        promptAt?.let { at ->
            manager.setByAccuracy(
                at,
                request(sessionId, generationToken, promptIndex, KIND_PROMPT),
            )
        }
        phaseEndAt?.let { at ->
            manager.setByAccuracy(
                at,
                request(sessionId, generationToken, -1, KIND_PHASE_END),
            )
        }
    }

    fun cancelNext() {
        val manager = am ?: return
        runCatching { manager.cancel(request(-1L, -1, -1, KIND_PROMPT)) }
        runCatching { manager.cancel(request(-1L, -1, -1, KIND_PHASE_END)) }
        // 上面那条只撤得掉"参数完全相同"的 PendingIntent，太脆；
        // 真正撤干净要靠同 requestCode 的显式 cancel。
        listOf(KIND_PROMPT, KIND_PHASE_END).forEach { kind ->
            val pi = PendingIntent.getBroadcast(
                context,
                kind,
                Intent(context, PromptAlarmReceiver::class.java).setAction(ACTION),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (pi != null) runCatching { manager.cancel(pi) }
        }
    }

    private fun request(sessionId: Long, token: Int, index: Int, kind: Int): PendingIntent {
        val intent = Intent(context, PromptAlarmReceiver::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA_SESSION_ID, sessionId)
            .putExtra(EXTRA_TOKEN, token)
            .putExtra(EXTRA_INDEX, index)
            .putExtra(EXTRA_KIND, kind)
        // requestCode 用 kind：同一段里"提示"和"结束"两类闹钟互不覆盖
        return PendingIntent.getBroadcast(
            context,
            kind,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun AlarmManager.setByAccuracy(at: Long, pi: PendingIntent) {
        val notBefore = at.coerceAtLeast(0L)
        runCatching {
            if (PromptRuntime.exactAlarmsAllowed) {
                setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, notBefore, pi)
            } else {
                setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, notBefore, pi)
            }
        }.onFailure {
            // 个别 ROM 对 exact 会抛 SecurityException，退回非精确而不是放弃兜底
            runCatching { setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, notBefore, pi) }
            PromptRuntime.exactAlarmsAllowed = false
        }
    }

    companion object {
        const val ACTION = "com.huelpocket.app.focus.PROMPT_ALARM"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_INDEX = "index"
        const val EXTRA_KIND = "kind"
        const val KIND_PROMPT = 0
        const val KIND_PHASE_END = 1

        /** 系统设置里的"闹钟和提醒"授权页，界面可以直接跳过去 */
        fun exactAlarmSettingsIntent(): android.content.Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            } else {
                null
            }
    }
}
