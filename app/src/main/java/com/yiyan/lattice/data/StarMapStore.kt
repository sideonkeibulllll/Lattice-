package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yiyan.lattice.sync.LiveStores
import com.yiyan.lattice.sync.Stamp
import com.yiyan.lattice.sync.SyncPrefs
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
    /** 导入 JSON 顶层的 version（缺省 1） */
    val version: Long = 1L,
    /** 本机已有条目的版本；0 表示此前不存在（新增） */
    val existingVersion: Long = 0L,
    /** 这个星域在「我的星域」列表里的标识，导入后确认切换时用 */
    val key: String = "",
    /** 「加入现有星域」预览：目标星域名、会新增/更新的星图、节点增改数 */
    val joinTargetTitle: String = "",
    val joinNewStars: List<String> = emptyList(),
    val joinUpdatedStars: List<String> = emptyList(),
    val joinAddedNodes: Int = 0,
    val joinUpdatedNodes: Int = 0,
    val joinAddedEdges: Int = 0,
)

data class MapImportResult(
    val summary: MapImportSummary? = null,
    val error: String? = null,
)

/** 星域里的一张星图（subject）及其节点数，给「我的 → 星域管理」用 */
data class StarMapInfo(val name: String, val nodeCount: Int)

/** 星域结构操作（改名/删除/合并/移出）的结果；ok=false 时 message 是给主人看的原因 */
data class DomainOpResult(
    val ok: Boolean,
    val message: String,
    /** 操作产生的新星域 key（如「移出为独立星域」），没有则为空 */
    val newKey: String = "",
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
    /** 导入文件里的 compiler 元数据块（源脚本编译产物才有：sourceHash / snapshotSources / snapshotHashes） */
    val compiler: String? = null,
)

/** 一份自定义星图的列表信息（来自索引，不用解析整份星图） */
data class CustomMapInfo(
    val key: String,
    val title: String,
    val source: String,
    /** 星域版本号（JSON 顶层 version，缺省视为 1） */
    val version: Long,
    val nodeCount: Int,
    val edgeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val active: Boolean,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val lastOpenedAt: Long = 0L,
)

private data class PresetMapAsset(
    val key: String,
    val title: String,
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
    /** 星图版本号（导入 JSON 顶层 version；旧索引无此字段按 1 迁移） */
    val version: Long = 1L,
    val nodeCount: Int,
    val edgeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val addedAt: Long,
    val updatedAt: Long = 0L,
    val updatedBy: String = "",
    /** 置顶 / 归档 / 最近打开（仅本地偏好，不参与同步） */
    val pinnedAt: Long = 0L,
    val archivedAt: Long = 0L,
    val lastOpenedAt: Long = 0L,
    /** 源脚本编译元数据（JSON 原文；仅源脚本编译产物有） */
    val compilerJson: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("source", source)
        put("ns", ns)
        put("file", file)
        if (presetHash != null) put("presetHash", presetHash)
        put("version", version)
        put("nodeCount", nodeCount)
        put("edgeCount", edgeCount)
        put("subjectCount", subjectCount)
        put("categoryCount", categoryCount)
        put("addedAt", addedAt)
        put("updatedAt", updatedAt)
        put("updatedBy", updatedBy)
        if (pinnedAt != 0L) put("pinnedAt", pinnedAt)
        if (archivedAt != 0L) put("archivedAt", archivedAt)
        if (lastOpenedAt != 0L) put("lastOpenedAt", lastOpenedAt)
        if (!compilerJson.isNullOrBlank()) {
            runCatching { JSONObject(compilerJson) }.getOrNull()?.let { put("compiler", it) }
        }
    }

    companion object {
        fun fromJson(o: JSONObject): MapEntry? {
            val key = o.optString("key").trim()
            val ns = o.optString("ns").trim()
            val file = o.optString("file").trim()
            if (key.isEmpty() || ns.isEmpty() || file.isEmpty()) return null
            return MapEntry(
                key = key,
                title = o.optString("title").ifBlank { "我的星域" },
                source = o.optString("source").ifBlank { StarMapStore.SOURCE_MANUAL },
                ns = ns,
                file = file,
                presetHash = o.optString("presetHash").takeIf { it.isNotBlank() },
                version = o.optLong("version", 1L).coerceAtLeast(1L),
                nodeCount = o.optInt("nodeCount", 0),
                edgeCount = o.optInt("edgeCount", 0),
                subjectCount = o.optInt("subjectCount", 0),
                categoryCount = o.optInt("categoryCount", 0),
                addedAt = o.optLong("addedAt", 0L),
                updatedAt = o.optLong("updatedAt", 0L),
                updatedBy = o.optString("updatedBy", ""),
                pinnedAt = o.optLong("pinnedAt", 0L),
                archivedAt = o.optLong("archivedAt", 0L),
                lastOpenedAt = o.optLong("lastOpenedAt", 0L),
                compilerJson = o.optJSONObject("compiler")?.toString(),
            )
        }
    }
}

/** 手动删除星域留下的墓碑（同步用；预置星图的删除只在本机生效，不参与同步） */
private data class MapTombstone(
    val key: String,
    val title: String,
    val ns: String,
    val at: Long,
    val by: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("ns", ns)
        put("at", at)
        put("by", by)
    }

    companion object {
        fun fromJson(o: JSONObject): MapTombstone? {
            val key = o.optString("key").trim()
            if (key.isEmpty()) return null
            return MapTombstone(key, o.optString("title"), o.optString("ns"), o.optLong("at", 0L), o.optString("by", ""))
        }
    }
}

private class MapIndex {
    val maps = ArrayList<MapEntry>()
    val dismissedPresets = HashSet<String>()
    /** 被删掉但 APK 仍带着的预置星图：预置域 key → 被删的星图名（subject）集合 */
    val dismissedPresetStars = LinkedHashMap<String, MutableSet<String>>()
    val tombstones = ArrayList<MapTombstone>()
}

/** 自定义星图定义同步项 */
data class MapSyncItem(
    val key: String,
    val title: String,
    val source: String,
    val ns: String,
    val file: String,
    val presetHash: String?,
    /** 星图版本号；对端旧版本没传时按 1 */
    val version: Long = 1L,
    val nodeCount: Int,
    val edgeCount: Int,
    val subjectCount: Int,
    val categoryCount: Int,
    val addedAt: Long,
    val content: String,
    val stamp: Stamp,
)

/** 星图删除墓碑同步项 */
data class MapTombItem(val key: String, val title: String, val ns: String, val stamp: Stamp)

/** 节点库条目同步项 */
data class LibrarySyncItem(val node: KnowledgeNode, val stamp: Stamp)

/** 自定义星图同步快照 */
data class MapSyncSnapshot(
    val maps: List<MapSyncItem>,
    val tombstones: List<MapTombItem>,
    val library: List<LibrarySyncItem>,
)

/** 某份星图（含预置星图）的进度同步定位：ns + 标题 + 星图定义内容（用来查节点名） */
data class MapProgressTarget(val ns: String, val title: String, val content: String)

private const val CUSTOM_DIR = "custom_maps"
private const val INDEX_FILE = "index.json"
private const val LEGACY_CUSTOM_FILE = "custom_map.json"
private const val LEGACY_KEY = "legacy"
private const val LEGACY_NAMESPACE = "custom"
private const val PRESET_DIR = "preset_maps"
private const val PRESET_INDEX_ASSET = "preset_maps/index.json"
private const val MIGRATIONS_DIR = "migrations"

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
        root.optJSONObject("dismissedPresetStars")?.let { o ->
            val names = o.keys()
            while (names.hasNext()) {
                val key = names.next().trim()
                if (key.isEmpty()) continue
                val arr = o.optJSONArray(key) ?: continue
                val set = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { set.add(it) }
                }
                if (set.isNotEmpty()) idx.dismissedPresetStars[key] = set
            }
        }
        root.optJSONArray("tombstones")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { o -> MapTombstone.fromJson(o)?.let { idx.tombstones.add(it) } }
            }
        }
        idx
    }.getOrDefault(MapIndex())
}

/**
 * 星域模式与自定义星域存储（星域 = 包，可含多张星图；星图 = 包内 subject 分区）。
 * - builtin：内置六科星图（assets/nodes.json + prereqs.json）
 * - custom：多份「我的星域」（每份可含多张星图），每份独立文件、独立进度/配图/备份（ns），全部与内置六科隔离，可随时切换
 * - 预置：打包在 assets/preset_maps/ 里的星图（来自 预置星图/），首次启动或内容更新时自动进列表
 * - 节点库：每次导入/更新星图时自动累积本地定义的节点，供以后的新星图引用（引用不代表复制）
 */
class StarMapStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val initialActiveRef: String = prefs.getString(KEY_ACTIVE, MODE_BUILTIN) ?: MODE_BUILTIN

    /** 当前是否「我的星域」模式（builtin / custom） */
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
            put("dismissedPresetStars", JSONObject().also { o ->
                idx.dismissedPresetStars.forEach { (k, v) ->
                    o.put(k, JSONArray().also { arr -> v.forEach { arr.put(it) } })
                }
            })
            put("tombstones", JSONArray().also { arr -> idx.tombstones.forEach { arr.put(it.toJson()) } })
        }
        writeAtomic(indexFile, root.toString())
    }

    private fun devId(): String = SyncPrefs.deviceId(appContext)

    /** 我的星域列表（按加入顺序；预置星域在前，手动导入的追加在后） */
    fun listCustomMaps(): List<CustomMapInfo> {
        val activeNow = if (activeMode == MODE_CUSTOM) activeKey else null
        return readIndex().maps.map {
            CustomMapInfo(
                key = it.key,
                title = it.title,
                source = it.source,
                version = it.version,
                nodeCount = it.nodeCount,
                edgeCount = it.edgeCount,
                subjectCount = it.subjectCount,
                categoryCount = it.categoryCount,
                active = it.key == activeNow,
                pinned = it.pinnedAt != 0L,
                archived = it.archivedAt != 0L,
                lastOpenedAt = it.lastOpenedAt,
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
        val entry = activeEntry() ?: return "我的星域"
        return entry.title.ifBlank { "我的星域" }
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
            val version = topLevelVersion(raw)
            val idx = readIndex()
            val existing = idx.maps.firstOrNull { it.key == key }
            // 版本保护：导入更旧的版本直接拒绝，防止误把新数据降级覆盖；想降级请先删除该星图
            if (existing != null && version < existing.version) {
                throw IllegalArgumentException(
                    "本机已有《${existing.title}》v${existing.version}，导入文件是 v$version，已取消导入" +
                        "（进度未受影响；如确要降级，请先删除这份星图再重新导入）",
                )
            }
            saveIntoIndex(idx, parsed, key, SOURCE_MANUAL, null, existing, version = version)
            writeIndex(idx)
            MapImportResult(
                summary = MapImportSummary(
                    title = parsed.title,
                    nodeCount = parsed.nodes.size,
                    subjectCount = parsed.nodes.map { it.subject }.distinct().size,
                    categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
                    edgeCount = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs).edgeCount,
                    warnings = parsed.warnings,
                    localCount = parsed.localCount,
                    builtinRefCount = parsed.builtinRefCount,
                    libraryRefCount = parsed.libraryRefCount,
                    unresolvedRefCount = parsed.unresolvedRefCount,
                    version = version,
                    existingVersion = existing?.version ?: 0L,
                    key = key,
                ),
            )
        } catch (e: IllegalArgumentException) {
            MapImportResult(error = e.message ?: "导入失败")
        } catch (e: Exception) {
            MapImportResult(error = "读取或保存失败：${e.message ?: "未知错误"}")
        }
    }

    /** 只解析不落盘：给导入确认弹窗预览（标识、版本、警告），主人确认后才真正导入 */
    fun previewImport(raw: String, keyHint: String? = null): MapImportResult {
        return try {
            val parsed = parseForImport(raw)
            val key = resolveKey(raw, keyHint, parsed.title)
            val version = topLevelVersion(raw)
            val existing = readIndex().maps.firstOrNull { it.key == key }
            // 版本保护：导入更旧的版本直接拒绝，防止误把新数据降级覆盖；想降级请先删除该星图
            if (existing != null && version < existing.version) {
                throw IllegalArgumentException(
                    "本机已有《${existing.title}》v${existing.version}，导入文件是 v$version，已取消导入" +
                        "（进度未受影响；如确要降级，请先删除这个星域再重新导入）",
                )
            }
            MapImportResult(
                summary = summaryOf(parsed, key).copy(version = version, existingVersion = existing?.version ?: 0L),
            )
        } catch (e: IllegalArgumentException) {
            MapImportResult(error = e.message ?: "导入失败")
        } catch (e: Exception) {
            MapImportResult(error = "读取失败：${e.message ?: "未知错误"}")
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
        // 记录最近打开（星域选择器排序用）
        runCatching {
            val idx = readIndex()
            val at = idx.maps.indexOfFirst { it.key == key }
            if (at >= 0) {
                idx.maps[at] = idx.maps[at].copy(lastOpenedAt = System.currentTimeMillis())
                writeIndex(idx)
            }
        }
    }

    /** 置顶 / 取消置顶（星域选择器排序用，仅本地） */
    fun setPinned(key: String, pinned: Boolean): DomainOpResult = domainOp {
        setLocalFlag(key) { it.copy(pinnedAt = if (pinned) System.currentTimeMillis() else 0L) }
        if (pinned) "已置顶" else "已取消置顶"
    }

    /** 归档 / 取消归档（归档的星域收进选择器的「已归档」，可随时恢复） */
    fun setArchived(key: String, archived: Boolean): DomainOpResult = domainOp {
        setLocalFlag(key) { it.copy(archivedAt = if (archived) System.currentTimeMillis() else 0L) }
        if (archived) "已归档，可在星域选择器的「已归档」里找到" else "已取消归档"
    }

    private fun setLocalFlag(key: String, transform: (MapEntry) -> MapEntry) {
        val idx = readIndex()
        val at = idx.maps.indexOfFirst { it.key == key }
        if (at >= 0) {
            idx.maps[at] = transform(idx.maps[at])
            writeIndex(idx)
        }
    }

    fun switchToBuiltin() {
        activeMode = MODE_BUILTIN
        activeKey = null
        prefs.edit().putString(KEY_ACTIVE, MODE_BUILTIN).apply()
    }

    /** 星图页顶部快速切换：内置六科 ↔ 上次使用的「我的星域」；没有自定义星图时返回 false */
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

    /* ------------------------------------------------------------------ */
    /* 星域内多星图：结构管理与进度迁移                                      */
    /* 名词：星域 = 这份包（MapEntry + ns）；星图 = 包内的 subject 分区        */
    /* ------------------------------------------------------------------ */

    /** 某个星域里的星图列表（按节点顺序，也就是星图页顶部 chips 的顺序） */
    fun starMapsOf(key: String): List<StarMapInfo> {
        val entry = readIndex().maps.firstOrNull { it.key == key } ?: return emptyList()
        val domain = readDomain(entry) ?: return emptyList()
        return StarDomainOps.subjectsOf(domain.nodes).map { s ->
            StarMapInfo(s, domain.nodes.count { it.subject == s })
        }
    }

    /** 星域改名：只改显示名，key / ns / 节点 id 都不动，进度原地保留 */
    fun renameDomain(key: String, title: String): DomainOpResult = domainOp {
        val name = title.trim()
        if (name.isEmpty()) throw IllegalArgumentException("星域名不能为空")
        val idx = readIndex()
        val entry = entryOf(idx, key)
        if (entry.title == name) return@domainOp "名字没变"
        val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        writeDomain(idx, entry, domain.copy(title = name))
        "星域已改名为「$name」，进度不变"
    }

    /** 星图改名：节点 id 不变；摸底记录的组键（subject|category）跟着改名 */
    fun renameStarMap(key: String, oldSubject: String, newSubject: String): DomainOpResult = domainOp {
        val idx = readIndex()
        val entry = entryOf(idx, key)
        val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        val out = StarDomainOps.renameStarMap(domain, oldSubject, newSubject)
        val at = System.currentTimeMillis()
        transformProgress(entry.ns) { raw -> StarDomainOps.progressRenameGroups(raw, out.groupRenames, at, devId()) }
        writeDomain(idx, entry, out.model)
        "星图「$oldSubject」已改名为「${newSubject.trim()}」，星星进度和摸底记录都跟着走"
    }

    /** 删除一张星图：连同它的节点、前置连线和进度；星域至少保留一张星图 */
    fun deleteStarMap(key: String, subject: String): DomainOpResult = domainOp {
        val idx = readIndex()
        val entry = entryOf(idx, key)
        val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        val out = StarDomainOps.deleteStarMap(domain, subject)
        val at = System.currentTimeMillis()
        val rawBefore = readProgressRaw(entry.ns)
        transformProgress(entry.ns) { raw ->
            StarDomainOps.progressRemove(raw, out.removedNodeIds, out.removedGroupKeys, at, devId())
        }
        deleteImages(entry.ns, StarDomainOps.imageFilesOf(rawBefore, out.removedNodeIds))
        writeDomain(idx, entry, out.model)
        // 删掉的若是 APK 预置里的星图，记一笔：重装/升级后还能在恢复页把这颗星图找回来
        presetAssetOf(key)?.let { asset ->
            readAssetDomain(asset)?.let { preset ->
                StarDomainOps.matchDeletedPresetSubject(preset, subject, out.removedNodeIds)?.let { matched ->
                    idx.dismissedPresetStars.getOrPut(key) { LinkedHashSet() }.add(matched)
                    writeIndex(idx)
                }
            }
        }
        "已删除星图「$subject」和它 ${out.removedNodeIds.size} 颗星的进度"
    }

    /** 调整星图顺序（决定顶部 chips 的顺序） */
    fun reorderStarMaps(key: String, order: List<String>): DomainOpResult = domainOp {
        val idx = readIndex()
        val entry = entryOf(idx, key)
        val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        writeDomain(idx, entry, StarDomainOps.reorderStarMaps(domain, order))
        "星图顺序已更新"
    }

    /**
     * 把一张星图移出成独立星域：节点和它们之间的连线搬过去，
     * 这些星的点亮记录、雾区、配图、摸底结果一并搬走，原星域里留下清空墓碑。
     */
    fun extractStarMap(key: String, subject: String, newTitle: String): DomainOpResult {
        return try {
            val idx = readIndex()
            val entry = entryOf(idx, key)
            val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
            val (out, part) = StarDomainOps.extractStarMap(domain, subject, newTitle)
            val at = System.currentTimeMillis()
            val newKey = uniqueKey(part.title, idx)
            val newEntry = MapEntry(
                key = newKey,
                title = part.title.ifBlank { "我的星域" },
                source = SOURCE_MANUAL,
                ns = newNamespace(newKey, idx),
                file = sha256Hex(newKey).take(16) + ".json",
                presetHash = null,
                version = entry.version,
                nodeCount = part.nodes.size,
                edgeCount = PrerequisiteGraph.fromMap(part.nodes, part.prereqs).edgeCount,
                subjectCount = 1,
                categoryCount = part.nodes.map { it.groupKey }.distinct().size,
                addedAt = at,
                updatedAt = at,
                updatedBy = devId(),
            )
            writeAtomic(File(customDir, newEntry.file), serializeDomain(part))
            val ids = part.nodes.map { it.id }.toSet()
            val groupKeys = part.nodes.map { it.groupKey }.toSet()
            copyImages(entry.ns, newEntry.ns)
            val sourceRaw = readProgressRaw(entry.ns)
            var moved = 0
            var first = true
            transformProgress(newEntry.ns) { t ->
                val r = StarDomainOps.progressMerge(t, sourceRaw, { it in ids }, { it in groupKeys }, { it })
                if (first) { moved = r.movedNodes; first = false }
                r.raw
            }
            transformProgress(entry.ns) { s -> StarDomainOps.progressRemove(s, ids, groupKeys, at, devId()) }
            deleteImages(entry.ns, StarDomainOps.imageFilesOf(sourceRaw, ids))
            writeDomain(idx, entry, out.model)
            idx.maps.add(newEntry)
            writeIndex(idx)
            DomainOpResult(true, "已把「$subject」移出为独立星域「${newEntry.title}」，$moved 颗星的进度一起搬走", newKey)
        } catch (e: IllegalArgumentException) {
            DomainOpResult(false, e.message ?: "操作失败")
        } catch (e: Exception) {
            DomainOpResult(false, "操作失败：${e.message ?: "未知错误"}")
        }
    }

    /**
     * 把 sourceKey 整个并入 targetKey：节点取并集（同 id 同星图覆盖、同 id 不同星图报错），
     * 进度按节点 id 接回（摸底记录按组键映射），原星域连同文件一起移除。
     */
    fun mergeDomainInto(sourceKey: String, targetKey: String): DomainOpResult = domainOp {
        if (sourceKey == targetKey) throw IllegalArgumentException("不能并入自己")
        val idx = readIndex()
        val src = entryOf(idx, sourceKey)
        val dst = entryOf(idx, targetKey)
        val sDomain = readDomain(src) ?: throw IllegalArgumentException("星域文件读取失败")
        val dDomain = readDomain(dst) ?: throw IllegalArgumentException("星域文件读取失败")
        val out = StarDomainOps.append(dDomain, sDomain)
        val at = System.currentTimeMillis()
        val groupMap = StarDomainOps.groupKeyMapByNode(sDomain.nodes, out.model.nodes)
        copyImages(src.ns, dst.ns)
        val sourceRaw = readProgressRaw(src.ns)
        var moved = 0
        var movedGroups = 0
        var first = true
        transformProgress(dst.ns) { t ->
            val r = StarDomainOps.progressMerge(t, sourceRaw, { true }, { true }, { groupMap[it] ?: it })
            if (first) { moved = r.movedNodes; movedGroups = r.movedGroups; first = false }
            r.raw
        }
        writeDomain(idx, dst, out.model.copy(title = dst.title.ifBlank { dDomain.title }), maxOf(src.version, dst.version))
        // 原星域退场：进度已经搬走，原文留档一份到 migrations/ 以防万一
        if (!sourceRaw.isNullOrBlank()) {
            runCatching {
                val dir = File(appContext.filesDir, MIGRATIONS_DIR).apply { mkdirs() }
                File(dir, "${src.ns}-$at.json").writeText(sourceRaw, Charsets.UTF_8)
            }
        }
        idx.maps.removeAll { it.key == src.key }
        writeIndex(idx)
        runCatching { File(customDir, src.file).delete() }
        cleanupNamespace(src.ns)
        if (activeMode == MODE_CUSTOM && activeKey == src.key) switchToCustom(dst.key)
        "已把「${src.title}」并入「${dst.title}」：接回 $moved 颗星的进度、$movedGroups 条摸底记录，原星域已移除"
    }

    /** 预览「加入现有星域」：不落盘，给确认弹窗看会新增/更新哪些星图 */
    fun previewJoin(domainKey: String, raw: String): MapImportResult = try {
        val idx = readIndex()
        val entry = entryOf(idx, domainKey)
        val target = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        val parsed = parseForImport(raw)
        val version = topLevelVersion(raw)
        if (version < entry.version) {
            throw IllegalArgumentException(
                "星域「${entry.title}」已是 v${entry.version}，这份文件是 v$version，已取消导入" +
                    "（进度未受影响；如确要降级，请先删除这个星域再重新导入）",
            )
        }
        val out = StarDomainOps.append(target, StarDomainModel(entry.title, parsed.nodes, parsed.prereqs))
        val incoming = StarDomainOps.subjectsOf(parsed.nodes)
        val existing = StarDomainOps.subjectsOf(target.nodes)
        MapImportResult(
            MapImportSummary(
                title = parsed.title,
                nodeCount = parsed.nodes.size,
                subjectCount = incoming.size,
                categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
                edgeCount = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs).edgeCount,
                warnings = parsed.warnings,
                localCount = parsed.localCount,
                builtinRefCount = parsed.builtinRefCount,
                libraryRefCount = parsed.libraryRefCount,
                unresolvedRefCount = parsed.unresolvedRefCount,
                version = version,
                existingVersion = entry.version,
                key = entry.key,
                joinTargetTitle = entry.title,
                joinNewStars = incoming.filter { it !in existing },
                joinUpdatedStars = incoming.filter { it in existing },
                joinAddedNodes = out.addedNodeIds.size,
                joinUpdatedNodes = out.updatedNodeIds.size,
                joinAddedEdges = out.addedEdgeCount,
            ),
        )
    } catch (e: IllegalArgumentException) {
        MapImportResult(error = e.message ?: "导入失败")
    } catch (e: Exception) {
        MapImportResult(error = "读取失败：${e.message ?: "未知错误"}")
    }

    /** 「加入现有星域」：新星图追加、同 id 节点更新，进度原地保留；版本取两者较高者 */
    fun importIntoDomain(domainKey: String, raw: String): MapImportResult {
        val preview = previewJoin(domainKey, raw)
        val summary = preview.summary ?: return preview
        return try {
            val idx = readIndex()
            val entry = entryOf(idx, domainKey)
            val target = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
            val parsed = parseForImport(raw)
            val out = StarDomainOps.append(target, StarDomainModel(entry.title, parsed.nodes, parsed.prereqs))
            writeDomain(idx, entry, out.model, maxOf(summary.version, entry.version))
            mergeLibrary(parsed.seedNodes)
            preview
        } catch (e: IllegalArgumentException) {
            MapImportResult(error = e.message ?: "导入失败")
        } catch (e: Exception) {
            MapImportResult(error = "保存失败：${e.message ?: "未知错误"}")
        }
    }

    /** 启动迁移（如预置星域合并）给主人看的一次性提示，取走即清 */
    fun takeMigrationNotice(): String? {
        val text = prefs.getString(KEY_MIGRATION_NOTICE, null)?.takeIf { it.isNotBlank() } ?: return null
        prefs.edit().remove(KEY_MIGRATION_NOTICE).apply()
        return text
    }

    /* ---------------- 预置星域恢复与启动提醒 ---------------- */

    data class PresetRestoreInfo(
        /** 恢复页/跳过记录用的稳定标识：整域恢复 = 域 key；单张星图恢复 = "key::subject" */
        val key: String,
        val title: String,
        /** 所属预置域 key（整域恢复时就是 key 本身） */
        val presetKey: String = key,
        /** 单张预置星图时为星图名；整域恢复为 null */
        val subject: String? = null,
    )

    /**
     * 被删过但 APK 里仍然打包着的预置内容，可一键恢复：
     * 1) 整份预置星域被删（dismissedPresets）；
     * 2) 预置星域还在，但其中某张预置星图被删（dismissedPresetStars），且 APK 里还带着、当前星域里确实没有。
     */
    fun listRestoreablePresets(): List<PresetRestoreInfo> {
        val idx = readIndex()
        val assets = readPresetAssets()
        if (assets.isEmpty()) return emptyList()
        val assetByKey = assets.associateBy { it.key }
        val out = ArrayList<PresetRestoreInfo>()
        for (key in idx.dismissedPresets) {
            val asset = assetByKey[key] ?: continue
            out.add(PresetRestoreInfo(key, asset.title, key, null))
        }
        for ((key, subjects) in idx.dismissedPresetStars) {
            if (key in idx.dismissedPresets) continue
            val asset = assetByKey[key] ?: continue
            val preset = readAssetDomain(asset) ?: continue
            val presetSubjects = StarDomainOps.subjectsOf(preset.nodes)
            val entry = idx.maps.firstOrNull { it.key == key }
            val current = entry?.let { readDomain(it) }
            val currentSubjects = current?.let { StarDomainOps.subjectsOf(it.nodes) }.orEmpty().toSet()
            val domainTitle = current?.title ?: entry?.title ?: asset.title
            for (subject in subjects) {
                if (subject !in presetSubjects) continue
                if (subject in currentSubjects) continue
                out.add(PresetRestoreInfo(starRestoreId(key, subject), "$domainTitle · $subject", key, subject))
            }
        }
        return out
    }

    private fun starRestoreId(key: String, subject: String): String = "$key::$subject"

    private fun presetAssetOf(key: String): PresetMapAsset? = readPresetAssets().firstOrNull { it.key == key }

    private fun readAssetDomain(asset: PresetMapAsset): StarDomainModel? {
        val raw = readAssetText("$PRESET_DIR/${asset.file}") ?: return null
        return runCatching { parseForImport(raw) }.getOrNull()?.let { StarDomainModel(it.title, it.nodes, it.prereqs) }
    }

    /** 恢复一份被删除的预置星域：全新进度 */
    fun restorePreset(key: String): DomainOpResult = domainOp {
        val idx = readIndex()
        if (idx.maps.any { it.key == key }) throw IllegalArgumentException("这个星域已经在列表里了")
        val asset = presetAssetOf(key) ?: throw IllegalArgumentException("APK 里没有这份预置星域")
        val raw = readAssetText("$PRESET_DIR/${asset.file}")
            ?: throw IllegalArgumentException("读取预置星域失败")
        val parsed = parseForImport(raw)
        val entry = saveIntoIndex(idx, parsed, asset.key, SOURCE_PRESET, asset.hash, null, version = topLevelVersion(raw))
        idx.dismissedPresets.remove(key)
        idx.dismissedPresetStars.remove(key)
        writeIndex(idx)
        "已恢复预置星域「${entry.title}」（全新进度）"
    }

    /** 恢复一张被删的预置星图：并回现有星域（其它星图与进度原样保留，这张星图是全新进度） */
    fun restorePresetStar(key: String, subject: String): DomainOpResult = domainOp {
        val idx = readIndex()
        val asset = presetAssetOf(key) ?: throw IllegalArgumentException("APK 里没有这份预置星图")
        val preset = readAssetDomain(asset) ?: throw IllegalArgumentException("读取预置星域失败")
        val nodes = preset.nodes.filter { it.subject == subject }
        if (nodes.isEmpty()) throw IllegalArgumentException("APK 里没有星图「$subject」")
        val entry = idx.maps.firstOrNull { it.key == key }
        if (entry == null) {
            // 整个星域也不在了：直接整域恢复（星图自然包含在内）
            val res = restorePreset(key)
            if (!res.ok) throw IllegalArgumentException(res.message)
            return@domainOp res.message
        }
        val domain = readDomain(entry) ?: throw IllegalArgumentException("星域文件读取失败")
        if (domain.nodes.any { it.subject == subject }) throw IllegalArgumentException("星图「$subject」已经在星域里了")
        val incoming = StarDomainModel(subject, nodes, StarDomainOps.prune(nodes, preset.prereqs))
        val out = StarDomainOps.append(domain, incoming)
        writeDomain(idx, entry, out.model)
        idx.dismissedPresetStars[key]?.let { set ->
            set.remove(subject)
            if (set.isEmpty()) idx.dismissedPresetStars.remove(key)
        }
        writeIndex(idx)
        "已恢复预置星图「$subject」（全新进度）"
    }

    /** 启动提醒开关：关闭后启动时不再弹「可恢复的预置星域」页面 */
    fun isPresetRestorePromptEnabled(): Boolean = prefs.getBoolean(KEY_RESTORE_PROMPT, true)

    fun setPresetRestorePromptEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESTORE_PROMPT, enabled).apply()
    }

    /** 本次启动要弹的恢复清单：开关关闭时不弹；与上次跳过的集合相同也不重复弹 */
    fun pendingPresetRestores(): List<PresetRestoreInfo> {
        if (!isPresetRestorePromptEnabled()) return emptyList()
        val all = listRestoreablePresets()
        if (all.isEmpty()) return emptyList()
        val skipped = prefs.getStringSet(KEY_RESTORE_SKIPPED, null) ?: return all
        val keys = all.map { it.key }
        if (keys.size == skipped.size && keys.all { it in skipped }) return emptyList()
        return all
    }

    /** 用户点了「跳过」：记住这份集合，dismissed 集合变化（如新版本退休出新星域）时才会再弹 */
    fun markRestoreSkipped() {
        val keys = listRestoreablePresets().map { it.key }.toSet()
        prefs.edit().putStringSet(KEY_RESTORE_SKIPPED, keys).apply()
    }

    private fun domainOp(block: () -> String): DomainOpResult = try {
        DomainOpResult(true, block())
    } catch (e: IllegalArgumentException) {
        DomainOpResult(false, e.message ?: "操作失败")
    } catch (e: Exception) {
        DomainOpResult(false, "操作失败：${e.message ?: "未知错误"}")
    }

    private fun entryOf(idx: MapIndex, key: String): MapEntry =
        idx.maps.firstOrNull { it.key == key } ?: throw IllegalArgumentException("找不到这个星域")

    private fun readDomain(entry: MapEntry): StarDomainModel? {
        val raw = runCatching { File(customDir, entry.file).readText() }.getOrNull() ?: return null
        return parseStoredDomain(raw)
    }

    /** 按星域名或标识查一份已存在的星域模型（星图源语言「取自」快照用） */
    fun domainModelFor(name: String): StarDomainModel? {
        val wanted = name.trim()
        val entry = readIndex().maps.firstOrNull { it.key == wanted || it.title == wanted } ?: return null
        return readDomain(entry)
    }

    /**
     * 快照上游更新检查：源脚本编译时记下的「源星域内容指纹」与该星域当前内容指纹不一致 → 上游已更新。
     * 返回 { 本星域 key → [已更新的源星域名（显示用标题）] }；只提示、不自动改任何数据。
     */
    fun snapshotUpdates(): Map<String, List<String>> {
        val idx = readIndex()
        val out = LinkedHashMap<String, MutableList<String>>()
        for (e in idx.maps) {
            val cj = e.compilerJson ?: continue
            val hashes = runCatching { JSONObject(cj).optJSONObject("snapshotHashes") }.getOrNull() ?: continue
            val names = hashes.keys()
            while (names.hasNext()) {
                val srcName = names.next()
                val recorded = hashes.optString(srcName).trim()
                if (recorded.isEmpty()) continue
                val srcEntry = idx.maps.firstOrNull { it.key == srcName || it.title == srcName } ?: continue
                val srcModel = readDomain(srcEntry) ?: continue
                if (StarScript.contentFingerprint(srcModel) != recorded) {
                    out.getOrPut(e.key) { ArrayList() }.add(srcEntry.title)
                }
            }
        }
        return out
    }

    private fun uniqueKey(base: String, idx: MapIndex): String {
        val used = idx.maps.map { it.key }.toHashSet()
        val candidate = base.trim().ifBlank { "domain" }
        if (candidate !in used) return candidate
        var i = 2
        while ("$candidate-$i" in used) i++
        return "$candidate-$i"
    }

    /** 写回星域文件并更新索引条目；用户改过的星域一律转成手动来源，之后不再被预置自动覆盖 */
    private fun writeDomain(
        idx: MapIndex,
        old: MapEntry,
        model: StarDomainModel,
        version: Long = old.version,
    ): MapEntry {
        writeAtomic(File(customDir, old.file), serializeDomain(model))
        val graph = PrerequisiteGraph.fromMap(model.nodes, model.prereqs)
        val entry = MapEntry(
            key = old.key,
            title = model.title.ifBlank { "我的星域" },
            source = SOURCE_MANUAL,
            ns = old.ns,
            file = old.file,
            presetHash = null,
            version = version,
            nodeCount = model.nodes.size,
            edgeCount = graph.edgeCount,
            subjectCount = StarDomainOps.subjectsOf(model.nodes).size,
            categoryCount = model.nodes.map { it.groupKey }.distinct().size,
            addedAt = old.addedAt,
            updatedAt = System.currentTimeMillis(),
            updatedBy = devId(),
            pinnedAt = old.pinnedAt,
            archivedAt = old.archivedAt,
            lastOpenedAt = old.lastOpenedAt,
            compilerJson = old.compilerJson,
        )
        val at = idx.maps.indexOfFirst { it.key == old.key }
        if (at >= 0) idx.maps[at] = entry
        writeIndex(idx)
        return entry
    }

    private fun progressPrefs(ns: String) = appContext.getSharedPreferences(
        if (ns == "builtin") "lattice_progress" else "lattice_progress_$ns",
        Context.MODE_PRIVATE,
    )

    private fun readProgressRaw(ns: String): String? = progressPrefs(ns).getString("data", null)

    private fun imagesDirOf(ns: String) =
        File(appContext.filesDir, if (ns == "builtin") "node_images" else "node_images_$ns")

    private fun backupDataFileOf(ns: String) =
        File(File(appContext.filesDir, if (ns == "builtin") "backup" else "backup_$ns"), "data.json")

    /**
     * 把一次纯数据变换同时作用到进度主数据和它的备份上，保证两边一致。
     * 活着的 ProgressStore（当前星域）走它自己的写盘队列，避免被旧快照回写覆盖。
     */
    private fun transformProgress(ns: String, transform: (String?) -> String?): Boolean {
        val live = LiveStores.progress(ns)
        val touched: Boolean
        if (live != null) {
            val next = transform(live.exportJson()) ?: return false
            touched = live.replaceFromRaw(next)
        } else {
            val p = progressPrefs(ns)
            val next = transform(p.getString("data", null)) ?: return false
            touched = p.edit().putString("data", next).commit()
        }
        if (touched) {
            val bf = backupDataFileOf(ns)
            val old = runCatching { if (bf.exists()) bf.readText() else null }.getOrNull()
            if (!old.isNullOrBlank()) transform(old)?.let { writeAtomic(bf, it) }
        }
        return touched
    }

    private fun copyImages(fromNs: String, toNs: String) {
        if (fromNs == toNs) return
        val from = imagesDirOf(fromNs)
        if (!from.isDirectory) return
        val to = imagesDirOf(toNs).apply { mkdirs() }
        from.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val target = File(to, f.name)
            if (!target.exists()) runCatching { f.copyTo(target) }
        }
    }

    private fun deleteImages(ns: String, names: List<String>) {
        names.filter { ProgressStore.isSafeImageName(it) }.forEach { runCatching { File(imagesDirOf(ns), it).delete() } }
    }

    /**
     * 预置星域退休：新预置文件用顶层 retires 声明「我取代了哪些旧星域」。
     * 旧星域仍是预置来源时，把它的进度按节点 id 并进新星域（摸底记录按组键映射），原星域移除；
     * 主人接管过（手动来源）的旧星域不动。每个旧 key 只处理一次，结果写进一次性提示。
     */
    private fun migrateRetiredPresets(retired: Map<String, String>): Boolean {
        if (retired.isEmpty()) return false
        val idx = readIndex()
        val done = prefs.getStringSet(KEY_RETIRED_DONE, null)?.toHashSet() ?: hashSetOf()
        val pending = retired.filterKeys { it !in done }
        if (pending.isEmpty()) return false
        // 主人之前把这个新星域的所有旧预置都删了：新预置同样不加回来
        val allDismissed = pending.entries.groupBy { it.value }.filter { (newKey, olds) ->
            olds.all { it.key in idx.dismissedPresets } && idx.maps.none { e -> olds.any { it.key == e.key } }
        }
        allDismissed.forEach { (newKey, _) ->
            idx.maps.firstOrNull { it.key == newKey }?.let { runCatching { File(customDir, it.file).delete() } }
            idx.maps.removeAll { it.key == newKey }
            idx.dismissedPresets.add(newKey)
        }
        val notices = ArrayList<String>()
        pending.forEach { (oldKey, newKey) ->
            done.add(oldKey)
            val old = idx.maps.firstOrNull { it.key == oldKey }
            val target = idx.maps.firstOrNull { it.key == newKey }
            if (old == null || target == null) return@forEach
            if (old.source != SOURCE_PRESET) {
                notices.add(
                    "旧星域「${old.title}」是你导入过的版本，没有自动合并成「${target.title}」；" +
                        "不需要的话可在这里删除它，重装或点「恢复预置星域」即可换上合并版",
                )
                return@forEach
            }
            runCatching { retirePresetDomain(idx, old, target) }.getOrNull()?.let { notices.add(it) }
        }
        writeIndex(idx)
        prefs.edit().putStringSet(KEY_RETIRED_DONE, done).apply()
        if (notices.isNotEmpty()) {
            val prev = prefs.getString(KEY_MIGRATION_NOTICE, null).orEmpty()
            prefs.edit().putString(KEY_MIGRATION_NOTICE, (listOf(prev) + notices).filter { it.isNotBlank() }.joinToString("\n")).apply()
        }
        return true
    }

    private fun retirePresetDomain(idx: MapIndex, old: MapEntry, target: MapEntry): String {
        val oldDomain = readDomain(old) ?: throw IllegalArgumentException("旧星域文件读取失败")
        val newDomain = readDomain(target) ?: throw IllegalArgumentException("新星域文件读取失败")
        val groupMap = StarDomainOps.groupKeyMapByNode(oldDomain.nodes, newDomain.nodes)
        copyImages(old.ns, target.ns)
        val sourceRaw = readProgressRaw(old.ns)
        var moved = 0
        var movedGroups = 0
        var first = true
        transformProgress(target.ns) { t ->
            val r = StarDomainOps.progressMerge(t, sourceRaw, { true }, { true }, { groupMap[it] ?: it })
            if (first) { moved = r.movedNodes; movedGroups = r.movedGroups; first = false }
            r.raw
        }
        if (!sourceRaw.isNullOrBlank()) {
            runCatching {
                val dir = File(appContext.filesDir, MIGRATIONS_DIR).apply { mkdirs() }
                File(dir, "${old.ns}-${System.currentTimeMillis()}.json").writeText(sourceRaw, Charsets.UTF_8)
            }
        }
        idx.maps.removeAll { it.key == old.key }
        idx.dismissedPresets.add(old.key)
        runCatching { File(customDir, old.file).delete() }
        cleanupNamespace(old.ns)
        if (activeMode == MODE_CUSTOM && activeKey == old.key) switchToCustom(target.key)
        return "预置星域「${old.title}」已并入「${target.title}」：接回 $moved 颗星的进度、$movedGroups 条摸底记录"
    }

    /**
     * 预置星图：APK 里的 assets/preset_maps/（打包时从 预置星图/ 同步）会在启动时自动进「我的星域」列表。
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
                saveIntoIndex(idx, parsed, p.key, SOURCE_PRESET, p.hash, existing, version = topLevelVersion(raw))
                idxChanged = true
                changed = true
            }
            if (idxChanged) writeIndex(idx)
            if (firstRun && idx.maps.isNotEmpty()) {
                switchToCustom(idx.maps.first().key)
                changed = true
            }
        }
        // 预置星域退休（如两张旧预置合并成一个多星图星域）：把旧进度并进新星域
        if (migrateRetiredPresets(readRetiredPresets())) changed = true
        if (activeMode == MODE_CUSTOM && activeEntry() == null) {
            switchToBuiltin()
            changed = true
        }
        return changed
    }

    /** 删除一个星域：连同它独立的进度、配图、备份一起清掉；删除的是预置星域则不再自动加回 */
    fun deleteCustom(key: String) {
        val idx = readIndex()
        val entry = idx.maps.firstOrNull { it.key == key } ?: return
        idx.maps.removeAll { it.key == key }
        if (entry.source == SOURCE_PRESET || presetAssetOf(key) != null) {
            // 预置域（含被改过而转成手动的预置域）删除后不再自动加回，但记进 dismissed 以便恢复页找回
            idx.dismissedPresets.add(key)
            idx.dismissedPresetStars.remove(key)
        } else {
            // 手动导入的星图删除后留墓碑，局域网同步时把删除传给另一台手机
            val stamp = System.currentTimeMillis()
            val by = devId()
            idx.tombstones.removeAll { it.key == key }
            idx.tombstones.add(MapTombstone(key, entry.title, entry.ns, stamp, by))
        }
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
        return topLevelId(raw) ?: keyHint?.trim()?.takeIf { it.isNotEmpty() } ?: title.trim().ifBlank { "我的星域" }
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
        version: Long = 1L,
    ): MapEntry {
        val file = existing?.file ?: (sha256Hex(key).take(16) + ".json")
        val ns = existing?.ns?.takeIf { it.isNotBlank() } ?: nsOverride ?: newNamespace(key, idx)
        writeAtomic(File(customDir, file), serializeCustomMap(parsed))
        // 本地定义与 library 区块进入持久节点库；引用来的节点不改写节点库
        mergeLibrary(parsed.seedNodes)
        val graph = PrerequisiteGraph.fromMap(parsed.nodes, parsed.prereqs)
        val now = System.currentTimeMillis()
        val entry = MapEntry(
            key = key,
            title = parsed.title.ifBlank { "我的星域" },
            source = source,
            ns = ns,
            file = file,
            presetHash = if (source == SOURCE_PRESET) presetHash else null,
            version = version,
            nodeCount = parsed.nodes.size,
            edgeCount = graph.edgeCount,
            subjectCount = parsed.nodes.map { it.subject }.distinct().size,
            categoryCount = parsed.nodes.map { it.groupKey }.distinct().size,
            addedAt = existing?.addedAt ?: now,
            updatedAt = now,
            updatedBy = devId(),
            pinnedAt = existing?.pinnedAt ?: 0L,
            archivedAt = existing?.archivedAt ?: 0L,
            lastOpenedAt = existing?.lastOpenedAt ?: 0L,
            compilerJson = parsed.compiler,
        )
        val at = idx.maps.indexOfFirst { it.key == key }
        if (at >= 0) idx.maps[at] = entry else idx.maps.add(entry)
        if (source == SOURCE_MANUAL) idx.tombstones.removeAll { it.key == key }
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
                out.add(PresetMapAsset(key, o.optString("title").trim(), file, hash))
            }
            out
        }.getOrDefault(emptyList())
    }

    /** 预置 index.json 里的 retired 表：旧星域 key → 取代它的新星域 key */
    private fun readRetiredPresets(): Map<String, String> {
        val raw = readAssetText(PRESET_INDEX_ASSET) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw).optJSONObject("retired") ?: return emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k).trim()
                if (k.isNotBlank() && v.isNotEmpty()) out[k] = v
            }
            out
        }.getOrDefault(emptyMap())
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

    private fun readLibraryEntries(): Map<String, LibrarySyncItem> {
        val f = libraryFile
        if (!f.exists() || f.length() <= 0L) return emptyMap()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyMap()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val parsed = runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
            ?: return emptyMap()
        val meta = root.optJSONObject("meta")
        return parsed.nodes.associate { n ->
            val o = meta?.optJSONObject(n.id)
            n.id to LibrarySyncItem(
                n,
                if (o == null) Stamp(0L, "") else Stamp(o.optLong("at", 0L), o.optString("by", "")),
            )
        }
    }

    private fun readLibraryNodes(): Map<String, KnowledgeNode> =
        readLibraryEntries().mapValues { it.value.node }

    private fun mergeLibrary(seedNodes: List<KnowledgeNode>) {
        if (seedNodes.isEmpty()) return
        val entries = readLibraryEntries().toMutableMap()
        val now = System.currentTimeMillis()
        val by = devId()
        var changed = false
        seedNodes.forEach { node ->
            val old = entries[node.id]
            if (old == null || old.node != node) {
                entries[node.id] = LibrarySyncItem(node, Stamp(now, by))
                changed = true
            }
        }
        if (!changed) return
        writeLibrary(entries.values.toList())
    }

    private fun writeLibrary(items: List<LibrarySyncItem>) {
        val arr = JSONArray()
        val meta = JSONObject()
        items.forEach { item ->
            arr.put(nodeToJson(item.node))
            meta.put(
                item.node.id,
                JSONObject().apply {
                    put("at", item.stamp.at)
                    put("by", item.stamp.by)
                },
            )
        }
        val root = JSONObject().apply {
            put("format", "lattice-node-library")
            put("version", 1)
            put("title", "节点库")
            put("nodes", arr)
            put("meta", meta)
        }
        writeAtomic(libraryFile, root.toString())
    }

    /** 所有星图（手动 + 预置）的进度同步定位；预置星图定义来自 APK，但进度同样需要同步 */
    fun progressTargets(): List<MapProgressTarget> {
        return readIndex().maps.map { e ->
            val content = runCatching { File(customDir, e.file).readText() }.getOrDefault("")
            MapProgressTarget(e.ns, e.title, content)
        }
    }

    /** 本机所有星图占用的 namespace（含预置星图） */
    fun allMapNamespaces(): Set<String> = readIndex().maps.map { it.ns }.toSet()

    /** 同步快照：手动导入的星图定义、删除墓碑、节点库（预置星图来自 APK，不参与同步） */
    fun syncSnapshot(): MapSyncSnapshot {
        val idx = readIndex()
        val maps = idx.maps.filter { it.source == SOURCE_MANUAL }.mapNotNull { e ->
            val content = runCatching { File(customDir, e.file).readText() }.getOrNull() ?: return@mapNotNull null
            MapSyncItem(
                key = e.key,
                title = e.title,
                source = e.source,
                ns = e.ns,
                file = e.file,
                presetHash = e.presetHash,
                version = e.version,
                nodeCount = e.nodeCount,
                edgeCount = e.edgeCount,
                subjectCount = e.subjectCount,
                categoryCount = e.categoryCount,
                addedAt = e.addedAt,
                content = content,
                stamp = Stamp(e.updatedAt, e.updatedBy),
            )
        }
        val tombs = idx.tombstones.map { MapTombItem(it.key, it.title, it.ns, Stamp(it.at, it.by)) }
        val lib = readLibraryEntries().values.toList()
        return MapSyncSnapshot(maps, tombs, lib)
    }

    /**
     * 应用同步合并结果：
     * - 手动星图与墓碑整份替换，预置星图和 dismissedPresets 保持本地不变；
     * - 合并结果里存在的星图写出定义文件，墓碑对应的星图从列表移除；
     * - 节点库整份替换。
     * 返回当前激活星图是否失效（需要切回内置六科/调用方刷新）。
     */
    fun applySync(maps: List<MapSyncItem>, tombstones: List<MapTombItem>, library: List<LibrarySyncItem>): Boolean {
        val idx = readIndex()
        val localManual = idx.maps.filter { it.source == SOURCE_MANUAL }.associateBy { it.key }
        val presetEntries = idx.maps.filter { it.source != SOURCE_MANUAL }
        val newManual = ArrayList<MapEntry>()
        val newMaps = ArrayList<MapEntry>()
        newMaps.addAll(presetEntries)
        maps.forEach { m ->
            val existing = localManual[m.key]
            val file = existing?.file ?: (sha256Hex(m.key).take(16) + ".json")
            if (m.content.isNotBlank()) {
                val target = File(customDir, file)
                val oldText = runCatching { target.readText() }.getOrNull()
                if (oldText != m.content) writeAtomic(target, m.content)
            }
            val entry = MapEntry(
                key = m.key,
                title = m.title.ifBlank { "我的星域" },
                source = SOURCE_MANUAL,
                ns = m.ns,
                file = file,
                presetHash = null,
                version = m.version,
                nodeCount = m.nodeCount,
                edgeCount = m.edgeCount,
                subjectCount = m.subjectCount,
                categoryCount = m.categoryCount,
                addedAt = m.addedAt,
                updatedAt = m.stamp.at,
                updatedBy = m.stamp.by,
                pinnedAt = existing?.pinnedAt ?: 0L,
                archivedAt = existing?.archivedAt ?: 0L,
                lastOpenedAt = existing?.lastOpenedAt ?: 0L,
                compilerJson = existing?.compilerJson,
            )
            newManual.add(entry)
            // 同名预置星图若被手动星图占用 key，以同步来的手动星图为准
            newMaps.removeAll { it.key == m.key && it.source != SOURCE_MANUAL }
            newMaps.add(entry)
        }
        // 删除本机不再存在的旧手动星图文件（含被同步墓碑删除的）
        idx.maps.filter { it.source == SOURCE_MANUAL }.forEach { old ->
            if (newManual.none { it.key == old.key }) {
                runCatching { File(customDir, old.file).delete() }
            }
        }
        idx.maps.clear()
        idx.maps.addAll(newMaps)
        idx.tombstones.clear()
        tombstones.forEach {
            idx.tombstones.add(MapTombstone(it.key, it.title, it.ns, it.stamp.at, it.stamp.by))
        }
        writeIndex(idx)
        if (library.isNotEmpty() || readLibraryEntries().isNotEmpty()) {
            writeLibrary(library)
        }
        val active = activeKey
        if (activeMode == MODE_CUSTOM && (active == null || idx.maps.none { it.key == active })) {
            switchToBuiltin()
            return true
        }
        return false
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
        private const val KEY_MIGRATION_NOTICE = "migration_notice"
        private const val KEY_RETIRED_DONE = "retired_done"
        private const val KEY_RESTORE_PROMPT = "preset_restore_prompt"
        private const val KEY_RESTORE_SKIPPED = "preset_restore_skipped"
        const val MODE_BUILTIN = "builtin"
        const val MODE_CUSTOM = "custom"
        const val LIBRARY_FILE = "node_library.json"
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_PRESET = "preset"

        /** 读一份已落盘的星域文件（导入时引用已展开，存的都是完整节点） */
        internal fun parseStoredDomain(raw: String): StarDomainModel? =
            runCatching { parseCustomMap(raw, emptyMap(), emptyMap()) }.getOrNull()
                ?.let { StarDomainModel(it.title, it.nodes, it.prereqs) }

        /** 把星域模型写回 lattice-map JSON（顶层 version 由索引条目保存，文件里固定写 1） */
        internal fun serializeDomain(model: StarDomainModel): String =
            serializeCustomMap(ParsedCustomMap(model.title, model.nodes, model.prereqs, emptyList()))

        /** 读 JSON 顶层的 version 字段：缺省/非法/小于 1 一律按 1；纯解析逻辑无副作用，QA 可直接测 */
        internal fun topLevelVersion(raw: String): Long {
            val text = raw.trim().removePrefix("\uFEFF")
            if (!text.startsWith("{")) return 1L
            return runCatching { JSONObject(text).optLong("version", 1L).coerceAtLeast(1L) }.getOrDefault(1L)
        }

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
                if (n.description.isNotBlank()) put("description", n.description)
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
                description = o.optString("description").trim().ifBlank { o.optString("desc").trim() },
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
                description = if (o.has("description") || o.has("desc"))
                    o.optString("description").trim().ifBlank { o.optString("desc").trim() }
                else base.description,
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
            var title = "我的星域"
            var compilerJson: String? = null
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
                    obj.optString("name").ifBlank { "我的星域" }
                }
                nodesArr = obj.optJSONArray("nodes")
                    ?: obj.optJSONArray("items")
                    ?: throw IllegalArgumentException("缺少 nodes 节点数组")
                compilerJson = obj.optJSONObject("compiler")?.toString()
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
                compiler = compilerJson,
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
