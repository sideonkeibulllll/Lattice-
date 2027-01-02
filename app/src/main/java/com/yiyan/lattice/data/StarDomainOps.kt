package com.yiyan.lattice.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 名词约定（v1.11.0 起，全 App 统一）：
 * - 星域：一份独立的「包」（StarMapStore.MapEntry + 一个 namespace），进度/配图/备份按它隔离；
 * - 星图：星域内的一个分区（节点的 subject），由星图页顶部 chips 切换；
 * - 组：星图内的章节（节点的 category）。
 *
 * 本文件是星域结构操作与进度数据迁移的纯逻辑：不碰 Android，JVM 可直接单测。
 * 进度数据 schema 见 ProgressStore.buildRoot()：
 *   groupDiag{组键:档位} records{节点id:记录} fogged[节点id] diagMeta{组键:{at,by}} nodeMeta{节点id:{state,at,by}}
 */
data class StarDomainModel(
    val title: String,
    val nodes: List<KnowledgeNode>,
    val prereqs: Map<String, List<String>>,
)

/** 一次结构操作的结果：model 是操作后的星域；其余字段告诉调用方要迁移/清理哪些进度 */
data class StarDomainOutcome(
    val model: StarDomainModel,
    val removedNodeIds: Set<String> = emptySet(),
    val addedNodeIds: Set<String> = emptySet(),
    val updatedNodeIds: Set<String> = emptySet(),
    val removedGroupKeys: Set<String> = emptySet(),
    /** 组键改名映射（星图改名时：旧 subject|category → 新 subject|category） */
    val groupRenames: Map<String, String> = emptyMap(),
    val addedEdgeCount: Int = 0,
)

object StarDomainOps {

    /** 星图列表：按节点数组里首次出现的顺序 */
    fun subjectsOf(nodes: List<KnowledgeNode>): List<String> = nodes.map { it.subject }.distinct()

    /**
     * 找出「被删的星图」对应 APK 预置里的哪张星图：
     * 先按同名 subject 精确匹配；找不到（星图被改过名）时按被删节点 id 的交集找命中最多的一张。
     * 返回 null 表示这份预置里没有对应星图（删的不是预置星图）。
     */
    fun matchDeletedPresetSubject(
        preset: StarDomainModel,
        deletedSubject: String,
        removedNodeIds: Set<String>,
    ): String? {
        val subjects = subjectsOf(preset.nodes)
        if (subjects.isEmpty()) return null
        if (deletedSubject in subjects) return deletedSubject
        if (removedNodeIds.isEmpty()) return null
        val overlap = LinkedHashMap<String, Int>()
        preset.nodes.forEach { n ->
            if (n.id in removedNodeIds) overlap[n.subject] = (overlap[n.subject] ?: 0) + 1
        }
        return overlap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key
    }

    /** 去掉端点已不存在的边、自环与重复边 */
    fun prune(nodes: List<KnowledgeNode>, prereqs: Map<String, List<String>>): Map<String, List<String>> {
        val ids = nodes.map { it.id }.toHashSet()
        val out = LinkedHashMap<String, List<String>>()
        prereqs.forEach { (to, from) ->
            if (to !in ids) return@forEach
            val kept = from.filter { it in ids && it != to }.distinct()
            if (kept.isNotEmpty()) out[to] = kept
        }
        return out
    }

    /**
     * 把 incoming 并入 target（「加入现有星域」/「合并星域」）：
     * - 不存在于 target 的节点追加（新节点按原顺序排在后面，新星图自然出现在 chips 末尾）；
     * - 同 id 同星图：用新定义覆盖；同 id 不同星图：报错，绝不静默改名。
     * 星域名沿用 target。
     */
    fun append(target: StarDomainModel, incoming: StarDomainModel): StarDomainOutcome {
        val existing = target.nodes.associateBy { it.id }
        val added = ArrayList<KnowledgeNode>()
        val updated = ArrayList<KnowledgeNode>()
        incoming.nodes.forEach { n ->
            val old = existing[n.id]
            when {
                old == null -> added.add(n)
                old.subject == n.subject -> updated.add(n)
                else -> throw IllegalArgumentException(
                    "节点 id「${n.id}」在星域里属于星图「${old.subject}」，要加入的却在星图「${n.subject}」；请给其中一方换一个 id",
                )
            }
        }
        val replaced = updated.associateBy { it.id }
        val merged = target.nodes.map { replaced[it.id] ?: it } + added
        val edges = LinkedHashMap<String, List<String>>()
        target.prereqs.forEach { (to, from) -> edges[to] = from }
        incoming.prereqs.forEach { (to, from) ->
            edges[to] = (edges[to].orEmpty() + from).distinct()
        }
        val pruned = prune(merged, edges)
        val before = prune(target.nodes, target.prereqs).values.sumOf { it.size }
        val after = pruned.values.sumOf { it.size }
        return StarDomainOutcome(
            model = StarDomainModel(target.title, merged, pruned),
            addedNodeIds = added.map { it.id }.toSet(),
            updatedNodeIds = updated.filter { existing[it.id] != it }.map { it.id }.toSet(),
            addedEdgeCount = (after - before).coerceAtLeast(0),
        )
    }

    fun renameStarMap(domain: StarDomainModel, oldSubject: String, newSubject: String): StarDomainOutcome {
        val name = newSubject.trim()
        require(name.isNotEmpty()) { "星图名不能为空" }
        require(name != oldSubject) { "新名字和原来一样" }
        val subjects = subjectsOf(domain.nodes)
        require(oldSubject in subjects) { "找不到星图「$oldSubject」" }
        require(name !in subjects) { "星域里已经有一张叫「$name」的星图了" }
        val nodes = domain.nodes.map { if (it.subject == oldSubject) it.copy(subject = name) else it }
        val renames = domain.nodes.filter { it.subject == oldSubject }.map { it.groupKey }.distinct()
            .associateWith { name + it.removePrefix(oldSubject) }
        return StarDomainOutcome(
            model = StarDomainModel(domain.title, nodes, domain.prereqs),
            groupRenames = renames,
        )
    }

    private fun requireRemovable(domain: StarDomainModel, subject: String) {
        val subjects = subjectsOf(domain.nodes)
        require(subject in subjects) { "找不到星图「$subject」" }
        require(subjects.size > 1) { "星域至少要保留一张星图；想整个删掉请用「删除星域」" }
    }

    fun deleteStarMap(domain: StarDomainModel, subject: String): StarDomainOutcome {
        requireRemovable(domain, subject)
        val keep = domain.nodes.filter { it.subject != subject }
        val removed = domain.nodes.filter { it.subject == subject }
        return StarDomainOutcome(
            model = StarDomainModel(domain.title, keep, prune(keep, domain.prereqs)),
            removedNodeIds = removed.map { it.id }.toSet(),
            removedGroupKeys = removed.map { it.groupKey }.toSet(),
        )
    }

    /** 把一张星图移出成独立星域：返回（原星域操作结果，新星域模型） */
    fun extractStarMap(
        domain: StarDomainModel,
        subject: String,
        newTitle: String,
    ): Pair<StarDomainOutcome, StarDomainModel> {
        requireRemovable(domain, subject)
        val part = domain.nodes.filter { it.subject == subject }
        val model = StarDomainModel(newTitle.trim().ifBlank { subject }, part, prune(part, domain.prereqs))
        return deleteStarMap(domain, subject) to model
    }

    /** 按给定星图顺序重排节点（决定顶部 chips 的顺序）；没列到的星图排在最后 */
    fun reorderStarMaps(domain: StarDomainModel, order: List<String>): StarDomainModel {
        val rank = HashMap<String, Int>()
        order.forEachIndexed { i, s -> rank.putIfAbsent(s, i) }
        val nodes = domain.nodes.withIndex()
            .sortedWith(compareBy({ rank[it.value.subject] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
        return StarDomainModel(domain.title, nodes, domain.prereqs)
    }

    /** 新旧两版节点按 id 对齐后，得到 组键 的改名映射（星图改名时组键会跟着变） */
    fun groupKeyMapByNode(oldNodes: List<KnowledgeNode>, newNodes: List<KnowledgeNode>): Map<String, String> {
        val newById = newNodes.associateBy { it.id }
        val out = LinkedHashMap<String, String>()
        oldNodes.forEach { o ->
            val n = newById[o.id] ?: return@forEach
            if (o.groupKey !in out) out[o.groupKey] = n.groupKey
        }
        return out
    }

    /* ------------------------------------------------------------------ */
    /* 进度数据迁移                                                        */
    /* ------------------------------------------------------------------ */

    data class ProgressMerge(val raw: String, val movedNodes: Int, val movedGroups: Int)

    private fun rootOrNull(raw: String?): JSONObject? =
        if (raw.isNullOrBlank()) null else runCatching { JSONObject(raw) }.getOrNull()

    private fun emptyRoot(): JSONObject = JSONObject().apply {
        put("groupDiag", JSONObject())
        put("records", JSONObject())
        put("fogged", JSONArray())
        put("diagMeta", JSONObject())
        put("nodeMeta", JSONObject())
    }

    private fun obj(o: JSONObject, key: String): JSONObject =
        o.optJSONObject(key) ?: JSONObject().also { o.put(key, it) }

    private fun arr(o: JSONObject, key: String): JSONArray =
        o.optJSONArray(key) ?: JSONArray().also { o.put(key, it) }

    private fun JSONArray.containsText(text: String): Boolean =
        (0 until length()).any { optString(it) == text }

    private fun stamp(at: Long, by: String): JSONObject = JSONObject().apply {
        put("at", at)
        put("by", by)
    }

    /** 一颗星当前数据的时间戳：nodeMeta 优先，旧数据退回点亮时间 */
    private fun nodeStamp(root: JSONObject, id: String): Long {
        val m = root.optJSONObject("nodeMeta")?.optJSONObject(id)
        if (m != null && m.optLong("at", 0L) > 0L) return m.optLong("at")
        return root.optJSONObject("records")?.optJSONObject(id)?.optLong("litAt", 0L) ?: 0L
    }

    private fun groupStamp(root: JSONObject, key: String): Long =
        root.optJSONObject("diagMeta")?.optJSONObject(key)?.optLong("at", 0L) ?: 0L

    /**
     * 把 source 里的单元格并进 target（后写胜出，逐格比较时间戳）。
     * acceptNode / acceptGroup 决定哪些单元格要搬；groupMap 把 source 的组键翻译成 target 的组键。
     * 两边原始数据可以为空（null = 还没有任何进度）。
     */
    fun progressMerge(
        targetRaw: String?,
        sourceRaw: String?,
        acceptNode: (String) -> Boolean,
        acceptGroup: (String) -> Boolean,
        groupMap: (String) -> String,
    ): ProgressMerge {
        val target = rootOrNull(targetRaw) ?: emptyRoot()
        val source = rootOrNull(sourceRaw) ?: return ProgressMerge(target.toString(), 0, 0)
        var movedNodes = 0
        var movedGroups = 0

        val tRecords = obj(target, "records")
        val tNodeMeta = obj(target, "nodeMeta")
        val sRecords = obj(source, "records")
        val sFog = source.optJSONArray("fogged") ?: JSONArray()
        val sNodeMeta = obj(source, "nodeMeta")

        fun setFog(id: String, on: Boolean) {
            val fog = arr(target, "fogged")
            val kept = JSONArray()
            for (i in 0 until fog.length()) if (fog.optString(i) != id) kept.put(fog.optString(i))
            if (on) kept.put(id)
            target.put("fogged", kept)
        }

        // 1) 清空墓碑：source 里被清掉的格子，时间戳更新时把 target 的也清掉
        val metaKeys = sNodeMeta.keys()
        while (metaKeys.hasNext()) {
            val id = metaKeys.next()
            val m = sNodeMeta.optJSONObject(id) ?: continue
            if (m.optString("state") != "none" || !acceptNode(id)) continue
            if (m.optLong("at", 0L) > nodeStamp(target, id)) {
                tRecords.remove(id)
                setFog(id, false)
                tNodeMeta.put(id, m)
            }
        }
        // 2) 点亮的星
        val recKeys = sRecords.keys()
        while (recKeys.hasNext()) {
            val id = recKeys.next()
            if (!acceptNode(id)) continue
            val rec = sRecords.optJSONObject(id) ?: continue
            val meta = sNodeMeta.optJSONObject(id)
            val at = meta?.optLong("at", 0L) ?: rec.optLong("litAt", 0L)
            if (at >= nodeStamp(target, id)) {
                if (!tRecords.has(id)) movedNodes++
                tRecords.put(id, rec)
                setFog(id, false)
                tNodeMeta.put(id, meta ?: stamp(rec.optLong("litAt", 0L), ""))
            }
        }
        // 3) 退回雾区的星
        for (i in 0 until sFog.length()) {
            val id = sFog.optString(i)
            if (!acceptNode(id)) continue
            val meta = sNodeMeta.optJSONObject(id)
            val at = meta?.optLong("at", 0L) ?: 0L
            if (at >= nodeStamp(target, id)) {
                val fresh = !arr(target, "fogged").containsText(id) && !tRecords.has(id)
                if (fresh) movedNodes++
                tRecords.remove(id)
                setFog(id, true)
                tNodeMeta.put(id, meta ?: stamp(0L, ""))
            }
        }
        // 4) 摸底（按组）
        val sDiag = obj(source, "groupDiag")
        val sDiagMeta = obj(source, "diagMeta")
        val tDiag = obj(target, "groupDiag")
        val tDiagMeta = obj(target, "diagMeta")
        val clearKeys = sDiagMeta.keys()
        while (clearKeys.hasNext()) {
            val gk = clearKeys.next()
            if (sDiag.has(gk) || !acceptGroup(gk)) continue
            val m = sDiagMeta.optJSONObject(gk) ?: continue
            val nk = groupMap(gk)
            if (m.optLong("at", 0L) > groupStamp(target, nk)) {
                tDiag.remove(nk)
                tDiagMeta.put(nk, m)
            }
        }
        val diagKeys = sDiag.keys()
        while (diagKeys.hasNext()) {
            val gk = diagKeys.next()
            if (!acceptGroup(gk)) continue
            val nk = groupMap(gk)
            val m = sDiagMeta.optJSONObject(gk)
            val at = m?.optLong("at", 0L) ?: 0L
            if (at >= groupStamp(target, nk)) {
                if (!tDiag.has(nk)) movedGroups++
                tDiag.put(nk, sDiag.get(gk))
                tDiagMeta.put(nk, m ?: stamp(0L, ""))
            }
        }
        return ProgressMerge(target.toString(), movedNodes, movedGroups)
    }

    /** 删除一组节点/组的进度，并留下「已清空」墓碑，让同步能把删除传给另一台设备 */
    fun progressRemove(
        raw: String?,
        nodeIds: Set<String>,
        groupKeys: Set<String>,
        stampAt: Long,
        stampBy: String,
    ): String? {
        val root = rootOrNull(raw) ?: return null
        val records = obj(root, "records")
        val nodeMeta = obj(root, "nodeMeta")
        nodeIds.forEach { id ->
            val had = records.has(id)
            records.remove(id)
            val fog = arr(root, "fogged")
            val kept = JSONArray()
            for (i in 0 until fog.length()) if (fog.optString(i) != id) kept.put(fog.optString(i))
            root.put("fogged", kept)
            if (had || nodeMeta.has(id)) nodeMeta.put(id, JSONObject().apply {
                put("state", "none")
                put("at", stampAt)
                put("by", stampBy)
            })
        }
        val diag = obj(root, "groupDiag")
        val diagMeta = obj(root, "diagMeta")
        groupKeys.forEach { gk ->
            val had = diag.has(gk)
            diag.remove(gk)
            if (had || diagMeta.has(gk)) diagMeta.put(gk, stamp(stampAt, stampBy))
        }
        return root.toString()
    }

    /** 星图改名：组键跟着改，旧键留墓碑 */
    fun progressRenameGroups(
        raw: String?,
        renames: Map<String, String>,
        stampAt: Long,
        stampBy: String,
    ): String? {
        val root = rootOrNull(raw) ?: return null
        if (renames.isEmpty()) return raw
        val diag = obj(root, "groupDiag")
        val diagMeta = obj(root, "diagMeta")
        renames.forEach { (old, new) ->
            val level = if (diag.has(old)) diag.get(old) else null
            val m = diagMeta.optJSONObject(old)
            diag.remove(old)
            diagMeta.remove(old)
            diagMeta.put(old, stamp(stampAt, stampBy))
            if (level != null) {
                val oldTarget = diagMeta.optJSONObject(new)
                if (!diag.has(new) || (m?.optLong("at", 0L) ?: 0L) >= (oldTarget?.optLong("at", 0L) ?: 0L)) {
                    diag.put(new, level)
                    diagMeta.put(new, m ?: stamp(0L, ""))
                }
            }
        }
        return root.toString()
    }

    /** 取出若干节点当前记录里引用的配图文件名（删星图/合并后要清掉或搬走） */
    fun imageFilesOf(raw: String?, nodeIds: Set<String>): List<String> {
        val root = rootOrNull(raw) ?: return emptyList()
        val recs = root.optJSONObject("records") ?: return emptyList()
        val out = ArrayList<String>()
        nodeIds.forEach { id ->
            val arr = recs.optJSONObject(id)?.optJSONArray("imageFiles") ?: return@forEach
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        return out
    }
}
