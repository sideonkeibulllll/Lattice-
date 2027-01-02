package com.yiyan.lattice.sync

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors

class SyncException(message: String) : Exception(message)

data class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
)

data class HttpResponse(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "application/json; charset=utf-8",
) {
    companion object {
        fun json(status: Int, obj: JSONObject): HttpResponse =
            HttpResponse(status, obj.toString().toByteArray(Charsets.UTF_8))

        fun ok(obj: JSONObject = JSONObject().apply { put("ok", true) }): HttpResponse = json(200, obj)

        fun error(status: Int, message: String): HttpResponse =
            json(status, JSONObject().apply { put("ok", false); put("error", message) })
    }
}

/** 极简 HTTP/1.1 局域网服务端：小线程池并发处理（慢客户端不再阻塞整个服务），不引第三方库 */
class MiniHttpServer(
    private val port: Int,
    private val handler: (HttpRequest) -> HttpResponse,
) {
    companion object {
        /** 请求体上限（32MB，覆盖大图传输）；声明超过直接 413 拒绝，不做任何大块内存分配 */
        private const val MAX_BODY_BYTES = 32L * 1024 * 1024

        /** 请求头数量上限（头洪水防御） */
        private const val MAX_HEADERS = 100

        private const val SOCKET_TIMEOUT_MS = 10_000
    }

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null
    private val pool = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "lattice-sync-worker").apply { isDaemon = true }
    }

    val isRunning: Boolean get() = running

    fun start(): Boolean {
        if (running) return true
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(port))
            serverSocket = ss
            running = true
            thread = Thread({ acceptLoop(ss) }, "lattice-sync-http").also {
                it.isDaemon = true
                it.start()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val sock: Socket = try {
                ss.accept()
            } catch (_: Exception) {
                if (running) continue else break
            }
            try {
                pool.execute {
                    try {
                        sock.use { handle(it) }
                    } catch (_: Exception) {
                        // 单个连接出错不影响后续
                    }
                }
            } catch (_: Exception) {
                runCatching { sock.close() }
            }
        }
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = SOCKET_TIMEOUT_MS
        val input = BufferedInputStream(sock.getInputStream())
        val out = BufferedOutputStream(sock.getOutputStream())
        try {
            val reqLine = readLine(input) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                if (headers.size >= MAX_HEADERS) {
                    respond(out, HttpResponse.error(431, "请求头太多"))
                    return
                }
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }
            if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) return
            // 先验证声明长度：超上限或非法值立刻拒绝，不读 body、不做大块内存分配
            val declared = headers["content-length"]?.trim()?.toLongOrNull()
            if (declared != null && (declared < 0L || declared > MAX_BODY_BYTES)) {
                respond(out, HttpResponse.error(413, "请求体超过上限（32MB）"))
                return
            }
            val body = readBody(input, declared?.toInt() ?: 0)
            val qIdx = target.indexOf('?')
            val path = if (qIdx >= 0) target.substring(0, qIdx) else target
            val query = HashMap<String, String>()
            if (qIdx >= 0) {
                target.substring(qIdx + 1).split("&").forEach { kv ->
                    if (kv.isBlank()) return@forEach
                    val i = kv.indexOf('=')
                    val k = if (i >= 0) kv.substring(0, i) else kv
                    val v = if (i >= 0) kv.substring(i + 1) else ""
                    runCatching {
                        query[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
                    }
                }
            }
            val req = HttpRequest(method, path, query, headers, body)
            val resp = try {
                handler(req)
            } catch (e: Exception) {
                HttpResponse.error(500, e.message ?: "服务器内部错误")
            }
            respond(out, resp)
        } catch (_: Exception) {
            // 客户端中断 / 读超时：连接级失败，不影响服务
        }
    }

    /** 分块读取请求体：内存只随实际收到的字节增长，不按声明值一次性分配 */
    private fun readBody(input: InputStream, len: Int): ByteArray {
        if (len <= 0) return ByteArray(0)
        val bos = ByteArrayOutputStream(minOf(len, 1 shl 20))
        val buf = ByteArray(8192)
        var remaining = len
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n < 0) break
            bos.write(buf, 0, n)
            remaining -= n
        }
        return bos.toByteArray()
    }

    private fun respond(out: OutputStream, resp: HttpResponse) {
        val statusText = when (resp.status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            else -> "Error"
        }
        val head = "HTTP/1.1 ${resp.status} $statusText\r\n" +
            "Content-Type: ${resp.contentType}\r\n" +
            "Content-Length: ${resp.body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(resp.body)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                return sb.toString()
            }
            if (sb.length < 8192) sb.append(b.toChar())
        }
    }
}

/** 轻量 HTTP 客户端（HttpURLConnection，无第三方依赖） */
object SyncHttp {
    const val HEADER_TOKEN = "X-Lattice-Token"

    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun open(url: String, method: String, token: String?, connectMs: Int, readMs: Int): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.useCaches = false
        c.instanceFollowRedirects = false
        if (token != null) c.setRequestProperty(HEADER_TOKEN, token)
        return c
    }

    private fun readAll(input: InputStream?): ByteArray {
        if (input == null) return ByteArray(0)
        return input.use { ins ->
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                bos.write(buf, 0, n)
            }
            bos.toByteArray()
        }
    }

    private fun failMessage(code: Int, bytes: ByteArray): String {
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault("")
        val err = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty()
        return err.ifBlank { "主机返回错误（HTTP $code）" }
    }

    fun getJson(url: String, token: String? = null, connectMs: Int = 2500, readMs: Int = 5000): JSONObject {
        val c = try {
            open(url, "GET", token, connectMs, readMs)
        } catch (e: Exception) {
            throw SyncException("无法连接主机：${e.message ?: "网络错误"}")
        }
        return try {
            val code = c.responseCode
            val bytes = readAll(if (code in 200..299) c.inputStream else c.errorStream)
            if (code !in 200..299) throw SyncException(failMessage(code, bytes))
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (e: SyncException) {
            throw e
        } catch (e: Exception) {
            throw SyncException("主机响应异常：${e.message ?: "读取失败"}")
        } finally {
            c.disconnect()
        }
    }

    fun postJson(url: String, body: JSONObject, token: String? = null, connectMs: Int = 2500, readMs: Int = 15000): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val c = try {
            open(url, "POST", token, connectMs, readMs)
        } catch (e: Exception) {
            throw SyncException("无法连接主机：${e.message ?: "网络错误"}")
        }
        return try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val respBytes = readAll(if (code in 200..299) c.inputStream else c.errorStream)
            if (code !in 200..299) throw SyncException(failMessage(code, respBytes))
            JSONObject(String(respBytes, Charsets.UTF_8))
        } catch (e: SyncException) {
            throw e
        } catch (e: Exception) {
            throw SyncException("主机响应异常：${e.message ?: "读取失败"}")
        } finally {
            c.disconnect()
        }
    }

    fun getBytes(url: String, token: String? = null, connectMs: Int = 2500, readMs: Int = 20000): ByteArray {
        val c = try {
            open(url, "GET", token, connectMs, readMs)
        } catch (e: Exception) {
            throw SyncException("无法连接主机：${e.message ?: "网络错误"}")
        }
        return try {
            val code = c.responseCode
            val bytes = readAll(if (code in 200..299) c.inputStream else c.errorStream)
            if (code !in 200..299) throw SyncException(failMessage(code, bytes))
            bytes
        } catch (e: SyncException) {
            throw e
        } catch (e: Exception) {
            throw SyncException("配图传输失败：${e.message ?: "读取失败"}")
        } finally {
            c.disconnect()
        }
    }

    fun putBytes(url: String, bytes: ByteArray, token: String? = null, connectMs: Int = 2500, readMs: Int = 20000): JSONObject {
        val c = try {
            open(url, "PUT", token, connectMs, readMs)
        } catch (e: Exception) {
            throw SyncException("无法连接主机：${e.message ?: "网络错误"}")
        }
        return try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val respBytes = readAll(if (code in 200..299) c.inputStream else c.errorStream)
            if (code !in 200..299) throw SyncException(failMessage(code, respBytes))
            JSONObject(String(respBytes, Charsets.UTF_8))
        } catch (e: SyncException) {
            throw e
        } catch (e: Exception) {
            throw SyncException("配图传输失败：${e.message ?: "发送失败"}")
        } finally {
            c.disconnect()
        }
    }

    fun encodeQuery(params: Map<String, String>): String =
        params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
}
