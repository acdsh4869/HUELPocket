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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 「这次学什么」科目选择抽屉（与番茄钟标签栏共用无描边 10dp TonalChip 与 14dp 柔角主按钮）。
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
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    val tags by remember(scope) {
        AppGraph.focusRepository.observeTags()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }.collectAsStateWithLifecycle()

    var selectedId by remember(initialTagId, initialTagName) { mutableLongStateOf(initialTagId ?: 0L) }
    var selectedName by remember(initialTagId, initialTagName) { mutableStateOf(initialTagName) }

    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "这次学什么",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "不选则记为「${FocusStats.DEFAULT_SUBJECT}」",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                tags.filter { !it.archived }.forEach { tag ->
                    TonalChip(
                        label = tag.name,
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
                        leading = { TagDot(tag) },
                    )
                }
                TonalChip(
                    label = "新建科目",
                    selected = creating,
                    onClick = { creating = !creating },
                    leading = {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            tint = if (creating) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }

            if (creating) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(16) },
                        label = { Text("科目名") },
                        singleLine = true,
                        shape = RoundedCornerShape(UiTokens.Radius.CardInnerCompact),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(UiTokens.Spacing.Sm))
                    Button(
                        enabled = newName.trim().isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(50.dp),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = UiTokens.Spacing.Xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                TextButton(
                    onClick = {
                        selectedId = 0L
                        selectedName = ""
                        onConfirm(null, "")
                    },
                ) {
                    Text(
                        text = "不选，直接开始",
                        color = cs.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(46.dp),
                    onClick = {
                        onConfirm(
                            selectedId.takeIf { it > 0L },
                            selectedName.trim(),
                        )
                    },
                ) {
                    Text(
                        text = "开始",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = UiTokens.Spacing.Sm),
                    )
                }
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
            .size(8.dp)
            .clip(CircleShape)
            .background(color),
    )
}
