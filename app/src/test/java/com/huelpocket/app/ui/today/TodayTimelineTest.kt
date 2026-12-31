package com.huelpocket.app.ui.today

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.ui.settings.colorHueDegrees
import com.huelpocket.app.ui.theme.paletteColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 时间轴构建规则的回归测试：空档怎么切、排序、边界。 */
class TodayTimelineTest {

    private fun contrastRatio(a: Color, b: Color): Float {
        val l1 = max(a.luminance(), b.luminance())
        val l2 = min(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    private fun course(start: Int, end: Int, name: String = "课") =
        TimelineEntry(TimelineKind.COURSE, start, end, title = name)

    private fun focus(start: Int, end: Int, tag: String = "自习") =
        TimelineEntry(TimelineKind.FOCUS, start, end, title = tag)

    @Test
    fun `没有课也没有记录时是空轴`() {
        assertTrue(TodayTimeline.build(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `两节课之间够长就产生空档`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 645), course(665, 710)), // 10:00-10:45, 11:05-11:50
            focuses = emptyList(),
        )
        val gaps = out.filter { it.kind == TimelineKind.GAP }
        assertEquals(1, gaps.size)
        assertEquals(645, gaps[0].startMin)
        assertEquals(665, gaps[0].endMin) // 20 分钟
    }

    @Test
    fun `课间太短不产生空档`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 645), course(655, 700)), // 课间只有 10 分钟
            focuses = emptyList(),
        )
        assertTrue(out.none { it.kind == TimelineKind.GAP })
        assertEquals(2, out.size)
    }

    @Test
    fun `一节课都没有时不画空档`() {
        val out = TodayTimeline.build(
            courses = emptyList(),
            focuses = listOf(focus(540, 565)),
        )
        assertTrue(out.none { it.kind == TimelineKind.GAP })
        assertEquals(1, out.size)
    }

    @Test
    fun `只有一节课时没有任何空档`() {
        val out = TodayTimeline.build(courses = listOf(course(840, 940)), focuses = emptyList())
        assertTrue(out.none { it.kind == TimelineKind.GAP })
        assertEquals(1, out.size)
    }

    @Test
    fun `只上课不专注时轴上只有课和课间空档`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 645), course(785, 830)), // 10:00-10:45, 13:05-13:50
            focuses = emptyList(),
        )
        assertEquals(listOf(TimelineKind.COURSE, TimelineKind.GAP, TimelineKind.COURSE), out.map { it.kind })
        assertEquals(645, out[1].startMin)
        assertEquals(785, out[1].endMin)
    }

    @Test
    fun `空档会统计其中已专注的时长`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 645), course(785, 830)), // 10:00-10:45, 13:05-13:50
            focuses = listOf(focus(660, 685), focus(700, 725)),   // 11:00-11:25, 11:40-12:05
        )
        val gap = out.first { it.kind == TimelineKind.GAP && it.startMin == 645 }
        assertEquals(50 * 60, gap.usedSeconds) // 两段各 25 分钟
    }

    @Test
    fun `按时间排序且同一分钟先课后空档再专注`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 645), course(700, 745)),
            focuses = listOf(focus(600, 625)),
        )
        assertEquals(600, out[0].startMin)
        assertEquals(TimelineKind.COURSE, out[0].kind)
        assertEquals(TimelineKind.FOCUS, out[1].kind)
        assertTrue(out.zipWithNext().all { (a, b) -> a.startMin <= b.startMin })
    }

    @Test
    fun `重叠的课不会算出负长度的空档`() {
        val out = TodayTimeline.build(
            courses = listOf(course(600, 690), course(640, 730)), // 调课撞在一起
            focuses = emptyList(),
        )
        assertTrue(out.none { it.kind == TimelineKind.GAP })
        assertEquals(2, out.size)
    }

    @Test
    fun `covers 是左闭右开`() {
        val c = course(600, 645)
        assertTrue(c.covers(600))
        assertTrue(c.covers(644))
        assertTrue(!c.covers(645))
    }

    @Test
    fun `时间格式化`() {
        assertEquals("08:00", TodayTimeline.clock(480))
        assertEquals("22:05", TodayTimeline.clock(1325))
        assertEquals("00:00", TodayTimeline.clock(1440))
        assertEquals("45 分钟", TodayTimeline.duration(45))
        assertEquals("1 小时", TodayTimeline.duration(60))
        assertEquals("1 小时 20 分", TodayTimeline.duration(80))
        assertEquals("2 小时 5 分", TodayTimeline.duration(125))
    }

    @Test
    fun `解析 HH mm 文本`() {
        assertEquals(480, TodayTimeline.minuteOfDay("08:00"))
        assertEquals(485, TodayTimeline.minuteOfDay("8:05"))
        assertEquals(null, TodayTimeline.minuteOfDay(null))
        assertEquals(null, TodayTimeline.minuteOfDay(""))
        assertEquals(null, TodayTimeline.minuteOfDay("abc"))
        assertEquals(null, TodayTimeline.minuteOfDay("25:00"))
    }

    @Test
    fun `正在上课时把现在锚定在课程内且不生成外部现在行`() {
        val entries = listOf(
            course(480, 585, "高数"), // 08:00-09:45
            course(605, 710, "线代"), // 10:05-11:50
        )
        val items = TodayTimeline.buildRenderItems(entries, nowMin = 532) // 08:52

        assertTrue(
            "进行中时不应在外部/下一节课上方插入独立 NowRow",
            items.none { it is TimelineRenderItem.NowIndicatorItem },
        )
        assertEquals(2, items.size)
        val first = items[0] as TimelineRenderItem.EntryItem
        val second = items[1] as TimelineRenderItem.EntryItem
        assertTrue("第一节应标记 ongoing", first.ongoing)
        assertFalse("第二节不应标记 ongoing", second.ongoing)
        assertTrue("进行中进度应大于 0 且小于 1", first.progress in 0.4f..0.6f)
        assertFalse("首节点上方不出头", first.connectTop)
        assertTrue("首节点向下连接", first.connectBottom)
        assertTrue("末节点向上连接", second.connectTop)
        assertFalse("末节点下方不出头", second.connectBottom)
        assertEquals(20, first.gapAfterMinutes)
    }

    @Test
    fun `课间休息时在对应空隙插入独立现在指示且竖线不断裂`() {
        val entries = listOf(
            course(480, 585, "早课"), // 08:00-09:45
            course(840, 945, "午课"), // 14:00-15:45
        )
        val items = TodayTimeline.buildRenderItems(entries, nowMin = 720) // 12:00

        assertEquals(3, items.size)
        val first = items[0] as TimelineRenderItem.EntryItem
        val now = items[1] as TimelineRenderItem.NowIndicatorItem
        val second = items[2] as TimelineRenderItem.EntryItem

        assertFalse(first.connectTop)
        assertTrue(first.connectBottom)
        assertTrue(now.connectTop)
        assertTrue(now.connectBottom)
        assertTrue(second.connectTop)
        assertFalse(second.connectBottom)
        assertEquals(135, first.gapAfterMinutes) // 12:00 - 09:45
        assertEquals(120, now.gapAfterMinutes)   // 14:00 - 12:00
    }

    @Test
    fun `所有课程结束后在末尾展示现在指示且首尾线闭合`() {
        val entries = listOf(course(480, 585, "早课"))
        val items = TodayTimeline.buildRenderItems(entries, nowMin = 600)

        assertEquals(2, items.size)
        val first = items[0] as TimelineRenderItem.EntryItem
        val now = items[1] as TimelineRenderItem.NowIndicatorItem
        assertFalse(first.connectTop)
        assertTrue(first.connectBottom)
        assertTrue(now.connectTop)
        assertFalse(now.connectBottom)
        assertEquals(15, first.gapAfterMinutes)
    }

    @Test
    fun `节点间距随真实间隔变化并受上下限约束`() {
        val shortBreak = TodayTimeline.gapDpValue(10)
        val lunchBreak = TodayTimeline.gapDpValue(130)
        val hugeBreak = TodayTimeline.gapDpValue(500)

        assertTrue("10 分钟课间不低于下限", shortBreak >= TodayTimeline.MIN_GAP_DP)
        assertTrue("午休长间隔应明显大于 10 分钟课间", lunchBreak > shortBreak + 10f)
        assertTrue("超长间隔应封顶防止卡片过长", hugeBreak <= TodayTimeline.MAX_GAP_DP)
    }

    @Test
    fun `现在节点强调色在所有精选主题深浅色下均满足 WCAG AA 对比度`() {
        for (palette in ColorPalette.CURATED_WHEEL_ORDER) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette, dark)
                val accent = resolveNowAccentColor(scheme.primary, scheme.tertiary, scheme.surface)
                val ratio = contrastRatio(accent, scheme.surface)
                assertTrue(
                    "$palette/$dark 现在节点强调色对比度应 >= 4.5:1，实测 $ratio",
                    ratio >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `辅色与主色过于接近的主题会把现在强调色色相拉开至少 45 度`() {
        val closeTertiaryPalettes = listOf(
            ColorPalette.NORD_BLUE,
            ColorPalette.LINEAR_INDIGO,
            ColorPalette.BURGUNDY_RED,
        )
        for (palette in closeTertiaryPalettes) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette, dark)
                val accent = resolveNowAccentColor(scheme.primary, scheme.tertiary, scheme.surface)
                val primaryHue = colorHueDegrees(scheme.primary)
                val accentHue = colorHueDegrees(accent)
                assertTrue("$palette/$dark 强调色应有可测色相", primaryHue != null && accentHue != null)
                val raw = abs(accentHue!!.toFloat() - primaryHue!!.toFloat())
                val separation = min(raw, 360f - raw)
                assertTrue(
                    "$palette/$dark 强调色与主色色相间隔应 >= 45°，实测 $separation",
                    separation >= 45f,
                )
            }
        }
    }

    @Test
    fun `辅色本身已足够区分的主题直接沿用辅色色相`() {
        val tertiaryPalettes = listOf(
            ColorPalette.CLAUDE_CLAY,
            ColorPalette.LAMBORGHINI_GOLD,
            ColorPalette.MOCHA_BROWN,
            ColorPalette.ROSE_PINE,
            ColorPalette.SAGE_GREEN,
        )
        for (palette in tertiaryPalettes) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette, dark)
                val accent = resolveNowAccentColor(scheme.primary, scheme.tertiary, scheme.surface)
                val tertiaryHue = colorHueDegrees(scheme.tertiary)!!
                val accentHue = colorHueDegrees(accent)!!
                val raw = abs(accentHue.toFloat() - tertiaryHue.toFloat())
                val diff = min(raw, 360f - raw)
                assertTrue(
                    "$palette/$dark 强调色色相应沿用辅色（偏差 $diff 度）",
                    diff <= 3f,
                )
            }
        }
    }

    @Test
    fun `课程备注键按课程与时段稳定生成且跨周一致`() {
        val week1 = CourseNoteStore.keyOf(
            semesterId = 20261,
            courseCode = "CS101",
            courseName = "数据结构",
            weekday = 2,
            startUnit = 1,
            endUnit = 2,
        )
        val week2SameSlot = CourseNoteStore.keyOf(
            semesterId = 20261,
            courseCode = "CS101",
            courseName = "数据结构",
            weekday = 2,
            startUnit = 1,
            endUnit = 2,
        )
        val anotherSlot = CourseNoteStore.keyOf(
            semesterId = 20261,
            courseCode = "CS101",
            courseName = "数据结构",
            weekday = 4,
            startUnit = 3,
            endUnit = 4,
        )
        assertEquals(week1, week2SameSlot)
        assertTrue("同一课程不同时段应分开记录备注", week1 != anotherSlot)
    }

    @Test
    fun `课程备注键在没有课程编码时回落到课程名`() {
        val byCode = CourseNoteStore.keyOf(
            semesterId = 20261,
            courseCode = "CS101",
            courseName = "数据结构",
            weekday = 2,
            startUnit = 1,
            endUnit = 2,
        )
        val byName = CourseNoteStore.keyOf(
            semesterId = 20261,
            courseCode = "",
            courseName = "数据结构",
            weekday = 2,
            startUnit = 1,
            endUnit = 2,
        )
        // 教务没给课程编码时用课程名，保证仍能落键（不能因为 code 为空就写空键）
        assertTrue("无课程编码时应回落课程名", byName.contains("数据结构"))
        assertTrue("有编码时不应含课程名", !byCode.contains("数据结构"))
    }

    @Test
    fun `跨学期同课不同备注键`() {
        val spring = CourseNoteStore.keyOf(
            semesterId = 20261, courseCode = "CS101", courseName = "数据结构",
            weekday = 2, startUnit = 1, endUnit = 2,
        )
        val autumn = CourseNoteStore.keyOf(
            semesterId = 20262, courseCode = "CS101", courseName = "数据结构",
            weekday = 2, startUnit = 1, endUnit = 2,
        )
        assertTrue("换学期应重新记备注", spring != autumn)
    }

    // ---- 专注碎片过滤 ----

    private fun focusRecord(
        actualSeconds: Int,
        completed: Boolean,
        phase: com.huelpocket.app.domain.Phase = com.huelpocket.app.domain.Phase.FOCUS,
    ) = com.huelpocket.app.domain.FocusRecord(
        id = 1L,
        tagId = null,
        tagName = "自习",
        phase = phase,
        startedAt = 1_000_000L,
        endedAt = 1_000_000L + actualSeconds * 1_000L,
        actualSeconds = actualSeconds,
        completed = completed,
    )

    @Test
    fun `不足 1 分钟且已中断的专注碎片不上时间轴`() {
        assertFalse(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 3, completed = false)))
        assertFalse(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 59, completed = false)))
    }

    @Test
    fun `满 1 分钟的中断专注仍上时间轴`() {
        assertTrue(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 60, completed = false)))
        assertTrue(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 120, completed = false)))
    }

    @Test
    fun `完成的专注无论多短都上时间轴`() {
        assertTrue(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 30, completed = true)))
        assertTrue(shouldShowFocusOnTimeline(focusRecord(actualSeconds = 1500, completed = true)))
    }

    // ---- 首页静态 3 条切片 ----

    private fun entryItem(
        start: Int,
        end: Int,
        ongoing: Boolean = false,
    ): TimelineRenderItem = TimelineRenderItem.EntryItem(
        entry = course(start, end),
        ongoing = ongoing,
        progress = 0f,
        connectTop = true,
        connectBottom = true,
        gapAfterMinutes = 0,
    )

    private fun nowItem(nowMin: Int): TimelineRenderItem =
        TimelineRenderItem.NowIndicatorItem(
            nowMin = nowMin,
            connectTop = true,
            connectBottom = false,
            gapAfterMinutes = 0,
        )

    /** 节点身份（不看连线标记）：切片会重封首尾，所以不能用引用相等比。 */
    private fun nodeKey(item: TimelineRenderItem): Any = when (item) {
        is TimelineRenderItem.EntryItem -> item.entry
        is TimelineRenderItem.NowIndicatorItem -> item.nowMin
    }

    /** 断言切片首尾封口、中间全连：截断后的竖线不许凭空冒头。 */
    private fun assertCleanConnectors(items: List<TimelineRenderItem>) {
        assertTrue("切片不应为空", items.isNotEmpty())
        assertFalse("首条不应向上连线", items.first().connectTop)
        assertFalse("末条不应向下连线", items.last().connectBottom)
        items.drop(1).forEach { assertTrue("中间节点应向上连线", it.connectTop) }
        items.dropLast(1).forEach { assertTrue("中间节点应向下连线", it.connectBottom) }
    }

    /** 断言切片确实是原列表 [start]..[start+3) 这一段，且首尾重新封口。 */
    private fun assertSliceRange(
        items: List<TimelineRenderItem>,
        start: Int,
        slice: List<TimelineRenderItem>,
    ) {
        assertEquals(3, slice.size)
        assertEquals(
            items.subList(start, start + 3).map(::nodeKey),
            slice.map(::nodeKey),
        )
        assertCleanConnectors(slice)
    }

    @Test
    fun `切片不超过 3 条时原样返回`() {
        val items = listOf(nowItem(470), entryItem(480, 525))
        assertSame(items, TodayTimeline.compactSlice(items))
        assertSame(emptyList<TimelineRenderItem>(), TodayTimeline.compactSlice(emptyList()))
    }

    @Test
    fun `早上现在节点在首位时切片为现在加最近两节课`() {
        val items = listOf(
            nowItem(470),
            entryItem(480, 525),
            entryItem(540, 585),
            entryItem(600, 645),
            entryItem(660, 705),
        )
        assertSliceRange(items, 0, TodayTimeline.compactSlice(items))
    }

    @Test
    fun `中午现在节点在中间时切片为前后各一条`() {
        val items = listOf(
            entryItem(480, 525), // done0
            entryItem(540, 585), // done1
            nowItem(600),        // index 2
            entryItem(660, 705), // next0
            entryItem(720, 765), // next1
        )
        assertSliceRange(items, 1, TodayTimeline.compactSlice(items))
    }

    @Test
    fun `进行中的课在中间时切片以它为中心`() {
        val items = listOf(
            entryItem(480, 525),                 // done0
            entryItem(540, 585),                 // done1
            entryItem(600, 690, ongoing = true), // index 2
            entryItem(720, 765),                 // next0
        )
        assertSliceRange(items, 1, TodayTimeline.compactSlice(items))
    }

    @Test
    fun `傍晚全部结课时切片为最近两节课加现在`() {
        val items = listOf(
            entryItem(480, 525), // done0
            entryItem(540, 585), // done1
            entryItem(600, 645), // done2
            entryItem(660, 705), // done3
            nowItem(720),        // index 4 == lastIndex
        )
        assertSliceRange(items, 2, TodayTimeline.compactSlice(items))
    }

    @Test
    fun `没有现在也没有进行中时切片取列表开头三条`() {
        val items = listOf(
            entryItem(480, 525),
            entryItem(540, 585),
            entryItem(600, 645),
            entryItem(660, 705),
        )
        assertSliceRange(items, 0, TodayTimeline.compactSlice(items))
    }

    // ---- 已结束 hero 文案 ----

    @Test
    fun `有今日课且有明日首节时给出明日节数与首节提示`() {
        val copy = finishedHeroCopy(
            todayCourseCount = 3,
            tomorrowFirstCourse = course(480, 525, "高数"),
            tomorrowCourseCount = 2,
        )
        assertEquals("今日安排", copy.tag)
        assertEquals("明日 2 项", copy.pill)
        assertEquals("今日安排已结束", copy.title)
        assertEquals("明天首项 08:00 · 高数", copy.meta)
    }

    @Test
    fun `今日无课但有明日首节时标题为今日无课`() {
        val copy = finishedHeroCopy(
            todayCourseCount = 0,
            tomorrowFirstCourse = course(600, 645, "线代"),
            tomorrowCourseCount = 1,
        )
        assertEquals("今日安排", copy.tag)
        assertEquals("明日 1 项", copy.pill)
        assertEquals("今日无安排", copy.title)
        assertEquals("明天首项 10:00 · 线代", copy.meta)
    }

    @Test
    fun `明日有首节但节数拿不到时用明日有课兑底`() {
        val copy = finishedHeroCopy(
            todayCourseCount = 1,
            tomorrowFirstCourse = course(480, 525, "高数"),
            tomorrowCourseCount = 0,
        )
        assertEquals("明日有安排", copy.pill)
        assertEquals("今日安排已结束", copy.title)
        assertEquals("明天首项 08:00 · 高数", copy.meta)
    }

    @Test
    fun `有今日课但明天无课时提示明日无课`() {
        val copy = finishedHeroCopy(
            todayCourseCount = 2,
            tomorrowFirstCourse = null,
            tomorrowCourseCount = 0,
        )
        assertEquals("今日安排", copy.tag)
        assertEquals("明日无安排", copy.pill)
        assertEquals("今日安排已结束", copy.title)
        assertEquals("明天无安排，好好休息", copy.meta)
    }

    @Test
    fun `今日与明日都无课时提示双无课`() {
        val copy = finishedHeroCopy(
            todayCourseCount = 0,
            tomorrowFirstCourse = null,
            tomorrowCourseCount = 0,
        )
        assertEquals("今日安排", copy.tag)
        assertEquals("今日无安排", copy.pill)
        assertEquals("今日无安排", copy.title)
        assertEquals("明天无安排，好好休息", copy.meta)
    }
}
