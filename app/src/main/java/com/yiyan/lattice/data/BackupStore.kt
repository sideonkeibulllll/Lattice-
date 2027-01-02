package com.yiyan.lattice.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** 备份概况，给「我的 → 数据」展示用 */
data class BackupSummary(
    val exists: Boolean,
    val createdAt: Long,
    val lastBackupAt: Long,
    val indexCount: Int,
    val recordCount: Int,
    val imageCount: Int,
)

/**
 * 索引式备份：
 * - 第一次备份（还没有备份数据时）才完整复制一份 data.json + 配图；
 * - 之后原数据上的每个操作都会写进 index.json，并增量同步到备份数据；
 *   已有配图不会反复复制，只有新出现的配图才拷贝一次。
 * - 备份数据放在 filesDir/backup：data.json（一份备份数据）、images/、index.json（操作索引）。
 */
class BackupStore(context: Context, namespace: String = "builtin") {
    private val appContext = context.applicationContext
    private val liveImagesDir = File(
        appContext.filesDir,
        if (namespace == "builtin") "node_images" else "node_images_$namespace",
    )
    private val backupDir = File(
        appContext.filesDir,
        if (namespace == "builtin") "backup" else "backup_$namespace",
    )
    private val backupDataFile = File(backupDir, "data.json")
    private val backupIndexFile = File(backupDir, "index.json")
    private val backupImagesDir = File(backupDir, "images")
    private val executor = Executors.newSingleThreadExecutor()

    /** 操作流水的滚动窗口上限：ops 本身只是已应用操作的记录（无恢复用途），裁剪防止无限膨胀 */
    private val maxOps = 200

    /** 追加一条操作并裁剪窗口：只保留最近 maxOps 条，累计次数记进 totalOps 不丢统计 */
    private fun appendOp(index: JSONObject, op: JSONObject) {
        val ops = index.optJSONArray("ops") ?: JSONArray()
        val total = index.optLong("totalOps", ops.length().toLong()) + 1L
        ops.put(op)
        val trimmed = JSONArray()
        val start = maxOf(0, ops.length() - maxOps)
        for (i in start until ops.length()) trimmed.put(ops.opt(i))
        index.put("ops", trimmed)
        index.put("totalOps", total)
    }

    fun hasBackup(): Boolean = backupDataFile.exists() && backupDataFile.length() > 0L

    fun summary(): BackupSummary {
        if (!hasBackup()) {
            return BackupSummary(false, 0L, 0L, 0, 0, 0)
        }
        val root = runCatching { JSONObject(backupDataFile.readText()) }.getOrNull()
        var recordCount = 0
        var imageCount = 0
        root?.optJSONObject("records")?.let { recs ->
            val keys = recs.keys()
            while (keys.hasNext()) {
                val rec = recs.optJSONObject(keys.next())
                recordCount++
                imageCount += parseImages(rec).size
            }
        }
        val index = runCatching { JSONObject(backupIndexFile.readText()) }.getOrNull()
        return BackupSummary(
            exists = true,
            createdAt = index?.optLong("createdAt", 0L) ?: 0L,
            lastBackupAt = index?.optLong("lastBackupAt", 0L) ?: 0L,
            indexCount = index?.optLong("totalOps", (index?.optJSONArray("ops")?.length() ?: 0).toLong())?.toInt() ?: 0,
            recordCount = recordCount,
            imageCount = imageCount,
        )
    }

    /** 记录一次操作（不阻塞主线程，按顺序在后台执行） */
    fun recordSetGroupDiag(groupKey: String, level: DiagLevel?) {
        if (!hasBackup()) return
        val op = JSONObject().apply {
            put("op", "setGroupDiag")
            put("groupKey", groupKey)
            put("level", level?.key ?: JSONObject.NULL)
            put("at", System.currentTimeMillis())
        }
        enqueueApply(op)
    }

    fun recordLightUp(nodeId: String, note: String, now: Long, imageFiles: List<String>) {
        if (!hasBackup()) return
        val op = JSONObject().apply {
            put("op", "lightUp")
            put("nodeId", nodeId)
            put("note", note)
            put("now", now)
            put("imageFiles", JSONArray(imageFiles))
            put("at", System.currentTimeMillis())
        }
        enqueueApply(op)
    }

    fun recordReviewRemember(nodeId: String, now: Long) {
        if (!hasBackup()) return
        val op = JSONObject().apply {
            put("op", "reviewRemember")
            put("nodeId", nodeId)
            put("now", now)
            put("at", System.currentTimeMillis())
        }
        enqueueApply(op)
    }

    fun recordReviewForget(nodeId: String) {
        if (!hasBackup()) return
        val op = JSONObject().apply {
            put("op", "reviewForget")
            put("nodeId", nodeId)
            put("at", System.currentTimeMillis())
        }
        enqueueApply(op)
    }

    fun recordUpdateImages(nodeId: String, imageFiles: List<String>) {
        if (!hasBackup()) return
        val op = JSONObject().apply {
            put("op", "updateImages")
            put("nodeId", nodeId)
            put("imageFiles", JSONArray(imageFiles))
            put("at", System.currentTimeMillis())
        }
        enqueueApply(op)
    }

    private fun enqueueApply(op: JSONObject) {
        executor.execute {
            runCatching { applyAndLog(op) }
        }
    }

    /**
     * 手动备份。
     * 返回 true 表示这次是首次备份（完整复制了一份原数据和配图）；
     * 返回 false 表示备份已存在，只追加了一条索引记录，没有重复复制数据。
     * 传入 snapshotJson 是调用方在主线程拍下的当前数据快照，避免后台读 Compose 状态。
     */
    fun createOrUpdateBackup(snapshotJson: String): Boolean {
        return executor.submit(Callable {
            backupDir.mkdirs()
            if (!hasBackup() || !isValidBackupData()) {
                val root = JSONObject(snapshotJson)
                writeAtomic(backupDataFile, root.toString())
                backupImagesDir.mkdirs()
                backupImagesDir.listFiles()?.forEach { it.delete() }
                root.optJSONObject("records")?.let { recs ->
                    val keys = recs.keys()
                    while (keys.hasNext()) {
                        val rec = recs.optJSONObject(keys.next())
                        parseImages(rec).forEach { name ->
                            val src = File(liveImagesDir, name)
                            if (src.exists()) {
                                runCatching {
                                    src.copyTo(File(backupImagesDir, name), overwrite = true)
                                }
                            }
                        }
                    }
                }
                val now = System.currentTimeMillis()
                val index = JSONObject().apply {
                    put("version", 1)
                    put("createdAt", now)
                    put("lastBackupAt", now)
                    put("ops", JSONArray())
                }
                writeAtomic(backupIndexFile, index.toString())
                true
            } else {
                val now = System.currentTimeMillis()
                val index = readIndex()
                appendOp(index, JSONObject().apply {
                    put("op", "checkpoint")
                    put("at", now)
                })
                index.put("lastBackupAt", now)
                writeAtomic(backupIndexFile, index.toString())
                false
            }
        }).get()
    }

    /**
     * 把备份还原到当前设备数据目录。
     * 先在后台把备份配图同步到 node_images，并返回备份的 data.json 文本；
     * 调用方再在主线程把文本交给 ProgressStore.restoreFromBackupRaw() 更新状态。
     */
    fun restoreToLive(): String? {
        return executor.submit(Callable {
            if (!hasBackup()) return@Callable null
            val raw = runCatching { backupDataFile.readText() }.getOrNull() ?: return@Callable null
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return@Callable null

            val restoredFiles = HashSet<String>()
            root.optJSONObject("records")?.let { recs ->
                val keys = recs.keys()
                while (keys.hasNext()) {
                    restoredFiles.addAll(parseImages(recs.optJSONObject(keys.next())))
                }
            }
            liveImagesDir.mkdirs()
            liveImagesDir.listFiles()?.forEach { f ->
                if (f.name !in restoredFiles) runCatching { f.delete() }
            }
            restoredFiles.forEach { name ->
                val src = File(backupImagesDir, name)
                if (src.exists()) {
                    runCatching { src.copyTo(File(liveImagesDir, name), overwrite = true) }
                }
            }

            runCatching {
                val now = System.currentTimeMillis()
                val index = readIndex()
                appendOp(index, JSONObject().apply {
                    put("op", "restore")
                    put("at", now)
                })
                index.put("lastBackupAt", now)
                writeAtomic(backupIndexFile, index.toString())
            }
            raw
        }).get()
    }

    private fun isValidBackupData(): Boolean {
        return runCatching { JSONObject(backupDataFile.readText()) }.isSuccess
    }

    private fun readIndex(): JSONObject {
        val raw = runCatching { backupIndexFile.readText() }.getOrNull()
        val obj = if (!raw.isNullOrBlank()) runCatching { JSONObject(raw) }.getOrNull() else null
        return obj ?: JSONObject().apply {
            val now = System.currentTimeMillis()
            put("version", 1)
            put("createdAt", now)
            put("lastBackupAt", now)
            put("ops", JSONArray())
        }
    }

    private fun applyAndLog(op: JSONObject) {
        if (!hasBackup()) return
        val root = runCatching { JSONObject(backupDataFile.readText()) }.getOrNull() ?: return
        if (!applyOp(root, op)) return
        writeAtomic(backupDataFile, root.toString())
        val index = readIndex()
        appendOp(index, op)
        index.put("lastBackupAt", System.currentTimeMillis())
        writeAtomic(backupIndexFile, index.toString())
    }

    private fun applyOp(root: JSONObject, op: JSONObject): Boolean {
        val records = root.optJSONObject("records") ?: JSONObject().also { root.put("records", it) }
        val groupDiag = root.optJSONObject("groupDiag") ?: JSONObject().also { root.put("groupDiag", it) }
        val fogged = root.optJSONArray("fogged") ?: JSONArray().also { root.put("fogged", it) }
        return when (op.optString("op")) {
            "setGroupDiag" -> {
                val key = op.optString("groupKey")
                if (op.isNull("level")) groupDiag.remove(key) else groupDiag.put(key, op.optString("level"))
                true
            }
            "lightUp" -> {
                val nodeId = op.optString("nodeId")
                val oldRec = records.optJSONObject(nodeId)
                val oldFiles = parseImages(oldRec)
                val newFiles = parseStringArray(op.optJSONArray("imageFiles"))
                val now = op.optLong("now")
                val newRec = JSONObject().apply {
                    put("note", op.optString("note"))
                    put("litAt", now)
                    put("dueAt", now + Review.STEPS.first() * Review.DAY_MS)
                    put("intervalDays", Review.STEPS.first())
                    put("reviews", 0)
                    put("imageFiles", JSONArray(newFiles))
                }
                records.put(nodeId, newRec)
                root.put("records", records)
                root.put("fogged", removeString(fogged, nodeId))
                syncNodeImages(oldFiles, newFiles)
                true
            }
            "reviewRemember" -> {
                val nodeId = op.optString("nodeId")
                val rec = records.optJSONObject(nodeId) ?: return false
                val next = Review.nextIntervalDays(rec.optInt("intervalDays"))
                rec.put("dueAt", op.optLong("now") + next * Review.DAY_MS)
                rec.put("intervalDays", next)
                rec.put("reviews", rec.optInt("reviews") + 1)
                records.put(nodeId, rec)
                true
            }
            "reviewForget" -> {
                val nodeId = op.optString("nodeId")
                val oldRec = records.optJSONObject(nodeId)
                parseImages(oldRec).forEach { runCatching { File(backupImagesDir, it).delete() } }
                records.remove(nodeId)
                root.put("records", records)
                root.put("fogged", addStringUnique(fogged, nodeId))
                true
            }
            "updateImages" -> {
                val nodeId = op.optString("nodeId")
                val rec = records.optJSONObject(nodeId) ?: return false
                val oldFiles = parseImages(rec)
                val newFiles = parseStringArray(op.optJSONArray("imageFiles"))
                rec.put("imageFiles", JSONArray(newFiles))
                records.put(nodeId, rec)
                syncNodeImages(oldFiles, newFiles)
                true
            }
            else -> false
        }
    }

    /** 只同步这个节点变化的配图：新图才复制，删掉的图从备份目录移除 */
    private fun syncNodeImages(oldFiles: List<String>, newFiles: List<String>) {
        val newSet = newFiles.toSet()
        oldFiles.filter { it !in newSet }.forEach { name ->
            runCatching { File(backupImagesDir, name).delete() }
        }
        newFiles.forEach { name ->
            val dst = File(backupImagesDir, name)
            if (!dst.exists()) {
                val src = File(liveImagesDir, name)
                if (src.exists()) {
                    runCatching {
                        backupImagesDir.mkdirs()
                        src.copyTo(dst, overwrite = true)
                    }
                }
            }
        }
    }

    private fun parseImages(rec: JSONObject?): List<String> {
        if (rec == null) return emptyList()
        val out = ArrayList<String>()
        rec.optJSONArray("imageFiles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val name = arr.optString(i)
                if (name.isNotBlank()) out.add(name)
            }
        }
        if (out.isEmpty()) {
            val legacy = rec.optString("imageFile")
            if (legacy.isNotBlank()) out.add(legacy)
        }
        return out
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    private fun removeString(arr: JSONArray, value: String): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s != value) out.put(s)
        }
        return out
    }

    private fun addStringUnique(arr: JSONArray, value: String): JSONArray {
        val out = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s == value) found = true
            out.put(s)
        }
        if (!found) out.put(value)
        return out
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
}
