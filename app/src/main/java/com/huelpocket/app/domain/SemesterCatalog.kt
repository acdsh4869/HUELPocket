package com.huelpocket.app.domain

import java.time.LocalDate

/**
 * 学期键：学年起始年 + 学期号（1 = 第1学期，2 = 第2学期，3 = 第3学期）。
 *
 * 教务的学期编码是一堆互不对应的字符串（学年 `"2026"`、学期 `"3"` / `"12"` / `"16"`，
 * 展示名 `"2026-2027"` + `"1"`），只有归一成 (学年, 学期号) 才能正确排序和过滤。
 */
data class TermKey(val startYear: Int, val termNo: Int) : Comparable<TermKey> {
    /** 按 [startYear] 再 [termNo] 升序比较 */
    override fun compareTo(other: TermKey): Int {
        val byYear = startYear.compareTo(other.startYear)
        return if (byYear != 0) byYear else termNo.compareTo(other.termNo)
    }
}

/**
 * 学期列表的解析 / 过滤 / 排序（纯 Kotlin，无 Android 依赖，单测见 `SemesterCatalogTest`）。
 *
 * 要解决的问题：
 * - 教务一次下发十几年的学年 × 三个学期，界面上「第1 → 第3 → 第2」乱序，还铺满未来的空学期；
 * - 排序必须按**学年倒序 → 学期倒序**，而不是按字符串（`"2026-3"` / `"2026-12"` / `"2026-16"`
 *   按字符串排会变成 12 < 16 < 3，也就是第2 → 第3 → 第1）。
 */
object SemesterCatalog {

    /** 默认保留最近几个学年（含锚点学年） */
    const val DEFAULT_RECENT_ACADEMIC_YEARS = 4

    private val CODE_START_YEAR = Regex("^(\\d{4})-")
    private val ANY_YEAR = Regex("(\\d{4})")
    private val TERM_NUMBER_ZH = Regex("第(\\d+)学期")
    private val NAME_CODE_FORMAT = Regex("^(\\d{4})-(\\d{4})-(\\d+)$")
    private val CODE_TERM_SUFFIX = Regex("^\\d{4}-(\\d+)$")

    /**
     * 解析学期键；任一环节解析失败返回 null。
     *
     * @param code 教务学期编码（如 `"2026-3"` / `"2026-16"`）；历史数据可能为空串
     * @param schoolYear 学年展示串（如 `"2026-2027"`）
     * @param nameZh 学期展示名（如 `"2026-2027 第1学期"` / `"2026-2027-1"`）
     */
    fun parseTermKey(code: String, schoolYear: String, nameZh: String): TermKey? {
        val startYear = CODE_START_YEAR.find(code.trim())?.groupValues?.get(1)?.toIntOrNull()
            ?: ANY_YEAR.find(schoolYear)?.value?.toIntOrNull()
            ?: ANY_YEAR.find(nameZh)?.value?.toIntOrNull()
            ?: return null
        val termNo = termNoFromName(nameZh) ?: termNoFromCode(code) ?: return null
        if (termNo <= 0) return null
        return TermKey(startYear, termNo)
    }

    /** 展示名里能看出学期号时优先用它（教务的中文名最可靠） */
    private fun termNoFromName(nameZh: String): Int? {
        val name = nameZh.trim()
        if (name.isEmpty()) return null
        if (name.contains("第1学期") || name.contains("第一学期")) return 1
        if (name.contains("第2学期") || name.contains("第二学期")) return 2
        if (name.contains("第3学期") || name.contains("第三学期")) return 3
        TERM_NUMBER_ZH.find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        NAME_CODE_FORMAT.find(name)?.groupValues?.get(3)?.toIntOrNull()?.let { return it }
        return null
    }

    /** 编码后缀兜底：`3` = 第1学期、`12` = 第2学期、`16` = 第3学期 */
    private fun termNoFromCode(code: String): Int? {
        val suffix = CODE_TERM_SUFFIX.find(code.trim())?.groupValues?.get(1) ?: return null
        return when (suffix) {
            "3" -> 1
            "12" -> 2
            "16" -> 3
            "1" -> 1
            "2" -> 2
            else -> null
        }
    }

    /**
     * 由日期推断「当前学期」锚点（服务端没给当前学期、或没有 `isCurrent` 行时用）。
     *
     * 8 月及以后 = 新学年第1学期；1 月还属于上一学年的第1学期（寒假）；
     * 2~7 月 = 上一学年第2学期。
     */
    fun inferAnchor(today: LocalDate): TermKey = when {
        today.monthValue >= 8 -> TermKey(today.year, 1)
        today.monthValue == 1 -> TermKey(today.year - 1, 1)
        else -> TermKey(today.year - 1, 2)
    }

    /** 锚点的下一个常规学期（第1学期 → 同年 第2学期；第2/3学期 → 次年 第1学期） */
    fun nextRegularTerm(anchor: TermKey): TermKey =
        if (anchor.termNo <= 1) TermKey(anchor.startYear, 2) else TermKey(anchor.startYear + 1, 1)

    /**
     * 某个学期要不要出现在列表里。
     *
     * 规则（顺序即优先级）：
     * - 当前学期 / 手动固定（`alwaysKeepIds`）永远保留；
     * - 解析不出学期键：只保留本地有数据的；
     * - 第3学期（小学期）等非常规学期：只在本地有数据时保留；
     * - 本地有数据（旧课表 / 离线缓存）保留；
     * - 其余按窗口：`anchor.startYear - (recentAcademicYears - 1)` 到 `nextRegularTerm(anchor)`。
     */
    fun shouldInclude(
        key: TermKey?,
        isCurrent: Boolean,
        hasLocalData: Boolean,
        isPinned: Boolean = false,
        anchor: TermKey,
        recentAcademicYears: Int = DEFAULT_RECENT_ACADEMIC_YEARS,
    ): Boolean {
        if (isCurrent || isPinned) return true
        if (key == null) return hasLocalData
        if (key.termNo !in 1..2) return hasLocalData
        if (hasLocalData) return true
        val minStartYear = anchor.startYear - (recentAcademicYears - 1)
        val maxKey = nextRegularTerm(anchor)
        return key.startYear >= minStartYear && key <= maxKey
    }

    /**
     * 过滤 + 严格排序：**学年倒序 → 学期倒序（第3 → 第2 → 第1）**，无键的排最后。
     *
     * @param semesterIdsWithData 本地已有课表数据的学期 ID（旧数据 / 离线缓存要保留）
     * @param alwaysKeepIds 无论如何都要保留的学期 ID（如用户当前选中、正在查看的学期）
     */
    fun filterAndSort(
        semesters: List<Semester>,
        semesterIdsWithData: Set<Int> = emptySet(),
        alwaysKeepIds: Set<Int> = emptySet(),
        today: LocalDate = LocalDate.now(),
        recentAcademicYears: Int = DEFAULT_RECENT_ACADEMIC_YEARS,
    ): List<Semester> {
        if (semesters.isEmpty()) return emptyList()
        val anchor = semesters.firstOrNull { it.isCurrent }
            ?.let { parseTermKey(it.code, it.schoolYear, it.nameZh) }
            ?: inferAnchor(today)
        return semesters
            .map { it to parseTermKey(it.code, it.schoolYear, it.nameZh) }
            .filter { (semester, key) ->
                shouldInclude(
                    key = key,
                    isCurrent = semester.isCurrent,
                    hasLocalData = semester.id in semesterIdsWithData,
                    isPinned = semester.id in alwaysKeepIds,
                    anchor = anchor,
                    recentAcademicYears = recentAcademicYears,
                )
            }
            .sortedWith(ORDER)
            .map { it.first }
    }

    /** 学年倒序 → 学期倒序；无键最后；同键值用 schoolYear / nameZh 倒序、id 升序保证确定性 */
    private val ORDER = Comparator<Pair<Semester, TermKey?>> { a, b ->
        val ka = a.second
        val kb = b.second
        when {
            ka != null && kb != null -> {
                val byYear = kb.startYear.compareTo(ka.startYear)
                if (byYear != 0) {
                    byYear
                } else {
                    val byTerm = kb.termNo.compareTo(ka.termNo)
                    if (byTerm != 0) byTerm else fallbackOrder(a.first, b.first)
                }
            }
            ka != null -> -1
            kb != null -> 1
            else -> fallbackOrder(a.first, b.first)
        }
    }

    private fun fallbackOrder(a: Semester, b: Semester): Int {
        val bySchoolYear = b.schoolYear.compareTo(a.schoolYear)
        if (bySchoolYear != 0) return bySchoolYear
        val byName = b.nameZh.compareTo(a.nameZh)
        if (byName != 0) return byName
        return a.id.compareTo(b.id)
    }
}
