package com.huelpocket.app.focus

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.RawResourceDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.huelpocket.app.MainActivity
import java.io.File

/**
 * 随机提示的**主链路**：前台媒体播放「静音 + 原始素材」交替的序列。
 *
 * 播放进度经过提示点就会发声，由播放器负责，息屏、切后台、别的 App 在前台都不影响。
 * 原始音频不重采样、不转单声道、不衰减音量 —— 听到的和试听、和素材本体完全一致。
 *
 * 与 [PomodoroService] 分开是有意的：那个管计时和倒计时通知，这个管声音。
 * 搅在一起会变成既不能单测也不能独立降级的巨型服务。
 * 资源保持只用播放器自己的 `WAKE_MODE_LOCAL`，**不额外申请 PARTIAL_WAKE_LOCK**。
 */
class FocusMediaService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var timeline: PromptTimeline? = null
    private var playWhenReady: Boolean = true
    private var foregroundPromoted: Boolean = false

    override fun onCreate() {
        super.onCreate()
        isAlive = true
        // 复用番茄钟的通知通道（静音、低优先级）：常驻说明不响铃、不弹横幅
        com.huelpocket.app.core.AppGraph.pomodoroNotifications.ensureChannels()
        val exo = ExoPlayer.Builder(this)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setMediaSourceFactory(defaultMediaSourceFactory())
            .build()
        exo.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                .build(),
            /* handleAudioFocus = */ true,
        )
        exo.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    android.util.Log.i("FocusMedia", "isPlaying=$isPlaying positionMs=${exo.currentPosition}")
                    PromptRuntime.mediaActive = isPlaying
                    // 只有真的在播才叫 RUNNING；其他一律如实报
                    if (isPlaying) {
                        PromptRuntime.setGuard(
                            if (playWhenReady) PromptGuard.RUNNING else PromptGuard.PAUSED,
                        )
                    }
                }

                override fun onPlaybackStateChanged(state: Int) {
                    android.util.Log.i(
                        "FocusMedia",
                        "state=$state positionMs=${exo.currentPosition} totalBuffered=${exo.bufferedPosition} items=${exo.mediaItemCount}",
                    )
                    when (state) {
                        Player.STATE_READY -> {
                            // READY + playWhenReady 才是"保障运行中"
                            if (playWhenReady) PromptRuntime.setGuard(PromptGuard.RUNNING)
                        }

                        Player.STATE_ENDED -> {
                            // 序列播完 = 提示会话自然走完，收尾
                            PromptRuntime.setGuard(PromptGuard.STOPPED)
                            stopSelf()
                        }

                        Player.STATE_IDLE -> {
                            // 被停/被释放后的空闲
                            if (PromptRuntime.mediaActive == false) {
                                // 播放器死了或没起来 → 如实降级
                            }
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.i("FocusMedia", "onPlayerError ${error.errorCodeName}: ${error.message}")
                    PromptRuntime.mediaActive = false
                    PromptRuntime.setGuard(PromptGuard.ERROR)
                    PromptEngineHolder.reportFailure(error.errorCodeName)
                }

                /**
                 * 条目切换日志：这是「到底有没有真的在放素材」的唯一可靠证据。
                 *
                 * 之前的排查里，`isPlaying=true` + `items` 对得上，却被当成“在出声”——
                 * 实际上那个条目是个 SilenceMediaSource。所以这里把条目序号和
                 * 是否落在素材上一起打出来，静音条目与素材条目一眼可辨。
                 */
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val idx = exo.currentMediaItemIndex
                    val tl = timeline
                    val kind = tl?.itemKindAt(idx)?.name ?: "?"
                    android.util.Log.i(
                        "FocusMedia",
                        "transition → item=$idx/${
                            (exo.mediaItemCount - 1).coerceAtLeast(0)
                        } kind=$kind reason=$reason playing=${exo.isPlaying}",
                    )
                }
            },
        )
        player = exo
        mediaSession = MediaSession.Builder(this, exo)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /**
     * FGS 时限的关键：用 startForegroundService 拉起后必须在时限内转前台，
     * 但 Media3 默认的媒体通知在"长时间静音开头"的场景不保证及时出现
     * （真机实锤：ForegroundServiceDidNotStartInTimeException 崩溃）。
     * 所以这里第一行就自己转前台 —— 一张轻量的常驻说明，之后由 [onUpdateNotification] 接管。
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundPromoted) {
            runCatching {
                androidx.core.app.ServiceCompat.startForeground(
                    this,
                    PROMPT_NOTIF_ID,
                    buildSteadyNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            }
            foregroundPromoted = true
        }
        val exo = player ?: return super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                val resId = intent.getIntExtra(EXTRA_RES_ID, 0)
                val resIdSecond = intent.getIntExtra(EXTRA_RES_ID_SECOND, 0)
                val offsets = intent.getIntegerArrayListExtra(EXTRA_OFFSETS) ?: arrayListOf()
                val clipDurations = intent.getLongArrayExtra(EXTRA_CLIP_DURATIONS) ?: LongArray(0)
                val totalSeconds = intent.getIntExtra(EXTRA_TOTAL_SECONDS, 0)
                val startElapsedMs = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L)
                playWhenReady = intent.getBooleanExtra(EXTRA_PLAY, true)
                // 第二声缺失不兜底成第一声：那会把配置错误藏成静默的单声
                if (resId <= 0 || resIdSecond <= 0 || totalSeconds <= 0 || offsets.size != clipDurations.size) {
                    PromptRuntime.mediaActive = false
                    PromptEngineHolder.reportFailure("启动参数不完整")
                    stopSelf()
                    return super.onStartCommand(intent, flags, startId)
                }

                val tl = PromptTimeline(
                    offsetsMs = offsets.map { it.toLong() * 1000L },
                    clipDurationsMs = clipDurations.toList(),
                    totalMs = totalSeconds.toLong() * 1000L,
                    // 启动音塞在第一段静音里：不占用计划提示的位置，也不让后续时刻位移
                    startClipMs = intent.getLongExtra(EXTRA_START_CLIP_MS, 0L),
                )
                timeline = tl
                val firstFactory = clipMediaSourceFactory(resId)
                val secondFactory = clipMediaSourceFactory(resIdSecond)
                // 启动音：用「第二声」的音色（清亮、提示“已开始”），
                // 不传或为 0 时（恢复会话）不插启动音
                val startClipMs = intent.getLongExtra(EXTRA_START_CLIP_MS, 0L)
                android.util.Log.i(
                    TAG,
                    "ACTION_START resFirst=$resId resSecond=$resIdSecond offsets=${offsets.size} " +
                        "startClip=${startClipMs}ms total=${totalSeconds}s elapsed=${startElapsedMs}ms " +
                        "mediaVolume=${mediaVolumePercent()}%",
                )
                val sources = buildMediaSources(tl, firstFactory, secondFactory)

                // 交替的静音与素材条目：只有 clip 是真的，静音是合成 MediaSource
                exo.setMediaSources(sources)
                exo.playWhenReady = playWhenReady
                exo.prepare()

                // 从墙钟 elapsed 对齐到序列条目/位置（恢复/重播不重播旧提示）
                if (startElapsedMs > 0) {
                    seekToElapsed(exo, tl, startElapsedMs)
                }
                // 一切顺利也不先自称 RUNNING —— onPlaybackStateChanged 回来再标
            }

            ACTION_RESUME -> {
                playWhenReady = true
                exo.playWhenReady = true
            }

            ACTION_PAUSE -> {
                playWhenReady = false
                exo.playWhenReady = false
                PromptRuntime.mediaActive = false
                PromptRuntime.setGuard(PromptGuard.PAUSED)
            }

            ACTION_SEEK -> {
                val elapsedMs = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L)
                timeline?.let { tl -> seekToElapsed(exo, tl, elapsedMs) }
            }

            ACTION_STOP -> {
                exo.stop()
                exo.clearMediaItems()
                timeline = null
                PromptRuntime.mediaActive = false
                PromptRuntime.setGuard(PromptGuard.STOPPED)
                stopSelf()
            }

            else -> if (exo.mediaItemCount == 0) stopSelf()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** 用户划掉任务卡片：没有在播就真的停，在播就继续（保障不能因为划卡片而消失） */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val exo = player
        if (exo == null || !exo.isPlaying || exo.mediaItemCount == 0) {
            stopSelf()
        } else {
            super.onTaskRemoved(rootIntent)
        }
    }

    /**
     * 屏蔽 Media3 默认媒体通知：它的通知 ID 会跟番茄钟倒计时通知（1001）打架，
     * 而且静音开头时它出现得晚。前台资格已由 [onStartCommand] 第一行的
     * startForeground 拿到，这里只在系统要求时确认一次前台态。
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (startInForegroundRequired && foregroundPromoted.not()) {
            runCatching {
                androidx.core.app.ServiceCompat.startForeground(
                    this,
                    PROMPT_NOTIF_ID,
                    buildSteadyNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            }
            foregroundPromoted = true
        }
    }

    override fun onDestroy() {
        isAlive = false
        foregroundPromoted = false
        PromptRuntime.mediaActive = false
        mediaSession?.run {
            release()
            mediaSession = null
        }
        player?.release()
        player = null
        super.onDestroy()
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    private fun defaultMediaSourceFactory(): DefaultMediaSourceFactory {
        val dataSourceFactory = DefaultDataSource.Factory(this)
        return DefaultMediaSourceFactory(dataSourceFactory)
    }

    /** 用 raw 资源构建 ProgressiveMediaSource 工厂；原始文件不经任何转码 */
    private fun clipMediaSourceFactory(resId: Int): () -> ProgressiveMediaSource {
        val dataSourceFactory = DefaultDataSource.Factory(this)
        val uri = RawResourceDataSource.buildRawResourceUri(resId)
        android.util.Log.i(TAG, "clipMediaSource resId=$resId uri=$uri")
        return {
            ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(uri))
        }
    }

    /** 当前媒体音量百分比；日志用，拿不到就当 100 不干扰判定 */
    private fun mediaVolumePercent(): Int = runCatching {
        val am = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
            ?: return 100
        val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        if (max > 0) cur * 100 / max else 100
    }.getOrDefault(100)

    /**
     * 交替条目：静音段 → 素材 → 静音段 → 素材 → … → 收尾静音。
     * 每段静音长度由 [PromptTimeline] 算好，保证素材起点严格落在随机时刻上。
     *
     * 三种条目分开处理（[PromptItemKind]）：
     * - `SILENCE` → `SilenceMediaSource`（时长为 0 的不进列表，否则会卡住播放器）
     * - `START_CLIP` → **启动音素材**（第二声音色）
     * - `CLIP` → 按序号奇偶取第一声/第二声
     *
     * 以前这里用 `isClipItem` 二分，启动音被归到“非素材”一侧、当静音播掉了，
     * 于是点「开始」只有 679ms 空白：监听器上 `isPlaying=true`、`items` 也加了一条，
     * 唯独没声音。三种类型必须显式区分。
     */
    private fun buildMediaSources(
        tl: PromptTimeline,
        firstFactory: () -> MediaSource,
        secondFactory: () -> MediaSource,
    ): List<MediaSource> {
        val sources = ArrayList<MediaSource>(tl.itemCount)
        for (i in 0 until tl.itemCount) {
            val dur = tl.itemDurationMs(i)
            when (tl.itemKindAt(i)) {
                PromptItemKind.START_CLIP -> {
                    // 启动音用第二声的音色（清亮，不像“该休息了”的提示）
                    sources += secondFactory()
                    android.util.Log.i(
                        TAG,
                        "source[$i]=START_CLIP dur=${dur}ms → second sound",
                    )
                }

                PromptItemKind.CLIP -> {
                    val clipIndex = tl.clipIndexAt(i)
                    val isFirst = clipIndex % 2 == 0
                    sources += if (isFirst) firstFactory() else secondFactory()
                    if (clipIndex < LOG_SOURCE_DETAIL_LIMIT) {
                        android.util.Log.i(
                            TAG,
                            "source[$i]=CLIP#$clipIndex dur=${dur}ms → ${if (isFirst) "first" else "second"}",
                        )
                    }
                }

                PromptItemKind.SILENCE -> {
                    // 0 时长静音不进列表：SilenceMediaSource(0) 是空条目，只会把播放器卡住
                    if (dur > 0) {
                        // SilenceMediaSource 的参数单位是微秒，dur 本身是毫秒
                        sources += SilenceMediaSource(dur * 1000L)
                    }
                }
            }
        }
        android.util.Log.i(
            TAG,
            "playlist built: timelineItems=${tl.itemCount} playlistItems=${sources.size} " +
                "startClip=${tl.startClipMs}ms",
        )
        return sources
    }

    /** 墙钟 elapsed → (条目下标, 条目内位置)，跳过已经过去的提示不重播 */
    private fun seekToElapsed(exo: ExoPlayer, tl: PromptTimeline, elapsedMs: Long) {
        val (index, pos) = tl.locate(elapsedMs)
        // 0 时长静音不进播放列表，下标要换算，否则 seek 会偏到别的条目
        exo.seekTo(tl.playlistIndexAt(index), pos)
    }

    /** 常驻说明：告诉用户"随机提示保障在跑"，也满足 FGS 必须有通知的硬性要求 */
    private fun buildSteadyNotification(): android.app.Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return androidx.core.app.NotificationCompat.Builder(
            this,
            com.huelpocket.app.focus.PomodoroNotifications.CHANNEL_TIMER,
        )
            .setSmallIcon(com.huelpocket.app.R.drawable.ic_stat_focus)
            .setContentTitle("随机提示运行中")
            .setContentText("到点会响两声；暂停或停止会同步停音")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        private const val TAG = "FocusMedia"

        /** 播放列表逐条日志只打前几条，避免 58 行刷屏 */
        private const val LOG_SOURCE_DETAIL_LIMIT = 4

        const val ACTION_START = "com.huelpocket.app.focus.MEDIA_START"
        const val ACTION_RESUME = "com.huelpocket.app.focus.MEDIA_RESUME"
        const val ACTION_PAUSE = "com.huelpocket.app.focus.MEDIA_PAUSE"
        const val ACTION_SEEK = "com.huelpocket.app.focus.MEDIA_SEEK"
        const val ACTION_STOP = "com.huelpocket.app.focus.MEDIA_STOP"
        const val EXTRA_RES_ID = "res_id"
        const val EXTRA_RES_ID_SECOND = "res_id_second"
        const val EXTRA_OFFSETS = "offsets_seconds"
        const val EXTRA_CLIP_DURATIONS = "clip_durations_ms"
        const val EXTRA_TOTAL_SECONDS = "total_seconds"
        const val EXTRA_ELAPSED_MS = "elapsed_ms"
        const val EXTRA_PLAY = "play"

        /** 进程活着的标记：进程一旦被杀，重启后自然为 false，兜底链路据此接管 */
        @Volatile
        var isAlive: Boolean = false
            private set

        /** 启动音时长（ms）；>0 时在时间轴最前面插一声“会话已开始” */
        const val EXTRA_START_CLIP_MS = "start_clip_ms"

        /** 手动前台通知的 ID：刻意避开番茄钟倒计时（1001）等既有 ID */
        const val PROMPT_NOTIF_ID = 1010
    }
}
