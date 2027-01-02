package com.yiyan.lattice.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 手动同步前拉回来的「同步方案」：本机/主机状态、差异、配图估算 */
data class SyncPlan(
    val host: DiscoveredHost,
    val categories: Set<SyncCategory>,
    val local: SyncState,
    val remote: SyncState,
    val hostBlobs: Map<String, Map<String, Long>>,
    val imageDiff: ImageDiff,
    val diff: DiffResult,
)

data class SyncOutcome(
    val changed: Boolean,
    val changedCount: Int,
    val downloaded: Int,
    val uploaded: Int,
    val bytesMoved: Long,
    val summary: String,
    val mapChanged: Boolean,
)

/** 从机端同步编排：发现主机、配对、拉状态算差异、提交合并结果、补传配图 */
object SyncEngine {

    private fun base(host: DiscoveredHost): String = "http://${host.host}:${host.port}"

    private fun parseBlobs(o: JSONObject?): Map<String, Map<String, Long>> {
        val out = HashMap<String, Map<String, Long>>()
        if (o == null) return out
        val nsKeys = o.keys()
        while (nsKeys.hasNext()) {
            val ns = nsKeys.next()
            val fo = o.optJSONObject(ns) ?: continue
            val m = HashMap<String, Long>()
            val names = fo.keys()
            while (names.hasNext()) {
                val n = names.next()
                m[n] = fo.optLong(n, 0L)
            }
            out[ns] = m
        }
        return out
    }

    private fun pingDirect(ip: String, port: Int, expectId: String?): DiscoveredHost? {
        return try {
            val o = SyncHttp.getJson("http://$ip:$port/ping", connectMs = 1200, readMs = 1500)
            val id = o.optString("deviceId")
            if (id.isBlank()) return null
            if (expectId != null && id != expectId) return null
            DiscoveredHost(id, o.optString("name").ifBlank { "主机" }, ip, port)
        } catch (_: Exception) {
            null
        }
    }

    /** 配对界面用：返回当前局域网里所有在待命的主机 */
    fun discoverHosts(): List<DiscoveredHost> = SyncDiscovery.discover()

    /**
     * 找到要连的主机：每次先 UDP 广播（IP 变了也能找到）；
     * 广播没响应时再用上次记下的地址直连兜底；主机不在就返回 null。
     */
    fun findHost(ctx: Context, preferDeviceId: String?): DiscoveredHost? {
        val list = SyncDiscovery.discover()
        if (preferDeviceId != null) {
            list.firstOrNull { it.deviceId == preferDeviceId }?.let { return it }
            val ip = SyncPrefs.lastHostIp(ctx)
            if (!ip.isNullOrBlank()) {
                val port = SyncPrefs.lastHostPort(ctx)
                val found = pingDirect(ip, port, preferDeviceId)
                if (found != null) {
                    SyncPrefs.setLastHost(ctx, ip, port)
                    return found
                }
            }
            return null
        }
        return list.firstOrNull()
    }

    /** 客户端配对（主机端需先显示 6 位配对码） */
    fun pair(ctx: Context, host: DiscoveredHost, code: String): String {
        val body = JSONObject().apply {
            put("code", code.trim())
            put("deviceId", SyncPrefs.deviceId(ctx))
            put("name", SyncPrefs.deviceName(ctx))
        }
        val resp = SyncHttp.postJson("${base(host)}/pair", body, connectMs = 3000, readMs = 5000)
        val token = resp.optString("token")
        if (token.isBlank()) throw SyncException("主机没有返回配对凭据")
        val h = resp.optJSONObject("host")
        val hostId = h?.optString("deviceId")?.takeIf { it.isNotBlank() } ?: host.deviceId
        val hostName = h?.optString("name")?.takeIf { it.isNotBlank() } ?: host.name
        SyncPrefs.addPeer(ctx, SyncPrefs.Peer(hostId, hostName, token, System.currentTimeMillis()))
        SyncPrefs.setHostDeviceId(ctx, hostId)
        SyncPrefs.setLastHost(ctx, host.host, host.port)
        return hostName
    }

    /** 手动同步第一步：拉取主机状态和配图清单，算差异，生成确认页需要的同步方案 */
    fun prepare(ctx: Context, host: DiscoveredHost, categories: Set<SyncCategory>): SyncPlan {
        val token = SyncPrefs.peerById(ctx, host.deviceId)?.token
            ?: throw SyncException("还没和这台主机配对，请先配对主机")
        val b = base(host)
        val stateResp = SyncHttp.getJson("$b/state", token, connectMs = 3000, readMs = 12000)
        val remote = SyncState.fromJson(stateResp.optJSONObject("state"))
        val blobsResp = SyncHttp.getJson("$b/blobs", token, connectMs = 3000, readMs = 12000)
        val hostBlobs = parseBlobs(blobsResp.optJSONObject("blobs"))
        val repo = SyncRepo(ctx)
        val local = repo.buildLocalState(categories)
        val remoteSub = remote.subset(categories)
        val diff = SyncMerge.diff(local, remoteSub, categories)
        val mergedDefault = SyncMerge.merge(local, remoteSub)
        val img = SyncMerge.planImages(mergedDefault, categories, repo.localBlobList(categories), hostBlobs)
        SyncPrefs.setLastHost(ctx, host.host, host.port)
        return SyncPlan(host, categories, local, remote, hostBlobs, img, diff)
    }

    /** 手动同步第二步：按确认页的选择执行合并 + 配图补传 */
    fun execute(
        ctx: Context,
        plan: SyncPlan,
        categories: Set<SyncCategory>,
        choices: Map<String, MergeChoice>,
    ): SyncOutcome {
        val host = plan.host
        val token = SyncPrefs.peerById(ctx, host.deviceId)?.token
            ?: throw SyncException("还没和这台主机配对，请先配对主机")
        if (categories.isEmpty()) throw SyncException("没有勾选要同步的内容")
        val repo = SyncRepo(ctx)
        val local = repo.buildLocalState(categories)
        val remoteSub = plan.remote.subset(categories)
        val merged = SyncMerge.merge(local, remoteSub, choices)
        return commitAndTransfer(ctx, host, token, repo, categories, local, remoteSub, merged)
    }

    private fun sameCell(a: SyncCell?, b: SyncCell): Boolean =
        a != null && a.stamp == b.stamp && SyncMerge.samePayload(a, b)

    private fun imageRelevant(categories: Set<SyncCategory>): Boolean =
        SyncCategory.IMAGES in categories || SyncCategory.CUSTOM in categories

    @Synchronized
    private fun commitAndTransfer(
        ctx: Context,
        host: DiscoveredHost,
        token: String,
        repo: SyncRepo,
        categories: Set<SyncCategory>,
        local: SyncState,
        remoteSub: SyncState,
        merged: SyncState,
    ): SyncOutcome {
        val b = base(host)
        val body = JSONObject().apply {
            put("categories", JSONArray(categories.map { it.key }))
            put("state", merged.toJson())
        }
        val resp = SyncHttp.postJson("$b/commit", body, token, connectMs = 3000, readMs = 25000)

        // 本机落地（和主机落地的是同一份合并结果）
        repo.applyMergedState(merged, categories)

        var downloaded = 0
        var uploaded = 0
        var bytesMoved = 0L
        if (imageRelevant(categories)) {
            // 1) 下载：合并结果引用了、本机还没有、主机有的配图
            val refs = SyncMerge.referencedImages(merged, categories)
            if (refs.isNotEmpty()) {
                val hostBlobs = runCatching {
                    parseBlobs(SyncHttp.getJson("$b/blobs", token, connectMs = 3000, readMs = 12000).optJSONObject("blobs"))
                }.getOrDefault(emptyMap())
                for ((ns, names) in refs) {
                    for (name in names.sorted()) {
                        if (repo.readBlob(ns, name) == null && hostBlobs[ns]?.containsKey(name) == true) {
                            val data = SyncHttp.getBytes("$b/blob?${SyncHttp.encodeQuery(mapOf("ns" to ns, "name" to name))}", token)
                            if (repo.writeBlob(ns, name, data)) {
                                downloaded++
                                bytesMoved += data.size.toLong()
                            }
                        }
                    }
                }
            }
            // 2) 上传：主机在 /commit 响应里告诉我们还缺哪些配图
            val needArr = resp.optJSONArray("need")
            if (needArr != null) {
                for (i in 0 until needArr.length()) {
                    val o = needArr.optJSONObject(i) ?: continue
                    val ns = o.optString("ns")
                    val name = o.optString("name")
                    val data = repo.readBlob(ns, name) ?: continue
                    SyncHttp.putBytes("$b/blob?${SyncHttp.encodeQuery(mapOf("ns" to ns, "name" to name))}", data, token)
                    uploaded++
                    bytesMoved += data.size.toLong()
                }
            }
        }

        // 统计变化
        var changedCount = 0
        for ((id, m) in merged.cells) {
            if (!sameCell(local.cells[id], m) || !sameCell(remoteSub.cells[id], m)) changedCount++
        }
        val changed = changedCount > 0 || downloaded > 0 || uploaded > 0
        val labels = categories.sortedBy { it.ordinal }.joinToString("、") { it.label }
        val summary = if (!changed) {
            "两台手机已经一致，没有需要合并的内容"
        } else {
            val sb = StringBuilder("已合并 $labels · 变更 $changedCount 项")
            if (downloaded > 0) sb.append(" · 接收配图 $downloaded 张")
            if (uploaded > 0) sb.append(" · 发送配图 $uploaded 张")
            sb.toString()
        }
        SyncPrefs.markSynced(ctx, summary)
        return SyncOutcome(
            changed = changed,
            changedCount = changedCount,
            downloaded = downloaded,
            uploaded = uploaded,
            bytesMoved = bytesMoved,
            summary = summary,
            mapChanged = SyncCategory.CUSTOM in categories,
        )
    }

    /**
     * 自动同步：只处理已开启「自动」且已开启同步的类别。
     * 条件：本机是从机、已配对主机、主机待命中、同一 Wi-Fi 能发现主机；否则静默返回 null。
     */
    fun autoSync(ctx: Context): SyncOutcome? {
        if (SyncPrefs.role(ctx) != SyncPrefs.Role.CLIENT) return null
        val cats = SyncPrefs.autoCategories(ctx)
        if (cats.isEmpty()) return null
        val hostId = SyncPrefs.hostDeviceId(ctx) ?: return null
        val peer = SyncPrefs.peerById(ctx, hostId) ?: return null
        val host = findHost(ctx, hostId) ?: return null
        val b = base(host)
        val stateResp = SyncHttp.getJson("$b/state", peer.token, connectMs = 2500, readMs = 10000)
        val remote = SyncState.fromJson(stateResp.optJSONObject("state"))
        val remoteSub = remote.subset(cats)
        val repo = SyncRepo(ctx)
        val local = repo.buildLocalState(cats)
        val merged = SyncMerge.merge(local, remoteSub)
        val sameBoth = SyncMerge.sameState(local, merged) && SyncMerge.sameState(remoteSub, merged)
        if (sameBoth) {
            // 状态一致时还要看配图是否缺失；不缺失就直接结束，不打扰主机
            val hostBlobs = runCatching {
                parseBlobs(SyncHttp.getJson("$b/blobs", peer.token, connectMs = 2500, readMs = 10000).optJSONObject("blobs"))
            }.getOrDefault(emptyMap())
            val img = SyncMerge.planImages(merged, cats, repo.localBlobList(cats), hostBlobs)
            if (img.isEmpty) return SyncOutcome(false, 0, 0, 0, 0, "", false)
        }
        return commitAndTransfer(ctx, host, peer.token, repo, cats, local, remoteSub, merged)
    }

    /** 自动同步入口：完成后有变化就弹提示；任何异常都静默吞掉，不影响前台使用 */
    fun maybeAutoSync(ctx: Context) {
        val outcome = runCatching { autoSync(ctx) }.getOrNull() ?: return
        if (!outcome.changed) return
        runCatching { SyncNotify.showAutoResult(ctx, outcome.summary) }
    }
}
