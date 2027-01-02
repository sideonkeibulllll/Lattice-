package com.yiyan.lattice.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 配对码穷举限速器：滑动窗口内失败达到上限就拒绝（纯逻辑，JVM 可测）。
 * 用快速拒绝而非 sleep——单线程/线程池里挂起会拖累正常同步。
 */
internal class PairRateLimiter(
    private val windowMs: Long = 10 * 60_000L,
    private val maxFailures: Int = 5,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val failures = ArrayDeque<Long>()

    @Synchronized
    fun blocked(): Boolean {
        prune()
        return failures.size >= maxFailures
    }

    @Synchronized
    fun recordFailure() {
        prune()
        failures.addLast(now())
    }

    @Synchronized
    fun reset() = failures.clear()

    private fun prune() {
        val cutoff = now() - windowMs
        while (failures.isNotEmpty() && failures.first() <= cutoff) failures.removeFirst()
    }
}

/**
 * 主机端 HTTP 接口实现（运行在 HostService 里）。
 * 主机只是「约好的碰头点」：保存的是主机自己的实时数据，客户端推拉都是双向合并后的结果。
 *
 * 接口：
 *   GET  /ping                  免鉴权，用于兜底地址探测
 *   POST /pair                  配对（6 位配对码换 token）
 *   GET  /state                 读取主机当前全部单元格（鉴权）
 *   GET  /blobs                 主机上所有配图清单（鉴权）
 *   POST /commit                客户端提交某几类的合并结果，主机落地并返回还缺哪些配图（鉴权）
 *   GET  /blob?ns=&name=        下载一张配图（鉴权）
 *   PUT  /blob?ns=&name=        上传一张配图（鉴权）
 */
class SyncServer(context: Context) {
    private val appCtx = context.applicationContext
    private val repo = SyncRepo(appCtx)

    /** 配对码穷举限速：10 分钟窗口 5 次失败即拒绝 */
    private val pairLimiter = PairRateLimiter()

    val http = MiniHttpServer(SyncPrefs.TCP_PORT) { req -> handle(req) }

    fun start(): Boolean = http.start()

    fun stop() = http.stop()

    private fun handle(req: HttpRequest): HttpResponse {
        return when {
            req.method == "GET" && req.path == "/ping" -> ping()
            req.method == "GET" && req.path == "/health" -> HttpResponse.ok()
            req.method == "POST" && req.path == "/pair" -> pair(req)
            req.method == "GET" && req.path == "/state" -> {
                val peer = auth(req) ?: return unauthorized()
                SyncPrefs.touchPeer(appCtx, peer.deviceId)
                state()
            }
            req.method == "GET" && req.path == "/blobs" -> {
                val peer = auth(req) ?: return unauthorized()
                SyncPrefs.touchPeer(appCtx, peer.deviceId)
                blobs()
            }
            req.method == "POST" && req.path == "/commit" -> {
                val peer = auth(req) ?: return unauthorized()
                commit(req, peer)
            }
            req.path == "/blob" && (req.method == "GET" || req.method == "PUT" || req.method == "POST") -> {
                val peer = auth(req) ?: return unauthorized()
                SyncPrefs.touchPeer(appCtx, peer.deviceId)
                handleBlob(req)
            }
            else -> HttpResponse.error(404, "没有这个接口")
        }
    }

    private fun ping(): HttpResponse = HttpResponse.ok(
        JSONObject().apply {
            put("ok", true)
            put("app", "lattice-sync")
            put("proto", 1)
            put("deviceId", SyncPrefs.deviceId(appCtx))
            put("name", SyncPrefs.deviceName(appCtx))
            put("port", SyncPrefs.TCP_PORT)
        }
    )

    private fun auth(req: HttpRequest): SyncPrefs.Peer? {
        val token = req.headers["x-lattice-token"] ?: return null
        return SyncPrefs.peerByToken(appCtx, token)
    }

    private fun unauthorized(): HttpResponse =
        HttpResponse.error(401, "还没配对或配对已失效，请在主机上重新生成配对码后再配对")

    private fun pair(req: HttpRequest): HttpResponse {
        // 防穷举：失败次数达到上限后快速拒绝（6 位配对码在 TTL 内可能被暴力枚举）
        if (pairLimiter.blocked()) {
            return HttpResponse.error(429, "配对尝试次数过多，请约 10 分钟后再试")
        }
        val body = parseBody(req) ?: return HttpResponse.error(400, "请求格式错误")
        val code = body.optString("code").trim()
        val deviceId = body.optString("deviceId").trim()
        val name = body.optString("name").trim().ifBlank { "另一台手机" }
        if (deviceId.isEmpty()) return HttpResponse.error(400, "缺少设备标识")
        if (deviceId == SyncPrefs.deviceId(appCtx)) return HttpResponse.error(400, "不能和自己配对")
        val expected = SyncPrefs.validPairCode(appCtx)
            ?: return HttpResponse.error(403, "主机没有开启配对，请先在主机上点「生成配对码」")
        if (code != expected) {
            pairLimiter.recordFailure()
            return HttpResponse.error(403, "配对码不正确")
        }
        pairLimiter.reset()
        val token = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
        SyncPrefs.addPeer(appCtx, SyncPrefs.Peer(deviceId, name, token, System.currentTimeMillis()))
        SyncPrefs.clearPairCode(appCtx)
        return HttpResponse.ok(
            JSONObject().apply {
                put("ok", true)
                put("token", token)
                put("host", JSONObject().apply {
                    put("deviceId", SyncPrefs.deviceId(appCtx))
                    put("name", SyncPrefs.deviceName(appCtx))
                    put("port", SyncPrefs.TCP_PORT)
                })
            }
        )
    }

    private fun state(): HttpResponse {
        val all = setOf(
            SyncCategory.PROGRESS,
            SyncCategory.TASKS,
            SyncCategory.PLAN,
            SyncCategory.CUSTOM,
        )
        val st = repo.buildLocalState(all)
        return HttpResponse.ok(
            JSONObject().apply {
                put("ok", true)
                put("state", st.toJson())
            }
        )
    }

    private fun blobs(): HttpResponse {
        val all = repo.allBlobList()
        val out = JSONObject()
        all.forEach { (ns, files) ->
            val fo = JSONObject()
            files.forEach { (name, size) -> fo.put(name, size) }
            out.put(ns, fo)
        }
        return HttpResponse.ok(JSONObject().apply { put("ok", true); put("blobs", out) })
    }

    private fun commit(req: HttpRequest, peer: SyncPrefs.Peer): HttpResponse {
        val body = parseBody(req) ?: return HttpResponse.error(400, "请求格式错误")
        val cats = parseCategories(body.optJSONArray("categories"))
        val state = SyncState.fromJson(body.optJSONObject("state"))
        repo.applyMergedState(state, cats)
        val need = repo.missingLocalBlobs(state, cats)
        val needArr = JSONArray()
        need.forEach { r ->
            needArr.put(JSONObject().apply { put("ns", r.ns); put("name", r.name) })
        }
        SyncPrefs.markSynced(appCtx, "从机 ${peer.name} 刚刚同步")
        return HttpResponse.ok(
            JSONObject().apply {
                put("ok", true)
                put("need", needArr)
            }
        )
    }

    private fun handleBlob(req: HttpRequest): HttpResponse {
        val ns = req.query["ns"].orEmpty()
        val name = req.query["name"].orEmpty()
        if (ns.isBlank() || name.isBlank()) return HttpResponse.error(400, "缺少 ns 或 name")
        return when (req.method) {
            "GET" -> {
                val bytes = repo.readBlob(ns, name) ?: return HttpResponse.error(404, "配图不存在")
                HttpResponse(200, bytes, "application/octet-stream")
            }
            else -> {
                if (req.body.isEmpty()) return HttpResponse.error(400, "配图内容为空")
                if (!repo.writeBlob(ns, name, req.body)) return HttpResponse.error(400, "配图保存失败")
                HttpResponse.ok()
            }
        }
    }

    private fun parseBody(req: HttpRequest): JSONObject? {
        if (req.body.isEmpty()) return null
        return runCatching { JSONObject(String(req.body, Charsets.UTF_8)) }.getOrNull()
    }

    private fun parseCategories(arr: JSONArray?): Set<SyncCategory> {
        val out = LinkedHashSet<SyncCategory>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                SyncCategory.fromKey(arr.optString(i))?.let { out.add(it) }
            }
        }
        return out
    }
}
