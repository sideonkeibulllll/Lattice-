package com.yiyan.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeRepository
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.theme.ACCENTS
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.ModeSetting
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType
import com.yiyan.lattice.theme.buildPalette

@Composable
fun MeScreen(
    nodes: List<KnowledgeNode>,
    store: ProgressStore,
    now: Long,
    accentId: String,
    modeSetting: ModeSetting,
    dark: Boolean,
    onAccent: (String) -> Unit,
    onMode: (ModeSetting) -> Unit,
    onOpenDiagnose: () -> Unit,
    bottomPadding: Dp,
) {
    val c = LocalQ.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val total = nodes.size
    val lit = nodes.count {
        val s = store.stateOf(it, now)
        s == StarState.Lit || s == StarState.Dim
    }
    val explored = nodes.count { store.stateOf(it, now) != StarState.Unknown }
    var confirmReset by remember { mutableStateOf(false) }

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
            ScreenHeader(title = "我的", subtitle = "Lattice · 知识星图")
        }

        item(key = "stats") {
            Panel(padding = 16.dp) {
                Row(Modifier.fillMaxWidth()) {
                    StatCell(value = lit, label = "已点亮", modifier = Modifier.weight(1f))
                    StatCell(value = explored, label = "已探索", modifier = Modifier.weight(1f))
                    StatCell(value = total, label = "总节点", modifier = Modifier.weight(1f))
                }
            }
        }

        item(key = "subject-title") {
            SubHead(title = "六科星域", note = "LIT / TOTAL")
        }

        items(NodeRepository.SUBJECTS.size, key = { "sub-$it" }) { idx ->
            val s = NodeRepository.SUBJECTS[idx]
            val subNodes = nodes.filter { it.subject == s }
            val subLit = subNodes.count {
                val st = store.stateOf(it, now)
                st == StarState.Lit || st == StarState.Dim
            }
            Panel(padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s, style = QType.sub, color = c.ink, modifier = Modifier.weight(1f))
                        Text(
                            "$subLit / ${subNodes.size}",
                            style = QType.mono,
                            color = if (subLit > 0) c.primary else c.inkFaint,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    QProgressBar(
                        progress = if (subNodes.isEmpty()) 0f else subLit.toFloat() / subNodes.size,
                    )
                }
            }
        }

        item(key = "appearance-title") {
            SubHead(title = "外观", note = "APPEARANCE")
        }

        item(key = "mode") {
            Panel(padding = 14.dp) {
                Column {
                    Text("明暗模式", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    Segmented(
                        options = listOf("浅色", "深色", "跟随系统"),
                        selected = when (modeSetting) {
                            ModeSetting.Light -> 0
                            ModeSetting.Dark -> 1
                            ModeSetting.System -> 2
                        },
                        onSelect = {
                            onMode(
                                when (it) {
                                    0 -> ModeSetting.Light
                                    1 -> ModeSetting.Dark
                                    else -> ModeSetting.System
                                }
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("强调色", style = QType.label, color = c.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    WrapRow(h = 8.dp, v = 8.dp) {
                        ACCENTS.forEach { a ->
                            val pal = remember(a, dark) { buildPalette(a, dark) }
                            val selected = a.id == accentId
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) pal.container else c.surfaceLow)
                                    .border(
                                        if (selected) 1.5.dp else 1.dp,
                                        if (selected) pal.primary else c.line,
                                        CircleShape,
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(color = pal.primary),
                                    ) { onAccent(a.id) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(pal.primary))
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    a.name,
                                    style = QType.label,
                                    color = if (selected) pal.onContainer else c.ink,
                                )
                                if (selected) {
                                    Spacer(Modifier.width(5.dp))
                                    Icon(
                                        QIcons.check,
                                        contentDescription = null,
                                        tint = pal.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "learning-title") {
            SubHead(title = "学习", note = "LEARNING")
        }

        item(key = "learning") {
            Panel(padding = 14.dp) {
                Column {
                    Text(
                        "不知道自己哪里不会？重新做一次摸底，星图会重新标出黑域、微光和亮星。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        text = "重新摸底",
                        onClick = onOpenDiagnose,
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.eye,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "data-title") {
            SubHead(title = "数据", note = "DATA")
        }

        item(key = "data") {
            Panel(padding = 14.dp) {
                Column {
                    Text(
                        "诊断结果、点亮的星和写下的一句话都只存在这台手机里，不会上传。",
                        style = QType.small,
                        color = c.inkSoft,
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        text = "清空学习记录",
                        onClick = { confirmReset = true },
                        variant = BtnVariant.Danger,
                        size = BtnSize.Sm,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "about") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Lattice 1.0.0", style = QType.mono, color = c.inkFaint)
                Spacer(Modifier.height(4.dp))
                Text(
                    "把高中六科的知识，画成一片能被你亲手点亮的星空。",
                    style = QType.small,
                    color = c.inkFaint,
                )
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.inkSoft,
            title = { Text("清空学习记录？", style = QType.h3, color = c.ink) },
            text = {
                Text(
                    "诊断结果、点亮的星和写下的一句话都会消失，无法恢复。",
                    style = QType.small,
                    color = c.inkSoft,
                )
            },
            confirmButton = {
                QButton(
                    text = "清空",
                    onClick = {
                        store.resetAll()
                        confirmReset = false
                    },
                    variant = BtnVariant.Danger,
                    size = BtnSize.Sm,
                )
            },
            dismissButton = {
                QButton(
                    text = "取消",
                    onClick = { confirmReset = false },
                    variant = BtnVariant.Ghost,
                    size = BtnSize.Sm,
                )
            },
        )
    }
}

@Composable
private fun StatCell(value: Int, label: String, modifier: Modifier = Modifier) {
    val c = LocalQ.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = QType.num, color = c.primary)
        Spacer(Modifier.height(2.dp))
        Text(label, style = QType.label, color = c.inkSoft)
    }
}
