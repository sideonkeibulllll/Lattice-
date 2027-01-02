package com.yiyan.lattice.qa

import com.yiyan.lattice.sync.HttpResponse
import com.yiyan.lattice.sync.MiniHttpServer
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * QA 健壮性测试：同步 HTTP 服务端面对垃圾包 / 恶意头 / 巨型声明包不得崩溃，
 * 且处理后仍能正常服务后续合法请求。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaMiniHttpServerRobustnessTest"
 */
class QaMiniHttpServerRobustnessTest {

    private val port = 18521

    private fun startServer(): MiniHttpServer {
        val s = MiniHttpServer(port) { req ->
            HttpResponse.ok()
        }
        assert(s.start()) { "服务器启动失败（端口 $port 被占用？）" }
        return s
    }

    private fun request(sock: Socket, text: String) {
        val out: OutputStream = sock.getOutputStream()
        out.write(text.toByteArray(StandardCharsets.ISO_8859_1))
        out.flush()
    }

    /** 读到连接 EOF（服务器不回复时读到 -1 会抛连接重置，统一吞掉返回已读字节） */
    private fun readAll(sock: Socket): ByteArray = try {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        val ins = sock.getInputStream()
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            bos.write(buf, 0, n)
        }
        bos.toByteArray()
    } catch (_: Exception) {
        ByteArray(0)
    }

    private fun freshSocket(): Socket = Socket("127.0.0.1", port)

    /** 合法请求：200 + json body */
    @Test
    fun validRequest_ok() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                request(sock, "GET /ping HTTP/1.1\r\nHost: x\r\n\r\n")
                val resp = String(readAll(sock), StandardCharsets.UTF_8)
                assert(resp.contains("200")) { "应返回 200，实际：$resp" }
            }
        } finally { s.stop() }
    }

    /** 垃圾请求行 / 二进制乱码：不回复也不能带崩服务器，后续请求正常 */
    @Test
    fun garbageBytes_serverSurvives() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                request(sock, "\u0000\u0001\u0002 garbage \u00ff\u00fe\r\n\r\n")
                readAll(sock) // 期待无响应直接 EOF
            }
            freshSocket().use { sock ->
                request(sock, "GET /ok HTTP/1.1\r\n\r\n")
                val resp = String(readAll(sock), StandardCharsets.UTF_8)
                assert(resp.contains("200")) { "垃圾包后服务器应仍可用，实际：$resp" }
            }
        } finally { s.stop() }
    }

    /** chunked 传输：直接拒绝（不回复），服务器存活 */
    @Test
    fun chunkedTransfer_rejected_serverSurvives() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                request(sock, "POST /x HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n")
                readAll(sock)
            }
            freshSocket().use { sock ->
                request(sock, "GET /ok HTTP/1.1\r\n\r\n")
                assert(String(readAll(sock), StandardCharsets.UTF_8).contains("200"))
            }
        } finally { s.stop() }
    }

    /** 巨型 Content-Length（64MB）：不再盲分配，直接 413 拒绝且服务器存活 */
    @Test
    fun hugeContentLength_rejected413() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                sock.soTimeout = 20_000
                request(sock, "GET /x HTTP/1.1\r\nContent-Length: 67108864\r\n\r\nshort")
                sock.shutdownOutput()
                val resp = String(readAll(sock), StandardCharsets.UTF_8)
                assert(resp.contains("413")) { "超限声明应立即 413，实际：$resp" }
            }
            freshSocket().use { sock ->
                request(sock, "GET /ok HTTP/1.1\r\n\r\n")
                assert(String(readAll(sock), StandardCharsets.UTF_8).contains("200"))
            }
        } finally { s.stop() }
    }

    /** 中等声明 + 短实际 body：EOF 兜底完成响应（不永久挂起） */
    @Test
    fun moderateContentLength_shortBody_eofStillOk() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                sock.soTimeout = 20_000
                request(sock, "GET /x HTTP/1.1\r\nContent-Length: 1000\r\n\r\n" + "a".repeat(100))
                sock.shutdownOutput()
                val resp = String(readAll(sock), StandardCharsets.UTF_8)
                assert(resp.contains("200")) { "EOF 后应完成响应，实际：$resp" }
            }
        } finally { s.stop() }
    }

    /** 头洪水超上限：431 拒绝且服务器存活 */
    @Test
    fun headerFlood_rejected431_serverSurvives() {
        val s = startServer()
        try {
            freshSocket().use { sock ->
                sock.soTimeout = 20_000
                val sb = StringBuilder("GET /flood HTTP/1.1\r\n")
                repeat(5_000) { sb.append("X-Junk-").append(it).append(": v\r\n") }
                sb.append("\r\n")
                request(sock, sb.toString())
                assert(String(readAll(sock), StandardCharsets.UTF_8).contains("431")) { "应 431 拒绝" }
            }
            freshSocket().use { sock ->
                request(sock, "GET /ok HTTP/1.1\r\n\r\n")
                assert(String(readAll(sock), StandardCharsets.UTF_8).contains("200"))
            }
        } finally { s.stop() }
    }

    /** 慢客户端占住部分工作线程后，其余请求仍正常响应（不再单线程被挂住） */
    @Test
    fun slowClients_doNotBlockOthers() {
        val s = startServer()
        val hangers = ArrayList<Socket>()
        try {
            // 两个只发半截请求头的连接：把 readLine 挂到超时（约 10s）
            repeat(2) {
                val sock = freshSocket()
                sock.soTimeout = 20_000
                sock.getOutputStream().apply {
                    write("GET /hang$it HTTP/1.1\r\nX-Partial: ".toByteArray(StandardCharsets.ISO_8859_1))
                    flush()
                }
                hangers.add(sock)
            }
            freshSocket().use { sock ->
                sock.soTimeout = 5_000
                request(sock, "GET /ok HTTP/1.1\r\n\r\n")
                val resp = String(readAll(sock), StandardCharsets.UTF_8)
                assert(resp.contains("200")) { "慢客户端占线时合法请求应在 5s 内得到响应，实际：$resp" }
            }
        } finally {
            hangers.forEach { runCatching { it.close() } }
            s.stop()
        }
    }

    /** 300 连发合法请求：单线程顺序处理全部成功 */
    @Test
    fun burst300_allOk() {
        val s = startServer()
        try {
            repeat(300) { i ->
                freshSocket().use { sock ->
                    sock.soTimeout = 10_000
                    request(sock, "GET /b$i HTTP/1.1\r\n\r\n")
                    val resp = String(readAll(sock), StandardCharsets.UTF_8)
                    assert(resp.contains("200")) { "第 $i 个请求失败：$resp" }
                }
            }
        } finally { s.stop() }
    }
}
