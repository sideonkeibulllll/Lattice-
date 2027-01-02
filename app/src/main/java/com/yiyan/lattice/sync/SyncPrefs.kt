package com.yiyan.lattice.sync

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.random.Random

/** 跨设备同步的本机配置：设备身份、角色、配对、内容类别开关、上次同步信息 */
object SyncPrefs {
    const val PREFS = "lattice_sync"
    const val UDP_PORT = 45221
    const val TCP_PORT = 45222
    private const val PAIR_CODE_TTL_MS = 5 * 60 * 1000L

    enum class Role { HOST, CLIENT }

    data class Peer(val deviceId: String, val name: String, val token: String, val lastSeenAt: Long)

    @Volatile
    private var cachedId: String? = null

    fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 本机设备标识：首次访问时生成一个 UUID 并长期保存 */
    fun deviceId(ctx: Context): String {
        cachedId?.let { return it }
        synchronized(this) {
            cachedId?.let { return it }
            val p = prefs(ctx)
            var id = p.getString("deviceId", null)
            if (id.isNullOrBlank()) {
                id = UUID.randomUUID().toString()
                p.edit().putString("deviceId", id).apply()
            }
            cachedId = id
            return id
        }
    }

    fun deviceName(ctx: Context): String {
        val saved = prefs(ctx).getString("deviceName", null)
        if (!saved.isNullOrBlank()) return saved
        val model = runCatching { Build.MODEL }.getOrNull().orEmpty()
        return model.ifBlank { "Android" }
    }

    fun setDeviceName(ctx: Context, name: String) {
        val trimmed = name.trim().take(30)
        if (trimmed.isNotEmpty()) prefs(ctx).edit().putString("deviceName", trimmed).apply()
    }

    fun role(ctx: Context): Role =
        if (prefs(ctx).getString("role", "client") == "host") Role.HOST else Role.CLIENT

    fun setRole(ctx: Context, role: Role) {
        prefs(ctx).edit().putString("role", if (role == Role.HOST) "host" else "client").apply()
    }

    /** 主机待命（前台服务常驻监听）是否开启 */
    fun standbyEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("standby", false)

    fun setStandbyEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("standby", enabled).apply()
    }

    // ---------- 配对 ----------

    fun peers(ctx: Context): List<Peer> {
        val out = ArrayList<Peer>()
        val raw = prefs(ctx).getString("peers", null) ?: return out
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("deviceId")
                val token = o.optString("token")
                if (id.isBlank() || token.isBlank()) continue
                out.add(Peer(id, o.optString("name").ifBlank { "未知设备" }, token, o.optLong("lastSeenAt", 0L)))
            }
        }
        return out
    }

    private fun writePeers(ctx: Context, peers: List<Peer>) {
        val arr = JSONArray()
        peers.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("deviceId", p.deviceId)
                    put("name", p.name)
                    put("token", p.token)
                    put("lastSeenAt", p.lastSeenAt)
                },
            )
        }
        prefs(ctx).edit().putString("peers", arr.toString()).apply()
    }

    fun peerById(ctx: Context, deviceId: String?): Peer? =
        if (deviceId.isNullOrBlank()) null else peers(ctx).firstOrNull { it.deviceId == deviceId }

    fun peerByToken(ctx: Context, token: String?): Peer? {
        if (token.isNullOrBlank()) return null
        return peers(ctx).firstOrNull { it.token == token }
    }

    fun addPeer(ctx: Context, peer: Peer) {
        val list = peers(ctx).filterNot { it.deviceId == peer.deviceId } + peer
        writePeers(ctx, list)
    }

    fun removePeer(ctx: Context, deviceId: String) {
        writePeers(ctx, peers(ctx).filterNot { it.deviceId == deviceId })
    }

    fun touchPeer(ctx: Context, deviceId: String) {
        val list = peers(ctx)
        val target = list.firstOrNull { it.deviceId == deviceId } ?: return
        writePeers(ctx, list.map { if (it.deviceId == deviceId) target.copy(lastSeenAt = System.currentTimeMillis()) else it })
    }

    /** 从机记住的主机设备 id */
    fun hostDeviceId(ctx: Context): String? = prefs(ctx).getString("hostDeviceId", null)?.takeIf { it.isNotBlank() }

    fun setHostDeviceId(ctx: Context, id: String?) {
        prefs(ctx).edit().apply {
            if (id.isNullOrBlank()) remove("hostDeviceId") else putString("hostDeviceId", id)
        }.apply()
    }

    /** 上次发现到的主机地址（仅作 UPD 广播失败时的兜底；IP 变化时以每次广播发现为准） */
    fun lastHostIp(ctx: Context): String? = prefs(ctx).getString("hostIp", null)?.takeIf { it.isNotBlank() }

    fun lastHostPort(ctx: Context): Int {
        val p = prefs(ctx).getInt("hostPort", TCP_PORT)
        return if (p in 1..65535) p else TCP_PORT
    }

    fun setLastHost(ctx: Context, ip: String, port: Int) {
        prefs(ctx).edit().putString("hostIp", ip).putInt("hostPort", port).apply()
    }

    // ---------- 配对码（主机端生成，用于允许新从机配对） ----------

    fun newPairCode(ctx: Context): String {
        val code = (100000 + Random.nextInt(900000)).toString()
        prefs(ctx).edit()
            .putString("pairCode", code)
            .putLong("pairCodeExp", System.currentTimeMillis() + PAIR_CODE_TTL_MS)
            .apply()
        return code
    }

    fun validPairCode(ctx: Context): String? {
        val p = prefs(ctx)
        val code = p.getString("pairCode", null) ?: return null
        val exp = p.getLong("pairCodeExp", 0L)
        return if (code.isNotBlank() && exp > System.currentTimeMillis()) code else null
    }

    fun pairCodeExpiresAt(ctx: Context): Long = prefs(ctx).getLong("pairCodeExp", 0L)

    fun clearPairCode(ctx: Context) {
        prefs(ctx).edit().remove("pairCode").remove("pairCodeExp").apply()
    }

    // ---------- 同步内容类别 ----------

    fun categoryEnabled(ctx: Context, cat: SyncCategory): Boolean =
        prefs(ctx).getBoolean("cat_on_${cat.key}", true)

    fun categoryAuto(ctx: Context, cat: SyncCategory): Boolean =
        prefs(ctx).getBoolean("cat_auto_${cat.key}", cat.defaultAuto)

    fun setCategoryEnabled(ctx: Context, cat: SyncCategory, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("cat_on_${cat.key}", enabled).apply()
    }

    fun setCategoryAuto(ctx: Context, cat: SyncCategory, auto: Boolean) {
        prefs(ctx).edit().putBoolean("cat_auto_${cat.key}", auto).apply()
    }

    fun enabledCategories(ctx: Context): Set<SyncCategory> =
        SyncCategory.entries.filter { categoryEnabled(ctx, it) }.toSet()

    fun autoCategories(ctx: Context): Set<SyncCategory> =
        SyncCategory.entries.filter { categoryEnabled(ctx, it) && categoryAuto(ctx, it) }.toSet()

    // ---------- 上次同步信息 ----------

    fun lastSyncAt(ctx: Context): Long = prefs(ctx).getLong("lastSyncAt", 0L)

    fun lastSyncMsg(ctx: Context): String = prefs(ctx).getString("lastSyncMsg", "").orEmpty()

    fun markSynced(ctx: Context, msg: String? = null) {
        prefs(ctx).edit().apply {
            putLong("lastSyncAt", System.currentTimeMillis())
            if (msg != null) putString("lastSyncMsg", msg) else remove("lastSyncMsg")
        }.apply()
    }
}
