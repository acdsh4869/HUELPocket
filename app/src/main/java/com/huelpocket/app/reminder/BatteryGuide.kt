package com.huelpocket.app.reminder

/**
 * 省电白名单引导的**纯逻辑**：机型识别、文案、要不要引导。
 *
 * 刻意不 import 任何 Android 类型 —— 判定与文案全部能在 JVM 单测里跑，
 * 系统调用（PowerManager / Intent）留在 [ReminderNotifications]。
 *
 * 背景：上课提醒的闹钟能正常排上，但进程被系统冻结后到点叫不醒 App，通知一条都发不出。
 * App 侧改不了厂商策略，只能检测 + 引导，所以这里最要紧的是**别说大话**：
 * `isIgnoringBatteryOptimizations` 只反映 AOSP 的 Doze 白名单，读不到厂商的自启动 /
 * 后台高耗电，因此已豁免之后仍然保留一份折叠说明（[BatteryGuideState.EXEMPTED_VENDOR_STEPS]）。
 */

/** 机型分组：只决定文案里给出的设置路径，不参与任何权限判定。 */
enum class BatteryVendor(val label: String) {
    VIVO("vivo / iQOO"),
    XIAOMI("小米 / Redmi / POCO"),
    HUAWEI("华为 / 荣耀"),
    OPPO("OPPO / 一加 / realme"),
    SAMSUNG("三星"),
    OTHER("其他"),
}

/**
 * `Build.MANUFACTURER` → 机型分组。
 *
 * 用 contains 而不是全等：厂商串在不同机型 / 系统版本上大小写与前后缀并不统一
 * （`HUAWEI` / `Xiaomi` / `vivo` 都出现过）。认不出来的品牌一律 [BatteryVendor.OTHER]，
 * 走"在系统设置里搜索关键词"的通用说明，而不是瞎猜一条路径。
 */
internal fun resolveBatteryVendor(manufacturer: String?): BatteryVendor {
    val m = manufacturer?.trim()?.lowercase().orEmpty()
    return when {
        m.isEmpty() -> BatteryVendor.OTHER
        m.contains("vivo") || m.contains("iqoo") -> BatteryVendor.VIVO
        m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> BatteryVendor.XIAOMI
        m.contains("huawei") || m.contains("honor") -> BatteryVendor.HUAWEI
        m.contains("oppo") || m.contains("oneplus") || m.contains("realme") -> BatteryVendor.OPPO
        m.contains("samsung") -> BatteryVendor.SAMSUNG
        else -> BatteryVendor.OTHER
    }
}

/** 上课提醒设置区里，这块引导该显示成什么。 */
enum class BatteryGuideState {
    /** 提醒没开：整块不渲染，不打扰。 */
    HIDDEN,

    /** 没进系统电池优化白名单：进 App 主动弹窗 + 设置页常驻提示。 */
    NEEDS_EXEMPTION,

    /** 已豁免，但厂商那几项读不到：只留一条折叠说明，不弹窗。 */
    EXEMPTED_VENDOR_STEPS,
}

internal fun resolveBatteryGuideState(
    reminderEnabled: Boolean,
    ignoringBatteryOptimizations: Boolean,
): BatteryGuideState = when {
    !reminderEnabled -> BatteryGuideState.HIDDEN
    !ignoringBatteryOptimizations -> BatteryGuideState.NEEDS_EXEMPTION
    else -> BatteryGuideState.EXEMPTED_VENDOR_STEPS
}

/**
 * 进 App 时要不要主动弹窗。
 *
 * 「同一天最多问一次」是刻意选的：只在未豁免时弹，用户处理过（暂不 / 去设置）之后
 * 今天不再打扰，明天开 App 还会再提醒一次 —— 提醒一直收不到的人需要被推一把，
 * 但每次启动都弹会让人直接卸载。
 *
 * [lastDismissedEpochDay] 是**用户处理过**的那天，不是「显示过」的那天：
 * 弹窗可能刚显示就被状态变化收掉，用户根本没看见，那不该消耗当天的额度。
 */
internal fun shouldShowBatteryGuideDialog(
    state: BatteryGuideState,
    lastDismissedEpochDay: Long,
    todayEpochDay: Long,
    suppressed: Boolean = false,
): Boolean = !suppressed &&
    state == BatteryGuideState.NEEDS_EXEMPTION &&
    lastDismissedEpochDay != todayEpochDay

/** 一个机型对应的整套文案。 */
internal data class BatteryGuideCopy(
    val vendor: BatteryVendor,
    val title: String,
    val summary: String,
    val steps: List<String>,
    val exemptedSummary: String,
    val actionLabel: String,
)

/** 与 `R.string.app_name` 一致；纯逻辑拿不到资源，所以在这里固定一份。 */
private const val APP_LABEL = "口袋财大"

internal fun batteryGuideCopy(vendor: BatteryVendor): BatteryGuideCopy = BatteryGuideCopy(
    vendor = vendor,
    title = "上课提醒可能收不到",
    summary = "系统会把不常打开的应用冻结在后台，到点叫不醒本应用，提醒就发不出来。" +
        "按下面的路径放行后，提醒才能按你设的提前量准时响。",
    steps = vendorSteps(vendor),
    exemptedSummary = "系统电池优化已豁免。但手机厂商的后台限制本应用读不到，" +
        "${vendorPhrase(vendor)}还需手动开下面几项，否则提醒仍可能不响。",
    actionLabel = "去电池优化设置",
)

private fun vendorPhrase(vendor: BatteryVendor): String =
    if (vendor == BatteryVendor.OTHER) "你的手机" else "${vendor.label} 机型"

/**
 * 各品牌的后台放行路径。
 *
 * 这些路径来自厂商官方支持页与多来源一致的说明，**不同系统版本的菜单名会变**，
 * 所以文案统一用「→」把菜单串起来，让用户能对照着找，而不是只给一个入口名。
 */
private fun vendorSteps(vendor: BatteryVendor): List<String> = when (vendor) {
    BatteryVendor.VIVO -> listOf(
        "设置 → 电池 → 后台耗电管理 → $APP_LABEL → 允许后台高耗电",
        "设置 → 应用与权限 → 权限管理 → 自启动 → 允许 $APP_LABEL",
        "在最近任务里下拉「$APP_LABEL」卡片加锁",
    )

    BatteryVendor.XIAOMI -> listOf(
        "设置 → 应用设置 → 应用管理 → $APP_LABEL → 省电策略 → 无限制",
        "在 $APP_LABEL 的应用信息页里把「自启动」打开",
        "在最近任务里长按「$APP_LABEL」卡片 → 锁定",
    )

    BatteryVendor.HUAWEI -> listOf(
        "设置 → 应用和服务 → 应用启动管理 → $APP_LABEL → 关闭「自动管理」",
        "在 $APP_LABEL 这一页勾选允许自启动、允许关联启动、允许后台活动",
        "在最近任务里下拉「$APP_LABEL」卡片加锁",
    )

    BatteryVendor.OPPO -> listOf(
        "设置 → 应用管理 → $APP_LABEL → 耗电管理 → 允许完全后台行为",
        "在 $APP_LABEL 的耗电管理页里打开「允许自启动」",
        "在最近任务里长按「$APP_LABEL」卡片 → 锁定",
    )

    BatteryVendor.SAMSUNG -> listOf(
        "设置 → 电池 → 后台使用限制 → 从不休眠的应用 → 添加 $APP_LABEL",
        "设置 → 应用程序 → $APP_LABEL → 电池 → 不受限制",
    )

    BatteryVendor.OTHER -> listOf(
        "在系统设置里搜索「自启动」，允许 $APP_LABEL 自启动",
        "搜索「电池优化」或「后台管理」，把 $APP_LABEL 设为不优化 / 无限制",
        "在最近任务里锁定 $APP_LABEL（长按或下拉卡片）",
    )
}
