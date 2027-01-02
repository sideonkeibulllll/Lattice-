package com.yiyan.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.LearningTimeCost
import com.yiyan.lattice.data.NodeGroup
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.PrereqReadiness
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.TeachingPlanStore
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.data.buildGroups
import com.yiyan.lattice.data.formatDurationShort
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import kotlin.math.roundToInt

/**
 * 推荐下一颗该学的星：未点亮里前置就绪度最高的那颗。
 * 只是推荐信号，不做硬锁；没诊断过当前学科则返回 null。
 */
fun recommendNode(
    nodes: List<KnowledgeNode>,
    subject: String,
    store: ProgressStore,
    now: Long,
    prereqGraph: PrerequisiteGraph,
): KnowledgeNode? {
    val subNodes = nodes.filter { it.subject == subject }
    if (subNodes.isEmpty()) return null
    if (subNodes.none { store.groupDiag.containsKey(it.groupKey) }) return null
    var best: KnowledgeNode? = null
    var bestScore = -1f
    for (n in subNodes) {
        val st = store.stateOf(n, now)
        if (st == StarState.Lit || st == StarState.Dim) continue
        val readiness = prereqGraph.readiness(n.id, store, now).ratio
        // 同样就绪时，优先“有印象”的节点
        val score = readiness + if (st == StarState.Fog) 0.01f else 0f
        if (score > bestScore + 1e-4f) {
            bestScore = score
            best = n
        }
    }
    return best
}

@Composable
fun StarMapScreen(
    nodes: List<KnowledgeNode>,
    subjects: List<String>,
    isCustomMap: Boolean,
    mapTitle: String,
    subject: String,
    onSubject: (String) -> Unit,
    store: ProgressStore,
    now: Long,
    dark: Boolean,
    onToggleDark: () -> Unit,
    canSwitchMap: Boolean,
    onToggleMap: () -> Unit,
    onOpenDomainPicker: () -> Unit,
    onOpenNode: (KnowledgeNode) -> Unit,
    onOpenDiagnose: () -> Unit,
    onOpenSearch: () -> Unit,
    prereqGraph: PrerequisiteGraph,
    categoryIndex: Map<String, Int>,
    viewStore: ViewportStore,
    planStore: TeachingPlanStore,
    focusNodeId: String?,
    onExitFocus: () -> Unit,
    eyeHidden: Boolean,
    onToggleEye: () -> Unit,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current.density
    val fullGraph = remember(nodes, subject, prereqGraph, density) {
        buildSubjectGraph(nodes, subject, prereqGraph, density)
    }
    val focusNode = remember(nodes, focusNodeId) {
        focusNodeId?.let { id -> nodes.firstOrNull { it.id == id } }
    }
    val focusGraph = remember(focusNode?.id, nodes, prereqGraph, density) {
        focusNode?.let { buildFocusGraph(it.id, nodes, prereqGraph, density) }
    }
    val graph = focusGraph ?: fullGraph
    val viewKey = if (focusNode != null) "focus:${focusNode.id}" else "full:$subject"

    val totalAll = nodes.size
    val litTotal = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    val diagAny = store.isDiagnosedAny()
    val groups = remember(nodes, subject) { buildGroups(nodes, subject) }
    val subjectDiag = groups.any { store.groupDiag.containsKey(it.key) }
    val recommend = recommendNode(nodes, subject, store, now, prereqGraph)
    val recommendReadiness = recommend?.let { prereqGraph.readiness(it.id, store, now) }
    val recommendTimeCost = recommend?.let { prereqGraph.timeCost(it.id, store, now) }
    val moduleBaseNodes = remember(nodes, subject, focusNode?.id, prereqGraph) {
        if (focusNode != null) {
            val ids = prereqGraph.focusNodeIds(focusNode.id)
            nodes.filter { it.id in ids }
        } else {
            nodes.filter { it.subject == subject }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!eyeHidden) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = statusTop + 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = androidx.compose.material3.ripple(color = c.primary),
                            ) { onOpenDomainPicker() },
                    ) {
                        Text(
                            if (isCustomMap) "知识星图 · $mapTitle ▾" else "知识星图 ▾",
                            style = QType.h2,
                            color = c.ink,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (isCustomMap) "$mapTitle · $totalAll 颗星 · 已点亮 $litTotal"
                            else "六科 · $totalAll 颗星 · 已点亮 $litTotal",
                            style = QType.small,
                            color = c.inkSoft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (canSwitchMap) {
                        QIconButton(
                            icon = QIcons.swap,
                            onClick = onToggleMap,
                            filled = true,
                            tint = if (isCustomMap) c.primary else c.ink,
                            contentDescription = if (isCustomMap) "切换到内置六科" else "切换到我的星域",
                        )
                        Spacer(Modifier.width(8.dp))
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
                    items(subjects) { s ->
                        QChip(
                            text = s,
                            selected = s == subject,
                            onClick = { onSubject(s) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                ProgressPanel(
                    nodes = nodes,
                    subjects = subjects,
                    subject = subject,
                    groups = groups,
                    store = store,
                    now = now,
                    recommend = recommend,
                    planStore = planStore,
                    showPlan = !isCustomMap,
                    mode = viewStore.progressMode,
                    onCycle = { viewStore.rememberProgressMode((viewStore.progressMode + 1) % 3) },
                )
                Spacer(Modifier.height(8.dp))
                RecommendBar(
                    subject = subject,
                    diagAny = diagAny,
                    subjectDiag = subjectDiag,
                    recommend = recommend,
                    readiness = recommendReadiness,
                    timeCost = recommendTimeCost,
                    onOpenDiagnose = onOpenDiagnose,
                    onOpenNode = onOpenNode,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        StarGraphCanvas(
            graph = graph,
            moduleBaseNodes = moduleBaseNodes,
            viewKey = viewKey,
            focusTarget = focusNode,
            prereqGraph = prereqGraph,
            categoryIndex = categoryIndex,
            store = store,
            now = now,
            recommendId = if (focusNode == null) recommend?.id else null,
            viewStore = viewStore,
            onOpenNode = onOpenNode,
            onExitFocus = onExitFocus,
            eyeHidden = eyeHidden,
            onToggleEye = onToggleEye,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (eyeHidden) Modifier.padding(top = statusTop) else Modifier),
        )
    }
}

/**
 * 进度面板：点击切换 全局 → 本学期 → 本模块。
 * 琥珀色竖线是当前教学阶段的预期位置，实心条是实际点亮比例。
 */
@Composable
private fun ProgressPanel(
    nodes: List<KnowledgeNode>,
    subjects: List<String>,
    subject: String,
    groups: List<NodeGroup>,
    store: ProgressStore,
    now: Long,
    recommend: KnowledgeNode?,
    planStore: TeachingPlanStore,
    showPlan: Boolean,
    mode: Int,
    onCycle: () -> Unit,
) {
    val c = LocalQ.current
    if (groups.isEmpty()) return
    val expected = if (showPlan) planStore.expectedFraction(subject) else 0f
    val phase = planStore.phase(subject)
    val subjectLabelWidth = ((subjects.maxOfOrNull { it.length } ?: 2).coerceIn(2, 6) * 14 + 6).dp
    val panelModifier = Modifier
        .clip(RoundedCornerShape(20.dp))
        .clickable { onCycle() }

    val latestId = store.records.entries
        .filter { it.value.litAt > 0L }
        .maxByOrNull { it.value.litAt }?.key
    val currentId = latestId ?: recommend?.id
    val currentIdx = groups.indexOfFirst { g -> g.nodes.any { it.id == currentId } }
        .let { if (it < 0) 0 else it }
    val cur = groups[currentIdx]

    when (mode) {
        0 -> {
            val totalLit = nodes.count {
                val s = store.stateOf(it, now)
                s == StarState.Lit || s == StarState.Dim
            }
            Panel(modifier = panelModifier, padding = 12.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("进度 · 全局", style = QType.over, color = c.inkFaint)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "$totalLit / ${nodes.size}",
                            style = QType.mono,
                            color = if (totalLit > 0) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    subjects.forEach { s ->
                        val subNodes = nodes.filter { it.subject == s }
                        val lit = subNodes.count {
                            val st = store.stateOf(it, now)
                            st == StarState.Lit || st == StarState.Dim
                        }
                        val actual = if (subNodes.isEmpty()) 0f else lit.toFloat() / subNodes.size
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                s,
                                style = QType.monoSmall,
                                color = c.inkSoft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(subjectLabelWidth),
                            )
                            Spacer(Modifier.width(6.dp))
                            ExpectedBar(
                                actual = actual,
                                expected = if (showPlan) planStore.expectedFraction(s) else null,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "$lit/${subNodes.size}",
                                style = QType.monoSmall,
                                color = c.inkFaint,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(58.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(c.primary))
                        Spacer(Modifier.width(5.dp))
                        Text("已点亮", style = QType.monoSmall, color = c.inkFaint)
                        if (showPlan) {
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.size(2.dp).height(10.dp).background(c.warning))
                            Spacer(Modifier.width(5.dp))
                            Text("预期位置 · 点击切换本学期", style = QType.monoSmall, color = c.inkFaint)
                        } else {
                            Spacer(Modifier.width(10.dp))
                            Text("点击切换星图", style = QType.monoSmall, color = c.inkFaint)
                        }
                    }
                }
            }
        }
        1 -> {
            val litByGroup = groups.map { g ->
                g.nodes.count {
                    val s = store.stateOf(it, now)
                    s == StarState.Lit || s == StarState.Dim
                }
            }
            val totalLit = litByGroup.sum()
            val total = groups.sumOf { it.nodes.size }
            Panel(modifier = panelModifier, padding = 12.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (showPlan) "进度 · 本学期" else "进度 · 本星图",
                            style = QType.over,
                            color = c.inkFaint,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "$totalLit / $total",
                            style = QType.mono,
                            color = if (totalLit > 0) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SegmentTrack(
                        groups = groups,
                        litByGroup = litByGroup,
                        expected = if (showPlan) expected else null,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (showPlan) {
                        Text(
                            "预期 ${(expected * 100).roundToInt()}% · ${phase.title}（${phase.approxText}）",
                            style = QType.monoSmall,
                            color = c.warning,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(c.primary))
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
                            "${litByGroup[currentIdx]}/${cur.nodes.size} · 点击看本模块",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
        }
        else -> {
            val litInModule = cur.nodes.count {
                val s = store.stateOf(it, now)
                s == StarState.Lit || s == StarState.Dim
            }
            val total = groups.sumOf { it.nodes.size }.coerceAtLeast(1)
            val before = groups.take(currentIdx).sumOf { it.nodes.size }
            val moduleStart = before.toFloat() / total
            val moduleEnd = (before + cur.nodes.size).toFloat() / total
            val moduleExpected = if (moduleEnd <= moduleStart) {
                1f
            } else {
                ((expected - moduleStart) / (moduleEnd - moduleStart)).coerceIn(0f, 1f)
            }
            Panel(modifier = panelModifier, padding = 12.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("进度 · 本模块", style = QType.over, color = c.inkFaint)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "$litInModule / ${cur.nodes.size}",
                            style = QType.mono,
                            color = if (litInModule > 0) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        cur.category,
                        style = QType.sub,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        cur.nodes.forEach { n ->
                            val st = store.stateOf(n, now)
                            val color = when (st) {
                                StarState.Lit -> c.success
                                StarState.Dim -> c.warning
                                else -> c.surfaceHigh
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(CircleShape)
                                    .background(color),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ExpectedBar(
                        actual = if (cur.nodes.isEmpty()) 0f else litInModule.toFloat() / cur.nodes.size,
                        expected = if (showPlan) moduleExpected else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (showPlan) "本模块预期 ${(moduleExpected * 100).roundToInt()}% · ${phase.title} · 点击回到全局"
                        else "点击回到全局",
                        style = QType.monoSmall,
                        color = if (showPlan) c.warning else c.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 一条带预期位置标记的进度条 */
@Composable
private fun ExpectedBar(
    actual: Float,
    expected: Float?,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    Canvas(modifier.height(12.dp)) {
        val barH = 6.dp.toPx()
        val top = (size.height - barH) / 2f
        val radius = CornerRadius(barH / 2f, barH / 2f)
        drawRoundRect(
            color = c.surfaceHigh,
            topLeft = Offset(0f, top),
            size = Size(size.width, barH),
            cornerRadius = radius,
        )
        val a = actual.coerceIn(0f, 1f)
        if (a > 0f) {
            drawRoundRect(
                color = c.primary,
                topLeft = Offset(0f, top),
                size = Size(size.width * a, barH),
                cornerRadius = radius,
            )
        }
        if (expected != null) {
            val ex = size.width * expected.coerceIn(0f, 1f)
            drawLine(
                color = c.warning,
                start = Offset(ex, 1f),
                end = Offset(ex, size.height - 1f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = c.warning, radius = 2.5.dp.toPx(), center = Offset(ex, size.height / 2f))
        }
    }
}

/** 本学期分段进度条：每段是一个分组，宽度按节点数，带预期位置标记 */
@Composable
private fun SegmentTrack(
    groups: List<NodeGroup>,
    litByGroup: List<Int>,
    expected: Float?,
) {
    val c = LocalQ.current
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val gap = 3.dp.toPx()
        val barH = 6.dp.toPx()
        val top = (size.height - barH) / 2f
        val totalWeight = groups.sumOf { it.nodes.size }.coerceAtLeast(1)
        val usable = (size.width - gap * (groups.size - 1).coerceAtLeast(0)).coerceAtLeast(1f)
        var x = 0f
        groups.forEachIndexed { i, g ->
            val w = usable * g.nodes.size / totalWeight
            val radius = CornerRadius(barH / 2f, barH / 2f)
            drawRoundRect(
                color = c.surfaceHigh,
                topLeft = Offset(x, top),
                size = Size(w, barH),
                cornerRadius = radius,
            )
            val ratio = if (g.nodes.isEmpty()) 0f else litByGroup[i].toFloat() / g.nodes.size
            if (ratio > 0f) {
                drawRoundRect(
                    color = c.primary,
                    topLeft = Offset(x, top),
                    size = Size(w * ratio, barH),
                    cornerRadius = radius,
                )
            }
            x += w + gap
        }
        if (expected != null) {
            val ex = size.width * expected.coerceIn(0f, 1f)
            drawLine(
                color = c.warning,
                start = Offset(ex, 1f),
                end = Offset(ex, size.height - 1f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = c.warning, radius = 2.5.dp.toPx(), center = Offset(ex, size.height / 2f))
        }
    }
}

@Composable
private fun RecommendBar(
    subject: String,
    diagAny: Boolean,
    subjectDiag: Boolean,
    recommend: KnowledgeNode?,
    readiness: PrereqReadiness?,
    timeCost: LearningTimeCost?,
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
        val timeText = timeCost?.totalSec?.let { formatDurationShort(it) }.orEmpty()
        val sub = buildString {
            append(
                when {
                    readiness == null -> ""
                    readiness.total == 0 -> "没有前置"
                    readiness.isReady -> "前置 ${readiness.ready}/${readiness.total} 已齐"
                    else -> "前置 ${readiness.ready}/${readiness.total} · 还差 ${readiness.missing} 个"
                }
            )
            if (timeText.isNotEmpty()) append(" · 预计 $timeText")
            if (readiness != null && !readiness.isReady) append("（也能先学）")
        }
        Panel(padding = 12.dp, color = c.container) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("现在适合学", style = QType.over, color = c.warning)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        recommend.name,
                        style = QType.sub,
                        color = c.onContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.isNotBlank()) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            sub,
                            style = QType.monoSmall,
                            color = c.onContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                QButton(
                    text = "去学",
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
                "$subject 这张星图已经全亮了，去别的星图看看",
                style = QType.sub,
                color = c.onContainer,
            )
        }
    }
}
