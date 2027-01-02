package com.yiyan.lattice.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yiyan.lattice.sync.Stamp
import com.yiyan.lattice.sync.SyncPrefs
import org.json.JSONObject
import java.time.LocalDate

enum class PhaseKind { Stage, Midterm, Final }

/** 一个教学阶段：按月分，含期中/期末，覆盖高一到高三 */
data class TeachingPhase(
    val grade: String,
    val semester: String,
    val name: String,
    val approxMonth: Int,
    val approxDay: Int,
    val kind: PhaseKind,
) {
    val title: String get() = "$grade$semester · $name"
    val approxText: String get() = "大概 $approxMonth 月 $approxDay 日附近"
}

object TeachingPlan {
    private fun sem(grade: String, semester: String, stages: List<Triple<String, Pair<Int, Int>, PhaseKind>>): List<TeachingPhase> =
        stages.map { TeachingPhase(grade, semester, it.first, it.second.first, it.second.second, it.third) }

    private val UPPER = listOf(
        Triple("第1阶段 · 9月", 9 to 1, PhaseKind.Stage),
        Triple("第2阶段 · 10月", 10 to 1, PhaseKind.Stage),
        Triple("期中 · 11月", 11 to 10, PhaseKind.Midterm),
        Triple("第3阶段 · 12月", 12 to 1, PhaseKind.Stage),
        Triple("期末 · 1月", 1 to 10, PhaseKind.Final),
    )

    private val LOWER = listOf(
        Triple("第1阶段 · 3月", 3 to 1, PhaseKind.Stage),
        Triple("第2阶段 · 4月", 4 to 1, PhaseKind.Stage),
        Triple("期中 · 5月", 5 to 1, PhaseKind.Midterm),
        Triple("第3阶段 · 6月", 6 to 1, PhaseKind.Stage),
        Triple("期末 · 7月", 7 to 1, PhaseKind.Final),
    )

    val PHASES: List<TeachingPhase> = buildList {
        addAll(sem("高一", "上学期", UPPER))
        addAll(sem("高一", "下学期", LOWER))
        addAll(sem("高二", "上学期", UPPER))
        addAll(sem("高二", "下学期", LOWER))
        addAll(sem("高三", "上学期", UPPER))
        addAll(
            sem(
                "高三", "下学期",
                listOf(
                    Triple("第1阶段 · 3月", 3 to 1, PhaseKind.Stage),
                    Triple("第2阶段 · 4月", 4 to 1, PhaseKind.Stage),
                    Triple("期中 · 5月", 5 to 1, PhaseKind.Midterm),
                    Triple("第3阶段 · 5-6月", 5 to 25, PhaseKind.Stage),
                    Triple("高考 · 6月", 6 to 7, PhaseKind.Final),
                ),
            )
        )
    }

    val lastIndex: Int get() = PHASES.lastIndex

    fun phase(index: Int): TeachingPhase = PHASES[index.coerceIn(0, lastIndex)]

    /** 粗略预期进度：当前阶段走完 / 全部阶段 */
    fun expectedFraction(index: Int): Float = (index.coerceIn(0, lastIndex) + 1f) / PHASES.size

    /** 没设置过时，按当前月份和默认高二粗略落点 */
    fun defaultIndex(): Int {
        val month = LocalDate.now().monthValue
        val withinUpper = when (month) {
            9 -> 0
            10 -> 1
            11 -> 2
            12 -> 3
            1 -> 4
            else -> -1
        }
        if (withinUpper >= 0) return 10 + withinUpper // 高二上
        if (month == 2) return 14 // 寒假前，高二上期末
        if (month == 8) return 10 // 暑假后，高二上 9 月
        val withinLower = when (month) {
            3 -> 0
            4 -> 1
            5 -> 2
            6 -> 3
            else -> 4
        }
        return 15 + withinLower // 高二下
    }
}

/** 教学阶段的同步快照 */
data class PlanSyncSnapshot(val phases: Map<String, Int>, val meta: Map<String, Stamp>)

/** 每个学科的预期教学阶段，存在本地 */
class TeachingPlanStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("lattice_plan", Context.MODE_PRIVATE)

    var phases by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    var phaseMeta by mutableStateOf<Map<String, Stamp>>(emptyMap())
        private set

    init {
        load()
    }

    private fun load() {
        val raw = prefs.getString("data", null) ?: return
        try {
            val root = JSONObject(raw)
            val obj = root.optJSONObject("phases") ?: return
            val map = HashMap<String, Int>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optInt(k, TeachingPlan.defaultIndex())
            }
            val meta = HashMap<String, Stamp>()
            root.optJSONObject("meta")?.let { m ->
                val mk = m.keys()
                while (mk.hasNext()) {
                    val k = mk.next()
                    val o = m.optJSONObject(k) ?: continue
                    meta[k] = Stamp(o.optLong("at", 0L), o.optString("by", ""))
                }
            }
            phases = map
            phaseMeta = meta
        } catch (_: Exception) {
            // 忽略损坏数据
        }
    }

    private fun persist() {
        val obj = JSONObject()
        phases.forEach { (k, v) -> obj.put(k, v) }
        val meta = JSONObject()
        phaseMeta.forEach { (k, v) -> meta.put(k, v.toJson()) }
        prefs.edit().putString("data", JSONObject().put("phases", obj).put("meta", meta).toString()).apply()
    }

    fun phaseOf(subject: String): Int = phases[subject] ?: TeachingPlan.defaultIndex()

    fun setPhase(subject: String, index: Int) {
        val clamped = index.coerceIn(0, TeachingPlan.lastIndex)
        if (phaseOf(subject) == clamped && phases.containsKey(subject)) return
        phases = phases + (subject to clamped)
        phaseMeta = phaseMeta + (subject to Stamp(System.currentTimeMillis(), SyncPrefs.deviceId(appContext)))
        persist()
    }

    fun phase(subject: String): TeachingPhase = TeachingPlan.phase(phaseOf(subject))

    fun expectedFraction(subject: String): Float = TeachingPlan.expectedFraction(phaseOf(subject))

    fun syncSnapshot(): PlanSyncSnapshot = PlanSyncSnapshot(phases, phaseMeta)

    fun applySync(phases: Map<String, Int>, meta: Map<String, Stamp>) {
        this.phases = phases
        this.phaseMeta = meta
        persist()
    }
}
