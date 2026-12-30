package com.huelpocket.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.ui.nav.AppNav
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.theme.HUELPocketTheme
import com.huelpocket.app.ui.theme.resolveAppColorScheme
import com.huelpocket.app.ui.widget.Widgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /**
     * 桌面小组件带进来的目标路由（点课表 → 课表页、点电量 → 电费页、点余额 → 校园卡页）。
     *
     * [routeToken] 每收到一次组件点击就 +1。**必须有个会变的 key**：同一个路由连点两次时
     * 只看路由字符串是看不出区别的，`LaunchedEffect` 不会重跑，用户会觉得"点组件没反应"。
     *
     * 路由本身**不置空**：转屏、切深浅色这类 Activity 重建时不该再跳一次 ——
     * effect 的 key 是 (路由, token)，重建后两者都没变，自然不会重跑。
     */
    private var widgetRoute by mutableStateOf<String?>(null)
    private var routeToken by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        consumeWidgetRoute(intent)

        // ── 消灭冷启动的"中性灰闪" ──
        // DataStore 是异步的，第一帧必然拿不到它；以前这里用 UiPrefs() 默认值先画一帧中性灰，
        // 再跳变到用户真实主题。现在先从同步镜像（SharedPreferences，< 1ms）取一份真实快照：
        // 1) 把**原生 window 底色**也刷成用户主题的 surface —— 连 Compose 第一帧之前的那块
        //    系统窗口表面都是对的；
        // 2) 再把同一份快照作为 collectAsStateWithLifecycle 的 initialValue，首帧即是终态。
        val initialPrefs = AppGraph.uiPrefsStore.readBootSnapshot()
        val systemDark = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialDark = when (initialPrefs.darkMode) {
            DarkMode.SYSTEM -> systemDark
            DarkMode.LIGHT -> false
            DarkMode.DARK -> true
        }
        val initialScheme = resolveAppColorScheme(
            context = this,
            palette = initialPrefs.colorPalette,
            dark = initialDark,
        )
        window.decorView.setBackgroundColor(initialScheme.surface.toArgb())

        setContent {
            // 配色与深浅色是全局设置，直接在这里喂给主题（改完立刻全应用生效）
            val prefs by AppGraph.uiPrefsStore.flow
                .collectAsStateWithLifecycle(initialValue = initialPrefs)
            HUELPocketTheme(
                darkMode = prefs.darkMode,
                style = prefs.themeStyle,
                palette = prefs.colorPalette,
                serifHeadlines = prefs.serifHeadlines,
                // 柔雾氛围壁纸层：开关与浓淡都从偏好来，改完立刻全应用生效
                ambientWallpaper = prefs.ambientWallpaper,
                ambientWallpaperIntensity = prefs.ambientWallpaperIntensity,
            ) {
                // 首次启动先看用户须知（勾选确认后写 flag，之后不再弹）；关于页可重看全文
                var firstRunAck by remember {
                    mutableStateOf(
                        com.huelpocket.app.ui.about.FirstRunNoticePrefs.acknowledged(this),
                    )
                }
                // 仅全新安装生效：同意用户须知后紧接着自动播放一次 4 页新手引导；
                // 老用户覆盖升级（firstRunAck 已为 true）不打扰，随时可在「设置 → 使用指南」重看。
                var showFirstRunTutorial by remember { mutableStateOf(false) }

                if (!firstRunAck) {
                    com.huelpocket.app.ui.about.FirstRunNotice(
                        viewOnly = false,
                        onAcknowledge = {
                            com.huelpocket.app.ui.about.FirstRunNoticePrefs.setAcknowledged(this)
                            firstRunAck = true
                            if (!com.huelpocket.app.ui.onboarding.OnboardingPrefs.isCompleted(this)) {
                                showFirstRunTutorial = true
                            }
                        },
                        onDismiss = {},
                    )
                } else if (showFirstRunTutorial) {
                    com.huelpocket.app.ui.onboarding.OnboardingTutorialScreen(
                        initialPage = 0,
                        isReplay = false,
                        onFinish = {
                            com.huelpocket.app.ui.onboarding.OnboardingPrefs.markCompleted(this)
                            showFirstRunTutorial = false
                        },
                    )
                } else {
                    AppNav(
                        initialRoute = widgetRoute,
                        routeToken = routeToken,
                    )
                    // 开了上课提醒却没进省电白名单时主动弹一次（一天最多一次）。
                    // 放在用户须知之后：第一次打开 App 先看须知，别两件事叠在一起。
                    com.huelpocket.app.ui.components.BatteryGuideHost(uiPrefs = prefs)
                }
            }
        }

        // 打开 App 就顺手把桌面组件刷一遍。
        //
        // 为什么必须在这里做：组件自己不能随时刷新（系统的定时刷新下限是 30 分钟），
        // 所以"用户刚同步完课表 / 刚查完余额 / 刚改完配色"这些时刻，
        // 只有 App 醒着的时候才能把桌面推到最新。
        // 顺带一个好处：从组件点进来必然会走到这里，于是"点组件"同时完成了刷新和导航。
        // 失败也无所谓（组件保持上一次的内容），所以整个调用包在 runCatching 里 ——
        // 桌面组件的问题绝不该影响 App 本身。
        lifecycleScope.launch {
            runCatching { Widgets.refreshAll(this@MainActivity) }
        }
        // 开屏顺便问一次 GitHub 有没有新 release（更多页「检测更新」与 dock 角标用）。
        // 失败无声：红点不误报、不弹打扰；详见 data.update.UpdateCenter。失败也无所谓。
        runCatching { com.huelpocket.app.data.update.UpdateCenter.checkSilently() }
        // 清理历史应用内更新留下的旧安装包缓存，迁至 IO 线程避免首帧触发磁盘与单例初始化开销
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { com.huelpocket.app.data.update.ApkUpdateDownloader.cleanupOldApks(applicationContext) }
        }
    }

    override fun onStart() {
        super.onStart()
        // 若进程此前由后台广播/小组件冷启动而跳过 FGS 拉起，回到前台时安全补齐前台服务
        runCatching { AppGraph.pomodoroEngine.ensureForegroundServiceIfRunning() }
        runCatching { AppGraph.promptEngine.ensureForegroundServiceIfRunning() }
        // 长期驻留后台切回前台时，距上次检查超过 2 小时则静默重查一次更新
        runCatching { com.huelpocket.app.data.update.UpdateCenter.checkSilentlyIfStale() }
        // 若此前在断网期间有待补传的学习记录，或距上次拉取超过 5 分钟，切回前台时在 IO 线程静默同步
        runCatching { AppGraph.webDavSyncManager.syncOnForeground() }
    }

    /**
     * 组件点击是 `PendingIntent.getActivity`，两种到达方式都要接：
     *  · App 没在运行时 → `onCreate`；
     *  · App 已经在运行时 → `onNewIntent`（组件的 Intent 带 CLEAR_TOP，系统会重建本 Activity）。
     * 只处理 `onCreate` 的话，第二种情况会被静默丢掉。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWidgetRoute(intent)
    }

    private fun consumeWidgetRoute(intent: Intent?) {
        val route = intent?.getStringExtra(AppRoutes.EXTRA_ROUTE) ?: return
        // 读完就把 extra 从 Intent 里删掉：这条 Intent 会被系统留着，
        // 重建时不该再取到它（否则每次重建都要跳一次）
        intent.removeExtra(AppRoutes.EXTRA_ROUTE)
        widgetRoute = route
        routeToken++
    }
}
