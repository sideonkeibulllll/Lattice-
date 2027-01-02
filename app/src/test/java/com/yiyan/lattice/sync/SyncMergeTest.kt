package com.yiyan.lattice.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertTrue
import org.junit.Test

/** 合并 / 差异 / 配图计划的纯逻辑单测（不依赖 Android 环境） */
class SyncMergeTest {

    private fun cell(
        category: SyncCategory,
        section: String,
        key: String,
        at: Long,
        by: String,
        payload: JSONObject,
        canBoth: Boolean = false,
        title: String = key,
        desc: String = key,
    ) = SyncCell(category, section, key, title, desc, Stamp(at, by), payload, canBoth)

    private fun stateOf(vararg cells: SyncCell) = SyncState(cells.associateBy { it.id })

    private fun litPayload(note: String, images: List<String> = emptyList()): JSONObject = JSONObject().apply {
        put("state", "lit")
        put("note", note)
        put("images", JSONArray(images))
    }

    private fun fogPayload(): JSONObject = JSONObject().apply { put("state", "fogged") }

    private fun imagesOf(cell: SyncCell): List<String> {
        val out = ArrayList<String>()
        val arr = cell.payload.optJSONArray("images") ?: return out
        for (i in 0 until arr.length()) out.add(arr.optString(i))
        return out
    }

    @Test
    fun singleSidedCellsUnion() {
        val local = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("本机笔记"))
        )
        val remote = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:y", 200, "b", fogPayload())
        )
        val merged = SyncMerge.merge(local, remote)
        assertEquals(setOf("progress|builtin|node:x", "progress|builtin|node:y"), merged.cells.keys)
        assertEquals("lit", merged.cells["progress|builtin|node:x"]?.payload?.optString("state"))
        assertEquals("fogged", merged.cells["progress|builtin|node:y"]?.payload?.optString("state"))
    }

    @Test
    fun newerStampWinsAndSameStampBreaksTieByDevice() {
        val local = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 200, "a", litPayload("本机")))
        val remote = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "b", litPayload("对方")))
        val merged = SyncMerge.merge(local, remote)
        assertEquals("本机", merged.cells.values.single().payload.optString("note"))

        // 同一毫秒：设备 id 字典序大者胜（结果确定，双方一致）
        val l2 = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 150, "devA", litPayload("A")))
        val r2 = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 150, "devB", litPayload("B")))
        assertEquals("B", SyncMerge.merge(l2, r2).cells.values.single().payload.optString("note"))
        assertEquals("B", SyncMerge.merge(r2, l2).cells.values.single().payload.optString("note"))
    }

    @Test
    fun manualChoiceOverridesNewerAndDominatesAfterwards() {
        val local = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("旧的但我想留")))
        val remote = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 200, "b", litPayload("较新的对方")))

        // 默认较新者
        val def = SyncMerge.merge(local, remote)
        assertEquals("较新的对方", def.cells.values.single().payload.optString("note"))

        // 手动选本机：时间戳要压过两边，否则下次同步会被对方"较新"重新覆盖
        val chosen = SyncMerge.merge(local, remote, mapOf("progress|builtin|node:x" to MergeChoice.LOCAL))
        val c = chosen.cells.values.single()
        assertEquals("旧的但我想留", c.payload.optString("note"))
        assertTrue(c.stamp.at > 200)
        // 再和原来的对方合并一次，结果保持本机选择
        val again = SyncMerge.merge(chosen, remote)
        assertEquals("旧的但我想留", again.cells.values.single().payload.optString("note"))
        // 和原来的本机合并一次（在另一台手机上落地后回传），内容不变
        val back = SyncMerge.merge(local, chosen)
        assertEquals("旧的但我想留", back.cells.values.single().payload.optString("note"))
    }

    @Test
    fun mergeImagesBothChoiceUnionsAndConverges() {
        val local = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("旧笔记", listOf("x_1.jpg")), canBoth = true)
        )
        val remote = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:x", 200, "b", litPayload("新笔记", listOf("x_2.jpg")), canBoth = true)
        )
        val merged = SyncMerge.merge(local, remote, mapOf("progress|builtin|node:x" to MergeChoice.BOTH))
        val c = merged.cells.values.single()
        assertEquals("新笔记", c.payload.optString("note"))
        assertEquals(setOf("x_2.jpg", "x_1.jpg"), imagesOf(c).toSet())
        assertTrue(c.stamp.at > 200)
        // 两边都拿到合并结果后再次同步，不再变化
        val stable = SyncMerge.merge(merged, merged)
        assertTrue(SyncMerge.sameState(merged, stable))
        // 之后和旧的本机再合并，合并结果仍然胜出
        val vsLocal = SyncMerge.merge(local, merged)
        assertEquals(setOf("x_2.jpg", "x_1.jpg"), imagesOf(vsLocal.cells.values.single()).toSet())
    }

    @Test
    fun bothNotPossibleWhenOnlyOneSideLitOrImagesEqual() {
        val local = stateOf(cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("l", listOf("x_1.jpg")), canBoth = true))
        val litFog = cell(SyncCategory.PROGRESS, "builtin", "node:x", 300, "b", fogPayload(), canBoth = false)
        assertFalse(SyncMerge.canMergeImages(local.cells.values.single(), litFog))
        // 配图相同、笔记不同：不支持合并配图（选 BOTH 回退成较新）
        val sameImg = cell(SyncCategory.PROGRESS, "builtin", "node:x", 200, "b", litPayload("新笔记", listOf("x_1.jpg")), canBoth = true)
        assertFalse(SyncMerge.canMergeImages(local.cells.values.single(), sameImg))
        val r = SyncMerge.merge(local, stateOf(sameImg), mapOf("progress|builtin|node:x" to MergeChoice.BOTH))
        assertEquals("新笔记", r.cells.values.single().payload.optString("note"))
    }

    @Test
    fun diffGroupsByCategoryAndCounts() {
        val local = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:a", 100, "a", litPayload("本机独有")),
            cell(SyncCategory.PROGRESS, "builtin", "node:same", 100, "a", litPayload("一样")),
            cell(SyncCategory.PROGRESS, "builtin", "node:c", 100, "a", litPayload("旧")),
            cell(SyncCategory.TASKS, "node", "t1", 100, "a", JSONObject().put("title", "任务1")),
        )
        val remote = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:b", 100, "b", litPayload("对方独有")),
            cell(SyncCategory.PROGRESS, "builtin", "node:same", 200, "b", litPayload("一样")),
            cell(SyncCategory.PROGRESS, "builtin", "node:c", 200, "b", litPayload("新")),
            cell(SyncCategory.TASKS, "node", "t2", 100, "b", JSONObject().put("title", "任务2")),
        )

        val progressOnly = SyncMerge.diff(local, remote, setOf(SyncCategory.PROGRESS))
        assertEquals(1, progressOnly.groups.size)
        val g = progressOnly.groups.single()
        assertEquals(SyncCategory.PROGRESS, g.category)
        assertEquals(1, g.items.count { it.kind == DiffKind.LOCAL_ONLY })
        assertEquals(1, g.items.count { it.kind == DiffKind.REMOTE_ONLY })
        assertEquals(1, g.items.count { it.kind == DiffKind.CONFLICT })
        assertEquals(1, progressOnly.sameCount)

        val both = SyncMerge.diff(local, remote, setOf(SyncCategory.PROGRESS, SyncCategory.TASKS))
        assertEquals(2, both.groups.size)
        assertEquals(1, both.groups.first { it.category == SyncCategory.TASKS }.items.count { it.kind == DiffKind.LOCAL_ONLY })
        assertEquals(1, both.groups.first { it.category == SyncCategory.TASKS }.items.count { it.kind == DiffKind.REMOTE_ONLY })
    }

    @Test
    fun referencedImagesRespectCategoryGating() {
        val state = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("n", listOf("x_1.jpg")), canBoth = true),
            cell(SyncCategory.CUSTOM, "custom_abc", "node:y", 100, "a", litPayload("n", listOf("y_1.jpg")), canBoth = true),
            cell(SyncCategory.CUSTOM, "map", "m1", 100, "a", JSONObject().put("title", "图")),
            cell(SyncCategory.CUSTOM, "lib", "l1", 100, "a", JSONObject().put("node", JSONObject())),
        )
        assertTrue(SyncMerge.referencedImages(state, setOf(SyncCategory.PROGRESS)).isEmpty())
        assertEquals(
            mapOf("builtin" to setOf("x_1.jpg")),
            SyncMerge.referencedImages(state, setOf(SyncCategory.PROGRESS, SyncCategory.IMAGES)),
        )
        assertEquals(
            mapOf("custom_abc" to setOf("y_1.jpg")),
            SyncMerge.referencedImages(state, setOf(SyncCategory.CUSTOM)),
        )
        val all = SyncMerge.referencedImages(state, setOf(SyncCategory.PROGRESS, SyncCategory.IMAGES, SyncCategory.CUSTOM))
        assertEquals(setOf("builtin", "custom_abc"), all.keys)
    }

    @Test
    fun planImagesComputesDownloadAndUpload() {
        val merged = stateOf(
            cell(SyncCategory.PROGRESS, "builtin", "node:x", 100, "a", litPayload("n", listOf("have_both.jpg", "only_host.jpg")), canBoth = true),
            cell(SyncCategory.CUSTOM, "custom_abc", "node:y", 100, "a", litPayload("n", listOf("only_local.jpg")), canBoth = true),
        )
        val localBlobs = mapOf("builtin" to mapOf("have_both.jpg" to 10L, "only_local_x.jpg" to 1L), "custom_abc" to mapOf("only_local.jpg" to 30L))
        val hostBlobs = mapOf("builtin" to mapOf("have_both.jpg" to 10L, "only_host.jpg" to 20L))

        val img = SyncMerge.planImages(
            merged,
            setOf(SyncCategory.PROGRESS, SyncCategory.IMAGES, SyncCategory.CUSTOM),
            localBlobs,
            hostBlobs,
        )
        assertEquals(listOf(BlobToMove("builtin", "only_host.jpg", 20L)), img.toDownload)
        assertEquals(listOf(BlobToMove("custom_abc", "only_local.jpg", 30L)), img.toUpload)
        assertEquals(20L, img.downloadBytes)
        assertEquals(30L, img.uploadBytes)

        // 不选配图类别：内置配图不参与；自定义仍包含自己的配图
        val noBuiltinImg = SyncMerge.planImages(merged, setOf(SyncCategory.PROGRESS, SyncCategory.CUSTOM), localBlobs, hostBlobs)
        assertTrue(noBuiltinImg.toDownload.isEmpty())
        assertEquals(listOf(BlobToMove("custom_abc", "only_local.jpg", 30L)), noBuiltinImg.toUpload)
    }

    @Test
    fun sameStateComparesStampsAndPayloads() {
        val a = stateOf(cell(SyncCategory.PLAN, "subject", "数学", 100, "a", JSONObject().put("phase", 3)))
        val same = stateOf(cell(SyncCategory.PLAN, "subject", "数学", 100, "a", JSONObject().put("phase", 3)))
        val newer = stateOf(cell(SyncCategory.PLAN, "subject", "数学", 101, "b", JSONObject().put("phase", 4)))
        assertTrue(SyncMerge.sameState(a, same))
        assertFalse(SyncMerge.sameState(a, newer))
        val m = SyncMerge.merge(a, newer)
        assertEquals(4, m.cells.values.single().payload.optInt("phase"))
    }
}
