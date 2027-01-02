package com.yiyan.lattice.sync

import org.json.JSONArray
import org.json.JSONObject

/** 冲突单元格的决定方式 */
enum class MergeChoice(val label: String) {
    NEWER("较新"),
    LOCAL("本机"),
    REMOTE("对方"),
    BOTH("合并配图"),
}

enum class DiffKind { LOCAL_ONLY, REMOTE_ONLY, CONFLICT }

data class DiffItem(
    val id: String,
    val category: SyncCategory,
    val kind: DiffKind,
    val title: String,
    val localDesc: String,
    val remoteDesc: String,
    val localAt: Long,
    val remoteAt: Long,
    val canBoth: Boolean,
)

data class DiffGroup(val category: SyncCategory, val items: List<DiffItem>)

data class DiffResult(val groups: List<DiffGroup>, val sameCount: Int) {
    val conflictCount: Int get() = groups.sumOf { g -> g.items.count { it.kind == DiffKind.CONFLICT } }
    val localOnlyCount: Int get() = groups.sumOf { g -> g.items.count { it.kind == DiffKind.LOCAL_ONLY } }
    val remoteOnlyCount: Int get() = groups.sumOf { g -> g.items.count { it.kind == DiffKind.REMOTE_ONLY } }
    val hasDiff: Boolean get() = groups.any { it.items.isNotEmpty() }
}

data class BlobRef(val ns: String, val name: String)

data class BlobToMove(val ns: String, val name: String, val size: Long)

data class ImageDiff(
    val toDownload: List<BlobToMove> = emptyList(),
    val toUpload: List<BlobToMove> = emptyList(),
) {
    val downloadCount: Int get() = toDownload.size
    val uploadCount: Int get() = toUpload.size
    val downloadBytes: Long get() = toDownload.sumOf { it.size }
    val uploadBytes: Long get() = toUpload.sumOf { it.size }
    val isEmpty: Boolean get() = toDownload.isEmpty() && toUpload.isEmpty()
}

/**
 * 同步合并与差异计算的纯逻辑（不碰存储与网络，方便单测）。
 */
object SyncMerge {

    fun payloadSig(c: SyncCell): String = c.payload.toString()

    fun samePayload(a: SyncCell, b: SyncCell): Boolean = payloadSig(a) == payloadSig(b)

    fun sameState(a: SyncState, b: SyncState): Boolean {
        if (a.cells.keys != b.cells.keys) return false
        return a.cells.all { (id, ac) ->
            val bc = b.cells[id] ?: return@all false
            ac.stamp == bc.stamp && samePayload(ac, bc)
        }
    }

    /** 较新者判定：先比时间戳，时间戳相同再用内容签名做确定性平局裁决 */
    fun compareNewer(local: SyncCell, remote: SyncCell): Int {
        val c = local.stamp.compareTo(remote.stamp)
        if (c != 0) return c
        return payloadSig(local).compareTo(payloadSig(remote))
    }

    private fun newerStamp(a: Stamp, b: Stamp): Stamp =
        Stamp(maxOf(a.at, b.at) + 1, "")

    private fun imagesOf(cell: SyncCell): List<String> {
        val out = ArrayList<String>()
        cell.payload.optJSONArray("images")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.isNotBlank()) out.add(s)
            }
        }
        return out
    }

    /** 两个冲突单元格是否支持「合并配图」（只有两边都是点亮记录且配图列表不同才可用） */
    fun canMergeImages(local: SyncCell, remote: SyncCell): Boolean {
        if (!local.canBoth || !remote.canBoth) return false
        if (local.payload.optString("state") != "lit" || remote.payload.optString("state") != "lit") return false
        return imagesOf(local).toSet() != imagesOf(remote).toSet()
    }

    private fun mergeImages(newer: SyncCell, local: SyncCell, remote: SyncCell): SyncCell {
        if (!canMergeImages(local, remote)) return newer
        val newerImages = imagesOf(newer)
        val other = if (newer === local) imagesOf(remote) else imagesOf(local)
        val merged = ArrayList<String>()
        newerImages.forEach { if (it !in merged) merged.add(it) }
        other.forEach { if (it !in merged) merged.add(it) }
        if (merged.toSet() == newerImages.toSet()) return newer
        val p = JSONObject(newer.payload.toString())
        p.put("images", JSONArray(merged))
        return newer.copy(payload = p, stamp = newerStamp(local.stamp, remote.stamp))
    }

    /** 解决一个冲突单元格 */
    fun resolveConflict(local: SyncCell, remote: SyncCell, choice: MergeChoice): SyncCell {
        val newer = if (compareNewer(local, remote) >= 0) local else remote
        return when (choice) {
            MergeChoice.NEWER -> newer
            MergeChoice.LOCAL -> if (newer === local) local else local.copy(stamp = newerStamp(local.stamp, remote.stamp))
            MergeChoice.REMOTE -> if (newer === remote) remote else remote.copy(stamp = newerStamp(local.stamp, remote.stamp))
            MergeChoice.BOTH -> mergeImages(newer, local, remote)
        }
    }

    /**
     * 合并两份状态（应已按所选类别过滤）。
     * 单边有的单元格原样保留；两边都有且内容一致时保留时间戳较新的那份；
     * 两边不同则按 choices[id] 决定，缺省按较新者。
     */
    fun merge(local: SyncState, remote: SyncState, choices: Map<String, MergeChoice> = emptyMap()): SyncState {
        val out = HashMap<String, SyncCell>()
        val ids = LinkedHashSet<String>()
        ids.addAll(local.cells.keys)
        ids.addAll(remote.cells.keys)
        for (id in ids) {
            val l = local.cells[id]
            val r = remote.cells[id]
            when {
                l == null && r != null -> out[id] = r
                l != null && r == null -> out[id] = l
                l != null && r != null -> {
                    out[id] = if (samePayload(l, r)) {
                        if (l.stamp >= r.stamp) l else r
                    } else {
                        resolveConflict(l, r, choices[id] ?: MergeChoice.NEWER)
                    }
                }
            }
        }
        return SyncState(out)
    }

    /** 计算两份状态在指定类别下的差异，供确认页展示 */
    fun diff(local: SyncState, remote: SyncState, categories: Set<SyncCategory>): DiffResult {
        val l = local.subset(categories)
        val r = remote.subset(categories)
        val ids = LinkedHashSet<String>()
        ids.addAll(l.cells.keys)
        ids.addAll(r.cells.keys)
        val byCat = LinkedHashMap<SyncCategory, MutableList<DiffItem>>()
        SyncCategory.entries.forEach { if (it in categories) byCat[it] = ArrayList() }
        var same = 0
        for (id in ids) {
            val a = l.cells[id]
            val b = r.cells[id]
            when {
                a != null && b == null -> byCat[a.category]?.add(
                    DiffItem(
                        id = id,
                        category = a.category,
                        kind = DiffKind.LOCAL_ONLY,
                        title = a.title.ifBlank { a.key },
                        localDesc = a.desc,
                        remoteDesc = "",
                        localAt = a.stamp.at,
                        remoteAt = 0L,
                        canBoth = false,
                    )
                )
                a == null && b != null -> byCat[b.category]?.add(
                    DiffItem(
                        id = id,
                        category = b.category,
                        kind = DiffKind.REMOTE_ONLY,
                        title = b.title.ifBlank { b.key },
                        localDesc = "",
                        remoteDesc = b.desc,
                        localAt = 0L,
                        remoteAt = b.stamp.at,
                        canBoth = false,
                    )
                )
                a != null && b != null -> {
                    if (samePayload(a, b)) {
                        same++
                    } else {
                        byCat[a.category]?.add(
                            DiffItem(
                                id = id,
                                category = a.category,
                                kind = DiffKind.CONFLICT,
                                title = a.title.ifBlank { b.title }.ifBlank { a.key },
                                localDesc = a.desc,
                                remoteDesc = b.desc,
                                localAt = a.stamp.at,
                                remoteAt = b.stamp.at,
                                canBoth = canMergeImages(a, b),
                            )
                        )
                    }
                }
            }
        }
        val groups = byCat.map { (cat, items) -> DiffGroup(cat, items) }
        return DiffResult(groups, same)
    }

    /**
     * 从一份（合并后的）状态里提取需要同步的配图引用。
     * 内置六科配图只在 IMAGES 选中时算；自定义星图配图随 CUSTOM 一起算。
     */
    fun referencedImages(state: SyncState, categories: Set<SyncCategory>): Map<String, Set<String>> {
        val builtinOk = SyncCategory.IMAGES in categories
        val customOk = SyncCategory.CUSTOM in categories
        val out = LinkedHashMap<String, MutableSet<String>>()
        for (c in state.cells.values) {
            if (c.payload.optString("state") != "lit") continue
            val ns: String = when {
                c.category == SyncCategory.PROGRESS && builtinOk && c.section == "builtin" -> "builtin"
                c.category == SyncCategory.CUSTOM && customOk && c.section != "map" && c.section != "lib" -> c.section
                else -> continue
            }
            val arr = c.payload.optJSONArray("images") ?: continue
            for (i in 0 until arr.length()) {
                val n = arr.optString(i)
                if (n.isNotBlank()) out.getOrPut(ns) { LinkedHashSet() }.add(n)
            }
        }
        return out
    }

    /** 根据双方已有的配图清单，算出需要下载/上传哪些图 */
    fun planImages(
        merged: SyncState,
        categories: Set<SyncCategory>,
        localBlobs: Map<String, Map<String, Long>>,
        hostBlobs: Map<String, Map<String, Long>>,
    ): ImageDiff {
        val refs = referencedImages(merged, categories)
        val download = ArrayList<BlobToMove>()
        val upload = ArrayList<BlobToMove>()
        refs.forEach { (ns, names) ->
            val localMap = localBlobs[ns].orEmpty()
            val hostMap = hostBlobs[ns].orEmpty()
            names.sorted().forEach { name ->
                val inLocal = localMap.containsKey(name)
                val inHost = hostMap.containsKey(name)
                if (!inLocal && inHost) download.add(BlobToMove(ns, name, hostMap[name] ?: 0L))
                if (!inHost && inLocal) upload.add(BlobToMove(ns, name, localMap[name] ?: 0L))
            }
        }
        return ImageDiff(download, upload)
    }
}
