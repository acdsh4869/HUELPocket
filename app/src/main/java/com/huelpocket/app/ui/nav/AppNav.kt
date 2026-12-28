package com.huelpocket.app.ui.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.huelpocket.app.core.AppGraph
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
import com.huelpocket.app.ui.schedule.CourseOverviewScreen
import com.huelpocket.app.ui.schedule.DisplaySettingsScreen
import com.huelpocket.app.ui.schedule.ScheduleTabScreen
import com.huelpocket.app.ui.settings.AppearanceScreen
import com.huelpocket.app.ui.theme.ambientWallpaperBackground
import com.huelpocket.glassui.LiquidBackdropState
import com.huelpocket.glassui.liquidBackdropSource
import com.huelpocket.glassui.rememberLiquidBackdropState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    SCHEDULE(AppRoutes.SCHEDULE, "课表", Icons.Filled.CalendarMonth),
    STUDY(AppRoutes.STUDY, "学习", Icons.Filled.MenuBook),
    LIFE(AppRoutes.LIFE, "生活", Icons.Filled.CreditCard),
    MINE(AppRoutes.MINE, "设置", Icons.Filled.Settings),
}

/**
 * tab 切换过渡的时长与曲线。
 *
 * 只在「两端都是 tab」时生效；任一端是二级页（登录/外观/专注…）时走 [SECONDARY_ANIM_MS]。
 */
private const val TAB_ANIM_MS = 240

/**
 * 二级页进/出时长。
 *
 * 280ms：与 tab 的 240ms 同一量级，既避免 NavHost 默认 700ms 的拖沓感，又足够平顺不硬切。
 */
private const val SECONDARY_ANIM_MS = 280

/**
 * 计算两个路由之间的横向切换方向（纯函数，便于单测）。
 *
 * 目标在 dock 右侧 = `+1`，目标在左侧 = `-1`；
 * 任一端不是 tab（二级页）或两端同一个 tab = `null`。
 */
internal fun tabTransitionDirection(fromRoute: String?, toRoute: String?): Int? {
    val from = Destination.entries.indexOfFirst { it.route == fromRoute }
    val to = Destination.entries.indexOfFirst { it.route == toRoute }
    if (from < 0 || to < 0 || from == to) return null
    return if (to > from) 1 else -1
}

/** 目标在右侧 = +1，目标在左侧 = -1；任一端不是 tab 或同一 tab = null */
private fun tabShift(initial: NavBackStackEntry, target: NavBackStackEntry): Int? =
    tabTransitionDirection(initial.destination.route, target.destination.route)

/** 二级页（任一端不是 tab）的入场：淡入 + 极轻微的上浮。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.secondaryEnter(): EnterTransition =
    fadeIn(tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing)) +
        slideInVertically(
            animationSpec = tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing),
            initialOffsetY = { height -> height / 25 },
        )

/** 二级页出场：淡出，不位移。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.secondaryExit(): ExitTransition =
    fadeOut(tween(SECONDARY_ANIM_MS, easing = FastOutSlowInEasing))

/**
 * 新页入场：四个一级 tab 之间统一按 dock 方向横滑（右移从左进、左移从右进）。
 *
 * 位移只取屏宽的 1/5，配合淡入形成「轻推」而非整屏翻页的观感。
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabEnter(): EnterTransition? {
    val shift = tabShift(initialState, targetState) ?: return null
    return slideInHorizontally(
        animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
        initialOffsetX = { width -> if (shift > 0) width / 5 else -width / 5 },
    ) + fadeIn(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
}

/** 旧页退场：朝与入场相反的方向轻微横移（1/10 屏宽）并淡出，避免两页位移等量造成「打架」。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabExit(): ExitTransition? {
    val shift = tabShift(initialState, targetState) ?: return null
    return slideOutHorizontally(
        animationSpec = tween(TAB_ANIM_MS, easing = FastOutSlowInEasing),
        targetOffsetX = { width -> if (shift > 0) -width / 10 else width / 10 },
    ) + fadeOut(tween(TAB_ANIM_MS, easing = FastOutSlowInEasing))
}

/** 非 tab 的全屏页面：这些路由下不显示底部导航栏 */
private const val ROUTE_LOGIN = "login"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_OVERVIEW = "course_overview"
private const val ROUTE_DISPLAY = "display_settings"
private const val ROUTE_FOCUS_BOARD = "focus_board"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_APPEARANCE = "appearance"
private const val ROUTE_ONBOARDING = "onboarding"
private const val ROUTE_FOCUS = AppRoutes.FOCUS
private const val ROUTE_PROMPT = AppRoutes.PROMPT
private const val ROUTE_PROMPT_RUN = AppRoutes.PROMPT_RUN

@Composable
fun AppNav(
    initialRoute: String? = null,
    routeToken: Int = 0,
) {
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

    // 返回优先级：非总览 tab 根页面按返回 → 先回总览 tab；在总览根页面再返回才交给系统退出 App。
    if (Destination.entries.any { it.route == currentRoute } &&
        currentRoute != Destination.SCHEDULE.route
    ) {
        androidx.activity.compose.BackHandler(enabled = true) {
            switchTab(Destination.SCHEDULE.route)
        }
    }

    // 独立随机提示音会话：顶层只关心“迷你条要不要出现”这一个布尔值，
    // 通过 map + distinctUntilChanged 把每秒倒计时变化隔绝在 PromptMiniBarSlot 内部。
    val promptVm: PromptStatusViewModel = viewModel()
    val miniBarVisible by remember(promptVm) {
        promptVm.ui
            .map { it.active }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    // 液态玻璃实时捕获源：将根底色 + NavHost 整体包在捕获层内，
    // 悬浮 Dock 与迷你条位于捕获源之外的上层，确保滚动内容能被实时折射且无循环采样。
    val liquidBackdrop = rememberLiquidBackdropState()

    Box(Modifier.fillMaxSize()) {
        // ── Backdrop 捕获源层（根底色 + 主页面 NavHost） ──
        Box(
            Modifier
                .fillMaxSize()
                // 只在「需要底部悬浮 Dock」的 Tab 页面录制离屏背景：
                // 全屏 WebView / 登录等隐藏 Dock 的子页直接 drawContent 上屏，避免每帧多一次
                // GraphicsLayer 录制往返（实测是内嵌 WebView 打开瞬间闪屏的核心原因）。
                .liquidBackdropSource(liquidBackdrop, enabled = dockAllowed)
                // 柔雾氛围壁纸层：底色 + 三笔随主题色联动的极淡渐变（关闭时等价于纯色 surface）。
                // 玻璃卡片需要背后有内容可折射，纯色底上玻璃与实心卡片几乎看不出区别。
                .ambientWallpaperBackground(),
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = Color.Transparent,
            ) { innerPadding ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    // ⚠️ 嵌入式 Tab 页面没有自己的 Surface，统一注入 onSurface 语义色；背景保持透明。
                    CompositionLocalProvider(
                        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                        LocalBottomDockController provides dockController,
                        // 迷你条出现时页面内容区要多避让一截，否则最后一张卡片会被它压住；
                        // 全屏子页（WebView/登录等）隐藏 Dock 时清零余量，避免与 imePadding 产生双重留白。
                        LocalDockClearance provides when {
                            !dockAllowed -> 0.dp
                            miniBarVisible -> dynamicDockClearance + MINI_BAR_CLEARANCE
                            else -> dynamicDockClearance
                        },
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = Destination.SCHEDULE.route,
                            enterTransition = { secondaryEnter() },
                            exitTransition = { secondaryExit() },
                            popEnterTransition = { secondaryEnter() },
                            popExitTransition = { secondaryExit() },
                        ) {
                            composable(
                                route = Destination.SCHEDULE.route,
                                enterTransition = { tabEnter() },
                                exitTransition = { tabExit() },
                                popEnterTransition = { tabEnter() },
                                popExitTransition = { tabExit() },
                            ) {
                                ScheduleTabScreen(
                                    onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                                    onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                                    onOpenFocus = { navController.navigate(ROUTE_FOCUS) },
                                    onOpenPrompt = { navController.navigate(ROUTE_PROMPT) },
                                    onOpenStudyBoard = { navController.navigate(ROUTE_FOCUS_BOARD) },
                                )
                            }
                            composable(
                                route = Destination.STUDY.route,
                                enterTransition = { tabEnter() },
                                exitTransition = { tabExit() },
                                popEnterTransition = { tabEnter() },
                                popExitTransition = { tabExit() },
                            ) {
                                com.huelpocket.app.ui.study.StudyScreen()
                            }
                            composable(
                                route = Destination.LIFE.route,
                                enterTransition = { tabEnter() },
                                exitTransition = { tabExit() },
                                popEnterTransition = { tabEnter() },
                                popExitTransition = { tabExit() },
                            ) {
                                com.huelpocket.app.ui.life.LifeScreen()
                            }
                            composable(
                                route = Destination.MINE.route,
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
                                    onOpenOnboarding = { startPage ->
                                        navController.navigate("$ROUTE_ONBOARDING/$startPage")
                                    },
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
                                route = "$ROUTE_ONBOARDING/{initialPage}",
                                arguments = listOf(navArgument("initialPage") { type = NavType.IntType }),
                            ) { entry ->
                                val startPage = entry.arguments?.getInt("initialPage") ?: 0
                                com.huelpocket.app.ui.onboarding.OnboardingTutorialScreen(
                                    initialPage = startPage,
                                    isReplay = true,
                                    onFinish = { navController.popBackStack() },
                                )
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
                        }
                    }
                }
            }
        }

        // ── 悬浮 Dock + 迷你条层（叠在捕获源之外，采样 liquidBackdrop 实时折射） ──
        FloatingDockOverlay(
            visible = showBottomBar,
            miniBarVisible = miniBarVisible,
            promptVm = promptVm,
            currentRoute = currentRoute,
            backdrop = liquidBackdrop,
            onSelectTab = ::switchTab,
            onOpenPromptRun = {
                navController.navigate(ROUTE_PROMPT_RUN) { launchSingleTop = true }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // 整个浮层（Dock + 迷你条）再上浮 10dp；页面侧通过 LocalDockClearance 同步多留 10dp
                .padding(bottom = DOCK_EXTRA_FLOAT),
        )

        // ── 提示音四周淡光（完全独立隔离，动画仅在 drawBehind 读取，零顶层重组） ──
        PromptGlowOverlay()
    }
}

/**
 * 底部悬浮 Dock 与提示音迷你条容器：
 * - 带平滑淡入/滑出退场动效，软键盘弹出或进入全屏子页时自动收起；
 * - 内部独立订阅更新红点状态，避免后台更新检测回包触发 NavHost 重组。
 */
@Composable
private fun FloatingDockOverlay(
    visible: Boolean,
    miniBarVisible: Boolean,
    promptVm: PromptStatusViewModel,
    currentRoute: String?,
    backdrop: LiquidBackdropState,
    onSelectTab: (String) -> Unit,
    onOpenPromptRun: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentVersion = remember(context) { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsState(initial = null)
    val mutedVersion by UpdateCenter.mutedVersion.collectAsState(initial = null)
    val hasUpdate = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) +
            slideInVertically(tween(220, easing = FastOutSlowInEasing)) { height -> height / 2 },
        exit = fadeOut(tween(140)) +
            slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { height -> height / 2 },
    ) {
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (miniBarVisible) {
                    // 把每秒一次的 StandaloneUi 订阅关在独立 Composable 内，不连带重组 Dock 与 NavHost。
                    PromptMiniBarSlot(
                        vm = promptVm,
                        backdrop = backdrop,
                        onOpen = onOpenPromptRun,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                LiquidGlassDock(
                    currentRoute = currentRoute,
                    hasUpdate = hasUpdate,
                    backdrop = backdrop,
                    onSelectTab = onSelectTab,
                )
            }
        }
    }
}

/**
 * 提示音发声时的四周淡光提示：独立收集节拍并用 `drawBehind` 读取 `Animatable`，
 * 全程不触发任何 Composable 重组，也不拦截触摸事件。
 */
@Composable
private fun PromptGlowOverlay() {
    val glowAlpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        AppGraph.promptEngine.beats.collectLatest {
            glowAlpha.animateTo(1f, animationSpec = tween(220))
            delay(500)
            glowAlpha.animateTo(0f, animationSpec = tween(600))
        }
    }
    val glowColor = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val alpha = glowAlpha.value
                if (alpha > 0.01f) {
                    val strokePx = 3.dp.toPx()
                    drawRect(
                        color = glowColor.copy(alpha = 0.45f * alpha),
                        topLeft = Offset(strokePx / 2f, strokePx / 2f),
                        size = Size(
                            width = (size.width - strokePx).coerceAtLeast(0f),
                            height = (size.height - strokePx).coerceAtLeast(0f),
                        ),
                        style = Stroke(width = strokePx),
                    )
                }
            },
    )
}

/**
 * Dock 整体再上浮的额外高度：不改 [LiquidGlassDock] 本体，只在浮层外侧垫高，
 * 让它与系统导航条之间多留一口气。
 */
private val DOCK_EXTRA_FLOAT = 10.dp

/**
 * 悬浮 dock 本体与呼吸余量（原 96dp，叠加 [DOCK_EXTRA_FLOAT] 上浮 10dp）；
 * 实际余量再加系统 navigationBars 高度。
 */
private val DOCK_BASE_CLEARANCE = 106.dp

/** [LocalDockClearance] 无宿主时的兜底默认值（原 120 + [DOCK_EXTRA_FLOAT]）；运行时由 WindowInsets.navigationBars 动态计算。 */
private val DEFAULT_DOCK_CLEARANCE = 130.dp

/**
 * 悬浮 dock（+ 可能存在的迷你条）需要为滚动内容预留的底部余量。
 *
 * 页面一律读这个 CompositionLocal：动态结合系统 `WindowInsets.navigationBars`（适配三键导航与手势条）
 * 以及迷你条显示状态，避免最末行被压住。
 */
val LocalDockClearance = staticCompositionLocalOf { DEFAULT_DOCK_CLEARANCE }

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
    staticCompositionLocalOf<BottomDockVisibilityController?> { null }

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
 * 迷你条的订阅隔离层：将每秒刷新一次的 `StandaloneUi` 读取完全关在内部。
 */
@Composable
private fun PromptMiniBarSlot(
    vm: PromptStatusViewModel,
    backdrop: LiquidBackdropState,
    onOpen: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    PromptMiniBar(
        ui = ui,
        onOpen = onOpen,
        onPause = vm::pause,
        onResume = vm::resume,
        onStop = vm::stop,
        backdrop = backdrop,
    )
}
