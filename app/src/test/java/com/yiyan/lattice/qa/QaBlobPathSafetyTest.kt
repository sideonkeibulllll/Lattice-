package com.yiyan.lattice.qa

import com.yiyan.lattice.sync.SyncRepo
import org.junit.Test

/**
 * QA 回归测试：配图文件名路径穿越防护（SyncRepo 私有校验逻辑）。
 * 用反射 Unsafe 绕过构造函数拿实例（这些纯函数不依赖 ctx，JVM 测试没有 Android Context）。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaBlobPathSafetyTest"
 */
class QaBlobPathSafetyTest {

    private val repo: SyncRepo = try {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val f = unsafeClass.getDeclaredField("theUnsafe")
        f.isAccessible = true
        val unsafe = f.get(null)
        unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, SyncRepo::class.java) as SyncRepo
    } catch (t: Throwable) {
        throw AssertionError("无法创建无 Context 的 SyncRepo 实例（JVM 版本变化？）", t)
    }

    private fun safeName(name: String): Boolean {
        val m = SyncRepo::class.java.getDeclaredMethod("isSafeBlobName", String::class.java)
        m.isAccessible = true
        return m.invoke(repo, name) as Boolean
    }

    private fun validPath(ns: String, name: String): Boolean {
        val m = SyncRepo::class.java.getDeclaredMethod("validBlobPath", String::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(repo, ns, name) as Boolean
    }

    /** 文件名黑名单：路径分隔符、..、NUL、超长 */
    @Test
    fun blobName_blocksTraversal() {
        listOf(
            "../evil.jpg",
            "..\\evil.jpg",
            "a/b.jpg",
            "a\\b.jpg",
            "..",
            "../..",
            "x\u0000.jpg",
            "....jpg",           // 含 .. 序列
            "a..\\..b",
            "img/../../files/backup/data.json",
            "img\\..\\..\\data.json",
            "img\\..\\..\\data.json",
        ).forEach { assert(!safeName(it)) { "应拒绝：$it" } }

        assert(!safeName("j".repeat(181))) { "181 字符应拒绝" }
    }

    /** 合法名字：中文、空格、点、长名 180 以内 */
    @Test
    fun blobName_allowsChineseAndSpaces() {
        listOf(
            "abc123_x.jpg",
            "节点_配图 1.png",
            "v1.2.webp",
            "中文名.gif",
            "j".repeat(180),
            "mem-001_ab12cd34.jpg",
        ).forEach { assert(safeName(it)) { "应允许：$it" } }
    }

    /** ns 白名单：字母数字._-，拒绝路径与空格 */
    @Test
    fun nsRegex_blocksTraversal() {
        listOf(
            "builtin" to true,
            "memory-palace" to true,
            "taoge.free_169" to true,
            "../builtin" to false,
            "ns with space" to false,
            "" to false,
            "ns\\evil" to false,
            "中文" to false,
        ).forEach { (ns, ok) ->
            assert(validPath(ns, "a.jpg") == ok) { "ns=$ns 应为 $ok" }
        }
        // 无论 ns 多合法，坏名字都拒绝
        assert(!validPath("builtin", "../x.jpg"))
    }
}
