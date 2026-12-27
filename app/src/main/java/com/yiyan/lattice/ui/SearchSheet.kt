package com.yiyan.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType

/** 搜索 816 个知识点，点结果直接打开节点 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    nodes: List<KnowledgeNode>,
    onPick: (KnowledgeNode) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = LocalQ.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val results = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            emptyList()
        } else {
            nodes
                .filter {
                    it.name.contains(q, ignoreCase = true) ||
                        it.category.contains(q, ignoreCase = true) ||
                        it.subject.contains(q, ignoreCase = true)
                }
                .sortedBy {
                    when {
                        it.name.startsWith(q, ignoreCase = true) -> 0
                        it.name.contains(q, ignoreCase = true) -> 1
                        else -> 2
                    }
                }
                .take(40)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.surface,
        contentColor = c.ink,
        shape = RoundedCornerShape(topStart = QRadius.xl, topEnd = QRadius.xl),
        scrimColor = Color.Black.copy(alpha = if (c.dark) 0.5f else 0.28f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(c.line),
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Text("搜索知识点", style = QType.h2, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text("816 颗星里直接找到它", style = QType.small, color = c.inkFaint)
            Spacer(Modifier.height(12.dp))
            QTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "比如：诱导公式、参考系、散文",
                minLines = 1,
                maxLength = 30,
            )
            Spacer(Modifier.height(10.dp))
            when {
                query.isBlank() -> Text(
                    "输入关键词，点结果就能打开节点",
                    style = QType.small,
                    color = c.inkFaint,
                )
                results.isEmpty() -> Text(
                    "没有找到「${query.trim()}」相关的节点，换个词试试",
                    style = QType.small,
                    color = c.inkFaint,
                )
                else -> LazyColumn(
                    Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(results, key = { it.id }) { n ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(QRadius.sm))
                                .clickable { onPick(n) }
                                .padding(horizontal = 8.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    n.name,
                                    style = QType.sub,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(1.dp))
                                Text(
                                    "${n.subject} · ${n.category}",
                                    style = QType.small,
                                    color = c.inkFaint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                QIcons.chevronRight,
                                contentDescription = null,
                                tint = c.inkFaint,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
