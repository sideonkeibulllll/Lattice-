package com.yiyan.lattice.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.CustomMapInfo
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 星域选择器：星图页顶部标题点开。
 * 内置六科 + 我的星域一起列：置顶在最上，然后按最近打开排序；支持搜索；归档的单独收起。
 */
@Composable
fun DomainPickerDialog(
    domains: List<CustomMapInfo>,
    activeKey: String?,
    onSelect: (String) -> Unit,
    onBuiltin: () -> Unit,
    onTogglePin: (CustomMapInfo) -> Unit,
    onToggleArchive: (CustomMapInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = LocalQ.current
    var query by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    val filtered = domains.filter {
        query.isBlank() || it.title.contains(query.trim(), ignoreCase = true)
    }
    val pinned = filtered.filter { it.pinned && !it.archived }
    val active = filtered.filter { !it.pinned && !it.archived }
        .sortedByDescending { it.lastOpenedAt }
        .let { list -> list.partition { it.key == activeKey }.let { (cur, rest) -> cur + rest } }
    val archived = filtered.filter { it.archived }.sortedByDescending { it.lastOpenedAt }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        titleContentColor = c.ink,
        textContentColor = c.inkSoft,
        title = { Text("切换星域", style = QType.h3, color = c.ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                QTextField(
                    value = query,
                    onValueChange = { query = it.take(30) },
                    placeholder = "搜索星域名",
                    minLines = 1,
                )
                Spacer(Modifier.height(10.dp))

                @Composable
                fun domainRow(info: CustomMapInfo) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = androidx.compose.material3.ripple(color = c.primary),
                                ) { onSelect(info.key) },
                        ) {
                            Text(
                                info.title,
                                style = QType.sub,
                                color = if (info.key == activeKey) c.primary else c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                buildString {
                                    append("v${info.version} · ${info.subjectCount} 张星图 · ${info.nodeCount} 颗星")
                                    if (info.lastOpenedAt > 0L) {
                                        append(" · ").append(
                                            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(info.lastOpenedAt)),
                                        )
                                    }
                                },
                                style = QType.monoSmall,
                                color = c.inkFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        QButton(
                            text = if (info.pinned) "已置顶" else "置顶",
                            onClick = { onTogglePin(info) },
                            variant = if (info.pinned) BtnVariant.Tonal else BtnVariant.Ghost,
                            size = BtnSize.Sm,
                        )
                        Spacer(Modifier.width(6.dp))
                        QButton(
                            text = if (info.archived) "取消归档" else "归档",
                            onClick = { onToggleArchive(info) },
                            variant = BtnVariant.Ghost,
                            size = BtnSize.Sm,
                        )
                    }
                }

                Text("内置六科", style = QType.label, color = c.inkSoft)
                Spacer(Modifier.height(2.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = androidx.compose.material3.ripple(color = c.primary),
                        ) { onBuiltin() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("内置六科", style = QType.sub, color = c.ink)
                        Text("语文 · 数学 · 英语 · 物理 · 化学 · 政治", style = QType.monoSmall, color = c.inkFaint)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("我的星域", style = QType.label, color = c.inkSoft)
                if (pinned.isEmpty() && active.isEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("（还没有可用的星域，去「我的 → 星域」导入）", style = QType.monoSmall, color = c.inkFaint)
                }
                pinned.forEach { domainRow(it) }
                active.forEach { domainRow(it) }

                if (archived.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (showArchived) "已归档（${archived.size}）▾" else "已归档（${archived.size}）▸",
                        style = QType.label,
                        color = c.inkSoft,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null,
                            ) { showArchived = !showArchived },
                    )
                    if (showArchived) archived.forEach { domainRow(it) }
                }
            }
        },
        confirmButton = {
            QButton(
                text = "完成",
                onClick = onDismiss,
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
            )
        },
    )
}
