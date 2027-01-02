package com.yiyan.lattice.sync

import org.json.JSONArray
import org.json.JSONObject

/**
 * 单元格时间戳：at 大者胜；at 相同按 by（设备 id）字典序大者胜。
 * 用来做「按 id 的后写胜出单元格」合并，不依赖服务器时钟。
 */
data class Stamp(val at: Long, val by: String) : Comparable<Stamp> {
    override fun compareTo(other: Stamp): Int {
        val c = at.compareTo(other.at)
        return if (c != 0) c else by.compareTo(other.by)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at)
        put("by", by)
    }

    companion object {
        val ZERO = Stamp(0L, "")
        fun from(o: JSONObject?): Stamp =
            if (o == null) ZERO else Stamp(o.optLong("at", 0L), o.optString("by", ""))
    }
}

/** 可同步的内容类别；手动同步时可选类别，自动同步按类别单独开关 */
enum class SyncCategory(val key: String, val label: String, val note: String, val defaultAuto: Boolean) {
    PROGRESS("progress", "六科进度", "诊断、点亮记录、复习间隔、一句话笔记", true),
    IMAGES("images", "六科配图", "节点配图原图（按文件名补缺，不重复传输）", false),
    TASKS("tasks", "清单画布", "临时任务、锚点、完成状态与位置", false),
    PLAN("plan", "教学阶段", "各科当前教学阶段", false),
    CUSTOM("custom", "自定义星图", "我的星图定义、节点库及各自的进度与配图", false);

    companion object {
        fun fromKey(key: String?): SyncCategory? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 一个同步单元格：id 由 类别|分区|键 组成。
 * - PROGRESS：section = "builtin"，key = "diag:<分组>" / "node:<节点id>"
 * - TASKS：section = "node" / "anchor"，key = 任务 id / 锚点 id
 * - PLAN：section = "subject"，key = 学科名
 * - CUSTOM：section = "map"（星图定义）/ "lib"（节点库）/ "<ns>"（自定义星图进度）
 */
data class SyncCell(
    val category: SyncCategory,
    val section: String,
    val key: String,
    val title: String,
    val desc: String,
    val stamp: Stamp,
    val payload: JSONObject,
    val canBoth: Boolean = false,
) {
    val id: String get() = category.key + "|" + section + "|" + key

    fun toJson(): JSONObject = JSONObject().apply {
        put("c", category.key)
        put("s", section)
        put("k", key)
        put("t", title)
        put("d", desc)
        put("at", stamp.at)
        put("by", stamp.by)
        put("p", payload)
        if (canBoth) put("cb", true)
    }

    companion object {
        fun fromJson(o: JSONObject): SyncCell? {
            val cat = SyncCategory.fromKey(o.optString("c")) ?: return null
            val section = o.optString("s")
            val key = o.optString("k")
            if (key.isEmpty()) return null
            return SyncCell(
                category = cat,
                section = section,
                key = key,
                title = o.optString("t"),
                desc = o.optString("d"),
                stamp = Stamp(o.optLong("at", 0L), o.optString("by", "")),
                payload = o.optJSONObject("p") ?: JSONObject(),
                canBoth = o.optBoolean("cb", false),
            )
        }
    }
}

/** 一份同步状态：id → 单元格 */
data class SyncState(val cells: Map<String, SyncCell> = emptyMap()) {
    fun subset(categories: Set<SyncCategory>): SyncState =
        SyncState(cells.filterValues { it.category in categories })

    fun toJson(): JSONObject {
        val arr = JSONArray()
        cells.values.sortedBy { it.id }.forEach { arr.put(it.toJson()) }
        return JSONObject().apply {
            put("v", 1)
            put("cells", arr)
        }
    }

    companion object {
        val EMPTY = SyncState()

        fun fromJson(o: JSONObject?): SyncState {
            if (o == null) return EMPTY
            val out = HashMap<String, SyncCell>()
            o.optJSONArray("cells")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i)?.let { SyncCell.fromJson(it) } ?: continue
                    out[c.id] = c
                }
            }
            return SyncState(out)
        }
    }
}
