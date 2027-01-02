package com.yiyan.lattice.qa

import com.yiyan.lattice.data.KnowledgeNode
import com.yiyan.lattice.data.StarDomainModel
import com.yiyan.lattice.data.StarDomainOps
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * QA 回归：星域内多星图的结构操作与进度迁移（纯逻辑 StarDomainOps）。
 * 名词：星域 = 包；星图 = 包内的 subject 分区；组 = category。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaStarDomainOpsTest"
 */
class QaStarDomainOpsTest {

    private fun n(id: String, subject: String, category: String = "g1") = KnowledgeNode(
        id = id, subject = subject, category = category, name = "N$id", level = "", tier = "", book = "",
        chapter = "", section = 0, bvid = "", page = 1, part = "",
    )

    private fun domain(vararg nodes: KnowledgeNode, prereqs: Map<String, List<String>> = emptyMap()) =
        StarDomainModel("D", nodes.toList(), prereqs)

    @Test
    fun append_addsNewStarMapBehindExisting() {
        val target = domain(n("a1", "A"), n("a2", "A"), prereqs = mapOf("a2" to listOf("a1")))
        val incoming = domain(n("b1", "B"), n("b2", "B"), prereqs = mapOf("b2" to listOf("b1", "a1")))
        val out = StarDomainOps.append(target, incoming)
        assertEquals(listOf("A", "B"), StarDomainOps.subjectsOf(out.model.nodes))
        assertEquals(listOf("a1", "a2", "b1", "b2"), out.model.nodes.map { it.id })
        assertEquals(setOf("b1", "b2"), out.addedNodeIds)
        assertTrue(out.updatedNodeIds.isEmpty())
        // 跨星图前置 b2 <- a1 保留
        assertEquals(listOf("b1", "a1"), out.model.prereqs["b2"])
        assertEquals(2, out.addedEdgeCount) // b2<-b1、b2<-a1；原有的 a2<-a1 不计
        assertEquals("D", out.model.title)
    }

    @Test
    fun append_updatesSameIdSameStarMap() {
        val target = domain(n("a1", "A"))
        val incoming = domain(n("a1", "A").copy(name = "renamed"))
        val out = StarDomainOps.append(target, incoming)
        assertEquals(1, out.model.nodes.size)
        assertEquals("renamed", out.model.nodes.single().name)
        assertEquals(setOf("a1"), out.updatedNodeIds)
        assertTrue(out.addedNodeIds.isEmpty())
    }

    @Test
    fun append_rejectsIdOwnedByAnotherStarMap() {
        val target = domain(n("x", "A"))
        val incoming = domain(n("x", "B"))
        try {
            StarDomainOps.append(target, incoming)
            fail("应报 id 冲突")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("星图"))
        }
    }

    @Test
    fun append_neverRemovesExistingNodes() {
        val target = domain(n("a1", "A"), n("a2", "A"))
        val incoming = domain(n("a1", "A").copy(name = "new"))
        val out = StarDomainOps.append(target, incoming)
        assertEquals(2, out.model.nodes.size)
        assertEquals("new", out.model.nodes.first { it.id == "a1" }.name)
    }

    @Test
    fun renameStarMap_remapsGroupKeysOnlyForThatStarMap() {
        val d = domain(n("a1", "A", "c1"), n("a2", "A", "c2"), n("b1", "B", "c1"))
        val out = StarDomainOps.renameStarMap(d, "A", "A2")
        assertEquals(listOf("A2", "B"), StarDomainOps.subjectsOf(out.model.nodes))
        assertEquals(mapOf("A|c1" to "A2|c1", "A|c2" to "A2|c2"), out.groupRenames)
        assertEquals("A|c1", d.nodes[0].groupKey) // 原模型不被改写
    }

    @Test
    fun renameStarMap_rejectsDuplicateAndBlank() {
        val d = domain(n("a1", "A"), n("b1", "B"))
        try { StarDomainOps.renameStarMap(d, "A", "B"); fail("应拒绝重名") } catch (_: IllegalArgumentException) {}
        try { StarDomainOps.renameStarMap(d, "A", "  "); fail("应拒绝空名") } catch (_: IllegalArgumentException) {}
        try { StarDomainOps.renameStarMap(d, "A", "A"); fail("应拒绝同名") } catch (_: IllegalArgumentException) {}
    }

    @Test
    fun deleteStarMap_removesNodesEdgesAndReportsGroups() {
        val d = domain(
            n("a1", "A", "ca"), n("a2", "A", "ca"), n("b1", "B", "cb"),
            prereqs = mapOf("a2" to listOf("a1"), "b1" to listOf("a1")),
        )
        val out = StarDomainOps.deleteStarMap(d, "A")
        assertEquals(listOf("b1"), out.model.nodes.map { it.id })
        assertNull(out.model.prereqs["b1"]) // 端点没了，边被剪掉
        assertEquals(setOf("a1", "a2"), out.removedNodeIds)
        assertEquals(setOf("A|ca"), out.removedGroupKeys)
    }

    @Test
    fun deleteStarMap_refusesLastStarMap() {
        val d = domain(n("a1", "A"))
        try { StarDomainOps.deleteStarMap(d, "A"); fail("应拒绝删最后一张") } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("至少"))
        }
    }

    @Test
    fun extractStarMap_movesEdgesWithinStarMapOnly() {
        val d = domain(
            n("a1", "A"), n("b1", "B"), n("b2", "B"),
            prereqs = mapOf("b2" to listOf("b1", "a1")),
        )
        val (src, part) = StarDomainOps.extractStarMap(d, "B", " 新星域 ")
        assertEquals("新星域", part.title)
        assertEquals(listOf("b1", "b2"), part.nodes.map { it.id })
        assertEquals(listOf("b1"), part.prereqs["b2"]) // 指向 a1 的边不带走
        assertEquals(listOf("a1"), src.model.nodes.map { it.id })
        assertEquals(setOf("b1", "b2"), src.removedNodeIds)
    }

    @Test
    fun extractStarMap_blankTitleFallsBackToStarMapName() {
        val (_, part) = StarDomainOps.extractStarMap(domain(n("a1", "A"), n("b1", "B")), "B", "   ")
        assertEquals("B", part.title)
    }

    @Test
    fun reorderStarMaps_followsGivenOrderAndKeepsNodesStable() {
        val d = domain(n("a1", "A"), n("b1", "B"), n("a2", "A"), n("c1", "C"))
        val out = StarDomainOps.reorderStarMaps(d, listOf("C", "B"))
        assertEquals(listOf("C", "B", "A"), StarDomainOps.subjectsOf(out.nodes))
        assertEquals(listOf("c1", "b1", "a1", "a2"), out.nodes.map { it.id })
    }

    @Test
    fun groupKeyMapByNode_alignsOnNodeId() {
        val old = listOf(n("p-001", "计划", "S1"), n("p-002", "计划", "S2"), n("gone", "计划", "S3"))
        val new = listOf(n("p-001", "涛哥169", "S1"), n("p-002", "涛哥169", "S2"))
        assertEquals(mapOf("计划|S1" to "涛哥169|S1", "计划|S2" to "涛哥169|S2"), StarDomainOps.groupKeyMapByNode(old, new))
    }

    /* ------------------------- 进度数据迁移 ------------------------- */

    private fun progress(
        records: Map<String, Pair<Long, String>> = emptyMap(), // id -> (litAt, note)
        fogged: Set<String> = emptySet(),
        groupDiag: Map<String, String> = emptyMap(),
        metaAt: Map<String, Long> = emptyMap(),
        groupAt: Map<String, Long> = emptyMap(),
    ): String {
        val root = JSONObject()
        val rec = JSONObject()
        records.forEach { (id, v) ->
            rec.put(id, JSONObject().apply { put("note", v.second); put("litAt", v.first); put("dueAt", 0L); put("intervalDays", 1); put("reviews", 0); put("imageFiles", org.json.JSONArray()) })
        }
        root.put("records", rec)
        root.put("fogged", org.json.JSONArray(fogged.toList()))
        val gd = JSONObject(); groupDiag.forEach { (k, v) -> gd.put(k, v) }; root.put("groupDiag", gd)
        val nm = JSONObject()
        (records.keys + fogged).forEach { id ->
            nm.put(id, JSONObject().apply {
                put("state", if (id in records) "lit" else "fogged")
                put("at", metaAt[id] ?: records[id]?.first ?: 0L); put("by", "dev")
            })
        }
        root.put("nodeMeta", nm)
        val dm = JSONObject(); groupAt.forEach { (k, v) -> dm.put(k, JSONObject().apply { put("at", v); put("by", "dev") }) }
        root.put("diagMeta", dm)
        return root.toString()
    }

    @Test
    fun progressMerge_attachesProgressByNodeIdIntoEmptyTarget() {
        val source = progress(records = mapOf("m-1" to (100L to "note1")), fogged = setOf("m-2"), groupDiag = mapOf("计划|S1" to "fog"))
        val r = StarDomainOps.progressMerge(null, source, { true }, { true }, { if (it == "计划|S1") "涛哥169|S1" else it })
        val t = JSONObject(r.raw)
        assertEquals("note1", t.getJSONObject("records").getJSONObject("m-1").getString("note"))
        assertEquals(1, t.getJSONArray("fogged").length())
        assertEquals("fog", t.getJSONObject("groupDiag").getString("涛哥169|S1"))
        assertEquals(2, r.movedNodes)
        assertEquals(1, r.movedGroups)
    }

    @Test
    fun progressMerge_lastWriteWinsPerCell() {
        val target = progress(records = mapOf("x" to (500L to "newer")))
        val source = progress(records = mapOf("x" to (100L to "older")), fogged = setOf("y"))
        val t = JSONObject(StarDomainOps.progressMerge(target, source, { true }, { true }, { it }).raw)
        assertEquals("newer", t.getJSONObject("records").getJSONObject("x").getString("note")) // 旧的不覆盖新的
        assertTrue(t.getJSONArray("fogged").toString().contains("y")) // target 没有的格子接回来
    }

    @Test
    fun progressMerge_respectsAcceptFiltersAndClearTombstones() {
        val target = progress(records = mapOf("a" to (10L to "A"), "b" to (10L to "B")))
        val cleared = JSONObject(progress(records = emptyMap())).apply {
            getJSONObject("nodeMeta").put("a", JSONObject().apply { put("state", "none"); put("at", 999L); put("by", "d") })
        }.toString()
        val r = StarDomainOps.progressMerge(target, cleared, { it == "a" }, { false }, { it })
        val t = JSONObject(r.raw)
        assertFalse(t.getJSONObject("records").has("a")) // 墓碑更新 → 清掉
        assertTrue(t.getJSONObject("records").has("b"))   // 不在接收范围 → 不动
        assertEquals("none", t.getJSONObject("nodeMeta").getJSONObject("a").getString("state"))
    }

    @Test
    fun progressMerge_sourceEmpty_returnsTargetUntouched() {
        val target = progress(records = mapOf("x" to (1L to "n")))
        val r = StarDomainOps.progressMerge(target, null, { true }, { true }, { it })
        assertEquals(0, r.movedNodes)
        assertEquals("n", JSONObject(r.raw).getJSONObject("records").getJSONObject("x").getString("note"))
    }

    @Test
    fun progressRemove_deletesAndLeavesTombstones() {
        val raw = progress(records = mapOf("a" to (10L to "A")), fogged = setOf("b"), groupDiag = mapOf("A|c" to "lit"))
        val out = JSONObject(StarDomainOps.progressRemove(raw, setOf("a", "b", "zzz"), setOf("A|c"), 777L, "me")!!)
        val rec = out.getJSONObject("records")
        assertFalse(rec.has("a"))
        assertEquals(0, out.getJSONArray("fogged").length())
        assertFalse(out.getJSONObject("groupDiag").has("A|c"))
        val nm = out.getJSONObject("nodeMeta")
        assertEquals("none", nm.getJSONObject("a").getString("state"))
        assertEquals("none", nm.getJSONObject("b").getString("state"))
        assertFalse(nm.has("zzz")) // 从没进步度的节点不留墓碑
        assertEquals(777L, out.getJSONObject("diagMeta").getJSONObject("A|c").getLong("at"))
        assertNull(StarDomainOps.progressRemove(null, setOf("a"), emptySet(), 1L, "x"))
    }

    @Test
    fun progressRenameGroups_movesDiagAndTombstonesOldKey() {
        val raw = progress(groupDiag = mapOf("计划|S1" to "fog"), groupAt = mapOf("计划|S1" to 50L))
        val out = JSONObject(StarDomainOps.progressRenameGroups(raw, mapOf("计划|S1" to "涛哥169|S1"), 900L, "me")!!)
        val gd = out.getJSONObject("groupDiag")
        val dm = out.getJSONObject("diagMeta")
        assertFalse(gd.has("计划|S1"))
        assertEquals("fog", gd.getString("涛哥169|S1"))
        assertEquals(900L, dm.getJSONObject("计划|S1").getLong("at"))
        assertEquals(50L, dm.getJSONObject("涛哥169|S1").getLong("at"))
        assertNull(StarDomainOps.progressRenameGroups(null, mapOf("a" to "b"), 1L, "x"))
    }

    @Test
    fun matchDeletedPresetSubject_exactNameWins() {
        val preset = domain(n("a1", "思维宫殿"), n("b1", "涛哥169"), n("b2", "涛哥169"))
        assertEquals("涛哥169", StarDomainOps.matchDeletedPresetSubject(preset, "涛哥169", setOf("b1", "b2")))
    }

    @Test
    fun matchDeletedPresetSubject_fallsBackToNodeIdOverlapForRenamedStar() {
        val preset = domain(n("a1", "思维宫殿"), n("b1", "涛哥169"), n("b2", "涛哥169"))
        // 删掉的星图改过名：按被删节点 id 的交集找回预置里对应的星图名
        assertEquals("涛哥169", StarDomainOps.matchDeletedPresetSubject(preset, "我的涛哥", setOf("b1", "b2")))
        assertEquals("思维宫殿", StarDomainOps.matchDeletedPresetSubject(preset, "改名了", setOf("a1")))
    }

    @Test
    fun matchDeletedPresetSubject_returnsNullWhenNotInPreset() {
        val preset = domain(n("a1", "思维宫殿"), n("b1", "涛哥169"))
        assertNull(StarDomainOps.matchDeletedPresetSubject(preset, "自建星图", setOf("x9")))
        assertNull(StarDomainOps.matchDeletedPresetSubject(preset, "自建星图", emptySet()))
        assertNull(StarDomainOps.matchDeletedPresetSubject(domain(), "任意", setOf("a1")))
    }

    @Test
    fun imageFilesOf_collectsOnlyRequestedNodes() {
        val raw = JSONObject(progress(records = mapOf("a" to (1L to "A"))).let { s ->
            JSONObject(s).apply {
                getJSONObject("records").getJSONObject("a").put("imageFiles", org.json.JSONArray(listOf("a_x.jpg", "")))
                getJSONObject("records").put("b", getJSONObject("records").getJSONObject("a"))
            }.toString()
        }).toString()
        assertEquals(listOf("a_x.jpg"), StarDomainOps.imageFilesOf(raw, setOf("a")))
        assertTrue(StarDomainOps.imageFilesOf(null, setOf("a")).isEmpty())
    }
}
