package com.yiyan.lattice.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.AddToTaskResult
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.PrerequisiteGraph
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.Review
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.formatDurationShort
import com.yiyan.lattice.data.formatDurationZh
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * 打开 B 站原视频：
 * 1) 优先直接唤起 B 站 App —— 用 B 站官方唤端格式 bilibili://video/{avid}?page={分P下标，从 0 开始}；
 *    （之前用 bilibili://video/{bvid}?p=N 会被 App 忽略分P，总落到第 1 P）
 * 2) 没装 B 站或唤端失败，再回退 https 链接（系统交给浏览器或 App）。
 */
fun openVideo(context: Context, node: KnowledgeNode) {
    val appUri = node.appUri
    if (appUri != null) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(appUri)).apply {
                setPackage("tv.danmaku.bili")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        } catch (_: Exception) {
            // 没装 B 站或该链接不识别，回退网页链接
        }
    }
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(node.videoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // 没有浏览器 / 可处理链接的应用时静默忽略
    }
}

fun formatDate(ms: Long): String {
    val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    return "${d.monthValue}月${d.dayOfMonth}日"
}

@Composable
fun stateColor(state: StarState): Color {
    val c = LocalQ.current
    return when (state) {
        StarState.Unknown -> c.inkFaint
        StarState.Black -> c.inkSoft
        StarState.Fog -> c.warning
        StarState.Lit -> c.success
        StarState.Dim -> c.warning
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeSheet(
    node: KnowledgeNode,
    store: ProgressStore,
    taskStore: TaskStore,
    now: Long,
    onDismiss: () -> Unit,
    prereqGraph: PrerequisiteGraph,
    onOpenNode: (KnowledgeNode) -> Unit,
    onFocus: (() -> Unit)? = null,
    isFocused: Boolean = false,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val state = store.stateOf(node, now)
    val record = store.recordOf(node.id)
    val hasVideo = node.customVideoUrl.isNotBlank() || node.bvid.isNotBlank()
    var note by remember(node.id) { mutableStateOf(record?.note ?: "") }
    var addResult by remember(node.id) { mutableStateOf<AddToTaskResult?>(null) }
    var pickedUris by remember(node.id) { mutableStateOf<List<Uri>>(emptyList()) }
    var imageBusy by remember(node.id) { mutableStateOf(false) }
    var imageError by remember(node.id) { mutableStateOf<String?>(null) }
    // 收纳区默认收起，点长按钮展开；同一节点本次弹层内保持展开，重开弹层恢复收起
    var showPrereq by remember(node.id) { mutableStateOf(false) }
    var showRecord by remember(node.id) { mutableStateOf(false) }
    val existingImages = record?.imageFiles.orEmpty()
    val readiness = prereqGraph.readiness(node.id, store, now)
    val timeCost = prereqGraph.timeCost(node.id, store, now)
    val prereqNodes = prereqGraph.prereqsOf(node.id).mapNotNull { prereqGraph.node(it) }
    val dependentNodes = prereqGraph.dependentsOf(node.id).mapNotNull { prereqGraph.node(it) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        imageError = null
        val rec = store.recordOf(node.id)
        if (rec != null && rec.litAt > 0L) {
            // 已经点亮的星：多选后立即追加原图
            scope.launch {
                imageBusy = true
                val imported = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri -> store.importImage(node.id, uri) }
                }
                if (imported.isNotEmpty()) {
                    store.updateImages(node.id, store.imageFilesOf(node.id) + imported)
                }
                if (imported.size < uris.size) {
                    imageError = "有 ${uris.size - imported.size} 张图片读取失败"
                }
                imageBusy = false
            }
        } else {
            // 还没点亮：先记住选择，点「点亮」时再统一拷贝原图
            pickedUris = pickedUris + uris
        }
    }

    fun lightUpWithImage() {
        if (imageBusy) return
        scope.launch {
            imageBusy = true
            imageError = null
            val uris = pickedUris
            val imported = if (uris.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri -> store.importImage(node.id, uri) }
                }
            } else {
                emptyList()
            }
            if (uris.isNotEmpty() && imported.size < uris.size) {
                imageError = if (imported.isEmpty()) {
                    "图片读取失败，请重试"
                } else {
                    "有 ${uris.size - imported.size} 张图片读取失败"
                }
            }
            if (uris.isNotEmpty() && imported.isEmpty()) {
                imageBusy = false
                return@launch
            }
            store.lightUp(node, note, System.currentTimeMillis(), imported)
            pickedUris = emptyList()
            imageBusy = false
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text("${node.subject} · ${node.category}", style = QType.label, color = c.inkSoft)
            Spacer(Modifier.height(6.dp))
            Text(node.name, style = QType.h2, color = c.ink)
            Spacer(Modifier.height(10.dp))
            WrapRow(h = 6.dp, v = 6.dp) {
                QTag(state.label(), color = stateColor(state))
                if (node.difficulty.isNotBlank()) QTag(node.difficulty, color = c.inkSoft)
                if (node.duration.isNotBlank()) QTag("时长 ${node.duration}", color = c.inkSoft)
                if (node.book.isNotBlank()) QTag(node.book, color = c.inkSoft)
            }
            if (node.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(node.description, style = QType.small, color = c.inkSoft)
            }
            Spacer(Modifier.height(14.dp))
            if (hasVideo) {
                Text("来源视频 · 第 ${node.page} P", style = QType.over, color = c.inkFaint)
                Spacer(Modifier.height(3.dp))
                Text(node.part.ifBlank { node.name }, style = QType.small, color = c.inkSoft)
                Spacer(Modifier.height(14.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QButton(
                    text = if (isFocused) "正在只看ta" else "只看ta",
                    onClick = { onFocus?.invoke() },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Md,
                    icon = QIcons.eye,
                    enabled = onFocus != null && !isFocused,
                    modifier = Modifier.weight(1f),
                )
                if (hasVideo) {
                    QButton(
                        text = "看原视频",
                        onClick = { openVideo(ctx, node) },
                        variant = BtnVariant.Filled,
                        size = BtnSize.Md,
                        icon = QIcons.play,
                        modifier = Modifier.weight(1f),
                    )
                }
                QIconButton(
                    icon = QIcons.bookmark,
                    onClick = { addResult = taskStore.addKnowledgeAnchorToday(node) },
                    filled = true,
                    tint = c.primary,
                    contentDescription = "添加到清单",
                )
            }
            addResult?.let { res ->
                Spacer(Modifier.height(8.dp))
                val msg = when (res) {
                    is AddToTaskResult.Added ->
                        if (res.createdDateNode) "已新建「${res.dateTitle}」并加入清单"
                        else "已加入「${res.dateTitle}」清单"
                    is AddToTaskResult.AlreadyExists -> "今天清单里已有这颗星"
                }
                Text(
                    msg,
                    style = QType.small,
                    color = if (res is AddToTaskResult.AlreadyExists) c.inkFaint else c.success,
                )
            }
            Spacer(Modifier.height(18.dp))
            DividerLine()
            Spacer(Modifier.height(16.dp))

            QButton(
                text = if (readiness.total > 0) {
                    if (readiness.isReady) "前置与时间成本（前置 ${readiness.ready}/${readiness.total} · 现在适合学）"
                    else "前置与时间成本（前置 ${readiness.ready}/${readiness.total}）"
                } else "前置与时间成本（无前置）",
                onClick = { showPrereq = true },
                variant = BtnVariant.Tonal,
                size = BtnSize.Md,
                icon = QIcons.chevronDown,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showPrereq) {
            Text("前置条件", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(4.dp))
            if (readiness.total == 0) {
                Text("没有前置，随时可以学。", style = QType.small, color = c.inkSoft)
            } else {
                Text(
                    if (readiness.isReady) {
                        "前置 ${readiness.ready}/${readiness.total} · 现在适合学"
                    } else {
                        "前置 ${readiness.ready}/${readiness.total} · 还差 ${readiness.missing} 个"
                    },
                    style = QType.small,
                    color = if (readiness.isReady) c.warning else c.inkSoft,
                )
            }
            Spacer(Modifier.height(8.dp))
            Panel(padding = 10.dp, color = c.surfaceLow, radius = QRadius.md) {
                Column {
                    Text("时间成本", style = QType.label, color = c.inkFaint)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when {
                            state == StarState.Lit || state == StarState.Dim -> "本节约 ${formatDurationZh(timeCost.ownSec)}"
                            timeCost.remainingPrereqCount == 0 -> "本节约 ${formatDurationZh(timeCost.ownSec)}（前置已齐）"
                            else -> "学完剩余前置 + 本节预计约 ${formatDurationZh(timeCost.totalSec)}"
                        },
                        style = QType.small,
                        color = c.ink,
                    )
                    if (state != StarState.Lit && state != StarState.Dim && timeCost.remainingPrereqCount > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "剩余前置 ${timeCost.remainingPrereqCount} 节约 ${formatDurationZh(timeCost.remainingPrereqSec)}，本节约 ${formatDurationZh(timeCost.ownSec)}",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
            if (readiness.total > 0) {
                Spacer(Modifier.height(6.dp))
                prereqNodes.forEach { p ->
                    val pst = store.stateOf(p, now)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(QRadius.sm))
                            .clickable { onOpenNode(p) }
                            .padding(horizontal = 4.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(stateColor(pst)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            p.name,
                            style = QType.small,
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            listOfNotNull(
                                pst.label(),
                                formatDurationShort(p.durationSec).takeIf { it.isNotEmpty() },
                            ).joinToString(" · "),
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
                if (!readiness.isReady && state != StarState.Lit && state != StarState.Dim) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "前置没齐只是推荐提醒，想学也可以直接点亮。",
                        style = QType.small,
                        color = c.inkFaint,
                    )
                }
            }
            if (dependentNodes.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("后续会用到它的节点", style = QType.over, color = c.inkFaint)
                Spacer(Modifier.height(4.dp))
                Text(
                    dependentNodes.take(8).joinToString("、") { it.name } +
                        if (dependentNodes.size > 8) " 等 ${dependentNodes.size} 个" else "",
                    style = QType.small,
                    color = c.inkSoft,
                )
            }
            }

            Spacer(Modifier.height(8.dp))
            QButton(
                text = if (record != null) {
                    "配图（${existingImages.size + pickedUris.size} 张）· 点此展开"
                } else {
                    "记录 · 配图与一句话"
                },
                onClick = { showRecord = true },
                variant = BtnVariant.Tonal,
                size = BtnSize.Md,
                icon = QIcons.chevronDown,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showRecord) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("配图（可选）", style = QType.over, color = c.inkFaint, modifier = Modifier.weight(1f))
                val totalImages = existingImages.size + pickedUris.size
                if (totalImages > 0) {
                    Text("$totalImages 张", style = QType.monoSmall, color = c.inkFaint)
                }
            }
            Spacer(Modifier.height(6.dp))
            if (existingImages.isNotEmpty() || pickedUris.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(existingImages, key = { "file_$it" }) { name ->
                        Box(Modifier.size(104.dp)) {
                            ImageAttachmentPreview(
                                uri = null,
                                file = store.imageFile(name),
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(c.surface.copy(alpha = 0.88f))
                                    .clickable(enabled = !imageBusy) {
                                        val old = store.imageFilesOf(node.id)
                                        scope.launch {
                                            imageBusy = true
                                            withContext(Dispatchers.IO) { store.deleteImage(name) }
                                            store.updateImages(node.id, old.filter { it != name })
                                            imageBusy = false
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    QIcons.close,
                                    contentDescription = "移除配图",
                                    tint = c.ink,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                    itemsIndexed(pickedUris, key = { idx, _ -> "picked_$idx" }) { idx, uri ->
                        Box(Modifier.size(104.dp)) {
                            ImageAttachmentPreview(
                                uri = uri,
                                file = null,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(c.surface.copy(alpha = 0.88f))
                                    .clickable(enabled = !imageBusy) {
                                        pickedUris = pickedUris.filterIndexed { i, _ -> i != idx }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    QIcons.close,
                                    contentDescription = "取消选择",
                                    tint = c.ink,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            QButton(
                text = if (existingImages.isNotEmpty() || pickedUris.isNotEmpty()) "添加图片（可多选）" else "从相册选图（可多选）",
                onClick = { imagePicker.launch(arrayOf("image/*")) },
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                icon = QIcons.camera,
                enabled = !imageBusy,
                loading = imageBusy,
                modifier = Modifier.fillMaxWidth(),
            )
            if (imageError != null) {
                Spacer(Modifier.height(4.dp))
                Text(imageError ?: "", style = QType.small, color = c.error)
            }
            Spacer(Modifier.height(4.dp))
            Text("可多选、不限张数；原图保存，不压缩", style = QType.monoSmall, color = c.inkFaint)
            }

            Spacer(Modifier.height(16.dp))
            DividerLine()
            Spacer(Modifier.height(16.dp))

            if (state == StarState.Lit || state == StarState.Dim) {
                if (record != null) {
                    Panel(padding = 14.dp, color = c.surfaceLow, radius = QRadius.md) {
                        Column {
                            Text("你写的一句话", style = QType.label, color = c.inkFaint)
                            Spacer(Modifier.height(4.dp))
                            Text(record.note, style = QType.body, color = c.ink)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "点亮于 ${formatDate(record.litAt)} · 已复习 ${record.reviews} 次",
                        style = QType.monoSmall,
                        color = c.inkFaint,
                    )
                    if (state == StarState.Lit && record.dueAt > 0L) {
                        val days = ((record.dueAt - now + Review.DAY_MS - 1) / Review.DAY_MS).coerceAtLeast(0)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (days <= 0L) "这颗星即将变暗" else "再过 $days 天会变暗，到时候回来复习",
                            style = QType.small,
                            color = c.inkSoft,
                        )
                    }
                } else {
                    if (showRecord) {
                        Text("这是你在摸底时自评「会做」的星。", style = QType.small, color = c.inkSoft)
                        Spacer(Modifier.height(12.dp))
                        Text("想让它真正亮起来？看一遍视频，用自己的话写一句。", style = QType.small, color = c.inkSoft)
                        Spacer(Modifier.height(12.dp))
                        QTextField(
                            value = note,
                            onValueChange = { note = it },
                            placeholder = "用一句话讲清楚它在讲什么",
                            minLines = 2,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    QButton(
                        text = "亲手点亮它",
                        onClick = { lightUpWithImage() },
                        variant = BtnVariant.Filled,
                        size = BtnSize.Md,
                        icon = QIcons.sparkle,
                        loading = imageBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (state == StarState.Dim) {
                    Spacer(Modifier.height(16.dp))
                    Text("这颗星变暗了", style = QType.h3, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "还记得它在讲什么吗？先自己回忆一遍，再决定擦亮它还是重新学。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(12.dp))
                    QButton(
                        text = "我记得，擦亮它",
                        onClick = { store.reviewRemember(node.id, System.currentTimeMillis()) },
                        variant = BtnVariant.Filled,
                        size = BtnSize.Md,
                        icon = QIcons.sparkle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        text = "我忘了，重新学",
                        onClick = { store.reviewForget(node.id) },
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Md,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                if (showRecord) {
                    Text("点亮这颗星", style = QType.h3, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "看完视频后，用一句话讲清楚它在讲什么。能讲出来，才算真的会。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(12.dp))
                    QTextField(
                        value = note,
                        onValueChange = { note = it },
                        placeholder = "例如：参考系 = 描述运动前先选定的标准",
                        minLines = 2,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                QButton(
                    text = "点亮这颗星",
                    onClick = { lightUpWithImage() },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Lg,
                    icon = QIcons.sparkle,
                    loading = imageBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 配图预览：显示时按需降采样，原图文件保持原样不压缩 */
@Composable
private fun ImageAttachmentPreview(
    uri: Uri?,
    file: File?,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, uri, file?.absolutePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (uri != null) {
                    ctx.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                } else if (file != null) {
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                }
                var sample = 1
                val maxDim = 1280
                while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = if (uri != null) {
                    ctx.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                } else if (file != null) {
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                } else {
                    null
                }
                bmp?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(QRadius.md))
            .background(c.surfaceLow),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "已选配图",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("图片预览", style = QType.small, color = c.inkFaint)
        }
    }
}
