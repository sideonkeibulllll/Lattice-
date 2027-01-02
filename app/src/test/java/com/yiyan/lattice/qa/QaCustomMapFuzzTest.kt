package com.yiyan.lattice.qa

import com.yiyan.lattice.data.StarMapStore
import org.junit.Test
import kotlin.system.measureTimeMillis

/**
 * QA fuzz：自定义星图解析器（StarMapStore.parseCustomMap，反射调用私有实现）。
 * 契约：
 * - IllegalArgumentException（空文件 / 不是合法 JSON / 缺 nodes / 无可用节点）是受控拒绝，
 *   调用方以 runCatching 包裹，属于预期行为；
 * - 其他任何异常类型抛出即为 bug；
 * - 正常输入必须完整解析。
 */
class QaCustomMapFuzzTest {

    private data class ParseOutcome(
        val title: String? = null,
        val nodeCount: Int = -1,
        val prereqCount: Int = -1,
        val warningCount: Int = -1,
        /** 受控拒绝（IllegalArgumentException）时的文案，非空表示解析器按预期拒绝 */
        val controlledError: String? = null,
    )

    /** 反射调用 private companion fun parseCustomMap(raw, prev, presets) */
    private fun parse(raw: String): ParseOutcome {
        val companion = StarMapStore.Companion
        val m = StarMapStore.Companion::class.java.getDeclaredMethod(
            "parseCustomMap", String::class.java, Map::class.java, Map::class.java,
        )
        m.isAccessible = true
        val result = try {
            m.invoke(companion, raw, emptyMap<String, String>(), emptyMap<String, String>())
        } catch (e: java.lang.reflect.InvocationTargetException) {
            val cause = e.targetException
            if (cause is IllegalArgumentException) return ParseOutcome(controlledError = cause.message)
            throw AssertionError("解析器把非受控异常抛给了调用方：${cause::class.java.name}: ${cause.message}", e)
        } ?: throw AssertionError("parseCustomMap 返回了 null（不应发生）")
        fun field(name: String): Any? {
            val f = result.javaClass.getDeclaredField(name)
            f.isAccessible = true
            return f.get(result)
        }
        return ParseOutcome(
            title = field("title") as? String,
            nodeCount = (field("nodes") as? List<*>)?.size ?: -1,
            prereqCount = (field("prereqs") as? Map<*, *>)?.size ?: -1,
            warningCount = (field("warnings") as? List<*>)?.size ?: -1,
        )
    }

    /** 允许受控拒绝；其他异常一律失败。返回结果或受控文案 */
    private fun fuzz(name: String, raw: String): ParseOutcome {
        var out: ParseOutcome? = null
        val ms = measureTimeMillis { out = parse(raw) }
        println("[QA] $name → ${out}, 耗时 ${ms}ms")
        assert(ms < 30_000) { "$name 过慢：${ms}ms" }
        return out!!
    }

    /** 1 万节点链式 + 1 万前置：主流程压力 */
    @Test
    fun chain10k_parse_budget() {
        val n = 10_000
        val nodes = (0 until n).joinToString(",") { """{"id":"p-$it","name":"节点 $it","subject":"压力","category":"C"}""" }
        val prereqs = (1 until n).joinToString(",") { "\"p-$it\":[\"p-${it - 1}\"]" }
        val raw = """{"format":"lattice-map","title":"万链","nodes":[$nodes],"prereqs":{$prereqs}}"""
        val out = parse(raw)
        println("[QA] 万节点链 nodes=${out.nodeCount}, prereqs=${out.prereqCount}")
        assert(out.nodeCount == n)
        assert(out.prereqCount == n - 1)
    }

    /** 1MB 级超大字符串：不得 OOM / 卡死 */
    @Test
    fun hugeStrings_parse() {
        val bigName = "很长的名字".repeat(40_000)
        val bigDesc = "很长的描述。".repeat(60_000)
        val raw = """{"title":"超大","nodes":[{"id":"b1","name":"$bigName","description":"$bigDesc"},{"id":"b2","name":"正常节点"}]}"""
        val out = fuzz("超大字符串", raw)
        assert(out.nodeCount == 2)
        assert(out.title == "超大")
    }

    /** 畸形输入全家桶：只允许受控拒绝，不得抛其他异常 */
    @Test
    fun malformedInputs_neverThrow() {
        // (输入, 是否预期受控拒绝)
        val cases = listOf(
            "空串" to "",                       // → 受控：文件是空的
            "空白" to "   \n\t ",
            "非法JSON" to "{\"nodes\": [}",
            "截断JSON" to """{"format":"lattice-map","nodes":[{"id":"a","name":"AA"""",
            "顶层数组" to """[{"id":"x","name":"顶层"}]""",          // 合法：按数组处理
            "顶层数字" to "42",                  // → 受控：不是合法 JSON
            "顶层null" to "null",
            "nodes不是数组" to """{"nodes":{"a":"b"}}""",
            "nodes是数字" to """{"nodes":123}""",
            "nodes含null" to """{"nodes":[null,{"id":"a","name":"AA"},123,"str"]}""",
            "BOM开头" to "﻿{\"nodes\":[{\"id\":\"b\",\"name\":\"B\"}]}",
            "prereqs类型错" to """{"nodes":[{"id":"a","name":"A"}],"prereqs":"oops"}""",
            "prereqs指向未知" to """{"nodes":[{"id":"a","name":"A"}],"prereqs":{"a":["ghost","a"]}}""",
            "重复id" to """{"nodes":[{"id":"d","name":"1"},{"id":"d","name":"2"},{"id":"d","name":"3"}]}""",
            "缺name" to """{"nodes":[{"id":"x"},{"id":"y","name":"Y"}]}""",
            "超长id" to """{"nodes":[{"id":"${"i".repeat(100000)}","name":"长id"}]}""",
            "深嵌套未知字段" to """{"nodes":[{"id":"n","name":"N","junk":{"a":{"b":{"c":[1,2,3,{"d":"e"}]}}}}]}""",
        )
        cases.forEach { (name, raw) -> fuzz(name, raw) }
    }

    /** 字段类型错乱：optString / optInt 兜底不得抛异常，且字符串化值可用 */
    @Test
    fun wrongTypes_neverThrow() {
        val raw = """
            {"title":"类型错乱","nodes":[
              {"id":12345,"name":67890,"section":"abc","page":-3,"aid":"xyz"},
              {"id":"n1","name":null,"title":null,"durationSec":1.5,"level":["易"]},
              {"id":"n2","name":{"o":1},"extra":{"deep":[1,2,3]}},
              {"id":true,"name":false},
              {"id":"n3","name":"OK","videoUrl":42,"duration":null}
            ],"prereqs":{"n3":[12345,"n2",null,42],"n2":"not-a-list"}}
        """.trimIndent()
        val out = fuzz("类型错乱", raw)
        // 能解析出至少 1 个节点（JSON 值被字符串化兜底），且 id 不为空
        assert(out.nodeCount >= 1) { "类型错乱输入应至少解析出 1 个节点，实际 ${out.nodeCount}" }
        assert(out.controlledError == null)
    }

    /** 超多警告：1000 个缺 name 节点全部拒收属于受控行为（无可用节点） */
    @Test
    fun manyWarnings_controlled() {
        val nodes = (0 until 1_000).joinToString(",") { """{"id":"w-$it"}""" } // 全部缺 name
        val out = fuzz("千个缺name节点", nodes.let { """{"nodes":[$it]}""" })
        assert(out.controlledError != null) { "全部缺 name 时应受控拒绝，实际 $out" }
    }

    /** 部分缺 name：有效节点保留；警告去重后截断到 20 条 + 一句汇总（解析器既有设计） */
    @Test
    fun partialMissingName_warningsCounted() {
        val nodes = (0 until 500).joinToString(",") {
            if (it % 2 == 0) """{"id":"g-$it"}""" else """{"id":"g-$it","name":"好节点 $it"}"""
        }
        val out = fuzz("半数缺name", """{"nodes":[$nodes]}""")
        assert(out.nodeCount == 250) { "应保留 250 个有效节点，实际 ${out.nodeCount}" }
        // 250 条缺 name 警告 distinct 后是 250 条不同文案 → 截断 20 条 + 1 条汇总 = 21
        assert(out.warningCount == 21) { "警告应折叠为 20+1 条，实际 ${out.warningCount}" }
    }

    /** library 区块与 ref 引用混合超大场景 */
    @Test
    fun libraryAndRefs_smoke() {
        val lib = (0 until 2_000).joinToString(",") { """{"id":"lib-$it","name":"库节点 $it"}""" }
        val refs = (0 until 2_000).joinToString(",") { """{"ref":"lib-$it","category":"引用"}""" }
        val raw = """{"title":"引用库","library":[$lib],"nodes":[$refs],"prereqs":{"lib-1":["lib-0"]}}"""
        val out = fuzz("两千引用+库", raw)
        assert(out.nodeCount == 2_000)
    }
}
