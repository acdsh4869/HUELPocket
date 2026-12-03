package com.huelpocket.app.ui.nav

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.update.AppUpdate
import com.huelpocket.app.data.update.UpdateCenter
import com.huelpocket.app.ui.about.AboutScreen
import com.huelpocket.app.ui.campus.CampusScreen
import com.huelpocket.app.ui.diag.DiagnosticsScreen
import com.huelpocket.app.ui.focus.FocusBoardScreen
import com.huelpocket.app.ui.focus.FocusScreen
import com.huelpocket.app.ui.focus.PromptMiniBar
import com.huelpocket.app.ui.focus.PromptRunningScreen
import com.huelpocket.app.ui.focus.PromptStandaloneScreen
import com.huelpocket.app.ui.focus.PromptStatusViewModel
import com.huelpocket.app.ui.login.LoginScreen
import com.huelpocket.app.ui.schedule.BackgroundCropScreen
import com.huelpocket.app.ui.schedule.CourseOverviewScreen
import com.huelpocket.app.ui.schedule.DisplaySettingsScreen
import com.huelpocket.app.ui.schedule.ScheduleTabScreen
import com.huelpocket.app.ui.settings.AppearanceScreen
import com.huelpocket.app.ui.schedule.WallpaperLayers
import com.huelpocket.app.ui.schedule.rememberScheduleBackground
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme



enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    SCHEDULE(AppRoutes.SCHEDULE, "总览", Icons.Filled.CalendarMonth),
    STUDY(AppRoutes.STUDY, "学习", Icons.Filled.MenuBook),
    LIFE(AppRoutes.LIFE, "生活", Icons.Filled.CreditCard),
    MINE(AppRoutes.MINE, "设置", Icons.Filled.Settings),
}

/**
 * tab 切换过渡的时长与曲线。
 *
 * 只在「两端都是 tab」时生效；任一端是二级页（登录/外观/专注/裁剪…）时走 [SECONDARY_ANIM_MS]。
 */
private const val TAB_ANIM_MS = 240

/**
 * 二级页进/出时长。
 *
 * 之前这里没有显式声明，二级页用的是 NavHost 默认的 `fadeIn/fadeOut` **700ms**。
 * 700ms 在真机上就是「点进去要等一下」「退出也要等一下」，
 * 而 tab 切换特意调到了 240ms —— 两者放一起对比，拖沓感特别明显。
 *
 * 280ms：与 tab 的 240ms 同一量级（差 40ms，看不出不一致），
 * 又足够长到不显得“硬切”（低于 200ms 淡入淡出会像闪一下）。
 */
private const val SECONDARY_ANIM_MS = 280

/** 端点是 tab 时返回其在 dock 里的序号，否则 -1 */
private fun tabIndexOf(entry: NavBackStackEntry): Int {
    val route = entry.destination.route
    return Destination.entries.indexOfFirst { it.route == route }
}

/** 目标在右侧 = +1，目标在左侧 = -1；任一端不是 tab 或同一 tab = null */
private fun tabShift(initial: NavBackStackEntry, target: NavBackStackEntry): Int? {
    val from = tabIndexOf(initial)
    val to = tabIndexOf(target)
    if (from < 0 || to < 0 || from == to) return null
    return if (to > from) 1 else -1
}

/** 总览课表网格本身有横向滚动，只在它参与的 tab 切换中使用横滑。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.useHorizontalTabSlide(): Boolean =
    initialState.destination.route == Destination.SCHEDULE.route ||
        targetState.destination.route == Destination.SCHEDULE.route

/**
 * 二级页（任一端不是 tab）的入场：淡入 + 极轻微的上浮。
 *
 * 不用 `return null` 交给 NavHost 默认过渡 —— 那样就是 700ms 淡入淡出，太拖。
 * 轻微上浮（屏高 4%）让“进入了新页面”这件事有方向感，而不是单纯的透明度变化。
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.secondaryEnter(): EnterTransition =
    fadeIn(tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing)) +
        slideInVertically(
            animationSpec = tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing),
            initialOffsetY = { height -> height / 25 },
        )

/** 二级页出场：淡出，不位移 —— 退场还带位移会让人觉得页面在“跑”，反而慢 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.secondaryExit(): ExitTransition =
    fadeOut(tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing))

/** 新页入场：总览按 dock 方向横滑，其他 tab 从下方滑入，避免与课表网格手势冲突。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabEnter(): EnterTransition? {
    val shift = tabShift(initialState, targetState) ?: return null
    return if (useHorizontalTabSlide()) {
        slideInHorizontally(
            animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
            initialOffsetX = { width -> if (shift > 0) width / 4 else -width / 4 },
        ) + fadeIn(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
    } else {
        slideInVertically(
            animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
            initialOffsetY = { height -> height / 4 },
        ) + fadeIn(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
    }
}

/** 旧页退场：总览朝反方向横移，其他 tab 向上滑出。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabExit(): ExitTransition? {
    val shift = tabShift(initialState, targetState) ?: return null
    return if (useHorizontalTabSlide()) {
        slideOutHorizontally(
            animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
            targetOffsetX = { width -> if (shift > 0) -width / 10 else width / 10 },
        ) + fadeOut(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
    } else {
        slideOutVertically(
            animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
            targetOffsetY = { height -> -height / 10 },
        ) + fadeOut(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
    }
}

/** 非 tab 的全屏页面：这些路由下不显示底部导航栏 */
private const val ROUTE_LOGIN = "login"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_OVERVIEW = "course_overview"
private const val ROUTE_DISPLAY = "display_settings"
private const val ROUTE_FOCUS_BOARD = "focus_board"
private const val ROUTE_BG_CROP = "background_crop"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_APPEARANCE = "appearance"
private const val ROUTE_FOCUS = AppRoutes.FOCUS
private const val ROUTE_PROMPT = AppRoutes.PROMPT
private const val ROUTE_PROMPT_RUN = AppRoutes.PROMPT_RUN

/** "重新裁剪"时用这个占位值代替相册 URI */
private const val CROP_SOURCE_SAVED = "saved"

@Composable
fun AppNav(initialRoute: String? = null, routeToken: Int = 0) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val dockController = remember { BottomDockVisibilityController() }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val isImeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val navBarInsets = WindowInsets.navigationBars
    val navBarBottomDp by remember(navBarInsets, density) {
        derivedStateOf { with(density) { navBarInsets.getBottom(this).toDp() } }
    }
    // 胶囊 56dp + 上下边距 16dp + 呼吸 16dp = 88dp，再叠加真实系统导航栏高度（兼顾三键导航 48dp 与手势条）
    val dynamicDockClearance = DOCK_BASE_CLEARANCE + navBarBottomDp
    val isTabRoute = Destination.entries.any { it.route == currentRoute }
    val dockAllowed = isTabRoute && !dockController.isHiddenByChild
    // 软键盘弹出或进入全屏 WebView/登录子页时隐藏底部悬浮 Dock
    val showBottomBar = dockAllowed && !isImeVisible

    /**
     * 切到某个 tab。所有“进 tab”的路径都走这里，避免 tab 状态被压栈污染。
     */
    fun switchTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(initialRoute, routeToken) {
        if (initialRoute == null) return@LaunchedEffect
        if (Destination.entries.any { it.route == initialRoute }) {
            switchTab(initialRoute)
        } else {
            navController.navigate(initialRoute) {
                launchSingleTop = true
            }
        }
    }

    // 返回优先级（体检 #12）：非总览 tab 根页面按返回 → 先回总览 tab（原实现空操作
    // 「停留当前 tab」，返回键像坏了）；在总览根页面再返回才交给系统退出 App。
    // 二级页由各自 BackHandler 处理，不受影响。
    if (Destination.entries.any { it.route == currentRoute } &&
        currentRoute != Destination.SCHEDULE.route
    ) {
        androidx.activity.compose.BackHandler(enabled = true) {
            switchTab(Destination.SCHEDULE.route)
        }
    }

    val context = LocalContext.current
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    // 壁纸只认「课表」这一页；切到别的 tab 就不画
    val wallpaperActive = currentRoute == Destination.SCHEDULE.route && prefs.backgroundPath != null
    val wallpaper = rememberScheduleBackground(
        context = context,
        path = prefs.backgroundPath.takeIf { wallpaperActive },
        version = prefs.backgroundVersion,
    )

    // 更新红点只挂在「我的」图标上
    val currentVersion = remember { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsState(initial = null)
    val mutedVersion by UpdateCenter.mutedVersion.collectAsState(initial = null)
    val hasUpdate = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)

    // 独立随机提示音会话：迷你条与微光都订阅同一个 Flow
    val promptVm: PromptStatusViewModel = viewModel()
    // 顶层只关心“迷你条要不要出现”这一个布尔值。
    //
    // 之前直接订阅 `promptVm.ui`（整份 StandaloneUi，每秒随心跳刷新一次），
    // 而它是在 AppNav 的 composable 作用域里被读取的 —— 于是会话运行期间
    // **整个导航骨架每秒重组一次**（连带 CompositionLocalProvider、NavHost 重新执行），
    // 只为了算一个 `active`。
    //
    // map + distinctUntilChanged 把每秒变化挡在门外：只有 active 真的翻转时才发一次，
    // 其余每秒的 remainingSeconds / progress 变化不会触发顶层重组。
    val miniBarVisible by remember(promptVm) {
        promptVm.ui
            .map { it.active }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    // 迷你条本身的 UI（剩余时间 / 进度）不在这里订阅 —— 见 [PromptMiniBarSlot]，
    // 否则每秒变化仍会把这个作用域标记为脏。

    // 提示音响一下 → 四周一次淡光；collect 到就置 1，700ms 后回落，交给 tween 做平滑
    var glow by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        AppGraph.promptEngine.beats.collect {
            glow = 1f
            kotlinx.coroutines.delay(700)
            glow = 0f
        }
    }
    val glowAlpha by animateFloatAsState(
        targetValue = glow,
        animationSpec = tween(600),
        label = "promptGlow",
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        if (wallpaperActive && wallpaper != null) {
            WallpaperLayers(image = wallpaper, prefs = prefs)
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent,
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                // ⚠️ 嵌入式 Tab 页面没有自己的 Surface，LocalContentColor 会保持默认黑色，
                // 暗色模式下所有未显式指定颜色的文字/图标都不可见（第七轮实测缺陷）。
                // 这里统一注入 onSurface 语义色；背景保持透明不破坏课表壁纸。
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    LocalBottomDockController provides dockController,
                    // 迷你条出现时页面内容区要多避让一截，否则最后一张卡片会被它压住；
                    // 全屏子页（WebView/登录等）隐藏 Dock 时清零余量，避免与 imePadding 产生双重留白
                    LocalDockClearance provides when {
                        !dockAllowed -> 0.dp
                        miniBarVisible -> dynamicDockClearance + MINI_BAR_CLEARANCE
                        else -> dynamicDockClearance
                    },
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = Destination.SCHEDULE.route,
                        // 二级页的默认过渡：280ms 淡入 + 极轻上浮。
                        // 放在 NavHost 层而不是逐个 composable 写：
                        // ① 二级页有十几个，逐个写必然漏；
                        // ② tab 的 tabEnter()/tabExit() 在“任一端不是 tab”时返回 null，
                        //    正好回退到这里 —— 一处定义就同时覆盖了「进二级页」和「从二级页返回」。
                        enterTransition = { secondaryEnter() },
                        exitTransition = { secondaryExit() },
                        popEnterTransition = { secondaryEnter() },
                        popExitTransition = { secondaryExit() },
                    ) {
                    composable(
                        route = Destination.SCHEDULE.route,
                        // tab↔tab：按 dock 顺序做方向滑动；与二级页之间返回 null，沿用 NavHost 默认淡入淡出
                        enterTransition = { tabEnter() },
                        exitTransition = { tabExit() },
                        popEnterTransition = { tabEnter() },
                        popExitTransition = { tabExit() },
                    ) {
                        ScheduleTabScreen(
                            onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                            onOpenOverview = { semesterId ->
                                navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                            },
                            onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                            onOpenFocus = { navController.navigate(ROUTE_FOCUS) },
                            onOpenPrompt = { navController.navigate(ROUTE_PROMPT) },
                            onOpenStudyBoard = { navController.navigate(ROUTE_FOCUS_BOARD) },
                            onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                        )
                    }
                    composable(
                        route = Destination.STUDY.route,
                        // tab↔tab：按 dock 顺序做方向滑动；与二级页之间返回 null，沿用 NavHost 默认淡入淡出
                        enterTransition = { tabEnter() },
                        exitTransition = { tabExit() },
                        popEnterTransition = { tabEnter() },
                        popExitTransition = { tabExit() },
                    ) {
                        com.huelpocket.app.ui.study.StudyScreen()
                    }
                    composable(
                        route = Destination.LIFE.route,
                        // tab↔tab：按 dock 顺序做方向滑动；与二级页之间返回 null，沿用 NavHost 默认淡入淡出
                        enterTransition = { tabEnter() },
                        exitTransition = { tabExit() },
                        popEnterTransition = { tabEnter() },
                        popExitTransition = { tabExit() },
                    ) {
                        com.huelpocket.app.ui.life.LifeScreen()
                    }
                    composable(
                        route = Destination.MINE.route,
                        // tab↔tab：按 dock 顺序做方向滑动；与二级页之间返回 null，沿用 NavHost 默认淡入淡出
                        enterTransition = { tabEnter() },
                        exitTransition = { tabExit() },
                        popEnterTransition = { tabEnter() },
                        popExitTransition = { tabExit() },
                    ) {
                        CampusScreen(
                            onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                            onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                            onOpenAbout = { navController.navigate(ROUTE_ABOUT) },
                            onOpenAppearance = { navController.navigate(ROUTE_APPEARANCE) },
                            onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                        )
                    }
                    composable(ROUTE_FOCUS) {
                        FocusScreen(onOpenStats = { navController.navigate(ROUTE_FOCUS_BOARD) })
                    }
                    composable(route = ROUTE_PROMPT) {
                        PromptStandaloneScreen(
                            onBack = { navController.popBackStack() },
                            onOpenRunning = {
                                navController.navigate(ROUTE_PROMPT_RUN) {
                                    // 用运行页替换表单页：从运行页返回应回到「今天」，而不是又看到表单
                                    popUpTo(ROUTE_PROMPT) { inclusive = true }
                                }
                            },
                        )
                    }
                    composable(ROUTE_PROMPT_RUN) {
                        PromptRunningScreen(
                            onBack = { navController.popBackStack() },
                            onFinished = { navController.popBackStack() },
                        )
                    }
                    composable(ROUTE_APPEARANCE) {
                        AppearanceScreen(onBack = { navController.popBackStack() })
                    }
                    composable(ROUTE_ABOUT) {
                        AboutScreen(onBack = { navController.popBackStack() })
                    }
                    composable(
                        route = "$ROUTE_OVERVIEW/{semesterId}",
                        arguments = listOf(navArgument("semesterId") { type = NavType.IntType }),
                    ) { entry ->
                        val semesterId = entry.arguments?.getInt("semesterId") ?: return@composable
                        CourseOverviewScreen(
                            semesterId = semesterId,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(ROUTE_DISPLAY) {
                        DisplaySettingsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenOverview = { semesterId ->
                                navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                            },
                        )
                    }
                    composable(ROUTE_FOCUS_BOARD) {
                        FocusBoardScreen(onBack = { navController.popBackStack() })
                    }
                    composable(ROUTE_LOGIN) {
                        LoginScreen(
                            onDone = { navController.popBackStack() },
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(ROUTE_DIAGNOSTICS) {
                        // 发版卫生：诊断页（登录态/菜单侦察）只在 debug 包可达，release 不可入
                        if (com.huelpocket.app.BuildConfig.DEBUG) {
                            DiagnosticsScreen(onBack = { navController.popBackStack() })
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("该页面仅在内测版本中开放")
                            }
                        }
                    }
                    composable(
                        route = "$ROUTE_BG_CROP/{source}",
                        arguments = listOf(navArgument("source") { type = NavType.StringType }),
                    ) { entry ->
                        val raw = entry.arguments?.getString("source") ?: return@composable
                        BackgroundCropScreen(
                            sourceUri = if (raw == CROP_SOURCE_SAVED) null else Uri.parse(Uri.decode(raw)),
                            useSavedSource = raw == CROP_SOURCE_SAVED,
                            onSaved = { navController.popBackStack() },
                            onBack = { navController.popBackStack() },
                        )
                    }
                }

                if (showBottomBar) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (miniBarVisible) {
                            // 把订阅关在独立 composable 里：promptUi 每秒变化只重组 PromptMiniBar 自身，
                            // 不会连带重组外层 Column（dock）与 NavHost。
                            PromptMiniBarSlot(
                                vm = promptVm,
                                onOpen = {
                                    navController.navigate(ROUTE_PROMPT_RUN) { launchSingleTop = true }
                                },
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        val selectedIndex = Destination.entries
                            .indexOfFirst { it.route == currentRoute }
                            .coerceAtLeast(0)
                        val latestRoute by rememberUpdatedState(currentRoute)
                        val latestSwitchTab by rememberUpdatedState(::switchTab)
                        var dragSlotFraction by remember { mutableStateOf<Float?>(null) }
                        val indicatorSlot = remember { Animatable(selectedIndex.toFloat()) }

                        LaunchedEffect(dragSlotFraction, selectedIndex) {
                            val dragging = dragSlotFraction
                            if (dragging != null) {
                                indicatorSlot.snapTo(dragging)
                            } else {
                                indicatorSlot.animateTo(
                                    targetValue = selectedIndex.toFloat(),
                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                )
                            }
                        }

                        GlassSurface(
                            shape = GlassTheme.shapes.capsule,
                            level = GlassLevel.Chrome,
                            contentColor = GlassTheme.colors.textPrimary,
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                                .fillMaxWidth()
                                .height(56.dp),
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    // key = Unit：拖拽中途切换 Tab 时 currentRoute 变化，绝不中断手势，
                                    // 才能实现一滑到底跨多格「指哪切哪」。点击图标仍由子级 clickable 处理。
                                    .pointerInput(Unit) {
                                        val count = Destination.entries.size
                                        val tracker = VelocityTracker()
                                        val flingVelocityPx = 500.dp.toPx()
                                        var startSlot = 0
                                        var lastHoveredSlot = 0
                                        var currentX = 0f
                                        var totalDrag = 0f

                                        fun slotAt(x: Float): Int {
                                            val width = size.width.toFloat().coerceAtLeast(1f)
                                            return ((x / width) * count).toInt().coerceIn(0, count - 1)
                                        }

                                        fun fractionAt(x: Float): Float {
                                            val width = size.width.toFloat().coerceAtLeast(1f)
                                            return ((x / width) * count - 0.5f).coerceIn(0f, (count - 1).toFloat())
                                        }

                                        detectHorizontalDragGestures(
                                            onDragStart = { offset ->
                                                tracker.resetTracking()
                                                currentX = offset.x
                                                totalDrag = 0f
                                                startSlot = Destination.entries
                                                    .indexOfFirst { it.route == latestRoute }
                                                    .coerceAtLeast(0)
                                                lastHoveredSlot = slotAt(currentX)
                                                dragSlotFraction = fractionAt(currentX)
                                                if (lastHoveredSlot != startSlot) {
                                                    latestSwitchTab(Destination.entries[lastHoveredSlot].route)
                                                }
                                            },
                                            onDragEnd = {
                                                val velocity = tracker.calculateVelocity().x
                                                // 若短距快甩没跨过格线，按方向补切一格，兼顾轻扫手感
                                                if (lastHoveredSlot == startSlot && abs(velocity) > flingVelocityPx) {
                                                    val dir = if (totalDrag > 0f || (totalDrag == 0f && velocity > 0f)) 1 else -1
                                                    val next = (startSlot + dir).coerceIn(0, count - 1)
                                                    if (next != startSlot) {
                                                        latestSwitchTab(Destination.entries[next].route)
                                                    }
                                                }
                                                dragSlotFraction = null
                                                tracker.resetTracking()
                                                totalDrag = 0f
                                            },
                                            onDragCancel = {
                                                dragSlotFraction = null
                                                tracker.resetTracking()
                                                totalDrag = 0f
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            tracker.addPosition(change.uptimeMillis, change.position)
                                            totalDrag += dragAmount
                                            currentX = change.position.x
                                            dragSlotFraction = fractionAt(currentX)
                                            val hovered = slotAt(currentX)
                                            if (hovered != lastHoveredSlot) {
                                                lastHoveredSlot = hovered
                                                latestSwitchTab(Destination.entries[hovered].route)
                                            }
                                        }
                                    },
                            ) {
                                val density = LocalDensity.current
                                val slotCount = Destination.entries.size
                                val slotWidthPx = constraints.maxWidth.toFloat() / slotCount
                                val indicatorSize = 40.dp
                                val indicatorSizePx = with(density) { indicatorSize.toPx() }
                                val selectionFill = GlassTheme.colors.selection
                                val selectionRing = GlassTheme.colors.selectionStroke

                                // 跟手胶囊/圆环滑块：置于图标底层，按等分格宽连续平移
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            val centerX = (indicatorSlot.value + 0.5f) * slotWidthPx
                                            IntOffset(
                                                x = (centerX - indicatorSizePx / 2f).roundToInt(),
                                                y = ((constraints.maxHeight - indicatorSizePx) / 2f).roundToInt(),
                                            )
                                        }
                                        .size(indicatorSize)
                                        .clip(CircleShape)
                                        .drawBehind {
                                            drawCircle(
                                                color = selectionFill,
                                                radius = size.minDimension / 2f,
                                            )
                                            drawCircle(
                                                color = selectionRing,
                                                radius = size.minDimension / 2f - 1.5.dp.toPx() / 2f,
                                                style = Stroke(width = 1.5.dp.toPx()),
                                            )
                                        },
                                )

                                Row(Modifier.fillMaxSize()) {
                                    Destination.entries.forEach { destination ->
                                        val selected = currentRoute == destination.route
                                        val tint by animateColorAsState(
                                            targetValue = if (selected) {
                                                GlassTheme.colors.accent
                                            } else {
                                                GlassTheme.colors.textSecondary
                                            },
                                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                                            label = "dockIconTint",
                                        )

                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clickable { switchTab(destination.route) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                modifier = Modifier.size(indicatorSize),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    destination.icon,
                                                    contentDescription = destination.label,
                                                    tint = tint,
                                                    modifier = Modifier.size(23.dp),
                                                )
                                                if (destination == Destination.MINE && hasUpdate) {
                                                    Box(
                                                        Modifier
                                                            .align(Alignment.TopEnd)
                                                            .offset(x = 1.dp, y = (-1).dp)
                                                            .size(9.dp)
                                                            .clip(CircleShape)
                                                            .background(GlassTheme.colors.danger),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                } // CompositionLocalProvider（onSurface 语义色，覆盖 NavHost 与 Dock）
            }
        }

        // 提示音响一下：四周一圈淡光。叠在 Scaffold 之上且不加 clickable，不挡任何交互。
        if (glowAlpha > 0.01f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .border(
                        width = 3.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f * glowAlpha),
                    ),
            )
        }
    }
}

/** 悬浮 dock 本体与呼吸余量（胶囊 56 + 上下边距 16 + 呼吸 16）；实际余量再加系统 navigationBars 高度 */
private val DOCK_BASE_CLEARANCE = 88.dp

/**
 * 悬浮 dock 为「滚动内容」预留下的默认底部余量（兜底初值；运行时由 WindowInsets.navigationBars 动态计算）。
 */
val DOCK_CLEARANCE = 112.dp

/**
 * 悬浮 dock（+ 可能存在的迷你条）需要为滚动内容预留的底部余量。
 *
 * 页面一律读这个 CompositionLocal，不直接读 [DOCK_CLEARANCE] —— 迷你条出现时它会长高 48dp，
 * 固定值会让最后一张卡片被压住。
 */
val LocalDockClearance = androidx.compose.runtime.staticCompositionLocalOf { DOCK_CLEARANCE }

/**
 * 允许 Tab 内部的全屏子页（WebView、胖乖登录页、设备/扫码页等）在活跃期间隐藏底部悬浮 Dock。
 * 使用引用计数支持嵌套子页；子页退出组合时自动释放，零残留状态。
 */
internal class BottomDockVisibilityController {
    private var hideRequests by mutableIntStateOf(0)
    val isHiddenByChild: Boolean get() = hideRequests > 0

    fun acquireHide(): () -> Unit {
        hideRequests++
        var released = false
        return {
            if (!released) {
                released = true
                hideRequests = (hideRequests - 1).coerceAtLeast(0)
            }
        }
    }
}

internal val LocalBottomDockController =
    androidx.compose.runtime.staticCompositionLocalOf<BottomDockVisibilityController?> { null }

/** 在当前全屏子页可见期间临时隐藏底部悬浮 Dock，离开组合自动恢复。 */
@Composable
internal fun HideBottomDockWhileActive() {
    val controller = LocalBottomDockController.current
    DisposableEffect(controller) {
        val release = controller?.acquireHide()
        onDispose { release?.invoke() }
    }
}

/** 迷你胶囊 40 + 与 dock 的 4 间距，再给 4 呼吸 */
private val MINI_BAR_CLEARANCE = 48.dp

/**
 * 迷你条的订阅隔离层。
 *
 * 单独抽一个 composable 是为了把「每秒一次的 StandaloneUi 变化」关在里面：
 * 如果在 AppNav 里直接 `collectAsStateWithLifecycle` 再传 `ui` 给 PromptMiniBar，
 * 那个 State 的读取点就在 AppNav 作用域，每秒都会让整个导航骨架重组。
 *
 * 现在读取点在这一层内部，重组范围只有它自己 + PromptMiniBar。
 */
@Composable
private fun PromptMiniBarSlot(
    vm: PromptStatusViewModel,
    onOpen: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    PromptMiniBar(
        ui = ui,
        onOpen = onOpen,
        onPause = vm::pause,
        onResume = vm::resume,
        onStop = vm::stop,
    )
}
