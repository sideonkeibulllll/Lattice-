package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

/** 清单里的锚点类型：学科知识点 / B 站视频 */
object TaskAnchorType {
    const val Knowledge = "knowledge"
    const val Video = "video"
}

/**
 * 一条锚点。
 * - knowledge：绑定学科节点 nodeId；label 存名称快照，切到自定义星图后仍能显示
 * - video：B 站分享文本解析出的 title + url
 * - color 为空表示跟随主节点颜色；手动改色后写入十六进制色值
 */
data class TaskAnchor(
    val id: String,
    val type: String,
    val nodeId: String = "",
    val label: String = "",
    val url: String = "",
    val rawText: String = "",
    /** 空表示跟随主节点颜色；手动选色后写入十六进制色值并固定 */
    val color: String = "",
    /** 锚点的补充描述 */
    val note: String = "",
    val done: Boolean = false,
)

/** 任务清单画布里的临时节点，不进入学科星图，也不参与学科进度/前置计算 */
data class TaskNode(
    val id: String,
    val title: String,
    val note: String = "",
    val anchors: List<TaskAnchor> = emptyList(),
    val color: String = "",
    val done: Boolean = false,
    /** 按日期自动建的主节点用它识别，如 2026-12-21 */
    val dateKey: String = "",
    /** 画布世界坐标（单位 dp），左上角 */
    val x: Float = 0f,
    val y: Float = 0f,
)

sealed class AddToTaskResult {
    data class Added(val dateTitle: String, val createdDateNode: Boolean) : AddToTaskResult()
    data class AlreadyExists(val dateTitle: String) : AddToTaskResult()
}

data class ParsedVideo(
    val title: String,
    val url: String,
    val rawText: String,
)

private val SHARE_URL_REGEX = Regex("""https?://[^\s，。；;、）)】\]]+""")

/**
 * 解析 B 站转发文本，例如：
 * 【【高中英语】【刘晓艳】高中英语语法精讲（2026年新版）-哔哩哔哩】 https://b23.tv/2TrXSEO
 * 拆出标题和链接；没有链接返回 null。
 */
fun parseBilibiliShare(raw: String): ParsedVideo? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val match = SHARE_URL_REGEX.find(text) ?: return null
    val url = match.value.trimEnd('.', ',', '。', '，', '；', ';', ')', '）', '】')
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    var titlePart = text.substring(0, match.range.first).trim()
    if (titlePart.isEmpty()) {
        titlePart = text.substring(match.range.last + 1).trim()
    }
    var title = titlePart
    while (title.length >= 2 && (
            (title.startsWith("【") && title.endsWith("】")) ||
                (title.startsWith("[") && title.endsWith("]")) ||
                (title.startsWith("「") && title.endsWith("」"))
            )
    ) {
        title = title.substring(1, title.length - 1).trim()
    }
    title = title
        .removeSuffix("-哔哩哔哩")
        .removeSuffix("—哔哩哔哩")
        .removeSuffix("哔哩哔哩")
        .trim()
    while (title.length >= 2 && title.startsWith("【") && title.endsWith("】")) {
        title = title.substring(1, title.length - 1).trim()
    }
    if (title.isEmpty()) title = "B站视频"
    if (title.length > 80) title = title.take(80) + "…"
    return ParsedVideo(title = title, url = url, rawText = text)
}

/** 临时任务节点的本地存储 */
class TaskStore(context: Context) {
    private val prefs = context.getSharedPreferences("lattice_tasks", Context.MODE_PRIVATE)

    var nodes by mutableStateOf<List<TaskNode>>(emptyList())
        private set

    init {
        load()
    }

    private fun load() {
        val raw = prefs.getString("data", null) ?: return
        try {
            val arr = JSONArray(raw)
            val out = ArrayList<TaskNode>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { UUID.randomUUID().toString() }
                val anchors = ArrayList<TaskAnchor>()
                o.optJSONArray("anchors")?.let { arrAnchors ->
                    for (j in 0 until arrAnchors.length()) {
                        val ao = arrAnchors.optJSONObject(j) ?: continue
                        val type = ao.optString("type").ifBlank { TaskAnchorType.Knowledge }
                        anchors.add(
                            TaskAnchor(
                                id = ao.optString("id").ifBlank { UUID.randomUUID().toString() },
                                type = type,
                                nodeId = ao.optString("nodeId"),
                                label = ao.optString("label"),
                                url = ao.optString("url"),
                                rawText = ao.optString("rawText"),
                                color = ao.optString("color"),
                                note = ao.optString("note"),
                                done = ao.optBoolean("done", false),
                            )
                        )
                    }
                }
                // 兼容旧版本的单 anchorId
                val legacyAnchorId = o.optString("anchorId")
                if (anchors.isEmpty() && legacyAnchorId.isNotBlank()) {
                    anchors.add(
                        TaskAnchor(
                            id = UUID.randomUUID().toString(),
                            type = TaskAnchorType.Knowledge,
                            nodeId = legacyAnchorId,
                        )
                    )
                }
                out.add(
                    TaskNode(
                        id = id,
                        title = o.optString("title"),
                        note = o.optString("note"),
                        anchors = anchors,
                        color = o.optString("color"),
                        done = o.optBoolean("done", false),
                        dateKey = o.optString("dateKey"),
                        x = o.optDouble("x", 0.0).toFloat(),
                        y = o.optDouble("y", 0.0).toFloat(),
                    )
                )
            }
            nodes = out
        } catch (_: Exception) {
            // 数据损坏时忽略
        }
    }

    fun save() {
        val arr = JSONArray()
        nodes.forEach { n ->
            val anchorsArr = JSONArray()
            n.anchors.forEach { a ->
                anchorsArr.put(
                    JSONObject().apply {
                        put("id", a.id)
                        put("type", a.type)
                        put("nodeId", a.nodeId)
                        put("label", a.label)
                        put("url", a.url)
                        put("rawText", a.rawText)
                        put("color", a.color)
                        put("note", a.note)
                        put("done", a.done)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("note", n.note)
                    put("anchors", anchorsArr)
                    put("color", n.color)
                    put("done", n.done)
                    put("dateKey", n.dateKey)
                    put("x", n.x.toDouble())
                    put("y", n.y.toDouble())
                }
            )
        }
        prefs.edit().putString("data", arr.toString()).apply()
    }

    fun nodeById(id: String): TaskNode? = nodes.firstOrNull { it.id == id }

    fun addNode(
        title: String,
        note: String,
        anchors: List<TaskAnchor>,
        color: String = "",
        done: Boolean = false,
        dateKey: String = "",
        x: Float,
        y: Float,
    ): TaskNode {
        val node = TaskNode(
            id = UUID.randomUUID().toString(),
            title = title,
            note = note,
            anchors = anchors,
            color = color,
            done = done,
            dateKey = dateKey,
            x = x,
            y = y,
        )
        nodes = nodes + node
        save()
        return node
    }

    fun updateNode(node: TaskNode) {
        nodes = nodes.map { if (it.id == node.id) node else it }
        save()
    }

    fun toggleTaskDone(id: String) {
        nodes = nodes.map { if (it.id == id) it.copy(done = !it.done) else it }
        save()
    }

    fun toggleAnchorDone(taskId: String, anchorId: String) {
        nodes = nodes.map { n ->
            if (n.id == taskId) {
                n.copy(anchors = n.anchors.map {
                    if (it.id == anchorId) it.copy(done = !it.done) else it
                })
            } else {
                n
            }
        }
        save()
    }

    fun updateAnchor(taskId: String, anchor: TaskAnchor) {
        nodes = nodes.map { n ->
            if (n.id == taskId) {
                n.copy(anchors = n.anchors.map { if (it.id == anchor.id) anchor else it })
            } else {
                n
            }
        }
        save()
    }

    fun deleteAnchor(taskId: String, anchorId: String) {
        nodes = nodes.map { n ->
            if (n.id == taskId) n.copy(anchors = n.anchors.filterNot { it.id == anchorId }) else n
        }
        save()
    }

    /** 拖动时高频调用，只改状态不落盘；松手后调 save() */
    fun moveNodeBy(id: String, dx: Float, dy: Float) {
        nodes = nodes.map {
            if (it.id == id) it.copy(x = it.x + dx, y = it.y + dy) else it
        }
    }

    fun deleteNode(id: String) {
        nodes = nodes.filterNot { it.id == id }
        save()
    }

    /**
     * 从节点详情点「添加到清单」：把知识点作为锚点挂到当天的日期主节点下。
     * 当天还没有日期主节点就新建一个（标题如「12月21日」）；同一天重复添加只提示。
     */
    fun addKnowledgeAnchorToday(node: KnowledgeNode, today: LocalDate = LocalDate.now()): AddToTaskResult {
        val dateKey = today.toString()
        val dateLabel = "${today.monthValue}月${today.dayOfMonth}日"
        val existing = nodes.firstOrNull {
            it.dateKey == dateKey || (it.dateKey.isBlank() && it.title == dateLabel)
        }
        if (existing != null) {
            if (existing.anchors.any { it.type == TaskAnchorType.Knowledge && it.nodeId == node.id }) {
                return AddToTaskResult.AlreadyExists(existing.title)
            }
            val anchor = TaskAnchor(
                id = UUID.randomUUID().toString(),
                type = TaskAnchorType.Knowledge,
                nodeId = node.id,
                label = node.name,
            )
            updateNode(
                existing.copy(
                    dateKey = dateKey,
                    anchors = existing.anchors + anchor,
                )
            )
            return AddToTaskResult.Added(existing.title, createdDateNode = false)
        }
        val anchor = TaskAnchor(
            id = UUID.randomUUID().toString(),
            type = TaskAnchorType.Knowledge,
            nodeId = node.id,
            label = node.name,
        )
        val (x, y) = nextFreeCell()
        val created = TaskNode(
            id = UUID.randomUUID().toString(),
            title = dateLabel,
            anchors = listOf(anchor),
            dateKey = dateKey,
            x = x,
            y = y,
        )
        nodes = nodes + created
        save()
        return AddToTaskResult.Added(dateLabel, createdDateNode = true)
    }

    /** 自动排版：日期主节点在前（新的在上），2 列网格排整齐 */
    fun autoLayout() {
        if (nodes.isEmpty()) return
        val ordered = nodes.withIndex().sortedWith(
            compareBy<IndexedValue<TaskNode>> { if (it.value.dateKey.isBlank()) 1 else 0 }
                .thenByDescending { it.value.dateKey }
                .thenBy { it.index }
        ).map { it.value }

        val cols = 2
        val cellW = 350f
        val originX = 40f
        val positions = HashMap<String, Pair<Float, Float>>()
        var y = 40f
        var i = 0
        while (i < ordered.size) {
            val rowItems = ordered.subList(i, minOf(i + cols, ordered.size))
            val rowHeight = rowItems.maxOf { itemHeight(it) } + 26f
            rowItems.forEachIndexed { col, node ->
                positions[node.id] = (originX + col * cellW) to y
            }
            y += rowHeight
            i += cols
        }
        nodes = nodes.map { n ->
            positions[n.id]?.let { n.copy(x = it.first, y = it.second) } ?: n
        }
        save()
    }

    private fun itemHeight(node: TaskNode): Float {
        return 118f + node.anchors.size * 48f
    }

    private fun nextFreeCell(): Pair<Float, Float> {
        val cols = 2
        val cellW = 350f
        val cellH = 170f
        for (row in 0..50) {
            for (col in 0 until cols) {
                val cx = 40f + col * cellW
                val cy = 40f + row * cellH
                val occupied = nodes.any { n ->
                    abs(n.x - cx) < 260f && abs(n.y - cy) < 120f
                }
                if (!occupied) return cx to cy
            }
        }
        return 40f to 40f
    }
}
