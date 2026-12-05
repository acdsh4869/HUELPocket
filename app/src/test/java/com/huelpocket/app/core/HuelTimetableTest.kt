package com.huelpocket.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 教务「星期 / 周次」解析的回归测试。
 *
 * 这两件事都是「静默丢课」的高危点，而且真机上很难复现（周日有课但课表不显示、
 * 单双周课整门消失），所以全部钉成纯函数单测：
 *  - [HuelTimetable.parseWeekday] 必须把 `1..7` / `0` / 中文星期统一成 ISO `1..7`；
 *  - [HuelTimetable.parseWeeks] 必须优先位图、位图不可用时回退 `zcd` 文本、双空兜底 `1..20`。
 *
 * ⚠️ JUnit4 的 `assertEquals/assertTrue/assertFalse` 的 message 是**第一个**参数。
 */
class HuelTimetableTest {

    // ── parseWeekday ────────────────────────────────────────────────────

    @Test
    fun `numeric weekday 1 to 7 maps to iso 1 to 7`() {
        (1..7).forEach { n ->
            assertEquals("数字星期 $n 应映射为 ISO $n", n, HuelTimetable.parseWeekday(n.toString()))
        }
    }

    @Test
    fun `numeric zero maps to sunday`() {
        // 正方/部分排课系统把周日编码成 0：旧实现 toIntOrNull() 会得到 0，
        // 落到 weekday == 0 上，1..7 的渲染循环里整列丢掉 → 周日课消失
        assertEquals("xqj = \"0\" 应映射为周日 7", 7, HuelTimetable.parseWeekday("0"))
    }

    @Test
    fun `chinese weekday names map to iso`() {
        assertEquals("星期一 → 1", 1, HuelTimetable.parseWeekday("星期一"))
        assertEquals("星期二 → 2", 2, HuelTimetable.parseWeekday("星期二"))
        assertEquals("星期三 → 3", 3, HuelTimetable.parseWeekday("星期三"))
        assertEquals("星期四 → 4", 4, HuelTimetable.parseWeekday("星期四"))
        assertEquals("星期五 → 5", 5, HuelTimetable.parseWeekday("星期五"))
        assertEquals("星期六 → 6", 6, HuelTimetable.parseWeekday("星期六"))
        assertEquals("星期日 → 7", 7, HuelTimetable.parseWeekday("星期日"))
    }

    @Test
    fun `sunday aliases all map to seven`() {
        listOf("星期日", "周日", "星期天", "周天", "日").forEach { raw ->
            assertEquals("「$raw」应映射为周日 7", 7, HuelTimetable.parseWeekday(raw))
        }
    }

    @Test
    fun `blank xqj falls back to xqjmc`() {
        assertEquals(
            "xqj 为空时应回退看 xqjmc = 星期日",
            7,
            HuelTimetable.parseWeekday("", "星期日"),
        )
        assertEquals(
            "xqj 为 null 时应回退看 xqjmc = 周一",
            1,
            HuelTimetable.parseWeekday(null, "周一"),
        )
        assertEquals(
            "xqj 非法时也应回退看 xqjmc = 星期天",
            7,
            HuelTimetable.parseWeekday("abc", "星期天"),
        )
    }

    @Test
    fun `xqj wins over xqjmc when both valid`() {
        // xqj 是结构化字段，优先；xqjmc 只做兜底
        assertEquals("xqj 优先于 xqjmc", 3, HuelTimetable.parseWeekday("3", "星期日"))
    }

    @Test
    fun `unparsable weekday falls back to monday`() {
        assertEquals("异常值兜底周一", 1, HuelTimetable.parseWeekday("abc", "xyz"))
        assertEquals("双空兜底周一", 1, HuelTimetable.parseWeekday(null, null))
        assertEquals("空串兜底周一", 1, HuelTimetable.parseWeekday("", ""))
        assertEquals("越界数字兜底周一", 1, HuelTimetable.parseWeekday("9"))
    }

    // ── parseWeeks ──────────────────────────────────────────────────────

    @Test
    fun `bitmap expands to week list`() {
        // 位图 0b1111 = 第 1..4 周
        assertEquals(
            "位图 15 应展开为 1..4 周",
            listOf(1, 2, 3, 4),
            HuelTimetable.parseWeeks("15"),
        )
        // 位图 0b100001 = 第 1 周 + 第 6 周
        assertEquals(
            "位图 33 应展开为第 1、6 周",
            listOf(1, 6),
            HuelTimetable.parseWeeks("33"),
        )
    }

    @Test
    fun `zero bitmap falls back to zcd text`() {
        assertEquals(
            "oldzc = \"0\" 时回退解析 zcd = 1-16周",
            (1..16).toList(),
            HuelTimetable.parseWeeks("0", "1-16周"),
        )
        assertEquals(
            "oldzc 为空时回退解析 zcd = 5周",
            listOf(5),
            HuelTimetable.parseWeeks("", "5周"),
        )
        assertEquals(
            "oldzc 非数字时回退解析 zcd",
            listOf(2, 3),
            HuelTimetable.parseWeeks("abc", "2-3周"),
        )
    }

    @Test
    fun `zcd range text parses to contiguous weeks`() {
        assertEquals(
            "\"1-16周\" → 1..16",
            (1..16).toList(),
            HuelTimetable.parseWeeks("0", "1-16周"),
        )
    }

    @Test
    fun `zcd odd week text keeps odd weeks only`() {
        assertEquals(
            "\"1-15周(单)\" → 1,3,5,7,9,11,13,15",
            listOf(1, 3, 5, 7, 9, 11, 13, 15),
            HuelTimetable.parseWeeks("0", "1-15周(单)"),
        )
    }

    @Test
    fun `zcd even week text keeps even weeks only`() {
        assertEquals(
            "\"2-16周(双)\" → 2,4,6,8,10,12,14,16",
            listOf(2, 4, 6, 8, 10, 12, 14, 16),
            HuelTimetable.parseWeeks("0", "2-16周(双)"),
        )
        // 前缀写法（"(双)2-8周"）同样要认
        assertEquals(
            "\"(双)2-8周\" → 2,4,6,8",
            listOf(2, 4, 6, 8),
            HuelTimetable.parseWeeks("0", "(双)2-8周"),
        )
    }

    @Test
    fun `zcd single week text`() {
        assertEquals("\"5周\" → [5]", listOf(5), HuelTimetable.parseWeeks("0", "5周"))
    }

    @Test
    fun `zcd multi segment text merges and sorts`() {
        assertEquals(
            "\"1-4周,7-10周\" → 1..4 + 7..10",
            listOf(1, 2, 3, 4, 7, 8, 9, 10),
            HuelTimetable.parseWeeks("0", "1-4周,7-10周"),
        )
        // 乱序 + 重复 + 中文逗号/顿号/分号混用都要能正确去重升序
        assertEquals(
            "多段乱序重复应去重并升序",
            listOf(1, 2, 3, 5, 6),
            HuelTimetable.parseWeeks("0", "5周、1-3周，6周;3周"),
        )
    }

    @Test
    fun `both empty falls back to twenty weeks`() {
        assertEquals(
            "双空兜底 1..20",
            (1..20).toList(),
            HuelTimetable.parseWeeks(null, null),
        )
        assertEquals(
            "两个空串兜底 1..20",
            (1..20).toList(),
            HuelTimetable.parseWeeks("", ""),
        )
        assertEquals(
            "位图 0 + 无文本兜底 1..20",
            (1..20).toList(),
            HuelTimetable.parseWeeks("0", ""),
        )
        assertEquals(
            "无法解析的文本兜底 1..20",
            (1..20).toList(),
            HuelTimetable.parseWeeks("abc", "周次待定"),
        )
    }

    @Test
    fun `parsed weeks are always inside the legal range`() {
        val weeks = HuelTimetable.parseWeeks("0", "0周,1-100周,65周")
        assertTrue("解析结果不能为空（兜底生效）", weeks.isNotEmpty())
        assertTrue("所有周次必须落在 1..64", weeks.all { it in 1..HuelTimetable.MAX_WEEKS })
        assertFalse("0 周不应出现", weeks.contains(0))
    }

    // ── 周日晚课 / 特殊节次解析 ─────────────────────────────────────────

    @Test
    fun `parseUnits 晚课区间与 jc 回退`() {
        assertEquals("jcs = \"11-12\" → 11..12", 11 to 12, HuelTimetable.parseUnits("", "11-12"))
        assertEquals("jc = \"11-12节\" → 11..12", 11 to 12, HuelTimetable.parseUnits("11-12节", ""))
        // jcs 是非空占位符时不能直接放弃，必须继续用 jc
        assertEquals(
            "jcs = \"-\" 回退 jc = \"11-13节\" → 11..13",
            11 to 13,
            HuelTimetable.parseUnits("11-13节", "-"),
        )
        assertEquals(
            "jcs = \"无\" 回退 jc",
            13 to 14,
            HuelTimetable.parseUnits("13-14", "无"),
        )
        assertEquals(
            "jcs = \"null\" 回退 jc",
            14 to 15,
            HuelTimetable.parseUnits("14-15", "null"),
        )
    }

    @Test
    fun `parseUnits 连续多节写法取首尾`() {
        assertEquals("11-12-13 → 11..13", 11 to 13, HuelTimetable.parseUnits("11-12-13", ""))
        assertEquals("11,12,13 → 11..13", 11 to 13, HuelTimetable.parseUnits("", "11,12,13"))
        assertEquals("14-15 → 14..15", 14 to 15, HuelTimetable.parseUnits("14-15", ""))
        assertEquals("单节 5 → 5..5", 5 to 5, HuelTimetable.parseUnits("5节", ""))
    }

    @Test
    fun `parseUnits 双空或全非法回退 1 to 1`() {
        assertEquals("双空回退", 1 to 1, HuelTimetable.parseUnits(null, null))
        assertEquals("空串回退", 1 to 1, HuelTimetable.parseUnits("", ""))
        assertEquals("全非法回退", 1 to 1, HuelTimetable.parseUnits("abc", "-"))
        assertEquals("非法不产生倒序区间", 1 to 1, HuelTimetable.parseUnits("无", "待定"))
    }

    @Test
    fun `parseUnits 晚课节次不被作息表上限门禁`() {
        // 作息表只到 13 节，但教务给了 14-15：必须原样保留，否则课程会堆到第 1 行
        val (start, end) = HuelTimetable.parseUnits("14-15节", "")
        assertEquals("起始节次保留", 14, start)
        assertEquals("结束节次保留", 15, end)
    }

    @Test
    fun `末位数字与英文星期都能解析到周日`() {
        assertEquals("\"星期7\" → 7", 7, HuelTimetable.parseWeekday("星期7"))
        assertEquals("\"周7\" → 7", 7, HuelTimetable.parseWeekday("周7"))
        assertEquals("\"星期0\" → 7", 7, HuelTimetable.parseWeekday("星期0"))
        assertEquals("\"Sun\" → 7", 7, HuelTimetable.parseWeekday("Sun"))
        assertEquals("\"sunday\" → 7", 7, HuelTimetable.parseWeekday("sunday"))
        assertEquals("\"SUNDAY\" → 7", 7, HuelTimetable.parseWeekday("SUNDAY"))
        assertEquals("\"星期3\" → 3", 3, HuelTimetable.parseWeekday("星期3"))
        assertEquals("\"Mon\" → 1", 1, HuelTimetable.parseWeekday("Mon"))
    }

    @Test
    fun `mappedXqj 优先于 xqjmc 但低于 xqj`() {
        assertEquals(
            "xqj 空时用 xqjmcMap 的映射",
            7,
            HuelTimetable.parseWeekday("", "星期一", "星期日"),
        )
        assertEquals(
            "xqj 有效时压过映射",
            3,
            HuelTimetable.parseWeekday("3", "星期一", "星期日"),
        )
        assertEquals(
            "映射无效时回退 xqjmc",
            2,
            HuelTimetable.parseWeekday("", "星期二", "abc"),
        )
    }

    @Test
    fun `resolveWeekdayOrNull 不兜底而是返回 null`() {
        assertEquals("周日可解析", 7, HuelTimetable.resolveWeekdayOrNull("0"))
        assertEquals("映射可解析", 7, HuelTimetable.resolveWeekdayOrNull("", null, "星期日"))
        assertEquals("纯实践说明无星期 → null", null, HuelTimetable.resolveWeekdayOrNull("", ""))
        assertEquals("非法值 → null", null, HuelTimetable.resolveWeekdayOrNull("abc", "xyz"))
        assertEquals("parseWeekday 仍然兜底周一", 1, HuelTimetable.parseWeekday("abc", "xyz"))
    }

    // ── 周日全链路（星期解析 → 课表格子 / 小组件 / 上课提醒）─────────────────

    @Test
    fun `sunday course parsed from xqjmc lands on iso weekday 7`() {
        // 教务只给了 xqjmc = "星期日"、xqj = "0" 的响应：两条路径都必须落到 7
        assertEquals("xqj = \"0\" → 7", 7, HuelTimetable.parseWeekday("0", "星期日"))
        assertEquals("xqj 空 + xqjmc → 7", 7, HuelTimetable.parseWeekday("", "星期日"))

        // 课表 7 列渲染循环是 `for (day in 1..7)`，weekday = 7 必须能被命中
        val weekday = HuelTimetable.parseWeekday("0", "星期日")
        val renderedDays = (1..7).filter { it == weekday }
        assertEquals("周日课程必须落在 1..7 的渲染范围内", listOf(7), renderedDays)
    }
}
