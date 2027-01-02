package com.yiyan.lattice.qa

import com.yiyan.lattice.data.ProgressStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA 回归：配图文件名安全校验（M1 修复的双层防御之一）。
 * 同步来的文件名必须过这关才能进 NodeRecord / deleteImage / imageFile。
 */
class QaImageNameSafetyTest {

    @Test
    fun normalNames_pass() {
        listOf(
            "node1_ab12cd34.jpg",
            "abc.png",
            "图片 中文名.webp",
            "x.gif",
            "a.b.c.heic",
            "0123456789".repeat(17) + "0.jpg", // 恰好 180 字符
        ).forEach { assertTrue("应放行：$it", ProgressStore.isSafeImageName(it)) }
    }

    @Test
    fun traversal_blocked() {
        listOf(
            "../evil.jpg",
            "..\\evil.jpg",
            "a/b.jpg",
            "a\\b.jpg",
            "..",
            "../..",
            "img/../../data.json",
            "img\\..\\..\\data.json",
            "....jpg",
        ).forEach { assertFalse("应拒绝穿越：$it", ProgressStore.isSafeImageName(it)) }
    }

    @Test
    fun nulAndEmptyAndTooLong_blocked() {
        assertFalse(ProgressStore.isSafeImageName("x\u0000.jpg"))
        assertFalse(ProgressStore.isSafeImageName(""))
        assertFalse(ProgressStore.isSafeImageName("j".repeat(181)))
    }
}
