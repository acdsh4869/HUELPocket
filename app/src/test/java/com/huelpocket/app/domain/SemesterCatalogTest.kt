package com.huelpocket.app.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学期列表「解析 → 过滤 → 严格排序」的回归测试。
 *
 * 钉住的是真机上出过的问题：学期下拉里出现「第1 → 第3 → 第2」的错序（按字符串排序
 * `"2026-3"` / `"2026-12"` / `"2026-16"` 就是 12 < 16 < 3），并且一次铺出未来十几年的
 * 空学期、以及没有数据的第3学期（小学期）。
 */
class SemesterCatalogTest {

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 教务的学期编码：3 = 第1学期、12 = 第2学期、16 = 第3学期 */
    private fun termValue(termNo: Int): String = when (termNo) {
        1 -> "3"
        2 -> "12"
        else -> "16"
    }

    private fun semester(startYear: Int, termNo: Int, current: Boolean = false) = Semester(
        id = startYear * 10 + termNo,
        nameZh = "$startYear-${startYear + 1} 第${termNo}学期",
        schoolYear = "$startYear-${startYear + 1}",
        startDate = null,
        endDate = null,
        weekStartOnSunday = false,
        weekIndices = (1..20).toList(),
        isCurrent = current,
        code = "$startYear-${termValue(termNo)}",
    )

    /** 某学年起、往后 [aheadYears] / 往前 [backYears] 学年的 第1/2/3 学期（模拟教务一次下发一大堆） */
    private fun catalog(
        currentYear: Int,
        currentTerm: Int,
        backYears: Int = 8,
        aheadYears: Int = 6,
    ): List<Semester> {
        val out = mutableListOf<Semester>()
        for (offset in -aheadYears until backYears) {
            val year = currentYear - offset
            for (term in 1..3) {
                out += semester(year, term, current = year == currentYear && term == currentTerm)
            }
        }
        return out
    }

    /** 把某个学期从“教务全量列表”里抽出来单独作为有数据/被固定的那一个（避免同 id 重复） */
    private fun List<Semester>.without(code: String) = filterNot { it.code == code }

    private fun keys(list: List<Semester>) =
        list.map { SemesterCatalog.parseTermKey(it.code, it.schoolYear, it.nameZh) }

    // ── 1) 第3学期默认不出现 ────────────────────────────────────────────

    @Test
    fun `无数据的第3学期默认被过滤`() {
        val result = SemesterCatalog.filterAndSort(catalog(2026, 1))

        assertTrue(
            "无数据的第3学期不应出现：${result.map { it.nameZh }}",
            result.none { SemesterCatalog.parseTermKey(it.code, it.schoolYear, it.nameZh)?.termNo == 3 },
        )
        assertTrue(
            "2026-16（第3学期）不应出现",
            result.none { it.code == "2026-16" },
        )
        assertEquals("默认保留最近 4 个学年的两个常规学期", 8, result.size)
    }

    // ── 2) 第3学期有数据时保留，且在同一年内排在第2、第1之前 ──────────────

    @Test
    fun `有数据的第3学期保留且排在同年第2第1之前`() {
        val third = semester(2026, 3)
        val all = catalog(2026, 1).without(third.code) + third

        val result = SemesterCatalog.filterAndSort(
            semesters = all,
            semesterIdsWithData = setOf(third.id),
        )
        val sameYear = result.filter { it.schoolYear == "2026-2027" }

        assertEquals(
            "2026-2027 学年应包含 第3、第2、第1 三个学期",
            listOf(3, 2, 1),
            keys(sameYear).map { it?.termNo },
        )
    }

    // ── 3) 当前为 2026-2027 第1学期：窗口 + 严格排序 ─────────────────────

    @Test
    fun `当前第1学期时保留最近4个学年共8个学期且严格倒序`() {
        val result = SemesterCatalog.filterAndSort(catalog(2026, 1))

        assertEquals(
            "应为 2026-2027 第2 → 2023-2024 第1 共 8 个学期：${result.map { it.nameZh }}",
            8,
            result.size,
        )
        assertEquals(
            "学年倒序 → 学期倒序（修复 第1 → 第3 → 第2 错序）",
            listOf(
                TermKey(2026, 2), TermKey(2026, 1),
                TermKey(2025, 2), TermKey(2025, 1),
                TermKey(2024, 2), TermKey(2024, 1),
                TermKey(2023, 2), TermKey(2023, 1),
            ),
            keys(result),
        )
        assertTrue("2027-2028 及以后不应出现", result.none { it.schoolYear >= "2027-2028" })
        assertTrue("2022-2023 及更早不应出现", result.none { it.schoolYear <= "2022-2023" })
    }

    // ── 4) 当前为 2026-2027 第2学期：上限是次年 第1学期 ──────────────────

    @Test
    fun `当前第2学期时上限为2027-2028第1学期共9个学期`() {
        val result = SemesterCatalog.filterAndSort(catalog(2026, 2))

        assertEquals(
            "应为 9 个学期（含 2027-2028 第1学期）：${result.map { it.nameZh }}",
            9,
            result.size,
        )
        assertEquals(
            "上限 2027-2028 第1学期，下限 2023-2024 第1学期",
            listOf(
                TermKey(2027, 1),
                TermKey(2026, 2), TermKey(2026, 1),
                TermKey(2025, 2), TermKey(2025, 1),
                TermKey(2024, 2), TermKey(2024, 1),
                TermKey(2023, 2), TermKey(2023, 1),
            ),
            keys(result),
        )
        assertTrue(
            "2027-2028 第2学期不应出现（超过上限）",
            result.none { it.code == "2027-12" },
        )
    }

    // ── 5) 本地有数据 / alwaysKeepIds ──────────────────────────────────

    @Test
    fun `更早学期本地有课程数据时仍保留`() {
        val old = semester(2018, 1)
        val result = SemesterCatalog.filterAndSort(
            semesters = catalog(2026, 1) + old,
            semesterIdsWithData = setOf(old.id),
        )

        assertTrue(
            "本地有数据的老学期必须保留（离线也能看到自己的课表）",
            result.any { it.id == old.id },
        )
        assertEquals(
            "老学期排最后（学年最小）",
            old.id,
            result.last().id,
        )
    }

    @Test
    fun `alwaysKeepIds 指定的学期即使超出窗口也保留`() {
        val future = semester(2031, 1)
        val result = SemesterCatalog.filterAndSort(
            semesters = catalog(2026, 1) + future,
            alwaysKeepIds = setOf(future.id),
        )

        assertTrue("用户正在查看的学期不能被过滤掉", result.any { it.id == future.id })
        assertEquals("固定保留的学期按学年倒序排最前", future.id, result.first().id)
    }

    @Test
    fun `无数据的第3学期即使被固定也不该影响排序`() {
        val third = semester(2025, 3)
        val result = SemesterCatalog.filterAndSort(
            semesters = catalog(2026, 1).without(third.code) + third,
            alwaysKeepIds = setOf(third.id),
        )

        assertEquals(
            "固定保留的第3学期在同一年内排在第2、第1之前",
            listOf(TermKey(2026, 2), TermKey(2026, 1), TermKey(2025, 3), TermKey(2025, 2)),
            keys(result).take(4),
        )
    }

    // ── 6) 没有 isCurrent 时按 today 推断锚点 ───────────────────────────

    @Test
    fun `inferAnchor 按月份推断`() {
        assertEquals(TermKey(2026, 1), SemesterCatalog.inferAnchor(LocalDate.of(2026, 8, 1)))
        assertEquals(TermKey(2026, 1), SemesterCatalog.inferAnchor(LocalDate.of(2026, 12, 31)))
        assertEquals("1 月仍属上一学年第1学期", TermKey(2025, 1), SemesterCatalog.inferAnchor(LocalDate.of(2026, 1, 15)))
        assertEquals(TermKey(2025, 2), SemesterCatalog.inferAnchor(LocalDate.of(2026, 2, 1)))
        assertEquals(TermKey(2025, 2), SemesterCatalog.inferAnchor(LocalDate.of(2026, 7, 31)))
    }

    @Test
    fun `nextRegularTerm 第1学期进同年第2学期其余进次年`() {
        assertEquals(TermKey(2026, 2), SemesterCatalog.nextRegularTerm(TermKey(2026, 1)))
        assertEquals(TermKey(2027, 1), SemesterCatalog.nextRegularTerm(TermKey(2026, 2)))
        assertEquals(TermKey(2027, 1), SemesterCatalog.nextRegularTerm(TermKey(2026, 3)))
    }

    @Test
    fun `无 isCurrent 时按 today 推断锚点`() {
        // 2026-09 → 锚点 2026-2027 第1学期：窗口 2023-2024 第1 ~ 2026-2027 第2
        val autumn = catalog(2026, 1).map { it.copy(isCurrent = false) }
        val autumnResult = SemesterCatalog.filterAndSort(autumn, today = LocalDate.of(2026, 9, 15))
        assertEquals(
            "9 月推断为 2026-2027 第1学期：${autumnResult.map { it.nameZh }}",
            listOf(TermKey(2026, 2), TermKey(2026, 1), TermKey(2025, 2), TermKey(2025, 1)),
            keys(autumnResult).take(4),
        )
        assertEquals("窗口仍为 8 个学期", 8, autumnResult.size)

        // 2026-03 → 锚点 2025-2026 第2学期：上限 2026-2027 第1学期，下限 2022-2023 第1学期
        val spring = catalog(2026, 1).map { it.copy(isCurrent = false) }
        val springResult = SemesterCatalog.filterAndSort(spring, today = LocalDate.of(2026, 3, 15))
        assertEquals(
            "3 月推断为 2025-2026 第2学期，上限是 2026-2027 第1学期",
            TermKey(2026, 1),
            keys(springResult).first(),
        )
        assertEquals(
            "下限随锚点下移到 2022-2023 第1学期",
            TermKey(2022, 1),
            keys(springResult).last(),
        )
    }

    // ── 7) 无 code 的历史格式 ───────────────────────────────────────────

    @Test
    fun `兼容无 code 的历史格式`() {
        val chineseName = SemesterCatalog.parseTermKey("", "2026-2027", "2026-2027 第二学期")
        assertNotNull("「第二学期」应解析出学期号", chineseName)
        assertEquals(TermKey(2026, 2), chineseName)

        val dashed = SemesterCatalog.parseTermKey("", "2026-2027", "2026-2027-1")
        assertNotNull("「2026-2027-1」应解析出学期号", dashed)
        assertEquals(TermKey(2026, 1), dashed)

        // 连 code 都没有的 Semester 也能进过滤排序
        val legacy = Semester(
            id = 1,
            nameZh = "2026-2027 第二学期",
            schoolYear = "2026-2027",
            startDate = null,
            endDate = null,
            weekStartOnSunday = false,
            weekIndices = (1..20).toList(),
            isCurrent = true,
        )
        val current = semester(2026, 1, current = false)
        val result = SemesterCatalog.filterAndSort(
            semesters = listOf(current, legacy),
            today = LocalDate.of(2026, 9, 1),
        )
        assertEquals(
            "无 code 的历史学期按 第二学期 > 第1学期 排序",
            listOf(legacy.id, current.id),
            result.map { it.id },
        )
    }

    @Test
    fun `解析失败返回 null 且无键学期只在有数据时保留`() {
        assertNull(SemesterCatalog.parseTermKey("", "", "没有学年也没有学期号"))
        assertNull(SemesterCatalog.parseTermKey("abc", "unknown", "unknown"))

        val broken = Semester(
            id = 99,
            nameZh = "没有学年也没有学期号",
            schoolYear = "",
            startDate = null,
            endDate = null,
            weekStartOnSunday = false,
            weekIndices = emptyList(),
            isCurrent = false,
        )
        assertTrue(
            "无键且无数据 → 不出现",
            SemesterCatalog.filterAndSort(listOf(broken), today = LocalDate.of(2026, 9, 1)).isEmpty(),
        )
        assertEquals(
            "无键但有数据 → 保留",
            listOf(broken.id),
            SemesterCatalog.filterAndSort(
                listOf(broken),
                semesterIdsWithData = setOf(broken.id),
                today = LocalDate.of(2026, 9, 1),
            ).map { it.id },
        )
    }
}
