package com.huelpocket.app.focus

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.RawResourceDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.huelpocket.app.MainActivity
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.ui.nav.AppRoutes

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
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FocusMediaService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var timeline: PromptTimeline? = null
    private var playWhenReady: Boolean = true
    private var foregroundPromoted: Boolean = false

    /**
     * 通知里「已专注」的墙钟基准（epoch ms）。
     *
     * 不从播放器位置反算是有意的：播放位置会被 seek 校正、会被 0 时长条目换算打偏，
     * 而这个基准只随暂停/恢复平移，永远等于真实专注时长。
     */
    private var chronoBaseMs: Long = 0L

    /** 暂停时刻；>0 表示正在暂停，恢复时用它平移 [chronoBaseMs] */
    private var pausedAtMs: Long = 0L

    /** 通知刷新的延后任务（微休息倒计时 + 恢复后回到走表） */
    private var notifTick: Runnable? = null
    /** 意外暂停自恢复看门狗：防 ROM/系统非用户触发的静默暂停导致后续提示音全部哑火 */
    private var autoResumeTick: Runnable? = null
    private var unexpectedPauseRetries: Int = 0
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        isAlive = true
        // 复用番茄钟的通知通道（静音、低优先级）：常驻说明不响铃、不弹横幅
        runCatching { com.huelpocket.app.core.AppGraph.pomodoroNotifications.ensureChannels() }
        val wakeMode = if (PromptRestoreGuard.shouldUseLocalWakeMode(hasWakeLockPermission())) {
            C.WAKE_MODE_LOCAL
        } else {
            android.util.Log.w(TAG, "WAKE_LOCK permission unavailable, falling back to WAKE_MODE_NONE")
            C.WAKE_MODE_NONE
        }
        var createdPlayer: ExoPlayer? = null
        try {
            // 只播音频：显式给一个「只有音频渲染器」的 RenderersFactory。
            // 默认工厂会连视频解码器一起建（本服务从不播视频），白占一份解码器与
            // MediaCodec 实例；这里把视频链路彻底去掉。
            val audioOnlyRenderers = androidx.media3.exoplayer.RenderersFactory {
                    eventHandler, _, audioListener, _, _ ->
                arrayOf(
                    androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(
                        this,
                        androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT,
                        eventHandler,
                        audioListener,
                    ),
                )
            }
            // 音频缓冲：预留 5s~20s / 512KB，避免长时间静音段切到短促提示音时音频硬件刚唤醒吞掉前 100ms
            val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 5_000,
                    /* maxBufferMs = */ 20_000,
                    /* bufferForPlaybackMs = */ 500,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_000,
                )
                .setTargetBufferBytes(512 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
            // 不启用 setHandleAudioBecomingNoisy(true)：摘下/切换蓝牙耳机不应静默杀死后台学习提示计时器
            // 直接传入仅音频 RenderersFactory 与仅 MP3/RawResource 的 MediaSource.Factory（3 参构造），
            // 避免引用 DefaultMediaSourceFactory / DefaultExtractorsFactory，让 R8 裁掉数百个无用视频/容器解封装器。
            val exo = ExoPlayer.Builder(this, audioOnlyRenderers, mp3MediaSourceFactory())
                .setWakeMode(wakeMode)
                .setLoadControl(loadControl)
                .build()
            createdPlayer = exo
            // handleAudioFocus = false：99% 时间播放静音、仅偶尔轻响 0.8s，
            // 既不打断用户听歌/白噪音，也绝不因微信语音/短视频抢占音频焦点而被系统永久静默暂停。
            exo.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                    .build(),
                /* handleAudioFocus = */ false,
            )
            exo.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        android.util.Log.i("FocusMedia", "isPlaying=$isPlaying positionMs=${exo.currentPosition}")
                        PromptRuntime.mediaActive = isPlaying
                        if (isPlaying) {
                            unexpectedPauseRetries = 0
                            cancelAutoResumeTick()
                            PromptEngineHolder.reportReady()
                            PromptRuntime.setGuard(
                                if (playWhenReady) PromptGuard.RUNNING else PromptGuard.PAUSED,
                            )
                        } else if (playWhenReady && exo.playbackState == Player.STATE_READY && timeline != null) {
                            // 用户并未暂停，但播放器意外停播（ROM 策略/音频路由切换等）：自动尝试拉起
                            if (unexpectedPauseRetries < MAX_AUTO_RESUME_RETRIES) {
                                unexpectedPauseRetries++
                                android.util.Log.w(
                                    TAG,
                                    "Unexpected pause while playWhenReady=true, scheduling auto-resume #$unexpectedPauseRetries",
                                )
                                scheduleAutoResume(exo)
                            } else {
                                android.util.Log.w(TAG, "Auto-resume exhausted, falling back to alarm guard")
                                PromptRuntime.setGuard(PromptGuard.DEGRADED)
                                PromptEngineHolder.reportFailure("媒体通道被系统暂停，已切换闹钟兜底")
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        android.util.Log.i(
                            "FocusMedia",
                            "state=$state positionMs=${exo.currentPosition} totalBuffered=${exo.bufferedPosition} items=${exo.mediaItemCount}",
                        )
                        when (state) {
                            Player.STATE_READY -> {
                                PromptEngineHolder.reportReady()
                                // READY + playWhenReady 才是"保障运行中"
                                if (playWhenReady) PromptRuntime.setGuard(PromptGuard.RUNNING)
                            }

                            Player.STATE_ENDED -> {
                                // 序列播完 = 提示会话自然走完，收尾
                                PromptRuntime.setGuard(PromptGuard.STOPPED)
                                stopForegroundSafely()
                            }

                            Player.STATE_IDLE -> {
                                // 被停/被释放后的空闲
                                if (PromptRuntime.mediaActive == false) {
                                    // 播放器死了或没起来 → 如实降级
                                }
                            }

                            Player.STATE_BUFFERING -> Unit

                            else -> Unit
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
                        val playlistIdx = exo.currentMediaItemIndex
                        val tl = timeline
                        val tlIdx = tl?.timelineIndexAt(playlistIdx) ?: playlistIdx
                        val kind = tl?.itemKindAt(tlIdx)
                        android.util.Log.i(
                            "FocusMedia",
                            "transition → playlistItem=$playlistIdx tlItem=$tlIdx/${
                                (exo.mediaItemCount - 1).coerceAtLeast(0)
                            } kind=${kind?.name ?: "?"} reason=$reason playing=${exo.isPlaying}",
                        )
                        // 计划内提示音到点：若触感轻震强度 > 0，叠加温和触感反馈（看网课混音更不易漏听）
                        if (kind == PromptItemKind.CLIP &&
                            exo.isPlaying &&
                            PromptRuntime.hapticIntensity > 0 &&
                            reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                        ) {
                            val isFirst = ((tl?.clipIndexAt(tlIdx) ?: 0) % 2) == 0
                            PromptHaptics.vibratePrompt(
                                context = this@FocusMediaService,
                                isFirstChime = isFirst,
                                intensityPercent = PromptRuntime.hapticIntensity,
                            )
                        }
                        // 条目一变就刷新常驻通知：它决定「已专注」还是「微休息中」
                        refreshPromptNotification()
                    }
                },
            )
            mediaSession = MediaSession.Builder(this, exo)
                .setSessionActivity(openPromptPendingIntent())
                .build()
            player = exo
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "FocusMediaService onCreate failed", t)
            runCatching { createdPlayer?.release() }
            player = null
            mediaSession = null
            PromptRuntime.mediaActive = false
            PromptRuntime.setGuard(PromptGuard.ERROR)
            PromptEngineHolder.reportFailure("媒体播放器初始化失败：${t.message ?: t.javaClass.simpleName}")
        }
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
            val promoted = runCatching {
                ServiceCompat.startForeground(
                    this,
                    PROMPT_NOTIF_ID,
                    buildSteadyNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            }.onFailure { t ->
                android.util.Log.e(TAG, "startForeground failed in onStartCommand", t)
            }.isSuccess
            if (promoted) {
                foregroundPromoted = true
            } else {
                failAndStop("前台媒体服务启动受限")
                return START_NOT_STICKY
            }
        }
        if (PromptRestoreGuard.shouldDelegateToSuperOnStartCommand(intent?.action)) {
            return super.onStartCommand(intent, flags, startId)
        }
        val exo = player ?: run {
            failAndStop("媒体播放器不可用")
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> {
                val resId = intent.getIntExtra(EXTRA_RES_ID, 0)
                val resIdSecond = intent.getIntExtra(EXTRA_RES_ID_SECOND, 0)
                val offsets = intent.getIntegerArrayListExtra(EXTRA_OFFSETS) ?: arrayListOf()
                val clipDurations = intent.getLongArrayExtra(EXTRA_CLIP_DURATIONS) ?: LongArray(0)
                val totalSeconds = intent.getIntExtra(EXTRA_TOTAL_SECONDS, 0)
                val startElapsedMs = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L)
                playWhenReady = intent.getBooleanExtra(EXTRA_PLAY, true)
                val intensityExtra = intent.getIntExtra(EXTRA_HAPTIC_INTENSITY, -1)
                if (intensityExtra >= 0) {
                    PromptRuntime.updateHapticIntensity(intensityExtra)
                } else {
                    PromptRuntime.vibrateOnPrompt = intent.getBooleanExtra(EXTRA_VIBRATE, true)
                }
                // 第二声缺失不兜底成第一声：那会把配置错误藏成静默的单声
                if (resId <= 0 || resIdSecond <= 0 || totalSeconds <= 0 || offsets.size != clipDurations.size) {
                    failAndStop("启动参数不完整")
                    return START_NOT_STICKY
                }

                val startClipMs = intent.getLongExtra(EXTRA_START_CLIP_MS, 0L)
                val tl = runCatching {
                    PromptTimeline(
                        offsetsMs = offsets.map { it.toLong() * 1000L },
                        clipDurationsMs = clipDurations.toList(),
                        totalMs = totalSeconds.toLong() * 1000L,
                        // 启动音塞在第一段静音里：不占用计划提示的位置，也不让后续时刻位移
                        startClipMs = startClipMs,
                    )
                }.getOrElse { err ->
                    failAndStop("时间轴构建失败：${err.message ?: err.javaClass.simpleName}")
                    return START_NOT_STICKY
                }
                timeline = tl
                // 通知的走表基准：从「已专注 elapsed」倒推墙钟起点，
                // 这样即便从磁盘恢复（elapsed>0）通知也显示真实时长
                chronoBaseMs = System.currentTimeMillis() - startElapsedMs
                pausedAtMs = if (playWhenReady) 0L else System.currentTimeMillis()
                val firstFactory = clipMediaSourceFactory(resId)
                val secondFactory = clipMediaSourceFactory(resIdSecond)
                // 启动音：用「第二声」的音色（清亮、提示“已开始”），
                // 不传或为 0 时（恢复会话）不插启动音
                android.util.Log.i(
                    TAG,
                    "ACTION_START resFirst=$resId resSecond=$resIdSecond offsets=${offsets.size} " +
                        "startClip=${startClipMs}ms total=${totalSeconds}s elapsed=${startElapsedMs}ms " +
                        "mediaVolume=${mediaVolumePercent()}%",
                )
                try {
                    val sources = buildMediaSources(tl, firstFactory, secondFactory)
                    startPlaybackSafely(
                        exo = exo,
                        tl = tl,
                        sources = sources,
                        startElapsedMs = startElapsedMs,
                        shouldPlay = playWhenReady,
                    )
                } catch (t: Throwable) {
                    android.util.Log.e(TAG, "ACTION_START playback failed", t)
                    failAndStop("媒体播放启动失败：${t.message ?: t.javaClass.simpleName}", exo)
                    return START_NOT_STICKY
                }
                // 一切顺利也不先自称 RUNNING —— onPlaybackStateChanged 回来再标
            }

            ACTION_RESUME -> {
                playWhenReady = true
                try {
                    try {
                        exo.playWhenReady = true
                    } catch (se: SecurityException) {
                        android.util.Log.w(TAG, "ACTION_RESUME hit SecurityException, retrying with WAKE_MODE_NONE", se)
                        runCatching { exo.setWakeMode(C.WAKE_MODE_NONE) }
                        exo.playWhenReady = true
                    }
                    // 暂停期间的时间不算专注：把基准往后平移
                    if (pausedAtMs > 0L) {
                        chronoBaseMs += (System.currentTimeMillis() - pausedAtMs).coerceAtLeast(0L)
                        pausedAtMs = 0L
                    }
                    refreshPromptNotification()
                } catch (t: Throwable) {
                    android.util.Log.e(TAG, "ACTION_RESUME failed", t)
                    failAndStop("恢复播放失败：${t.message ?: t.javaClass.simpleName}", exo)
                    return START_NOT_STICKY
                }
            }

            ACTION_PAUSE -> {
                playWhenReady = false
                runCatching { exo.playWhenReady = false }
                if (pausedAtMs <= 0L) pausedAtMs = System.currentTimeMillis()
                PromptRuntime.mediaActive = false
                PromptRuntime.setGuard(PromptGuard.PAUSED)
                refreshPromptNotification()
            }

            ACTION_SEEK -> {
                val elapsedMs = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L)
                runCatching { timeline?.let { tl -> seekToElapsed(exo, tl, elapsedMs) } }
            }

            ACTION_STOP -> {
                runCatching {
                    exo.stop()
                    exo.clearMediaItems()
                }
                timeline = null
                PromptRuntime.mediaActive = false
                PromptRuntime.setGuard(PromptGuard.STOPPED)
                stopForegroundSafely()
            }

            else -> if (exo.mediaItemCount == 0) stopForegroundSafely()
        }
        return START_NOT_STICKY
    }

    /** 用户划掉任务卡片：没有在播就真的停，在播就继续（保障不能因为划卡片而消失） */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val exo = player
        if (exo == null || !exo.isPlaying || exo.mediaItemCount == 0) {
            stopForegroundSafely()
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
                ServiceCompat.startForeground(
                    this,
                    PROMPT_NOTIF_ID,
                    buildSteadyNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            }.onSuccess {
                foregroundPromoted = true
            }.onFailure { t ->
                android.util.Log.e(TAG, "startForeground failed in onUpdateNotification", t)
                failAndStop("前台媒体服务启动受限")
            }
        }
    }

    private fun hasWakeLockPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.WAKE_LOCK) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 交替的静音与素材条目：只有 clip 是真的，静音是合成 MediaSource。
     * 若个别 ROM 在持有权限的情况下仍拦截 WakeLock 抛 SecurityException，
     * 立即降级到 `WAKE_MODE_NONE` 重试一次，绝不让服务崩溃。
     */
    private fun startPlaybackSafely(
        exo: ExoPlayer,
        tl: PromptTimeline,
        sources: List<MediaSource>,
        startElapsedMs: Long,
        shouldPlay: Boolean,
    ) {
        fun applyAndPrepare() {
            exo.setMediaSources(sources)
            exo.playWhenReady = shouldPlay
            exo.prepare()
            // 从墙钟 elapsed 对齐到序列条目/位置（恢复/重播不重播旧提示）
            if (startElapsedMs > 0) {
                seekToElapsed(exo, tl, startElapsedMs)
            }
        }
        try {
            applyAndPrepare()
        } catch (se: SecurityException) {
            android.util.Log.w(TAG, "Playback start hit SecurityException, retrying with WAKE_MODE_NONE", se)
            runCatching { exo.setWakeMode(C.WAKE_MODE_NONE) }
            applyAndPrepare()
        }
    }

    private fun failAndStop(reason: String, exo: ExoPlayer? = null) {
        runCatching {
            exo?.stop()
            exo?.clearMediaItems()
        }
        timeline = null
        PromptRuntime.mediaActive = false
        PromptRuntime.setGuard(PromptGuard.ERROR)
        PromptEngineHolder.reportFailure(reason)
        stopForegroundSafely()
    }

    private fun stopForegroundSafely() {
        cancelNotifTick()
        cancelAutoResumeTick()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundPromoted = false
        stopSelf()
    }

    private fun scheduleAutoResume(exo: ExoPlayer) {
        cancelAutoResumeTick()
        val r = Runnable {
            if (playWhenReady && timeline != null && !exo.isPlaying && exo.playbackState == Player.STATE_READY) {
                runCatching {
                    exo.playWhenReady = true
                    exo.play()
                }
            }
        }
        autoResumeTick = r
        mainHandler.postDelayed(r, 1_000L)
    }

    private fun cancelAutoResumeTick() {
        autoResumeTick?.let { mainHandler.removeCallbacks(it) }
        autoResumeTick = null
    }

    override fun onDestroy() {
        isAlive = false
        foregroundPromoted = false
        cancelNotifTick()
        // 把所有待执行的通知刷新任务一并清掉（否则服务销毁后 Runnable 还会醒来刷通知）
        mainHandler.removeCallbacksAndMessages(null)
        PromptRuntime.mediaActive = false
        timeline = null
        mediaSession?.run {
            release()
            mediaSession = null
        }
        player?.release()
        player = null
        super.onDestroy()
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    private val rawDataSourceFactory: DataSource.Factory by lazy {
        DataSource.Factory { RawResourceDataSource(this) }
    }

    private val mp3ExtractorsFactory: ExtractorsFactory =
        ExtractorsFactory { arrayOf(Mp3Extractor()) }

    /** 仅支持本地 res/raw MP3 的 ProgressiveMediaSource 工厂（配合 SilenceMediaSource，零外部解封装依赖） */
    private fun mp3MediaSourceFactory(): ProgressiveMediaSource.Factory =
        ProgressiveMediaSource.Factory(rawDataSourceFactory, mp3ExtractorsFactory)

    /** 用 raw 资源构建 ProgressiveMediaSource 工厂；原始 MP3 不经任何转码 */
    private fun clipMediaSourceFactory(resId: Int): () -> ProgressiveMediaSource {
        val factory = mp3MediaSourceFactory()
        val uri = RawResourceDataSource.buildRawResourceUri(resId)
        android.util.Log.i(TAG, "clipMediaSource resId=$resId uri=$uri")
        return {
            factory.createMediaSource(MediaItem.fromUri(uri))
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

    /**
     * 常驻通知：等待阶段让系统自己走表（已专注多久），微休息阶段切成秒级倒数。
     *
     * 旧版写的是「到点会响两声；暂停或停止会同步停音」—— 那是一句说明书，
     * 用户看一遍就再也不会读第二遍，之后每次下拉都占着一行却不提供任何信息。
     * 换成计时后，下拉就能知道“这段已经走了多久”，不用点进 App。
     *
     * 刻意**不显示下一条提示的倒计时**：那是随机的，摆出来就会被盯着等。
     */
    private fun openPromptPendingIntent(): PendingIntent {
        val route = if (runCatching { AppGraph.promptEngine.standaloneSnapshot.value?.idle == false }.getOrDefault(false)) {
            AppRoutes.PROMPT_RUN
        } else {
            AppRoutes.FOCUS
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AppRoutes.EXTRA_ROUTE, route)
        }
        return PendingIntent.getActivity(
            this,
            REQ_OPEN_PROMPT_MEDIA,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildSteadyNotification(): android.app.Notification {
        val openApp = openPromptPendingIntent()
        val now = System.currentTimeMillis()
        val elapsed = elapsedForNotif(now)
        val content = PromptNotifContent.of(
            elapsedMs = elapsed,
            microBreakRemainingMs = timeline?.microBreakRemainingMs(elapsed),
            paused = pausedAtMs > 0L,
            nowMs = now,
        )
        return NotificationCompat.Builder(
            this,
            com.huelpocket.app.focus.PomodoroNotifications.CHANNEL_TIMER,
        )
            .setSmallIcon(com.huelpocket.app.R.drawable.ic_stat_focus)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setOngoing(true)
            // 静默更新：内容变了也不响铃、不震动、不弹横幅
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setShowWhen(content.usesChronometer)
            .setWhen(content.whenMs)
            .setUsesChronometer(content.usesChronometer)
            .setContentIntent(openApp)
            .build()
    }

    /** 已专注毫秒数（暂停不推进）；没有时间轴时返回 0 */
    private fun elapsedForNotif(nowMs: Long): Long {
        if (timeline == null) return 0L
        val base = if (pausedAtMs > 0L) pausedAtMs else nowMs
        return (base - chronoBaseMs).coerceAtLeast(0L)
    }

    /**
     * 重算并重发常驻通知，同时安排好下一次刷新。
     *
     * 只有「微休息倒计时」需要每秒一次 —— 等待阶段是系统自己在走表，不需要刷。
     * 微休息结束（第二声响起）后播放器会发 transition 回调，那时再刷一次回到走表状态。
     */
    private fun hasPostNotificationsPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun refreshPromptNotification() {
        if (!foregroundPromoted) return
        val now = System.currentTimeMillis()
        val elapsed = elapsedForNotif(now)
        val breakLeft = timeline?.microBreakRemainingMs(elapsed)
        if (hasPostNotificationsPermission() &&
            androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        ) {
            try {
                // 没有通知权限时 notify() 会抛 SecurityException（Android 13+ 需运行时授权）。
                // 这里每秒都会被调到（微休息倒计时），不先判权限会让一次拒绝变成连环崩溃。
                androidx.core.app.NotificationManagerCompat.from(this)
                    .notify(PROMPT_NOTIF_ID, buildSteadyNotification())
            } catch (se: SecurityException) {
                android.util.Log.w(TAG, "refreshPromptNotification denied", se)
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "refreshPromptNotification failed", t)
            }
        }
        cancelNotifTick()
        // 只有微休息的秒级倒数需要刷；等待阶段是 SystemUI 自己走表，不再唤醒进程
        if (breakLeft != null && pausedAtMs <= 0L) {
            val r = Runnable { refreshPromptNotification() }
            notifTick = r
            mainHandler.postDelayed(r, 1_000L)
        }
    }

    private fun cancelNotifTick() {
        notifTick?.let { mainHandler.removeCallbacks(it) }
        notifTick = null
    }

    companion object {
        private const val TAG = "FocusMedia"
        private const val MAX_AUTO_RESUME_RETRIES = 3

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
        const val EXTRA_VIBRATE = "vibrate"
        const val EXTRA_HAPTIC_INTENSITY = "haptic_intensity"

        /** 进程活着的标记：进程一旦被杀，重启后自然为 false，兜底链路据此接管 */
        @Volatile
        var isAlive: Boolean = false
            private set

        /** 启动音时长（ms）；>0 时在时间轴最前面插一声“会话已开始” */
        const val EXTRA_START_CLIP_MS = "start_clip_ms"

        /** 手动前台通知的 ID：刻意避开番茄钟倒计时（1001）等既有 ID */
        const val PROMPT_NOTIF_ID = 1010

        /** 独立于 PomodoroNotifications（2001..2003）的 PendingIntent requestCode */
        private const val REQ_OPEN_PROMPT_MEDIA = 2010
    }
}
