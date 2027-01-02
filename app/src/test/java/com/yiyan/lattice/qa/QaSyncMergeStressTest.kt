package com.yiyan.lattice.qa

import com.yiyan.lattice.sync.MergeChoice
import com.yiyan.lattice.sync.Stamp
import com.yiyan.lattice.sync.SyncCategory
import com.yiyan.lattice.sync.SyncCell
import com.yiyan.lattice.sync.SyncMerge
import com.yiyan.lattice.sync.SyncState
import org.json.JSONObject
import org.junit.Test
import kotlin.system.measureTimeMillis

/**
 * QA 压力测试：同步合并 5 万单元格 + 1 万冲突；状态 JSON 序列化/反序列化来回转换。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaSyncMergeStressTest"
 */
class QaSyncMergeStressTest {

    private fun cell(ns: String, key: String, at: Long, payloadJson: String, canBoth: Boolean = false): SyncCell =
        SyncCell(
            category = if (ns == "builtin") SyncCategory.PROGRESS else SyncCategory.CUSTOM,
            section = ns,
            key = key,
            title = "T$key",
            desc = "D$key",
            stamp = Stamp(at, "dev"),
            payload = JSONObject(payloadJson),
            canBoth = canBoth,
        )

    /** 与 SyncCell.id 同构的键（progress|builtin|key），choices 与 state map 统一用它 */
    private fun fullId(key: String): String = "progress|builtin|$key"

    @Test
    fun merge50kCells_with10kConflicts_budget() {
        val n = 50_000
        val local = HashMap<String, SyncCell>()
        val remote = HashMap<String, SyncCell>()
        var conflicts = 0
        for (i in 0 until n) {
            val key = "node:x-$i"
            if (i % 5 == 0) {
                // 冲突：两边内容不同、时间戳不同
                local[fullId(key)] = cell("builtin", key, 1_000L + i, """{"state":"lit","note":"本地笔记 $i","images":["a$i.jpg"]}""", canBoth = true)
                remote[fullId(key)] = cell("builtin", key, 2_000L + i, """{"state":"lit","note":"对方笔记 $i","images":["b$i.jpg"]}""", canBoth = true)
                conflicts++
            } else if (i % 5 == 1) {
                local[fullId(key)] = cell("builtin", key, 500L + i, """{"state":"fogged"}""")
                // remote-only
            } else if (i % 5 == 2) {
                remote[fullId(key)] = cell("builtin", key, 700L + i, """{"state":"none"}""")
                // local-only
            } else {
                val c = cell("builtin", key, 900L + i, """{"state":"lit","note":"相同 $i","images":[]}""", canBoth = true)
                local[c.id] = c
                remote[c.id] = c.copy() // 同内容
            }
        }

        var merged: SyncState? = null
        val mergeMs = measureTimeMillis {
            merged = SyncMerge.merge(SyncState(local), SyncState(remote))
        }
        assert(merged!!.cells.size == n)
        println("[QA] 5万单元格 merge=${mergeMs}ms")

        val diffMs = measureTimeMillis {
            val d = SyncMerge.diff(SyncState(local), SyncState(remote), setOf(SyncCategory.PROGRESS, SyncCategory.CUSTOM))
            println("[QA] diff: conflict=${d.conflictCount}, localOnly=${d.localOnlyCount}, remoteOnly=${d.remoteOnlyCount}, same=${d.sameCount}")
            assert(d.conflictCount == conflicts)
        }
        println("[QA] 5万单元格 diff=${diffMs}ms")

        val jsonMs = measureTimeMillis {
            val json = merged!!.toJson().toString()
            val back = SyncState.fromJson(JSONObject(json))
            assert(back.cells.size == n)
            println("[QA] 合并结果 JSON ${(json.length / 1024)}KB")
        }
        println("[QA] 5万单元格 toJson+fromJson=${jsonMs}ms")
        assert(mergeMs < 60_000) { "merge 过慢：${mergeMs}ms" }
        assert(diffMs < 60_000) { "diff 过慢：${diffMs}ms" }
    }

    /** 1 万个冲突全部走「合并配图」路径 */
    @Test
    fun mergeImages10k_budget() {
        val n = 10_000
        val choices = HashMap<String, MergeChoice>()
        val local = HashMap<String, SyncCell>()
        val remote = HashMap<String, SyncCell>()
        for (i in 0 until n) {
            val key = "node:m-$i"
            val id = fullId(key)
            val imgL = (0..(i % 3)).joinToString(",") { """"L$i-$it.jpg"""" }
            val imgR = (0..(i % 4)).joinToString(",") { """"R$i-$it.jpg"""" }
            local[id] = cell("builtin", key, 100L, """{"state":"lit","note":"L","images":[$imgL]}""", canBoth = true)
            remote[id] = cell("builtin", key, 200L, """{"state":"lit","note":"R","images":[$imgR]}""", canBoth = true)
            choices[id] = MergeChoice.BOTH
        }
        val ms = measureTimeMillis {
            val merged = SyncMerge.merge(SyncState(local), SyncState(remote), choices)
            // 每个合并结果都应同时含 L 与 R 配图
            var withBoth = 0
            for (c in merged.cells.values) {
                val arr = c.payload.optJSONArray("images")!!
                val names = (0 until arr.length()).map { arr.optString(it) }
                if (names.any { it.startsWith("L") } && names.any { it.startsWith("R") }) withBoth++
            }
            assert(withBoth == n) { "应全部合并配图，实际 $withBoth/$n" }
        }
        println("[QA] 1万合并配图=${ms}ms")
        assert(ms < 60_000)
    }

    /** 时间戳相同的平局：内容签名裁决必须确定性（跑两遍结果一致） */
    @Test
    fun tieBreak_deterministic() {
        val l1 = cell("builtin", "node:t", 100L, """{"state":"lit","note":"甲"}""")
        val r1 = cell("builtin", "node:t", 100L, """{"state":"lit","note":"乙"}""")
        val m1 = SyncMerge.merge(SyncState(mapOf("progress|builtin|node:t" to l1)), SyncState(mapOf("progress|builtin|node:t" to r1)))
        val m2 = SyncMerge.merge(SyncState(mapOf("progress|builtin|node:t" to r1)), SyncState(mapOf("progress|builtin|node:t" to l1)))
        assert(m1.cells["progress|builtin|node:t"]!!.payload.toString() == m2.cells["progress|builtin|node:t"]!!.payload.toString()) {
            "时间戳相同时平局裁决应与方向无关"
        }
    }
}
