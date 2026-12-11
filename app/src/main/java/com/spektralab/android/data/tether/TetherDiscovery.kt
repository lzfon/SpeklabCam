package com.spektralab.android.data.tether

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Collections

/**
 * 局域网找相机：mDNS + SSDP 两条腿，谁先答就算谁的。
 *
 * 为什么不用「扫网段 + 挨个试 15740」：手机连相机热点（192.168.1.x）时扫得动，
 * 但连自家路由器时网段可能是 /20、几百个地址，逐个 connect 既慢又会把机身
 * 的 PTP/IP 服务打出一堆半开会话（下一轮真要连时被拒）。
 *
 * - mDNS：尼康（_ptp._tcp / _nikon._tcp）走这条。Wi-Fi 相机的服务名里通常带机身型号。
 * - SSDP：佳能（ICPO-SmartPhoneEOSSystemService）、索尼（ScalarWebAPI / DigitalImaging）走这条。
 *
 * 组播必须有 MulticastLock，否则 onServiceFound 与 1900 端口回包一律收不到（表现就是"永远扫不到"）。
 * 发现失败不影响手动填 IP：这层只是把 IP 猜出来，猜不到就退回老路。
 */
object TetherDiscovery {

    /** 扫到的一台设备：host 是可直接填进连接页的 IPv4。 */
    data class Found(
        val label: String,
        val host: String,
        val port: Int,
        val via: String,
    )

    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900

    /** 只用能落到具体服务的 ST：ssdp:all 会让路由器/电视一起回包，噪音太大。 */
    private val SSDP_TARGETS = listOf(
        "urn:schemas-canon-com:service:ICPO-SmartPhoneEOSSystemService:1",
        "urn:schemas-canon-com:service:MobileConnectedCameraService:1",
        "urn:schemas-sony-com:service:ScalarWebAPI:1",
        "urn:schemas-sony-com:service:DigitalImaging:1",
    )

    /** 尼康机身报的服务类型（_ptp 是 PTP/IP 标准名，_nikon 是机身自己额外公告的）。 */
    private val MDNS_TYPES = listOf("_ptp._tcp", "_nikon._tcp")

    /**
     * 扫一轮，返回去重后的候选（按 IP 排序）。默认等 2.6 秒：
     * mDNS 首次查询要等 1 秒左右的 TTL 退避，SSDP 通常 200ms 内就有回包。
     */
    suspend fun scan(context: Context, timeoutMs: Long = 2_600L): List<Found> = coroutineScope {
        val hits = Collections.synchronizedList(ArrayList<Found>())
        val lock = acquireMulticastLock(context)
        try {
            val ssdp = async(Dispatchers.IO) { runCatching { ssdpScan(hits, timeoutMs) } }
            val mdns = async(Dispatchers.IO) { runCatching { mdnsScan(context, hits, timeoutMs) } }
            ssdp.await()
            mdns.await()
        } finally {
            runCatching { lock?.release() }
        }
        hits.filter { it.host.count { c -> c == '.' } == 3 }
            .distinctBy { it.host }
            .sortedBy { it.host }
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifi.createMulticastLock("speklab-tether-discovery").apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    // ------------------------------------------------------------------ SSDP

    private fun ssdpScan(hits: MutableList<Found>, timeoutMs: Long) {
        DatagramSocket().use { socket ->
            socket.soTimeout = 400
            val target = InetAddress.getByName(SSDP_ADDRESS)
            val deadline = System.currentTimeMillis() + timeoutMs
            var round = 0
            while (System.currentTimeMillis() < deadline) {
                if (round < 3) {
                    round++
                    for (st in SSDP_TARGETS) {
                        val msg = buildString {
                            append("M-SEARCH * HTTP/1.1\r\n")
                            append("HOST: ").append(SSDP_ADDRESS).append(':').append(SSDP_PORT).append("\r\n")
                            append("MAN: \"ssdp:discover\"\r\n")
                            append("MX: 1\r\n")
                            append("ST: ").append(st).append("\r\n\r\n")
                        }.toByteArray()
                        runCatching { socket.send(DatagramPacket(msg, msg.size, target, SSDP_PORT)) }
                    }
                }
                val buf = ByteArray(2048)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return
                }
                val text = String(packet.data, 0, packet.length)
                val host = packet.address?.hostAddress ?: continue
                val st = header(text, "ST") ?: header(text, "NT") ?: ""
                val server = header(text, "SERVER") ?: ""
                val label = when {
                    st.contains("canon", true) || server.contains("canon", true) -> "佳能"
                    st.contains("sony", true) || server.contains("sony", true) -> "索尼"
                    st.contains("nikon", true) || server.contains("nikon", true) -> "尼康"
                    else -> "相机"
                }
                hits.add(Found(label, host, 15740, "SSDP"))
            }
        }
    }

    private fun header(text: String, name: String): String? =
        text.lineSequence()
            .firstOrNull { it.length > name.length + 1 && it.substringBefore(':').trim().equals(name, true) }
            ?.substringAfter(':')
            ?.trim()

    // ------------------------------------------------------------------ mDNS

    private suspend fun mdnsScan(context: Context, hits: MutableList<Found>, timeoutMs: Long) =
        withContext(Dispatchers.IO) {
            val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: return@withContext
            val listeners = ArrayList<NsdManager.DiscoveryListener>()
            for (type in MDNS_TYPES) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) = Unit
                    override fun onServiceLost(service: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        runCatching { nsd.stopServiceDiscovery(this) }
                    }

                    override fun onServiceFound(service: NsdServiceInfo) {
                        // 13+ 的系统里 resolve 是独占的，逐台排队即可；解析失败的机器就跳过。
                        runCatching {
                            nsd.resolveService(service, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                                override fun onServiceResolved(info: NsdServiceInfo) {
                                    val host = info.host?.hostAddress ?: return
                                    hits.add(
                                        Found(
                                            label = info.serviceName?.ifBlank { "相机" } ?: "相机",
                                            host = host,
                                            port = info.port,
                                            via = "mDNS $type",
                                        ),
                                    )
                                }
                            })
                        }
                    }
                }
                listeners.add(listener)
                runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            }
            delay(timeoutMs)
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
}