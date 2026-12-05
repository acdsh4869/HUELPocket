package com.huelpocket.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 首页布局（模块排序 + 显示/隐藏）纯函数单测。
 *
 * 重点在「容错」与「前向兼容」：旧配置、损坏字符串、未知枚举名都不能让首页白屏。
 */
class HomeLayoutPrefsTest {

    private val defaultOrder = HomeModule.entries

    @Test
    fun `default prefs use enum order with nothing hidden`() {
        val prefs = UiPrefs()
        assertEquals(
            "默认顺序应为枚举声明顺序",
            listOf(
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.TODAY_TIMELINE,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            prefs.homeModuleOrder,
        )
        assertEquals("默认不应隐藏任何模块", emptySet<HomeModule>(), prefs.hiddenHomeModules)
        assertEquals("默认可见模块应全部可见", defaultOrder, prefs.visibleHomeModules)
        assertTrue("默认布局应判定为默认", isDefaultHomeLayout(prefs.homeModuleOrder, prefs.hiddenHomeModules))
    }

    @Test
    fun `isDefaultHomeLayout rejects reorder and hidden modules`() {
        val reordered = defaultOrder.reversed()
        assertFalse(
            "顺序被改动后不算默认布局",
            isDefaultHomeLayout(reordered, emptySet()),
        )
        assertFalse(
            "隐藏了模块后不算默认布局",
            isDefaultHomeLayout(defaultOrder, setOf(HomeModule.FOCUS)),
        )
        assertTrue(
            "恢复默认后应重新判定为默认布局",
            isDefaultHomeLayout(defaultOrder, emptySet()),
        )
    }

    @Test
    fun `moveHomeModuleOrder swaps neighbours and keeps bounds`() {
        assertEquals(
            "第二项上移应与首项交换",
            listOf(
                HomeModule.STUDY_HEATMAP,
                HomeModule.FOCUS,
                HomeModule.TODAY_TIMELINE,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            moveHomeModuleOrder(defaultOrder, HomeModule.STUDY_HEATMAP, -1),
        )
        assertEquals(
            "第二项下移应与第三项交换",
            listOf(
                HomeModule.FOCUS,
                HomeModule.TODAY_TIMELINE,
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            moveHomeModuleOrder(defaultOrder, HomeModule.STUDY_HEATMAP, 1),
        )
        assertEquals(
            "首项上移应保持不变",
            defaultOrder,
            moveHomeModuleOrder(defaultOrder, HomeModule.FOCUS, -1),
        )
        assertEquals(
            "末项（洗衣倒计时）下移应保持不变",
            defaultOrder,
            moveHomeModuleOrder(defaultOrder, HomeModule.LAUNDRY_TIMER, 1),
        )
        assertEquals(
            "delta 为 0 时应保持不变",
            defaultOrder,
            moveHomeModuleOrder(defaultOrder, HomeModule.TODAY_TIMELINE, 0),
        )
    }

    @Test
    fun `moveHomeModuleOrder normalizes incomplete order before moving`() {
        val partial = listOf(HomeModule.TODAY_TIMELINE, HomeModule.FOCUS)
        assertEquals(
            "缺失模块补齐后，首项上移仍是补齐后的顺序",
            listOf(
                HomeModule.TODAY_TIMELINE,
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            moveHomeModuleOrder(partial, HomeModule.TODAY_TIMELINE, -1),
        )
    }

    @Test
    fun `toggleHomeModuleHidden hides shows and is idempotent`() {
        val hidden = toggleHomeModuleHidden(emptySet(), HomeModule.FOCUS, true)
        assertEquals("隐藏专注模块", setOf(HomeModule.FOCUS), hidden)
        assertEquals(
            "再次隐藏同一模块结果不变",
            hidden,
            toggleHomeModuleHidden(hidden, HomeModule.FOCUS, true),
        )
        assertEquals(
            "重新显示后集合为空",
            emptySet<HomeModule>(),
            toggleHomeModuleHidden(hidden, HomeModule.FOCUS, false),
        )
        assertEquals(
            "移除本就未隐藏的模块结果仍为空",
            emptySet<HomeModule>(),
            toggleHomeModuleHidden(emptySet(), HomeModule.STUDY_HEATMAP, false),
        )
    }

    @Test
    fun `visibleHomeModules filters hidden while keeping custom order`() {
        val prefs = UiPrefs(
            homeModuleOrder = listOf(
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.STUDY_HEATMAP,
                HomeModule.FOCUS,
                HomeModule.TODAY_TIMELINE,
                HomeModule.LAUNDRY_TIMER,
            ),
            hiddenHomeModules = setOf(HomeModule.STUDY_HEATMAP),
        )
        assertEquals(
            "可见模块应按自定义顺序且过滤隐藏项",
            listOf(
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.FOCUS,
                HomeModule.TODAY_TIMELINE,
                HomeModule.LAUNDRY_TIMER,
            ),
            prefs.visibleHomeModules,
        )
    }

    @Test
    fun `serialize and parse round trip for order`() {
        val order = listOf(
            HomeModule.STUDY_HEATMAP,
            HomeModule.CUSTOM_SCHEDULE,
            HomeModule.TODAY_TIMELINE,
            HomeModule.FOCUS,
            HomeModule.LAUNDRY_TIMER,
        )
        val raw = serializeHomeModuleOrder(order)
        assertEquals(
            "序列化结果应为逗号分隔枚举名",
            "STUDY_HEATMAP,CUSTOM_SCHEDULE,TODAY_TIMELINE,FOCUS,LAUNDRY_TIMER",
            raw,
        )
        assertEquals("往返后顺序不变", order, parseHomeModuleOrder(raw))
    }

    @Test
    fun `serialize and parse round trip for all hidden`() {
        val all = HomeModule.entries.toSet()
        val raw = serializeHiddenHomeModules(all)
        assertEquals(
            "全隐藏序列化应按枚举声明顺序",
            "FOCUS,STUDY_HEATMAP,TODAY_TIMELINE,CUSTOM_SCHEDULE,LAUNDRY_TIMER",
            raw,
        )
        assertEquals("全隐藏集合往返一致", all, parseHiddenHomeModules(raw))
        assertEquals("空集合序列化为空串", "", serializeHiddenHomeModules(emptySet()))
        assertEquals("空串解析为空集合", emptySet<HomeModule>(), parseHiddenHomeModules(""))
    }

    @Test
    fun `parse ignores blank unknown and damaged entries`() {
        val raw = " FOCUS , ,UNKNOWN_MODULE,, TODAY_TIMELINE ,,  ,"
        assertEquals(
            "未知/空白项应被忽略，缺失模块按默认顺序补齐到末尾",
            listOf(
                HomeModule.FOCUS,
                HomeModule.TODAY_TIMELINE,
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder(raw),
        )
        assertEquals(
            "隐藏集合解析同样忽略未知与空白项",
            setOf(HomeModule.FOCUS, HomeModule.TODAY_TIMELINE),
            parseHiddenHomeModules(raw),
        )
        assertEquals("null 输入回落默认顺序", defaultOrder, parseHomeModuleOrder(null))
        assertEquals("空串输入回落默认顺序", defaultOrder, parseHomeModuleOrder(""))
        assertEquals("纯垃圾输入回落默认顺序", defaultOrder, parseHomeModuleOrder("!!!,,???"))
        assertEquals("null 输入无隐藏项", emptySet<HomeModule>(), parseHiddenHomeModules(null))
        assertEquals("垃圾输入无隐藏项", emptySet<HomeModule>(), parseHiddenHomeModules(",,???"))
    }

    @Test
    fun `parse deduplicates repeated entries`() {
        assertEquals(
            "重复项只保留第一次出现的位置",
            listOf(
                HomeModule.TODAY_TIMELINE,
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("TODAY_TIMELINE,FOCUS,TODAY_TIMELINE,FOCUS"),
        )
        assertEquals(
            "隐藏集合天然去重",
            setOf(HomeModule.FOCUS),
            parseHiddenHomeModules("FOCUS,FOCUS, FOCUS"),
        )
    }

    @Test
    fun `legacy config missing modules appends defaults in enum order`() {
        assertEquals(
            "旧配置只含部分模块时，其余模块按默认顺序补到末尾",
            listOf(
                HomeModule.TODAY_TIMELINE,
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("TODAY_TIMELINE,FOCUS"),
        )
        assertEquals(
            "仅含末位模块时也应补齐到五位",
            listOf(
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.TODAY_TIMELINE,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("CUSTOM_SCHEDULE"),
        )
        assertEquals(
            "已完整的顺序不应被改动",
            defaultOrder,
            parseHomeModuleOrder("FOCUS,STUDY_HEATMAP,TODAY_TIMELINE,CUSTOM_SCHEDULE,LAUNDRY_TIMER"),
        )
    }

    /**
     * 老版本（只有 4 个模块）写入的配置串，反序列化时必须把新增的
     * [HomeModule.LAUNDRY_TIMER] 自动补齐到**末尾**，且原有 4 项顺序一字不改。
     */
    @Test
    fun `legacy four module config appends laundry timer at the end`() {
        assertEquals(
            "老版本默认 4 模块配置应在末尾补上 LAUNDRY_TIMER",
            listOf(
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.TODAY_TIMELINE,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("FOCUS,STUDY_HEATMAP,TODAY_TIMELINE,CUSTOM_SCHEDULE"),
        )
        assertEquals(
            "打乱顺序的老 4 模块配置应保留原序并把 LAUNDRY_TIMER 追加到末尾",
            listOf(
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.TODAY_TIMELINE,
                HomeModule.FOCUS,
                HomeModule.STUDY_HEATMAP,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("CUSTOM_SCHEDULE,TODAY_TIMELINE,FOCUS,STUDY_HEATMAP"),
        )
        assertEquals(
            "另一组乱序老配置同样只补末尾一项",
            listOf(
                HomeModule.STUDY_HEATMAP,
                HomeModule.CUSTOM_SCHEDULE,
                HomeModule.TODAY_TIMELINE,
                HomeModule.FOCUS,
                HomeModule.LAUNDRY_TIMER,
            ),
            parseHomeModuleOrder("STUDY_HEATMAP,CUSTOM_SCHEDULE,TODAY_TIMELINE,FOCUS"),
        )
        assertFalse(
            "老 4 模块配置补齐后应判定为非默认布局（顺序变了）",
            isDefaultHomeLayout(
                parseHomeModuleOrder("STUDY_HEATMAP,CUSTOM_SCHEDULE,TODAY_TIMELINE,FOCUS"),
                emptySet(),
            ),
        )
        assertEquals(
            "补齐后的老配置序列化即升级为新 5 模块配置",
            "FOCUS,STUDY_HEATMAP,TODAY_TIMELINE,CUSTOM_SCHEDULE,LAUNDRY_TIMER",
            serializeHomeModuleOrder(
                parseHomeModuleOrder("FOCUS,STUDY_HEATMAP,TODAY_TIMELINE,CUSTOM_SCHEDULE"),
            ),
        )
    }
}
