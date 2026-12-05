package com.huelpocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusStats
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 「这次学什么」科目选择抽屉。
 *
 * 只给随机提示音用 —— 番茄钟页的 TagSection 已经是内联科目选择器，
 * 再套一层弹窗只是重复交互。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SubjectPickerSheet(
    /** 上次用的科目，打开时预选中；null/空 = 没选 */
    initialTagId: Long?,
    initialTagName: String,
    onDismiss: () -> Unit,
    onConfirm: (tagId: Long?, tagName: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    // 数据自己取：FocusViewModel 是番茄钟的 VM，塞进去会互相干扰
    // stateIn 必须也在 remember 里：只记住 flow 会让每次重组都新建一个 StateFlow，
    // 旧的收集器泄漏着不停跑（lint: FlowOperatorInvokedInComposition）
    val tags by remember(scope) {
        AppGraph.focusRepository.observeTags()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }.collectAsStateWithLifecycle()

    // 预选中：优先按 id 命中，退一步按名字命中（id 可能来自别的设备的旧记录）
    var selectedId by remember(initialTagId, initialTagName) { mutableLongStateOf(initialTagId ?: 0L) }
    var selectedName by remember(initialTagId, initialTagName) { mutableStateOf(initialTagName) }

    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("这次学什么", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "不选则记为「${FocusStats.DEFAULT_SUBJECT}」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                tags.filter { !it.archived }.forEach { tag ->
                    FilterChip(
                        selected = selectedId == tag.id,
                        onClick = {
                            if (selectedId == tag.id) {
                                selectedId = 0L
                                selectedName = ""
                            } else {
                                selectedId = tag.id
                                selectedName = tag.name
                            }
                        },
                        label = { Text(tag.name) },
                        leadingIcon = { TagDot(tag) },
                    )
                }
                FilterChip(
                    selected = creating,
                    onClick = { creating = !creating },
                    label = { Text("＋ 新建科目") },
                )
            }

            if (creating) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("科目名") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = newName.trim().isNotEmpty(),
                        onClick = {
                            val clean = newName.trim()
                            scope.launch {
                                val tag = runCatching {
                                    AppGraph.focusRepository.ensureTag(clean)
                                }.getOrNull()
                                if (tag != null) {
                                    selectedId = tag.id
                                    selectedName = tag.name
                                    creating = false
                                    newName = ""
                                }
                            }
                        },
                    ) { Text("确定") }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = {
                        selectedId = 0L
                        selectedName = ""
                        onConfirm(null, "")
                    },
                ) { Text("不选，记到「${FocusStats.DEFAULT_SUBJECT}」") }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        onConfirm(
                            selectedId.takeIf { it > 0L },
                            selectedName.trim(),
                        )
                    },
                ) { Text("开始") }
            }
        }
    }
}

/** 科目色点：colorArgb = 0 时用主题色，和热力图/堆叠条的口径一致 */
@Composable
private fun TagDot(tag: FocusTagEntity) {
    val color = if (tag.colorArgb != 0) Color(tag.colorArgb) else MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color),
    )
}
