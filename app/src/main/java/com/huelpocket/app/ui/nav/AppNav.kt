package com.huelpocket.app.ui.nav

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.huelpocket.app.ui.components.AppMessenger
import com.huelpocket.app.ui.components.LocalAppMessenger
import com.huelpocket.app.ui.components.LocalTabReselect
import com.huelpocket.app.ui.diag.DiagnosticsScreen
import com.huelpocket.app.ui.focus.FocusScreen
import com.huelpocket.app.ui.focus.FocusStatsScreen
import com.huelpocket.app.ui.focus.PromptStandaloneScreen
import com.huelpocket.app.ui.life.LifeScreen
import com.huelpocket.app.ui.login.LoginScreen
import com.huelpocket.app.ui.schedule.BackgroundCropScreen
import com.huelpocket.app.ui.schedule.CourseOverviewScreen
import com.huelpocket.app.ui.schedule.DisplaySettingsScreen
import com.huelpocket.app.ui.schedule.ScheduleTabScreen
import com.huelpocket.app.ui.schedule.WallpaperLayers
import com.huelpocket.app.ui.schedule.rememberScheduleBackground
import com.huelpocket.app.ui.settings.AppearanceScreen
import com.huelpocket.app.ui.study.StudyScreen
import com.huelpocket.app.ui.theme.AppMotion
import com.huelpocket.bentoui.AmbientWallpaperLayer
import com.huelpocket.bentoui.BENTO_DOCK_CLEARANCE
import com.huelpocket.bentoui.BentoDockTab
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.LiquidLensDock
import kotlinx.coroutines.flow.MutableSharedFlow

enum class Destination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    SCHEDULE(AppRoutes.SCHEDULE, "总览", Icons.Filled.CalendarMonth, Icons.Outlined.CalendarMonth),
    STUDY(AppRoutes.STUDY, "学习", Icons.AutoMirrored.Filled.MenuBook, Icons.AutoMirrored.Outlined.MenuBook),
    LIFE(AppRoutes.LIFE, "生活", Icons.Filled.CreditCard, Icons.Outlined.CreditCard),
    MINE(AppRoutes.MINE, "设置", Icons.Filled.Settings, Icons.Outlined.Settings),
}

private val TAB_ROUTES: Set<String> = Destination.entries.map { it.route }.toSet()

private fun tabIndexOf(route: String?): Int =
    Destination.entries.indexOfFirst { it.route == route }

/** 非 tab 的全屏页面：这些路由下不显示底部导航栏 */
private const val ROUTE_LOGIN = "login"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_OVERVIEW = "course_overview"
private const val ROUTE_DISPLAY = "display_settings"
private const val ROUTE_FOCUS_STATS = "focus_stats"
private const val ROUTE_BG_CROP = "background_crop"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_APPEARANCE = "appearance"
private const val ROUTE_FOCUS = "focus"
private const val ROUTE_PROMPT = "prompt_standalone"

/** "重新裁剪"时用这个占位值代替相册 URI */
private const val CROP_SOURCE_SAVED = "saved"

/** 悬浮底栏为滚动内容预留的底部安全留白 */
val DOCK_CLEARANCE = BENTO_DOCK_CLEARANCE

private fun pushEnter() =
    slideInHorizontally(tween(AppMotion.LONG, easing = AppMotion.EmphasizedDecelerate)) { it }

private fun pushExit() =
    slideOutHorizontally(tween(AppMotion.LONG, easing = AppMotion.EmphasizedDecelerate)) {
        -it / AppMotion.COVERED_PAGE_OFFSET_DIVISOR
    } + fadeOut(tween(AppMotion.LONG), targetAlpha = AppMotion.COVERED_PAGE_ALPHA)

private fun popEnter() =
    slideInHorizontally(tween(AppMotion.PAGE_POP, easing = AppMotion.Standard)) {
        -it / AppMotion.COVERED_PAGE_OFFSET_DIVISOR
    } + fadeIn(tween(AppMotion.PAGE_POP), initialAlpha = AppMotion.COVERED_PAGE_ALPHA)

private fun popExit() =
    slideOutHorizontally(tween(AppMotion.PAGE_POP, easing = AppMotion.EmphasizedAccelerate)) { it }

private fun tabEnter(fromIdx: Int, toIdx: Int) =
    slideInHorizontally(tween(220, easing = AppMotion.EmphasizedDecelerate)) { w ->
        if (toIdx >= fromIdx) w / 6 else -w / 6
    } + fadeIn(tween(200))

private fun tabExit(fromIdx: Int, toIdx: Int) =
    slideOutHorizontally(tween(200, easing = AppMotion.Standard)) { w ->
        if (toIdx >= fromIdx) -w / 8 else w / 8
    } + fadeOut(tween(180))

/**
 * 二级页不透明底板：防止透明 Scaffold 在 push/pop 侧滑转场瞬间透出下层「总览」造成闪回。
 * 同时叠加柔雾氛围层，保持与主页一致的视觉气质。
 */
@Composable
private fun SubRouteBackdrop(
    content: @Composable () -> Unit,
) {
    val colors = BentoTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        if (colors.wallpaperActive) {
            AmbientWallpaperLayer(
                hueDegrees = colors.accentHue,
                opacity = 0.65f,
            )
        }
        content()
    }
}

@Composable
fun AppNav(initialRoute: String? = null, routeToken: Int = 0) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentTabIdx = tabIndexOf(currentRoute)
    val isTopTab = currentRoute == null || currentRoute in TAB_ROUTES

    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    val messenger = remember(snackbarHost, scope) { AppMessenger(snackbarHost, scope) }
    val tabReselect = remember { MutableSharedFlow<String>(extraBufferCapacity = 1) }

    // 关键修复：实时从 navController.currentDestination?.route 读取当前路由，
    // 绝不捕获组合期局部变量 currentRoute（避免 Kotlin 2.0 Compose 对局部函数引用
    // 无 key 记忆化，导致从二级设置页返回后 currentRoute="mine" 被永久冻结、再也切不回设置页）。
    val switchToTab = remember(navController, tabReselect) {
        { dest: Destination ->
            val liveRoute = navController.currentDestination?.route
            if (liveRoute == dest.route) {
                tabReselect.tryEmit(dest.route)
            } else {
                navController.navigate(dest.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    }

    // 桌面小组件路由直达：Tab 路由走独立切 Tab，二级页直接推栈
    LaunchedEffect(initialRoute, routeToken) {
        if (initialRoute == null) return@LaunchedEffect
        val targetTab = Destination.entries.firstOrNull { it.route == initialRoute }
        if (targetTab != null) {
            switchToTab(targetTab)
        } else {
            navController.navigate(initialRoute) { launchSingleTop = true }
        }
    }

    // 在学习/生活/设置等非总览 Tab 按返回键 → 切回总览；在总览再按交回系统
    BackHandler(enabled = isTopTab && currentTabIdx > 0) {
        switchToTab(Destination.SCHEDULE)
    }

    val context = LocalContext.current
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    val customWallpaper = rememberScheduleBackground(
        context = context,
        path = prefs.backgroundPath,
        version = prefs.backgroundVersion,
    )

    val currentVersion = remember { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsState(initial = null)
    val mutedVersion by UpdateCenter.mutedVersion.collectAsState(initial = null)
    val hasUpdate = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)

    val dockTabs = remember(hasUpdate) {
        Destination.entries.map { d ->
            BentoDockTab(
                key = d.route,
                label = d.label,
                selectedIcon = d.selectedIcon,
                unselectedIcon = d.unselectedIcon,
                showBadge = d == Destination.MINE && hasUpdate,
            )
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(BentoTheme.colors.background),
    ) {
        // 全局背景层：自定义照片优先；否则若开启柔雾氛围壁纸则渲染主题色联动弥散柔光
        when {
            customWallpaper != null -> WallpaperLayers(image = customWallpaper, prefs = prefs)
            prefs.ambientWallpaperEnabled -> AmbientWallpaperLayer(
                hueDegrees = prefs.accentHue,
                opacity = prefs.backgroundOpacity.coerceIn(0.35f, 1f),
            )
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
                CompositionLocalProvider(
                    LocalContentColor provides BentoTheme.colors.textPrimary,
                    LocalAppMessenger provides messenger,
                    LocalTabReselect provides tabReselect,
                ) {
                    // 4 个主 Tab 各自独立路由（仅激活页在树中渲染，彻底消除 HorizontalPager 常驻卡顿）
                    NavHost(
                        navController = navController,
                        startDestination = AppRoutes.SCHEDULE,
                        enterTransition = {
                            val from = tabIndexOf(initialState.destination.route)
                            val to = tabIndexOf(targetState.destination.route)
                            if (from >= 0 && to >= 0) tabEnter(from, to) else pushEnter()
                        },
                        exitTransition = {
                            val from = tabIndexOf(initialState.destination.route)
                            val to = tabIndexOf(targetState.destination.route)
                            if (from >= 0 && to >= 0) tabExit(from, to) else pushExit()
                        },
                        popEnterTransition = {
                            val from = tabIndexOf(initialState.destination.route)
                            val to = tabIndexOf(targetState.destination.route)
                            if (from >= 0 && to >= 0) tabEnter(from, to) else popEnter()
                        },
                        popExitTransition = {
                            val from = tabIndexOf(initialState.destination.route)
                            val to = tabIndexOf(targetState.destination.route)
                            if (from >= 0 && to >= 0) tabExit(from, to) else popExit()
                        },
                    ) {
                        composable(AppRoutes.SCHEDULE) {
                            ScheduleTabScreen(
                                onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                                onOpenOverview = { semesterId ->
                                    navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                                },
                                onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                                onOpenFocus = { navController.navigate(ROUTE_FOCUS) },
                                onOpenPrompt = { navController.navigate(ROUTE_PROMPT) },
                                onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                            )
                        }
                        composable(AppRoutes.STUDY) {
                            StudyScreen()
                        }
                        composable(AppRoutes.LIFE) {
                            LifeScreen()
                        }
                        composable(AppRoutes.MINE) {
                            CampusScreen(
                                onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                                onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                                onOpenAbout = { navController.navigate(ROUTE_ABOUT) },
                                onOpenAppearance = { navController.navigate(ROUTE_APPEARANCE) },
                                onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                            )
                        }

                        composable(ROUTE_FOCUS) {
                            SubRouteBackdrop {
                                FocusScreen(
                                    onBack = { navController.popBackStack() },
                                    onOpenStats = { navController.navigate(ROUTE_FOCUS_STATS) },
                                )
                            }
                        }
                        composable(route = ROUTE_PROMPT) {
                            SubRouteBackdrop {
                                PromptStandaloneScreen(onBack = { navController.popBackStack() })
                            }
                        }
                        composable(ROUTE_APPEARANCE) {
                            SubRouteBackdrop {
                                AppearanceScreen(
                                    onBack = { navController.popBackStack() },
                                    onOpenBgCrop = { sourceUri ->
                                        val arg = if (sourceUri == null) {
                                            CROP_SOURCE_SAVED
                                        } else {
                                            Uri.encode(sourceUri.toString())
                                        }
                                        navController.navigate("$ROUTE_BG_CROP/$arg")
                                    },
                                )
                            }
                        }
                        composable(ROUTE_ABOUT) {
                            SubRouteBackdrop {
                                AboutScreen(onBack = { navController.popBackStack() })
                            }
                        }
                        composable(
                            route = "$ROUTE_OVERVIEW/{semesterId}",
                            arguments = listOf(navArgument("semesterId") { type = NavType.IntType }),
                        ) { entry ->
                            val semesterId = entry.arguments?.getInt("semesterId") ?: return@composable
                            SubRouteBackdrop {
                                CourseOverviewScreen(
                                    semesterId = semesterId,
                                    onBack = { navController.popBackStack() },
                                )
                            }
                        }
                        composable(ROUTE_DISPLAY) {
                            SubRouteBackdrop {
                                DisplaySettingsScreen(
                                    onBack = { navController.popBackStack() },
                                    onOpenOverview = { semesterId ->
                                        navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                                    },
                                )
                            }
                        }
                        composable(ROUTE_FOCUS_STATS) {
                            SubRouteBackdrop {
                                FocusStatsScreen(onBack = { navController.popBackStack() })
                            }
                        }
                        composable(ROUTE_LOGIN) {
                            SubRouteBackdrop {
                                LoginScreen(
                                    onDone = { navController.popBackStack() },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                        }
                        composable(ROUTE_DIAGNOSTICS) {
                            SubRouteBackdrop {
                                if (com.huelpocket.app.BuildConfig.DEBUG) {
                                    DiagnosticsScreen(onBack = { navController.popBackStack() })
                                } else {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("该页面仅在内测版本中开放")
                                    }
                                }
                            }
                        }
                        composable(
                            route = "$ROUTE_BG_CROP/{source}",
                            arguments = listOf(navArgument("source") { type = NavType.StringType }),
                        ) { entry ->
                            val raw = entry.arguments?.getString("source") ?: return@composable
                            SubRouteBackdrop {
                                BackgroundCropScreen(
                                    sourceUri = if (raw == CROP_SOURCE_SAVED) null else Uri.parse(Uri.decode(raw)),
                                    useSavedSource = raw == CROP_SOURCE_SAVED,
                                    onSaved = { navController.popBackStack() },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                        }
                    }

                    // 悬浮「极清液态」4-Tab 底栏：按下直接深色、松手回浅色并跳独立路由
                    AnimatedVisibility(
                        visible = isTopTab,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically(tween(AppMotion.MEDIUM, easing = AppMotion.EmphasizedDecelerate)) { it } +
                            fadeIn(tween(AppMotion.MEDIUM)),
                        exit = slideOutVertically(tween(AppMotion.DOCK_EXIT, easing = AppMotion.EmphasizedAccelerate)) { it } +
                            fadeOut(tween(AppMotion.DOCK_EXIT)),
                    ) {
                        LiquidLensDock(
                            tabs = dockTabs,
                            selectedIndex = currentTabIdx.coerceAtLeast(0),
                            onSelect = { idx ->
                                Destination.entries.getOrNull(idx)?.let(switchToTab)
                            },
                            onReselect = { idx ->
                                Destination.entries.getOrNull(idx)?.let { tabReselect.tryEmit(it.route) }
                            },
                        )
                    }
                }
            }
        }

        val snackbarBottom by animateDpAsState(
            targetValue = if (isTopTab) 94.dp else 18.dp,
            animationSpec = tween(AppMotion.MEDIUM, easing = AppMotion.Standard),
            label = "snackbarBottom",
        )
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = snackbarBottom),
        ) { data ->
            Snackbar(
                snackbarData = data,
                modifier = Modifier.padding(horizontal = 20.dp),
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                actionColor = MaterialTheme.colorScheme.inversePrimary,
            )
        }
    }
}
