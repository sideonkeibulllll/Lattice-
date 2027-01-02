package com.yiyan.lattice.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** 轻量 HTTP 服务端/客户端与状态 JSON 编解码的 JVM 单测（本机回环，不依赖 Android） */
class SyncHttpTest {

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun httpRoundTrip() {
        val store = ConcurrentHashMap<String, ByteArray>()
        val port = freePort()
        val server = MiniHttpServer(port) { req ->
            when {
                req.method == "GET" && req.path == "/ping" ->
                    HttpResponse.ok(JSONObject().put("ok", true).put("name", "测试主机"))
                req.method == "POST" && req.path == "/echo" -> {
                    val o = JSONObject(String(req.body, Charsets.UTF_8))
                    HttpResponse.ok(JSONObject().put("ok", true).put("got", o.optString("msg")))
                }
                req.method == "PUT" && req.path == "/blob" -> {
                    val name = req.query["name"].orEmpty()
                    if (name.isBlank() || req.body.isEmpty()) {
                        HttpResponse.error(400, "缺少参数")
                    } else {
                        store[name] = req.body
                        HttpResponse.ok()
                    }
                }
                req.method == "GET" && req.path == "/blob" -> {
                    val b = store[req.query["name"].orEmpty()]
                    if (b == null) HttpResponse.error(404, "没有这张图")
                    else HttpResponse(200, b, "application/octet-stream")
                }
                else -> HttpResponse.error(404, "no route")
            }
        }
        assertTrue(server.start())
        try {
            val base = "http://127.0.0.1:$port"
            val ping = SyncHttp.getJson("$base/ping")
            assertEquals("测试主机", ping.optString("name"))

            val echo = SyncHttp.postJson("$base/echo", JSONObject().put("msg", "你好喵"))
            assertEquals("你好喵", echo.optString("got"))

            val bytes = ByteArray(70000) { (it % 251).toByte() }
            SyncHttp.putBytes("$base/blob?name=${SyncHttp.enc("图 片.bin")}", bytes)
            val down = SyncHttp.getBytes("$base/blob?name=${SyncHttp.enc("图 片.bin")}")
            assertArrayEquals(bytes, down)

            try {
                SyncHttp.getJson("$base/missing")
                fail("应该抛出 SyncException")
            } catch (e: SyncException) {
                assertEquals("no route", e.message)
            }
            try {
                SyncHttp.getJson("$base/blob?name=absent")
                fail("应该抛出 SyncException")
            } catch (e: SyncException) {
                assertEquals("没有这张图", e.message)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun stateJsonRoundTrip() {
        val payload = JSONObject().apply {
            put("state", "lit")
            put("note", "一句话\n换行")
            put("images", JSONArray(listOf("math-001_abcd1234.jpg", "math-001_efgh5678.png")))
        }
        val state = SyncState(
            mapOf(
                "progress|builtin|node:math-001" to SyncCell(
                    SyncCategory.PROGRESS, "builtin", "node:math-001", "函数", "已点亮",
                    Stamp(1700000000000L, "dev-a"), payload, canBoth = true,
                ),
                "tasks|anchor|a1" to SyncCell(
                    SyncCategory.TASKS, "anchor", "a1", "锚点", "视频锚点",
                    Stamp(1700000000001L, "dev-b"), JSONObject().put("deleted", true),
                ),
            )
        )
        val restored = SyncState.fromJson(state.toJson())
        assertEquals(state.cells.keys, restored.cells.keys)
        val a = restored.cells["progress|builtin|node:math-001"]!!
        val b = state.cells["progress|builtin|node:math-001"]!!
        assertEquals(b.stamp, a.stamp)
        assertEquals(b.payload.toString(), a.payload.toString())
        assertEquals(b.title, a.title)
        assertEquals(b.desc, a.desc)
        assertEquals(true, a.canBoth)
        val tomb = restored.cells["tasks|anchor|a1"]!!
        assertEquals("dev-b", tomb.stamp.by)
        assertTrue(tomb.payload.optBoolean("deleted"))
        // 非法类别被忽略而不是崩溃
        val bad = JSONObject().put("v", 1).put("cells", JSONArray().put(JSONObject().put("c", "nope").put("k", "x")))
        assertTrue(SyncState.fromJson(bad).cells.isEmpty())
    }
}
