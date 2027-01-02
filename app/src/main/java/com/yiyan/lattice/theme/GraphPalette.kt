package com.yiyan.lattice.theme

import androidx.compose.ui.graphics.Color
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeRepository

/**
 * 星图配色（状态优先）：
 * - 已点亮 = 主题色（六套强调色各自成一片星海）
 * - 待复习 = 中性底混 30% 主题色，琥珀虚线提示
 * - 未探索 = 中性雾卡 + 左侧章节色签 + 章节色描边（浓淡 = 前置就绪度）
 * - 章节色只做色签与描边；琥珀只留给「现在适合学」和「只看ta」目标
 */
object GraphPalette {
    private val HUES_LIGHT = listOf(
        Color(0xFF3D5CA8), // 靛蓝
        Color(0xFF7A4C8C), // 紫
        Color(0xFFB44A78), // 玫红
        Color(0xFFB44A33), // 朱砂
        Color(0xFFA86A1E), // 琥珀
        Color(0xFF2A7A8C), // 青蓝
        Color(0xFF8A5A2B), // 赭石
        Color(0xFF4A5E7A), // 蓝灰
    )

    private val HUES_DARK = listOf(
        Color(0xFFA9BDF4),
        Color(0xFFD3A9E4),
        Color(0xFFF2A8C8),
        Color(0xFFF2A48F),
        Color(0xFFF0C078),
        Color(0xFF8FD3E0),
        Color(0xFFD9B08C),
        Color(0xFFA9BBD4),
    )

    /** 按学科内分组顺序给每个章节一个稳定色相索引 */
    fun buildCategoryIndex(nodes: List<KnowledgeNode>): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (subject in NodeRepository.subjectsOf(nodes)) {
            nodes.filter { it.subject == subject }
                .map { it.category }
                .distinct()
                .forEachIndexed { i, category -> out["$subject|$category"] = i }
        }
        return out
    }

    fun categoryColor(index: Int, dark: Boolean): Color {
        val palette = if (dark) HUES_DARK else HUES_LIGHT
        val i = ((index % palette.size) + palette.size) % palette.size
        return palette[i]
    }

    fun categoryColor(categoryIndex: Map<String, Int>, subject: String, category: String, dark: Boolean): Color {
        return categoryColor(categoryIndex["$subject|$category"] ?: 0, dark)
    }

    /** 已点亮：主题色星体 */
    fun litFill(primary: Color): Color = primary

    /** 待复习：中性底混 30% 主题色，交给琥珀虚线描边提醒 */
    fun dimFill(surfaceLow: Color, primary: Color): Color = mix(surfaceLow, primary, 0.30f)

    /** 未探索：中性雾卡，章节色只渗入一点点色温 */
    fun fogFill(surfaceLow: Color, hue: Color): Color = mix(surfaceLow, hue, 0.07f)

    /** 未探索描边透明度：0 → 0.16（雾），1 → 0.66（前置齐了） */
    fun fogStrokeAlpha(readiness: Float): Float = 0.16f + 0.5f * readiness.coerceIn(0f, 1f)
}
