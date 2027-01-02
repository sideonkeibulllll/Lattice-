package com.yiyan.lattice.qa

import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.PrerequisiteGraph
import org.junit.Test
import kotlin.system.measureTimeMillis

/**
 * QA 压力测试：前置依赖图在极端规模下的正确性与性能。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaPrereqGraphStressTest"
 */
class QaPrereqGraphStressTest {

    private fun node(id: String, subject: String = "压力", durSec: Int = 60) = KnowledgeNode(
        id = id, subject = subject, category = "C", name = "N$id", level = "", tier = "",
        book = "", chapter = "", section = 0, bvid = "", aid = 0, page = 1, part = "",
        durationSec = durSec, duration = "",
    )

    /** 1 万节点线性链：拓扑排序、断环兜底、ancestors 不得栈溢出 */
    @Test
    fun chain10k_fromMap_andAncestors_noStackOverflow() {
        val n = 10_000
        val nodes = (0 until n).map { node("p-%05d".format(it)) }
        val raw = (1 until n).associate { "p-%05d".format(it) to listOf("p-%05d".format(it - 1)) }

        val buildMs = measureTimeMillis {
            val g = PrerequisiteGraph.fromMap(nodes, raw)
            assert(g.edgeCount == n - 1) { "边数应为 ${n - 1}，实际 ${g.edgeCount}" }
            assert(g.prereqsOf("p-%05d".format(n - 1)).size == 1)
        }
        val g = PrerequisiteGraph.fromMap(nodes, raw)

        val ancestorMs = measureTimeMillis {
            val anc = g.ancestors("p-%05d".format(n - 1))
            assert(anc.size == n - 1) { "末端节点应有 ${n - 1} 个传递前置，实际 ${anc.size}" }
        }
        println("[QA] 1万链 fromMap=${buildMs}ms, ancestors=${ancestorMs}ms")
        assert(buildMs < 30_000) { "fromMap 过慢：${buildMs}ms" }
        assert(ancestorMs < 10_000) { "ancestors 过慢：${ancestorMs}ms" }
    }

    /** 1000 节点成环：必须被 Kahn 自动断开，不得死循环 / 栈溢出 */
    @Test
    fun cycleBomb1000_brokenSafely() {
        val n = 1_000
        val nodes = (0 until n).map { node("c-%04d".format(it)) }
        val raw = (0 until n).associate { "c-%04d".format(it) to listOf("c-%04d".format((it + n - 1) % n)) }
        val ms = measureTimeMillis {
            val g = PrerequisiteGraph.fromMap(nodes, raw)
            // 全员都在环上 → 全部前置被清空兜底
            val cleared = (0 until n).count { g.prereqsOf("c-%04d".format(it)).isEmpty() }
            assert(cleared == n) { "环上节点应全部断开前置，实际只清了 $cleared/$n" }
            assert(g.ancestors("c-0000").isEmpty())
        }
        println("[QA] 千节点环 fromMap+兜底=${ms}ms")
        assert(ms < 15_000) { "断环过慢：${ms}ms" }
    }

    /** 5000 前置扇入 + 随机 DAG 3 万边：整体构建与批量 ancestors 查询预算 */
    @Test
    fun wideFanAndRandomDag_budget() {
        val fan = 5_000
        val fanNodes = (0 until fan).map { node("f-%05d".format(it)) } + node("f-target")
        val fanRaw = mapOf("f-target" to (0 until fan).map { "f-%05d".format(it) })
        val gFan = PrerequisiteGraph.fromMap(fanNodes, fanRaw)
        assert(gFan.prereqsOf("f-target").size == fan)

        // 随机 DAG：10000 节点，每节点连 3 条「更小 id」的前置（天然无环），约 3 万边
        val n = 10_000
        val rng = java.util.Random(42)
        val nodes = (0 until n).map { node("d-%05d".format(it)) }
        val raw = HashMap<String, List<String>>()
        for (i in 1 until n) {
            val ps = LinkedHashSet<String>()
            repeat(3) { ps.add("d-%05d".format(rng.nextInt(i))) }
            raw["d-%05d".format(i)] = ps.toList()
        }
        val buildMs = measureTimeMillis { PrerequisiteGraph.fromMap(nodes, raw) }
        val g = PrerequisiteGraph.fromMap(nodes, raw)
        val queryMs = measureTimeMillis {
            // 抽样 100 个节点做 ancestors（timeCost 依赖 ProgressStore，JVM 测试不可构造，逻辑即 ancestors + 累加）
            repeat(100) {
                val id = "d-%05d".format(rng.nextInt(n))
                g.ancestors(id)
            }
        }
        println("[QA] 随机DAG(3万边) fromMap=${buildMs}ms, 100次ancestors=${queryMs}ms")
        assert(buildMs < 30_000)
        assert(queryMs < 20_000)
    }
}
