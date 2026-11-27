package com.huelpocket.app.ui.focus

import com.huelpocket.app.domain.FocusStats
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * 专注数据页的格式化小工具。
 *
 * 单独成一个文件是因为「明细行」和「当天明细抽屉」都要用 [clockOf]，
 * 放在任一屏幕文件里都会让另一个文件反向依赖一个屏幕。
 */
private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** 时间戳 → "HH:mm"，按 [FocusStats.zone] 的时区 */
internal fun clockOf(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs)
        .atZone(FocusStats.zone())
        .toLocalTime()
        .format(CLOCK_FORMAT)
