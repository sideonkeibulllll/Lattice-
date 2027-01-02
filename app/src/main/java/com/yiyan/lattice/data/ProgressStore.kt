package com.yiyan.lattice.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yiyan.lattice.sync.Stamp
import com.yiyan.lattice.sync.SyncPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** 诊断三档：黑域（没印象）/ 微光（有印象）/ 亮星（会做） */
enum class DiagLevel(val key: String, val label: String) {
    Black("black", "没印象"),
    Fog("fog", "有印象"),
    Lit("lit", "会做");

    companion object {
        fun fromKey(key: String?): DiagLevel? = entries.firstOrNull { it.key == key }
    }
}

/** 星图上的有效状态 */
enum class StarState { Unknown, Black, Fog, Lit, Dim }

/** 亲手点亮的一颗星的记录 */
data class NodeRecord(
    val note: String = "",
    val litAt: Long = 0L,
    val dueAt: Long = 0L,
    val intervalDays: Int = 0,
    val reviews: Int = 0,
    /** 存在 filesDir/node_images 下的原图文件名列表，空列表表示没配图 */
    val imageFiles: List<String> = emptyList(),
)

/** 节点同步元信息：state = lit / fogged / none（清空墓碑），stamp 用于后写胜出比较 */
data class NodeMeta(val state: String, val stamp: Stamp)

/** 某个 namespace 的同步快照（同步层读写用） */
data class ProgressSyncSnapshot(
    val groupDiag: Map<String, DiagLevel>,
    val diagMeta: Map<String, Stamp>,
    val records: Map<String, NodeRecord>,
    val fogged: Set<String>,
    val nodeMeta: Map<String, NodeMeta>,
)

/** 艾宾浩斯遗忘曲线复习间隔：1 → 2 → 4 → 7 → 15 → 30 → 60 → 120 天 */
object Review {
    val STEPS = listOf(1, 2, 4, 7, 15, 30, 60, 120)
    const val DAY_MS = 24L * 60 * 60 * 1000

    fun nextIntervalDays(currentDays: Int): Int {
        return STEPS.firstOrNull { it > currentDays } ?: STEPS.last()
    }
}

/**
 * 学习进度存储：诊断结果（按分组）+ 点亮记录（按节点）+ 复习失败回到雾区的节点。
 * 所有状态都是 Compose state，写入后界面自动重组。
 */
class ProgressStore(context: Context, namespace: String = "builtin") {
    private val appContext = context.applicationContext
    private val prefsName = if (namespace == "builtin") "lattice_progress" else "lattice_progress_$namespace"
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val imagesDirName = if (namespace == "builtin") "node_images" else "node_images_$namespace"

    /** 索引式备份：只在首次创建时复制完整数据和配图，之后按操作增量同步 */
    val backup = BackupStore(appContext, namespace)

    /** 最近一次隔离保存的损坏数据原文（null 表示没有损坏记录）；供恢复入口读取重建状态 */
    val recoveredCorruptData: String? get() = prefs.getString("corruptData", null)

    var groupDiag by mutableStateOf<Map<String, DiagLevel>>(emptyMap())
        private set
    var records by mutableStateOf<Map<String, NodeRecord>>(emptyMap())
        private set
    var fogged by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 每个分组的最后修改时间戳（含清除诊断留下的墓碑） */
    var diagMeta by mutableStateOf<Map<String, Stamp>>(emptyMap())
        private set

    /** 每颗星的同步元信息（含雾区、清空墓碑） */
    var nodeMeta by mutableStateOf<Map<String, NodeMeta>>(emptyMap())
        private set

    private val deviceId: String get() = SyncPrefs.deviceId(appContext)

    private fun stampOf(at: Long = System.currentTimeMillis()): Stamp = Stamp(at, deviceId)

    private data class ParsedState(
        val groupDiag: Map<String, DiagLevel>,
        val records: Map<String, NodeRecord>,
        val fogged: Set<String>,
        val diagMeta: Map<String, Stamp>,
        val nodeMeta: Map<String, NodeMeta>,
    )

    init {
        load()
    }

    private fun load() {
        val raw = prefs.getString("data", null)
        if (raw.isNullOrBlank()) return
        val parsed = parseState(raw)
        if (parsed == null) {
            // 数据损坏时不静默清空：把原文隔离保存（prefs 键 + 磁盘文件各一份），本次以空白状态启动，等待恢复
            runCatching {
                prefs.edit().putString("corruptData", raw).commit()
                val dir = File(appContext.filesDir, "recovery").apply { mkdirs() }
                File(dir, "${prefsName}-${System.currentTimeMillis()}.json").writeText(raw, Charsets.UTF_8)
            }
            return
        }
        groupDiag = parsed.groupDiag
        records = parsed.records
        fogged = parsed.fogged
        diagMeta = parsed.diagMeta
        nodeMeta = parsed.nodeMeta
    }

    private fun parseState(raw: String): ParsedState? {
        return try {
            val root = JSONObject(raw)
            val gd = mutableMapOf<String, DiagLevel>()
            root.optJSONObject("groupDiag")?.let { gdObj ->
                val keys = gdObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    DiagLevel.fromKey(gdObj.optString(k))?.let { gd[k] = it }
                }
            }
            val rec = mutableMapOf<String, NodeRecord>()
            root.optJSONObject("records")?.let { recObj ->
                val keys = recObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = recObj.optJSONObject(k) ?: continue
                    val files = ArrayList<String>()
                    o.optJSONArray("imageFiles")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val name = arr.optString(i)
                            if (name.isNotBlank()) files.add(name)
                        }
                    }
                    // 兼容旧版本的单图字段
                    if (files.isEmpty()) {
                        val legacy = o.optString("imageFile")
                        if (legacy.isNotBlank()) files.add(legacy)
                    }
                    rec[k] = NodeRecord(
                        note = o.optString("note"),
                        litAt = o.optLong("litAt"),
                        dueAt = o.optLong("dueAt"),
                        intervalDays = o.optInt("intervalDays"),
                        reviews = o.optInt("reviews"),
                        imageFiles = files,
                    )
                }
            }
            val fog = mutableSetOf<String>()
            root.optJSONArray("fogged")?.let { arr ->
                for (i in 0 until arr.length()) fog.add(arr.optString(i))
            }
            val dm = HashMap<String, Stamp>()
            root.optJSONObject("diagMeta")?.let { obj ->
                val ks = obj.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    val o = obj.optJSONObject(k) ?: continue
                    dm[k] = Stamp(o.optLong("at", 0L), o.optString("by", ""))
                }
            }
            val nm = HashMap<String, NodeMeta>()
            root.optJSONObject("nodeMeta")?.let { obj ->
                val ks = obj.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    val o = obj.optJSONObject(k) ?: continue
                    val state = o.optString("state")
                    if (state.isNotBlank()) {
                        nm[k] = NodeMeta(state, Stamp(o.optLong("at", 0L), o.optString("by", "")))
                    }
                }
            }
            // 旧数据兜底：没有元信息的单元格用现有字段补一个时间戳
            gd.keys.forEach { k -> if (k !in dm) dm[k] = Stamp(0L, "") }
            rec.forEach { (k, r) -> if (k !in nm) nm[k] = NodeMeta("lit", Stamp(r.litAt, "")) }
            fog.forEach { k -> if (k !in nm) nm[k] = NodeMeta("fogged", Stamp(0L, "")) }
            ParsedState(gd, rec, fog, dm, nm)
        } catch (_: Exception) {
            null
        }
    }

    private fun buildRoot(): JSONObject {
        val root = JSONObject()
        val gdObj = JSONObject()
        groupDiag.forEach { (k, v) -> gdObj.put(k, v.key) }
        root.put("groupDiag", gdObj)
        val recObj = JSONObject()
        records.forEach { (k, r) ->
            recObj.put(
                k,
                JSONObject().apply {
                    put("note", r.note)
                    put("litAt", r.litAt)
                    put("dueAt", r.dueAt)
                    put("intervalDays", r.intervalDays)
                    put("reviews", r.reviews)
                    put("imageFiles", JSONArray(r.imageFiles))
                },
            )
        }
        root.put("records", recObj)
        root.put("fogged", JSONArray(fogged.toList()))
        val dmObj = JSONObject()
        diagMeta.forEach { (k, s) -> dmObj.put(k, s.toJson()) }
        root.put("diagMeta", dmObj)
        val nmObj = JSONObject()
        nodeMeta.forEach { (k, m) ->
            nmObj.put(
                k,
                JSONObject().apply {
                    put("state", m.state)
                    put("at", m.stamp.at)
                    put("by", m.stamp.by)
                },
            )
        }
        root.put("nodeMeta", nmObj)
        return root
    }

    /** 全量快照写入挪到后台串行执行：主线程只提交任务，大星图序列化不再卡 UI（串行保证最后一条写入最新状态） */
    private val persistExecutor = Executors.newSingleThreadExecutor()

    private fun persist() {
        persistExecutor.execute {
            runCatching { prefs.edit().putString("data", buildRoot().toString()).apply() }
        }
    }

    /** 拍一份当前学习数据快照，供首次创建备份使用 */
    fun exportJson(): String = buildRoot().toString()

    /** 把备份里的 data.json 应用到当前状态（配图由 BackupStore 同步）；返回是否解析成功 */
    fun restoreFromBackupRaw(raw: String): Boolean {
        val parsed = parseState(raw) ?: return false
        val now = System.currentTimeMillis()
        val stamp = stampOf(now)
        // 恢复后所有格子都算作本机新写入；被恢复过程移除的格子留下墓碑，避免同步时被旧数据拉回
        val newDiagMeta = HashMap<String, Stamp>()
        (groupDiag.keys + parsed.groupDiag.keys).forEach { k -> newDiagMeta[k] = stamp }
        val newNodeMeta = HashMap<String, NodeMeta>()
        (records.keys + fogged + parsed.records.keys + parsed.fogged).forEach { id ->
            val state = when {
                id in parsed.records -> "lit"
                id in parsed.fogged -> "fogged"
                else -> "none"
            }
            newNodeMeta[id] = NodeMeta(state, stamp)
        }
        groupDiag = parsed.groupDiag
        records = parsed.records
        fogged = parsed.fogged
        diagMeta = newDiagMeta
        nodeMeta = newNodeMeta
        persist()
        return true
    }

    /**
     * 用一份同 schema 的进度数据原样替换当前状态（保留各单元格时间戳），
     * 供星域结构调整（改名/合并/移出）后的迁移使用；写入排在本实例的串行写盘队列里。
     */
    fun replaceFromRaw(raw: String): Boolean {
        val parsed = parseState(raw) ?: return false
        groupDiag = parsed.groupDiag
        records = parsed.records
        fogged = parsed.fogged
        diagMeta = parsed.diagMeta
        nodeMeta = parsed.nodeMeta
        persist()
        return true
    }

    /** 一颗星此刻在星图上的状态 */
    fun stateOf(node: KnowledgeNode, now: Long): StarState {
        val rec = records[node.id]
        if (rec != null && rec.litAt > 0L) {
            return if (rec.dueAt > 0L && rec.dueAt <= now) StarState.Dim else StarState.Lit
        }
        if (node.id in fogged) return StarState.Fog
        return when (groupDiag[node.groupKey]) {
            DiagLevel.Black -> StarState.Black
            DiagLevel.Fog -> StarState.Fog
            DiagLevel.Lit -> StarState.Lit
            null -> StarState.Unknown
        }
    }

    fun setGroupDiag(groupKey: String, level: DiagLevel?) {
        val next = groupDiag.toMutableMap()
        if (level == null) next.remove(groupKey) else next[groupKey] = level
        groupDiag = next
        diagMeta = diagMeta + (groupKey to stampOf())
        persist()
        backup.recordSetGroupDiag(groupKey, level)
    }

    /** 用一句话点亮一颗星；1 天后会变暗，等主人回来复习 */
    fun lightUp(node: KnowledgeNode, note: String, now: Long, imageFiles: List<String> = emptyList()) {
        val old = records[node.id]
        val newImages = imageFiles.ifEmpty { old?.imageFiles ?: emptyList() }
        old?.imageFiles?.filter { it !in newImages }?.forEach { deleteImage(it) }
        val rec = NodeRecord(
            note = note.trim(),
            litAt = now,
            dueAt = now + Review.STEPS.first() * Review.DAY_MS,
            intervalDays = Review.STEPS.first(),
            reviews = 0,
            imageFiles = newImages,
        )
        records = records + (node.id to rec)
        fogged = fogged - node.id
        nodeMeta = nodeMeta + (node.id to NodeMeta("lit", stampOf(now)))
        persist()
        backup.recordLightUp(node.id, note.trim(), now, newImages)
    }

    /** 复习通过：间隔翻倍，星星重新变亮 */
    fun reviewRemember(nodeId: String, now: Long) {
        val rec = records[nodeId] ?: return
        val nextInterval = Review.nextIntervalDays(rec.intervalDays)
        records = records + (
            nodeId to rec.copy(
                dueAt = now + nextInterval * Review.DAY_MS,
                intervalDays = nextInterval,
                reviews = rec.reviews + 1,
            )
        )
        nodeMeta = nodeMeta + (nodeId to NodeMeta("lit", stampOf(now)))
        persist()
        backup.recordReviewRemember(nodeId, now)
    }

    /** 复习失败：回到雾区，需要重新学 */
    fun reviewForget(nodeId: String) {
        records[nodeId]?.imageFiles?.forEach { deleteImage(it) }
        records = records - nodeId
        fogged = fogged + nodeId
        nodeMeta = nodeMeta + (nodeId to NodeMeta("fogged", stampOf()))
        persist()
        backup.recordReviewForget(nodeId)
    }

    /** 配图目录与读写：原图直接拷贝字节，不压缩；每个节点可存任意多张 */
    fun imagesDir(): File = File(appContext.filesDir, imagesDirName).apply {
        if (!exists()) mkdirs()
    }

    fun imageFile(name: String): File =
        // 防御性校验：名字不安全时给一个不存在的占位文件，绝不按原样拼路径
        if (isSafeImageName(name)) File(imagesDir(), name) else File(imagesDir(), "blocked.invalid")

    fun imageFilesOf(nodeId: String): List<String> = records[nodeId]?.imageFiles.orEmpty()

    fun deleteImage(name: String) {
        if (!isSafeImageName(name)) return
        runCatching { File(imagesDir(), name).delete() }
    }

    /** 把相册选中的一张原图拷贝到应用私有目录，返回唯一文件名；失败返回 null */
    fun importImage(nodeId: String, uri: Uri): String? {
        val dir = imagesDir()
        val token = java.util.UUID.randomUUID().toString().take(8)
        val tmp = File(dir, "${nodeId}_$token.tmp")
        return try {
            val resolver = appContext.contentResolver
            val mime = resolver.getType(uri) ?: "image/jpeg"
            val ext = when {
                mime.contains("png") -> "png"
                mime.contains("webp") -> "webp"
                mime.contains("gif") -> "gif"
                mime.contains("heic") || mime.contains("heif") -> "heic"
                else -> "jpg"
            }
            val target = File(dir, "${nodeId}_$token.$ext")
            resolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target.name
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            null
        }
    }

    /** 更新已点亮节点的配图文件名列表 */
    fun updateImages(nodeId: String, files: List<String>) {
        val rec = records[nodeId] ?: return
        if (rec.imageFiles == files) return
        records = records + (nodeId to rec.copy(imageFiles = files))
        nodeMeta = nodeMeta + (nodeId to NodeMeta("lit", stampOf()))
        persist()
        backup.recordUpdateImages(nodeId, files)
    }

    fun recordOf(nodeId: String): NodeRecord? = records[nodeId]

    /** 到期需要复习的节点，按到期时间排序 */
    fun dueNodeIds(now: Long): List<String> {
        return records.filter { it.value.litAt > 0L && it.value.dueAt > 0L && it.value.dueAt <= now }
            .entries.sortedBy { it.value.dueAt }.map { it.key }
    }

    fun isDiagnosedAny(): Boolean = groupDiag.isNotEmpty()

    fun resetAll() {
        val stamp = stampOf()
        val newDiagMeta = diagMeta.toMutableMap()
        groupDiag.keys.forEach { k -> newDiagMeta[k] = stamp }
        val newNodeMeta = nodeMeta.toMutableMap()
        (records.keys + fogged).forEach { id -> newNodeMeta[id] = NodeMeta("none", stamp) }
        diagMeta = newDiagMeta
        nodeMeta = newNodeMeta
        groupDiag = emptyMap()
        records = emptyMap()
        fogged = emptySet()
        runCatching { File(appContext.filesDir, imagesDirName).deleteRecursively() }
        // 保留墓碑与元信息，同步时能把「清空」传给另一台手机；清空后再写入内容也从头开始
        persist()
    }

    /** 同步快照：当前 ns 的全部单元格原始数据 */
    fun syncSnapshot(): ProgressSyncSnapshot = ProgressSyncSnapshot(
        groupDiag = groupDiag,
        diagMeta = diagMeta,
        records = records,
        fogged = fogged,
        nodeMeta = nodeMeta,
    )

    /**
     * 应用同步合并结果：整份替换这个 ns 的状态（合并结果已包含双方所有单元格与墓碑）。
     * 不再被任何点亮记录引用的本地配图会被清掉。
     */
    fun applySync(
        groupDiag: Map<String, DiagLevel>,
        diagMeta: Map<String, Stamp>,
        records: Map<String, NodeRecord>,
        fogged: Set<String>,
        nodeMeta: Map<String, NodeMeta>,
    ) {
        val oldImages = this.records.values.flatMap { it.imageFiles }.toSet()
        val newImages = records.values.flatMap { it.imageFiles }.toSet()
        (oldImages - newImages).forEach { deleteImage(it) }
        this.groupDiag = groupDiag
        this.diagMeta = diagMeta
        this.records = records
        this.fogged = fogged
        this.nodeMeta = nodeMeta
        persist()
    }

    companion object {
        /** 配图文件名安全校验（纯函数，JVM 可测）：路径分隔符 / .. / NUL / 超长一律拒绝 */
        internal fun isSafeImageName(name: String): Boolean =
            name.isNotEmpty() && name.length <= 180 && !name.contains("..") &&
                name.none { it == '/' || it == '\\' || it == '\u0000' }
    }
}
