package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 任务清单画布里的临时节点，不进入六科星图，也不参与学科进度/前置计算 */
data class TaskNode(
    val id: String,
    val title: String,
    val note: String = "",
    val anchorId: String = "",
    /** 画布世界坐标（单位 dp），左上角 */
    val x: Float = 0f,
    val y: Float = 0f,
)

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
                val title = o.optString("title")
                out.add(
                    TaskNode(
                        id = id,
                        title = title,
                        note = o.optString("note"),
                        anchorId = o.optString("anchorId"),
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
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("note", n.note)
                    put("anchorId", n.anchorId)
                    put("x", n.x.toDouble())
                    put("y", n.y.toDouble())
                }
            )
        }
        prefs.edit().putString("data", arr.toString()).apply()
    }

    fun nodeById(id: String): TaskNode? = nodes.firstOrNull { it.id == id }

    fun addNode(title: String, note: String, anchorId: String, x: Float, y: Float): TaskNode {
        val node = TaskNode(
            id = UUID.randomUUID().toString(),
            title = title,
            note = note,
            anchorId = anchorId,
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
}
