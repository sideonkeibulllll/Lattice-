package com.yiyan.lattice.data

import org.json.JSONArray

/**
 * 一颗「知识星辰」。
 * 每个节点对应 B 站某个合集里的一个分 P 视频，可回溯到原视频。
 */
data class KnowledgeNode(
    val id: String,
    val subject: String,
    val category: String,
    val name: String,
    val level: String,
    val tier: String,
    val book: String,
    val chapter: String,
    val section: Int,
    val bvid: String,
    val aid: Long = 0,
    val page: Int,
    val part: String,
    val durationSec: Int = 0,
    val duration: String = "",
    /** 自定义星图里直接填的视频链接（如 https://b23.tv/xxx），非空时优先使用 */
    val customVideoUrl: String = "",
    /** 节点描述：星图 JSON 里预写的介绍文字，显示在详情页标题下方；JSON 里也可写别名 desc */
    val description: String = "",
) {
    /** 分组键：学科 + 分组名 */
    val groupKey: String get() = "$subject|$category"

    /** 视频链接：自定义星图用导入的链接；内置六科第 1 P 是纯 https + BV 号，多 P 带 ?p= */
    val videoUrl: String
        get() = when {
            customVideoUrl.isNotBlank() -> customVideoUrl
            page <= 1 -> "https://www.bilibili.com/video/$bvid"
            else -> "https://www.bilibili.com/video/$bvid?p=$page"
        }

    /** B 站 App 官方唤端深链：bilibili://video/{avid}?page={分P下标，从 0 开始}（取自 B 站移动网页 openapp 脚本） */
    val appUri: String?
        get() = if (aid > 0) "bilibili://video/$aid?page=${(page - 1).coerceAtLeast(0)}" else null

    /** 难度标签：优先 tier（基础/进阶/挑战），否则 level（易/中档/拔高），都没有则为空 */
    val difficulty: String
        get() = when {
            tier.isNotBlank() && tier != "未标注" -> tier
            level.isNotBlank() && level != "未标注" -> level
            else -> ""
        }
}

fun parseNodes(json: String): List<KnowledgeNode> {
    val arr = JSONArray(json)
    val out = ArrayList<KnowledgeNode>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        out.add(
            KnowledgeNode(
                id = o.optString("id"),
                subject = o.optString("subject"),
                category = o.optString("category"),
                name = o.optString("name"),
                level = o.optString("level"),
                tier = o.optString("tier"),
                book = o.optString("book"),
                chapter = o.optString("chapter"),
                section = o.optInt("section"),
                bvid = o.optString("bvid"),
                aid = o.optLong("aid"),
                page = o.optInt("page"),
                part = o.optString("part"),
                durationSec = o.optInt("durationSec"),
                duration = o.optString("duration"),
                description = o.optString("description").trim().ifBlank { o.optString("desc").trim() },
            )
        )
    }
    return out
}

object NodeRepository {
    val SUBJECTS = listOf("语文", "数学", "英语", "物理", "化学", "政治")

    fun load(context: android.content.Context): List<KnowledgeNode> {
        val json = context.assets.open("nodes.json").bufferedReader().use { it.readText() }
        return parseNodes(json)
    }

    /** 按当前节点集合动态取学科顺序（自定义星图不一定是六科） */
    fun subjectsOf(nodes: List<KnowledgeNode>): List<String> =
        nodes.map { it.subject }.distinct()
}

/** 一个分组（教材章节 / 专题） */
data class NodeGroup(
    val key: String,
    val subject: String,
    val category: String,
    val book: String,
    val nodes: List<KnowledgeNode>,
)

fun buildGroups(nodes: List<KnowledgeNode>, subject: String): List<NodeGroup> {
    val byCategory = LinkedHashMap<String, MutableList<KnowledgeNode>>()
    nodes.filter { it.subject == subject }.forEach { n ->
        byCategory.getOrPut(n.category) { mutableListOf() }.add(n)
    }
    return byCategory.map { (category, list) ->
        NodeGroup(
            key = "$subject|$category",
            subject = subject,
            category = category,
            book = list.firstOrNull { it.book.isNotBlank() }?.book ?: "",
            nodes = list,
        )
    }
}
