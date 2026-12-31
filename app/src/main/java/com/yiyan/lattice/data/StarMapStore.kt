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
)

/**
 * 星图模式与自定义星图存储。
 * - builtin：内置六科星图（assets/nodes.json + prereqs.json）
 * - custom：用户导入的「我的星图」，节点/前置/进度/备份与内置六科完全隔离
 */
class StarMapStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var activeMode by mutableStateOf(prefs.getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN)
        private set

    val isCustom: Boolean get() = activeMode == MODE_CUSTOM

    private val customFile: File get() = File(appContext.filesDir, CUSTOM_FILE)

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
        )
    }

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

    /** 解析并保存自定义星图，不自动切换模式（由设置页确认后调用 switchTo） */
    fun importJson(raw: String): MapImportResult {
        return try {
            val parsed = parseCustomMap(raw)
            val text = serializeCustomMap(parsed)
            customFile.parentFile?.mkdirs()
            val tmp = File(customFile.parentFile, customFile.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(customFile)) {
                tmp.copyTo(customFile, overwrite = true)
                tmp.delete()
            }
            val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
            MapImportResult(
                summary = MapImportSummary(
                    title = parsed.title,
                    nodeCount = parsed.nodes.size,
                    subjectCount = parsed.nodes.map { it.subject }.distinct().size,
                    categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
                    edgeCount = graph.edgeCount,
                    warnings = parsed.warnings,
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
        return runCatching { parseCustomMap(raw) }.getOrNull()
    }

    companion object {
        const val PREFS_NAME = "lattice_map_mode"
        const val KEY_ACTIVE = "active"
        const val MODE_BUILTIN = "builtin"
        const val MODE_CUSTOM = "custom"
        const val CUSTOM_FILE = "custom_map.json"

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
                    runCatching { parseCustomMap(raw) }.getOrNull()?.let { return it.nodes }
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
                    val parsed = runCatching { parseCustomMap(raw) }.getOrNull()
                    if (parsed != null) {
                        return PrerequisiteGraph.fromMap(nodes, parsed.prereqs)
                    }
                }
            }
            return PrerequisiteGraph.load(app, nodes)
        }

        private fun parseCustomMap(raw: String): ParsedCustomMap {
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
            }
            if (nodesArr.length() == 0) throw IllegalArgumentException("nodes 里没有节点")

            val nodes = ArrayList<KnowledgeNode>()
            val usedIds = HashSet<String>()
            for (i in 0 until nodesArr.length()) {
                val o = nodesArr.optJSONObject(i) ?: continue
                val name = o.optString("name").ifBlank { o.optString("title") }.trim()
                if (name.isEmpty()) {
                    warnings.add("第 ${i + 1} 个节点没有 name，已跳过")
                    continue
                }
                var id = o.optString("id").trim()
                if (id.isEmpty()) {
                    id = "n-${i + 1}"
                    warnings.add("节点「$name」没有 id，已自动生成 $id")
                }
                if (!usedIds.add(id)) {
                    val newId = "$id-${i + 1}"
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
                nodes.add(
                    KnowledgeNode(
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
                )
            }
            if (nodes.isEmpty()) throw IllegalArgumentException("没有可用的节点（每个节点都需要 name）")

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
            return ParsedCustomMap(title, nodes, prereqMap, trimmedWarnings)
        }

        private fun serializeCustomMap(parsed: ParsedCustomMap): String {
            val root = JSONObject()
            root.put("format", "lattice-map")
            root.put("version", 1)
            root.put("title", parsed.title)
            val arr = JSONArray()
            parsed.nodes.forEach { n ->
                arr.put(
                    JSONObject().apply {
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
                )
            }
            root.put("nodes", arr)
            val pr = JSONObject()
            parsed.prereqs.forEach { (to, list) ->
                if (list.isNotEmpty()) pr.put(to, JSONArray(list))
            }
            root.put("prereqs", pr)
            return root.toString()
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
