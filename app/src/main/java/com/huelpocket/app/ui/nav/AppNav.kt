package com.huelpocket.app.ui.nav

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.huelpocket.app.ui.components.AppMessenger
import com.huelpocket.app.ui.components.LocalAppMessenger
import com.huelpocket.app.ui.components.LocalTabReselect
import com.huelpocket.app.ui.components.tick
import com.huelpocket.app.ui.diag.DiagnosticsScreen
import com.huelpocket.app.ui.focus.FocusScreen
import com.huelpocket.app.ui.focus.FocusStatsScreen
import com.huelpocket.app.ui.focus.PromptStandaloneScreen
import com.huelpocket.app.ui.login.LoginScreen
import com.huelpocket.app.ui.schedule.BackgroundCropScreen
import com.huelpocket.app.ui.schedule.CourseOverviewScreen
import com.huelpocket.app.ui.schedule.DisplaySettingsScreen
import com.huelpocket.app.ui.schedule.ScheduleTabScreen
import com.huelpocket.app.ui.settings.AppearanceScreen
import com.huelpocket.app.ui.theme.AppMotion
import com.huelpocket.app.ui.schedule.WallpaperLayers
import com.huelpocket.app.ui.schedule.rememberScheduleBackground
import com.huelpocket.app.ui.web.EmbeddedWebViewScreen
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassRoundedShape
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme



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

/** 端点是 tab 时返回其在 dock 里的序号，否则 -1 */
private fun tabIndexOf(entry: NavBackStackEntry): Int {
    val route = entry.destination.route
    return Destination.entries.indexOfFirst { it.route == route }
}

/**
 * 横滑切 tab 的公共手势逻辑（松手判定版）。
 *
 * 页面层与 dock 两处调用，仅阈值不同：页面区手势容易划满整屏，用 80dp/800dp·s⁻¹；
 * dock 贴近屏幕底边、实际可滑行程短，用更灵敏的 40dp/500dp·s⁻¹。
 * onDrag 里 change.consume()：dock 手势消费后不再穿透到页面层，避免一次滑动双触发连切两格。
 */
private suspend fun PointerInputScope.tabSwipeGesture(
    currentRoute: String?,
    dragThreshold: Dp,
    flingVelocity: Dp,
    switchTab: (String) -> Unit,
) {
    // 守门：非四个 tab 根页不消费手势，二级页横滑无任何反应
    if (currentRoute == null ||
        Destination.entries.none { it.route == currentRoute }
    ) {
        return
    }

    val dragThresholdPx = dragThreshold.toPx()
    val flingVelocityPxPerSec = flingVelocity.toPx()
    val tracker = VelocityTracker()
    var totalDrag = 0f

    detectHorizontalDragGestures(
        onDragStart = {
            tracker.resetTracking()
            totalDrag = 0f
        },
        onDragEnd = {
            val velocity = tracker.calculateVelocity().x
            // 方向优先取累计位移符号；位移为零再看速度符号
            val direction = when {
                totalDrag > 0f -> 1
                totalDrag < 0f -> -1
                velocity > 0f -> 1
                velocity < 0f -> -1
                else -> 0
            }
            val triggered = abs(totalDrag) > dragThresholdPx ||
                abs(velocity) > flingVelocityPxPerSec
            if (triggered && direction != 0) {
                val index = Destination.entries
                    .indexOfFirst { it.route == currentRoute }
                if (index >= 0) {
                    // 右滑 → 左邻 tab；左滑 → 右邻 tab。
                    // 越界不动、不跳多格、不循环，一次手势只切一格。
                    val target = index + if (direction > 0) -1 else 1
                    if (target in Destination.entries.indices) {
                        switchTab(Destination.entries[target].route)
                    }
                }
            }
            tracker.resetTracking()
            totalDrag = 0f
        },
        onDragCancel = {
            tracker.resetTracking()
            totalDrag = 0f
        },
    ) { change, dragAmount ->
        change.consume()
        tracker.addPosition(change.uptimeMillis, change.position)
        totalDrag += dragAmount
    }
}

/** 两端都是 tab（tab ↔ tab）才用淡出淡入；任一端是二级页走左右推入推出 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabToTab(): Boolean =
    tabIndexOf(initialState) >= 0 && tabIndexOf(targetState) >= 0

/** tab ↔ tab 退场：快速淡出 */
private fun tabFadeOut(): ExitTransition =
    fadeOut(tween(AppMotion.TAB_FADE_OUT, easing = AppMotion.EmphasizedAccelerate))

/** tab ↔ tab 进场：等旧页淡出后淡入并放大 */
private fun tabFadeIn(): EnterTransition {
    val spec = tween<Float>(
        AppMotion.TAB_FADE_IN,
        delayMillis = AppMotion.TAB_FADE_OUT,
        easing = AppMotion.EmphasizedDecelerate,
    )
    return fadeIn(spec) + scaleIn(spec, initialScale = AppMotion.TAB_ENTER_SCALE)
}

/** 进入二级页：新页从右推入 */
private fun pushEnter(): EnterTransition =
    slideInHorizontally(tween(AppMotion.LONG, easing = AppMotion.EmphasizedDecelerate)) { it }

/** 进入二级页：旧页被盖住，向左退 1/4 并变淡 */
private fun pushExit(): ExitTransition =
    slideOutHorizontally(tween(AppMotion.LONG, easing = AppMotion.EmphasizedDecelerate)) {
        -it / AppMotion.COVERED_PAGE_OFFSET_DIVISOR
    } + fadeOut(tween(AppMotion.LONG), targetAlpha = AppMotion.COVERED_PAGE_ALPHA)

/** 返回：露出的页从左 1/4 处回位并恢复不透明 */
private fun popEnter(): EnterTransition =
    slideInHorizontally(tween(AppMotion.PAGE_POP, easing = AppMotion.Standard)) {
        -it / AppMotion.COVERED_PAGE_OFFSET_DIVISOR
    } + fadeIn(tween(AppMotion.PAGE_POP), initialAlpha = AppMotion.COVERED_PAGE_ALPHA)

/** 返回：被关掉的页向右推出 */
private fun popExit(): ExitTransition =
    slideOutHorizontally(tween(AppMotion.PAGE_POP, easing = AppMotion.EmphasizedAccelerate)) { it }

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

@Composable
fun AppNav(initialRoute: String? = null, routeToken: Int = 0) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentTab = Destination.entries.firstOrNull { it.route == currentRoute }
    val showBottomBar = currentTab != null
    // AnimatedVisibility 退场期间仍会绘制 dock，沿用离开前的 tab。
    var lastDockTab by remember { mutableStateOf(Destination.SCHEDULE) }
    val dockTab = currentTab ?: lastDockTab
    SideEffect { lastDockTab = dockTab }
    val view = LocalView.current
    // 应用内提示条宿主与「再点当前 tab」事件流，经 CompositionLocal 提供给各页
    val snackbarHost = remember { SnackbarHostState() }
    val messengerScope = rememberCoroutineScope()
    val messenger = remember(snackbarHost, messengerScope) { AppMessenger(snackbarHost, messengerScope) }
    val tabReselect = remember { MutableSharedFlow<String>(extraBufferCapacity = 1) }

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

    /**
     * 用户手动切 tab（点 dock / 横滑）：切到另一个 tab 时给一次轻触感，点当前 tab 不触发。
     * 外部直达、返回键回总览走 [switchTab]，不震。
     */
    fun userSwitchTab(route: String) {
        if (route != currentRoute) {
            view.tick()
        } else {
            // 再点当前 tab：通知该页回到顶部（不震动）
            tabReselect.tryEmit(route)
        }
        switchTab(route)
    }

    LaunchedEffect(initialRoute, routeToken) {
        if (initialRoute == null || initialRoute == Destination.SCHEDULE.route) return@LaunchedEffect
        if (Destination.entries.any { it.route == initialRoute }) {
            switchTab(initialRoute)
        } else {
            navController.navigate(initialRoute)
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
                    .padding(innerPadding)
                    // 横滑切 tab（松手判定版）：只在四个 tab 根页注册；二级页横滑无任何反应。
                    // pointerInput 以 currentRoute 为 key —— 离开 tab 根页时本块整体重建并直接返回。
                    // 总览周视图网格自带 horizontalScroll：在网格上起手的横滑由子级手势优先消费，不切 tab。
                    .pointerInput(currentRoute) {
                        tabSwipeGesture(
                            currentRoute = currentRoute,
                            dragThreshold = 80.dp,
                            flingVelocity = 800.dp,
                            switchTab = ::userSwitchTab,
                        )
                    },
            ) {
                // ⚠️ 嵌入式 Tab 页面没有自己的 Surface，LocalContentColor 会保持默认黑色，
                // 暗色模式下所有未显式指定颜色的文字/图标都不可见（第七轮实测缺陷）。
                // 这里统一注入 onSurface 语义色；背景保持透明不破坏课表壁纸。
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    LocalAppMessenger provides messenger,
                    LocalTabReselect provides tabReselect,
                ) {
                    NavHost(
                    navController = navController,
                    startDestination = Destination.SCHEDULE.route,
                    enterTransition = { pushEnter() },
                    exitTransition = { pushExit() },
                    popEnterTransition = { popEnter() },
                    popExitTransition = { popExit() },
                ) {
                    composable(
                        route = Destination.SCHEDULE.route,
                        // tab↔tab：淡出淡入；与二级页之间左右推入推出
                        enterTransition = { if (isTabToTab()) tabFadeIn() else pushEnter() },
                        exitTransition = { if (isTabToTab()) tabFadeOut() else pushExit() },
                        popEnterTransition = { if (isTabToTab()) tabFadeIn() else popEnter() },
                        popExitTransition = { if (isTabToTab()) tabFadeOut() else popExit() },
                    ) {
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
                    composable(
                        route = Destination.STUDY.route,
                        // tab↔tab：淡出淡入；与二级页之间左右推入推出
                        enterTransition = { if (isTabToTab()) tabFadeIn() else pushEnter() },
                        exitTransition = { if (isTabToTab()) tabFadeOut() else pushExit() },
                        popEnterTransition = { if (isTabToTab()) tabFadeIn() else popEnter() },
                        popExitTransition = { if (isTabToTab()) tabFadeOut() else popExit() },
                    ) {
                        com.huelpocket.app.ui.study.StudyScreen()
                    }
                    composable(
                        route = Destination.LIFE.route,
                        // tab↔tab：淡出淡入；与二级页之间左右推入推出
                        enterTransition = { if (isTabToTab()) tabFadeIn() else pushEnter() },
                        exitTransition = { if (isTabToTab()) tabFadeOut() else pushExit() },
                        popEnterTransition = { if (isTabToTab()) tabFadeIn() else popEnter() },
                        popExitTransition = { if (isTabToTab()) tabFadeOut() else popExit() },
                    ) {
                        com.huelpocket.app.ui.life.LifeScreen()
                    }
                    composable(
                        route = Destination.MINE.route,
                        // tab↔tab：淡出淡入；与二级页之间左右推入推出
                        enterTransition = { if (isTabToTab()) tabFadeIn() else pushEnter() },
                        exitTransition = { if (isTabToTab()) tabFadeOut() else pushExit() },
                        popEnterTransition = { if (isTabToTab()) tabFadeIn() else popEnter() },
                        popExitTransition = { if (isTabToTab()) tabFadeOut() else popExit() },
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
                        FocusScreen(onOpenStats = { navController.navigate(ROUTE_FOCUS_STATS) })
                    }
                    composable(route = ROUTE_PROMPT) {
                        PromptStandaloneScreen(onBack = { navController.popBackStack() })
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
                    composable(ROUTE_FOCUS_STATS) {
                        FocusStatsScreen(onBack = { navController.popBackStack() })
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

                AnimatedVisibility(
                    visible = showBottomBar,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically(tween(AppMotion.MEDIUM, easing = AppMotion.EmphasizedDecelerate)) { it } +
                        fadeIn(tween(AppMotion.MEDIUM)),
                    exit = slideOutVertically(tween(AppMotion.DOCK_EXIT, easing = AppMotion.EmphasizedAccelerate)) { it } +
                        fadeOut(tween(AppMotion.DOCK_EXIT)),
                ) {
                    GlassSurface(
                        shape = GlassTheme.shapes.capsule,
                        level = GlassLevel.Chrome,
                        contentColor = GlassTheme.colors.textPrimary,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .fillMaxWidth()
                            .height(64.dp)
                            // dock 独立横滑手势：贴屏幕底边实际行程短，阈值比页面层灵敏
                            //（40dp/500dp·s⁻¹ vs 页面 80dp/800dp·s⁻¹）。
                            // Tap 与 drag 由 touch slop 区分，图标点击不受影响。
                            .pointerInput(currentRoute) {
                                tabSwipeGesture(
                                    currentRoute = currentRoute,
                                    dragThreshold = 40.dp,
                                    flingVelocity = 500.dp,
                                    switchTab = ::userSwitchTab,
                                )
                            },
                    ) {
                        // 选中态只保留一个胶囊：按选中项整颗滑动（各 item 内不再各自画背景）
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val slotWidth = maxWidth / Destination.entries.size
                            val pillWidth = minOf(slotWidth - 8.dp, 76.dp)
                            val capsuleOffset by animateDpAsState(
                                targetValue = slotWidth * dockTab.ordinal + (slotWidth - pillWidth) / 2,
                                animationSpec = AppMotion.indicatorSpring(),
                                label = "dockCapsule",
                            )
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .offset(x = capsuleOffset)
                                    .size(width = pillWidth, height = 52.dp)
                                    .clip(GlassTheme.shapes.capsule)
                                    .background(GlassTheme.colors.selection)
                                    .border(1.dp, GlassTheme.colors.selectionStroke, GlassTheme.shapes.capsule),
                            )
                            Row(Modifier.fillMaxSize()) {
                                Destination.entries.forEach { destination ->
                                    DockItem(
                                        destination = destination,
                                        selected = dockTab == destination,
                                        enabled = showBottomBar,
                                        showDot = destination == Destination.MINE && hasUpdate,
                                        onClick = { userSwitchTab(destination.route) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    )
                                }
                            }
                        }
                    }
                }
                } // CompositionLocalProvider（onSurface 语义色、提示条、再点 tab 事件，覆盖 NavHost 与 Dock）
            }
        }

        // 提示条宿主：在 dock 之上，随 dock 显隐平滑移动
        val snackbarBottom by animateDpAsState(
            targetValue = if (showBottomBar) 80.dp else 16.dp,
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
                modifier = Modifier.padding(horizontal = 16.dp),
                shape = GlassRoundedShape(14.dp),
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                actionColor = MaterialTheme.colorScheme.inversePrimary,
            )
        }
    }
}

/**
 * 悬浮 dock 为「滚动内容」预留下的底部余量：胶囊 64 + 上下边距 16 = 80，再加 16 呼吸。
 */
val DOCK_CLEARANCE = 96.dp

/**
 * dock 的单个 tab：24dp 图标 + 11sp 文字，选中 Filled / 未选中 Outlined。
 * 按下时图标与文字整体缩放到 0.9，无涟漪；更新红点跟随图标右上角。
 */
@Composable
private fun DockItem(
    destination: Destination,
    selected: Boolean,
    enabled: Boolean,
    showDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) AppMotion.DOCK_PRESSED_SCALE else 1f,
        animationSpec = AppMotion.pressSpring(),
        label = "dockItemPress",
    )
    val tint by animateColorAsState(
        targetValue = if (selected) GlassTheme.colors.accent else GlassTheme.colors.textSecondary,
        animationSpec = tween(AppMotion.SHORT, easing = AppMotion.Standard),
        label = "dockIconTint",
    )
    Box(
        modifier = modifier.selectable(
            selected = selected,
            enabled = enabled,
            interactionSource = interaction,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                Icon(
                    imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
                if (showDot) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(GlassTheme.colors.danger),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = destination.label,
                color = tint,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
