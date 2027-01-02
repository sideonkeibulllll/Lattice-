package com.yiyan.lattice.qa

import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.StarDomainModel
import com.yiyan.lattice.data.StarScript
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA 回归：星图源语言解释器（StarScript）。
 * 覆盖：解析（块/行内属性/注释/全角引号）、确定性 id、跨星图前置、快照引用、
 * 撞名报错、成环断开、三级清单、lattice-map 产物。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaStarScriptTest"
 */
class QaStarScriptTest {

    private val source = """
        # 一份源文件 = 一个星域
        星域 "高二计划" 版本 2 {
          取自 星域 "思维方法": "认知地基.组块化"

          星图 "数学" {
            组 "函数" {
              节点 "导数的几何意义" 视频 "https://b23.tv/x1" 时长 "25:06" 前置 "组块化"
              节点 "导数的计算" 前置 "导数的几何意义"
            }
          }
          星图 "英语" {
            节点 "定语从句" 难度 "拔高" 前置 "数学.导数的几何意义"
          }
        }
    """.trimIndent()

    private val sourceDomain = StarDomainModel(
        title = "思维方法",
        nodes = listOf(
            KnowledgeNode(
                id = "mem-1", subject = "认知地基", category = "地基", name = "组块化",
                level = "", tier = "基础", book = "", chapter = "", section = 1, bvid = "BV1", page = 1, part = "",
                durationSec = 300, duration = "05:00", customVideoUrl = "https://b23.tv/mem", description = "把零散打包",
            ),
        ),
        prereqs = emptyMap(),
    )

    private fun compile(src: String = source, resolve: (String) -> StarDomainModel? = { if (it == "思维方法") sourceDomain else null }) =
        StarScript.compile(src, resolve)

    @Test
    fun parse_andBuildModel() {
        val r = compile()
        val d = r.domain!!
        assertEquals("高二计划", d.title)
        // 快照节点落在默认星图「引用」（取自 未写「入 星图」时）
        assertEquals(listOf("数学", "英语", "引用"), com.yiyan.lattice.data.StarScript.catalog(d).stars.map { it.name })
        assertEquals(2L, r.version)
        assertTrue(r.diagnostics.none { it.isError })
        // 4 颗星：3 颗本地 + 1 颗快照
        assertEquals(4, d.nodes.size)
    }

    @Test
    fun deterministic_ids_acrossCompiles() {
        val a = compile().domain!!
        val b = compile().domain!!
        assertEquals(a.nodes.map { it.id }, b.nodes.map { it.id })
        assertEquals(a.prereqs, b.prereqs)
        // 改星图名 → id 变（带星图命名空间）
        val c = compile(source.replace("星图 \"数学\"", "星图 \"高数\"")).domain!!
        val mathId = a.nodes.first { it.name == "导数的几何意义" }.id
        assertNotEquals(mathId, c.nodes.first { it.name == "导数的几何意义" }.id)
    }

    @Test
    fun snapshot_nodeCopiedWithSourceNote() {
        val d = compile().domain!!
        val snap = d.nodes.first { it.name == "组块化" }
        assertEquals("引用", snap.subject)
        assertEquals("认知地基", snap.category)
        assertTrue(snap.description.contains("引自 思维方法·认知地基"))
        assertEquals("https://b23.tv/mem", snap.customVideoUrl)
        assertEquals("https://b23.tv/x1", d.nodes.first { it.name == "导数的几何意义" }.customVideoUrl)
        assertTrue(d.prereqs.values.flatten().contains(snap.id)) // 前置短名解析到快照
        assertTrue(r_sources(d).contains("思维方法/认知地基/组块化"))
    }

    private fun r_sources(d: StarDomainModel): List<String> {
        val json = StarScript.toLatticeMapJson(compile().let { it.copy(domain = d) }, source)
        val refs = ArrayList<String>()
        val arr = JSONObject(json).getJSONObject("compiler").getJSONArray("refSources")
        for (i in 0 until arr.length()) refs.add(arr.getString(i))
        return refs
    }

    @Test
    fun crossStarMap_prereqByDottedName() {
        val d = compile().domain!!
        val ding = d.nodes.first { it.name == "定语从句" }
        val math = d.nodes.first { it.name == "导数的几何意义" }
        assertEquals(listOf(math.id), d.prereqs[ding.id])
    }

    @Test
    fun duplicateNameInSameStarMap_isError() {
        val src = """
            星域 "X" {
              星图 "A" {
                节点 "同一颗"
                节点 "同一颗"
              }
            }
        """.trimIndent()
        val r = compile(src)
        assertTrue(r.diagnostics.any { it.isError && it.message.contains("必须唯一") })
        assertEquals(1, r.domain!!.nodes.size) // 后者被跳过
    }

    @Test
    fun sameNameInDifferentStarMaps_ok() {
        val src = """
            星域 "X" {
              星图 "A" { 节点 "复习" }
              星图 "B" { 节点 "复习" }
            }
        """.trimIndent()
        val r = compile(src)
        assertTrue(r.diagnostics.none { it.isError })
        assertEquals(2, r.domain!!.nodes.size)
        assertNotEquals(r.domain.nodes[0].id, r.domain.nodes[1].id)
    }

    @Test
    fun missingPrereq_isErrorWithLine() {
        val src = """
            星域 "X" {
              星图 "A" {
                节点 "甲" 前置 "不存在的星"
              }
            }
        """.trimIndent()
        val r = compile(src)
        val bad = r.diagnostics.filter { it.isError && it.message.contains("不存在的星") }
        assertEquals(1, bad.size)
        assertEquals(3, bad.single().line) // 第 3 行的节点
    }

    @Test
    fun cycle_isBrokenWithWarning() {
        val src = """
            星域 "X" {
              星图 "A" {
                节点 "甲" 前置 "乙"
                节点 "乙" 前置 "甲"
              }
            }
        """.trimIndent()
        val r = compile(src)
        val d = r.domain!!
        assertTrue(r.diagnostics.any { !it.isError && it.message.contains("成环") })
        assertTrue(d.prereqs.isEmpty()) // 环上节点的前置被清空
    }

    @Test
    fun catalog_threeLevelNames() {
        val cat = StarScript.catalog(compile().domain!!)
        assertEquals("高二计划", cat.domainName)
        val text = cat.toText()
        assertTrue(text.contains("[数学]"))
        assertTrue(text.contains("函数: 导数的几何意义 | 导数的计算"))
        assertFalse(text.contains("mem-")) // 只含名字，无 id
        val json = JSONObject(StarScript.catalogJson(compile().domain!!))
        assertEquals("高二计划", json.getString("domain"))
    }

    @Test
    fun toLatticeMap_hasCompilerBlock_andRoundTripsThroughParser() {
        val r = compile()
        val json = StarScript.toLatticeMapJson(r, source)
        val root = JSONObject(json)
        assertEquals("lattice-map", root.getString("format"))
        assertEquals(2L, root.getLong("version"))
        assertEquals(1, root.getJSONObject("compiler").getInt("idScheme"))
        assertTrue(root.getJSONObject("compiler").getString("sourceHash").isNotEmpty())
        // 产物结构与现有 JSON 链路兼容：nodes/prereqs 齐全、id 与编译结果一致
        val ids = ArrayList<String>()
        val arr = root.getJSONArray("nodes")
        for (i in 0 until arr.length()) ids.add(arr.getJSONObject(i).getString("id"))
        assertEquals(r.domain!!.nodes.map { it.id }, ids)
        assertEquals(r.domain!!.prereqs.size, root.getJSONObject("prereqs").length())
    }

    @Test
    fun looksLikeScript_detectsDslNotJson() {
        assertTrue(StarScript.looksLikeScript(source))
        assertTrue(StarScript.looksLikeScript("星域 \"X\" { 节点 \"甲\" }"))
        assertFalse(StarScript.looksLikeScript("{\"format\":\"lattice-map\"}"))
        assertFalse(StarScript.looksLikeScript("[]"))
    }

    @Test
    fun normalize_fullWidthAndSpaces() {
        assertEquals("英语 计划 01", StarScript.normalize("英语　计划　０１"))
        assertEquals(StarScript.normalize("A  B"), StarScript.normalize("A B"))
    }

    @Test
    fun emptyFile_reportsError() {
        assertTrue(compile("   ").domain == null)
        assertTrue(compile("   ").diagnostics.any { it.isError })
    }

    @Test
    fun contentFingerprint_tracksContentNotTitle() {
        val base = StarScript.contentFingerprint(sourceDomain)
        // 改名不算内容变化
        assertEquals(base, StarScript.contentFingerprint(sourceDomain.copy(title = "换个名字")))
        // 节点名字变了 → 指纹变
        val renamed = sourceDomain.copy(nodes = sourceDomain.nodes.map { it.copy(name = "组块化（改）") })
        assertNotEquals(base, StarScript.contentFingerprint(renamed))
        // 前置关系变了 → 指纹变
        val edge = sourceDomain.copy(prereqs = mapOf("mem-1" to listOf("x")))
        assertNotEquals(base, StarScript.contentFingerprint(edge))
        // 节点顺序无关（按 id 排序）
        val two = sourceDomain.copy(
            nodes = sourceDomain.nodes + sourceDomain.nodes.first().copy(id = "mem-2", name = "第二颗"),
        )
        assertEquals(
            StarScript.contentFingerprint(two),
            StarScript.contentFingerprint(two.copy(nodes = two.nodes.reversed())),
        )
    }

    @Test
    fun snapshotHashes_recordedAtCompile_andInJson() {
        val r = compile()
        assertTrue(r.diagnostics.none { it.isError })
        assertEquals(StarScript.contentFingerprint(sourceDomain), r.snapshotHashes["思维方法"])
        val compiler = JSONObject(StarScript.toLatticeMapJson(r, source)).getJSONObject("compiler")
        val hashes = compiler.getJSONObject("snapshotHashes")
        assertEquals(StarScript.contentFingerprint(sourceDomain), hashes.getString("思维方法"))
        // 上游星域内容一变，指纹就对不上了
        val changed = sourceDomain.copy(nodes = sourceDomain.nodes.map { it.copy(description = "改过的描述") })
        assertNotEquals(r.snapshotHashes["思维方法"], StarScript.contentFingerprint(changed))
    }
}
