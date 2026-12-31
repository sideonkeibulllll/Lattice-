package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 导入星图后的概况，给设置页确认弹窗展示 */
data class MapImportSummary(
    val title: String,
    val nodeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val edgeCount: Int,
    val warnings: List<String>,
    val localCount: Int = 0,
    val builtinRefCount: Int = 0,
    val libraryRefCount: Int = 0,
    val unresolvedRefCount: Int = 0,
)

data class MapImportResult(
    val summary: MapImportSummary? = null,
    val error: String? = null,
)

private data class ParsedCustomMap(
    val title: String,
    val nodes: List<KnowledgeNode>,
    val prereqs: Map<String, List<String>>,
    val warnings: List<String>,
    /** 本文件里本地定义和 library 区块里的节点，导入成功后合并进持久节点库 */
    val seedNodes: List<KnowledgeNode> = emptyList(),
    val builtinRefCount: Int = 0,
    val libraryRefCount: Int = 0,
    val unresolvedRefCount: Int = 0,
    val localCount: Int = 0,
)

/**
 * 星图模式与自定义星图存储。
 * - builtin：内置六科星图（assets/nodes.json + prereqs.json）
 * - custom：用户导入的「我的星图」，节点/前置/进度/备份与内置六科完全隔离
 * - 节点库：每次导入自定义星图时自动累积本地定义的节点，供以后的新星图引用（引用不代表复制）
 */
class StarMapStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var activeMode by mutableStateOf(prefs.getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN)
        private set

    val isCustom: Boolean get() = activeMode == MODE_CUSTOM

    private val customFile: File get() = File(appContext.filesDir, CUSTOM_FILE)
    private val libraryFile: File get() = File(appContext.filesDir, LIBRARY_FILE)

    fun hasCustomMap(): Boolean = customFile.exists() && customFile.length() > 0L

    fun customTitle(): String {
        val raw = runCatching { customFile.readText() }.getOrNull() ?: return "我的星图"
        return runCatching { JSONObject(raw).optString("title").ifBlank { "我的星图" } }
            .getOrDefault("我的星图")
    }

    fun customSummary(): MapImportSummary? {
        val parsed = readCustom() ?: return null
        val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
        return MapImportSummary(
            title = parsed.title,
            nodeCount = parsed.nodes.size,
            subjectCount = parsed.nodes.map { it.subject }.distinct().size,
            categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
            edgeCount = graph.edgeCount,
            warnings = parsed.warnings,
            localCount = parsed.localCount,
        )
    }

    /** 节点库里的节点数量，设置页展示用 */
    fun libraryCount(): Int = readLibraryNodes().size

    fun loadNodes(): List<KnowledgeNode> {
        if (activeMode == MODE_CUSTOM) {
            readCustom()?.let { return it.nodes }
        }
        return NodeRepository.load(appContext)
    }

    fun loadPrerequisiteGraph(nodes: List<KnowledgeNode>): PrerequisiteGraph {
        if (activeMode == MODE_CUSTOM) {
            val parsed = readCustom()
            if (parsed != null) return PrerequisiteGraph.fromMap(nodes, parsed.prereqs)
        }
        return PrerequisiteGraph.load(appContext, nodes)
    }

    /**
     * 解析并保存自定义星图，不自动切换模式（由设置页确认后调用 switchTo）。
     * 支持 nodes 里的完整节点、字符串引用、"ref" 对象引用与覆盖字段、同文件 library 区块。
     */
    fun importJson(raw: String): MapImportResult {
        return try {
            val builtin = runCatching { NodeRepository.load(appContext) }
                .getOrNull().orEmpty().associateBy { it.id }
            val library = readLibraryNodes()
            val parsed = parseCustomMap(raw, library, builtin)
            val text = serializeCustomMap(parsed)
            writeAtomic(customFile, text)
            // 本地定义与 library 区块进入持久节点库；引用来的节点不改写节点库
            mergeLibrary(parsed.seedNodes)
            val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
            MapImportResult(
                summary = MapImportSummary(
                    title = parsed.title,
                    nodeCount = parsed.nodes.size,
                    subjectCount = parsed.nodes.map { it.subject }.distinct().size,
                    categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
                    edgeCount = graph.edgeCount,
                    warnings = parsed.warnings,
                    localCount = parsed.localCount,
                    builtinRefCount = parsed.builtinRefCount,
                    libraryRefCount = parsed.libraryRefCount,
                    unresolvedRefCount = parsed.unresolvedRefCount,
                )
            )
        } catch (e: IllegalArgumentException) {
            MapImportResult(error = e.message ?: "导入失败")
        } catch (e: Exception) {
            MapImportResult(error = "读取或保存失败：${e.message ?: "未知错误"}")
        }
    }

    fun switchTo(mode: String) {
        if (mode == MODE_CUSTOM && !hasCustomMap()) return
        activeMode = mode
        prefs.edit().putString(KEY_ACTIVE, mode).apply()
    }

    fun deleteCustom() {
        runCatching { if (customFile.exists()) customFile.delete() }
        if (activeMode == MODE_CUSTOM) switchTo(MODE_BUILTIN)
    }

    private fun readCustom(): ParsedCustomMap? {
        val raw = runCatching { customFile.readText() }.getOrNull() ?: return null
        return runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
    }

    private fun readLibraryNodes(): Map<String, KnowledgeNode> {
        val f = libraryFile
        if (!f.exists() || f.length() <= 0L) return emptyMap()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyMap()
        val parsed = runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
            ?: return emptyMap()
        return parsed.nodes.associateBy { it.id }
    }

    private fun mergeLibrary(seedNodes: List<KnowledgeNode>) {
        if (seedNodes.isEmpty()) return
        val merged = readLibraryNodes().toMutableMap()
        seedNodes.forEach { merged[it.id] = it }
        val arr = JSONArray()
        merged.values.forEach { arr.put(nodeToJson(it)) }
        val root = JSONObject().apply {
            put("format", "lattice-node-library")
            put("version", 1)
            put("title", "节点库")
            put("nodes", arr)
        }
        writeAtomic(libraryFile, root.toString())
    }

    private fun writeAtomic(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        const val PREFS_NAME = "lattice_map_mode"
        const val KEY_ACTIVE = "active"
        const val MODE_BUILTIN = "builtin"
        const val MODE_CUSTOM = "custom"
        const val CUSTOM_FILE = "custom_map.json"
        const val LIBRARY_FILE = "node_library.json"

        fun activeModeOf(context: Context): String {
            val app = context.applicationContext
            val p = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return p.getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN
        }

        fun activeNodes(context: Context): List<KnowledgeNode> {
            val app = context.applicationContext
            if (activeModeOf(app) == MODE_CUSTOM) {
                val f = File(app.filesDir, CUSTOM_FILE)
                val raw = runCatching { f.readText() }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()?.let { return it.nodes }
                }
            }
            return NodeRepository.load(app)
        }

        fun activePrereqGraph(context: Context, nodes: List<KnowledgeNode>): PrerequisiteGraph {
            val app = context.applicationContext
            if (activeModeOf(app) == MODE_CUSTOM) {
                val f = File(app.filesDir, CUSTOM_FILE)
                val raw = runCatching { f.readText() }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    val parsed = runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
                    if (parsed != null) {
                        return PrerequisiteGraph.fromMap(nodes, parsed.prereqs)
                    }
                }
            }
            return PrerequisiteGraph.load(app, nodes)
        }

        private fun nodeToJson(n: KnowledgeNode): JSONObject {
            return JSONObject().apply {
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
        }

        private fun serializeCustomMap(parsed: ParsedCustomMap): String {
            val root = JSONObject()
            root.put("format", "lattice-map")
            root.put("version", 1)
            root.put("title", parsed.title)
            val arr = JSONArray()
            parsed.nodes.forEach { arr.put(nodeToJson(it)) }
            root.put("nodes", arr)
            val pr = JSONObject()
            parsed.prereqs.forEach { (to, list) ->
                if (list.isNotEmpty()) pr.put(to, JSONArray(list))
            }
            root.put("prereqs", pr)
            return root.toString()
        }

        private fun parseNodeObject(
            o: JSONObject,
            index: Int,
            warnings: MutableList<String>,
            usedIds: MutableSet<String>,
            renameDuplicate: Boolean = true,
        ): KnowledgeNode? {
            val name = o.optString("name").ifBlank { o.optString("title") }.trim()
            if (name.isEmpty()) {
                warnings.add("第 ${index + 1} 个节点没有 name，已跳过")
                return null
            }
            var id = o.optString("id").trim()
            if (id.isEmpty()) {
                id = "n-${index + 1}"
                warnings.add("节点「$name」没有 id，已自动生成 $id")
            }
            if (!usedIds.add(id)) {
                if (!renameDuplicate) {
                    warnings.add("节点 id「$id」重复，已跳过")
                    return null
                }
                val newId = "$id-${index + 1}"
                warnings.add("节点 id「$id」重复，已改名为 $newId")
                id = newId
                usedIds.add(id)
            }
            val subject = o.optString("subject").trim().ifBlank { "我的计划" }
            val category = o.optString("category").trim().ifBlank {
                o.optString("group").trim().ifBlank { "未分组" }
            }
            val videoUrl = o.optString("videoUrl").trim().ifBlank { o.optString("url").trim() }
            val durationStr = o.optString("duration").trim()
            var durationSec = o.optInt("durationSec", 0)
            if (durationSec <= 0 && durationStr.isNotEmpty()) {
                durationSec = parseDurationToSec(durationStr)
            }
            val duration = durationStr.ifBlank { formatDurationFromSec(durationSec) }
            return KnowledgeNode(
                id = id,
                subject = subject,
                category = category,
                name = name,
                level = o.optString("level").trim(),
                tier = o.optString("tier").trim(),
                book = o.optString("book").trim(),
                chapter = o.optString("chapter").trim(),
                section = o.optInt("section", 0),
                bvid = o.optString("bvid").trim(),
                aid = o.optLong("aid", 0L),
                page = o.optInt("page", 1).coerceAtLeast(1),
                part = o.optString("part").trim(),
                durationSec = durationSec,
                duration = duration,
                customVideoUrl = videoUrl,
            )
        }

        /** 引用对象上的覆盖字段只作用于当前星图，不改写节点库/内置六科的原定义 */
        private fun applyOverrides(base: KnowledgeNode, o: JSONObject): KnowledgeNode {
            val newId = o.optString("id").trim().ifBlank { base.id }
            val videoUrl = o.optString("videoUrl").trim().ifBlank { o.optString("url").trim() }
            val durationStr = o.optString("duration").trim()
            val durationSec = when {
                o.has("durationSec") -> o.optInt("durationSec", base.durationSec)
                durationStr.isNotEmpty() -> parseDurationToSec(durationStr)
                else -> base.durationSec
            }
            val duration = when {
                durationStr.isNotEmpty() -> durationStr
                durationSec != base.durationSec -> formatDurationFromSec(durationSec)
                else -> base.duration
            }
            return base.copy(
                id = newId,
                subject = o.optString("subject").trim().ifBlank { base.subject },
                category = o.optString("category").trim().ifBlank {
                    o.optString("group").trim().ifBlank { base.category }
                },
                name = o.optString("name").trim().ifBlank {
                    o.optString("title").trim().ifBlank { base.name }
                },
                level = if (o.has("level")) o.optString("level").trim() else base.level,
                tier = if (o.has("tier")) o.optString("tier").trim() else base.tier,
                book = if (o.has("book")) o.optString("book").trim() else base.book,
                chapter = if (o.has("chapter")) o.optString("chapter").trim() else base.chapter,
                section = if (o.has("section")) o.optInt("section", base.section) else base.section,
                bvid = if (o.has("bvid")) o.optString("bvid").trim() else base.bvid,
                aid = if (o.has("aid")) o.optLong("aid", base.aid) else base.aid,
                page = if (o.has("page")) o.optInt("page", base.page).coerceAtLeast(1) else base.page,
                part = if (o.has("part")) o.optString("part").trim() else base.part,
                durationSec = durationSec,
                duration = duration,
                customVideoUrl = if (videoUrl.isNotBlank()) videoUrl else base.customVideoUrl,
            )
        }

        private fun lookupRef(
            rawRef: String,
            localDefs: Map<String, KnowledgeNode>,
            inlineLibrary: Map<String, KnowledgeNode>,
            persistentLibrary: Map<String, KnowledgeNode>,
            builtin: Map<String, KnowledgeNode>,
        ): Pair<KnowledgeNode?, String> {
            val ref = rawRef.trim()
            if (ref.isEmpty()) return null to ""
            if (ref.startsWith("builtin:")) {
                val id = ref.removePrefix("builtin:").trim()
                return builtin[id]?.let { it to "builtin" } ?: (null to "unresolved")
            }
            if (ref.startsWith("lib:") || ref.startsWith("library:")) {
                val id = ref.substringAfter(':').trim()
                return (inlineLibrary[id] ?: persistentLibrary[id])?.let { it to "library" }
                    ?: (null to "unresolved")
            }
            localDefs[ref]?.let { return it to "local" }
            inlineLibrary[ref]?.let { return it to "library" }
            persistentLibrary[ref]?.let { return it to "library" }
            builtin[ref]?.let { return it to "builtin" }
            return null to "unresolved"
        }

        private fun parseCustomMap(
            raw: String,
            persistentLibrary: Map<String, KnowledgeNode> = emptyMap(),
            builtin: Map<String, KnowledgeNode> = emptyMap(),
        ): ParsedCustomMap {
            val text = raw.trim().removePrefix("\uFEFF")
            if (text.isEmpty()) throw IllegalArgumentException("文件是空的")
            val rootAny: Any = try {
                if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
            } catch (_: Exception) {
                throw IllegalArgumentException("不是合法的 JSON 文件")
            }
            val warnings = ArrayList<String>()
            var title = "我的星图"
            val nodesArr: JSONArray
            var prereqObj: JSONObject? = null
            var prereqArr: JSONArray? = null
            var libraryArr: JSONArray? = null
            var libraryObj: JSONObject? = null
            if (rootAny is JSONArray) {
                nodesArr = rootAny
                warnings.add("没有顶层对象，已按节点数组处理")
            } else {
                val obj = rootAny as JSONObject
                title = obj.optString("title").ifBlank {
                    obj.optString("name").ifBlank { "我的星图" }
                }
                nodesArr = obj.optJSONArray("nodes")
                    ?: obj.optJSONArray("items")
                    ?: throw IllegalArgumentException("缺少 nodes 节点数组")
                prereqObj = obj.optJSONObject("prereqs") ?: obj.optJSONObject("prerequisites")
                prereqArr = obj.optJSONArray("prereqs") ?: obj.optJSONArray("prerequisites")
                libraryArr = obj.optJSONArray("library")
                libraryObj = obj.optJSONObject("library")
            }
            if (nodesArr.length() == 0) throw IllegalArgumentException("nodes 里没有节点")

            // 第一遍：收集本地定义（没有 ref 的对象）和同文件 library 区块
            val usedIds = HashSet<String>()
            val localDefs = HashMap<String, KnowledgeNode>()
            val entryLocal = arrayOfNulls<KnowledgeNode>(nodesArr.length())
            val seedNodes = ArrayList<KnowledgeNode>()
            for (i in 0 until nodesArr.length()) {
                val item = nodesArr.opt(i)
                if (item is JSONObject && item.optString("ref").trim().isEmpty()) {
                    val node = parseNodeObject(item, i, warnings, usedIds) ?: continue
                    entryLocal[i] = node
                    localDefs[node.id] = node
                    seedNodes.add(node)
                    if (builtin.containsKey(node.id)) {
                        warnings.add("本地节点 id「${node.id}」与内置节点重名，裸 id 引用会优先用本地/节点库里的定义")
                    }
                }
            }
            val inlineLibrary = HashMap<String, KnowledgeNode>()
            val inlineUsedIds = HashSet<String>()
            if (libraryArr != null) {
                for (i in 0 until libraryArr.length()) {
                    val o = libraryArr.optJSONObject(i) ?: continue
                    val node = parseNodeObject(o, i, warnings, inlineUsedIds) ?: continue
                    if (localDefs.containsKey(node.id)) {
                        warnings.add("library 节点 id「${node.id}」与本地节点重名，已忽略")
                        continue
                    }
                    inlineLibrary[node.id] = node
                    seedNodes.add(node)
                }
            }
            if (libraryObj != null) {
                val keys = libraryObj.keys()
                var i = 0
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = libraryObj.optJSONObject(k) ?: continue
                    if (!o.has("id")) o.put("id", k)
                    val node = parseNodeObject(o, i, warnings, inlineUsedIds) ?: continue
                    i++
                    if (localDefs.containsKey(node.id)) {
                        warnings.add("library 节点 id「${node.id}」与本地节点重名，已忽略")
                        continue
                    }
                    inlineLibrary[node.id] = node
                    seedNodes.add(node)
                }
            }

            // 第二遍：按原顺序解析引用并应用覆盖字段
            val nodes = ArrayList<KnowledgeNode>()
            var builtinRefCount = 0
            var libraryRefCount = 0
            var unresolvedCount = 0
            for (i in 0 until nodesArr.length()) {
                val local = entryLocal[i]
                if (local != null) {
                    nodes.add(local)
                    continue
                }
                val rawItem = nodesArr.opt(i)
                val refStr: String
                val overrides: JSONObject?
                when (rawItem) {
                    is String -> {
                        refStr = rawItem.trim()
                        overrides = null
                    }
                    is JSONObject -> {
                        refStr = rawItem.optString("ref").trim()
                        overrides = rawItem
                    }
                    else -> continue
                }
                if (refStr.isEmpty()) {
                    warnings.add("第 ${i + 1} 个节点缺少 name 或 ref，已跳过")
                    continue
                }
                val (base, source) = lookupRef(refStr, localDefs, inlineLibrary, persistentLibrary, builtin)
                if (base == null) {
                    warnings.add("引用「$refStr」找不到，已跳过")
                    unresolvedCount++
                    continue
                }
                val node = if (overrides != null) applyOverrides(base, overrides) else base
                if (!usedIds.add(node.id)) {
                    warnings.add("节点 id「${node.id}」重复，已跳过（同一节点要出现两次请用 id 别名）")
                    continue
                }
                when (source) {
                    "builtin" -> builtinRefCount++
                    "library" -> libraryRefCount++
                }
                nodes.add(node)
            }
            if (nodes.isEmpty()) throw IllegalArgumentException("没有可用的节点（检查 name 和 ref 是否写对）")

            val prereqMap = LinkedHashMap<String, MutableList<String>>()
            fun addEdge(to: String, from: String) {
                if (to.isBlank() || from.isBlank() || to == from) return
                if (to !in usedIds) {
                    warnings.add("前置关系里的后继 id「$to」不存在，已忽略")
                    return
                }
                if (from !in usedIds) {
                    warnings.add("前置关系里的前置 id「$from」不存在，已忽略")
                    return
                }
                val list = prereqMap.getOrPut(to) { ArrayList() }
                if (from !in list) list.add(from)
            }
            if (prereqObj != null) {
                val keys = prereqObj.keys()
                while (keys.hasNext()) {
                    val to = keys.next()
                    val arr = prereqObj.optJSONArray(to) ?: continue
                    for (i in 0 until arr.length()) addEdge(to, arr.optString(i))
                }
            }
            if (prereqArr != null) {
                for (i in 0 until prereqArr.length()) {
                    when (val item = prereqArr.opt(i)) {
                        is JSONObject -> {
                            val from = item.optString("from")
                                .ifBlank { item.optString("prereq") }
                                .ifBlank { item.optString("source") }
                            val to = item.optString("to").ifBlank { item.optString("target") }
                            addEdge(to, from)
                        }
                        is JSONArray -> if (item.length() >= 2) addEdge(item.optString(1), item.optString(0))
                    }
                }
            }
            val distinctWarnings = warnings.distinct()
            val trimmedWarnings = if (distinctWarnings.size > 20) {
                distinctWarnings.take(20) + "…还有 ${distinctWarnings.size - 20} 条提示"
            } else {
                distinctWarnings
            }
            return ParsedCustomMap(
                title = title,
                nodes = nodes,
                prereqs = prereqMap,
                warnings = trimmedWarnings,
                seedNodes = seedNodes,
                builtinRefCount = builtinRefCount,
                libraryRefCount = libraryRefCount,
                unresolvedRefCount = unresolvedCount,
                localCount = localDefs.size + inlineLibrary.size,
            )
        }

        private fun parseDurationToSec(text: String): Int {
            val parts = text.trim().split(":")
            return when (parts.size) {
                2 -> (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0)
                3 -> (parts[0].toIntOrNull() ?: 0) * 3600 +
                    (parts[1].toIntOrNull() ?: 0) * 60 +
                    (parts[2].toIntOrNull() ?: 0)
                else -> text.toIntOrNull() ?: 0
            }
        }

        private fun formatDurationFromSec(sec: Int): String {
            if (sec <= 0) return ""
            val h = sec / 3600
            val m = (sec % 3600) / 60
            val s = sec % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
            else String.format("%d:%02d", m, s)
        }
    }
}
