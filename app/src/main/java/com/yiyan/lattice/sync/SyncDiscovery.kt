package com.yiyan.lattice.sync

import android.content.Context
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

data class DiscoveredHost(
    val deviceId: String,
    val name: String,
    val host: String,
    val port: Int,
)

/**
 * 局域网发现：从机每次同步前广播询问，主机待命服务单播回应。
 * 不缓存 IP 作为唯一依据，内网地址变了也能通过广播重新找到。
 */
object SyncDiscovery {

    fun discover(timeoutMs: Long = 1600L): List<DiscoveredHost> {
        val found = LinkedHashMap<String, DiscoveredHost>()
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                val payload = "{\"lattice\":\"discover\",\"proto\":1}".toByteArray(Charsets.UTF_8)
                val targets = LinkedHashSet<InetAddress>()
                runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
                runCatching {
                    val ifaces = NetworkInterface.getNetworkInterfaces()
                    while (ifaces.hasMoreElements()) {
                        val ni = ifaces.nextElement()
                        if (!ni.isUp || ni.isLoopback) continue
                        ni.interfaceAddresses.forEach { ia ->
                            ia.broadcast?.let { targets.add(it) }
                        }
                    }
                }
                targets.forEach { addr ->
                    runCatching {
                        sock.send(DatagramPacket(payload, payload.size, addr, SyncPrefs.UDP_PORT))
                    }
                }
                sock.soTimeout = 220
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val recv = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(recv)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val text = String(recv.data, 0, recv.length, Charsets.UTF_8)
                    val o = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    if (o.optString("lattice") != "host") continue
                    val id = o.optString("deviceId")
                    if (id.isBlank()) continue
                    val port = o.optInt("port", SyncPrefs.TCP_PORT).let { if (it in 1..65535) it else SyncPrefs.TCP_PORT }
                    val ip = recv.address?.hostAddress ?: continue
                    found[id] = DiscoveredHost(
                        deviceId = id,
                        name = o.optString("name").ifBlank { "主机" },
                        host = ip,
                        port = port,
                    )
                }
            }
        } catch (_: Exception) {
            // 发现失败当作没找到主机，由调用方决定是否提示
        }
        return found.values.toList()
    }
}

/** 主机端的 UDP 广播应答器（随 HostService 启停） */
class SyncUdpResponder(private val context: Context) {
    private val appCtx = context.applicationContext

    @Volatile
    private var running = true
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (thread != null) return
        running = true
        // 部分机型会过滤局域网广播包，持一个 MulticastLock 提高从机广播被收到的成功率
        runCatching {
            val wm = appCtx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wm.createMulticastLock("lattice-sync")
            lock.setReferenceCounted(false)
            lock.acquire()
            multicastLock = lock
        }
        thread = Thread({ loop() }, "lattice-sync-udp").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun loop() {
        try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.bind(InetSocketAddress(SyncPrefs.UDP_PORT))
            socket = s
            val buf = ByteArray(1024)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    s.receive(pkt)
                } catch (_: Exception) {
                    if (!running) break else continue
                }
                val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                val o = runCatching { JSONObject(text) }.getOrNull() ?: continue
                if (o.optString("lattice") != "discover") continue
                val reply = JSONObject().apply {
                    put("lattice", "host")
                    put("proto", 1)
                    put("deviceId", SyncPrefs.deviceId(appCtx))
                    put("name", SyncPrefs.deviceName(appCtx))
                    put("port", SyncPrefs.TCP_PORT)
                }.toString().toByteArray(Charsets.UTF_8)
                runCatching {
                    s.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port))
                }
            }
        } catch (_: Exception) {
            // 端口占用或 socket 关闭：结束应答循环
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        thread = null
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
