package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.ScheduleText
import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.PlanColor
import com.huelpocket.app.domain.PlanKind
import com.huelpocket.app.domain.PlanSpec
import com.huelpocket.app.domain.WeekMode
import com.huelpocket.app.ui.components.RangeWheelPickerSheet
import com.huelpocket.app.ui.components.WheelValueTile

/** 快捷名称：学生最常加的那几类 */
private val QUICK_NAMES = listOf("自习", "实验", "复习", "作业", "论文", "社团")

/** 自定义日程在网格/今天里的底色。深浅模式各调一档透明度，保证字看得清 */
fun planBlockColor(colorKey: String?, dark: Boolean): Color {
    val color = PlanColor.of(colorKey) ?: PlanColor.DEFAULT
    return Color(color.argb).copy(alpha = if (dark) 0.34f else 0.52f)
}

/** 新建 / 编辑自定义日程。
 *
 * 一个对话框干三件事：新建、编辑、删除。日程字段不多，
 * 再拆一层"详情页"反而多一次跳转。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanEditDialog(
    initial: Plan?,
    availableWeeks: List<Int>,
    maxUnit: Int,
    canStartFocus: Boolean,
    /** 网格里正在看的那一周 —— "仅当周"用的就是它 */
    currentWeek: Int,
    onDismiss: () -> Unit,
    onSave: (PlanSpec) -> Unit,
    onDelete: ((Plan) -> Unit)? = null,
    onStartFocus: ((Plan) -> Unit)? = null,
    semesterId: Int,
    /** 新建时的默认类型：从「+ 加课」进入时是课程，从空白格进入时也默认课程 */
    defaultKind: PlanKind = PlanKind.COURSE,
    defaultWeekday: Int = 1,
    defaultStartUnit: Int = 1,
    defaultEndUnit: Int = 2,
    /** true = 默认「临时单次（仅当前周）」，一键可切到「长期多周（全部/单周/双周 + 起止周）」 */
    defaultOnlyCurrentWeek: Boolean = true,
) {
    val weeks = availableWeeks.ifEmpty { (1..18).toList() }
    val firstWeek = weeks.firstOrNull() ?: 1
    val lastWeek = weeks.lastOrNull() ?: 18

    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var kind by remember(initial, defaultKind) { mutableStateOf(initial?.kind ?: defaultKind) }
    var teacher by remember(initial) { mutableStateOf(initial?.teacherName.orEmpty()) }
    var weekday by remember(initial, defaultWeekday) { mutableIntStateOf(initial?.weekday ?: defaultWeekday) }
    var startUnit by remember(initial, defaultStartUnit) { mutableIntStateOf(initial?.startUnit ?: defaultStartUnit) }
    var endUnit by remember(initial, defaultStartUnit, defaultEndUnit) {
        mutableIntStateOf(initial?.endUnit ?: defaultEndUnit.coerceAtLeast(defaultStartUnit))
    }
    // 新建时默认「临时单次（仅当前周）」：调一次课 / 补一节临时课是最高频的操作，
    // 其余场景点一下「长期多周」就恢复成整学期。
    val defaultSingleWeek = initial == null && defaultOnlyCurrentWeek
    var weekFrom by remember(initial, currentWeek, defaultOnlyCurrentWeek) {
        mutableIntStateOf(
            (initial?.weeks?.minOrNull() ?: if (defaultSingleWeek) currentWeek else firstWeek)
                .coerceIn(firstWeek, lastWeek),
        )
    }
    var weekTo by remember(initial, currentWeek, defaultOnlyCurrentWeek) {
        mutableIntStateOf(
            (initial?.weeks?.maxOrNull() ?: if (defaultSingleWeek) currentWeek else lastWeek)
                .coerceIn(firstWeek, lastWeek),
        )
    }
    var showWeekPicker by remember { mutableStateOf(false) }
    var weekMode by remember(initial) { mutableStateOf(inferWeekMode(initial, weeks)) }
    var room by remember(initial) { mutableStateOf(initial?.roomText.orEmpty()) }
    var color by remember(initial) { mutableStateOf(PlanColor.of(initial?.colorKey) ?: PlanColor.DEFAULT) }

    val rangeOk = weekFrom <= weekTo
    val selectedWeeks = if (rangeOk) {
        weekMode.filter(weeks.filter { it >= weekFrom && it <= weekTo })
    } else {
        emptyList()
    }
    val unitOk = endUnit >= startUnit
    val canSave = name.isNotBlank() && rangeOk && unitOk && selectedWeeks.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val what = if (initial == null) "添加" else "编辑"
            Text(if (kind == PlanKind.COURSE) "${what}课程" else "${what}日程")
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 类型：课程 = 手动补录一门课（学校接口漏给的兜底）；日程 = 自习/社团这类安排。
                // 类型记在 code 前缀上，对存储零影响。
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlanKind.entries.forEach { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { kind = k },
                            label = { Text(k.label) },
                        )
                    }
                }
                if (kind == PlanKind.COURSE) {
                    Text(
                        text = "教务刷新不会覆盖",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    label = { Text(if (kind == PlanKind.COURSE) "课程名" else "名称") },
                    placeholder = {
                        Text(if (kind == PlanKind.COURSE) "如：人体寄生虫学" else "自习 / 实验 / 家教…")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // 常用名字点一下就填好，省得每次敲字（尤其是期末周天天加日程的时候）
                if (kind == PlanKind.EVENT) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QUICK_NAMES.forEach { quick ->
                            FilterChip(
                                selected = name == quick,
                                onClick = { name = quick },
                                label = { Text(quick) },
                            )
                        }
                    }
                }
                if (kind == PlanKind.COURSE) {
                    OutlinedTextField(
                        value = teacher,
                        onValueChange = { teacher = it.take(16) },
                        label = { Text("教师（可留空）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                FieldLabel("星期")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ScheduleText.WEEKDAY_NAMES.forEachIndexed { index, label ->
                        FilterChip(
                            selected = weekday == index + 1,
                            onClick = { weekday = index + 1 },
                            label = { Text(label) },
                        )
                    }
                }

                FieldLabel("节次")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..maxUnit).forEach { unit ->
                        FilterChip(
                            selected = startUnit == unit,
                            onClick = {
                                startUnit = unit
                                if (endUnit < unit) endUnit = unit
                            },
                            label = { Text("$unit") },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..maxUnit).forEach { unit ->
                        FilterChip(
                            selected = endUnit == unit,
                            onClick = { endUnit = unit },
                            enabled = unit >= startUnit,
                            label = { Text("$unit") },
                        )
                    }
                }
                Text(
                    text = if (unitOk) "第 $startUnit - $endUnit 节" else "结束节次不能早于开始节次",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unitOk) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )

                FieldLabel("周次")
                // 两种粒度一眼分清：「临时单次」只动这一周，「长期多周」才是整学期/单双周。
                val singleWeekSelected =
                    weekMode == WeekMode.ALL && weekFrom == currentWeek && weekTo == currentWeek
                val multiWeekSelected =
                    weekMode == WeekMode.ALL && weekFrom == firstWeek && weekTo == lastWeek
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = singleWeekSelected,
                        onClick = {
                            weekMode = WeekMode.ALL
                            weekFrom = currentWeek.coerceIn(firstWeek, lastWeek)
                            weekTo = currentWeek.coerceIn(firstWeek, lastWeek)
                        },
                        label = { Text("临时单次（仅第 $currentWeek 周）") },
                    )
                    FilterChip(
                        selected = multiWeekSelected,
                        onClick = {
                            weekMode = WeekMode.ALL
                            weekFrom = firstWeek
                            weekTo = lastWeek
                        },
                        label = { Text("长期多周") },
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WeekMode.entries.forEach { mode ->
                        FilterChip(
                            selected = weekMode == mode,
                            onClick = { weekMode = mode },
                            label = { Text(mode.label) },
                        )
                    }
                }
                WheelValueTile(
                    label = "周次范围",
                    valueText = if (weekFrom == weekTo) "第 $weekFrom 周" else "第 $weekFrom – $weekTo 周",
                    supportingText = "滚动选择",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showWeekPicker = true },
                )
                Text(
                    text = if (!rangeOk) {
                        "周次范围不对"
                    } else {
                        "共 ${selectedWeeks.size} 周" + selectedWeeks.take(6).joinToString(
                            prefix = "（",
                            postfix = if (selectedWeeks.size > 6) "…）" else "）",
                        ) { "$it" }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rangeOk) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )

                OutlinedTextField(
                    value = room,
                    onValueChange = { room = it.take(20) },
                    label = { Text("地点（可留空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                FieldLabel("颜色")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlanColor.entries.forEach { item ->
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(item.argb))
                                .then(
                                    if (item == color) {
                                        Modifier.border(
                                            2.dp,
                                            MaterialTheme.colorScheme.onSurface,
                                            CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { color = item },
                        )
                    }
                }

                if (initial != null && canStartFocus && onStartFocus != null) {
                    TextButton(onClick = { onStartFocus(initial) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("开始专注（标签用「${initial.name}」）")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        PlanSpec(
                            code = initial?.code,
                            semesterId = semesterId,
                            name = name.trim(),
                            weekday = weekday,
                            startUnit = startUnit,
                            endUnit = endUnit,
                            weeks = selectedWeeks,
                            roomText = room.trim().ifEmpty { null },
                            colorKey = color.name,
                            teacherName = if (kind == PlanKind.COURSE) teacher.trim().ifEmpty { null } else null,
                            kind = kind,
                        ),
                    )
                },
                enabled = canSave,
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (initial != null && onDelete != null) {
                    TextButton(onClick = { onDelete(initial) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )

    if (showWeekPicker) {
        RangeWheelPickerSheet(
            title = "周次范围",
            leftLabel = "起始周",
            rightLabel = "结束周",
            initialMin = weekFrom,
            initialMax = weekTo,
            minBound = firstWeek,
            maxBound = lastWeek,
            unit = "周",
            subtitle = { lo, hi -> if (lo == hi) "仅第 $lo 周" else "第 $lo 周至第 $hi 周" },
            onDismiss = { showWeekPicker = false },
            onConfirm = { lo, hi ->
                weekFrom = lo
                weekTo = hi
                showWeekPicker = false
            },
        )
    }
}

/** 与教务课程撞课的提醒。只拦一次，确认后照存 */
@Composable
fun PlanConflictDialog(
    conflicts: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("和上课时间重叠") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("这个日程和下面这些课撞了：", style = MaterialTheme.typography.bodyMedium)
                conflicts.forEach { line ->
                    Text(
                        text = "· $line",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("仍然保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("改一下") } },
    )
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** 老日程回填周次模式：能整除才认为是单/双周，否则按每周 */
internal fun inferWeekMode(plan: Plan?, availableWeeks: List<Int>): WeekMode {
    if (plan == null) return WeekMode.ALL
    val selected = plan.weeks.toSet()
    // 单周（或空）不可能构成单/双周序列：直接判为每周，避免一周的课被改成「每周」以外的怪状态
    if (selected.size <= 1) return WeekMode.ALL
    val all = availableWeeks.ifEmpty { (1..18).toList() }
    // 只在「所选周次的闭区间」内比较单/双周序列：
    // 例如只选了 3~9 周的单周，用全学期 1~18 周去比对永远不相等
    val lo = selected.minOrNull() ?: return WeekMode.ALL
    val hi = selected.maxOrNull() ?: return WeekMode.ALL
    val range = all.filter { it in lo..hi }
    return when (selected) {
        WeekMode.ODD.filter(range).toSet() -> WeekMode.ODD
        WeekMode.EVEN.filter(range).toSet() -> WeekMode.EVEN
        else -> WeekMode.ALL
    }
}
