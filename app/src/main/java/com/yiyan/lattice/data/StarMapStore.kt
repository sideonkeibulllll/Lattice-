package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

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
    /** 这份星图在「我的星图」列表里的标识，导入后确认切换时用 */
    val key: String = "",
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

/** 一份自定义星图的列表信息（来自索引，不用解析整份星图） */
data class CustomMapInfo(
    val key: String,
    val title: String,
    val source: String,
    val nodeCount: Int,
    val edgeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val active: Boolean,
)

private data class PresetMapAsset(
    val key: String,
    val file: String,
    val hash: String,
)

private data class MapEntry(
    val key: String,
    val title: String,
    val source: String,
    /** 这份星图独立的进度/配图/备份命名空间；旧版单槽迁移来的沿用 "custom" */
    val ns: String,
    val file: String,
    val presetHash: String?,
    val nodeCount: Int,
    val edgeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val addedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("source", source)
        put("ns", ns)
        put("file", file)
        if (presetHash != null) put("presetHash", presetHash)
        put("nodeCount", nodeCount)
        put("edgeCount", edgeCount)
        put("subjectCount", subjectCount)
        put("categoryCount", categoryCount)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): MapEntry? {
            val key = o.optString("key").trim()
            val ns = o.optString("ns").trim()
            val file = o.optString("file").trim()
            if (key.isEmpty() || ns.isEmpty() || file.isEmpty()) return null
            return MapEntry(
                key = key,
                title = o.optString("title").ifBlank { "我的星图" },
                source = o.optString("source").ifBlank { StarMapStore.SOURCE_MANUAL },
                ns = ns,
                file = file,
                presetHash = o.optString("presetHash").takeIf { it.isNotBlank() },
                nodeCount = o.optInt("nodeCount", 0),
                edgeCount = o.optInt("edgeCount", 0),
                subjectCount = o.optInt("subjectCount", 0),
                categoryCount = o.optInt("categoryCount", 0),
                addedAt = o.optLong("addedAt", 0L),
            )
        }
    }
}

private class MapIndex {
    val maps = ArrayList<MapEntry>()
    val dismissedPresets = HashSet<String>()
}

private const val CUSTOM_DIR = "custom_maps"
private const val INDEX_FILE = "index.json"
private const val LEGACY_CUSTOM_FILE = "custom_map.json"
private const val LEGACY_KEY = "legacy"
private const val LEGACY_NAMESPACE = "custom"
private const val PRESET_DIR = "preset_maps"
private const val PRESET_INDEX_ASSET = "preset_maps/index.json"

private fun parseIndexFile(filesDir: File): MapIndex {
    val idx = MapIndex()
    val f = File(File(filesDir, CUSTOM_DIR), INDEX_FILE)
    if (!f.exists() || f.length() <= 0L) return idx
    val raw = runCatching { f.readText() }.getOrNull() ?: return idx
    return runCatching {
        val root = JSONObject(raw)
        root.optJSONArray("maps")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { o -> MapEntry.fromJson(o)?.let { idx.maps.add(it) } }
            }
        }
        root.optJSONArray("dismissedPresets")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let { idx.dismissedPresets.add(it) }
            }
        }
        idx
    }.getOrDefault(MapIndex())
}

/**
 * 星图模式与自定义星图存储。
 * - builtin：内置六科星图（assets/nodes.json + prereqs.json）
 * - custom：多份「我的星图」，每份独立文件、独立进度/配图/备份（ns），全部与内置六科隔离，可随时切换
 * - 预置：打包在 assets/preset_maps/ 里的星图（来自 预置星图/），首次启动或内容更新时自动进列表
 * - 节点库：每次导入/更新星图时自动累积本地定义的节点，供以后的新星图引用（引用不代表复制）
 */
class StarMapStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val initialActiveRef: String = prefs.getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN

    /** 当前是否「我的星图」模式（builtin / custom） */
    var activeMode by mutableStateOf(
        if (initialActiveRef == MODE_CUSTOM || initialActiveRef.startsWith("custom:")) MODE_CUSTOM else MODE_BUILTIN
    )
        private set

    /** 当前激活的自定义星图 key（builtin 模式为 null） */
    var activeKey by mutableStateOf(
        when {
            initialActiveRef.startsWith("custom:") -> initialActiveRef.removePrefix("custom:")
            initialActiveRef == MODE_CUSTOM -> LEGACY_KEY
            else -> null
        }
    )
        private set

    val isCustom: Boolean get() = activeMode == MODE_CUSTOM

    private val customDir: File get() = File(appContext.filesDir, CUSTOM_DIR)
    private val indexFile: File get() = File(customDir, INDEX_FILE)
    private val libraryFile: File get() = File(appContext.filesDir, LIBRARY_FILE)

    private fun readIndex(): MapIndex = parseIndexFile(appContext.filesDir)

    private fun writeIndex(idx: MapIndex) {
        val root = JSONObject().apply {
            put("format", "lattice-custom-maps")
            put("version", 1)
            put("maps", JSONArray().also { arr -> idx.maps.forEach { arr.put(it.toJson()) } })
            put("dismissedPresets", JSONArray().also { arr -> idx.dismissedPresets.forEach { arr.put(it) } })
        }
        writeAtomic(indexFile, root.toString())
    }

    /** 我的星图列表（按加入顺序；预置星图在前，手动导入的追加在后） */
    fun listCustomMaps(): List<CustomMapInfo> {
        val activeNow = if (activeMode == MODE_CUSTOM) activeKey else null
        return readIndex().maps.map {
            CustomMapInfo(
                key = it.key,
                title = it.title,
                source = it.source,
                nodeCount = it.nodeCount,
                edgeCount = it.edgeCount,
                subjectCount = it.subjectCount,
                categoryCount = it.categoryCount,
                active = it.key == activeNow,
            )
        }
    }

    fun hasCustomMap(): Boolean = readIndex().maps.isNotEmpty()

    /** 当前自定义星图独立存储用的 namespace（进度/配图/备份都按它隔离）；内置六科返回 "builtin" */
    fun activeNamespace(): String {
        if (activeMode != MODE_CUSTOM) return "builtin"
        return activeEntry()?.ns ?: "builtin"
    }

    private fun activeEntry(): MapEntry? {
        if (activeMode != MODE_CUSTOM) return null
        val key = activeKey ?: return null
        return readIndex().maps.firstOrNull { it.key == key }
    }

    fun customTitle(): String {
        val entry = activeEntry() ?: return "我的星图"
        return entry.title.ifBlank { "我的星图" }
    }

    fun customSummary(): MapImportSummary? {
        val parsed = readActiveCustom() ?: return null
        return summaryOf(parsed, activeKey.orEmpty())
    }

    /** 节点库里的节点数量，设置页展示用 */
    fun libraryCount(): Int = readLibraryNodes().size

    fun loadNodes(): List<KnowledgeNode> {
        if (activeMode == MODE_CUSTOM) {
            readActiveCustom()?.let { return it.nodes }
        }
        return NodeRepository.load(appContext)
    }

    fun loadPrerequisiteGraph(nodes: List<KnowledgeNode>): PrerequisiteGraph {
        if (activeMode == MODE_CUSTOM) {
            val parsed = readActiveCustom()
            if (parsed != null) return PrerequisiteGraph.fromMap(nodes, parsed.prereqs)
        }
        return PrerequisiteGraph.load(appContext, nodes)
    }

    /**
     * 解析并保存一份自定义星图（手动导入）。标识规则：JSON 顶层 id → 文件名（keyHint）→ 标题；
     * 同一标识已存在时更新那一份并保留它的独立进度，否则新增一份。不自动切换模式（由设置页确认后调用 switchToCustom）。
     * 支持 nodes 里的完整节点、字符串引用、"ref" 对象引用与覆盖字段、同文件 library 区块。
     */
    fun importJson(raw: String, keyHint: String? = null): MapImportResult {
        return try {
            val parsed = parseForImport(raw)
            val key = resolveKey(raw, keyHint, parsed.title)
            val idx = readIndex()
            val existing = idx.maps.firstOrNull { it.key == key }
            saveIntoIndex(idx, parsed, key, SOURCE_MANUAL, null, existing)
            writeIndex(idx)
            MapImportResult(summary = summaryOf(parsed, key))
        } catch (e: IllegalArgumentException) {
            MapImportResult(error = e.message ?: "导入失败")
        } catch (e: Exception) {
            MapImportResult(error = "读取或保存失败：${e.message ?: "未知错误"}")
        }
    }

    fun switchToCustom(key: String) {
        val entry = readIndex().maps.firstOrNull { it.key == key } ?: return
        activeMode = MODE_CUSTOM
        activeKey = entry.key
        prefs.edit()
            .putString(KEY_ACTIVE, "custom:${entry.key}")
            .putString(KEY_LAST_CUSTOM, entry.key)
            .apply()
    }

    fun switchToBuiltin() {
        activeMode = MODE_BUILTIN
        activeKey = null
        prefs.edit().putString(KEY_ACTIVE, MODE_BUILTIN).apply()
    }

    /** 星图页顶部快速切换：内置六科 ↔ 上次使用的「我的星图」；没有自定义星图时返回 false */
    fun toggleMapMode(): Boolean {
        if (activeMode == MODE_CUSTOM) {
            switchToBuiltin()
            return true
        }
        val maps = readIndex().maps
        if (maps.isEmpty()) return false
        val last = prefs.getString(KEY_LAST_CUSTOM, null)
        val target = maps.firstOrNull { it.key == last } ?: maps.first()
        switchToCustom(target.key)
        return true
    }

    /**
     * 预置星图：APK 里的 assets/preset_maps/（打包时从 预置星图/ 同步）会在启动时自动进「我的星图」列表。
     * - 缺的预置星图自动新增；预置来源且内容 hash 变了的自动覆盖更新（进度按 namespace 保留）；
     * - 用户手动导入/接管过的同名星图、手动删掉的预置星图不再自动覆盖/加回；
     * - 全新安装（没有 active 记录）且同步出了预置星图时，自动切到第一份；老用户保持原来的选择。
     * 返回 true 表示星图列表或当前模式有变化，调用方需要重新加载。
     */
    fun syncPresetMaps(): Boolean {
        var changed = migrateLegacyIfNeeded()
        val firstRun = !prefs.contains(KEY_ACTIVE)
        val presets = readPresetAssets()
        if (presets.isNotEmpty()) {
            val idx = readIndex()
            var idxChanged = false
            for (p in presets) {
                if (p.key in idx.dismissedPresets) continue
                val existing = idx.maps.firstOrNull { it.key == p.key }
                if (existing != null && existing.source != SOURCE_PRESET) continue
                if (existing != null && existing.presetHash == p.hash) continue
                val raw = readAssetText("$PRESET_DIR/${p.file}") ?: continue
                val parsed = runCatching { parseForImport(raw) }.getOrNull() ?: continue
                saveIntoIndex(idx, parsed, p.key, SOURCE_PRESET, p.hash, existing)
                idxChanged = true
                changed = true
            }
            if (idxChanged) writeIndex(idx)
            if (firstRun && idx.maps.isNotEmpty()) {
                switchToCustom(idx.maps.first().key)
                changed = true
            }
        }
        if (activeMode == MODE_CUSTOM && activeEntry() == null) {
            switchToBuiltin()
            changed = true
        }
        return changed
    }

    /** 删除一份我的星图：连同它独立的进度、配图、备份一起清掉；删除的是预置星图则不再自动加回 */
    fun deleteCustom(key: String) {
        val idx = readIndex()
        val entry = idx.maps.firstOrNull { it.key == key } ?: return
        idx.maps.removeAll { it.key == key }
        if (entry.source == SOURCE_PRESET) idx.dismissedPresets.add(key)
        writeIndex(idx)
        runCatching { File(customDir, entry.file).delete() }
        cleanupNamespace(entry.ns)
        if (activeMode == MODE_CUSTOM && activeKey == key) switchToBuiltin()
    }

    private fun cleanupNamespace(ns: String) {
        if (ns.isBlank() || ns == "builtin") return
        runCatching {
            appContext.getSharedPreferences("lattice_progress_$ns", Context.MODE_PRIVATE).edit().clear().apply()
        }
        runCatching { File(appContext.filesDir, "node_images_$ns").deleteRecursively() }
        runCatching { File(appContext.filesDir, "backup_$ns").deleteRecursively() }
    }

    /** 旧版单槽 custom_map.json 迁移成多份列表里的一份（namespace 沿用 "custom"，旧进度不丢） */
    private fun migrateLegacyIfNeeded(): Boolean {
        var changed = false
        val legacy = File(appContext.filesDir, LEGACY_CUSTOM_FILE)
        if (legacy.exists() && legacy.length() > 0L) {
            val raw = runCatching { legacy.readText() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val idx = readIndex()
                if (idx.maps.none { it.key == LEGACY_KEY }) {
                    val parsed = runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
                    if (parsed != null) {
                        saveIntoIndex(idx, parsed, LEGACY_KEY, SOURCE_MANUAL, null, null, nsOverride = LEGACY_NAMESPACE)
                        writeIndex(idx)
                    }
                }
                runCatching { legacy.delete() }
                changed = true
            }
        }
        if (prefs.getString(KEY_ACTIVE, null) == MODE_CUSTOM) {
            val idx = readIndex()
            if (idx.maps.any { it.key == LEGACY_KEY }) {
                activeMode = MODE_CUSTOM
                activeKey = LEGACY_KEY
                prefs.edit().putString(KEY_ACTIVE, "custom:$LEGACY_KEY").apply()
            } else {
                switchToBuiltin()
            }
            changed = true
        }
        return changed
    }

    private fun parseForImport(raw: String): ParsedCustomMap {
        val builtin = runCatching { NodeRepository.load(appContext) }
            .getOrNull().orEmpty().associateBy { it.id }
        val library = readLibraryNodes()
        return parseCustomMap(raw, library, builtin)
    }

    private fun resolveKey(raw: String, keyHint: String?, title: String): String {
        return topLevelId(raw) ?: keyHint?.trim()?.takeIf { it.isNotEmpty() } ?: title.trim().ifBlank { "我的星图" }
    }

    private fun topLevelId(raw: String): String? {
        val text = raw.trim().removePrefix("\uFEFF")
        if (!text.startsWith("{")) return null
        return runCatching { JSONObject(text).optString("id").trim().takeIf { it.isNotEmpty() } }.getOrNull()
    }

    private fun summaryOf(parsed: ParsedCustomMap, key: String): MapImportSummary {
        val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
        return MapImportSummary(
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
            key = key,
        )
    }

    private fun saveIntoIndex(
        idx: MapIndex,
        parsed: ParsedCustomMap,
        key: String,
        source: String,
        presetHash: String?,
        existing: MapEntry?,
        nsOverride: String? = null,
    ): MapEntry {
        val file = existing?.file ?: (sha256Hex(key).take(16) + ".json")
        val ns = existing?.ns?.takeIf { it.isNotBlank() } ?: nsOverride ?: newNamespace(key, idx)
        writeAtomic(File(customDir, file), serializeCustomMap(parsed))
        // 本地定义与 library 区块进入持久节点库；引用来的节点不改写节点库
        mergeLibrary(parsed.seedNodes)
        val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
        val entry = MapEntry(
            key = key,
            title = parsed.title.ifBlank { "我的星图" },
            source = source,
            ns = ns,
            file = file,
            presetHash = if (source == SOURCE_PRESET) presetHash else null,
            nodeCount = parsed.nodes.size,
            edgeCount = graph.edgeCount,
            subjectCount = parsed.nodes.map { it.subject }.distinct().size,
            categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
        )
        val at = idx.maps.indexOfFirst { it.key == key }
        if (at >= 0) idx.maps[at] = entry else idx.maps.add(entry)
        return entry
    }

    private fun newNamespace(key: String, idx: MapIndex): String {
        val used = idx.maps.map { it.ns }.toSet()
        var n = 8
        var ns = "custom_" + sha256Hex(key).take(n)
        while (ns in used && n < 40) {
            n += 4
            ns = "custom_" + sha256Hex(key).take(n)
        }
        return ns
    }

    private fun readPresetAssets(): List<PresetMapAsset> {
        val raw = readAssetText(PRESET_INDEX_ASSET) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("maps") ?: JSONArray()
            val out = ArrayList<PresetMapAsset>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("key").trim()
                val file = o.optString("file").trim()
                val hash = o.optString("hash").trim()
                if (key.isEmpty() || file.isEmpty() || hash.isEmpty()) continue
                out.add(PresetMapAsset(key, file, hash))
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun readAssetText(path: String): String? {
        return runCatching {
            appContext.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
    }

    private fun readActiveCustom(): ParsedCustomMap? {
        val entry = activeEntry() ?: return null
        val f = File(customDir, entry.file)
        val raw = runCatching { f.readText() }.getOrNull() ?: return null
        return runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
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
        private const val KEY_LAST_CUSTOM = "lastCustom"
        const val MODE_BUILTIN = "builtin"
        const val MODE_CUSTOM = "custom"
        const val LIBRARY_FILE = "node_library.json"
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_PRESET = "preset"

        private fun activeEntryOf(app: Context): MapEntry? {
            val ref = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN
            val key = when {
                ref.startsWith("custom:") -> ref.removePrefix("custom:")
                ref == MODE_CUSTOM -> LEGACY_KEY
                else -> return null
            }
            return parseIndexFile(app.filesDir).maps.firstOrNull { it.key == key }
        }

        /** 当前激活星图的独立 namespace（内置六科为 "builtin"），通知等静态入口用 */
        fun activeNamespaceOf(context: Context): String {
            val app = context.applicationContext
            return activeEntryOf(app)?.ns ?: "builtin"
        }

        fun activeNodes(context: Context): List<KnowledgeNode> {
            val app = context.applicationContext
            val entry = activeEntryOf(app) ?: return NodeRepository.load(app)
            val f = File(File(app.filesDir, CUSTOM_DIR), entry.file)
            val raw = runCatching { f.readText() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()?.let { return it.nodes }
            }
            return NodeRepository.load(app)
        }

        fun activePrereqGraph(context: Context, nodes: List<KnowledgeNode>): PrerequisiteGraph {
            val app = context.applicationContext
            val entry = activeEntryOf(app) ?: return PrerequisiteGraph.load(app, nodes)
            val f = File(File(app.filesDir, CUSTOM_DIR), entry.file)
            val raw = runCatching { f.readText() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val parsed = runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
                if (parsed != null) return PrerequisiteGraph.fromMap(nodes, parsed.prereqs)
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
