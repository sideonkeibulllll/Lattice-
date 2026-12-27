package com.yiyan.lattice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeGroup
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.buildGroups
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType

/** 推荐下一颗该点的星：黑域 → 雾区 → 变暗 → 未探索；没诊断过则返回 null */
fun recommendNode(
    nodes: List<KnowledgeNode>,
    subject: String,
    store: ProgressStore,
    now: Long,
): KnowledgeNode? {
    val subNodes = nodes.filter { it.subject == subject }
    if (subNodes.isEmpty()) return null
    if (subNodes.none { store.groupDiag.containsKey(it.groupKey) }) return null
    val states = subNodes.map { it to store.stateOf(it, now) }
    val black = states.firstOrNull { it.second == StarState.Black }
    if (black != null) return black.first
    val fog = states.firstOrNull { it.second == StarState.Fog }
    if (fog != null) return fog.first
    val dim = states.firstOrNull { it.second == StarState.Dim }
    if (dim != null) return dim.first
    val unknown = states.firstOrNull { it.second == StarState.Unknown }
    if (unknown != null) return unknown.first
    return null
}

@Composable
fun StarMapScreen(
    nodes: List<KnowledgeNode>,
    subject: String,
    onSubject: (String) -> Unit,
    store: ProgressStore,
    now: Long,
    dark: Boolean,
    onToggleDark: () -> Unit,
    onOpenNode: (KnowledgeNode) -> Unit,
    onOpenDiagnose: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val groups = remember(nodes, subject) { buildGroups(nodes, subject) }
    val totalAll = nodes.size
    val litTotal = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    val diagAny = store.isDiagnosedAny()
    val subjectDiag = groups.any { store.groupDiag.containsKey(it.key) }
    val recommend = recommendNode(nodes, subject, store, now)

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
                title = "知识星图",
                subtitle = "六科 · $totalAll 颗星 · 已点亮 $litTotal",
                trailing = {
                    QIconButton(
                        icon = if (dark) QIcons.sun else QIcons.moon,
                        onClick = onToggleDark,
                        filled = true,
                        tint = c.primary,
                        contentDescription = "切换明暗",
                    )
                },
            )
        }

        item(key = "subjects") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(NodeRepository.SUBJECTS) { s ->
                    QChip(
                        text = s,
                        selected = s == subject,
                        onClick = { onSubject(s) },
                    )
                }
            }
        }

        item(key = "overview") {
            OverviewPanel(nodes = nodes, store = store, now = now)
        }

        item(key = "recommend") {
            RecommendPanel(
                subject = subject,
                diagAny = diagAny,
                subjectDiag = subjectDiag,
                recommend = recommend,
                store = store,
                now = now,
                onOpenDiagnose = onOpenDiagnose,
                onOpenNode = onOpenNode,
            )
        }

        item(key = "group-title") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text("$subject · 星域", style = QType.h3, color = c.ink)
                Spacer(Modifier.width(8.dp))
                Text("${groups.size} 个分组", style = QType.monoSmall, color = c.inkFaint)
            }
        }

        items(groups, key = { it.key }) { group ->
            GroupCard(group = group, store = store, now = now, onOpenNode = onOpenNode)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewPanel(nodes: List<KnowledgeNode>, store: ProgressStore, now: Long) {
    val c = LocalQ.current
    val total = nodes.size
    val lit = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    Panel(padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("$lit", style = QType.num, color = c.primary)
                Spacer(Modifier.width(6.dp))
                Text(
                    "/ $total 颗星已点亮",
                    style = QType.small,
                    color = c.inkSoft,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            QProgressBar(progress = if (total == 0) 0f else lit.toFloat() / total)
            Spacer(Modifier.height(12.dp))
            WrapRow(h = 12.dp, v = 6.dp) {
                LegendItem(c.inkFaint.copy(alpha = 0.42f), "黑域 · 没印象")
                LegendItem(c.warning, "微光 · 只会选")
                LegendItem(c.primary, "亮星 · 已点亮")
                LegendItem(c.primary.copy(alpha = 0.22f), "变暗 · 待复习", ring = c.primary)
                LegendItem(c.surfaceHigh, "未探索", ring = c.line)
            }
        }
    }
}

@Composable
private fun RecommendPanel(
    subject: String,
    diagAny: Boolean,
    subjectDiag: Boolean,
    recommend: KnowledgeNode?,
    store: ProgressStore,
    now: Long,
    onOpenDiagnose: () -> Unit,
    onOpenNode: (KnowledgeNode) -> Unit,
) {
    val c = LocalQ.current
    Panel(padding = 16.dp, color = c.container) {
        Column {
            if (!subjectDiag) {
                Text("NEXT STAR", style = QType.over, color = c.primary)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (diagAny) "$subject 这片星域还在黑雾里" else "先把黑雾摊开",
                    style = QType.h3,
                    color = c.onContainer,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "不用做题，凭直觉给每章三档自评：没印象 / 只会选 / 能做大题。一分钟就能看到自己的星图。",
                    style = QType.small,
                    color = c.onContainer.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(12.dp))
                QButton(
                    text = "开始摸底",
                    onClick = onOpenDiagnose,
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    icon = QIcons.eye,
                )
            } else if (recommend != null) {
                val state = store.stateOf(recommend, now)
                Text("NEXT STAR", style = QType.over, color = c.primary)
                Spacer(Modifier.height(6.dp))
                Text(recommend.name, style = QType.h3, color = c.onContainer)
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        append(recommend.category)
                        if (recommend.difficulty.isNotBlank()) append(" · ${recommend.difficulty}")
                        append(" · ${state.label()}")
                    },
                    style = QType.small,
                    color = c.onContainer.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(12.dp))
                QButton(
                    text = if (state == StarState.Dim) "回去擦亮它" else "去点亮这颗星",
                    onClick = { onOpenNode(recommend) },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    icon = QIcons.sparkle,
                )
            } else {
                Text("ALL CLEAR", style = QType.over, color = c.primary)
                Spacer(Modifier.height(6.dp))
                Text("$subject 这片星域已经全亮了", style = QType.h3, color = c.onContainer)
                Spacer(Modifier.height(4.dp))
                Text("去别的星系看看，或者等星星变暗了回来复习。", style = QType.small, color = c.onContainer.copy(alpha = 0.8f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupCard(
    group: NodeGroup,
    store: ProgressStore,
    now: Long,
    onOpenNode: (KnowledgeNode) -> Unit,
) {
    val c = LocalQ.current
    val states = group.nodes.map { store.stateOf(it, now) }
    val litCount = states.count { it == StarState.Lit || it == StarState.Dim }
    val total = group.nodes.size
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
                Text(
                    "$litCount/$total",
                    style = QType.mono,
                    color = if (litCount > 0) c.primary else c.inkFaint,
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                group.nodes.forEachIndexed { i, n ->
                    StarDot(
                        state = states[i],
                        onClick = { onOpenNode(n) },
                    )
                }
            }
        }
    }
}
