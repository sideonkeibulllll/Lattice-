package com.yiyan.lattice.data

import android.content.Context
import org.json.JSONObject

/** 一个节点的前置就绪度：只是推荐信号，不做硬锁 */
data class PrereqReadiness(
    val ratio: Float,
    val ready: Int,
    val total: Int,
) {
    val isReady: Boolean get() = total == 0 || ready >= total
    val missing: Int get() = (total - ready).coerceAtLeast(0)
}

/** 时间成本：本节时长 + 还没点亮的前置时长 */
data class LearningTimeCost(
    val ownSec: Int,
    val remainingPrereqSec: Int,
    val totalSec: Int,
    val remainingPrereqCount: Int,
)

/** 紧凑时长：1h20m / 45m */
fun formatDurationShort(sec: Int): String {
    if (sec <= 0) return ""
    val h = sec / 3600
    val m = ((sec % 3600) + 59) / 60
    return when {
        h > 0 && m > 0 -> "${h}h${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

/** 中文时长：1 小时 20 分钟 / 45 分钟 */
fun formatDurationZh(sec: Int): String {
    if (sec <= 0) return "0 分钟"
    val h = sec / 3600
    val m = ((sec % 3600) + 59) / 60
    return when {
        h > 0 && m > 0 -> "$h 小时 $m 分钟"
        h > 0 -> "$h 小时"
        else -> "$m 分钟"
    }
}

/**
 * 前提条件图：节点之间的「前置 → 后继」关系。
 * 数据来自 assets/prereqs.json，格式：
 * { "version": 1, "prereqs": { "math-035": ["math-033", "math-031"] } }
 */
class PrerequisiteGraph(
    val nodesById: Map<String, KnowledgeNode>,
    private val prereqs: Map<String, List<String>>,
    private val dependents: Map<String, List<String>>,
    val edgeCount: Int,
    val crossSubjectEdgeCount: Int,
) {
    fun node(id: String): KnowledgeNode? = nodesById[id]

    fun prereqsOf(id: String): List<String> = prereqs[id] ?: emptyList()

    fun dependentsOf(id: String): List<String> = dependents[id] ?: emptyList()

    /** 前置就绪度：已点亮（含到期变暗）的直接前置占比；无前置视为 1 */
    fun readiness(id: String, store: ProgressStore, now: Long): PrereqReadiness {
        val ps = prereqsOf(id)
        if (ps.isEmpty()) return PrereqReadiness(1f, 0, 0)
        var ready = 0
        for (p in ps) {
            val node = nodesById[p] ?: continue
            val st = store.stateOf(node, now)
            if (st == StarState.Lit || st == StarState.Dim) ready++
        }
        return PrereqReadiness(ready.toFloat() / ps.size, ready, ps.size)
    }

    /** 所有传递前置（不含自己） */
    fun ancestors(id: String): Set<String> {
        val out = LinkedHashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addAll(prereqsOf(id))
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur == id || !out.add(cur)) continue
            stack.addAll(prereqsOf(cur))
        }
        return out
    }

    /** 所有传递后继（不含自己） */
    fun descendants(id: String): Set<String> {
        val out = LinkedHashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addAll(dependentsOf(id))
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur == id || !out.add(cur)) continue
            stack.addAll(dependentsOf(cur))
        }
        return out
    }

    /** 「只看ta」范围内的节点 id：全部前置 + 自己 + 全部后续 */
    fun focusNodeIds(targetId: String): Set<String> {
        val out = LinkedHashSet<String>()
        out.add(targetId)
        out.addAll(ancestors(targetId))
        out.addAll(descendants(targetId))
        return out
    }

    /** 给定节点集合内部的全部边（from 前置 → to 后继） */
    fun edgesWithin(ids: Set<String>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (to in ids) {
            for (from in prereqsOf(to)) {
                if (from in ids) out.add(from to to)
            }
        }
        return out
    }

    /** 同一学科内部的前置边 */
    fun subjectEdges(subject: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for ((to, list) in prereqs) {
            val toNode = nodesById[to] ?: continue
            if (toNode.subject != subject) continue
            for (from in list) {
                val fromNode = nodesById[from] ?: continue
                if (fromNode.subject == subject) out.add(from to to)
            }
        }
        return out
    }

    /** 某节点是否还有来自其他学科的前置 */
    fun hasExternalPrereq(id: String, subject: String): Boolean {
        return prereqsOf(id).any { p -> nodesById[p]?.subject?.let { it != subject } ?: false }
    }

    /** 时间成本：本节视频时长 + 所有还没点亮（未完成）的传递前置时长 */
    fun timeCost(id: String, store: ProgressStore, now: Long): LearningTimeCost {
        val own = nodesById[id]?.durationSec ?: 0
        var remainingSec = 0
        var remainingCount = 0
        for (ancestorId in ancestors(id)) {
            val n = nodesById[ancestorId] ?: continue
            val st = store.stateOf(n, now)
            if (st != StarState.Lit && st != StarState.Dim) {
                remainingSec += n.durationSec
                remainingCount++
            }
        }
        return LearningTimeCost(
            ownSec = own,
            remainingPrereqSec = remainingSec,
            totalSec = own + remainingSec,
            remainingPrereqCount = remainingCount,
        )
    }

    companion object {
        fun load(context: Context, nodes: List<KnowledgeNode>): PrerequisiteGraph {
            val raw = try {
                context.assets.open("prereqs.json").bufferedReader().use { it.readText() }
            } catch (_: Exception) {
                return fromMap(nodes, emptyMap())
            }
            return try {
                val root = JSONObject(raw)
                val obj = root.optJSONObject("prereqs")
                val map = HashMap<String, List<String>>()
                if (obj != null) {
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = obj.optJSONArray(k) ?: continue
                        val list = ArrayList<String>(arr.length())
                        for (i in 0 until arr.length()) {
                            val id = arr.optString(i)
                            if (id.isNotBlank()) list.add(id)
                        }
                        map[k] = list
                    }
                }
                fromMap(nodes, map)
            } catch (_: Exception) {
                fromMap(nodes, emptyMap())
            }
        }

        fun fromMap(nodes: List<KnowledgeNode>, raw: Map<String, List<String>>): PrerequisiteGraph {
            val nodesById = nodes.associateBy { it.id }
            val ids = nodesById.keys

            // 1. 过滤未知 id、自环、重复项
            val cleaned = HashMap<String, MutableList<String>>(ids.size)
            for (id in ids) cleaned[id] = ArrayList()
            for ((to, list) in raw) {
                if (to !in ids) continue
                val target = cleaned.getValue(to)
                val seen = HashSet<String>()
                for (from in list) {
                    if (from == to || from !in ids || !seen.add(from)) continue
                    target.add(from)
                }
            }

            // 2. Kahn 拓扑排序；若数据里真有环，把环上节点的前置清空，保证运行时一定无环
            val indegree = HashMap<String, Int>(ids.size)
            for (id in ids) indegree[id] = cleaned.getValue(id).size
            val queue = ArrayDeque<String>()
            for (id in ids) if (indegree.getValue(id) == 0) queue.add(id)
            var processed = 0
            val dependentsTmp = HashMap<String, MutableList<String>>(ids.size)
            for (id in ids) dependentsTmp[id] = ArrayList()
            for ((to, list) in cleaned) {
                for (from in list) dependentsTmp.getValue(from).add(to)
            }
            while (queue.isNotEmpty()) {
                val u = queue.removeFirst()
                processed++
                for (v in dependentsTmp.getValue(u)) {
                    val d = indegree.getValue(v) - 1
                    indegree[v] = d
                    if (d == 0) queue.add(v)
                }
            }
            if (processed < ids.size) {
                // 只在数据异常时兜底：剩下的是环里的节点，断开它们的前置
                for (id in ids) {
                    if (indegree.getValue(id) > 0) cleaned.getValue(id).clear()
                }
            }

            // 3. 建反向表 + 统计
            val prereqs = HashMap<String, List<String>>(ids.size)
            val dependents = HashMap<String, MutableList<String>>(ids.size)
            for (id in ids) dependents[id] = ArrayList()
            var edgeCount = 0
            var crossCount = 0
            for (id in ids) {
                val list = cleaned.getValue(id)
                prereqs[id] = list
                edgeCount += list.size
                val toSubject = nodesById.getValue(id).subject
                for (from in list) {
                    dependents.getValue(from).add(id)
                    val fromSubject = nodesById.getValue(from).subject
                    if (fromSubject != toSubject) crossCount++
                }
            }
            return PrerequisiteGraph(
                nodesById = nodesById,
                prereqs = prereqs,
                dependents = dependents,
                edgeCount = edgeCount,
                crossSubjectEdgeCount = crossCount,
            )
        }
    }
}
