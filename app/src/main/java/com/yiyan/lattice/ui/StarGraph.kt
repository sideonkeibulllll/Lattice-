package com.yiyan.lattice.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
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
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeGroup
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.buildGroups
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QEase
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.min

private const val MAX_ROWS = 4

/** 画布上的一个知识节点块（坐标单位为像素） */
data class GraphNode(
    val node: KnowledgeNode,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
)

/** 一条连线：trunk = 主干，branch = 分支 */
data class GraphEdge(val path: Path, val trunk: Boolean)

/** 一个分区（章节 / 专题） */
data class GraphCluster(
    val group: NodeGroup,
    val index: Int,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val titleRect: Rect,
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
)

/** 一个学科的知识网络画布 */
data class SubjectGraph(
    val clusters: List<GraphCluster>,
    val width: Float,
    val height: Float,
)

/**
 * 把学科的节点排成「分区 + 节点块 + 连线」的知识网络。
 * 每个分组一个分区：主干横向串起每列第一个节点，其余节点作为分支挂在主干下。
 * 单列（≤4 个节点）时纵向串成一条链。
 */
fun buildSubjectGraph(nodes: List<KnowledgeNode>, subject: String, d: Float): SubjectGraph {
    val groups = buildGroups(nodes, subject)
    val nodeW = 132f * d
    val nodeH = 40f * d
    val colGap = 34f * d
    val rowGap = 14f * d
    val padH = 16f * d
    val padTop = 54f * d
    val padBottom = 18f * d
    val clusterGap = 44f * d
    val maxRowWidth = 1360f * d
    val titleH = 34f * d

    var cursorX = 0f
    var cursorY = 0f
    var rowH = 0f
    var maxW = 0f
    val clusters = ArrayList<GraphCluster>(groups.size)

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

    groups.forEachIndexed { gi, g ->
        val n = g.nodes.size
        val cols = if (n <= MAX_ROWS) 1 else ceil(n / MAX_ROWS.toFloat()).toInt()
        val rowsUsed = if (n <= MAX_ROWS) n else MAX_ROWS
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
            val col = i / MAX_ROWS
            val row = i % MAX_ROWS
            gNodes.add(
                GraphNode(
                    node = g.nodes[i],
                    x = cx + padH + col * (nodeW + colGap),
                    y = cy + padTop + row * (nodeH + rowGap),
                    w = nodeW,
                    h = nodeH,
                )
            )
        }

        val edges = ArrayList<GraphEdge>()
        if (cols == 1) {
            for (i in 0 until n - 1) {
                edges.add(GraphEdge(branchPath(gNodes[i], gNodes[i + 1]), trunk = true))
            }
        } else {
            for (col in 0 until cols - 1) {
                edges.add(GraphEdge(trunkPath(gNodes[col * MAX_ROWS], gNodes[(col + 1) * MAX_ROWS]), trunk = true))
            }
            for (col in 0 until cols) {
                val trunkIdx = col * MAX_ROWS
                if (trunkIdx >= n) continue
                for (row in 1 until MAX_ROWS) {
                    val idx = col * MAX_ROWS + row
                    if (idx >= n) break
                    edges.add(GraphEdge(branchPath(gNodes[trunkIdx], gNodes[idx]), trunk = false))
                }
            }
        }

        clusters.add(
            GraphCluster(
                group = g,
                index = gi,
                x = cx,
                y = cy,
                w = cw,
                h = ch,
                titleRect = Rect(cx + padH, cy + 10f * d, cx + cw - padH, cy + 10f * d + titleH),
                nodes = gNodes,
                edges = edges,
            )
        )
        cursorX += cw + clusterGap
        maxW = maxOf(maxW, cx + cw)
        rowH = maxOf(rowH, ch)
    }
    val totalH = if (clusters.isEmpty()) 0f else cursorY + rowH
    return SubjectGraph(clusters, maxOf(maxW, 1f), maxOf(totalH, 1f))
}

/**
 * 可平移、可缩放的星图画布。
 * 单指拖动平移，双指捏合缩放，双击或点右下角按钮回到全貌，
 * 点节点打开详情，点分区标题聚焦到该分区。
 */
@Composable
fun StarGraphCanvas(
    graph: SubjectGraph,
    store: ProgressStore,
    now: Long,
    recommendId: String?,
    onOpenNode: (KnowledgeNode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 2048)
    val scope = rememberCoroutineScope()

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var didInit by remember(graph) { mutableStateOf(false) }

    fun animateTo(targetScale: Float, targetOffset: Offset) {
        scope.launch {
            val s0 = scale
            val o0 = offset
            val progress = Animatable(0f)
            progress.animateTo(1f, tween(420, easing = QEase.emphasized)) {
                val t = value
                scale = s0 + (targetScale - s0) * t
                offset = Offset(o0.x + (targetOffset.x - o0.x) * t, o0.y + (targetOffset.y - o0.y) * t)
            }
        }
    }

    fun fit(animate: Boolean) {
        if (viewport.width == 0 || viewport.height == 0) return
        val s = (min(viewport.width / graph.width, viewport.height / graph.height) * 0.94f).coerceIn(0.10f, 1.2f)
        val ox = (viewport.width - graph.width * s) / 2f
        val oy = (viewport.height - graph.height * s) / 2f
        if (animate) animateTo(s, Offset(ox, oy)) else {
            scale = s
            offset = Offset(ox, oy)
        }
    }

    fun focusCluster(cl: GraphCluster) {
        if (viewport.width == 0 || viewport.height == 0) return
        val ts = (min(viewport.width / cl.w, viewport.height / cl.h) * 0.72f).coerceIn(0.35f, 2.4f)
        val cx = cl.x + cl.w / 2f
        val cy = cl.y + cl.h / 2f
        animateTo(ts, Offset(viewport.width / 2f - cx * ts, viewport.height / 2f - cy * ts))
    }

    LaunchedEffect(viewport, graph) {
        if (!didInit && viewport.width > 0 && viewport.height > 0) {
            // 第一次打开先聚焦到推荐节点所在的分区（没有推荐就聚焦第一个分区），
            // 让节点和连线清晰可见；想看全貌双击或点右下角按钮。
            val target = graph.clusters.firstOrNull { cl -> cl.nodes.any { it.node.id == recommendId } }
                ?: graph.clusters.firstOrNull()
            if (target != null) {
                val ts = (min(viewport.width / target.w, viewport.height / target.h) * 0.82f).coerceIn(0.35f, 2.4f)
                val cx = target.x + target.w / 2f
                val cy = target.y + target.h / 2f
                scale = ts
                offset = Offset(viewport.width / 2f - cx * ts, viewport.height / 2f - cy * ts)
            } else {
                fit(false)
            }
            didInit = true
        }
    }

    Box(modifier.fillMaxSize().clipToBounds()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewport = it }
                .pointerInput(graph) {
                    detectTapGestures(
                        onTap = { pos ->
                            val cx = (pos.x - offset.x) / scale
                            val cy = (pos.y - offset.y) / scale
                            var hit: KnowledgeNode? = null
                            for (cl in graph.clusters) {
                                if (cx < cl.x || cx > cl.x + cl.w || cy < cl.y || cy > cl.y + cl.h) continue
                                for (gn in cl.nodes.asReversed()) {
                                    if (cx >= gn.x && cx <= gn.x + gn.w && cy >= gn.y && cy <= gn.y + gn.h) {
                                        hit = gn.node
                                        break
                                    }
                                }
                                if (hit != null) break
                            }
                            if (hit != null) {
                                onOpenNode(hit)
                            } else {
                                for (cl in graph.clusters) {
                                    if (cl.titleRect.contains(Offset(cx, cy))) {
                                        focusCluster(cl)
                                        break
                                    }
                                }
                            }
                        },
                        onDoubleTap = { fit(true) },
                    )
                }
                .pointerInput(graph) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(0.10f, 3.2f)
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
            val d = density

            withTransform({
                translate(ox, oy)
                scale(s, s, pivot = Offset.Zero)
            }) {
                for (cl in graph.clusters) {
                    if (cl.x + cl.w < vLeft || cl.x > vRight || cl.y + cl.h < vTop || cl.y > vBottom) continue

                    // 分区背景 + 描边
                    val clusterCorner = CornerRadius(20f * d, 20f * d)
                    drawRoundRect(
                        color = c.primary.copy(alpha = if (c.dark) 0.055f else 0.04f),
                        topLeft = Offset(cl.x, cl.y),
                        size = Size(cl.w, cl.h),
                        cornerRadius = clusterCorner,
                    )
                    drawRoundRect(
                        color = c.lineSoft,
                        topLeft = Offset(cl.x, cl.y),
                        size = Size(cl.w, cl.h),
                        cornerRadius = clusterCorner,
                        style = Stroke(width = 1.2f * d),
                    )

                    // 标题
                    val lit = cl.nodes.count {
                        val st = store.stateOf(it.node, now)
                        st == StarState.Lit || st == StarState.Dim
                    }
                    val progText = "$lit/${cl.nodes.size}"
                    val progLayout = textMeasurer.measure(
                        AnnotatedString(progText),
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.inkFaint),
                        maxLines = 1,
                    )
                    val titleMaxW = (cl.w - 32f * d - progLayout.size.width - 12f * d).toInt().coerceAtLeast(1)
                    val titleLayout = textMeasurer.measure(
                        AnnotatedString("${cl.index + 1}  ${cl.group.category}"),
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = titleMaxW),
                    )
                    drawText(titleLayout, topLeft = Offset(cl.x + 16f * d, cl.y + 14f * d))
                    drawText(
                        progLayout,
                        topLeft = Offset(cl.x + cl.w - 16f * d - progLayout.size.width, cl.y + 16f * d),
                    )

                    // 连线
                    for (e in cl.edges) {
                        drawPath(
                            path = e.path,
                            color = if (e.trunk) {
                                c.primary.copy(alpha = if (c.dark) 0.45f else 0.36f)
                            } else {
                                c.line
                            },
                            style = Stroke(width = (if (e.trunk) 2f else 1.4f) * d, cap = StrokeCap.Round),
                        )
                    }

                    // 节点
                    for (gn in cl.nodes) {
                        if (gn.x + gn.w < vLeft || gn.x > vRight || gn.y + gn.h < vTop || gn.y > vBottom) continue
                        val st = store.stateOf(gn.node, now)
                        val fill: Color = when (st) {
                            StarState.Unknown -> c.surfaceLow
                            StarState.Black -> c.inkFaint.copy(alpha = 0.18f)
                            StarState.Fog -> c.warningContainer
                            StarState.Lit -> c.primary
                            StarState.Dim -> c.container
                        }
                        val stroke: Color? = when (st) {
                            StarState.Unknown -> c.line
                            StarState.Black -> c.inkFaint.copy(alpha = 0.40f)
                            StarState.Fog -> c.warning.copy(alpha = 0.55f)
                            StarState.Lit -> null
                            StarState.Dim -> c.primary
                        }
                        val textColor: Color = when (st) {
                            StarState.Lit -> c.onPrimary
                            StarState.Black -> c.inkFaint
                            else -> c.ink
                        }
                        val corner = CornerRadius(11f * d, 11f * d)
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(gn.x, gn.y),
                            size = Size(gn.w, gn.h),
                            cornerRadius = corner,
                        )
                        if (stroke != null) {
                            drawRoundRect(
                                color = stroke,
                                topLeft = Offset(gn.x, gn.y),
                                size = Size(gn.w, gn.h),
                                cornerRadius = corner,
                                style = Stroke(width = 1.3f * d),
                            )
                        }
                        if (gn.node.id == recommendId) {
                            drawRoundRect(
                                color = c.primary,
                                topLeft = Offset(gn.x - 3f * d, gn.y - 3f * d),
                                size = Size(gn.w + 6f * d, gn.h + 6f * d),
                                cornerRadius = CornerRadius(13f * d, 13f * d),
                                style = Stroke(width = 2.2f * d),
                            )
                        }
                        if (showText) {
                            val tl = textMeasurer.measure(
                                AnnotatedString(gn.node.name),
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textColor),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = (gn.w - 16f * d).toInt().coerceAtLeast(1)),
                            )
                            drawText(
                                tl,
                                topLeft = Offset(
                                    gn.x + (gn.w - tl.size.width) / 2f,
                                    gn.y + (gn.h - tl.size.height) / 2f,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 左下角图例（Panel 内部是 Box，必须用 Column 才不会叠在一起）
        Panel(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 12.dp),
            padding = 10.dp,
            color = c.surface.copy(alpha = 0.92f),
            radius = 10.dp,
        ) {
            Column {
                WrapRow(h = 10.dp, v = 4.dp) {
                    LegendItem(c.inkFaint.copy(alpha = 0.18f), "黑域", ring = c.inkFaint.copy(alpha = 0.40f))
                    LegendItem(c.warningContainer, "微光", ring = c.warning.copy(alpha = 0.55f))
                    LegendItem(c.primary, "亮星")
                    LegendItem(c.container, "变暗", ring = c.primary)
                }
                Spacer(Modifier.height(5.dp))
                Text("拖动平移 · 双指缩放 · 点标题聚焦", style = QType.monoSmall, color = c.inkFaint)
            }
        }

        // 右下角适应屏幕
        QIconButton(
            icon = QIcons.grid,
            onClick = { fit(true) },
            filled = true,
            tint = c.primary,
            contentDescription = "回到全貌",
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 12.dp),
        )
    }
}
