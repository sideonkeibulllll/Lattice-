package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import kotlin.math.abs

/** 画布视角：缩放 + 平移 */
data class SavedViewport(val scale: Float, val x: Float, val y: Float)

/**
 * 统一记住上次的星图状态：上次学科、上次「只看ta」对象、各视角的平移缩放。
 * 不再提供“重置位置”，下次进来原样恢复。
 */
class ViewportStore(context: Context) {
    private val prefs = context.getSharedPreferences("lattice_view", Context.MODE_PRIVATE)

    var lastSubject by mutableStateOf<String?>(null)
        private set
    var focusNodeId by mutableStateOf<String?>(null)
        private set
    /** 主页顶部信息是否隐藏，只留下图和右下角两个按钮 */
    var eyeHidden by mutableStateOf(false)
        private set
    /** 进度条范围：0 全局 / 1 本学期 / 2 本模块 */
    var progressMode by mutableStateOf(0)
        private set
    /** 方向盘平移速度倍率：0.6 慢 / 1.0 标准 / 1.6 快 */
    var joystickSpeed by mutableStateOf(1f)
        private set

    private val viewports = HashMap<String, SavedViewport>()

    init {
        load()
    }

    private fun load() {
        val raw = prefs.getString("data", null) ?: return
        try {
            val root = JSONObject(raw)
            lastSubject = root.optString("lastSubject").takeIf { it.isNotBlank() }
            focusNodeId = root.optString("focusNodeId").takeIf { it.isNotBlank() }
            eyeHidden = root.optBoolean("eyeHidden", false)
            progressMode = root.optInt("progressMode", 0).coerceIn(0, 2)
            joystickSpeed = root.optDouble("joystickSpeed", 1.0).toFloat().coerceIn(0.4f, 2.2f)
            val vp = root.optJSONObject("viewports") ?: return
            val keys = vp.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = vp.optJSONObject(k) ?: continue
                viewports[k] = SavedViewport(
                    scale = o.optDouble("scale", 1.0).toFloat(),
                    x = o.optDouble("x", 0.0).toFloat(),
                    y = o.optDouble("y", 0.0).toFloat(),
                )
            }
        } catch (_: Exception) {
            // 数据损坏时忽略
        }
    }

    private fun persist() {
        val root = JSONObject()
        lastSubject?.let { root.put("lastSubject", it) }
        focusNodeId?.let { root.put("focusNodeId", it) }
        root.put("eyeHidden", eyeHidden)
        root.put("progressMode", progressMode)
        root.put("joystickSpeed", joystickSpeed.toDouble())
        val vp = JSONObject()
        viewports.forEach { (k, v) ->
            vp.put(
                k,
                JSONObject().apply {
                    put("scale", v.scale.toDouble())
                    put("x", v.x.toDouble())
                    put("y", v.y.toDouble())
                },
            )
        }
        root.put("viewports", vp)
        prefs.edit().putString("data", root.toString()).apply()
    }

    fun rememberSubject(subject: String) {
        if (lastSubject != subject) {
            lastSubject = subject
            persist()
        }
    }

    /** 星图改名后让上次看的位置跟着改，避免切回该星域时回落到第一张星图 */
    fun renameRememberedSubject(old: String, new: String) {
        if (lastSubject == old) rememberSubject(new)
    }

    fun rememberFocusNode(id: String?) {
        if (focusNodeId != id) {
            focusNodeId = id
            persist()
        }
    }

    fun rememberEyeHidden(hidden: Boolean) {
        if (eyeHidden != hidden) {
            eyeHidden = hidden
            persist()
        }
    }

    fun rememberProgressMode(mode: Int) {
        val m = mode.coerceIn(0, 2)
        if (progressMode != m) {
            progressMode = m
            persist()
        }
    }

    fun rememberJoystickSpeed(speed: Float) {
        val s = speed.coerceIn(0.4f, 2.2f)
        if (abs(joystickSpeed - s) > 0.001f) {
            joystickSpeed = s
            persist()
        }
    }

    fun viewportOf(key: String): SavedViewport? = viewports[key]

    fun saveViewport(key: String, scale: Float, x: Float, y: Float) {
        val cur = viewports[key]
        if (cur != null &&
            abs(cur.scale - scale) < 0.0005f &&
            abs(cur.x - x) < 0.5f &&
            abs(cur.y - y) < 0.5f
        ) return
        viewports[key] = SavedViewport(scale, x, y)
        persist()
    }
}
