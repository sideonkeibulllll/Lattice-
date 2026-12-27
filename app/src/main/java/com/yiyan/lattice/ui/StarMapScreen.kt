package com.yiyan.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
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
    onOpenSearch: () -> Unit,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current.density
    val graph = remember(nodes, subject, density) { buildSubjectGraph(nodes, subject, density) }
    val totalAll = nodes.size
    val litTotal = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    val diagAny = store.isDiagnosedAny()
    val groups = remember(nodes, subject) { buildGroups(nodes, subject) }
    val subjectDiag = groups.any { store.groupDiag.containsKey(it.key) }
    val recommend = recommendNode(nodes, subject, store, now)
    val recommendState = recommend?.let { store.stateOf(it, now) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = statusTop + 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("知识星图", style = QType.h2, color = c.ink)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "六科 · $totalAll 颗星 · 已点亮 $litTotal",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                }
                QIconButton(
                    icon = QIcons.search,
                    onClick = onOpenSearch,
                    filled = true,
                    contentDescription = "搜索知识点",
                )
                Spacer(Modifier.width(8.dp))
                QIconButton(
                    icon = if (dark) QIcons.sun else QIcons.moon,
                    onClick = onToggleDark,
                    filled = true,
                    tint = c.primary,
                    contentDescription = "切换明暗",
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(NodeRepository.SUBJECTS) { s ->
                    QChip(
                        text = s,
                        selected = s == subject,
                        onClick = { onSubject(s) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SubjectProgressTrack(groups = groups, store = store, now = now, recommend = recommend)
            Spacer(Modifier.height(8.dp))
            RecommendBar(
                subject = subject,
                diagAny = diagAny,
                subjectDiag = subjectDiag,
                recommend = recommend,
                recommendState = recommendState,
                onOpenDiagnose = onOpenDiagnose,
                onOpenNode = onOpenNode,
            )
        }
        Spacer(Modifier.height(6.dp))
        StarGraphCanvas(
            graph = graph,
            store = store,
            now = now,
            recommendId = recommend?.id,
            onOpenNode = onOpenNode,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}

/** 当前学科的进度轨道：每段是一个分组（宽度按节点数），填充是点亮比例；下方显示「正在学」的分组 */
@Composable
private fun SubjectProgressTrack(
    groups: List<NodeGroup>,
    store: ProgressStore,
    now: Long,
    recommend: KnowledgeNode?,
) {
    val c = LocalQ.current
    if (groups.isEmpty()) return
    val litByGroup = groups.map { g ->
        g.nodes.count {
            val s = store.stateOf(it, now)
            s == StarState.Lit || s == StarState.Dim
        }
    }
    val totalLit = litByGroup.sum()
    val total = groups.sumOf { it.nodes.size }
    val latestId = store.records.entries
        .filter { it.value.litAt > 0L }
        .maxByOrNull { it.value.litAt }?.key
    val currentId = latestId ?: recommend?.id
    val currentIdx = groups.indexOfFirst { g -> g.nodes.any { it.id == currentId } }
        .let { if (it < 0) 0 else it }
    val cur = groups[currentIdx]

    Panel(padding = 12.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("进度", style = QType.over, color = c.inkFaint)
                Spacer(Modifier.weight(1f))
                Text(
                    "$totalLit / $total",
                    style = QType.mono,
                    color = if (totalLit > 0) c.primary else c.inkFaint,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                groups.forEachIndexed { i, g ->
                    val ratio = if (g.nodes.isEmpty()) 0f else litByGroup[i].toFloat() / g.nodes.size
                    Box(
                        Modifier
                            .weight(g.nodes.size.toFloat().coerceAtLeast(1f))
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(c.surfaceHigh),
                    ) {
                        if (ratio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth(ratio)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(c.primary),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(c.primary),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "正在学 · ${cur.category}",
                    style = QType.small,
                    color = c.inkSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${litByGroup[currentIdx]}/${cur.nodes.size}",
                    style = QType.monoSmall,
                    color = c.inkFaint,
                )
            }
        }
    }
}

@Composable
private fun RecommendBar(
    subject: String,
    diagAny: Boolean,
    subjectDiag: Boolean,
    recommend: KnowledgeNode?,
    recommendState: StarState?,
    onOpenDiagnose: () -> Unit,
    onOpenNode: (KnowledgeNode) -> Unit,
) {
    val c = LocalQ.current
    if (!subjectDiag) {
        Panel(padding = 12.dp, color = c.container) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (diagAny) "$subject 还在黑雾里" else "先把黑雾摊开",
                        style = QType.sub,
                        color = c.onContainer,
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        "凭感觉给每章选一档，一分钟看到星图",
                        style = QType.small,
                        color = c.onContainer.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.width(8.dp))
                QButton(
                    text = "开始摸底",
                    onClick = onOpenDiagnose,
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    icon = QIcons.eye,
                )
            }
        }
    } else if (recommend != null) {
        Panel(padding = 12.dp, color = c.container) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("NEXT STAR", style = QType.over, color = c.primary)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        recommend.name,
                        style = QType.sub,
                        color = c.onContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                QButton(
                    text = if (recommendState == StarState.Dim) "擦亮它" else "去点亮",
                    onClick = { onOpenNode(recommend) },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    icon = QIcons.sparkle,
                )
            }
        }
    } else {
        Panel(padding = 12.dp, color = c.container) {
            Text(
                "$subject 这片星域已经全亮了，去别的星系看看",
                style = QType.sub,
                color = c.onContainer,
            )
        }
    }
}
