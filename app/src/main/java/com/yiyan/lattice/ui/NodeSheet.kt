package com.yiyan.lattice.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.Review
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType
import java.time.Instant
import java.time.ZoneId

/** 优先直接打开 B 站 App（tv.danmaku.bili），没装或打不开再回退浏览器 */
fun openVideo(context: Context, node: KnowledgeNode) {
    val pkg = "tv.danmaku.bili"
    val deepLinks = listOf(
        "bilibili://video/${node.bvid}?p=${node.page}",
        "bilibili://video/${node.bvid}",
    )
    for (uri in deepLinks) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        } catch (_: Exception) {
            // 没装 B 站或该链接不识别，继续试下一个
        }
    }
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(node.videoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // 没有浏览器时静默忽略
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
        StarState.Lit -> c.primary
        StarState.Dim -> c.warning
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeSheet(
    node: KnowledgeNode,
    store: ProgressStore,
    now: Long,
    onDismiss: () -> Unit,
) {
    val c = LocalQ.current
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val state = store.stateOf(node, now)
    val record = store.recordOf(node.id)
    var note by remember(node.id) { mutableStateOf(record?.note ?: "") }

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
                if (node.book.isNotBlank()) QTag(node.book, color = c.inkSoft)
            }
            Spacer(Modifier.height(14.dp))
            Text("来源视频 · 第 ${node.page} P", style = QType.over, color = c.inkFaint)
            Spacer(Modifier.height(3.dp))
            Text(node.part.ifBlank { node.name }, style = QType.small, color = c.inkSoft)
            Spacer(Modifier.height(14.dp))
            QButton(
                text = "去 B 站看原视频",
                onClick = { openVideo(ctx, node) },
                variant = BtnVariant.Tonal,
                size = BtnSize.Md,
                icon = QIcons.play,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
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
                    QButton(
                        text = "亲手点亮它",
                        onClick = { store.lightUp(node, note, System.currentTimeMillis()) },
                        variant = BtnVariant.Filled,
                        size = BtnSize.Md,
                        icon = QIcons.sparkle,
                        enabled = note.trim().isNotEmpty(),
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
                QButton(
                    text = "点亮这颗星",
                    onClick = { store.lightUp(node, note, System.currentTimeMillis()) },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Lg,
                    icon = QIcons.sparkle,
                    enabled = note.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (note.trim().isEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("先写一句话，按钮就会亮起来", style = QType.small, color = c.inkFaint)
                }
            }
        }
    }
}
