package com.yiyan.lattice.sync

import android.content.Context
import com.yiyan.lattice.data.AnchorTomb
import com.yiyan.lattice.data.DiagLevel
import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.LibrarySyncItem
import com.yiyan.lattice.data.MapSyncItem
import com.yiyan.lattice.data.MapTombItem
import com.yiyan.lattice.data.NodeMeta
import com.yiyan.lattice.data.NodeRecord
import com.yiyan.lattice.data.ProgressStore
import com.yiyan.lattice.data.ProgressSyncSnapshot
import com.yiyan.lattice.data.PlanSyncSnapshot
import com.yiyan.lattice.data.StarMapStore
import com.yiyan.lattice.data.TaskAnchor
import com.yiyan.lattice.data.TaskAnchorType
import com.yiyan.lattice.data.TaskNode
import com.yiyan.lattice.data.TaskStore
import com.yiyan.lattice.data.TaskSyncSnapshot
import com.yiyan.lattice.data.TeachingPlan
import com.yiyan.lattice.data.TeachingPlanStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 同步存储适配层：在「各本地 Store」和「同步单元格」之间来回转换。
 * - 读取本机数据生成 SyncState（快照）；
 * - 把合并后的 SyncState 写回本机 Store / 存储；
 * - 配图文件的列目录、读写。
 * 不做任何网络操作。
 */
class SyncRepo(context: Context) {
    private val ctx = context.applicationContext

    private fun progressSnapshot(ns: String): ProgressSyncSnapshot =
        LiveStores.progress(ns)?.syncSnapshot() ?: ProgressStore(ctx, ns).syncSnapshot()

    private fun taskSnapshot(): TaskSyncSnapshot =
        (LiveStores.taskStore ?: TaskStore(ctx)).syncSnapshot()

    private fun planSnapshot(): PlanSyncSnapshot =
        (LiveStores.planStore ?: TeachingPlanStore(ctx)).syncSnapshot()

    private fun mapSnapshot() = (LiveStores.mapStore ?: StarMapStore(ctx)).syncSnapshot()

    // ------------------------------------------------------------------
    // 读取本机数据 → SyncState
    // ------------------------------------------------------------------

    fun buildLocalState(categories: Set<SyncCategory>): SyncState = LiveStores.onMain {
        buildLocalStateOnMain(categories)
    }

    private fun buildLocalStateOnMain(categories: Set<SyncCategory>): SyncState {
        val cells = HashMap<String, SyncCell>()
        runCatching {
            if (SyncCategory.PROGRESS in categories) {
                addProgressCells(
                    out = cells,
                    ns = "builtin",
                    category = SyncCategory.PROGRESS,
                    names = builtinNames(ctx),
                    snap = progressSnapshot("builtin"),
                    titlePrefix = "",
                )
            }
        }
        runCatching {
            if (SyncCategory.TASKS in categories) addTaskCells(cells)
        }
        runCatching {
            if (SyncCategory.PLAN in categories) addPlanCells(cells)
        }
        runCatching {
            if (SyncCategory.CUSTOM in categories) addCustomCells(cells)
        }
        return SyncState(cells)
    }

    private fun addProgressCells(
        out: MutableMap<String, SyncCell>,
        ns: String,
        category: SyncCategory,
        names: Map<String, String>,
        snap: ProgressSyncSnapshot,
        titlePrefix: String,
    ) {
        // 分组诊断
        val diagKeys = LinkedHashSet<String>()
        diagKeys.addAll(snap.diagMeta.keys)
        diagKeys.addAll(snap.groupDiag.keys)
        for (k in diagKeys) {
            val level = snap.groupDiag[k]
            val stamp = snap.diagMeta[k] ?: Stamp(0L, "")
            val payload = JSONObject().apply {
                put("level", if (level == null) JSONObject.NULL else level.key)
            }
            val cell = SyncCell(
                category = category,
                section = ns,
                key = "diag:$k",
                title = "${titlePrefix}诊断 · $k",
                desc = if (level == null) "清除该分组诊断" else "诊断：${level.label}",
                stamp = stamp,
                payload = payload,
            )
            out[cell.id] = cell
        }
        // 节点（点亮记录 / 雾区 / 清空墓碑）
        val nodeIds = LinkedHashSet<String>()
        nodeIds.addAll(snap.nodeMeta.keys)
        nodeIds.addAll(snap.records.keys)
        nodeIds.addAll(snap.fogged)
        for (id in nodeIds) {
            val rec = snap.records[id]
            val meta = snap.nodeMeta[id]
            val state = when {
                rec != null -> "lit"
                id in snap.fogged -> "fogged"
                else -> "none"
            }
            val stamp = when {
                meta != null -> meta.stamp
                rec != null -> Stamp(rec.litAt, "")
                else -> Stamp(0L, "")
            }
            val payload = when (state) {
                "lit" -> {
                    val r = rec!!
                    JSONObject().apply {
                        put("state", "lit")
                        put("note", r.note)
                        put("litAt", r.litAt)
                        put("dueAt", r.dueAt)
                        put("intervalDays", r.intervalDays)
                        put("reviews", r.reviews)
                        put("images", JSONArray(r.imageFiles))
                    }
                }
                "fogged" -> JSONObject().apply { put("state", "fogged") }
                else -> JSONObject().apply { put("state", "none") }
            }
            val desc = when (state) {
                "lit" -> {
                    val r = rec!!
                    val sb = StringBuilder("已点亮")
                    if (r.reviews > 0) sb.append(" · 已复习 ${r.reviews} 次")
                    if (r.note.isNotBlank()) {
                        val note = r.note.replace("\n", " ")
                        sb.append(" · 笔记「").append(if (note.length > 18) note.take(18) + "…" else note).append("」")
                    }
                    if (r.imageFiles.isNotEmpty()) sb.append(" · 配图 ${r.imageFiles.size} 张")
                    sb.toString()
                }
                "fogged" -> "雾区 · 需要重新学"
                else -> "已清除学习记录"
            }
            val cell = SyncCell(
                category = category,
                section = ns,
                key = "node:$id",
                title = titlePrefix + (names[id] ?: id),
                desc = desc,
                stamp = stamp,
                payload = payload,
                canBoth = state == "lit",
            )
            out[cell.id] = cell
        }
    }

    private fun addTaskCells(out: MutableMap<String, SyncCell>) {
        val snap = taskSnapshot()
        for (n in snap.nodes) {
            val nStamp = if (n.updatedAt > 0L) Stamp(n.updatedAt, n.updatedBy) else Stamp(0L, "")
            val payload = JSONObject().apply {
                put("title", n.title)
                put("note", n.note)
                put("color", n.color)
                put("done", n.done)
                put("dateKey", n.dateKey)
                put("x", n.x.toDouble())
                put("y", n.y.toDouble())
                put("deleted", false)
            }
            val nodeCell = SyncCell(
                category = SyncCategory.TASKS,
                section = "node",
                key = n.id,
                title = n.title.ifBlank { "未命名任务" },
                desc = "任务 · " + (if (n.done) "已完成" else "未完成") + " · 锚点 ${n.anchors.size} 个",
                stamp = nStamp,
                payload = payload,
            )
            out[nodeCell.id] = nodeCell
            n.anchors.forEachIndexed { ord, a ->
                val aStamp = if (a.updatedAt > 0L) Stamp(a.updatedAt, a.updatedBy) else Stamp(0L, "")
                val aPayload = JSONObject().apply {
                    put("taskId", n.id)
                    put("type", a.type)
                    put("nodeId", a.nodeId)
                    put("label", a.label)
                    put("url", a.url)
                    put("rawText", a.rawText)
                    put("color", a.color)
                    put("note", a.note)
                    put("done", a.done)
                    put("ord", ord)
                    put("deleted", false)
                }
                val ac = SyncCell(
                    category = SyncCategory.TASKS,
                    section = "anchor",
                    key = a.id,
                    title = a.label.ifBlank { a.url }.ifBlank { a.nodeId }.ifBlank { "锚点" },
                    desc = (if (a.type == TaskAnchorType.Video) "视频锚点" else "学科锚点") +
                        (if (a.done) " · 已完成" else " · 未完成"),
                    stamp = aStamp,
                    payload = aPayload,
                )
                out[ac.id] = ac
            }
        }
        for ((id, stamp) in snap.nodeTombstones) {
            val cell = SyncCell(
                category = SyncCategory.TASKS,
                section = "node",
                key = id,
                title = "已删除的任务",
                desc = "任务 · 已删除",
                stamp = stamp,
                payload = JSONObject().apply { put("deleted", true) },
            )
            out[cell.id] = cell
        }
        for ((id, tomb) in snap.anchorTombstones) {
            val cell = SyncCell(
                category = SyncCategory.TASKS,
                section = "anchor",
                key = id,
                title = "已删除的锚点",
                desc = "锚点 · 已删除",
                stamp = tomb.stamp,
                payload = JSONObject().apply {
                    put("taskId", tomb.taskId)
                    put("deleted", true)
                },
            )
            out[cell.id] = cell
        }
    }

    private fun addPlanCells(out: MutableMap<String, SyncCell>) {
        val snap = planSnapshot()
        for ((subject, idx) in snap.phases) {
            val stamp = snap.meta[subject] ?: Stamp(0L, "")
            val title = runCatching { TeachingPlan.phase(idx).title }.getOrElse { "阶段 ${idx + 1}" }
            val cell = SyncCell(
                category = SyncCategory.PLAN,
                section = "subject",
                key = subject,
                title = subject,
                desc = "教学阶段：$title",
                stamp = stamp,
                payload = JSONObject().apply { put("phase", idx) },
            )
            out[cell.id] = cell
        }
    }

    private fun addCustomCells(out: MutableMap<String, SyncCell>) {
        val snap = mapSnapshot()
        for (m in snap.maps) {
            val payload = JSONObject().apply {
                put("title", m.title)
                put("ns", m.ns)
                put("file", m.file)
                put("version", m.version)
                put("nodeCount", m.nodeCount)
                put("edgeCount", m.edgeCount)
                put("subjectCount", m.subjectCount)
                put("categoryCount", m.categoryCount)
                put("addedAt", m.addedAt)
                put("content", m.content)
                put("deleted", false)
            }
            val cell = SyncCell(
                category = SyncCategory.CUSTOM,
                section = "map",
                key = m.key,
                title = "星图《${m.title}》",
                desc = "自定义星图 · ${m.nodeCount} 个节点",
                stamp = m.stamp,
                payload = payload,
            )
            out[cell.id] = cell
        }
        for (t in snap.tombstones) {
            val cell = SyncCell(
                category = SyncCategory.CUSTOM,
                section = "map",
                key = t.key,
                title = "星图《${t.title.ifBlank { t.key }}》",
                desc = "已删除的自定义星图",
                stamp = t.stamp,
                payload = JSONObject().apply {
                    put("title", t.title)
                    put("ns", t.ns)
                    put("deleted", true)
                },
            )
            out[cell.id] = cell
        }
        for (l in snap.library) {
            val cell = SyncCell(
                category = SyncCategory.CUSTOM,
                section = "lib",
                key = l.node.id,
                title = l.node.name.ifBlank { l.node.id },
                desc = "节点库节点 · ${l.node.subject}",
                stamp = l.stamp,
                payload = JSONObject().apply { put("node", libNodeToJson(l.node)) },
            )
            out[cell.id] = cell
        }
        // 自定义星图进度：本机所有星图（手动 + 预置）的独立进度都要同步
        val targets = runCatching { mapStore().progressTargets() }.getOrDefault(emptyList())
        for (t in targets) {
            val names = runCatching { namesFromMapContent(t.content) }.getOrDefault(emptyMap())
            addProgressCells(
                out = out,
                ns = t.ns,
                category = SyncCategory.CUSTOM,
                names = names,
                snap = progressSnapshot(t.ns),
                titlePrefix = "《${t.title}》",
            )
        }
    }

    private fun mapStore(): StarMapStore = LiveStores.mapStore ?: StarMapStore(ctx)

    // ------------------------------------------------------------------
    // 合并后的 SyncState → 写回本机
    // ------------------------------------------------------------------

    fun applyMergedState(state: SyncState, categories: Set<SyncCategory>) {
        LiveStores.runOnMain { applyMergedStateOnMain(state, categories) }
        LiveStores.notifyChanged()
    }

    private fun applyMergedStateOnMain(state: SyncState, categories: Set<SyncCategory>) {
        val cells = state.cells.values
        if (SyncCategory.PROGRESS in categories) {
            val builtin = cells.filter {
                it.category == SyncCategory.PROGRESS && it.section == "builtin" &&
                    (it.key.startsWith("diag:") || it.key.startsWith("node:"))
            }
            if (builtin.isNotEmpty()) applyProgress("builtin", builtin)
        }
        if (SyncCategory.CUSTOM in categories) {
            val custom = cells.filter { it.category == SyncCategory.CUSTOM }
            custom.filter {
                it.section != "map" && it.section != "lib" &&
                    (it.key.startsWith("diag:") || it.key.startsWith("node:"))
            }.groupBy { it.section }.forEach { (ns, list) -> applyProgress(ns, list) }
            val mapCells = custom.filter { it.section == "map" }
            val libCells = custom.filter { it.section == "lib" }
            if (mapCells.isNotEmpty() || libCells.isNotEmpty()) applyCustom(mapCells, libCells)
        }
        if (SyncCategory.TASKS in categories) {
            applyTasks(cells.filter { it.category == SyncCategory.TASKS && (it.section == "node" || it.section == "anchor") })
        }
        if (SyncCategory.PLAN in categories) {
            applyPlans(cells.filter { it.category == SyncCategory.PLAN && it.section == "subject" })
        }
    }

    private fun applyProgress(ns: String, cells: List<SyncCell>) {
        val diag = HashMap<String, DiagLevel>()
        val diagMeta = HashMap<String, Stamp>()
        val records = HashMap<String, NodeRecord>()
        val fogged = HashSet<String>()
        val nodeMeta = HashMap<String, NodeMeta>()
        for (c in cells) {
            when {
                c.key.startsWith("diag:") -> {
                    val k = c.key.removePrefix("diag:")
                    diagMeta[k] = c.stamp
                    if (!c.payload.isNull("level")) {
                        DiagLevel.fromKey(c.payload.optString("level"))?.let { diag[k] = it }
                    }
                }
                c.key.startsWith("node:") -> {
                    val id = c.key.removePrefix("node:")
                    val st = c.payload.optString("state").ifBlank { "none" }
                    nodeMeta[id] = NodeMeta(st, c.stamp)
                    when (st) {
                        "lit" -> {
                            val images = ArrayList<String>()
                            c.payload.optJSONArray("images")?.let { arr ->
                                for (i in 0 until arr.length()) {
                                    val s = arr.optString(i)
                                    // 对端设备不可信：文件名必须过安全校验才能进本地记录（deleteImage 直接拼路径）
                                    if (s.isNotBlank() && isSafeBlobName(s)) images.add(s)
                                }
                            }
                            records[id] = NodeRecord(
                                note = c.payload.optString("note"),
                                litAt = c.payload.optLong("litAt", 0L),
                                dueAt = c.payload.optLong("dueAt", 0L),
                                intervalDays = c.payload.optInt("intervalDays", 1),
                                reviews = c.payload.optInt("reviews", 0),
                                imageFiles = images,
                            )
                        }
                        "fogged" -> fogged.add(id)
                    }
                }
            }
        }
        val live = LiveStores.progress(ns)
        if (live != null) {
            live.applySync(diag, diagMeta, records, fogged, nodeMeta)
        } else {
            ProgressStore(ctx, ns).applySync(diag, diagMeta, records, fogged, nodeMeta)
        }
    }

    private fun applyTasks(cells: List<SyncCell>) {
        val nodeTomb = HashMap<String, Stamp>()
        val anchorTomb = HashMap<String, AnchorTomb>()
        val anchorsByTask = HashMap<String, MutableList<Pair<Int, TaskAnchor>>>()
        for (c in cells.filter { it.section == "anchor" }) {
            if (c.payload.optBoolean("deleted", false)) {
                val tid = c.payload.optString("taskId")
                if (tid.isNotBlank()) anchorTomb[c.key] = AnchorTomb(tid, c.stamp)
            } else {
                val a = TaskAnchor(
                    id = c.key,
                    type = c.payload.optString("type").ifBlank { TaskAnchorType.Knowledge },
                    nodeId = c.payload.optString("nodeId"),
                    label = c.payload.optString("label"),
                    url = c.payload.optString("url"),
                    rawText = c.payload.optString("rawText"),
                    color = c.payload.optString("color"),
                    note = c.payload.optString("note"),
                    done = c.payload.optBoolean("done", false),
                    updatedAt = c.stamp.at,
                    updatedBy = c.stamp.by,
                )
                val taskId = c.payload.optString("taskId")
                anchorsByTask.getOrPut(taskId) { ArrayList() }.add(c.payload.optInt("ord", 0) to a)
            }
        }
        val nodes = ArrayList<TaskNode>()
        for (c in cells.filter { it.section == "node" }) {
            if (c.payload.optBoolean("deleted", false)) {
                nodeTomb[c.key] = c.stamp
                continue
            }
            val anchors = anchorsByTask[c.key]
                ?.sortedWith(compareBy({ it.first }, { it.second.id }))
                ?.map { it.second }
                .orEmpty()
            nodes.add(
                TaskNode(
                    id = c.key,
                    title = c.payload.optString("title"),
                    note = c.payload.optString("note"),
                    anchors = anchors,
                    color = c.payload.optString("color"),
                    done = c.payload.optBoolean("done", false),
                    dateKey = c.payload.optString("dateKey"),
                    x = c.payload.optDouble("x", 0.0).toFloat(),
                    y = c.payload.optDouble("y", 0.0).toFloat(),
                    updatedAt = c.stamp.at,
                    updatedBy = c.stamp.by,
                )
            )
        }
        val live = LiveStores.taskStore
        if (live != null) {
            live.applySync(nodes, nodeTomb, anchorTomb)
        } else {
            TaskStore(ctx).applySync(nodes, nodeTomb, anchorTomb)
        }
    }

    private fun applyPlans(cells: List<SyncCell>) {
        val phases = HashMap<String, Int>()
        val meta = HashMap<String, Stamp>()
        for (c in cells) {
            if (c.payload.optBoolean("deleted", false)) continue
            phases[c.key] = c.payload.optInt("phase", 0)
            meta[c.key] = c.stamp
        }
        val live = LiveStores.planStore
        if (live != null) {
            live.applySync(phases, meta)
        } else {
            TeachingPlanStore(ctx).applySync(phases, meta)
        }
    }

    private fun applyCustom(mapCells: List<SyncCell>, libCells: List<SyncCell>) {
        val maps = mapCells.filter { !it.payload.optBoolean("deleted", false) }.map { c ->
            MapSyncItem(
                key = c.key,
                title = c.payload.optString("title"),
                source = StarMapStore.SOURCE_MANUAL,
                ns = c.payload.optString("ns"),
                file = c.payload.optString("file"),
                presetHash = null,
                version = c.payload.optLong("version", 1L).coerceAtLeast(1L),
                nodeCount = c.payload.optInt("nodeCount", 0),
                edgeCount = c.payload.optInt("edgeCount", 0),
                subjectCount = c.payload.optInt("subjectCount", 0),
                categoryCount = c.payload.optInt("categoryCount", 0),
                addedAt = c.payload.optLong("addedAt", 0L),
                content = c.payload.optString("content"),
                stamp = c.stamp,
            )
        }
        val tombs = mapCells.filter { it.payload.optBoolean("deleted", false) }.map { c ->
            MapTombItem(c.key, c.payload.optString("title"), c.payload.optString("ns"), c.stamp)
        }
        val libs = libCells.mapNotNull { c ->
            val o = c.payload.optJSONObject("node") ?: return@mapNotNull null
            val n = runCatching { knowledgeNodeFromJson(o) }.getOrNull() ?: return@mapNotNull null
            LibrarySyncItem(n, c.stamp)
        }
        val live = LiveStores.mapStore
        if (live != null) {
            live.applySync(maps, tombs, libs)
        } else {
            StarMapStore(ctx).applySync(maps, tombs, libs)
        }
    }

    // ------------------------------------------------------------------
    // 配图文件
    // ------------------------------------------------------------------

    private fun imagesDirFor(ns: String): File =
        File(ctx.filesDir, if (ns == "builtin") "node_images" else "node_images_$ns")

    private fun dirToNs(dirName: String): String? = when {
        dirName == "node_images" -> "builtin"
        dirName.startsWith("node_images_") -> dirName.removePrefix("node_images_")
        else -> null
    }

    /** 所有 node_images* 目录下的文件清单：ns → (文件名 → 字节数) */
    fun allBlobList(): Map<String, Map<String, Long>> {
        val out = HashMap<String, Map<String, Long>>()
        val dirs = ctx.filesDir.listFiles() ?: return out
        for (d in dirs) {
            if (!d.isDirectory) continue
            val ns = dirToNs(d.name) ?: continue
            val files = d.listFiles() ?: continue
            val m = HashMap<String, Long>()
            for (f in files) {
                if (f.isFile && isSafeBlobName(f.name)) m[f.name] = f.length()
            }
            out[ns] = m
        }
        return out
    }

    /** 与指定类别相关的配图目录清单（用于差异页估算） */
    fun localBlobList(categories: Set<SyncCategory>): Map<String, Map<String, Long>> {
        val all = allBlobList()
        if (categories.containsAll(listOf(SyncCategory.PROGRESS, SyncCategory.CUSTOM))) return all
        val out = HashMap<String, Map<String, Long>>()
        val customNs = if (SyncCategory.CUSTOM in categories) {
            runCatching { mapStore().allMapNamespaces() }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        all.forEach { (ns, files) ->
            val keep = (ns == "builtin" && SyncCategory.IMAGES in categories) || ns in customNs
            if (keep) out[ns] = files
        }
        return out
    }

    /** 合并结果里被引用、但本机还没有的配图（主机端算完告诉客户端需要上传哪些） */
    fun missingLocalBlobs(state: SyncState, categories: Set<SyncCategory>): List<BlobRef> {
        val refs = SyncMerge.referencedImages(state, categories)
        val out = ArrayList<BlobRef>()
        refs.forEach { (ns, names) ->
            val dir = imagesDirFor(ns)
            names.sorted().forEach { name ->
                if (!File(dir, name).isFile) out.add(BlobRef(ns, name))
            }
        }
        return out
    }

    fun readBlob(ns: String, name: String): ByteArray? {
        if (!validBlobPath(ns, name)) return null
        val f = File(imagesDirFor(ns), name)
        if (!f.isFile) return null
        return runCatching { f.readBytes() }.getOrNull()
    }

    fun writeBlob(ns: String, name: String, bytes: ByteArray): Boolean {
        if (!validBlobPath(ns, name)) return false
        return runCatching {
            val dir = imagesDirFor(ns)
            dir.mkdirs()
            val target = File(dir, name)
            val tmp = File(dir, name + ".part")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    private fun validBlobPath(ns: String, name: String): Boolean =
        ns.isNotBlank() && NS_RE.matches(ns) && isSafeBlobName(name)

    /** 配图文件名允许中文与空格（自定义星图节点 id 可能不限于英文），只挡路径分隔符与 .. */
    private fun isSafeBlobName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 180 && !name.contains("..") &&
            name.none { it == '/' || it == '\\' || it == '\u0000' }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private fun namesFromMapContent(content: String): Map<String, String> {
        val out = HashMap<String, String>()
        val root = JSONObject(content)
        val arr = root.optJSONArray("nodes") ?: return out
        for (i in 0 until arr.length()) {
            when (val item = arr.opt(i)) {
                is JSONObject -> {
                    val id = item.optString("id").trim().ifBlank { item.optString("ref").trim() }
                    val name = item.optString("name").trim().ifBlank { item.optString("title").trim() }
                    if (id.isNotEmpty() && name.isNotEmpty()) out[id] = name
                }
                is String -> {
                    val id = item.trim()
                    if (id.isNotEmpty() && id !in out) out[id] = id
                }
            }
        }
        return out
    }

    private fun libNodeToJson(n: KnowledgeNode): JSONObject = JSONObject().apply {
        put("id", n.id)
        put("subject", n.subject)
        put("category", n.category)
        put("name", n.name)
        if (n.level.isNotBlank()) put("level", n.level)
        if (n.tier.isNotBlank()) put("tier", n.tier)
        if (n.book.isNotBlank()) put("book", n.book)
        if (n.chapter.isNotBlank()) put("chapter", n.chapter)
        if (n.section != 0) put("section", n.section)
        if (n.bvid.isNotBlank()) put("bvid", n.bvid)
        if (n.aid > 0) put("aid", n.aid)
        if (n.page != 1) put("page", n.page)
        if (n.part.isNotBlank()) put("part", n.part)
        if (n.durationSec > 0) put("durationSec", n.durationSec)
        if (n.duration.isNotBlank()) put("duration", n.duration)
        if (n.customVideoUrl.isNotBlank()) put("videoUrl", n.customVideoUrl)
    }

    private fun knowledgeNodeFromJson(o: JSONObject): KnowledgeNode = KnowledgeNode(
        id = o.optString("id").trim(),
        subject = o.optString("subject").trim().ifBlank { "我的计划" },
        category = o.optString("category").trim().ifBlank { "未分组" },
        name = o.optString("name").trim(),
        level = o.optString("level").trim(),
        tier = o.optString("tier").trim(),
        book = o.optString("book").trim(),
        chapter = o.optString("chapter").trim(),
        section = o.optInt("section", 0),
        bvid = o.optString("bvid").trim(),
        aid = o.optLong("aid", 0L),
        page = o.optInt("page", 1).coerceAtLeast(1),
        part = o.optString("part").trim(),
        durationSec = o.optInt("durationSec", 0),
        duration = o.optString("duration").trim(),
        customVideoUrl = o.optString("videoUrl").trim(),
    )

    companion object {
        private val NS_RE = Regex("[A-Za-z0-9_.-]{1,80}")

        @Volatile
        private var builtinNamesCache: Map<String, String>? = null

        fun builtinNames(ctx: Context): Map<String, String> {
            builtinNamesCache?.let { return it }
            val map: Map<String, String> = runCatching {
                val raw = ctx.applicationContext.assets.open("nodes.json")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                val arr = JSONArray(raw)
                val m = HashMap<String, String>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val name = o.optString("name")
                    if (id.isNotBlank() && name.isNotBlank()) m[id] = name
                }
                m
            }.getOrDefault(emptyMap())
            builtinNamesCache = map
            return map
        }
    }
}
