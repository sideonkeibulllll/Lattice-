package com.yiyan.lattice.theme

import androidx.compose.ui.graphics.Color
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.NodeRepository

/**
 * 星图配色：
 * - 色相 = 章节（五颜六色，刻意避开绿色）
 * - 浓淡 = 前置就绪度（0% 接近灰淡，100% 最浓）
 * - 绿色只留给「已点亮」，琥珀色留给「现在适合学」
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

    /** 就绪度 0 → 淡（接近中性），1 → 章节色最浓 */
    fun readinessFill(hue: Color, readiness: Float, dark: Boolean): Color {
        val neutral = if (dark) Color(0xFF1A2422) else Color(0xFFF0F3F1)
        val t = 0.16f + 0.84f * readiness.coerceIn(0f, 1f)
        return mix(neutral, hue, t)
    }
}
