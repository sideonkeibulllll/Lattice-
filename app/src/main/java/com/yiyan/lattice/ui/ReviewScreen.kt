package com.yiyan.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.Review
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType

@Composable
fun ReviewScreen(
    nodes: List<KnowledgeNode>,
    store: ProgressStore,
    now: Long,
    onOpenNode: (KnowledgeNode) -> Unit,
    bottomPadding: Dp,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nodeById = remember(nodes) { nodes.associateBy { it.id } }
    val due = store.dueNodeIds(now)
    val litCount = store.records.values.count { it.litAt > 0L }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = statusTop + 18.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            ScreenHeader(
                title = "复习",
                subtitle = "已点亮 $litCount 颗 · ${due.size} 颗变暗了",
            )
        }

        if (due.isEmpty()) {
            item(key = "empty") {
                Panel(padding = 22.dp) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(c.soft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(QIcons.star, contentDescription = null, tint = c.primary, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("星空很稳", style = QType.h3, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "没有变暗的星。点亮一颗星后，会按艾宾浩斯曲线（1、2、4、7、15…天）回来找你复习。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                    }
                }
            }
        } else {
            items(due, key = { it }) { id ->
                val node = nodeById[id]
                if (node != null) {
                    DueCard(node = node, store = store, now = now, onOpenNode = onOpenNode)
                }
            }
        }
    }
}

@Composable
private fun DueCard(
    node: KnowledgeNode,
    store: ProgressStore,
    now: Long,
    onOpenNode: (KnowledgeNode) -> Unit,
) {
    val c = LocalQ.current
    val record = store.recordOf(node.id)
    Panel(padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(node.name, style = QType.h3, color = c.ink)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${node.subject} · ${node.category}",
                        style = QType.small,
                        color = c.inkFaint,
                    )
                }
                QTag("变暗了", color = c.warning)
            }
            if (record != null && record.note.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Panel(padding = 12.dp, color = c.surfaceLow, radius = 10.dp) {
                    Column {
                        Text("你当时写的一句话", style = QType.label, color = c.inkFaint)
                        Spacer(Modifier.height(3.dp))
                        Text(record.note, style = QType.body, color = c.ink)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QButton(
                    text = "我记得，擦亮它",
                    onClick = { store.reviewRemember(node.id, System.currentTimeMillis()) },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    icon = QIcons.sparkle,
                    modifier = Modifier.weight(1f),
                )
                QButton(
                    text = "忘了，重新学",
                    onClick = { store.reviewForget(node.id) },
                    variant = BtnVariant.Outlined,
                    size = BtnSize.Sm,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "上次点亮 ${formatDate(record?.litAt ?: now)} · 下次间隔 ${Review.nextIntervalDays(record?.intervalDays ?: 1)} 天",
                style = QType.monoSmall,
                color = c.inkFaint,
            )
            Spacer(Modifier.height(4.dp))
            QButton(
                text = "打开节点再看一眼",
                onClick = { onOpenNode(node) },
                variant = BtnVariant.Ghost,
                size = BtnSize.Sm,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
