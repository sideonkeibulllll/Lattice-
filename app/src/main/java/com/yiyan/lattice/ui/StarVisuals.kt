package com.yiyan.lattice.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yiyan.lattice.data.StarState
import com.yiyan.lattice.theme.LocalQ
import com.yiyan.lattice.theme.QEase
import com.yiyan.lattice.theme.QRadius
import com.yiyan.lattice.theme.QType

/** 柔光背景：底色 + 两团主色径向光晕，一次性绘制 */
@Composable
fun LatticeBackdrop(modifier: Modifier = Modifier) {
    val c = LocalQ.current
    Canvas(modifier) {
        drawRect(brush = Brush.verticalGradient(listOf(c.bg, c.bg)))
        val r1 = size.width * 1.05f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c.primary.copy(alpha = if (c.dark) 0.12f else 0.10f), Color.Transparent),
                center = Offset(size.width * 0.94f, size.height * 0.04f),
                radius = r1,
            ),
            radius = r1,
            center = Offset(size.width * 0.94f, size.height * 0.04f),
        )
        val r2 = size.width * 0.95f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c.primary.copy(alpha = if (c.dark) 0.07f else 0.06f), Color.Transparent),
                center = Offset(size.width * 0.02f, size.height * 0.56f),
                radius = r2,
            ),
            radius = r2,
            center = Offset(size.width * 0.02f, size.height * 0.56f),
        )
    }
}

/** 星点：星图上的一个知识节点 */
@Composable
fun StarDot(state: StarState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.82f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 1400f),
        label = "starScale",
    )
    val dotColor: Color = when (state) {
        StarState.Unknown -> c.surfaceHigh
        StarState.Black -> c.inkFaint.copy(alpha = 0.42f)
        StarState.Fog -> c.warning
        StarState.Lit -> c.primary
        StarState.Dim -> c.primary.copy(alpha = 0.22f)
    }
    val ring: Color? = when (state) {
        StarState.Unknown -> c.line
        StarState.Dim -> c.primary
        else -> null
    }
    val dotSize: Dp = when (state) {
        StarState.Lit -> 15.dp
        StarState.Dim -> 13.dp
        else -> 11.dp
    }
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(36.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = c.primary),
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(dotSize)
                .clip(CircleShape)
                .background(dotColor)
                .then(if (ring != null) Modifier.border(1.5.dp, ring, CircleShape) else Modifier),
        )
    }
}

/** 图例项 */
@Composable
fun LegendItem(color: Color, label: String, ring: Color? = null) {
    val c = LocalQ.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
                .then(if (ring != null) Modifier.border(1.5.dp, ring, CircleShape) else Modifier),
        )
        Spacer(Modifier.width(5.dp))
        Text(label, style = QType.label, color = c.inkSoft, maxLines = 1)
    }
}

/** 线性进度条 */
@Composable
fun QProgressBar(progress: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    val c = LocalQ.current
    val p = progress.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(c.surfaceHigh),
    ) {
        if (p > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(p)
                    .height(height)
                    .clip(CircleShape)
                    .background(c.primary),
            )
        }
    }
}

/** 青岚风格输入框：surfaceLow 底 + 1dp 描边，聚焦变主色 */
@Composable
fun QTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    minLines: Int = 2,
    maxLength: Int = 120,
) {
    val c = LocalQ.current
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) c.primary else c.line,
        animationSpec = tween(180, easing = QEase.standard),
        label = "tfBorder",
    )
    val borderW = if (focused) 1.5.dp else 1.dp
    val shape = RoundedCornerShape(QRadius.md)
    BasicTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        textStyle = QType.body.copy(color = c.ink),
        cursorBrush = SolidColor(c.primary),
        minLines = minLines,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(c.surfaceLow)
                    .border(borderW, borderColor, shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (value.isEmpty()) {
                    Text(placeholder, style = QType.body, color = c.inkFaint)
                }
                inner()
            }
        },
    )
}

/** 状态标签文字 */
fun StarState.label(): String = when (this) {
    StarState.Unknown -> "未探索"
    StarState.Black -> "黑域"
    StarState.Fog -> "微光"
    StarState.Lit -> "已点亮"
    StarState.Dim -> "变暗了"
}

/** 底部导航项 */
data class NavItem(val label: String, val icon: ImageVector, val badge: Int = 0)

/** 底部导航：高 64，选中 = primary 图标 + 胶囊 soft 底 + primary 文字 */
@Composable
fun BottomNav(
    current: Int,
    items: List<NavItem>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .fillMaxWidth()
            .background(c.surface)
            .drawBehind {
                drawLine(c.lineSoft, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .navigationBarsPadding()
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, item ->
            val selected = i == current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!selected) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(i)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) c.soft else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            Icon(
                                item.icon,
                                contentDescription = item.label,
                                tint = if (selected) c.primary else c.inkFaint,
                                modifier = Modifier.size(22.dp),
                            )
                            if (item.badge > 0) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-5).dp)
                                        .clip(CircleShape)
                                        .background(c.error)
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = if (item.badge > 99) "99+" else "${item.badge}",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        lineHeight = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.label,
                        style = QType.label,
                        color = if (selected) c.primary else c.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

/** 顶部大标题区 */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalQ.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = QType.h1, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = QType.small, color = c.inkSoft)
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}
