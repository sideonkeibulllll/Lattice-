package com.yiyan.lattice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.DiagLevel
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeGroup
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.buildGroups
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType

@Composable
fun DiagnoseScreen(
    nodes: List<KnowledgeNode>,
    store: ProgressStore,
    onBack: () -> Unit,
    bottomPadding: Dp,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val subjects = remember(nodes) { NodeRepository.subjectsOf(nodes) }
    var subject by remember(subjects) { mutableStateOf(subjects.firstOrNull().orEmpty()) }
    val groups = remember(nodes, subject) { buildGroups(nodes, subject) }
    val allGroups = remember(nodes, subjects) {
        subjects.flatMap { buildGroups(nodes, it) }
    }
    val done = allGroups.count { store.groupDiag.containsKey(it.key) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = statusTop + 14.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "bar") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QIconButton(
                    icon = QIcons.arrowLeft,
                    onClick = onBack,
                    filled = true,
                    contentDescription = "返回",
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("知识摸底", style = QType.h2, color = c.ink)
                    Text(
                        "已诊断 $done / ${allGroups.size} 个分组",
                        style = QType.small,
                        color = c.inkFaint,
                    )
                }
                QButton(
                    text = "完成",
                    onClick = onBack,
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                )
            }
        }

        item(key = "lead") {
            Panel(padding = 14.dp, color = c.container) {
                Column {
                    Text(
                        "不用做题，凭直觉给每一章选一档，选完立刻变成星图上的颜色：",
                        style = QType.small,
                        color = c.onContainer,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "没印象 —— 完全没学过，或听都没听过\n有印象 —— 听过、见过，但自己做题没把握\n会做 —— 能自己做对题，或能讲给别人听",
                        style = QType.small,
                        color = c.onContainer.copy(alpha = 0.85f),
                    )
                }
            }
        }

        item(key = "subjects") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(subjects) { s ->
                    QChip(
                        text = s,
                        selected = s == subject,
                        onClick = { subject = s },
                    )
                }
            }
        }

        items(groups, key = { it.key }) { group ->
            DiagnoseGroupCard(group = group, store = store)
        }
    }
}

@Composable
private fun DiagnoseGroupCard(group: NodeGroup, store: ProgressStore) {
    val c = LocalQ.current
    val current = store.groupDiag[group.key]
    val selectedIndex = when (current) {
        DiagLevel.Black -> 0
        DiagLevel.Fog -> 1
        DiagLevel.Lit -> 2
        null -> -1
    }
    Panel(padding = 14.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(group.category, style = QType.sub, color = c.ink)
                    if (group.book.isNotBlank()) {
                        Text(group.book, style = QType.monoSmall, color = c.inkFaint)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("${group.nodes.size} 个节点", style = QType.monoSmall, color = c.inkFaint)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                group.nodes.joinToString(" · ") { it.name },
                style = QType.small,
                color = c.inkFaint,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Segmented(
                options = listOf("没印象", "有印象", "会做"),
                selected = selectedIndex,
                onSelect = { i -> store.setGroupDiag(group.key, DiagLevel.entries[i]) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
