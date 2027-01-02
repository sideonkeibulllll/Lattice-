package com.yiyan.lattice.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.data.formatDurationShort
import com.yiyan.lattice.data.formatDurationZh
import com.yiyan.lattice.theme.GraphPalette
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QEase
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import com.yiyan.lattice.theme.contrastOn
import com.yiyan.lattice.theme.mix
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val NODE_W_DP = 142f
private const val NODE_H_DP = 44f
private const val COL_GAP_DP = 74f
private const val ROW_GAP_DP = 14f
private const val GRAPH_PAD_DP = 64f

/** 四芒星标：已点亮节点右上角的完成记号（替代旧的小绿勾） */
private fun fourStarPath(cx: Float, cy: Float, r: Float): Path {
    val k = r * 0.30f
    return Path().apply {
        moveTo(cx, cy - r)
        lineTo(cx + k, cy - k)
        lineTo(cx + r, cy)
        lineTo(cx + k, cy + k)
        lineTo(cx, cy + r)
        lineTo(cx - k, cy + k)
        lineTo(cx - r, cy)
        lineTo(cx - k, cy - k)
        close()
    }
}

/** 画布上的一个知识节点卡片（坐标单位为像素） */
data class GraphNode(
    val node: KnowledgeNode,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
)

/** 一条边：前置 → 后继，或模块模式里的结构连线 */
data class GraphEdge(
    val from: GraphNode,
    val to: GraphNode,
    val path: Path,
    val structural: Boolean = false,
)

/** 模块模式里的一个分组框（函数、直线与圆……） */
data class GraphSection(
    val title: String,
    val index: Int,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val nodeIds: List<String>,
)

/** 一张可绘制的图：主图、只看ta 临时树、模块模式共用 */
class DrawableGraph(
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val width: Float,
    val height: Float,
    val targetId: String? = null,
    val sections: List<GraphSection> = emptyList(),
) {
    val nodeById: Map<String, GraphNode> = nodes.associateBy { it.node.id }
}

private fun makeEdgePath(from: GraphNode, to: GraphNode, d: Float): Path {
    val p = Path()
    val x1 = from.x + from.w
    val y1 = from.y + from.h / 2f
    val x2 = to.x - 8f * d
    val y2 = to.y + to.h / 2f
    val dx = ((x2 - x1) * 0.5f).coerceAtLeast(12f * d)
    p.moveTo(x1, y1)
    p.cubicTo(x1 + dx, y1, x2 - dx, y2, x2, y2)
    return p
}

/** 模块模式：把节点按分组装回「函数」「直线与圆」这样的老式分组框，框内 4 行一列、主干 + 分支 */
fun buildModuleGraph(nodesToShow: List<KnowledgeNode>, d: Float): DrawableGraph {
    if (nodesToShow.isEmpty()) return DrawableGraph(emptyList(), emptyList(), 1f, 1f)
    val byGroup = LinkedHashMap<String, MutableList<KnowledgeNode>>()
    for (n in nodesToShow) {
        byGroup.getOrPut("${n.subject}|${n.category}") { ArrayList() }.add(n)
    }
    val multiSubject = nodesToShow.map { it.subject }.distinct().size > 1
    val nodeW = NODE_W_DP * d
    val nodeH = NODE_H_DP * d
    val colGap = 34f * d
    val rowGap = ROW_GAP_DP * d
    val padH = 16f * d
    val padTop = 54f * d
    val padBottom = 18f * d
    val clusterGap = 44f * d
    val maxRowWidth = 1360f * d
    val maxRows = 4

    fun trunkPath(from: GraphNode, to: GraphNode): Path {
        val p = Path()
        val x1 = from.x + from.w
        val y1 = from.y + from.h / 2f
        val x2 = to.x
        val y2 = to.y + to.h / 2f
        val dx = (x2 - x1) * 0.5f
        p.moveTo(x1, y1)
        p.cubicTo(x1 + dx, y1, x2 - dx, y2, x2, y2)
        return p
    }

    fun branchPath(from: GraphNode, to: GraphNode): Path {
        val p = Path()
        val x1 = from.x + from.w / 2f
        val y1 = from.y + from.h
        val x2 = to.x + to.w / 2f
        val y2 = to.y
        val dy = (y2 - y1) * 0.55f
        p.moveTo(x1, y1)
        p.cubicTo(x1, y1 + dy, x2, y2 - dy, x2, y2)
        return p
    }

    var cursorX = 0f
    var cursorY = 0f
    var rowH = 0f
    var maxW = 0f
    val allNodes = ArrayList<GraphNode>(nodesToShow.size)
    val edges = ArrayList<GraphEdge>()
    val sections = ArrayList<GraphSection>()
    var sectionIndex = 0

    for ((key, list) in byGroup) {
        val n = list.size
        val cols = if (n <= maxRows) 1 else ceil(n / maxRows.toFloat()).toInt()
        val rowsUsed = if (n <= maxRows) n else maxRows
        val cw = padH * 2 + cols * nodeW + (cols - 1) * colGap
        val ch = padTop + rowsUsed * nodeH + (rowsUsed - 1) * rowGap + padBottom
        if (cursorX > 0f && cursorX + cw > maxRowWidth) {
            cursorX = 0f
            cursorY += rowH + clusterGap
            rowH = 0f
        }
        val cx = cursorX
        val cy = cursorY
        val gNodes = ArrayList<GraphNode>(n)
        for (i in 0 until n) {
            val col = i / maxRows
            val row = i % maxRows
            val gn = GraphNode(
                node = list[i],
                x = cx + padH + col * (nodeW + colGap),
                y = cy + padTop + row * (nodeH + rowGap),
                w = nodeW,
                h = nodeH,
            )
            gNodes.add(gn)
            allNodes.add(gn)
        }
        if (cols == 1) {
            for (i in 0 until n - 1) {
                edges.add(
                    GraphEdge(gNodes[i], gNodes[i + 1], branchPath(gNodes[i], gNodes[i + 1]), structural = true)
                )
            }
        } else {
            for (col in 0 until cols - 1) {
                val a = gNodes[col * maxRows]
                val b = gNodes[(col + 1) * maxRows]
                edges.add(GraphEdge(a, b, trunkPath(a, b), structural = true))
            }
            for (col in 0 until cols) {
                val trunkIdx = col * maxRows
                if (trunkIdx >= n) continue
                for (row in 1 until maxRows) {
                    val idx = trunkIdx + row
                    if (idx >= n) break
                    edges.add(
                        GraphEdge(
                            gNodes[trunkIdx],
                            gNodes[idx],
                            branchPath(gNodes[trunkIdx], gNodes[idx]),
                            structural = true,
                        )
                    )
                }
            }
        }
        val subjectPrefix = if (multiSubject) key.substringBefore("|") + " · " else ""
        sections.add(
            GraphSection(
                title = "$subjectPrefix${list.first().category}",
                index = sectionIndex,
                x = cx,
                y = cy,
                w = cw,
                h = ch,
                nodeIds = list.map { it.id },
            )
        )
        sectionIndex++
        cursorX += cw + clusterGap
        maxW = max(maxW, cx + cw)
        rowH = max(rowH, ch)
    }
    val totalH = cursorY + rowH
    return DrawableGraph(allNodes, edges, max(maxW, 1f), max(totalH, 1f), sections = sections)
}

/** 没有任何前置边时的兜底网格，避免 194 个节点挤成一列 */
private fun buildGridGraph(subNodes: List<KnowledgeNode>, d: Float): DrawableGraph {
    val nodeW = NODE_W_DP * d
    val nodeH = NODE_H_DP * d
    val gapX = 22f * d
    val gapY = 14f * d
    val pad = GRAPH_PAD_DP * d
    val cols = max(1, ceil(sqrt(subNodes.size.toFloat() * 1.5f)).toInt())
    val rows = ceil(subNodes.size / cols.toFloat()).toInt()
    val nodes = ArrayList<GraphNode>(subNodes.size)
    subNodes.forEachIndexed { i, n ->
        val col = i % cols
        val row = i / cols
        nodes.add(
            GraphNode(
                node = n,
                x = pad + col * (nodeW + gapX),
                y = pad + row * (nodeH + gapY),
                w = nodeW,
                h = nodeH,
            )
        )
    }
    val width = pad * 2 + cols * nodeW + (cols - 1) * gapX
    val height = pad * 2 + rows * nodeH + (rows - 1) * gapY
    return DrawableGraph(nodes, emptyList(), max(width, 1f), max(height, 1f))
}

/**
 * 学科主图：按前提关系分层铺开的 DAG。
 * 列 = 前提深度，同一列内用重心法排序减少交叉；跨科前置只参与就绪度计算，不画在主图里。
 */
fun buildSubjectGraph(
    nodes: List<KnowledgeNode>,
    subject: String,
    prereqGraph: PrerequisiteGraph,
    d: Float,
): DrawableGraph {
    val subNodes = nodes.filter { it.subject == subject }
    if (subNodes.isEmpty()) return DrawableGraph(emptyList(), emptyList(), 1f, 1f)

    val idSet = subNodes.map { it.id }.toHashSet()
    val prereqInSubject = HashMap<String, List<String>>(subNodes.size)
    val dependentsInSubject = HashMap<String, MutableList<String>>(subNodes.size)
    for (n in subNodes) dependentsInSubject[n.id] = ArrayList()
    var edgeCount = 0
    for (n in subNodes) {
        val ps = prereqGraph.prereqsOf(n.id).filter { it in idSet }
        prereqInSubject[n.id] = ps
        edgeCount += ps.size
        for (p in ps) dependentsInSubject.getValue(p).add(n.id)
    }
    if (edgeCount == 0) return buildGridGraph(subNodes, d)

    // Kahn 拓扑排序
    val indegree = HashMap<String, Int>(subNodes.size)
    for (n in subNodes) indegree[n.id] = prereqInSubject.getValue(n.id).size
    val queue = ArrayDeque<String>()
    for (n in subNodes) if (indegree.getValue(n.id) == 0) queue.add(n.id)
    val topo = ArrayList<String>(subNodes.size)
    while (queue.isNotEmpty()) {
        val u = queue.removeFirst()
        topo.add(u)
        for (v in dependentsInSubject.getValue(u)) {
            val deg = indegree.getValue(v) - 1
            indegree[v] = deg
            if (deg == 0) queue.add(v)
        }
    }
    if (topo.size < subNodes.size) {
        for (n in subNodes) if (n.id !in topo) topo.add(n.id)
    }

    // 分层：depth = 最长前置链长度
    val depth = HashMap<String, Int>(subNodes.size)
    var maxDepth = 0
    for (id in topo) {
        var dep = if (prereqGraph.hasExternalPrereq(id, subject)) 1 else 0
        for (p in prereqInSubject.getValue(id)) {
            dep = max(dep, (depth[p] ?: 0) + 1)
        }
        depth[id] = dep
        if (dep > maxDepth) maxDepth = dep
    }
    val columns = Array(maxDepth + 1) { ArrayList<KnowledgeNode>() }
    for (n in subNodes) columns[depth.getValue(n.id)].add(n)

    fun sweep() {
        val pos = HashMap<String, Int>(subNodes.size)
        for (col in columns) col.forEachIndexed { i, n -> pos[n.id] = i }
        for (dep in 1..maxDepth) {
            columns[dep].sortBy { n ->
                val ps = prereqInSubject.getValue(n.id).mapNotNull { pos[it] }
                if (ps.isEmpty()) (pos[n.id] ?: 0).toFloat() else ps.average().toFloat()
            }
            columns[dep].forEachIndexed { i, n -> pos[n.id] = i }
        }
        for (dep in maxDepth - 1 downTo 0) {
            columns[dep].sortBy { n ->
                val ds = dependentsInSubject.getValue(n.id).mapNotNull { pos[it] }
                if (ds.isEmpty()) (pos[n.id] ?: 0).toFloat() else ds.average().toFloat()
            }
            columns[dep].forEachIndexed { i, n -> pos[n.id] = i }
        }
    }
    repeat(2) { sweep() }

    val nodeW = NODE_W_DP * d
    val nodeH = NODE_H_DP * d
    val colGap = COL_GAP_DP * d
    val rowGap = ROW_GAP_DP * d
    val pad = GRAPH_PAD_DP * d
    val colHeights = FloatArray(maxDepth + 1) { dep ->
        val count = columns[dep].size
        if (count == 0) 0f else count * nodeH + (count - 1) * rowGap
    }
    val maxColH = colHeights.maxOrNull() ?: 0f

    val gNodes = ArrayList<GraphNode>(subNodes.size)
    val map = HashMap<String, GraphNode>(subNodes.size)
    for (dep in 0..maxDepth) {
        val col = columns[dep]
        val startY = pad + (maxColH - colHeights[dep]) / 2f
        val x = pad + dep * (nodeW + colGap)
        col.forEachIndexed { i, n ->
            val gn = GraphNode(n, x, startY + i * (nodeH + rowGap), nodeW, nodeH)
            gNodes.add(gn)
            map[n.id] = gn
        }
    }
    val edges = ArrayList<GraphEdge>()
    for (n in subNodes) {
        val to = map[n.id] ?: continue
        for (p in prereqInSubject.getValue(n.id)) {
            val from = map[p] ?: continue
            edges.add(GraphEdge(from, to, makeEdgePath(from, to, d)))
        }
    }
    val width = pad * 2 + (maxDepth + 1) * nodeW + maxDepth * colGap
    val height = pad * 2 + maxColH
    return DrawableGraph(gNodes, edges, max(width, 1f), max(height, 1f))
}

/**
 * 「只看ta」临时思维导图：目标居中，全部前置向左展开，全部后续向右展开。
 * 每个节点的列 = 离目标的依赖距离（取最长路径），保证边从左指向右。
 */
fun buildFocusGraph(
    targetId: String,
    nodes: List<KnowledgeNode>,
    prereqGraph: PrerequisiteGraph,
    d: Float,
): DrawableGraph {
    prereqGraph.node(targetId) ?: return DrawableGraph(emptyList(), emptyList(), 1f, 1f)
    val ids = prereqGraph.focusNodeIds(targetId)
    val subNodes = nodes.filter { it.id in ids }
    if (subNodes.isEmpty()) return DrawableGraph(emptyList(), emptyList(), 1f, 1f)

    val edgesPairs = prereqGraph.edgesWithin(ids)
    val prereqInSub = HashMap<String, MutableList<String>>(subNodes.size)
    val dependentsInSub = HashMap<String, MutableList<String>>(subNodes.size)
    for (n in subNodes) {
        prereqInSub[n.id] = ArrayList()
        dependentsInSub[n.id] = ArrayList()
    }
    for ((from, to) in edgesPairs) {
        prereqInSub.getValue(to).add(from)
        dependentsInSub.getValue(from).add(to)
    }

    val indegree = HashMap<String, Int>(subNodes.size)
    for (n in subNodes) indegree[n.id] = prereqInSub.getValue(n.id).size
    val q = ArrayDeque<String>()
    for (n in subNodes) if (indegree.getValue(n.id) == 0) q.add(n.id)
    val topo = ArrayList<String>(subNodes.size)
    while (q.isNotEmpty()) {
        val u = q.removeFirst()
        topo.add(u)
        for (v in dependentsInSub.getValue(u)) {
            val deg = indegree.getValue(v) - 1
            indegree[v] = deg
            if (deg == 0) q.add(v)
        }
    }
    if (topo.size < subNodes.size) {
        for (n in subNodes) if (n.id !in topo) topo.add(n.id)
    }

    val ancestorIds = prereqGraph.ancestors(targetId)
    val descendantIds = prereqGraph.descendants(targetId)
    val layer = HashMap<String, Int>(subNodes.size)
    layer[targetId] = 0
    for (id in topo) {
        if (id !in descendantIds) continue
        var dep = 1
        for (p in prereqInSub.getValue(id)) {
            val pl = layer[p] ?: continue
            if (pl >= 0) dep = max(dep, pl + 1)
        }
        layer[id] = dep
    }
    for (id in topo.asReversed()) {
        if (id !in ancestorIds) continue
        var best: Int? = null
        for (dep in dependentsInSub.getValue(id)) {
            val dl = layer[dep] ?: continue
            if (dl <= 0) {
                val cand = dl - 1
                if (best == null || cand < best) best = cand
            }
        }
        layer[id] = best ?: -1
    }

    val minLayer = layer.values.minOrNull() ?: 0
    val maxLayer = layer.values.maxOrNull() ?: 0
    val colCount = maxLayer - minLayer + 1
    val columns = Array(colCount) { ArrayList<KnowledgeNode>() }
    val orderIndex = HashMap<String, Int>(nodes.size)
    nodes.forEachIndexed { i, n -> orderIndex[n.id] = i }
    for (n in subNodes) {
        val l = layer[n.id] ?: 0
        columns[(l - minLayer).coerceIn(0, colCount - 1)].add(n)
    }
    for (col in columns) col.sortBy { orderIndex[it.id] ?: 0 }

    fun sweep() {
        val pos = HashMap<String, Int>(subNodes.size)
        for (col in columns) col.forEachIndexed { i, n -> pos[n.id] = i }
        for (ci in 1 until colCount) {
            columns[ci].sortBy { n ->
                val ps = prereqInSub.getValue(n.id).mapNotNull { pos[it] }
                if (ps.isEmpty()) (pos[n.id] ?: 0).toFloat() else ps.average().toFloat()
            }
            columns[ci].forEachIndexed { i, n -> pos[n.id] = i }
        }
        for (ci in colCount - 2 downTo 0) {
            columns[ci].sortBy { n ->
                val ds = dependentsInSub.getValue(n.id).mapNotNull { pos[it] }
                if (ds.isEmpty()) (pos[n.id] ?: 0).toFloat() else ds.average().toFloat()
            }
            columns[ci].forEachIndexed { i, n -> pos[n.id] = i }
        }
    }
    repeat(2) { sweep() }

    val nodeW = NODE_W_DP * d
    val nodeH = NODE_H_DP * d
    val colGap = COL_GAP_DP * d
    val rowGap = ROW_GAP_DP * d
    val pad = GRAPH_PAD_DP * d
    val colHeights = FloatArray(colCount) { ci ->
        val count = columns[ci].size
        if (count == 0) 0f else count * nodeH + (count - 1) * rowGap
    }
    val maxColH = colHeights.maxOrNull() ?: 0f

    val gNodes = ArrayList<GraphNode>(subNodes.size)
    val map = HashMap<String, GraphNode>(subNodes.size)
    for (ci in 0 until colCount) {
        val col = columns[ci]
        val startY = pad + (maxColH - colHeights[ci]) / 2f
        val x = pad + ci * (nodeW + colGap)
        col.forEachIndexed { i, n ->
            val gn = GraphNode(n, x, startY + i * (nodeH + rowGap), nodeW, nodeH)
            gNodes.add(gn)
            map[n.id] = gn
        }
    }
    val edges = ArrayList<GraphEdge>()
    for ((fromId, toId) in edgesPairs) {
        val from = map[fromId] ?: continue
        val to = map[toId] ?: continue
        edges.add(GraphEdge(from, to, makeEdgePath(from, to, d)))
    }
    val width = pad * 2 + colCount * nodeW + (colCount - 1) * colGap
    val height = pad * 2 + maxColH
    return DrawableGraph(gNodes, edges, max(width, 1f), max(height, 1f), targetId = targetId)
}

/**
 * 可平移、可缩放的星图画布。
 * 单指拖动平移，双指捏合缩放；不再提供重置视角，统一记住上次的平移缩放。
 * 点节点打开详情；「只看ta」时顶部出现回到全图胶囊。
 */
@Composable
fun StarGraphCanvas(
    graph: DrawableGraph,
    moduleBaseNodes: List<KnowledgeNode>,
    viewKey: String,
    focusTarget: KnowledgeNode?,
    prereqGraph: PrerequisiteGraph,
    categoryIndex: Map<String, Int>,
    store: ProgressStore,
    now: Long,
    recommendId: String?,
    viewStore: ViewportStore,
    onOpenNode: (KnowledgeNode) -> Unit,
    onExitFocus: () -> Unit,
    eyeHidden: Boolean,
    onToggleEye: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 2048)
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()

    var moduleMode by remember(viewKey) { mutableStateOf(false) }
    // 模块图只在真正切到模块模式时才构建，启动时不白算
    val moduleGraph = remember(moduleMode, moduleBaseNodes, density) {
        if (moduleMode) buildModuleGraph(moduleBaseNodes, density)
        else DrawableGraph(emptyList(), emptyList(), 1f, 1f)
    }
    val activeGraph = if (moduleMode) moduleGraph else graph
    val effectiveViewKey = "$viewKey:${if (moduleMode) "module" else "net"}"
    var scale by remember(effectiveViewKey) { mutableFloatStateOf(1f) }
    var offset by remember(effectiveViewKey) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var restored by remember(effectiveViewKey) { mutableStateOf(false) }
    var selectedNodeId by remember(effectiveViewKey) { mutableStateOf<String?>(null) }
    val selectedAncestors = remember(selectedNodeId, prereqGraph) {
        selectedNodeId?.let { prereqGraph.ancestors(it) } ?: emptySet()
    }
    // 时间成本只在节点可见且缩放够大时按需计算并缓存，且不依赖 now（点亮/变暗都算已学）
    val timeCostCache = remember(activeGraph, prereqGraph, store.records, store.fogged, store.groupDiag) {
        HashMap<String, Int>()
    }
    val focusTimeCost = remember(focusTarget?.id, prereqGraph, store.records, store.fogged, store.groupDiag, now) {
        focusTarget?.let { prereqGraph.timeCost(it.id, store, now) }
    }

    fun fitToView() {
        if (viewport.width == 0 || viewport.height == 0) return
        val s = (min(viewport.width / activeGraph.width, viewport.height / activeGraph.height) * 0.92f)
            .coerceIn(0.12f, 1.6f)
        val ox = (viewport.width - activeGraph.width * s) / 2f
        val oy = (viewport.height - activeGraph.height * s) / 2f
        scale = s
        offset = Offset(ox, oy)
    }

    fun animateTo(targetScale: Float, targetOffset: Offset) {
        scope.launch {
            val s0 = scale
            val o0 = offset
            val progress = Animatable(0f)
            progress.animateTo(1f, tween(320, easing = QEase.emphasized)) {
                val t = value
                scale = s0 + (targetScale - s0) * t
                offset = Offset(o0.x + (targetOffset.x - o0.x) * t, o0.y + (targetOffset.y - o0.y) * t)
            }
        }
    }

    fun resetToOverview() {
        if (viewport.width == 0 || viewport.height == 0) return
        val s = (min(viewport.width / activeGraph.width, viewport.height / activeGraph.height) * 0.92f)
            .coerceIn(0.12f, 1.6f)
        val ox = (viewport.width - activeGraph.width * s) / 2f
        val oy = (viewport.height - activeGraph.height * s) / 2f
        animateTo(s, Offset(ox, oy))
    }

    fun zoomBy(factor: Float) {
        if (viewport.width == 0 || viewport.height == 0) return
        val targetScale = (scale * factor).coerceIn(0.08f, 3.6f)
        val k = targetScale / scale
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        animateTo(targetScale, center + (offset - center) * k)
    }

    LaunchedEffect(effectiveViewKey, viewport, activeGraph) {
        if (!restored && viewport.width > 0 && viewport.height > 0) {
            val saved = viewStore.viewportOf(effectiveViewKey)
            if (saved != null && saved.scale > 0.05f) {
                scale = saved.scale.coerceIn(0.08f, 4f)
                offset = Offset(saved.x, saved.y)
            } else if (focusTarget != null || moduleMode) {
                fitToView()
            } else {
                // 第一次进入：定位到推荐/第一个未完成节点附近；之后都恢复上次视角
                val target = recommendId?.let { activeGraph.nodeById[it] } ?: activeGraph.nodes.firstOrNull()
                if (target != null) {
                    val s = 0.95f
                    scale = s
                    offset = Offset(
                        viewport.width / 2f - (target.x + target.w / 2f) * s,
                        viewport.height / 2f - (target.y + target.h / 2f) * s,
                    )
                } else {
                    fitToView()
                }
            }
            restored = true
        }
    }

    fun saveCurrentViewport() {
        if (restored) {
            viewStore.saveViewport(effectiveViewKey, scale, offset.x, offset.y)
        }
    }

    LaunchedEffect(effectiveViewKey, scale, offset, restored) {
        if (!restored) return@LaunchedEffect
        delay(120)
        saveCurrentViewport()
    }

    // 切学科 / 切布局 / 切标签 / 退到后台时立刻落盘，避免防抖还没跑完就丢掉视角
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(effectiveViewKey, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) saveCurrentViewport()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveCurrentViewport()
        }
    }

    Box(modifier.fillMaxSize().clipToBounds()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewport = it }
                .pointerInput(effectiveViewKey, activeGraph) {
                    detectTapGestures { pos ->
                        val wx = (pos.x - offset.x) / scale
                        val wy = (pos.y - offset.y) / scale
                        val hit = activeGraph.nodes.asReversed().firstOrNull { gn ->
                            wx >= gn.x && wx <= gn.x + gn.w && wy >= gn.y && wy <= gn.y + gn.h
                        }
                        if (hit != null) {
                            if (selectedNodeId == hit.node.id) {
                                onOpenNode(hit.node)
                            } else {
                                selectedNodeId = hit.node.id
                            }
                        } else {
                            selectedNodeId = null
                        }
                    }
                }
                .pointerInput(effectiveViewKey, activeGraph) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(0.08f, 3.6f)
                        val k = newScale / scale
                        offset = centroid + (offset - centroid) * k + pan
                        scale = newScale
                    }
                }
        ) {
            val s = scale
            val ox = offset.x
            val oy = offset.y
            val vLeft = -ox / s
            val vTop = -oy / s
            val vRight = (size.width - ox) / s
            val vBottom = (size.height - oy) / s
            val showText = s >= 0.42f
            val showSub = s >= 0.72f
            val d = density
            val edgeColor = c.inkFaint.copy(alpha = if (c.dark) 0.22f else 0.20f)
            val focusColor = c.warning.copy(alpha = 0.72f)

            // 节点卡片：亮 = 主题色星海，雾 = 中性暗卡 + 章节色签
            val drawCard: DrawScope.(GraphNode) -> Unit = cardDraw@{ gn ->
                val node = gn.node
                val st = store.stateOf(node, now)
                val readiness = prereqGraph.readiness(node.id, store, now)
                val hue = GraphPalette.categoryColor(categoryIndex, node.subject, node.category, c.dark)
                val isTarget = focusTarget?.id == node.id
                val isRec = node.id == recommendId
                val readyUnlit = readiness.isReady && st != StarState.Lit && st != StarState.Dim
                val emphasize = isTarget || isRec
                val corner = CornerRadius(10f * d, 10f * d)

                val fill: Color = when (st) {
                    StarState.Lit -> GraphPalette.litFill(c.primary)
                    StarState.Dim -> GraphPalette.dimFill(c.surfaceLow, c.primary)
                    else -> GraphPalette.fogFill(c.surfaceLow, hue)
                }
                val textColor: Color = when (st) {
                    StarState.Lit, StarState.Dim -> contrastOn(fill)
                    else -> c.ink.copy(alpha = 0.60f)
                }

                when (st) {
                    StarState.Lit -> {
                        // 静态光感：三层柔光晕（相邻点亮星叠成星云）+ 星体渐变
                        drawRoundRect(
                            color = c.primary.copy(alpha = 0.05f),
                            topLeft = Offset(gn.x - 14f * d, gn.y - 14f * d),
                            size = Size(gn.w + 28f * d, gn.h + 28f * d),
                            cornerRadius = CornerRadius(24f * d, 24f * d),
                        )
                        drawRoundRect(
                            color = c.primary.copy(alpha = 0.10f),
                            topLeft = Offset(gn.x - 7f * d, gn.y - 7f * d),
                            size = Size(gn.w + 14f * d, gn.h + 14f * d),
                            cornerRadius = CornerRadius(17f * d, 17f * d),
                        )
                        drawRoundRect(
                            color = c.primary.copy(alpha = 0.20f),
                            topLeft = Offset(gn.x - 2.5f * d, gn.y - 2.5f * d),
                            size = Size(gn.w + 5f * d, gn.h + 5f * d),
                            cornerRadius = CornerRadius(12.5f * d, 12.5f * d),
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(c.primary, mix(c.primary, c.bg, 0.16f)),
                                startY = gn.y,
                                endY = gn.y + gn.h,
                            ),
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                        )
                    }
                    StarState.Dim -> {
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = c.warning,
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                            style = Stroke(
                                width = 1.6f * d,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * d, 4f * d)),
                            ),
                        )
                    }
                    else -> {
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = hue.copy(alpha = GraphPalette.fogStrokeAlpha(readiness.ratio)),
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                            style = Stroke(width = 1.2f * d),
                        )
                        drawRoundRect(
                            color = hue.copy(alpha = 0.85f),
                            topLeft = Offset(gn.x + 5f * d, gn.y + (gn.h - 16f * d) / 2f),
                            size = Size(3.5f * d, 16f * d),
                            cornerRadius = CornerRadius(1.75f * d, 1.75f * d),
                        )
                    }
                }

                if (st == StarState.Lit) {
                    drawPath(
                        fourStarPath(gn.x + gn.w - 13.5f * d, gn.y + 13.5f * d, 6.5f * d),
                        color = contrastOn(fill).copy(alpha = 0.85f),
                    )
                }

                if (emphasize) {
                    drawRoundRect(
                        color = c.warning.copy(alpha = 0.20f),
                        topLeft = Offset(gn.x - 4f * d, gn.y - 4f * d),
                        size = Size(gn.w + 8f * d, gn.h + 8f * d),
                        cornerRadius = CornerRadius(14f * d, 14f * d),
                        style = Stroke(width = 3f * d),
                    )
                    drawRoundRect(
                        color = c.warning,
                        topLeft = Offset(gn.x, gn.y),
                        size = Size(gn.w, gn.h),
                        cornerRadius = corner,
                        style = Stroke(width = if (isRec || isTarget) 2.4f * d else 2.0f * d),
                    )
                }

                if (showText) {
                    val textX = gn.x + (if (st == StarState.Lit) 11f * d else 14f * d)
                    val maxW = (gn.w - (if (st == StarState.Lit) 30f * d else 22f * d))
                        .toInt().coerceAtLeast(1)
                    val titleLayout = textMeasurer.measure(
                        AnnotatedString(node.name),
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxW),
                    )
                    if (showSub) {
                        val timeText = formatDurationShort(
                            timeCostCache.getOrPut(node.id) {
                                prereqGraph.timeCost(node.id, store, now).totalSec
                            }
                        )
                        val subText = when {
                            st == StarState.Lit -> "已点亮"
                            st == StarState.Dim -> "待复习"
                            readiness.total == 0 -> if (timeText.isNotEmpty()) "无前置 · $timeText" else "无前置 · 可学"
                            readiness.isReady -> if (timeText.isNotEmpty()) "前置齐 · $timeText" else "前置齐 · 可学"
                            else -> "前置 ${readiness.ready}/${readiness.total}" + if (timeText.isNotEmpty()) " · $timeText" else ""
                        }
                        val subAlpha = textColor.alpha * when {
                            st == StarState.Lit -> 0.88f
                            readyUnlit -> 0.95f
                            else -> 0.72f
                        }
                        val subLayout = textMeasurer.measure(
                            AnnotatedString(subText),
                            style = TextStyle(
                                fontSize = 10.sp,
                                fontWeight = if (readyUnlit) FontWeight.SemiBold else FontWeight.Normal,
                                color = textColor.copy(alpha = subAlpha),
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = maxW),
                        )
                        drawText(titleLayout, topLeft = Offset(textX, gn.y + gn.h * 0.14f))
                        drawText(subLayout, topLeft = Offset(textX, gn.y + gn.h * 0.52f))
                    } else {
                        drawText(
                            titleLayout,
                            topLeft = Offset(
                                gn.x + (gn.w - titleLayout.size.width) / 2f,
                                gn.y + (gn.h - titleLayout.size.height) / 2f,
                            ),
                        )
                    }
                }
            }


            withTransform({
                translate(ox, oy)
                scale(s, s, pivot = Offset.Zero)
            }) {
                // 模块模式的分组框与标题：章节色在这张视图里是主角
                for (sec in activeGraph.sections) {
                    if (sec.x + sec.w < vLeft || sec.x > vRight || sec.y + sec.h < vTop || sec.y > vBottom) continue
                    val corner = CornerRadius(20f * d, 20f * d)
                    val secNode = sec.nodeIds.firstOrNull()?.let { activeGraph.nodeById[it]?.node }
                    val secHue = if (secNode != null) {
                        GraphPalette.categoryColor(categoryIndex, secNode.subject, secNode.category, c.dark)
                    } else c.primary
                    drawRoundRect(
                        color = secHue.copy(alpha = if (c.dark) 0.05f else 0.04f),
                        topLeft = Offset(sec.x, sec.y),
                        size = Size(sec.w, sec.h),
                        cornerRadius = corner,
                    )
                    drawRoundRect(
                        color = c.lineSoft,
                        topLeft = Offset(sec.x, sec.y),
                        size = Size(sec.w, sec.h),
                        cornerRadius = corner,
                        style = Stroke(width = 1.2f * d),
                    )
                    if (s >= 0.2f) {
                        val lit = sec.nodeIds.count { id ->
                            val n = prereqGraph.node(id)
                            if (n == null) false else {
                                val st = store.stateOf(n, now)
                                st == StarState.Lit || st == StarState.Dim
                            }
                        }
                        val progText = "$lit/${sec.nodeIds.size}"
                        val progLayout = textMeasurer.measure(
                            AnnotatedString(progText),
                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = c.inkFaint),
                            maxLines = 1,
                        )
                        val titleMaxW = (sec.w - 44f * d - progLayout.size.width - 12f * d)
                            .toInt().coerceAtLeast(1)
                        val titleLayout = textMeasurer.measure(
                            AnnotatedString("${sec.index + 1}  ${sec.title}"),
                            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.ink),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = titleMaxW),
                        )
                        drawRoundRect(
                            color = secHue,
                            topLeft = Offset(sec.x + 16f * d, sec.y + 17f * d),
                            size = Size(4f * d, 15f * d),
                            cornerRadius = CornerRadius(2f * d, 2f * d),
                        )
                        drawText(titleLayout, topLeft = Offset(sec.x + 26f * d, sec.y + 14f * d))
                        drawText(
                            progLayout,
                            topLeft = Offset(sec.x + sec.w - 16f * d - progLayout.size.width, sec.y + 16f * d),
                        )
                    }
                }

                // 连线：点亮之间的边连成星座骨架，黑雾里的边退到几乎看不见
                val selectedId = selectedNodeId
                val edgeFaint = c.inkFaint.copy(alpha = if (c.dark) 0.12f else 0.10f)
                val edgeSoft = c.inkFaint.copy(alpha = if (c.dark) 0.15f else 0.13f)
                for (e in activeGraph.edges) {
                    val onPath = selectedId != null && !e.structural && (
                        e.to.node.id == selectedId ||
                            (e.from.node.id in selectedAncestors &&
                                (e.to.node.id in selectedAncestors || e.to.node.id == selectedId))
                        )
                    val highlight = !e.structural && !onPath &&
                        ((focusTarget != null && e.to.node.id == focusTarget.id) || e.to.node.id == recommendId)
                    val fromSt = store.stateOf(e.from.node, now)
                    val toSt = store.stateOf(e.to.node, now)
                    val fromLit = fromSt == StarState.Lit || fromSt == StarState.Dim
                    val toLit = toSt == StarState.Lit || toSt == StarState.Dim
                    val bothLit = !e.structural && fromLit && toLit
                    val color = when {
                        onPath -> c.primary.copy(alpha = 0.95f)
                        highlight -> focusColor
                        e.structural -> edgeSoft
                        bothLit -> c.primary.copy(alpha = if (c.dark) 0.42f else 0.36f)
                        fromLit || toLit -> edgeColor
                        else -> edgeFaint
                    }
                    val strokeW = when {
                        onPath -> 2.4f * d
                        highlight -> 2.0f * d
                        bothLit -> 1.6f * d
                        else -> 1.2f * d
                    }
                    drawPath(e.path, color = color, style = Stroke(width = strokeW, cap = StrokeCap.Round))
                    if (!e.structural) {
                        val tipX = e.to.x - 1f * d
                        val tipY = e.to.y + e.to.h / 2f
                        val baseX = e.to.x - 8f * d
                        val arrow = Path().apply {
                            moveTo(tipX, tipY)
                            lineTo(baseX, tipY - 4.5f * d)
                            lineTo(baseX, tipY + 4.5f * d)
                            close()
                        }
                        drawPath(arrow, color = color)
                    }
                }

                for (gn in activeGraph.nodes) {
                    if (gn.x + gn.w < vLeft || gn.x > vRight || gn.y + gn.h < vTop || gn.y > vBottom) continue
                    drawCard(gn)
                }
            }

            // 选中聚焦：全图压暗成幕，只把目标与祖先路径重新打到幕上
            val spotlightId = selectedNodeId
            if (spotlightId != null && activeGraph.nodeById[spotlightId] != null) {
                drawRect(color = c.bg.copy(alpha = if (c.dark) 0.62f else 0.70f))
                withTransform({
                    translate(ox, oy)
                    scale(s, s, pivot = Offset.Zero)
                }) {
                    for (e in activeGraph.edges) {
                        if (e.structural) continue
                        val onPath = e.to.node.id == spotlightId || (
                            e.from.node.id in selectedAncestors &&
                                (e.to.node.id in selectedAncestors || e.to.node.id == spotlightId)
                            )
                        if (!onPath) continue
                        drawPath(
                            e.path,
                            color = c.primary.copy(alpha = 0.95f),
                            style = Stroke(width = 2.6f * d, cap = StrokeCap.Round),
                        )
                    }
                    for (gn in activeGraph.nodes) {
                        val id = gn.node.id
                        val isSel = id == spotlightId
                        val isAnc = id in selectedAncestors
                        if (!isSel && !isAnc) continue
                        if (gn.x + gn.w < vLeft || gn.x > vRight || gn.y + gn.h < vTop || gn.y > vBottom) continue
                        drawCard(gn)
                        if (isSel) {
                            drawRoundRect(
                                color = c.ink,
                                topLeft = Offset(gn.x - 4f * d, gn.y - 4f * d),
                                size = Size(gn.w + 8f * d, gn.h + 8f * d),
                                cornerRadius = CornerRadius(14f * d, 14f * d),
                                style = Stroke(width = 2.4f * d),
                            )
                        } else {
                            drawRoundRect(
                                color = c.ink.copy(alpha = 0.55f),
                                topLeft = Offset(gn.x - 3f * d, gn.y - 3f * d),
                                size = Size(gn.w + 6f * d, gn.h + 6f * d),
                                cornerRadius = CornerRadius(13f * d, 13f * d),
                                style = Stroke(width = 1.6f * d),
                            )
                        }
                    }
                }
            }
        }

        if (focusTarget != null) {
            Panel(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .fillMaxWidth(),
                padding = 8.dp,
                color = c.surface.copy(alpha = 0.94f),
                radius = 12.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "只看ta · ${focusTarget.name}",
                            style = QType.label,
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val ftc = focusTimeCost
                        val fstate = store.stateOf(focusTarget, now)
                        val focusTimeText = when {
                            ftc == null -> ""
                            fstate == StarState.Lit || fstate == StarState.Dim ->
                                "本节约 ${formatDurationZh(ftc.ownSec)}"
                            ftc.remainingPrereqCount == 0 ->
                                "本节约 ${formatDurationZh(ftc.ownSec)}（前置已齐）"
                            else -> "学完剩余前置 + 本节预计约 ${formatDurationZh(ftc.totalSec)}"
                        }
                        if (focusTimeText.isNotBlank()) {
                            Text(
                                focusTimeText,
                                style = QType.monoSmall,
                                color = c.inkFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    QButton(
                        text = "回到全图",
                        onClick = onExitFocus,
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.arrowLeft,
                    )
                }
            }
        }

        if (!eyeHidden) {
            Panel(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 132.dp),
                padding = 10.dp,
                color = c.surface.copy(alpha = 0.92f),
                radius = 10.dp,
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("状态", style = QType.monoSmall, color = c.inkFaint)
                        Spacer(Modifier.width(6.dp))
                        LegendItem(c.primary, "已点亮")
                        Spacer(Modifier.width(8.dp))
                        LegendItem(c.warning.copy(alpha = 0.20f), "现在适合学", ring = c.warning)
                        Spacer(Modifier.width(8.dp))
                        LegendItem(GraphPalette.dimFill(c.surfaceLow, c.primary), "待复习", ring = c.warning)
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("章节描边", style = QType.monoSmall, color = c.inkFaint)
                        Spacer(Modifier.width(6.dp))
                        val sampleHue = GraphPalette.categoryColor(0, c.dark)
                        repeat(4) { i ->
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .border(
                                        1.2.dp,
                                        sampleHue.copy(alpha = GraphPalette.fogStrokeAlpha(i / 3f)),
                                        RoundedCornerShape(3.dp),
                                    ),
                            )
                            if (i < 3) Spacer(Modifier.width(2.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("淡 → 浓 · 前置就绪度", style = QType.monoSmall, color = c.inkFaint)
                    }
                    Spacer(Modifier.height(5.dp))
                    Text("点节点聚焦路径，再点看详情 · 长按复位切模块", style = QType.monoSmall, color = c.inkFaint)
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            VirtualJoystick(
                onMove = { nx, ny ->
                    val step = 6.5f * density * viewStore.joystickSpeed
                    offset = Offset(offset.x - nx * step, offset.y - ny * step)
                },
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QIconButton(
                    icon = QIcons.plus,
                    onClick = { zoomBy(1.25f) },
                    filled = true,
                    contentDescription = "放大",
                )
                QIconButton(
                    icon = QIcons.minus,
                    onClick = { zoomBy(0.8f) },
                    filled = true,
                    contentDescription = "缩小",
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIconButton(
                icon = if (moduleMode) QIcons.layers else QIcons.grid,
                onClick = { resetToOverview() },
                onLongClick = { moduleMode = !moduleMode },
                filled = true,
                tint = if (moduleMode) c.warning else c.primary,
                contentDescription = if (moduleMode) "回到全貌（模块模式，长按切回前提网络）" else "回到全貌（长按切换模块模式）",
            )
            QIconButton(
                icon = if (eyeHidden) QIcons.eyeOff else QIcons.eye,
                onClick = onToggleEye,
                filled = true,
                tint = if (eyeHidden) c.primary else c.ink,
                contentDescription = if (eyeHidden) "显示顶部信息" else "隐藏顶部信息",
            )
        }
    }
}

/** 左下角方向盘：按住拖动持续平移画布，速度由设置里的倍率决定 */
@Composable
private fun VirtualJoystick(
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    val density = LocalDensity.current
    val baseDp = 108.dp
    val knobDp = 42.dp
    val maxRadius = with(density) { (baseDp - knobDp).toPx() / 2f }
    var knob by remember { mutableStateOf(Offset.Zero) }
    var active by remember { mutableStateOf(false) }
    var baseSize by remember { mutableStateOf(IntSize.Zero) }
    val currentOnMove by rememberUpdatedState(onMove)

    fun clamp(v: Offset): Offset {
        val len = v.getDistance()
        return if (len <= maxRadius || len == 0f) v else v * (maxRadius / len)
    }

    LaunchedEffect(active) {
        while (active) {
            withFrameNanos { }
            val k = knob
            if (k.getDistance() > maxRadius * 0.08f) {
                currentOnMove(
                    (k.x / maxRadius).coerceIn(-1f, 1f),
                    (k.y / maxRadius).coerceIn(-1f, 1f),
                )
            }
        }
    }

    Box(
        modifier = modifier
            .size(baseDp)
            .onSizeChanged { baseSize = it }
            .clip(CircleShape)
            .background(c.surface.copy(alpha = 0.88f))
            .border(1.dp, c.line, CircleShape)
            .pointerInput(maxRadius) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val center = Offset(baseSize.width / 2f, baseSize.height / 2f)
                        knob = clamp(pos - center)
                        active = true
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        knob = clamp(knob + drag)
                    },
                    onDragEnd = {
                        knob = Offset.Zero
                        active = false
                    },
                    onDragCancel = {
                        knob = Offset.Zero
                        active = false
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.width * 0.37f
            val a = 4.dp.toPx()
            val color = c.inkFaint.copy(alpha = 0.5f)
            drawPath(
                Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx - a, cy - r + a * 1.5f)
                    lineTo(cx + a, cy - r + a * 1.5f)
                    close()
                },
                color,
            )
            drawPath(
                Path().apply {
                    moveTo(cx, cy + r)
                    lineTo(cx - a, cy + r - a * 1.5f)
                    lineTo(cx + a, cy + r - a * 1.5f)
                    close()
                },
                color,
            )
            drawPath(
                Path().apply {
                    moveTo(cx - r, cy)
                    lineTo(cx - r + a * 1.5f, cy - a)
                    lineTo(cx - r + a * 1.5f, cy + a)
                    close()
                },
                color,
            )
            drawPath(
                Path().apply {
                    moveTo(cx + r, cy)
                    lineTo(cx + r - a * 1.5f, cy - a)
                    lineTo(cx + r - a * 1.5f, cy + a)
                    close()
                },
                color,
            )
        }
        Box(
            Modifier
                .size(knobDp)
                .graphicsLayer {
                    translationX = knob.x
                    translationY = knob.y
                }
                .clip(CircleShape)
                .background(if (active) c.primary else c.primary.copy(alpha = 0.84f))
                .border(2.dp, c.surface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(c.onPrimary.copy(alpha = 0.55f)),
            )
        }
    }
}
