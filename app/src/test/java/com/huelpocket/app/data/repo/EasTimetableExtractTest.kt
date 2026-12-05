package com.huelpocket.app.data.repo

import com.huelpocket.app.data.eas.ZhengFangEasClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 教务课表响应 → 待落库实体的解析测试（[ScheduleRepository.extractEasSessions]）。
 *
 * 背景：真机反馈「周日有课，重新同步后课表依然没有」。这条链路上有三处静默丢课点：
 *  1. `sjkList`（实践/实验/周末集中排课）根本没解析 —— 周日实验课只出现在这里；
 *  2. `kch` 为空时多门课主键撞车、互相覆盖；
 *  3. `jcs` 是占位符（`"-"`）时把 `jc` 一起放弃，节次退回 (1,1)。
 * 这里把「原始条数 / 周日条数 / 跳过原因」全部钉死，避免以后又静默吞数据。
 *
 * ⚠️ JUnit4 的 `assertEquals/assertTrue/assertFalse` 的 message 是**第一个**参数。
 */
class EasTimetableExtractTest {

    private val semesterId = 194
    private val now = 1_700_000_000_000L

    private fun kb(
        kcmc: String = "高等数学",
        kch: String = "154014",
        jxbId: String = "jxb-1",
        xqj: String = "",
        xqjmc: String = "",
        jc: String = "",
        jcs: String = "",
        oldzc: String = "",
        zcd: String = "",
        cdmc: String = "",
    ) = ZhengFangEasClient.CourseItem(
        kcmc = kcmc,
        kch = kch,
        jxb_id = jxbId,
        jc = jc,
        jcs = jcs,
        xqj = xqj,
        xqjmc = xqjmc,
        cdmc = cdmc,
        oldzc = oldzc,
        zcd = zcd,
    )

    private fun sjk(
        kcmc: String = "电子工艺实习",
        kch: String = "",
        jxbId: String = "",
        xqj: String = "",
        xqjmc: String = "",
        jc: String = "",
        jcs: String = "",
        oldzc: String = "",
        zcd: String = "",
        qsjsz: String = "",
        cdmc: String = "",
    ) = ZhengFangEasClient.PracticeCourseItem(
        kcmc = kcmc,
        kch = kch,
        jxb_id = jxbId,
        jc = jc,
        jcs = jcs,
        xqj = xqj,
        xqjmc = xqjmc,
        cdmc = cdmc,
        oldzc = oldzc,
        zcd = zcd,
        qsjsz = qsjsz,
    )

    // ── kbList ──────────────────────────────────────────────────────────

    @Test
    fun `kbList 周日晚课不丢且不截断节次`() {
        // 位图 0b11 = 第 1、2 周；周日（xqj = "0"）第 11-12 节
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                kbList = listOf(
                    kb(kcmc = "形势与政策", kch = "154099", xqj = "0", jcs = "11-12", oldzc = "3"),
                ),
            ),
            now,
        )

        assertEquals("2 周 × 1 条 = 2 条课次", 2, result.sessions.size)
        assertEquals("kbList 原始条数", 1, result.kbTotal)
        assertEquals("kbList 周日条数", 1, result.kbSundayItems)
        assertEquals("展开后周日课次数", 2, result.sundaySessions)
        assertTrue("所有课次都必须落在周日", result.sessions.all { it.weekday == 7 })
        assertTrue("晚课节次不能被截断", result.sessions.all { it.startUnit == 11 && it.endUnit == 12 })
        assertEquals("周次来自位图", listOf(1, 2), result.sessions.map { it.weekIndex }.distinct().sorted())
        assertEquals("课程表也要有这门课", 1, result.courses.size)
        assertTrue("没有跳过任何条目", result.skippedReasons.isEmpty())
    }

    @Test
    fun `kbList 只给 xqjmc 或 xqjmcMap 时也能落到周日`() {
        val onlyName = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                kbList = listOf(kb(xqj = "", xqjmc = "星期日", jcs = "1-2", oldzc = "1")),
            ),
            now,
        )
        assertEquals("xqjmc = 星期日 → weekday 7", 7, onlyName.sessions.single().weekday)

        val fromMap = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                xqjmcMap = mapOf("0" to "星期日"),
                kbList = listOf(kb(xqj = "0", jc = "3-4节", oldzc = "1")),
            ),
            now,
        )
        assertEquals("xqj = 0 + xqjmcMap → weekday 7", 7, fromMap.sessions.single().weekday)
        assertEquals("节次来自 jc", 3, fromMap.sessions.single().startUnit)
        assertEquals("节次来自 jc", 4, fromMap.sessions.single().endUnit)
    }

    @Test
    fun `空 kch 的多门课不会撞主键互相覆盖`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                kbList = listOf(
                    kb(kcmc = "课程A", kch = "", jxbId = "", xqj = "1", jcs = "1-2", oldzc = "1"),
                    kb(kcmc = "课程B", kch = "", jxbId = "", xqj = "7", jcs = "11-12", oldzc = "1"),
                ),
            ),
            now,
        )
        assertEquals("两门课都要入库", 2, result.sessions.size)
        assertEquals("两条课次主键必须不同", 2, result.sessions.map { it.id }.distinct().size)
        assertEquals("课程主键也要不同", 2, result.courses.map { it.key }.distinct().size)
        assertEquals("课程代码回退到课名", setOf("课程A", "课程B"), result.courses.map { it.code }.toSet())
        assertEquals("其中一门在周日", 1, result.sundaySessions)
    }

    @Test
    fun `空课名的 kbList 条目计入跳过原因`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                kbList = listOf(
                    kb(kcmc = "  ", xqj = "7", jcs = "1-2", oldzc = "1"),
                    kb(kcmc = "正常课", xqj = "1", jcs = "1-2", oldzc = "1"),
                ),
            ),
            now,
        )
        assertEquals("空课名跳过 1 条", 1, result.skippedReasons["kb_blank_name"])
        assertEquals("只入库 1 条", 1, result.sessions.size)
    }

    // ── sjkList ─────────────────────────────────────────────────────────

    @Test
    fun `sjkList 周日实验课要入库并标记 experiment`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                sjkList = listOf(
                    sjk(
                        kcmc = "大学物理实验",
                        kch = "154100",
                        xqjmc = "星期日",
                        jc = "11-12节",
                        oldzc = "1",
                        cdmc = "实验楼302",
                    ),
                ),
            ),
            now,
        )

        assertEquals("sjkList 原始条数", 1, result.sjkTotal)
        assertEquals("sjkList 周日条数", 1, result.sjkSundayItems)
        assertEquals("周日课次数", 1, result.sundaySessions)
        val session = result.sessions.single()
        assertEquals("周日入库", 7, session.weekday)
        assertTrue("必须标记为实验课", session.experiment)
        assertEquals("教室要带上", "实验楼302", session.roomText)
        assertEquals("节次来自 jc", 11, session.startUnit)
        assertEquals("节次来自 jc", 12, session.endUnit)
        assertEquals("courses 表也要有这门课（否则课程总览缺失）", 1, result.courses.size)
        assertEquals("大学物理实验", result.courses.single().nameZh)
        assertTrue("没有跳过任何条目", result.skippedReasons.isEmpty())
    }

    @Test
    fun `sjkList 无星期的纯实践说明记入 sjk_no_weekday`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                sjkList = listOf(
                    sjk(kcmc = "社会实践", kch = "154200", xqj = "", xqjmc = "", jc = "1-2"),
                    sjk(kcmc = "军训", kch = "154201"),
                ),
            ),
            now,
        )
        assertEquals("无星期条目全部跳过", 2, result.skippedReasons["sjk_no_weekday"])
        assertTrue("不能凭空造出周一课", result.sessions.isEmpty())
        assertTrue("没有星期的课也不该进 courses 表", result.courses.isEmpty())
        assertEquals("周日课次数为 0", 0, result.sundaySessions)
    }

    @Test
    fun `sjkList 空课名单独计数`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                sjkList = listOf(sjk(kcmc = "", xqj = "7", jcs = "1-2", oldzc = "1")),
            ),
            now,
        )
        assertEquals("空课名跳过 1 条", 1, result.skippedReasons["sjk_blank_name"])
        assertNull("不该出现 sjk_no_weekday", result.skippedReasons["sjk_no_weekday"])
        assertTrue(result.sessions.isEmpty())
    }

    // ── 统计口径 ────────────────────────────────────────────────────────

    @Test
    fun `kbList 与 sjkList 的周日统计合并准确`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                xqjmcMap = mapOf("0" to "星期日"),
                kbList = listOf(
                    kb(kcmc = "周一课", kch = "A", xqj = "1", jcs = "1-2", oldzc = "1"),
                    kb(kcmc = "周日课", kch = "B", xqj = "0", jcs = "11-12", oldzc = "1"),
                ),
                sjkList = listOf(
                    sjk(kcmc = "周日实验", kch = "C", xqj = "7", jcs = "13-14", oldzc = "1"),
                    sjk(kcmc = "无星期实践", kch = "D"),
                ),
            ),
            now,
        )

        assertEquals("kbTotal", 2, result.kbTotal)
        assertEquals("sjkTotal", 2, result.sjkTotal)
        assertEquals("kb 周日条数", 1, result.kbSundayItems)
        assertEquals("sjk 周日条数", 1, result.sjkSundayItems)
        assertEquals("展开后总条数", 3, result.sessions.size)
        assertEquals("展开后周日条数", 2, result.sundaySessions)
        assertEquals("跳过原因只记无星期那条", mapOf("sjk_no_weekday" to 1), result.skippedReasons)
        assertEquals("三门课都要进 courses 表", 3, result.courses.size)
    }

    @Test
    fun `实验课与普通课同代码时不重复建课`() {
        val result = ScheduleRepository.extractEasSessions(
            semesterId,
            ZhengFangEasClient.TimetableResponse(
                kbList = listOf(kb(kcmc = "物理实验", kch = "154100", xqj = "3", jcs = "1-2", oldzc = "1")),
                sjkList = listOf(sjk(kcmc = "物理实验", kch = "154100", xqj = "7", jcs = "11-12", oldzc = "1")),
            ),
            now,
        )
        assertEquals("同代码只建一门课", 1, result.courses.size)
        assertEquals("但两条课次都在", 2, result.sessions.size)
        assertEquals("其中一条是实验", 1, result.sessions.count { it.experiment })
    }
}
