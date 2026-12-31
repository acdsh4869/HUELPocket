package com.huelpocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.huelpocket.app.core.WeekSettings
import com.huelpocket.app.core.WeekSource
import com.huelpocket.app.core.WeekStartDay
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** 课程格里显示哪些内容（老师不在这里显示：点开课程详情能看到，格子太小放不下） */
enum class CourseTextMode {
    NAME,
    NAME_ROOM,

    /** 已废弃：早期版本允许在格子里显示老师，现在统一按「课名+地点」处理（读偏好时会自动降级） */
    @Deprecated("课表格子不再显示老师")
    NAME_TEACHER_ROOM,
}

/** 格子密度：影响行高与字号（9sp 太小，标准档提到 11sp） */
enum class GridDensity { COMPACT, STANDARD, COMFORTABLE }

/** 课程配色：多彩（按课程代码取色）/ 单色（统一用主题色） */
enum class CourseColorMode { COLORFUL, SINGLE }

/**
 * 课程块描边。
 *
 * 虚线用于把相邻、颜色接近的课程块分开，避免"连成一片"看不出边界。
 * 这里刻意把原来的「显示网格线」开关合并进来 —— 它本质就是同一种东西的实线形式。
 */
enum class BlockBorder { NONE, SOLID, DASHED }

/** 深浅色：跟随系统 / 始终浅色 / 始终深色 */
enum class DarkMode { SYSTEM, LIGHT, DARK }

/**
 * 首页（「日」视图）可自定义的卡片模块。
 *
 * 枚举声明顺序即**默认顺序**（[HomeModule.entries]）：
 * 专注 → 专注足迹 → 今天的时间轴 → 今天的日程 → 洗衣倒计时。
 *
 * 新模块一律**追加到末尾**：老版本只写过前 4 个模块的顺序串，
 * 反序列化时 [parseHomeModuleOrder] 会把缺失项按此顺序补到末尾。
 */
enum class HomeModule {
    /** 专注：番茄钟、随机提示音与今日专注进度 */
    FOCUS,

    /** 专注足迹：学习热力图与学情看板入口 */
    STUDY_HEATMAP,

    /** 今天的时间轴：今日课程与专注记录 */
    TODAY_TIMELINE,

    /** 今天的日程：当天有自定义日程时自动显示 */
    CUSTOM_SCHEDULE,

    /** 洗衣倒计时：胖乖自动识别到运行中洗衣机时自动浮出，到点通知取衣 */
    LAUNDRY_TIMER,

    /** 近期考试：有即将到来的考试时自动浮出倒计时卡片，无考试自动隐藏 */
    UPCOMING_EXAMS,
}

/**
 * 解析首页模块顺序（逗号分隔的枚举名）。
 *
 * 容错策略：
 * - 空白 / null / 未知枚举名 / 重复项一律忽略；
 * - 缺失的模块按 [HomeModule.entries] 的默认顺序**追加到末尾** ——
 *   老版本配置（只写过部分模块）或未来新增模块都能被自动补齐，不会漏卡片。
 */
fun parseHomeModuleOrder(raw: String?): List<HomeModule> {
    val parsed = raw.orEmpty()
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { name -> runCatching { HomeModule.valueOf(name) }.getOrNull() }
        .distinct()
    val missing = HomeModule.entries.filterNot { it in parsed }
    return parsed + missing
}

/** 序列化首页模块顺序；非法/重复项先经 [parseHomeModuleOrder] 规范化，保证写入即合法。 */
fun serializeHomeModuleOrder(order: List<HomeModule>): String =
    parseHomeModuleOrder(order.joinToString(",") { it.name }).joinToString(",") { it.name }

/** 解析被隐藏的首页模块；未知 / 空白 / 损坏项安全忽略。 */
fun parseHiddenHomeModules(raw: String?): Set<HomeModule> = raw.orEmpty()
    .split(',')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .mapNotNull { name -> runCatching { HomeModule.valueOf(name) }.getOrNull() }
    .toSet()

/** 序列化被隐藏的首页模块（按枚举声明顺序输出，结果稳定）。 */
fun serializeHiddenHomeModules(hidden: Set<HomeModule>): String =
    HomeModule.entries.filter { it in hidden }.joinToString(",") { it.name }

/**
 * 上移 / 下移一个模块。
 *
 * [delta] 为 -1（上移）或 +1（下移）；越界、[module] 不存在或 [delta] 为 0 时
 * 安全返回**规范化后的**原顺序（缺失模块已按默认顺序补齐）。
 */
fun moveHomeModuleOrder(
    order: List<HomeModule>,
    module: HomeModule,
    delta: Int,
): List<HomeModule> {
    val normalized = parseHomeModuleOrder(order.joinToString(",") { it.name })
    val from = normalized.indexOf(module)
    if (from < 0) return normalized
    val to = from + delta
    if (delta == 0 || to !in normalized.indices) return normalized
    return normalized.toMutableList().apply {
        val moved = removeAt(from)
        add(to, moved)
    }
}

/** 显示 / 隐藏某个模块；幂等，重复调用结果一致。 */
fun toggleHomeModuleHidden(
    hidden: Set<HomeModule>,
    module: HomeModule,
    hiddenNow: Boolean,
): Set<HomeModule> = if (hiddenNow) hidden + module else hidden - module

/** 是否仍是默认布局（默认顺序 + 无隐藏）。 */
fun isDefaultHomeLayout(order: List<HomeModule>, hidden: Set<HomeModule>): Boolean =
    order == HomeModule.entries && hidden.isEmpty()

/**
 * 界面风格（组件质感与交互语言，与 [ColorPalette] 正交解耦）。
 * 当前全应用统一使用 [LIQUID_GLASS] 液态玻璃质感，保留此抽象以便未来接入差异化新风格。
 */
enum class ThemeStyle {
    /** 默认：液态玻璃质感（glass-ui 方向光描边 + 悬浮 Dock / 迷你条实时折射）。 */
    LIQUID_GLASS,
}

/**
 * 全应用调色盘 / 取色来源（共 13 套：[DYNAMIC] 为独立跟随系统壁纸开关，其余 12 套为精选色盘）。
 *
 * 12 色珠转盘顺序见 [CURATED_WHEEL_ORDER]。
 */
enum class ColorPalette(val seedArgb: Int?) {
    /** 中性灰（默认，延续原灰玻璃黑白高级感） */
    NEUTRAL(null),

    /** 跟随系统壁纸（Android 12+ Material You 动态取色） */
    DYNAMIC(null),

    /** 北欧霜蓝（参考 Nord Theme 冰川蓝灰与极夜蓝黑阶梯） */
    NORD_BLUE(0xFF4C6B94.toInt()),

    /** Linear 暗夜靛紫（深邃黑紫暗底） */
    LINEAR_INDIGO(0xFF5E6AD2.toInt()),

    /** Claude 陶土橙（按 getdesign.md/claude 羊皮纸浅底与深炭棕暗底精校） */
    CLAUDE_CLAY(0xFFA9583E.toInt()),

    /** 勃艮第酒红（低饱和复古酒红 / 深酒炭黑暗底） */
    BURGUNDY_RED(0xFF7A1F33.toInt()),

    /** 流光黑金（参考 getdesign.md/lamborghini 暗黑超跑阶梯与沉稳流光金） */
    LAMBORGHINI_GOLD(0xFFD4AF37.toInt()),

    /** 拿铁棕（燕麦奶白浅底 / 深焙咖啡暗底） */
    MOCHA_BROWN(0xFF6D4C41.toInt()),

    /** 紫罗兰（老版经典紫 #6750A4） */
    PURPLE(0xFF6750A4.toInt()),

    /** 青苔鼠尾草（低饱和暖黄绿，桥接流光黑金与松柏绿的 88° 自然调） */
    SAGE_GREEN(0xFF566B3B.toInt()),

    /** 松柏绿（老版经典绿 #2E7D32） */
    GREEN(0xFF2E7D32.toInt()),

    /** 海盐青（老版 #00838F） */
    TEAL(0xFF00838F.toInt()),

    /** 烟灰粉（参考 Rosé Pine Dawn / Main 干枯玫瑰莫兰迪粉灰） */
    ROSE_PINE(0xFF9E4B63.toInt());

    companion object {
        /** 12 颗精选色珠按色相与冷暖过渡的顺时针排布（不含 [DYNAMIC]）。 */
        val CURATED_WHEEL_ORDER: List<ColorPalette> = listOf(
            NEUTRAL,
            CLAUDE_CLAY,
            MOCHA_BROWN,
            LAMBORGHINI_GOLD,
            SAGE_GREEN,
            GREEN,
            TEAL,
            NORD_BLUE,
            LINEAR_INDIGO,
            PURPLE,
            ROSE_PINE,
            BURGUNDY_RED,
        )
    }
}

/**
 * 老版本单层 `theme_preset` 枚举名到新两层 `(ThemeStyle, ColorPalette)` 的无损迁移映射。
 * 保持为纯函数，确保老版本覆盖安装零崩溃、不丢失原设置，并便于单测完整覆盖。
 */
fun migrateLegacyThemePreset(raw: String?): Pair<ThemeStyle, ColorPalette> = when (raw) {
    null, "", "GLASS" -> ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL
    "DYNAMIC" -> ThemeStyle.LIQUID_GLASS to ColorPalette.DYNAMIC
    "BLUE", "GRAPHITE" -> ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE
    "PURPLE" -> ThemeStyle.LIQUID_GLASS to ColorPalette.PURPLE
    "GREEN" -> ThemeStyle.LIQUID_GLASS to ColorPalette.GREEN
    "TEAL" -> ThemeStyle.LIQUID_GLASS to ColorPalette.TEAL
    "PINK" -> ThemeStyle.LIQUID_GLASS to ColorPalette.ROSE_PINE
    "AMBER" -> ThemeStyle.LIQUID_GLASS to ColorPalette.CLAUDE_CLAY
    else -> ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL
}

private fun parseColorPaletteAlias(raw: String): ColorPalette? =
    runCatching { ColorPalette.valueOf(raw) }.getOrNull() ?: when (raw) {
        // 兼容历史/过渡测试版写入的旧调色盘枚举名，确保覆盖安装无损
        "BLUE", "APPLE_BLUE", "GRAPHITE" -> ColorPalette.NORD_BLUE
        "RAYCAST_RED" -> ColorPalette.BURGUNDY_RED
        "AMBER", "MISTRAL_ORANGE", "NOTION_SAND" -> ColorPalette.CLAUDE_CLAY
        "MIRO_YELLOW" -> ColorPalette.LAMBORGHINI_GOLD
        "AIRBNB_CORAL", "PINK", "ROSE" -> ColorPalette.ROSE_PINE
        "EMERALD" -> ColorPalette.GREEN
        else -> null
    }

/**
 * 综合读取新键与旧键：优先采用 `theme_style` / `color_palette`，缺失、旧别名或残留的
 * `MINIMAL_FLAT` 等非法值时安全回落，绝不崩溃。
 */
internal fun resolveThemeSelection(
    rawStyle: String?,
    rawPalette: String?,
    legacyPreset: String?,
): Pair<ThemeStyle, ColorPalette> {
    val migrated = migrateLegacyThemePreset(legacyPreset)
    val style = rawStyle?.let { runCatching { ThemeStyle.valueOf(it) }.getOrNull() }
        ?: migrated.first
    val palette = rawPalette?.let(::parseColorPaletteAlias)
        ?: migrated.second
    return style to palette
}

/**
 * 「柔雾氛围壁纸层」的默认浓淡（65%）。
 *
 * 取值区间统一夹紧到 [AMBIENT_WALLPAPER_INTENSITY_MIN]..[AMBIENT_WALLPAPER_INTENSITY_MAX]：
 * 下限保证「开了就看得见」，上限保证「最浓也不会糊住正文对比度」。
 */
const val DEFAULT_AMBIENT_WALLPAPER_INTENSITY = 0.65f

/** 氛围壁纸浓淡下限（再淡就等于没开）。 */
const val AMBIENT_WALLPAPER_INTENSITY_MIN = 0.25f

/** 氛围壁纸浓淡上限（再浓就会压到正文对比度）。 */
const val AMBIENT_WALLPAPER_INTENSITY_MAX = 1.0f

data class UiPrefs(
    /** 是否显示周六周日（关掉就是只显示工作日 5 列，列宽更宽、字更大） */
    val showWeekend: Boolean = true,
    val blockBorder: BlockBorder = BlockBorder.DASHED,
    val courseTextMode: CourseTextMode = CourseTextMode.NAME_ROOM,
    val density: GridDensity = GridDensity.STANDARD,
    /** "正在上的课"描边高亮 —— 借鉴 Sked 的 liveCourseOutline */
    val liveOutlineEnabled: Boolean = true,
    val liveOutlineWidth: Int = 2,
    val colorMode: CourseColorMode = CourseColorMode.COLORFUL,
    /**
     * 电价（元/度）。服务端的配置里虽然有个 "Electricity rate" 字段，
     * 但实测值是空的（show=false, value=null），所以只能手填。
     * 默认 0.568 是河南居民合表电价，和学校宿舍电费口径一致。
     */
    val energyPricePerKwh: Float = 0.568f,
    /** 界面风格（默认液态玻璃） */
    val themeStyle: ThemeStyle = ThemeStyle.LIQUID_GLASS,
    /** 调色盘（默认中性灰） */
    val colorPalette: ColorPalette = ColorPalette.NEUTRAL,
    /** 上一次选中的固定精选色盘（关闭「跟随系统壁纸」后无损恢复） */
    val lastStaticPalette: ColorPalette = ColorPalette.NEUTRAL,
    /** 页面顶部日期与大标题是否启用衬线体 */
    val serifHeadlines: Boolean = false,
    /** 深浅色（默认跟随系统） */
    val darkMode: DarkMode = DarkMode.SYSTEM,
    /**
     * 两个槽位**各自**的房间可读名（如"柳园20号楼 101"）。
     *
     * ⚠️ 为什么要分开存：照明与空调是两套独立表计，**可以是两个不同的房间** ——
     * 换校区试查、或者学校只回了"绑定房间"那一路时就会这样。
     * 以前只有一个 `roomLabel` 给两张卡共用，谁最后保存就覆盖谁：
     * 点一次「从学校账户读取」（只填照明那一路）就会把空调卡下面的房间名也写成照明那间，
     * 看起来像"怎么查都显示我自己寝室"。
     *
     * 留空表示没有可读名，界面会退回用内置房间表按房间 ID 反查，再退回直接显示 ID。
     */
    val lightRoomLabel: String? = null,
    val acRoomLabel: String? = null,
    /** 检测更新里被用户「不再提醒」的版本号（如 "0.33.0"）；null = 没屏蔽过任何版本 */
    val updateMutedVersion: String? = null,
    /** 首页模块顺序（默认 [HomeModule.entries]；读偏好时缺失项会自动补齐） */
    val homeModuleOrder: List<HomeModule> = HomeModule.entries,
    /** 被用户隐藏的首页模块（默认全显示） */
    val hiddenHomeModules: Set<HomeModule> = emptySet(),
    /** 上课前提醒总开关（默认关闭：没主动开启就不该有通知） */
    val classReminderEnabled: Boolean = false,
    /** 提前多少分钟提醒（合法 5..60，默认 15） */
    val classReminderLeadMinutes: Int = 15,
    /** 柔雾氛围壁纸层开关（默认开启：让玻璃卡片后面有一层随主题色联动的柔光） */
    val ambientWallpaper: Boolean = true,
    /** 氛围壁纸浓淡（0.25..1.0，默认 [DEFAULT_AMBIENT_WALLPAPER_INTENSITY]） */
    val ambientWallpaperIntensity: Float = DEFAULT_AMBIENT_WALLPAPER_INTENSITY,
    /** 全局持久化的当前启用学期 ID（日视图 / 周视图 / 小组件 / 提醒统一单一数据源；null = 首次智能推断） */
    val activeSemesterId: Int? = null,
    /** 教务 `<option selected>` 最近一次推荐的学期 ID（仅作「有新学期」温和提示，绝不劫持当前学期） */
    val easRecommendedSemesterId: Int? = null,
    /** 周课表是否淡灰显示非本周课程（默认关闭，保持界面清爽） */
    val showNonCurrentWeekCourses: Boolean = false,
) {
    /** 当前可见的首页模块：按自定义顺序过滤掉隐藏项 */
    val visibleHomeModules: List<HomeModule>
        get() = homeModuleOrder.filterNot { it in hiddenHomeModules }

    val dayCount: Int get() = if (showWeekend) 7 else 5

    val cellHeightDp: Int
        get() = when (density) {
            GridDensity.COMPACT -> 48
            GridDensity.STANDARD -> 54
            GridDensity.COMFORTABLE -> 64
        }

    val courseFontSp: Float
        get() = when (density) {
            GridDensity.COMPACT -> 9.5f
            GridDensity.STANDARD -> 11f
            GridDensity.COMFORTABLE -> 12.5f
        }

    val roomFontSp: Float
        get() = when (density) {
            GridDensity.COMPACT -> 8f
            GridDensity.STANDARD -> 9f
            GridDensity.COMFORTABLE -> 10f
        }
}

private val Context.uiPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "ui_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 冷启动主题镜像（同步 SharedPreferences）。
 *
 * 为什么需要它：DataStore 是**异步**的，第一帧永远读不到它 —— 以前冷启动会先拿
 * `UiPrefs()` 的默认值渲染一帧中性灰，再跳变到用户真正的主题，也就是"灰闪"。
 * 这里把**只影响首帧配色**的 7 个键同步镜像一份到 SharedPreferences（读取 < 1ms），
 * [MainActivity] 在 `setContent` 之前就能拿到真实主题，连原生 window 底色都能对上。
 */
private const val BOOT_CACHE_NAME = "ui_prefs_boot_cache"

class UiPrefsStore(context: Context) {

    private val store = context.applicationContext.uiPrefsStore

    /** 同步镜像的宿主：只在主线程读一次，写入用 apply() 异步落盘 */
    private val bootCache = context.applicationContext
        .getSharedPreferences(BOOT_CACHE_NAME, Context.MODE_PRIVATE)

    /**
     * 同步读取首帧需要的主题快照（7 个键，< 1ms）。
     *
     * 全新安装时这几个键都不存在 —— 每个键各自回落到默认值，等价于 [UiPrefs] 的默认主题，
     * 不会崩也不会拿到半套设置。
     */
    fun readBootSnapshot(): UiPrefs {
        val (style, palette) = resolveThemeSelection(
            rawStyle = bootCache.getString(BOOT_KEY_THEME_STYLE, null),
            rawPalette = bootCache.getString(BOOT_KEY_COLOR_PALETTE, null),
            legacyPreset = null,
        )
        val lastStatic = bootCache.getString(BOOT_KEY_LAST_STATIC_PALETTE, null)
            ?.let(::parseColorPaletteAlias)
            ?.takeIf { it != ColorPalette.DYNAMIC }
            ?: palette.takeIf { it != ColorPalette.DYNAMIC }
            ?: ColorPalette.NEUTRAL
        val dark = bootCache.getString(BOOT_KEY_DARK_MODE, null)
            ?.let { runCatching { DarkMode.valueOf(it) }.getOrNull() }
            ?: DarkMode.SYSTEM
        val serif = bootCache.getBoolean(BOOT_KEY_SERIF_HEADLINES, false)
        // 氛围壁纸也属于「首帧就该对上」的键：否则冷启动会先画一层没有柔光的纯色背景，
        // 再跳变成有柔光的，视觉上就是一次"背景闪一下"。
        val ambient = bootCache.getBoolean(BOOT_KEY_AMBIENT_WALLPAPER, true)
        val ambientIntensity = bootCache
            .getFloat(BOOT_KEY_AMBIENT_WALLPAPER_INTENSITY, DEFAULT_AMBIENT_WALLPAPER_INTENSITY)
            .coerceIn(AMBIENT_WALLPAPER_INTENSITY_MIN, AMBIENT_WALLPAPER_INTENSITY_MAX)
        return UiPrefs(
            themeStyle = style,
            colorPalette = palette,
            lastStaticPalette = lastStatic,
            darkMode = dark,
            serifHeadlines = serif,
            ambientWallpaper = ambient,
            ambientWallpaperIntensity = ambientIntensity,
        )
    }

    /** 把主题相关的 7 个键镜像到同步缓存；只在值真的变了时才写，避免每次 flow 都落盘。 */
    private fun mirrorBootSnapshot(prefs: UiPrefs) {
        val palette = prefs.colorPalette.name
        val lastStatic = prefs.lastStaticPalette.name
        val style = prefs.themeStyle.name
        val dark = prefs.darkMode.name
        val serif = prefs.serifHeadlines
        val ambient = prefs.ambientWallpaper
        val ambientIntensity = prefs.ambientWallpaperIntensity.coerceIn(
            AMBIENT_WALLPAPER_INTENSITY_MIN,
            AMBIENT_WALLPAPER_INTENSITY_MAX,
        )
        if (bootCache.getString(BOOT_KEY_COLOR_PALETTE, null) == palette &&
            bootCache.getString(BOOT_KEY_LAST_STATIC_PALETTE, null) == lastStatic &&
            bootCache.getString(BOOT_KEY_THEME_STYLE, null) == style &&
            bootCache.getString(BOOT_KEY_DARK_MODE, null) == dark &&
            bootCache.getBoolean(BOOT_KEY_SERIF_HEADLINES, false) == serif &&
            bootCache.getBoolean(BOOT_KEY_AMBIENT_WALLPAPER, true) == ambient &&
            bootCache.getFloat(BOOT_KEY_AMBIENT_WALLPAPER_INTENSITY, DEFAULT_AMBIENT_WALLPAPER_INTENSITY) ==
            ambientIntensity
        ) {
            return
        }
        bootCache.edit()
            .putString(BOOT_KEY_THEME_STYLE, style)
            .putString(BOOT_KEY_COLOR_PALETTE, palette)
            .putString(BOOT_KEY_LAST_STATIC_PALETTE, lastStatic)
            .putString(BOOT_KEY_DARK_MODE, dark)
            .putBoolean(BOOT_KEY_SERIF_HEADLINES, serif)
            .putBoolean(BOOT_KEY_AMBIENT_WALLPAPER, ambient)
            .putFloat(BOOT_KEY_AMBIENT_WALLPAPER_INTENSITY, ambientIntensity)
            .apply()
    }

    /** 写完设置后从 DataStore 回读一次（已含 [mirrorBootSnapshot]）把同步缓存对齐。 */
    private suspend fun mirrorCurrentPrefs() {
        mirrorBootSnapshot(flow.first())
    }

    private val safeData: Flow<Preferences> = store.data.catch { err ->
        if (err is IOException) emit(emptyPreferences()) else throw err
    }

    val flow: Flow<UiPrefs> = safeData.map { p ->
        val (resolvedStyle, resolvedPalette) = resolveThemeSelection(
            rawStyle = p[KEY_THEME_STYLE],
            rawPalette = p[KEY_COLOR_PALETTE],
            legacyPreset = p[KEY_THEME_PRESET],
        )
        UiPrefs(
            showWeekend = p[KEY_SHOW_WEEKEND] ?: true,
            blockBorder = p[KEY_BLOCK_BORDER]?.let { runCatching { BlockBorder.valueOf(it) }.getOrNull() }
                ?: BlockBorder.DASHED,
            courseTextMode = p[KEY_TEXT_MODE]
                ?.let { runCatching { CourseTextMode.valueOf(it) }.getOrNull() }
                ?.takeIf { it != CourseTextMode.NAME_TEACHER_ROOM }   // 老设置自动降级
                ?: CourseTextMode.NAME_ROOM,
            density = p[KEY_DENSITY]?.let { runCatching { GridDensity.valueOf(it) }.getOrNull() }
                ?: GridDensity.STANDARD,
            liveOutlineEnabled = p[KEY_LIVE_OUTLINE] ?: true,
            liveOutlineWidth = p[KEY_LIVE_OUTLINE_WIDTH] ?: 2,
            colorMode = p[KEY_COLOR_MODE]?.let { runCatching { CourseColorMode.valueOf(it) }.getOrNull() }
                ?: CourseColorMode.COLORFUL,
            energyPricePerKwh = p[KEY_ENERGY_PRICE] ?: 0.568f,
            themeStyle = resolvedStyle,
            colorPalette = resolvedPalette,
            lastStaticPalette = p[KEY_LAST_STATIC_PALETTE]
                ?.let(::parseColorPaletteAlias)
                ?.takeIf { it != ColorPalette.DYNAMIC }
                ?: resolvedPalette.takeIf { it != ColorPalette.DYNAMIC }
                ?: ColorPalette.NEUTRAL,
            serifHeadlines = p[KEY_SERIF_HEADLINES] ?: false,
            darkMode = p[KEY_DARK_MODE]?.let { runCatching { DarkMode.valueOf(it) }.getOrNull() }
                ?: DarkMode.SYSTEM,
            lightRoomLabel = p[KEY_LIGHT_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            acRoomLabel = p[KEY_AC_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            updateMutedVersion = p[KEY_UPDATE_MUTED]?.takeIf { it.isNotBlank() },
            homeModuleOrder = parseHomeModuleOrder(p[KEY_HOME_MODULE_ORDER]),
            hiddenHomeModules = parseHiddenHomeModules(p[KEY_HIDDEN_HOME_MODULES]),
            classReminderEnabled = p[KEY_CLASS_REMINDER_ENABLED] ?: false,
            classReminderLeadMinutes = (p[KEY_CLASS_REMINDER_LEAD_MINUTES] ?: 15).coerceIn(5, 60),
            ambientWallpaper = p[KEY_AMBIENT_WALLPAPER] ?: true,
            ambientWallpaperIntensity = (p[KEY_AMBIENT_WALLPAPER_INTENSITY]
                ?: DEFAULT_AMBIENT_WALLPAPER_INTENSITY)
                .coerceIn(AMBIENT_WALLPAPER_INTENSITY_MIN, AMBIENT_WALLPAPER_INTENSITY_MAX),
            activeSemesterId = p[KEY_ACTIVE_SEMESTER_ID],
            easRecommendedSemesterId = p[KEY_EAS_RECOMMENDED_SEMESTER_ID],
            showNonCurrentWeekCourses = p[KEY_SHOW_NON_CURRENT_WEEK] ?: false,
        )
    }
        // 老用户升级：第一次跑 flow 就把 DataStore 里的真实主题镜像进同步缓存，
        // 下次冷启动立刻生效，不需要用户去改一次设置。
        .onEach { mirrorBootSnapshot(it) }

    // ── 上课前提醒 ──────────────────────────────────────────────────

    suspend fun setClassReminderEnabled(enabled: Boolean) = store.edit { p ->
        p[KEY_CLASS_REMINDER_ENABLED] = enabled
    }

    /** 提前分钟数：写入即夹紧到 5..60，界面怎么传都不会落库成非法值 */
    suspend fun setClassReminderLeadMinutes(minutes: Int) = store.edit { p ->
        p[KEY_CLASS_REMINDER_LEAD_MINUTES] = minutes.coerceIn(5, 60)
    }

    // ── 首页布局（排序 + 显示/隐藏）────────────────────────────────────

    suspend fun setHomeModuleOrder(order: List<HomeModule>) = store.edit { p ->
        p[KEY_HOME_MODULE_ORDER] = serializeHomeModuleOrder(order)
    }

    /** 上移（-1）/ 下移（+1）：在单次 DataStore 事务内原子计算，连续快点不丢序，越界安全无操作。 */
    suspend fun moveHomeModule(module: HomeModule, delta: Int) {
        store.edit { p ->
            val current = parseHomeModuleOrder(p[KEY_HOME_MODULE_ORDER])
            val next = moveHomeModuleOrder(current, module, delta)
            if (next != current) {
                p[KEY_HOME_MODULE_ORDER] = serializeHomeModuleOrder(next)
            }
        }
    }

    suspend fun setHomeModuleHidden(module: HomeModule, hidden: Boolean) = store.edit { p ->
        val current = parseHiddenHomeModules(p[KEY_HIDDEN_HOME_MODULES])
        val next = toggleHomeModuleHidden(current, module, hidden)
        if (next.isEmpty()) {
            p.remove(KEY_HIDDEN_HOME_MODULES)
        } else {
            p[KEY_HIDDEN_HOME_MODULES] = serializeHiddenHomeModules(next)
        }
    }

    /** 恢复默认布局：清掉排序与隐藏，等于「默认 5 个模块」。 */
    suspend fun resetHomeLayout() = store.edit { p ->
        p.remove(KEY_HOME_MODULE_ORDER)
        p.remove(KEY_HIDDEN_HOME_MODULES)
    }

    /** 「不再提醒」该版本的红点；传 null 清掉全部屏蔽（给设置里未来可能的"重新开启提醒"用） */
    suspend fun setUpdateMutedVersion(v: String?) =
        store.edit { p -> p[KEY_UPDATE_MUTED] = v.orEmpty() }

    suspend fun setShowWeekend(v: Boolean) = store.edit { it[KEY_SHOW_WEEKEND] = v }
    suspend fun setShowNonCurrentWeekCourses(v: Boolean) = store.edit { it[KEY_SHOW_NON_CURRENT_WEEK] = v }

    suspend fun activeSemesterId(): Int? = safeData.first()[KEY_ACTIVE_SEMESTER_ID]

    suspend fun calendarRepairVersion(): Int = safeData.first()[KEY_CALENDAR_REPAIR_VERSION] ?: 0

    suspend fun setActiveSemesterId(
        semesterId: Int?,
        markCalendarRepaired: Boolean = true,
    ) = store.edit { p ->
        if (semesterId != null) {
            p[KEY_ACTIVE_SEMESTER_ID] = semesterId
        } else {
            p.remove(KEY_ACTIVE_SEMESTER_ID)
        }
        if (markCalendarRepaired) {
            p[KEY_CALENDAR_REPAIR_VERSION] = CURRENT_CALENDAR_REPAIR_VERSION
        }
    }

    suspend fun markCalendarRepairDone() = store.edit { p ->
        p[KEY_CALENDAR_REPAIR_VERSION] = CURRENT_CALENDAR_REPAIR_VERSION
    }

    suspend fun easRecommendedSemesterId(): Int? = safeData.first()[KEY_EAS_RECOMMENDED_SEMESTER_ID]

    suspend fun setEasRecommendedSemesterId(semesterId: Int?) = store.edit { p ->
        if (semesterId != null) {
            p[KEY_EAS_RECOMMENDED_SEMESTER_ID] = semesterId
        } else {
            p.remove(KEY_EAS_RECOMMENDED_SEMESTER_ID)
        }
    }
    suspend fun setBlockBorder(v: BlockBorder) = store.edit { it[KEY_BLOCK_BORDER] = v.name }
    suspend fun setCourseTextMode(v: CourseTextMode) = store.edit { it[KEY_TEXT_MODE] = v.name }
    suspend fun setDensity(v: GridDensity) = store.edit { it[KEY_DENSITY] = v.name }
    suspend fun setLiveOutline(v: Boolean) = store.edit { it[KEY_LIVE_OUTLINE] = v }
    suspend fun setLiveOutlineWidth(v: Int) = store.edit { it[KEY_LIVE_OUTLINE_WIDTH] = v }
    suspend fun setColorMode(v: CourseColorMode) = store.edit { it[KEY_COLOR_MODE] = v.name }

    suspend fun setThemeStyle(v: ThemeStyle) = store.edit { p ->
        p[KEY_THEME_STYLE] = v.name
        if (p[KEY_COLOR_PALETTE] == null) {
            p[KEY_COLOR_PALETTE] = migrateLegacyThemePreset(p[KEY_THEME_PRESET]).second.name
        }
    }.also { mirrorCurrentPrefs() }

    suspend fun setColorPalette(v: ColorPalette) = store.edit { p ->
        p[KEY_COLOR_PALETTE] = v.name
        if (v != ColorPalette.DYNAMIC) {
            p[KEY_LAST_STATIC_PALETTE] = v.name
        }
        if (p[KEY_THEME_STYLE] == null) {
            p[KEY_THEME_STYLE] = migrateLegacyThemePreset(p[KEY_THEME_PRESET]).first.name
        }
    }.also { mirrorCurrentPrefs() }

    /** 独立开关「跟随系统壁纸」：开启切到 DYNAMIC，关闭无损恢复上次选中的精选色盘。 */
    suspend fun setDynamicWallpaper(enabled: Boolean) = store.edit { p ->
        val fallbackStatic = p[KEY_LAST_STATIC_PALETTE]
            ?.let(::parseColorPaletteAlias)
            ?.takeIf { it != ColorPalette.DYNAMIC }
            ?: p[KEY_COLOR_PALETTE]
                ?.let(::parseColorPaletteAlias)
                ?.takeIf { it != ColorPalette.DYNAMIC }
            ?: ColorPalette.NEUTRAL
        if (enabled) {
            p[KEY_LAST_STATIC_PALETTE] = fallbackStatic.name
            p[KEY_COLOR_PALETTE] = ColorPalette.DYNAMIC.name
        } else {
            p[KEY_COLOR_PALETTE] = fallbackStatic.name
        }
        if (p[KEY_THEME_STYLE] == null) {
            p[KEY_THEME_STYLE] = migrateLegacyThemePreset(p[KEY_THEME_PRESET]).first.name
        }
    }.also { mirrorCurrentPrefs() }

    suspend fun setSerifHeadlines(enabled: Boolean) = store.edit { p ->
        p[KEY_SERIF_HEADLINES] = enabled
    }.also { mirrorCurrentPrefs() }

    /** 柔雾氛围壁纸层总开关；同步镜像首帧缓存，冷启动背景一次到位不闪。 */
    suspend fun setAmbientWallpaper(enabled: Boolean) = store.edit { p ->
        p[KEY_AMBIENT_WALLPAPER] = enabled
    }.also { mirrorCurrentPrefs() }

    /** 氛围壁纸浓淡：写入即夹紧到 0.25..1.0，界面怎么拖都不会落库成非法值。 */
    suspend fun setAmbientWallpaperIntensity(intensity: Float) = store.edit { p ->
        p[KEY_AMBIENT_WALLPAPER_INTENSITY] = intensity.coerceIn(
            AMBIENT_WALLPAPER_INTENSITY_MIN,
            AMBIENT_WALLPAPER_INTENSITY_MAX,
        )
    }.also { mirrorCurrentPrefs() }

    suspend fun setDarkMode(v: DarkMode) = store.edit { p -> p[KEY_DARK_MODE] = v.name }
        .also { mirrorCurrentPrefs() }

    /**
     * 写**其中一路**的房间可读名。
     *
     * 只传要改的那一路 —— 另一路的房间名必须原样留着：
     * 两路可以是不同房间（见 [UiPrefs.lightRoomLabel] 的说明），
     * 一起覆盖就是"查了别的房间却显示自己的寝室名"那个 bug。
     * [light]/[ac] 传空串表示清掉（界面会退回按房间 ID 反查）。
     */
    suspend fun setRoomLabels(light: String? = null, ac: String? = null) = store.edit { p ->
        if (light != null) {
            if (light.isBlank()) p.remove(KEY_LIGHT_ROOM_LABEL) else p[KEY_LIGHT_ROOM_LABEL] = light
        }
        if (ac != null) {
            if (ac.isBlank()) p.remove(KEY_AC_ROOM_LABEL) else p[KEY_AC_ROOM_LABEL] = ac
        }
    }

    suspend fun setEnergyPricePerKwh(v: Float) = store.edit { p ->
        p[KEY_ENERGY_PRICE] = v.coerceIn(0.1f, 5f)
    }

    // ── 教学周参数（按学期分开存）──────────────────────────────────────

    /**
     * 读某个学期的周次参数。
     *
     * 为什么按学期存：不同学期开学日期不同；而且用户"手改过"这件事必须跟着学期走，
     * 否则新学期会被上学期的旧值粘住。
     */
    suspend fun weekSettings(semesterId: Int): WeekSettings {
        val p = safeData.first()
        return WeekSettings(
            weekOneStart = p[weekOneKey(semesterId)]?.let { LocalDate.ofEpochDay(it) },
            startDay = p[weekStartDayKey(semesterId)]
                ?.let { v -> runCatching { WeekStartDay.valueOf(v) }.getOrNull() }
                ?: WeekStartDay.MONDAY,
            totalWeeks = p[weekTotalKey(semesterId)]?.takeIf { it in 1..30 },
            confirmed = p[weekConfirmedKey(semesterId)] ?: false,
            source = p[weekSourceKey(semesterId)]
                ?.let { v -> runCatching { WeekSource.valueOf(v) }.getOrNull() }
                ?: WeekSource.INFERRED,
        )
    }

    suspend fun saveWeekSettings(semesterId: Int, s: WeekSettings) = store.edit { p ->
        if (s.weekOneStart != null) {
            p[weekOneKey(semesterId)] = s.weekOneStart.toEpochDay()
        } else {
            p.remove(weekOneKey(semesterId))
        }
        p[weekStartDayKey(semesterId)] = s.startDay.name
        if (s.totalWeeks != null) {
            p[weekTotalKey(semesterId)] = s.totalWeeks
        } else {
            p.remove(weekTotalKey(semesterId))
        }
        p[weekConfirmedKey(semesterId)] = s.confirmed
        p[weekSourceKey(semesterId)] = s.source.name
    }

    /**
     * 一次性清理 0.31.6 及以前那枚"自动推断"的研究生锚点。
     *
     * 那枚锚点是用课表内容反推出来的，实测存在 +1 周的错误（第 7 周被算成第 8 周）；
     * 如果不清理，它会被新逻辑当成"用户已确认"，错误就永远留着。
     */
    suspend fun migrateLegacyWeekAnchor() {
        val p = safeData.first()
        if (p[KEY_WEEK_SETTINGS_MIGRATED] == true) return
        store.edit { e ->
            e.remove(KEY_GMS_WEEK_ONE)
            e.remove(KEY_GMS_ANCHOR_TERM)
            e[KEY_WEEK_SETTINGS_MIGRATED] = true
        }
    }

    /** 清掉某学期的周次参数（「重置为自动值」用）：下次进入按「教务校历 → 推断」重填 */
    suspend fun clearWeekSettings(semesterId: Int) = store.edit { p ->
        p.remove(weekOneKey(semesterId))
        p.remove(weekStartDayKey(semesterId))
        p.remove(weekTotalKey(semesterId))
        p.remove(weekConfirmedKey(semesterId))
        p.remove(weekSourceKey(semesterId))
    }

    companion object {
        /** 一次性校历对齐迁移版本：升级时自动把旧版被教务误切的未来学期拉回当前校历在读学期 */
        const val CURRENT_CALENDAR_REPAIR_VERSION = 1

        val KEY_SHOW_WEEKEND = booleanPreferencesKey("show_weekend")
        val KEY_BLOCK_BORDER = stringPreferencesKey("block_border")
        val KEY_TEXT_MODE = stringPreferencesKey("course_text_mode")
        val KEY_DENSITY = stringPreferencesKey("grid_density")
        val KEY_LIVE_OUTLINE = booleanPreferencesKey("live_outline")
        val KEY_LIVE_OUTLINE_WIDTH = intPreferencesKey("live_outline_width")
        val KEY_COLOR_MODE = stringPreferencesKey("color_mode")
        val KEY_ENERGY_PRICE = floatPreferencesKey("energy_price_per_kwh")
        /** 旧单层配色键：只读兼容老用户迁移，新写入走 [KEY_THEME_STYLE] 与 [KEY_COLOR_PALETTE]。 */
        val KEY_THEME_PRESET = stringPreferencesKey("theme_preset")
        val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        val KEY_COLOR_PALETTE = stringPreferencesKey("color_palette")
        val KEY_LAST_STATIC_PALETTE = stringPreferencesKey("last_static_palette")
        val KEY_SERIF_HEADLINES = booleanPreferencesKey("serif_headlines")
        val KEY_DARK_MODE = stringPreferencesKey("dark_mode")

        /** 柔雾氛围壁纸层：开关 + 浓淡 */
        val KEY_AMBIENT_WALLPAPER = booleanPreferencesKey("ambient_wallpaper")
        val KEY_AMBIENT_WALLPAPER_INTENSITY = floatPreferencesKey("ambient_wallpaper_intensity")

        /** 旧的单槽位房间名（历史遗留）：已不再读写，留着只是没去动老用户的存储 */
        val KEY_LIGHT_ROOM_LABEL = stringPreferencesKey("light_room_label")
        val KEY_AC_ROOM_LABEL = stringPreferencesKey("ac_room_label")
        val KEY_UPDATE_MUTED = stringPreferencesKey("update_muted_version")

        /** 首页模块顺序 / 隐藏集合（逗号分隔枚举名，缺失键 = 默认布局） */
        val KEY_HOME_MODULE_ORDER = stringPreferencesKey("home_module_order")
        val KEY_HIDDEN_HOME_MODULES = stringPreferencesKey("hidden_home_modules")

        /** 上课前提醒：开关 + 提前分钟数 */
        val KEY_CLASS_REMINDER_ENABLED = booleanPreferencesKey("class_reminder_enabled")
        val KEY_CLASS_REMINDER_LEAD_MINUTES = intPreferencesKey("class_reminder_lead_minutes")

        /** 课表全局启用学期（防教务切空学期劫持）与非本周灰显开关 */
        val KEY_ACTIVE_SEMESTER_ID = intPreferencesKey("active_semester_id")
        val KEY_CALENDAR_REPAIR_VERSION = intPreferencesKey("calendar_repair_version")
        val KEY_EAS_RECOMMENDED_SEMESTER_ID = intPreferencesKey("eas_recommended_semester_id")
        val KEY_SHOW_NON_CURRENT_WEEK = booleanPreferencesKey("show_non_current_week_courses")

        /** 旧版（0.31.6 及以前）研究生周次锚点：只保留键名用于一次性清理 */
        val KEY_GMS_WEEK_ONE = androidx.datastore.preferences.core.longPreferencesKey("gms_week_one_epoch_day")
        val KEY_GMS_ANCHOR_TERM = stringPreferencesKey("gms_anchor_term")

        /** 一次性迁移标记：老锚点已清理（见 [UiPrefsStore.migrateLegacyWeekAnchor]） */
        val KEY_WEEK_SETTINGS_MIGRATED = booleanPreferencesKey("week_settings_migrated_v1")

        // 教学周参数按学期分开存：键名里带学期 id
        fun weekOneKey(semesterId: Int) = androidx.datastore.preferences.core.longPreferencesKey("week_one_$semesterId")
        fun weekStartDayKey(semesterId: Int) = stringPreferencesKey("week_start_day_$semesterId")
        fun weekTotalKey(semesterId: Int) = intPreferencesKey("week_total_$semesterId")
        fun weekConfirmedKey(semesterId: Int) = booleanPreferencesKey("week_confirmed_$semesterId")
        fun weekSourceKey(semesterId: Int) = stringPreferencesKey("week_source_$semesterId")

        // ── 同步启动缓存（SharedPreferences，非 DataStore）的键名 ──
        const val BOOT_KEY_THEME_STYLE = "theme_style"
        const val BOOT_KEY_COLOR_PALETTE = "color_palette"
        const val BOOT_KEY_LAST_STATIC_PALETTE = "last_static_palette"
        const val BOOT_KEY_DARK_MODE = "dark_mode"
        const val BOOT_KEY_SERIF_HEADLINES = "serif_headlines"
        const val BOOT_KEY_AMBIENT_WALLPAPER = "ambient_wallpaper"
        const val BOOT_KEY_AMBIENT_WALLPAPER_INTENSITY = "ambient_wallpaper_intensity"
    }
}
