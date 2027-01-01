package com.yiyan.lattice.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.TaskAnchor
import com.yiyan.lattice.data.TaskAnchorType
import com.yiyan.lattice.data.TaskNode
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.ViewportStore
import com.yiyan.lattice.data.parseBilibiliShare
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.math.roundToInt

private const val TASK_VIEW_KEY = "tasks"

private val TASK_COLOR_PALETTE = listOf(
    "#E57373", // 朱红
    "#F2A65A", // 橙
    "#E8C547", // 明黄
    "#6FBF73", // 翠绿
    "#4FB6C6", // 青
    "#5B8DEF", // 蓝
    "#9B7EDE", // 紫
    "#D97AA8", // 粉
)

private fun parseTaskColor(hex: String): Color? {
    if (hex.isBlank()) return null
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
}

/** 打开锚点链接：B 站链接优先唤起 B 站 App，失败回退系统浏览器 */
private fun openAnchorUrl(ctx: Context, url: String) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    val isBili = trimmed.contains("bilibili.com") || trimmed.contains("b23.tv")
    if (isBili) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                    setPackage("tv.danmaku.bili")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return
        } catch (_: Exception) {
            // 没装 B 站或链接不被识别，回退浏览器
        }
    }
    try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // 没有浏览器时静默忽略
    }
}

/**
 * 任务清单画布：临时任务节点独立存在，不进入学科星图。
 * 点「新建任务」创建；长按卡片不动进入编辑，长按拖动移动节点；
 * 一个任务节点可挂多个学科/视频锚点；锚点颜色默认跟随主节点，也可单独改色。
 */
@Composable
fun TaskCanvasScreen(
    nodes: List<KnowledgeNode>,
    store: ProgressStore,
    taskStore: TaskStore,
    viewStore: ViewportStore,
    now: Long,
    onOpenNode: (KnowledgeNode) -> Unit,
    bottomPadding: Dp,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val nodeById = remember(nodes) { nodes.associateBy { it.id } }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val savedViewport = remember { viewStore.viewportOf(TASK_VIEW_KEY) }
    var panOffset by remember { mutableStateOf(savedViewport?.let { Offset(it.x, it.y) } ?: Offset.Zero) }
    var scale by remember { mutableFloatStateOf(savedViewport?.scale?.coerceIn(0.35f, 2.2f) ?: 1f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var selectedTaskId by remember { mutableStateOf<String?>(null) }
    var selectedAnchorId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskNode?>(null) }
    var anchorEditTaskId by remember { mutableStateOf<String?>(null) }
    var anchorEdit by remember { mutableStateOf<TaskAnchor?>(null) }
    var pendingDelete by remember { mutableStateOf<TaskNode?>(null) }
    val tasks = taskStore.nodes

    fun fitAllTasks() {
        val list = taskStore.nodes
        if (list.isEmpty() || viewport.width == 0 || viewport.height == 0) return
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (t in list) {
            val w = if (t.anchors.isNotEmpty()) 316f else 164f
            val h = maxOf(96f, 30f + t.anchors.size * 46f)
            minX = minOf(minX, t.x)
            minY = minOf(minY, t.y)
            maxX = maxOf(maxX, t.x + w)
            maxY = maxOf(maxY, t.y + h)
        }
        val pad = 24f
        val wPx = (maxX - minX + pad * 2) * density
        val hPx = (maxY - minY + pad * 2) * density
        val newScale = minOf(viewport.width / wPx, viewport.height / hPx).coerceIn(0.35f, 1.4f)
        val cx = (minX + maxX) / 2f * density
        val cy = (minY + maxY) / 2f * density
        scale = newScale
        panOffset = Offset(viewport.width / 2f - cx * newScale, viewport.height / 2f - cy * newScale)
    }

    fun saveTaskViewport() {
        viewStore.saveViewport(TASK_VIEW_KEY, scale, panOffset.x, panOffset.y)
    }

    // 画布平移/缩放后防抖落盘，切页面或退后台时立刻保存
    LaunchedEffect(scale, panOffset) {
        delay(120)
        saveTaskViewport()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) saveTaskViewport()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveTaskViewport()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = statusTop + 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("任务清单", style = QType.h2, color = c.ink)
                Spacer(Modifier.height(2.dp))
                Text(
                    "临时画布 · 不占学科进度 · ${tasks.size} 个任务",
                    style = QType.small,
                    color = c.inkSoft,
                )
            }
            QButton(
                text = "自动排版",
                onClick = {
                    taskStore.autoLayout()
                    fitAllTasks()
                },
                variant = BtnVariant.Outlined,
                size = BtnSize.Sm,
                icon = QIcons.grid,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { viewport = it }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(0.35f, 2.2f)
                        val k = newScale / scale
                        panOffset = centroid + (panOffset - centroid) * k + pan
                        scale = newScale
                    }
                }
        ) {
            // 点阵背景
            Canvas(Modifier.fillMaxSize()) {
                val step = 32.dp.toPx() * scale
                if (step >= 8f) {
                    var x = panOffset.x % step
                    if (x > 0f) x -= step
                    while (x < size.width) {
                        var y = panOffset.y % step
                        if (y > 0f) y -= step
                        while (y < size.height) {
                            drawCircle(c.lineSoft, radius = 1.2.dp.toPx(), center = Offset(x, y))
                            y += step
                        }
                        x += step
                    }
                }
            }
            // 可平移/缩放的任务层
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = panOffset.x
                        translationY = panOffset.y
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
            ) {
                tasks.forEach { task ->
                    TaskNodeView(
                        task = task,
                        nodeById = nodeById,
                        selectedAnchorId = selectedAnchorId,
                        selected = selectedTaskId == task.id,
                        modifier = Modifier.offset {
                            IntOffset((task.x * density).roundToInt(), (task.y * density).roundToInt())
                        },
                        onTap = {
                            if (selectedTaskId == task.id) {
                                taskStore.nodeById(task.id)?.let {
                                    editingTask = it
                                    showEditor = true
                                }
                            } else {
                                selectedTaskId = task.id
                                selectedAnchorId = null
                            }
                        },
                        onAnchorTap = { anchor ->
                            if (selectedAnchorId == anchor.id) {
                                if (anchor.type == TaskAnchorType.Video) {
                                    openAnchorUrl(ctx, anchor.url)
                                } else {
                                    nodeById[anchor.nodeId]?.let { onOpenNode(it) }
                                }
                            } else {
                                selectedAnchorId = anchor.id
                                selectedTaskId = null
                            }
                        },
                        onAnchorLongPressEdit = { anchor ->
                            anchorEditTaskId = task.id
                            anchorEdit = anchor
                        },
                        onToggleTaskDone = { taskStore.toggleTaskDone(task.id) },
                        onToggleAnchorDone = { anchor -> taskStore.toggleAnchorDone(task.id, anchor.id) },
                        onLongPressEdit = {
                            taskStore.nodeById(task.id)?.let {
                                editingTask = it
                                showEditor = true
                            }
                        },
                        onDrag = { dx, dy -> taskStore.moveNodeBy(task.id, dx, dy) },
                        onDragEnd = { taskStore.save() },
                    )
                }
            }
            if (tasks.isEmpty()) {
                Panel(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    padding = 16.dp,
                    color = c.surface.copy(alpha = 0.92f),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有任务节点", style = QType.sub, color = c.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "点右下角新建任务，或在星图节点详情点书签图标加入清单；单击选中、再点打开，长按拖动、长按不动编辑。",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                    }
                }
            }
            QButton(
                text = "新建任务",
                onClick = {
                    editingTask = null
                    showEditor = true
                },
                variant = BtnVariant.Filled,
                size = BtnSize.Md,
                icon = QIcons.plus,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            )
        }
    }

    if (showEditor) {
        TaskEditorSheet(
            task = editingTask,
            nodes = nodes,
            onDismiss = {
                showEditor = false
                editingTask = null
            },
            onSave = { title, note, anchors, color, done ->
                val existing = editingTask
                if (existing == null) {
                    val vw = if (viewport.width > 0) viewport.width else 800
                    val vh = if (viewport.height > 0) viewport.height else 600
                    val baseX = (vw / 2f - panOffset.x) / scale / density - 82f
                    val baseY = (vh / 2f - panOffset.y) / scale / density - 28f
                    val cascade = (taskStore.nodes.size % 5) * 16f
                    val created = taskStore.addNode(
                        title = title,
                        note = note,
                        anchors = anchors,
                        color = color,
                        done = done,
                        dateKey = "",
                        x = baseX + cascade,
                        y = baseY + cascade,
                    )
                    selectedTaskId = created.id
                    selectedAnchorId = null
                } else {
                    taskStore.updateNode(
                        existing.copy(
                            title = title,
                            note = note,
                            anchors = anchors,
                            color = color,
                            done = done,
                        )
                    )
                }
                showEditor = false
                editingTask = null
            },
            onDelete = if (editingTask != null) {
                { editingTask?.let { pendingDelete = it } }
            } else {
                null
            },
        )
    }

    val anchorBeingEdited = anchorEdit
    val anchorParentTaskId = anchorEditTaskId
    if (anchorBeingEdited != null && anchorParentTaskId != null) {
        val parentTask = taskStore.nodeById(anchorParentTaskId)
        val isVideoAnchor = anchorBeingEdited.type == TaskAnchorType.Video
        val defaultLabel = if (isVideoAnchor) {
            "B站视频"
        } else {
            nodeById[anchorBeingEdited.nodeId]?.name.orEmpty()
        }
        AnchorEditorSheet(
            anchor = anchorBeingEdited,
            taskColor = parentTask?.color.orEmpty(),
            defaultLabel = defaultLabel,
            onDismiss = {
                anchorEdit = null
                anchorEditTaskId = null
            },
            onSave = { updated ->
                taskStore.updateAnchor(anchorParentTaskId, updated)
                anchorEdit = null
                anchorEditTaskId = null
            },
            onDelete = {
                taskStore.deleteAnchor(anchorParentTaskId, anchorBeingEdited.id)
                if (selectedAnchorId == anchorBeingEdited.id) selectedAnchorId = null
                anchorEdit = null
                anchorEditTaskId = null
            },
        )
    }

    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("删除这个任务？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "「${task.title}」会从任务清单里移除，不影响学科星图。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "删除",
                    onClick = {
                        taskStore.deleteNode(task.id)
                        if (selectedTaskId == task.id) selectedTaskId = null
                        if (task.anchors.any { it.id == selectedAnchorId }) selectedAnchorId = null
                        pendingDelete = null
                        showEditor = false
                        editingTask = null
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { pendingDelete = null },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }
}

@Composable
private fun AnchorLink(color: Color) {
    Canvas(Modifier.width(18.dp).height(2.dp)) {
        drawLine(
            color = color,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1.4.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
    }
}

@Composable
private fun DoneBadge(
    done: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    Box(
        modifier
            .size(24.dp)
            .clip(CircleShape)
            .clickable { onToggle() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(17.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (done) c.success else c.surface.copy(alpha = 0.92f))
                .border(1.4.dp, if (done) c.success else c.line, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                Icon(
                    QIcons.check,
                    contentDescription = "已完成",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun CheckRow(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(QRadius.sm))
            .clickable { onToggle() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (checked) c.primary else c.surface)
                .border(1.5.dp, if (checked) c.primary else c.line, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    QIcons.check,
                    contentDescription = null,
                    tint = c.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text, style = QType.label, color = c.ink)
    }
}

@Composable
private fun AnchorChip(
    anchorId: String,
    typeLabel: String,
    title: String,
    note: String,
    url: String,
    color: Color?,
    selected: Boolean,
    done: Boolean,
    isVideo: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onLongPressEdit: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onToggleDone: () -> Unit,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.width(134.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    c.surfaceLow.copy(
                        alpha = if (done) 0.5f else if (selected) 0.95f else 0.72f
                    )
                )
                .drawBehind {
                    val inset = 1.dp.toPx()
                    val strokeColor = color ?: if (selected) c.primary else c.inkFaint.copy(alpha = 0.55f)
                    drawRoundRect(
                        color = strokeColor,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        cornerRadius = CornerRadius(11.dp.toPx(), 11.dp.toPx()),
                        style = Stroke(
                            width = if (color != null || selected) 2.dp.toPx() else 1.4.dp.toPx(),
                            pathEffect = if (color == null) {
                                PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                            } else {
                                null
                            },
                        ),
                    )
                }
                .pointerInput(anchorId, title, url, color, selected) {
                    val slop = viewConfiguration.touchSlop
                    val longPressMs = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val start = down.position
                        val early = withTimeoutOrNull(longPressMs) {
                            var result = "up"
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    result = "up"
                                    break
                                }
                                if ((change.position - start).getDistance() > slop) {
                                    result = "move"
                                    break
                                }
                                change.consume()
                            }
                            result
                        }
                        when (early) {
                            "up" -> onTap()
                            "move" -> Unit
                            null -> {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                var dragged = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val delta = change.position - change.previousPosition
                                    if (delta != Offset.Zero) {
                                        dragged = true
                                        onDrag(delta.x / density, delta.y / density)
                                        change.consume()
                                    }
                                }
                                if (dragged) onDragEnd() else onLongPressEdit()
                            }
                        }
                    }
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Column(Modifier.padding(end = 14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isVideo) {
                        Icon(
                            QIcons.play,
                            contentDescription = null,
                            tint = color ?: if (selected) c.primary else c.inkFaint,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    Text(
                        typeLabel,
                        style = QType.monoSmall,
                        color = color ?: if (selected) c.primary else c.inkFaint,
                    )
                }
                Text(
                    title,
                    style = QType.small,
                    color = if (done) c.inkFaint else if (selected) c.ink else c.inkSoft,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    maxLines = if (isVideo) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note.isNotBlank()) {
                    Text(
                        note,
                        style = QType.monoSmall,
                        color = c.inkFaint,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isVideo && url.isNotBlank()) {
                    Text(
                        url,
                        style = QType.monoSmall,
                        color = c.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DoneBadge(
            done = done,
            onToggle = onToggleDone,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(3.dp),
        )
    }
}

@Composable
private fun TaskNodeView(
    task: TaskNode,
    nodeById: Map<String, KnowledgeNode>,
    selectedAnchorId: String?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onAnchorTap: (TaskAnchor) -> Unit,
    onAnchorLongPressEdit: (TaskAnchor) -> Unit,
    onToggleTaskDone: () -> Unit,
    onToggleAnchorDone: (TaskAnchor) -> Unit,
    onLongPressEdit: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val cardShape = RoundedCornerShape(14.dp)
    val taskColor = parseTaskColor(task.color)

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(164.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(c.surface)
                    .border(
                        width = when {
                            selected -> 2.4.dp
                            taskColor != null -> 2.0.dp
                            else -> 1.4.dp
                        },
                        color = taskColor ?: if (selected) c.primary else c.line,
                        shape = cardShape,
                    )
                    .pointerInput(task.id) {
                        val slop = viewConfiguration.touchSlop
                        val longPressMs = viewConfiguration.longPressTimeoutMillis
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val start = down.position
                            val early = withTimeoutOrNull(longPressMs) {
                                var result = "up"
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        result = "up"
                                        break
                                    }
                                    if ((change.position - start).getDistance() > slop) {
                                        result = "move"
                                        break
                                    }
                                    change.consume()
                                }
                                result
                            }
                            when (early) {
                                "up" -> onTap()
                                "move" -> Unit
                                null -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    var dragged = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val delta = change.position - change.previousPosition
                                        if (delta != Offset.Zero) {
                                            dragged = true
                                            onDrag(delta.x / density, delta.y / density)
                                            change.consume()
                                        }
                                    }
                                    if (dragged) onDragEnd() else onLongPressEdit()
                                }
                            }
                        }
                    }
                    .padding(12.dp)
            ) {
                Column(Modifier.padding(end = 14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (taskColor != null) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(taskColor)
                            )
                        }
                        Text(
                            if (task.dateKey.isNotBlank()) "日期" else "任务",
                            style = QType.over,
                            color = taskColor ?: if (selected) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        task.title,
                        style = QType.sub,
                        color = if (task.done) c.inkFaint else c.ink,
                        textDecoration = if (task.done) TextDecoration.LineThrough else null,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (task.note.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            task.note,
                            style = QType.small,
                            color = if (task.done) c.inkFaint else c.inkSoft,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (selected) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "再点编辑 · 长按拖动",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
            DoneBadge(
                done = task.done,
                onToggle = onToggleTaskDone,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            )
        }

        if (task.anchors.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                task.anchors.forEach { anchor ->
                    val knowledgeNode = nodeById[anchor.nodeId]
                    val isVideo = anchor.type == TaskAnchorType.Video
                    val knowledgeLabel = anchor.label.ifBlank { knowledgeNode?.name.orEmpty() }
                    if (!isVideo && knowledgeLabel.isBlank()) return@forEach
                    val anchorSelected = selectedAnchorId == anchor.id
                    val effectiveColor = parseTaskColor(anchor.color) ?: taskColor
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AnchorLink(
                            effectiveColor ?: if (anchorSelected) c.primary else c.inkFaint.copy(alpha = 0.55f)
                        )
                        AnchorChip(
                            anchorId = anchor.id,
                            typeLabel = if (isVideo) "视频" else "锚点",
                            title = if (isVideo) anchor.label.ifBlank { "B站视频" } else knowledgeLabel,
                            note = anchor.note,
                            url = if (isVideo) anchor.url else "",
                            color = effectiveColor,
                            selected = anchorSelected,
                            done = anchor.done,
                            isVideo = isVideo,
                            onTap = { onAnchorTap(anchor) },
                            onLongPressEdit = { onAnchorLongPressEdit(anchor) },
                            onDrag = onDrag,
                            onDragEnd = onDragEnd,
                            onToggleDone = { onToggleAnchorDone(anchor) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorPickerRow(
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    inheritLabel: String? = null,
) {
    val c = LocalQ.current
    WrapRow(modifier, h = 8.dp, v = 8.dp) {
        val noneOn = selected.isBlank()
        if (inheritLabel != null) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(if (noneOn) c.container else c.surface)
                    .border(1.dp, if (noneOn) c.primary else c.line, CircleShape)
                    .clickable { onSelect("") }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    inheritLabel,
                    style = QType.label,
                    color = if (noneOn) c.primary else c.inkSoft,
                )
            }
        } else {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(c.surface)
                    .border(if (noneOn) 2.dp else 1.dp, if (noneOn) c.primary else c.line, CircleShape)
                    .clickable { onSelect("") },
                contentAlignment = Alignment.Center,
            ) {
                Text("无", style = QType.monoSmall, color = if (noneOn) c.primary else c.inkFaint)
            }
        }
        TASK_COLOR_PALETTE.forEach { hex ->
            val col = parseTaskColor(hex) ?: return@forEach
            val on = selected.equals(hex, ignoreCase = true)
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(col)
                    .border(if (on) 2.5.dp else 1.dp, if (on) c.ink else Color.Transparent, CircleShape)
                    .clickable { onSelect(hex) },
                contentAlignment = Alignment.Center,
            ) {
                if (on) {
                    Icon(
                        QIcons.check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskEditorSheet(
    task: TaskNode?,
    nodes: List<KnowledgeNode>,
    onDismiss: () -> Unit,
    onSave: (title: String, note: String, anchors: List<TaskAnchor>, color: String, done: Boolean) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val c = LocalQ.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(task?.id) { mutableStateOf(task?.title ?: "") }
    var note by remember(task?.id) { mutableStateOf(task?.note ?: "") }
    var color by remember(task?.id) { mutableStateOf(task?.color ?: "") }
    var done by remember(task?.id) { mutableStateOf(task?.done ?: false) }
    var anchors by remember(task?.id) { mutableStateOf(task?.anchors ?: emptyList()) }
    var query by remember(task?.id) { mutableStateOf("") }
    var videoInput by remember(task?.id) { mutableStateOf("") }
    var videoError by remember(task?.id) { mutableStateOf<String?>(null) }
    var colorAnchorId by remember(task?.id) { mutableStateOf<String?>(null) }
    val trimmedQuery = query.trim()
    val results = remember(trimmedQuery, nodes) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            nodes.filter {
                it.name.contains(trimmedQuery, ignoreCase = true) ||
                    it.category.contains(trimmedQuery, ignoreCase = true)
            }.sortedBy {
                when {
                    it.name.startsWith(trimmedQuery, ignoreCase = true) -> 0
                    it.name.contains(trimmedQuery, ignoreCase = true) -> 1
                    else -> 2
                }
            }.take(8)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.surface,
        contentColor = c.ink,
        shape = RoundedCornerShape(topStart = QRadius.xl, topEnd = QRadius.xl),
        scrimColor = Color.Black.copy(alpha = if (c.dark) 0.5f else 0.28f),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(if (task == null) "新建任务" else "编辑任务", style = QType.h2, color = c.ink)
            Spacer(Modifier.height(6.dp))
            Text(
                "临时节点只存在这张任务画布里，不会计入学科星图。",
                style = QType.small,
                color = c.inkSoft,
            )
            Spacer(Modifier.height(14.dp))
            Text("标题", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = "比如：补对数函数前置",
                minLines = 1,
                maxLength = 40,
            )
            Spacer(Modifier.height(12.dp))
            Text("备注（可选）", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = "想记的细节",
                minLines = 2,
                maxLength = 160,
            )
            Spacer(Modifier.height(12.dp))
            Text("颜色标识（默认无色）", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(6.dp))
            ColorPickerRow(
                selected = color,
                onSelect = { color = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "锚点默认跟随主节点颜色；手动给锚点选色后会固定，主节点再改色不会覆盖它。",
                style = QType.monoSmall,
                color = c.inkFaint,
            )
            Spacer(Modifier.height(6.dp))
            CheckRow(
                text = "标记为已完成",
                checked = done,
                onToggle = { done = !done },
            )

            Spacer(Modifier.height(16.dp))
            Text("锚点（${anchors.size}）", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(2.dp))
            Text(
                "锚点颜色默认跟随主节点，点色点可单独改色；长按卡片上的锚点可改描述、颜色和完成状态。",
                style = QType.monoSmall,
                color = c.inkFaint,
            )
            Spacer(Modifier.height(6.dp))
            if (anchors.isEmpty()) {
                Text("还没有锚点，可以在下面添加学科锚点或视频锚点。", style = QType.small, color = c.inkFaint)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    anchors.forEach { anchor ->
                        val effectiveColor = parseTaskColor(anchor.color) ?: parseTaskColor(color)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(QRadius.md))
                                .background(c.surfaceLow)
                                .padding(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(effectiveColor ?: Color.Transparent)
                                        .border(
                                            1.5.dp,
                                            effectiveColor ?: c.line,
                                            CircleShape,
                                        )
                                        .clickable {
                                            colorAnchorId = if (colorAnchorId == anchor.id) null else anchor.id
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (effectiveColor == null) {
                                        Box(Modifier.size(8.dp).clip(CircleShape).background(c.line))
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (anchor.type == TaskAnchorType.Video) "视频锚点" else "学科锚点",
                                        style = QType.monoSmall,
                                        color = c.inkFaint,
                                    )
                                    Text(
                                        anchor.label.ifBlank {
                                            if (anchor.type == TaskAnchorType.Video) anchor.url
                                            else nodes.firstOrNull { it.id == anchor.nodeId }?.name.orEmpty()
                                        }.ifBlank { "（已移除）" },
                                        style = QType.small,
                                        color = c.ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (anchor.type == TaskAnchorType.Video && anchor.url.isNotBlank()) {
                                        Text(
                                            anchor.url,
                                            style = QType.monoSmall,
                                            color = c.inkFaint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                QIconButton(
                                    icon = QIcons.close,
                                    onClick = {
                                        anchors = anchors.filterNot { it.id == anchor.id }
                                        if (colorAnchorId == anchor.id) colorAnchorId = null
                                    },
                                    size = 32.dp,
                                    iconSize = 15.dp,
                                    tint = c.inkFaint,
                                    contentDescription = "移除锚点",
                                )
                            }
                            if (colorAnchorId == anchor.id) {
                                Spacer(Modifier.height(8.dp))
                                ColorPickerRow(
                                    selected = anchor.color,
                                    inheritLabel = "跟随主节点",
                                    onSelect = { picked ->
                                        anchors = anchors.map {
                                            if (it.id == anchor.id) it.copy(color = picked) else it
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("添加视频锚点", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = videoInput,
                onValueChange = {
                    videoInput = it
                    videoError = null
                },
                placeholder = "粘贴 B 站分享文本，比如：【标题】 https://b23.tv/xxx",
                minLines = 2,
                maxLength = 400,
            )
            if (videoError != null) {
                Spacer(Modifier.height(4.dp))
                Text(videoError ?: "", style = QType.small, color = c.error)
            }
            Spacer(Modifier.height(6.dp))
            QButton(
                text = "添加视频锚点",
                onClick = {
                    val parsed = parseBilibiliShare(videoInput)
                    if (parsed == null) {
                        videoError = "没找到链接，请粘贴包含 https://b23.tv/... 的分享文本"
                    } else {
                        anchors = anchors + TaskAnchor(
                            id = UUID.randomUUID().toString(),
                            type = TaskAnchorType.Video,
                            label = parsed.title,
                            url = parsed.url,
                            rawText = parsed.rawText,
                        )
                        videoInput = ""
                        videoError = null
                    }
                },
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                icon = QIcons.play,
                enabled = videoInput.trim().isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))
            Text("添加学科锚点", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索知识点，比如：对数函数",
                minLines = 1,
                maxLength = 30,
            )
            if (trimmedQuery.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                if (results.isEmpty()) {
                    Text("没有找到，换个词试试", style = QType.small, color = c.inkFaint)
                } else {
                    results.forEach { n ->
                        val added = anchors.any { it.type == TaskAnchorType.Knowledge && it.nodeId == n.id }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(QRadius.sm))
                                .clickable {
                                    if (!added) {
                                        anchors = anchors + TaskAnchor(
                                            id = UUID.randomUUID().toString(),
                                            type = TaskAnchorType.Knowledge,
                                            nodeId = n.id,
                                            label = n.name,
                                        )
                                    }
                                    query = ""
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    n.name,
                                    style = QType.small,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${n.subject} · ${n.category}",
                                    style = QType.monoSmall,
                                    color = c.inkFaint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (added) {
                                Icon(
                                    QIcons.check,
                                    contentDescription = null,
                                    tint = c.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            QButton(
                text = if (task == null) "创建任务" else "保存修改",
                onClick = { onSave(title.trim(), note.trim(), anchors, color, done) },
                variant = BtnVariant.Filled,
                size = BtnSize.Lg,
                icon = QIcons.check,
                enabled = title.trim().isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (task != null && onDelete != null) {
                Spacer(Modifier.height(8.dp))
                QButton(
                    text = "删除这个任务",
                    onClick = onDelete,
                    variant = BtnVariant.Danger,
                    size = BtnSize.Md,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnchorEditorSheet(
    anchor: TaskAnchor,
    taskColor: String,
    defaultLabel: String,
    onDismiss: () -> Unit,
    onSave: (TaskAnchor) -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalQ.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isVideo = anchor.type == TaskAnchorType.Video
    var label by remember(anchor.id) {
        mutableStateOf(anchor.label.ifBlank { if (isVideo) "B站视频" else defaultLabel })
    }
    var note by remember(anchor.id) { mutableStateOf(anchor.note) }
    var url by remember(anchor.id) { mutableStateOf(anchor.url) }
    var color by remember(anchor.id) { mutableStateOf(anchor.color) }
    var done by remember(anchor.id) { mutableStateOf(anchor.done) }
    val inheritedColor = parseTaskColor(taskColor)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.surface,
        contentColor = c.ink,
        shape = RoundedCornerShape(topStart = QRadius.xl, topEnd = QRadius.xl),
        scrimColor = Color.Black.copy(alpha = if (c.dark) 0.5f else 0.28f),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(if (isVideo) "编辑视频锚点" else "编辑学科锚点", style = QType.h2, color = c.ink)
            Spacer(Modifier.height(6.dp))
            Text(
                if (isVideo) "选中后再点一次才会打开链接；长按不动可以改描述、颜色和完成状态。"
                else "选中后再点一次打开知识点详情；长按不动可以改描述、颜色和完成状态。",
                style = QType.small,
                color = c.inkSoft,
            )
            Spacer(Modifier.height(14.dp))
            Text(if (isVideo) "标题" else "显示名称", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = label,
                onValueChange = { label = it },
                placeholder = defaultLabel,
                minLines = 1,
                maxLength = 80,
            )
            if (isVideo) {
                Spacer(Modifier.height(12.dp))
                Text("链接", style = QType.over, color = c.inkFaint)
                Spacer(Modifier.height(4.dp))
                QTextField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "https://b23.tv/...",
                    minLines = 1,
                    maxLength = 300,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text("描述（可选）", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            QTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = "给这个锚点补一句说明",
                minLines = 2,
                maxLength = 120,
            )
            Spacer(Modifier.height(12.dp))
            Text("颜色标识", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(2.dp))
            val colorHint = if (color.isBlank()) {
                "当前跟随主节点颜色" + (if (inheritedColor != null) "（主节点已设色）" else "（主节点暂无颜色）")
            } else {
                "已手动固定颜色，主节点再改色不会覆盖它"
            }
            Text(colorHint, style = QType.monoSmall, color = c.inkFaint)
            Spacer(Modifier.height(6.dp))
            ColorPickerRow(
                selected = color,
                inheritLabel = "跟随主节点",
                onSelect = { color = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            CheckRow(
                text = "标记为已完成",
                checked = done,
                onToggle = { done = !done },
            )
            Spacer(Modifier.height(18.dp))
            QButton(
                text = "保存锚点",
                onClick = {
                    onSave(
                        anchor.copy(
                            label = label.trim().ifBlank { defaultLabel },
                            note = note.trim(),
                            url = if (isVideo) url.trim() else anchor.url,
                            color = color,
                            done = done,
                        )
                    )
                },
                variant = BtnVariant.Filled,
                size = BtnSize.Lg,
                icon = QIcons.check,
                enabled = !isVideo || url.trim().isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                text = "删除这个锚点",
                onClick = onDelete,
                variant = BtnVariant.Danger,
                size = BtnSize.Md,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
