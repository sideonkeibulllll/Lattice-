package com.yiyan.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.TaskNode
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * 任务清单画布：临时任务节点独立存在，不进入六科星图。
 * 点「新建任务」创建；长按卡片不动进入编辑，长按拖动移动节点；
 * 关联学科锚点后旁边出现虚影，点一下高亮，再点打开该学科节点详情。
 */
@Composable
fun TaskCanvasScreen(
    nodes: List<KnowledgeNode>,
    store: ProgressStore,
    now: Long,
    onOpenNode: (KnowledgeNode) -> Unit,
    bottomPadding: Dp,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val taskStore = remember { TaskStore(ctx) }
    val nodeById = remember(nodes) { nodes.associateBy { it.id } }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var selectedTaskId by remember { mutableStateOf<String?>(null) }
    var selectedGhostTaskId by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskNode?>(null) }
    var pendingDelete by remember { mutableStateOf<TaskNode?>(null) }
    val tasks = taskStore.nodes

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = statusTop + 12.dp),
        ) {
            Text("任务清单", style = QType.h2, color = c.ink)
            Spacer(Modifier.height(2.dp))
            Text(
                "临时画布 · 不占学科进度 · ${tasks.size} 个任务",
                style = QType.small,
                color = c.inkSoft,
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
                    val anchor = nodeById[task.anchorId]
                    TaskNodeView(
                        task = task,
                        anchor = anchor,
                        anchorSelected = selectedGhostTaskId == task.id,
                        selected = selectedTaskId == task.id,
                        modifier = Modifier.offset {
                            IntOffset((task.x * density).roundToInt(), (task.y * density).roundToInt())
                        },
                        onTap = {
                            selectedTaskId = task.id
                            selectedGhostTaskId = null
                        },
                        onGhostTap = {
                            if (anchor != null) {
                                if (selectedGhostTaskId == task.id) {
                                    onOpenNode(anchor)
                                } else {
                                    selectedGhostTaskId = task.id
                                    selectedTaskId = null
                                }
                            }
                        },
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
                            "点右下角新建一条临时任务，可以关联一个学科锚点当虚影提示；长按卡片可编辑或拖动。",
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
            onSave = { title, note, anchorId ->
                val existing = editingTask
                if (existing == null) {
                    val vw = if (viewport.width > 0) viewport.width else 800
                    val vh = if (viewport.height > 0) viewport.height else 600
                    val baseX = (vw / 2f - panOffset.x) / scale / density - 82f
                    val baseY = (vh / 2f - panOffset.y) / scale / density - 28f
                    val cascade = (taskStore.nodes.size % 5) * 16f
                    val created = taskStore.addNode(title, note, anchorId, baseX + cascade, baseY + cascade)
                    selectedTaskId = created.id
                    selectedGhostTaskId = null
                } else {
                    taskStore.updateNode(existing.copy(title = title, note = note, anchorId = anchorId))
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
                        if (selectedGhostTaskId == task.id) selectedGhostTaskId = null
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
private fun TaskNodeView(
    task: TaskNode,
    anchor: KnowledgeNode?,
    anchorSelected: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onGhostTap: () -> Unit,
    onLongPressEdit: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val cardShape = RoundedCornerShape(14.dp)

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(164.dp)
                .clip(cardShape)
                .background(c.surface)
                .border(
                    width = if (selected) 2.4.dp else 1.4.dp,
                    color = if (selected) c.primary else c.line,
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
            Column {
                Text(
                    "任务",
                    style = QType.over,
                    color = if (selected) c.primary else c.inkFaint,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    task.title,
                    style = QType.sub,
                    color = c.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (task.note.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        task.note,
                        style = QType.small,
                        color = c.inkSoft,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (selected) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "长按编辑 · 长按拖动",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                }
            }
        }

        if (anchor != null) {
            Canvas(Modifier.width(18.dp).height(2.dp)) {
                drawLine(
                    color = if (anchorSelected) c.primary else c.inkFaint.copy(alpha = 0.55f),
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                )
            }
            Box(
                Modifier
                    .width(134.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surfaceLow.copy(alpha = if (anchorSelected) 0.95f else 0.72f))
                    .drawBehind {
                        val inset = 1.dp.toPx()
                        drawRoundRect(
                            color = if (anchorSelected) c.primary else c.inkFaint.copy(alpha = 0.55f),
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2, size.height - inset * 2),
                            cornerRadius = CornerRadius(11.dp.toPx(), 11.dp.toPx()),
                            style = Stroke(
                                width = if (anchorSelected) 2.dp.toPx() else 1.4.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                            ),
                        )
                    }
                    .pointerInput(task.id, anchor.id) {
                        detectTapGestures { onGhostTap() }
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Column {
                    Text(
                        "锚点",
                        style = QType.monoSmall,
                        color = if (anchorSelected) c.primary else c.inkFaint,
                    )
                    Text(
                        anchor.name,
                        style = QType.small,
                        color = if (anchorSelected) c.ink else c.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
    onSave: (title: String, note: String, anchorId: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val c = LocalQ.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(task?.id) { mutableStateOf(task?.title ?: "") }
    var note by remember(task?.id) { mutableStateOf(task?.note ?: "") }
    var anchorId by remember(task?.id) { mutableStateOf(task?.anchorId ?: "") }
    var query by remember(task?.id) { mutableStateOf("") }
    val anchorNode = remember(nodes, anchorId) { nodes.firstOrNull { it.id == anchorId } }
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
                "临时节点只存在这张任务画布里，不会计入六科星图。",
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
            Text("关联学科锚点（可选）", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            if (anchorNode != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(QRadius.md))
                        .background(c.surfaceLow)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            anchorNode.name,
                            style = QType.sub,
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${anchorNode.subject} · ${anchorNode.category}",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    QButton(
                        text = "清除",
                        onClick = { anchorId = "" },
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Sm,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            QTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = if (anchorNode == null) "搜索知识点，比如：对数函数" else "搜索并替换锚点",
                minLines = 1,
                maxLength = 30,
            )
            if (trimmedQuery.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                if (results.isEmpty()) {
                    Text("没有找到，换个词试试", style = QType.small, color = c.inkFaint)
                } else {
                    results.forEach { n ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(QRadius.sm))
                                .clickable {
                                    anchorId = n.id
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
                            if (n.id == anchorId) {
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
                onClick = { onSave(title.trim(), note.trim(), anchorId) },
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
