package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.ScheduleText
import com.huelpocket.app.data.prefs.ScheduleOverride
import com.huelpocket.app.data.prefs.ScheduleOverrideScope
import com.huelpocket.app.data.prefs.ScheduleOverrideStore
import com.huelpocket.app.domain.Session
import com.huelpocket.app.domain.WeekMode

/**
 * 单次 / 长期调课（含停课）编辑弹窗。
 *
 * 定位键永远是**教务原始槽位**（[Session.origWeekday] / [Session.origStartUnit]），
 * 所以哪怕这门课已经被长期改到别的星期，再点开它依然是在改同一条规则，
 * 而且「恢复教务原样」一键就能清掉整个槽位的单次 + 长期覆盖。
 *
 * @param singleWeek true = 打开时默认「仅调整本次」；false = 默认「长期调整」
 * @param defaultWeek 单次模式的目标周（一般是网格上正在浏览的那一周）
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CourseAdjustDialog(
    session: Session,
    semesterId: Int,
    defaultWeek: Int,
    availableWeeks: List<Int>,
    maxUnit: Int,
    singleWeek: Boolean,
    onDismiss: () -> Unit,
    onSave: (ScheduleOverride) -> Unit,
    /** 该槽位既有的长期覆盖（二次编辑长期规则时保留原有重映射周次，避免被意外重置） */
    existingLongOverride: ScheduleOverride? = null,
    /** 已有覆盖时提供「恢复教务原样」；null = 不展示 */
    onRestore: ((Session) -> Unit)? = null,
) {
    val weeks = availableWeeks.ifEmpty { (1..20).toList() }
    val firstWeek = weeks.firstOrNull() ?: 1
    val lastWeek = weeks.lastOrNull() ?: 20

    // 单次模式：直接复用这次点开的那一周；长期模式：沿用既有重映射周次（若未重映射则沿用教务原周次）
    var scope by remember(session.id, singleWeek) {
        mutableStateOf(
            if (singleWeek) ScheduleOverrideScope.SINGLE_WEEK else ScheduleOverrideScope.LONG_TERM,
        )
    }
    var targetWeek by remember(session.id, defaultWeek) {
        mutableIntStateOf(defaultWeek.coerceIn(firstWeek, lastWeek))
    }
    var canceled by remember(session.id) { mutableStateOf(false) }
    var weekday by remember(session.id) { mutableIntStateOf(session.weekday) }
    var startUnit by remember(session.id) { mutableIntStateOf(session.startUnit) }
    var endUnit by remember(session.id) { mutableIntStateOf(session.endUnit) }
    var room by remember(session.id) { mutableStateOf(session.roomText.orEmpty()) }
    var courseName by remember(session.id) { mutableStateOf(session.courseName) }

    // 长期模式的周次策略（若已有重映射周次则回填，防止只改教室时丢掉单双周/起止周设置）
    val existingNewWeeks = existingLongOverride?.newWeeks?.filter { it > 0 }?.distinct()?.sorted()
    var remapWeeks by remember(session.id, existingLongOverride?.id) {
        mutableStateOf(!existingNewWeeks.isNullOrEmpty())
    }
    var weekFrom by remember(session.id, existingLongOverride?.id) {
        mutableStateOf((existingNewWeeks?.firstOrNull() ?: firstWeek).toString())
    }
    var weekTo by remember(session.id, existingLongOverride?.id) {
        mutableStateOf((existingNewWeeks?.lastOrNull() ?: lastWeek).toString())
    }
    var weekMode by remember(session.id, existingLongOverride?.id) {
        mutableStateOf(
            if (existingNewWeeks.isNullOrEmpty()) {
                WeekMode.ALL
            } else {
                val range = weeks.filter { it in existingNewWeeks.first()..existingNewWeeks.last() }
                when (existingNewWeeks.toSet()) {
                    WeekMode.ODD.filter(range).toSet() -> WeekMode.ODD
                    WeekMode.EVEN.filter(range).toSet() -> WeekMode.EVEN
                    else -> WeekMode.ALL
                }
            },
        )
    }

    val from = weekFrom.toIntOrNull()
    val to = weekTo.toIntOrNull()
    val rangeOk = from != null && to != null && from <= to
    val remapped = if (rangeOk) {
        weekMode.filter(weeks.filter { it >= from!! && it <= to!! })
    } else {
        emptyList()
    }
    val unitOk = endUnit >= startUnit
    val weeksOk = canceled ||
        scope == ScheduleOverrideScope.SINGLE_WEEK ||
        !remapWeeks ||
        remapped.isNotEmpty()
    val canSave = unitOk && weeksOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (canceled) "停课 / 取消" else "调整课程")
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = session.courseName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "教务原时间：" +
                        ScheduleText.weekdayName(session.origWeekday) +
                        " 第 ${session.origStartUnit}-${session.origEndUnit} 节",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // ── 作用范围 ────────────────────────────────────────────
                FieldLabel("调整范围")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = scope == ScheduleOverrideScope.SINGLE_WEEK,
                        onClick = { scope = ScheduleOverrideScope.SINGLE_WEEK },
                        label = { Text("仅调整本次（第 $targetWeek 周）") },
                    )
                    FilterChip(
                        selected = scope == ScheduleOverrideScope.LONG_TERM,
                        onClick = { scope = ScheduleOverrideScope.LONG_TERM },
                        label = { Text("长期调整") },
                    )
                }
                if (scope == ScheduleOverrideScope.SINGLE_WEEK) {
                    Text(
                        text = "选哪一周：",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        weeks.forEach { week ->
                            FilterChip(
                                selected = targetWeek == week,
                                onClick = { targetWeek = week },
                                label = { Text("$week") },
                            )
                        }
                    }
                }

                // ── 停课开关 ────────────────────────────────────────────
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("停课 / 取消", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = if (scope == ScheduleOverrideScope.SINGLE_WEEK) {
                                "只停第 $targetWeek 周这一节，其他周照常"
                            } else {
                                "这门课在这个时段整体停掉"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = canceled, onCheckedChange = { canceled = it })
                }

                // 停课时隐藏时间/教室输入：直接确认就是停课
                if (!canceled) {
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

                    FieldLabel("开始节次")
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
                    FieldLabel("结束节次")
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
                        text = if (unitOk) {
                            "第 $startUnit - $endUnit 节"
                        } else {
                            "结束节次不能早于开始节次"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (unitOk) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )

                    OutlinedTextField(
                        value = room,
                        onValueChange = { room = it.take(20) },
                        label = { Text("教室（留空 = 沿用原教室）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = courseName,
                        onValueChange = { courseName = it.take(24) },
                        label = { Text("课程名（留空 = 沿用原名）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // ── 长期模式的周次重映射 ────────────────────────────
                    if (scope == ScheduleOverrideScope.LONG_TERM) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("重新选择周次", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "关闭 = 沿用教务原周次",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = remapWeeks, onCheckedChange = { remapWeeks = it })
                        }
                        if (remapWeeks) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                WeekMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = weekMode == mode,
                                        onClick = { weekMode = mode },
                                        label = { Text(mode.label) },
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WeekNumberField("从", weekFrom, Modifier.weight(1f)) { weekFrom = it }
                                WeekNumberField("到", weekTo, Modifier.weight(1f)) { weekTo = it }
                            }
                            Text(
                                text = if (!rangeOk) {
                                    "周次范围不对"
                                } else {
                                    "共 ${remapped.size} 周"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (rangeOk) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                }

                if (session.overrideId != null && onRestore != null) {
                    HorizontalDivider(Modifier.padding(vertical = 2.dp))
                    OutlinedButton(
                        onClick = { onRestore(session) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            Icons.Filled.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("恢复教务原样")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val scopeValue = scope
                    val id = ScheduleOverrideStore.idOf(
                        semesterId = semesterId,
                        courseCode = session.courseCode,
                        origWeekday = session.origWeekday,
                        origStartUnit = session.origStartUnit,
                        scope = scopeValue,
                        targetWeek = if (scopeValue == ScheduleOverrideScope.SINGLE_WEEK) {
                            targetWeek
                        } else {
                            null
                        },
                    )
                    onSave(
                        ScheduleOverride(
                            id = id,
                            semesterId = semesterId,
                            courseCode = session.courseCode,
                            origWeekday = session.origWeekday,
                            origStartUnit = session.origStartUnit,
                            origEndUnit = session.origEndUnit,
                            origCourseName = session.origCourseName.ifBlank { session.courseName },
                            scope = scopeValue,
                            targetWeek = if (scopeValue == ScheduleOverrideScope.SINGLE_WEEK) {
                                targetWeek
                            } else {
                                null
                            },
                            canceled = canceled,
                            newWeekday = if (canceled) null else weekday,
                            newStartUnit = if (canceled) null else startUnit,
                            newEndUnit = if (canceled) null else endUnit,
                            newRoomText = if (canceled) null else room.trim().ifEmpty { null },
                            newCourseName = if (canceled) null else courseName.trim().ifEmpty { null },
                            newWeeks = if (
                                !canceled &&
                                scopeValue == ScheduleOverrideScope.LONG_TERM &&
                                remapWeeks
                            ) {
                                remapped
                            } else {
                                null
                            },
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                },
                enabled = canSave,
            ) { Text(if (canceled) "确认停课" else "保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * 「调课记录」弹层：列出本学期全部手动调课 / 停课覆盖。
 *
 * 存在的意义：**停课之后那张卡片就从网格里消失了**，没有这个列表就再也点不回来
 * （也就没法恢复教务原样）。这里每条都能单独恢复，顶部还能一键全部恢复。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleOverridesSheet(
    overrides: List<ScheduleOverride>,
    onDismiss: () -> Unit,
    onRemove: (ScheduleOverride) -> Unit,
    onRestoreAll: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "调课记录（${overrides.size}）",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRestoreAll) {
                    Text("全部恢复", color = MaterialTheme.colorScheme.primary)
                }
            }
            Text(
                text = "教务同步不会覆盖",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (overrides.isEmpty()) {
                Text(
                    text = "还没有任何调课记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            overrides.forEach { ov ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = ov.newCourseName?.takeIf { it.isNotBlank() }
                                ?: ov.origCourseName.ifBlank { ov.courseCode },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = ov.scopeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = overrideSummary(ov),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { onRemove(ov) }) {
                        Icon(
                            Icons.Filled.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("恢复原样")
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** 一条覆盖的「原时间 → 新时间 / 停课」摘要（纯函数，便于阅读与复用） */
fun overrideSummary(ov: ScheduleOverride): String {
    val original = ScheduleText.weekdayName(ov.origWeekday) +
        " 第 ${ov.origStartUnit}-${ov.origEndUnit} 节"
    if (ov.canceled) {
        val whenText = when (ov.scope) {
            ScheduleOverrideScope.SINGLE_WEEK -> "第 ${ov.targetWeek ?: 0} 周"
            ScheduleOverrideScope.LONG_TERM -> "长期"
        }
        return "$original → ${whenText}停课"
    }
    val newWeekday = ov.newWeekday ?: ov.origWeekday
    val newStart = ov.newStartUnit ?: ov.origStartUnit
    val newEnd = ov.newEndUnit ?: ov.origEndUnit
    val target = ScheduleText.weekdayName(newWeekday) + " 第 $newStart-$newEnd 节"
    val room = ov.newRoomText?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    val weekText = when {
        ov.scope == ScheduleOverrideScope.SINGLE_WEEK -> "（第 ${ov.targetWeek ?: 0} 周）"
        ov.newWeeks != null -> "（共 ${ov.newWeeks.size} 周）"
        else -> "（长期）"
    }
    return "$original → $target$room$weekText"
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun WeekNumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw -> onChange(raw.filter(Char::isDigit).take(2)) },
        label = { Text("$label 第几周") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
