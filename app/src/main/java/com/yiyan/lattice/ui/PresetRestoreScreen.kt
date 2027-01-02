package com.yiyan.lattice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.yiyan.lattice.data.StarMapStore
import com.yiyan.lattice.data.StarMapStore.PresetRestoreInfo
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QIcons
import com.yiyan.lattice.theme.QType

/**
 * 启动提醒页：重装 / 升级后如果还有「被删除但 APK 里仍带着」的预置星域，
 * 先进这个页面让主人勾选要不要恢复；没有可恢复的就直接跳过这一页。
 */
@Composable
fun PresetRestoreScreen(
    restoreList: List<PresetRestoreInfo>,
    onConfirm: (List<String>) -> Unit,
    onSkip: () -> Unit,
) {
    val c = LocalQ.current
    val selected = remember { androidx.compose.runtime.mutableStateOf(restoreList.map { it.key }.toSet()) }
    Box(
        Modifier
            .fillMaxSize()
            .padding(20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .verticalScroll(rememberScrollState()),
        ) {
            Text("发现可恢复的预置星域", style = QType.h2, color = c.ink)
            Spacer(Modifier.height(6.dp))
            Text(
                "下面这些预置星域 / 星图之前被删除过，但这个安装包里还带着。勾选想要的，点「导入所选」即可恢复（恢复后是全新的学习进度）；都不需要就点「跳过」。",
                style = QType.small,
                color = c.inkSoft,
            )
            Spacer(Modifier.height(14.dp))
            restoreList.forEach { info ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val on = info.key in selected.value
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .background(if (on) c.primary else c.surface)
                            .border(
                                1.5.dp,
                                if (on) c.primary else c.line,
                                androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                            )
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = androidx.compose.material3.ripple(color = c.primary),
                            ) {
                                selected.value = if (on) selected.value - info.key else selected.value + info.key
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) {
                            androidx.compose.material3.Icon(
                                QIcons.check,
                                contentDescription = null,
                                tint = c.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(info.title, style = QType.sub, color = c.ink)
                        Text(
                            if (info.subject != null) "预置星图 · ${info.presetKey}" else "预置星域 · ${info.key}",
                            style = QType.monoSmall,
                            color = c.inkFaint,
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth()) {
                QButton(
                    text = "跳过",
                    onClick = onSkip,
                    variant = BtnVariant.Outlined,
                    size = BtnSize.Sm,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                QButton(
                    text = "导入所选",
                    onClick = { onConfirm(selected.value.toList()) },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    enabled = selected.value.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "不想再被提醒？到「我的 → 星域」里关闭「启动时提示恢复预置星域」。",
                style = QType.monoSmall,
                color = c.inkFaint,
            )
        }
    }
}
