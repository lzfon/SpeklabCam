package com.spektralab.android.data.tether.nikon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Nikon PTP/IP client. Camera operations stay serial; JPEG decoding runs independently. */
class NikonPtpClient {
    companion object {
        private const val TAG = "NikonPtpClient"
        const val DEFAULT_NIKON_AP_IP = "192.168.1.1"
        const val PTP_PORT = 15740
        private val OP_NIKON_DEVICE_READY = 0x90C8.toShort()
        val defaultInstance = NikonPtpClient()
    }
    enum class ConnectionMode { CAMERA_AP, PHONE_HOTSPOT, ROUTER }
    data class LiveMetrics(val receiveFps: Double = 0.0, val decodeFps: Double = 0.0,
        val jpegKB: Double = 0.0, val payloadMBps: Double = 0.0,
        val requestMs: Double = 0.0, val decodeMs: Double = 0.0,
        val width: Int = 0, val height: Int = 0, val skipped: Long = 0)
    data class PropDesc(val dataType: Int, val writable: Boolean, val currentRaw: Long,
        val enumValues: LongArray, val rangeMin: Long, val rangeMax: Long, val rangeStep: Long) {
        val isEnum get() = enumValues.isNotEmpty()
    }
    interface NikonEventListener {
        fun onConnected() {}
        fun onDisconnected(reason: String) {}
        fun onLog(msg: String) {}
        fun onPhotoReceived(fileName: String, jpegBytes: ByteArray) {}
        suspend fun onAutoJpegReceived(fileName: String, jpegBytes: ByteArray) { onPhotoReceived(fileName, jpegBytes) }
        /** 新照片回传（JPG 与 NEF 都走这一条）；默认转发到旧的 JPG 回调。 */
        suspend fun onAutoFileReceived(fileName: String, bytes: ByteArray) = onAutoJpegReceived(fileName, bytes)
        fun onTransferStatus(message: String) {}
        fun onLiveViewFrame(bitmap: Bitmap) {}
        /** 每收到一次「拍了新照片」事件就回调一次，用给 UI 计本次拍摄张数。 */
        fun onPhotoSeen(handle: Int) {}
        /** 连拍排队模式下暂存的对象数量变化。 */
        fun onPhotosHeld(count: Int) {}
    }
    private class Connection(val command: Socket, val events: Socket, val trace: NikonTrace?) {
        val label = UUID.randomUUID().toString().take(8)
        fun record(channel: String): (String, ByteArray) -> Unit = { direction, bytes -> trace?.packet("$label/$channel", direction, bytes) }
        fun send(socket: Socket, channel: String, bytes: ByteArray) {
            record(channel)("TX_ATTEMPT", bytes)
            socket.outputStream.write(bytes)
            record(channel)("TX_WRITTEN", bytes)
        }
        val photos = Channel<Int>(32)
        /** 连拍排队：已经拍了但刻意不回传的对象，等用户「回传本组」时一次性取。 */
        val heldHandles = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val pendingPhotos = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        /** 已经计过数的对象：事件通道 0x4002 与 0x90c7 轮询会报同一张，靠它去重。 */
        val seenPhotos = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        val deliveredPhotos = LinkedHashSet<Int>()
        var pollEvents = false
        val mutex = Mutex()
        var transaction = 1
        @Volatile var restricted = false
        fun close() { photos.close(); trace?.note("$label CLOSE sockets"); runCatching { command.close() }; runCatching { events.close() } }
    }
    private class CameraResponse(val code: Int) : IOException("相机返回 0x${code.toString(16)}")
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var connection: Connection? = null
    private val lifecycle = Any()
    private var generation = 0L
    val sessionVersion: Long get() = synchronized(lifecycle) { generation }
    val canControlCamera: Boolean get() = connection?.let { !it.restricted } ?: false
    @Volatile var autoTransferJpeg = false
    /** 是否同时接收 RAW（NEF/NRW）。关掉只取机内 JPG。 */
    @Volatile var autoTransferRaw = true
    /** 连拍排队：开着时新拍的照片只记 handle 不下载，等用户点「回传本组」再取。 */
    @Volatile var holdNewPhotos = false
    /** 当前为相机连接绑过的 ConnectivityManager；断开时要把整进程绑定解掉，免得别的流量也被押在相机热点上。 */
    private var boundManager: ConnectivityManager? = null
    private var boundNetwork: android.net.Network? = null
    private var watchJob: Job? = null
    private var liveViewJob: Job? = null
    private val liveControl = Mutex()
    private var activeListener: NikonEventListener? = null
    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()
    private val _isLiveViewActive = MutableStateFlow(false)
    val isLiveViewActive = _isLiveViewActive.asStateFlow()

    /** 机身在 GetDeviceInfo 里自己公布的属性清单；属性体检只走这份，不自己列清单。 */
    @Volatile var declaredProperties: List<Int> = emptyList()
        private set
    private val _liveViewBitmap = MutableStateFlow<Bitmap?>(null)
    val liveViewBitmap = _liveViewBitmap.asStateFlow()

    /* USB 有线通道复用同一套 UI 状态：外部 transport 只能通过这些函数改状态。 */
    fun publishStage(text: String) { _connectionStage.value = text }
    fun publishConnected(value: Boolean) { _isConnected.value = value }
    fun publishCameraLabel(text: String) { _cameraLabel.value = text }
    fun publishLiveView(active: Boolean, bitmap: Bitmap? = null) {
        _isLiveViewActive.value = active
        if (bitmap != null) _liveViewBitmap.value = bitmap
        else if (!active) _liveViewBitmap.value = null
    }
    private val _metrics = MutableStateFlow(LiveMetrics())
    val metrics = _metrics.asStateFlow()
    private val _connectionStage = MutableStateFlow("未连接")
    val connectionStage = _connectionStage.asStateFlow()
    private val _cameraLabel = MutableStateFlow("")
    val cameraLabel = _cameraLabel.asStateFlow()
    @Volatile var lastResponseCode = 0
        private set
    private var cameraIdentity = ""
    private var preferences: android.content.SharedPreferences? = null
    private var hostGuid = UUID.randomUUID()
    private var trace: NikonTrace? = null
    @Synchronized private fun recorder(context: Context): NikonTrace {
        return trace ?: NikonTrace(java.io.File(context.filesDir, "nikon-traces")).also { trace = it }
    }
    private fun environment(context: Context): String = buildString {
        appendLine("Android=${android.os.Build.VERSION.RELEASE} SDK=${android.os.Build.VERSION.SDK_INT} phone=${android.os.Build.MANUFACTURER}/${android.os.Build.MODEL}")
        appendLine("App=${context.packageName} version=${runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()}")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        appendLine("defaultNetwork=${cm.activeNetwork} processBoundNetwork=${cm.boundNetworkForProcess}")
        runCatching { cm.allNetworks.forEach { network ->
            appendLine("network=$network capabilities=${cm.getNetworkCapabilities(network)} links=${cm.getLinkProperties(network)}")
        } }.onFailure { appendLine("networkSnapshotError=$it") }
        runCatching { java.net.NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { iface ->
            appendLine("interface=${iface.name} up=${iface.isUp} addresses=${iface.interfaceAddresses.joinToString()}")
        } }.onFailure { appendLine("interfaceSnapshotError=$it") }
    }
    fun exportDiagnostics(context: Context, output: java.io.OutputStream) {
        val log = recorder(context)
        log.note("EXPORT stage=${_connectionStage.value} mode/session=$generation")
        log.export(output, environment(context))
    }
    fun recordDiagnostic(message: String) { trace?.note("APP $message") }

    fun restorePairingIdentity(context: Context, archive: InputStream): String {
        if (connection != null) throw IOException("请先断开相机连接")
        val recovered = NikonIdentityRecovery.fromArchive(archive)
        val saved = context.applicationContext.getSharedPreferences("nikon_transport", Context.MODE_PRIVATE)
            .edit().putString("hostGuid", recovered.toString()).commit()
        if (!saved) throw IOException("配对身份未能保存")
        hostGuid = recovered
        recorder(context).note("PAIRING_IDENTITY_RESTORED fingerprint=${recovered.toString().take(8)}")
        return recovered.toString().take(8)
    }

    fun startNikonWiWatch(context: Context? = null, cameraIp: String = DEFAULT_NIKON_AP_IP,
        listener: NikonEventListener? = null, mode: ConnectionMode = ConnectionMode.CAMERA_AP) {
        stopNikonWatch()
        val token = synchronized(lifecycle) { activeListener = listener; generation }
        preferences = context?.applicationContext?.getSharedPreferences("nikon_transport", Context.MODE_PRIVATE)
        hostGuid = runCatching { UUID.fromString(preferences?.getString("hostGuid", null)) }.getOrElse {
            UUID.randomUUID().also { preferences?.edit()?.putString("hostGuid", it.toString())?.commit() }
        }
        _metrics.value = LiveMetrics()
        watchJob = scope.launch {
            var own: Connection? = null
            try {
                context?.let { recorder(it).note("BEGIN mode=$mode target=$cameraIp:$PTP_PORT generation=$token\n${environment(it)}") }
                require(cameraIp.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) &&
                    cameraIp.split('.').all { it.toInt() in 0..255 }) { "请输入相机的 IPv4 地址" }
                val address = InetAddress.getByName(cameraIp)
                val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                // 三种无线档统一：在 WIFI 网络里找路由能到相机地址的那一条并绑定；
                // 找不到（含手机热点接入场景）就回退系统默认路由。相机网关常是默认路由，不再排除 isDefaultRoute。
                val wifi = cm?.allNetworks?.firstOrNull { net ->
                    cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                        cm.getLinkProperties(net)?.routes?.any { it.matches(address) } == true
                }
                if (mode == ConnectionMode.CAMERA_AP && wifi != null &&
                    cm?.getNetworkCapabilities(wifi)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                    listener?.onLog("当前 Wi-Fi 能访问互联网，可能是家用路由器。相机热点模式请先连接机身显示的 Wi-Fi，再连接 192.168.1.1。")
                    trace?.note("AP_NETWORK_WARNING wifi=$wifi is validated; target=$cameraIp may be a router")
                }
                val sockets = openSockets(cm, wifi, trace)
                val c = Connection(sockets[0], sockets[1], trace)
                own = c
                synchronized(lifecycle) {
                    if (generation != token) { c.close(); throw CancellationException() }
                    connection = c
                    _connectionStage.value = "正在连接 $cameraIp:$PTP_PORT"
                }
                listener?.onLog("连接方式 $mode，目标 $cameraIp；${if (wifi != null) "使用 Wi-Fi 路由" else "使用系统本地路由"}")
                trace?.note("${c.label} ROUTE selectedNetwork=$wifi mode=$mode target=$address:$PTP_PORT")
                c.command.tcpNoDelay = true
                c.command.soTimeout = 6000
                c.command.connect(InetSocketAddress(address, PTP_PORT), 5000)
                trace?.note("${c.label} TCP_COMMAND_CONNECTED local=${c.command.localSocketAddress} remote=${c.command.remoteSocketAddress}")
                _connectionStage.value = "设备可达，正在握手"
                val name = "SpeklabCam\u0000".toByteArray(Charsets.UTF_16LE)
                val init = ByteBuffer.allocate(16 + name.size + 4).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(hostGuid.mostSignificantBits).putLong(hostGuid.leastSignificantBits)
                    .put(name).putInt(0x10000).array()
                c.send(c.command, "command", PtpIpWire.packet(1, init))
                val ack = PtpIpWire.read(c.command.inputStream, trace = c.record("command"))
                if (PtpIpWire.type(ack) == 5) {
                    val reason = if (ack.size >= 12) PtpIpWire.le(ack).getInt(8) else -1
                    throw IOException(if (reason == 1)
                        "相机拒绝此应用的配对身份 (InitFail 1)。若曾重装或清除应用数据，请从旧日志恢复身份，或在相机上新建配置并重新配对。"
                    else "相机拒绝握手 (InitFail $reason)。请检查相机连接状态后重试")
                }
                if (PtpIpWire.type(ack) != 2 || ack.size < 28) throw IOException("相机握手回复无效")
                val id = PtpIpWire.le(ack).getInt(8)
                cameraIdentity = ack.copyOfRange(12, 28).joinToString("") { "%02x".format(it) }
                c.events.tcpNoDelay = true
                c.events.soTimeout = 5000
                c.events.connect(InetSocketAddress(address, PTP_PORT), 4000)
                trace?.note("${c.label} TCP_EVENT_CONNECTED local=${c.events.localSocketAddress} remote=${c.events.remoteSocketAddress}")
                c.send(c.events, "event", PtpIpWire.packet(3, ByteBuffer.allocate(4)
                    .order(ByteOrder.LITTLE_ENDIAN).putInt(id).array()))
                if (PtpIpWire.type(PtpIpWire.read(c.events.inputStream, trace = c.record("event"))) != 4)
                    throw IOException("事件通道握手失败")
                c.events.soTimeout = 0 // An idle event channel is normal; close() interrupts it.
                val opened = operation(0x1002, intArrayOf(1), expected = c)
                if (opened.response.code != 0x2001) throw CameraResponse(opened.response.code)
                val info = operation(0x1001, expected = c)
                if (info.response.code == 0x2001) {
                    val device = PtpIpWire.deviceInfo(info.data)
                    c.restricted = PtpIpWire.restrictedNikonProfile(device.operations)
                    c.pollEvents = 0x90c7 in device.operations
                    trace?.note("${c.label} CAPABILITIES restricted=${c.restricted} operations=${device.operations.joinToString { "0x" + it.toString(16) }} properties=${device.properties.joinToString { "0x" + it.toString(16) }}")
                    _cameraLabel.value = "${device.model} · ${device.firmware}"
                    declaredProperties = device.properties.sorted()
                    listener?.onLog("相机 ${device.model}，固件 ${device.firmware}，上报 ${device.operations.size} 个命令和 ${device.properties.size} 个属性")
                }
                withContext(Dispatchers.Main) {
                    synchronized(lifecycle) {
                        if (generation != token) throw CancellationException()
                        _isConnected.value = true
                        _connectionStage.value = if (c.restricted) "基础会话已建立；相机仅公布有限命令" else "会话已建立"
                        listener?.onConnected()
                    }
                }
                launch { listenEvents(c) }
                launch { receiveNewPhotos(c, listener) }
                launch { pollPhotoEvents(c) }
                launch {
                    val appMode = runCatching { operation(0x9435, intArrayOf(1), expected = c) }.getOrNull()
                    listener?.onLog("ChangeApplicationMode(0x9435) → 0x${(appMode?.response?.code ?: -1).toString(16)}")
                }
            } catch (e: CancellationException) { own?.close(); throw e
            } catch (e: Exception) {
                trace?.note("CONNECT_ERROR session=${own?.label} stage=${_connectionStage.value} local=${own?.command?.localSocketAddress}\n${e.stackTraceToString()}")
                own?.close()
                withContext(Dispatchers.Main) {
                    synchronized(lifecycle) {
                        if (generation == token) {
                            _connectionStage.value = "连接失败：${e.message}"
                            _isConnected.value = false
                            connection = null
                            listener?.onDisconnected(e.message ?: "连接失败")
                        }
                    }
                }
            }
        }
    }

    /**
     * 建 TCP socket。原来用 `wifi.socketFactory.createSocket()`，在 Android 13+ 的国产 ROM 上经常直接抛
     * `Binding socket to network N failed: EPERM (Operation not permitted)`——这跟凭证、配对都没关系，
     * 纯粹是那条网络不允许这样绑 socket。改成三级降级：
     * 1) 先建普通 socket，再 `network.bindSocket()` 逐条绑；
     * 2) 失败就 `bindProcessToNetwork(network)` 整进程绑（权限路径更宽松）；
     * 3) 两条都不行才回到系统默认路由（此时若相机热点没默认路由，会超时而不是秒失败）。
     */
    private fun openSockets(cm: ConnectivityManager?, wifi: android.net.Network?, trace: NikonTrace?): Array<Socket> {
        val command = Socket()
        val events = Socket()
        if (wifi == null) {
            trace?.note("SOCKET_BIND no matching wifi network; using system default route")
            return arrayOf(command, events)
        }
        val perSocket = runCatching { wifi.bindSocket(command); wifi.bindSocket(events) }
        if (perSocket.isSuccess) {
            boundManager = cm
            boundNetwork = wifi
            trace?.note("SOCKET_BIND per_socket ok network=$wifi")
            return arrayOf(command, events)
        }
        trace?.note("SOCKET_BIND per_socket failed: ${perSocket.exceptionOrNull()?.message}; fallback to bindProcessToNetwork")
        val processBind = runCatching { cm?.bindProcessToNetwork(wifi) != null }
        if (processBind.isSuccess) {
            boundManager = cm
            boundNetwork = wifi
            trace?.note("SOCKET_BIND process ok network=$wifi")
        } else {
            trace?.note("SOCKET_BIND process failed: ${processBind.exceptionOrNull()?.message}; using default route")
        }
        return arrayOf(command, events)
    }

    /** 断开时解除整进程绑定，别让相机热点的死路由把 App 其它网络也押死。 */
    private fun releaseBoundNetwork() {
        if (boundNetwork == null) return
        runCatching { boundManager?.bindProcessToNetwork(null) }
        trace?.note("SOCKET_BIND released network=$boundNetwork")
        boundNetwork = null
    }

    fun stopNikonWatch() {
        trace?.note("STOP requested stage=${_connectionStage.value}")
        synchronized(lifecycle) {
            generation++
            _isConnected.value = false
            _isLiveViewActive.value = false
            connection?.close() // Close synchronously so an old job cannot close a newer connection.
            connection = null
            watchJob?.cancel(); watchJob = null
            liveViewJob?.cancel(); liveViewJob = null
            _liveViewBitmap.value = null
            _metrics.value = LiveMetrics()
            _connectionStage.value = "未连接"
            _cameraLabel.value = ""
        }
        releaseBoundNetwork()
    }

    private fun transportFailed(c: Connection, reason: String) {
        c.trace?.note("${c.label} TRANSPORT_FAILED $reason")
        synchronized(lifecycle) {
            c.close()
            if (connection !== c) return
            connection = null
            _isConnected.value = false
            _isLiveViewActive.value = false
            _liveViewBitmap.value = null
            _connectionStage.value = "连接中断：$reason"
            liveViewJob?.cancel()
            activeListener?.onDisconnected(reason)
        }
    }

    private suspend fun operation(code: Int, params: IntArray = intArrayOf(), data: ByteArray? = null,
        expected: Connection? = connection): PtpIpWire.Result {
        val c = expected ?: throw IOException("尚未连接相机")
        return c.mutex.withLock {
            // Once sent, drain the entire transaction even if the caller is cancelled.
            withContext(Dispatchers.IO + NonCancellable) {
                if (connection !== c) throw IOException("连接已更换")
                if (c.restricted && code !in setOf(0x1001, 0x1002, 0x1003, 0x952b, 0x935a)) {
                    c.trace?.note("${c.label} OP_BLOCKED restricted profile opcode=0x${code.toString(16)}")
                    throw IOException("相机当前仅公布有限命令；已暂停控制操作，等待配对流程验证")
                }
                try {
                    val sampled = code != 0x9203 && code != 0x9428 || c.transaction % 30 == 0
                    val startedAt = System.nanoTime()
                    if (sampled) c.trace?.note("${c.label} OP_BEGIN opcode=0x${code.toString(16)} transaction=${c.transaction} params=${params.joinToString()} outbound=${data?.size ?: 0}")
                    val timeout = when (code) { 0x9203, 0x9428 -> 4000L; 0x1009 -> 90000L; else -> 12000L }
                    val deadline = System.nanoTime() + timeout * 1_000_000
                    val result = PtpIpWire.transaction(c.command.inputStream, c.command.outputStream,
                        c.transaction++, code, params, data,
                        if (code == 0x9203 || code == 0x9428) 16 * 1024 * 1024 else PtpIpWire.MAX_DATA, trace = { direction, bytes ->
                            if (sampled || direction.startsWith("RX_PARTIAL") || direction == "RX_INVALID_HEADER")
                                c.record("command")(direction, bytes)
                        }) {
                        c.command.soTimeout = PtpIpWire.remainingMillis(deadline)
                    }
                    val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                    if ((code == 0x9203 || code == 0x9428) && (elapsedMs >= 250 || result.response.code != 0x2001))
                        c.trace?.note("${c.label} FRAME_RESULT transaction=${result.response.transaction} code=0x${result.response.code.toString(16)} bytes=${result.data.size} elapsedMs=$elapsedMs")
                    result
                } catch (e: IOException) {
                    c.trace?.note("${c.label} OP_ERROR opcode=0x${code.toString(16)}\n${e.stackTraceToString()}")
                    transportFailed(c, e.message ?: "网络异常")
                    throw e
                }
            }
        }
    }

    private suspend fun sendOperation(opCode: Short, params: IntArray = intArrayOf()): ByteArray? {
        val result = operation(opCode.toInt() and 0xffff, params)
        if (result.response.code != 0x2001) throw CameraResponse(result.response.code)
        return result.data
    }

    private fun listenEvents(c: Connection) {
        try {
            while (connection === c && !c.events.isClosed) {
                val packet = PtpIpWire.read(c.events.inputStream, trace = c.record("event"))
                when (PtpIpWire.type(packet)) {
                    8 -> {
                        val event = PtpIpWire.response(packet, 8)
                        event.parameters.firstOrNull()?.let { photoEvent(c, event.code, it) }
                    }
                    13 -> { c.send(c.events, "event", PtpIpWire.packet(14)); c.events.outputStream.flush() }
                }
            }
        } catch (e: Exception) {
            c.trace?.note("${c.label} EVENT_ERROR\n${e.stackTraceToString()}")
            if (connection === c) transportFailed(c, "事件通道中断：${e.message}")
        }
    }

    private fun photoEvent(c: Connection, code: Int, handle: Int) {
        if (code != 0x4002 && code != 0xc101) return
        if (connection !== c || handle == 0) return
        c.trace?.note("${c.label} PHOTO_EVENT code=0x${code.toString(16)} handle=$handle hold=$holdNewPhotos enabled=$autoTransferJpeg")
        // 同一次快门会被事件通道（0x4002）和 0x90c7 轮询（0xc101）各报一次，30 秒内同 handle 只算一张。
        val now = System.currentTimeMillis()
        val last = c.seenPhotos[handle]
        if (last != null && now - last < 30_000L) return
        c.seenPhotos[handle] = now
        if (c.seenPhotos.size > 512) {
            val oldest = c.seenPhotos.entries.minByOrNull { it.value }?.key
            if (oldest != null) c.seenPhotos.remove(oldest)
        }
        // 只要事件来了就记一次快门（不管最终回不回传），UI 用它显示「本次拍摄」张数。
        activeListener?.onPhotoSeen(handle)
        // 连拍排队只在取景打开时生效：拍完只记对象不下载，等用户点「回传本组」再取。
        if (holdNewPhotos && _isLiveViewActive.value) {
            if (c.heldHandles.add(handle)) {
                activeListener?.onPhotosHeld(c.heldHandles.size)
                activeListener?.onTransferStatus("已拍摄，暂存机身（待回传 ${c.heldHandles.size} 张）")
            }
            return
        }
        if (!autoTransferJpeg) return
        if (!c.pendingPhotos.add(handle)) return
        if (c.photos.trySend(handle).isFailure) {
            c.pendingPhotos.remove(handle)
            activeListener?.onTransferStatus("回传队列已满，请暂缓拍摄")
        }
    }

    private suspend fun pollPhotoEvents(c: Connection) {
        while (connection === c) {
            delay(2000)
            val enabled = autoTransferJpeg
            if (c.pollEvents && !c.restricted) {
                try {
                    val result = operation(0x90c7, expected = c)
                    if (result.response.code == 0x2001) {
                        val events = NikonPhotoEvents.parse(result.data)
                        // Drain while disabled as well, so stale events do not accumulate.
                        if (enabled) events.forEach { photoEvent(c, it.first, it.second) }
                    } else if (result.response.code != 0x2019) {
                        c.pollEvents = false
                        activeListener?.onLog("新照片轮询不受支持：0x${result.response.code.toString(16)}，保留事件通道监听")
                    }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    c.pollEvents = false
                    activeListener?.onTransferStatus("照片事件读取失败：${e.message}")
                }
            }
        }
    }

    private suspend fun receiveNewPhotos(c: Connection, listener: NikonEventListener?) {
        for (handle in c.photos) {
            if (connection !== c) return
            downloadHandle(c, handle, listener)
        }
    }

    /** 连拍排队：把暂存在机身的这一组一次取回，返回成功保存的个数。 */    suspend fun downloadHeld(listener: NikonEventListener? = activeListener): Int {        val c = connection ?: return 0
        var saved = 0
        while (connection === c) {
            val handle = c.heldHandles.poll() ?: break
            if (downloadHandle(c, handle, listener)) saved++
            activeListener?.onPhotosHeld(c.heldHandles.size)
        }
        return saved
    }

    /** 当前暂存在机身、尚未下载的对象个数。 */
    fun heldCountNow(): Int = connection?.heldHandles?.size ?: 0

    private suspend fun downloadHandle(c: Connection, handle: Int, listener: NikonEventListener?): Boolean {
        if (connection !== c || handle in c.deliveredPhotos) return false
        var resume = false
        try {
                listener?.onTransferStatus("发现新照片，正在读取…")
                resume = _isLiveViewActive.value
                if (resume) stopForStorage(c)
                var info = operation(0x1008, intArrayOf(handle), expected = c)
                // ObjectAdded may arrive while the JPEG is still being written to the card.
                repeat(3) {
                    if (info.response.code == 0x2019) {
                        delay(350)
                        info = operation(0x1008, intArrayOf(handle), expected = c)
                    }
                }
                var name = "Nikon_${System.currentTimeMillis()}_${handle.toUInt()}.jpg"
                var metaFormat = -1
                if (info.response.code == 0x2001) {
                    metaFormat = NikonPhotoEvents.formatCode(info.data) ?: -1
                    val jpeg = NikonPhotoEvents.jpegName(info.data)
                    val raw = if (jpeg == null) NikonPhotoEvents.rawName(info.data) else null
                    val metadata: String? = jpeg ?: raw
                    if (!metadata.isNullOrBlank()) name = metadata
                    // 关联/目录对象不是可保存的照片，不进入下载。
                    if (metaFormat == NikonPhotoEvents.FORMAT_ASSOCIATION) {
                        c.trace?.note("${c.label} AUTO_SKIP_ASSOCIATION handle=$handle format=0x${metaFormat.toString(16)} name=$name info=${NikonPhotoEvents.hexHead(info.data)}")
                        listener?.onLog("跳过关联对象 $name（格式 0x${metaFormat.toString(16)}）")
                        return false
                    }
                } else if (info.response.code != 0x200f) throw CameraResponse(info.response.code)
                // Some STA profiles deny metadata: try the specific newly announced object only.
                var photo = operation(0x1009, intArrayOf(handle), expected = c)
                repeat(2) {
                    if (photo.response.code == 0x2019) {
                        delay(350)
                        photo = operation(0x1009, intArrayOf(handle), expected = c)
                    }
                }
                if (photo.response.code == 0x200f) {
                    throw IOException("相机拒绝读取新照片；请检查机身“连接到计算机→选项→自动上传”")
                }
                if (photo.response.code != 0x2001) throw CameraResponse(photo.response.code)
                val bytes = photo.data
                val isJpeg = NikonPhotoEvents.isJpeg(bytes)
                val isRaw = NikonPhotoEvents.isRaw(bytes)
                when {
                    isRaw && !autoTransferRaw -> {
                        c.trace?.note("${c.label} AUTO_SKIP_RAW_DISABLED handle=$handle bytes=${bytes.size} metaFormat=0x${metaFormat.toString(16)}")
                        listener?.onLog("RAW 回传已关闭，跳过 $name")
                        return false
                    }
                    !isJpeg && !isRaw -> {
                        c.trace?.note("${c.label} AUTO_SKIP_UNKNOWN handle=$handle metaFormat=0x${metaFormat.toString(16)} bytes=${bytes.size} infoHead=${NikonPhotoEvents.hexHead(info.data)} fileHead=${NikonPhotoEvents.hexHead(bytes)}")
                        listener?.onLog("跳过无法识别的对象 $name（格式 0x${metaFormat.toString(16)}，头 ${NikonPhotoEvents.hexHead(bytes, 8)}）")
                        return false
                    }
                }
                if (!isJpeg && name.substringAfterLast('.', "").uppercase() !in setOf("NEF", "NRW")) {
                    name = name.substringBeforeLast('.', name) + ".nef"
                }
                if (connection !== c) return false
                listener?.onTransferStatus(if (isJpeg) "JPG 已下载，正在保存…" else "RAW 已下载，正在保存…")
                listener?.onAutoFileReceived(name, bytes)
                c.deliveredPhotos.add(handle)
                if (c.deliveredPhotos.size > 256) c.deliveredPhotos.remove(c.deliveredPhotos.first())
                // Nikon SDRAM may reuse its handle for the next exposure.
                if ((handle ushr 16) == 0xffff) c.deliveredPhotos.remove(handle)
                c.trace?.note("${c.label} AUTO_FILE_ACCEPTED handle=$handle bytes=${bytes.size} raw=${!isJpeg} metaFormat=0x${metaFormat.toString(16)}")
                listener?.onTransferStatus((if (isJpeg) "JPG" else "RAW") + " 已接收并暂存：$name")
                return true
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                c.trace?.note("${c.label} AUTO_JPEG_FAILED handle=$handle ${e.message}")
                listener?.onTransferStatus("JPG 回传失败：${e.message}")
                listener?.onLog("JPG 回传失败：${e.message}")
                return false
            } finally {
                c.pendingPhotos.remove(handle)
                if (resume && connection === c && _isConnected.value) startLiveView()
            }
    }

    private suspend fun ready(c: Connection) {
        repeat(40) {
            val response = operation(OP_NIKON_DEVICE_READY.toInt() and 0xffff, expected = c).response.code
            if (response == 0x2001 || response == 0x2005) return
            if (response != 0x2019) throw CameraResponse(response)
            delay(25)
        }
        throw IOException("相机持续忙碌")
    }

    fun startLiveView() {
        val c = connection ?: return
        if (c.restricted) {
            activeListener?.onLog("当前受限会话不发送取景命令，请先完成配对验证")
            return
        }
        if (!_isConnected.value) return
        scope.launch {
            liveControl.withLock {
                if (connection !== c || liveViewJob?.isActive == true) return@withLock
                _isLiveViewActive.value = true
                liveViewJob = scope.launch { runLiveView(c) }
            }
        }
    }

    private suspend fun runLiveView(c: Connection) = coroutineScope {
        val frames = Channel<ByteArray>(Channel.CONFLATED)
        val received = AtomicLong(); val decoded = AtomicLong(); val bytes = AtomicLong()
        val requestNanos = AtomicLong(); val decodeNanos = AtomicLong()
        var width = 0; var height = 0
        val decoder = launch(Dispatchers.Default) {
            for (jpeg in frames) {
                val start = System.nanoTime()
                val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
                decodeNanos.addAndGet(System.nanoTime() - start)
                decoded.incrementAndGet()
                width = bitmap.width; height = bitmap.height
                if (connection === c && _isLiveViewActive.value) _liveViewBitmap.value = bitmap
            }
        }
        val reporter = launch {
            var lastReceived = 0L; var lastDecoded = 0L; var lastBytes = 0L
            var lastRequest = 0L; var lastDecode = 0L; var lastTime = System.nanoTime()
            while (isActive) {
                delay(1000)
                val now = System.nanoTime(); val seconds = (now - lastTime) / 1e9
                val r = received.get(); val d = decoded.get(); val b = bytes.get()
                val rq = requestNanos.get(); val dq = decodeNanos.get()
                if (connection === c) _metrics.value = LiveMetrics(
                    (r-lastReceived)/seconds, (d-lastDecoded)/seconds,
                    (b-lastBytes).toDouble()/(r-lastReceived).coerceAtLeast(1)/1024,
                    (b-lastBytes)/seconds/1_000_000,
                    (rq-lastRequest).toDouble()/(r-lastReceived).coerceAtLeast(1)/1e6,
                    (dq-lastDecode).toDouble()/(d-lastDecoded).coerceAtLeast(1)/1e6,
                    width, height, (r-d-1).coerceAtLeast(0))
                if (connection === c) c.trace?.note("${c.label} LIVE_METRICS ${_metrics.value}")
                lastReceived=r; lastDecoded=d; lastBytes=b; lastRequest=rq; lastDecode=dq; lastTime=now
            }
        }
        try {
            val started = operation(0x9201, expected = c).response.code
            if (started != 0x2001 && started != 0x2019) throw CameraResponse(started)
            runCatching { ready(c) }
            var retries = 0
            var reactivations = 0
            var badImages = 0
            while (isActive && connection === c && _isLiveViewActive.value) {
                val start = System.nanoTime()
                val exFrame = runCatching { operation(0x9428, expected = c) }.getOrNull()
                val result = if (exFrame != null && exFrame.response.code == 0x2001) exFrame
                else operation(0x9203, expected = c)
                when (result.response.code) {
                    0x2001 -> {
                        retries = 0
                        val raw = result.data
                        var begin = -1
                        for (i in 0 until raw.size-1) {
                            if (raw[i] == 0xff.toByte() && raw[i+1] == 0xd8.toByte()) { begin=i; break }
                        }
                        var end = -1
                        // Search backward: EXIF thumbnails may contain an earlier EOI marker.
                        for (i in raw.size-2 downTo (begin+2).coerceAtLeast(0)) {
                            if (raw[i] == 0xff.toByte() && raw[i+1] == 0xd9.toByte()) { end=i+2; break }
                        }
                        if (begin < 0 || end <= begin) {
                            if (++badImages >= 10) throw IOException("相机连续返回无效取景图像")
                            delay(10); continue
                        }
                        badImages=0
                        val jpeg = raw.copyOfRange(begin, end)
                        requestNanos.addAndGet(System.nanoTime()-start)
                        received.incrementAndGet(); bytes.addAndGet(jpeg.size.toLong())
                        frames.trySend(jpeg)
                        _connectionStage.value = "实时取景中"
                        yield() // No additional fixed per-frame sleep.
                    }
                    0x2019, 0xa004 -> {
                        if (++retries > 100) throw IOException("相机持续忙碌，取景已暂停")
                        delay(20)
                    }
                    0xa00b -> {
                        if (++reactivations > 3) throw IOException("相机无法保持取景状态")
                        val restarted = operation(0x9201, expected = c).response.code
                        if (restarted != 0x2001 && restarted != 0x2019) throw CameraResponse(restarted)
                        runCatching { ready(c) }
                    }
                    else -> throw CameraResponse(result.response.code)
                }
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (connection === c) {
                activeListener?.onLog("取景未开启：${e.message}")
                c.trace?.note("${c.label} LIVEVIEW_FAILED ${e.message}")
            }
        } finally {
            frames.close(); decoder.cancel(); reporter.cancel()
            if (connection === c) _isLiveViewActive.value = false
        }
    }

    private suspend fun pauseFrames() {
        liveControl.withLock {
            _isLiveViewActive.value = false
            liveViewJob?.cancelAndJoin()
            liveViewJob = null
        }
    }

    fun stopLiveView() {
        val c = connection ?: return
        scope.launch {
            liveControl.withLock {
                _isLiveViewActive.value = false
                liveViewJob?.cancelAndJoin(); liveViewJob = null
                if (connection === c) runCatching { operation(0x9202, expected = c) }
                if (connection === c) _connectionStage.value = "已连接，取景已暂停"
            }
        }
    }

    private fun control(code: Int, params: IntArray = intArrayOf()) {
        val c = connection ?: return
        scope.launch {
            try {
                val result = operation(code, params, expected = c)
                if (result.response.code != 0x2001) throw CameraResponse(result.response.code)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { activeListener?.onLog("操作失败：${e.message}") }
        }
    }
    fun triggerCapture() = control(0x9207, intArrayOf(-1, 0))

    /** 遥控按快门（同步版，返回相机响应码：0x2001 成功、0x200f 被拒、0x2019 忙）。 */
    suspend fun captureNow(): Int = withContext(Dispatchers.IO) {
        val c = connection ?: return@withContext -1
        runCatching { ready(c) }
        var code = -3
        runCatching {
            repeat(3) {
                val r = operation(0x9207, intArrayOf(-1, 0), expected = c)
                code = r.response.code
                c.trace?.note("${c.label} CAPTURE code=0x${code.toString(16)}")
                if (code != 0x2019) return@runCatching
                delay(300)
            }
        }
        code
    }

    fun triggerAf() = control(0x90c1)

    /**
     * 取景状态下点画面自动对焦。
     * 0x9206 (SetAfAreaPosition) 的参数编码各家固件不一样，这里依次尝试：像素坐标 → 千分比 → 像素坐标带 storage。
     * 返回相机响应码（0x2001 成功、0x2005 不支持、0x200f 被拒）。
     */
    /** 打印相机 GetDeviceInfo：机型、固件、是否列出 0x9206 / 0x90c1 / 0x1007，以及全部尼康私有操作码。 */
    suspend fun dumpDeviceInfo(): String? = withContext(Dispatchers.IO) {
        val c = connection ?: return@withContext null
        val r = runCatching { operation(0x1002, expected = c) }.getOrNull() ?: return@withContext null
        if (r.response.code != 0x2001) {
            activeListener?.onLog("GetDeviceInfo 0x${r.response.code.toString(16)}")
            return@withContext null
        }
        val b = r.data ?: return@withContext null
        var p = 0
        fun u8(): Int = if (p < b.size) (b[p++].toInt() and 0xFF) else 0
        fun u16(): Int { val lo = u8(); val hi = u8(); return lo or (hi shl 8) }
        fun u32(): Int { val a = u8(); val b2 = u8(); val b3 = u8(); val b4 = u8(); return a or (b2 shl 8) or (b3 shl 16) or (b4 shl 24) }
        fun str(): String {
            val n = u8()
            if (n <= 0 || p + n > b.size) return ""
            val s = runCatching { String(b, p, n, Charsets.UTF_16LE) }.getOrDefault("")
            p += n
            return s.filter { it.code in 32..126 || it.code in 0x4e00..0x9fff }.trim()
        }
        fun skipArray() { val n = u32(); repeat(n.coerceIn(0, 2000)) { u16() } }
        val summary = runCatching {
            u16(); u32(); u16(); str(); u16()
            val opCount = u32()
            val ops = mutableListOf<Int>()
            repeat(opCount.coerceIn(0, 1000)) { ops.add(u16()) }
            skipArray(); skipArray(); skipArray(); skipArray()
            val maker = str(); val model = str(); val ver = str()
            val nikon = ops.filter { it >= 0x9000 }.map { "0x" + it.toString(16) }
            fun flag(code: Int) = if (code in ops) "有" else "无"
            val head = "设备 ${maker.ifBlank { "?" }} ${model.ifBlank { "?" }} 固件 ${ver.ifBlank { "?" }}｜操作 ${ops.size} 条" +
                "｜0x9206=${flag(0x9206)} 0x90c1=${flag(0x90c1)} 0x1007=${flag(0x1007)} 0x9207=${flag(0x9207)}"
            val lines = nikon.chunked(9).map { "尼康操作：" + it.joinToString(" ") }
            (listOf(head) + lines).joinToString("\n")
        }.getOrNull() ?: "GetDeviceInfo 解析失败"
        activeListener?.onLog(summary)
        summary
    }
    suspend fun focusAt(nx: Float, ny: Float, pixelW: Int, pixelH: Int): Int = withContext(Dispatchers.IO) {
        val c = connection ?: return@withContext -1
        if (!_isLiveViewActive.value) {
            activeListener?.onLog("触摸对焦：取景未开启")
            return@withContext -2
        }
        if (c.restricted) return@withContext -3
        val fx = nx.coerceIn(0f, 1f)
        val fy = ny.coerceIn(0f, 1f)
        val px = (fx * pixelW).toInt().coerceAtLeast(0)
        val py = (fy * pixelH).toInt().coerceAtLeast(0)
        var code = -4
        // 参考 NikonCameraControl(Nini) 的已验证实现：移动对焦区域用 0x9205，参数是当前取景 JPEG 的像素坐标
        val attempts = listOf(
            Triple(0x9205, intArrayOf(px, py), "0x9205 像素"),
            Triple(0x9205, intArrayOf((fx * 1000).toInt(), (fy * 1000).toInt()), "0x9205 千分比"),
            Triple(0x9206, intArrayOf(px, py), "0x9206 像素"),
            Triple(0x9206, intArrayOf((fx * 1000).toInt(), (fy * 1000).toInt()), "0x9206 千分比"),
            Triple(0x9205, intArrayOf(px, pixelH - py), "0x9205 翻转Y"),
        )
        for ((index, trial) in attempts.withIndex()) {
            val (op, params, label) = trial
            val r = runCatching { operation(op, params, expected = c) }.getOrNull()
            val rc = r?.response?.code ?: -4
            activeListener?.onLog("触摸对焦 第${index + 1}种 ${label} ${params.joinToString()} → 0x${rc.toString(16)}")
            code = rc
            if (rc == 0x2001) break
            if (rc == 0x2005) continue
        }
        if (code == 0x2001) {
            for ((i, afParams) in listOf(intArrayOf(), intArrayOf(0), intArrayOf(-1)).withIndex()) {
                val af = runCatching { operation(0x90c1, afParams, expected = c) }.getOrNull()
                val ac = af?.response?.code ?: -4
                activeListener?.onLog("AF 驱动 第${i + 1}种参数 ${afParams.joinToString()} → 0x${ac.toString(16)}")
                if (ac == 0x2001 || ac == 0x2005 || ac == 0x200f) break
            }
        }
        code
    }
    fun setFocusPoint(normX: Float, normY: Float) = control(0x9206,
        intArrayOf((normX.coerceIn(0f,1f)*1000).toInt(), (normY.coerceIn(0f,1f)*1000).toInt()))
    fun toggleMovieRecord(startRecord: Boolean) = control(if (startRecord) 0x920a else 0x920b)

    fun rememberOriginalCompression(value: Long, version: Long) = synchronized(lifecycle) {
        sessionFor(version)
        val key = "compression_$cameraIdentity"
        if (preferences?.contains(key) != true && preferences?.edit()?.putLong(key, value)?.commit() != true)
            throw IOException("无法保存原始压缩值，已取消修改")
    }
    fun originalCompression(): Long? {
        val key = "compression_$cameraIdentity"
        return if (preferences?.contains(key) == true) preferences?.getLong(key, 0) else null
    }
    fun clearOriginalCompression() { preferences?.edit()?.remove("compression_$cameraIdentity")?.apply() }

    private fun sessionFor(version: Long): Connection = synchronized(lifecycle) {
        if (version != generation) throw IOException("连接已更换，取消旧会话的压缩设置")
        connection ?: throw IOException("相机已断开")
    }
    private suspend fun stopForStorage(c: Connection) {
        pauseFrames()
        val stopped = operation(0x9202, expected = c).response.code
        c.trace?.note("${c.label} STORAGE_END_LIVE_VIEW response=0x${stopped.toString(16)}")
        if (stopped != 0x2001 && stopped != 0xa00b) throw CameraResponse(stopped)
        ready(c)
        _connectionStage.value = "正在读取 SD 卡，取景暂时停止"
    }
    // Protocol sequence corroborated by open-nikonz/zf-capture-one-helper pairing fixtures.
    // Z30 compatibility remains experimental; user must compare the camera's displayed code.
    suspend fun beginPairing(version: Long): String {
        val c = sessionFor(version)
        if (!c.restricted) throw IOException("当前会话不是已识别的待配对能力状态")
        val result = operation(0x952b, expected = c)
        if (result.response.code != 0x2001) throw CameraResponse(result.response.code)
        return PtpIpWire.pairingCode(result.data)
    }
    suspend fun confirmPairing(version: Long) {
        val c = sessionFor(version)
        if (!c.restricted) throw IOException("配对会话状态已变化")
        val result = operation(0x935a, intArrayOf(0x2001), expected = c)
        if (result.response.code != 0x2001) throw CameraResponse(result.response.code)
        c.trace?.note("PAIR_SUBMIT_OK; waiting for user to finish wizard on camera; reconnect required")
    }
    suspend fun readCompression(version: Long): Long {
        val r = operation(0x1015, intArrayOf(0xd1bc), expected = sessionFor(version))
        if (r.response.code != 0x2001) throw CameraResponse(r.response.code)
        if (r.data.size != 1) throw IOException("压缩属性不是预期的单字节值")
        return r.data[0].toLong() and 0xff
    }
    suspend fun writeCompression(version: Long, value: Long): Boolean {
        require(value in 0..255)
        val r = operation(0x1016, intArrayOf(0xd1bc), byteArrayOf(value.toByte()), sessionFor(version))
        lastResponseCode = r.response.code
        return r.response.code == 0x2001
    }

    // ========== 🎛️ 相机属性 读取/设置/描述 (PTP 标准操作码) ==========
    // PTP 属性码常量表 (定义为顶层常量，避免 companion object 冲突)
    private val PROP_SHUTTER_SPEED: Short = 0x500D.toShort()
    private val PROP_FNUMBER: Short = 0x5007.toShort()
    private val PROP_ISO: Short = 0x500F.toShort()
    private val PROP_EXPOSURE_PROGRAM: Short = 0x500E.toShort()
    private val PROP_EXPOSURE_BIAS: Short = 0x5010.toShort()  // 曝光补偿，int16
    private val PROP_WHITE_BALANCE: Short = 0x5005.toShort()
    // 尼康专用属性码
    private val PROP_NIKON_AF_MODE: Short = 0xD161.toShort()  // AF-S / AF-C / MF

    /** 对焦四档的标准码（MF=1、AF-S/AF-C/AF-A=0x8010/11/12），用来在机身公布的属性里认对焦档表。 */
    private val AF_MODE_CODES = setOf(1L, 32784L, 32785L, 32786L)

    /** 本轮会话里已经试通的对焦写法（属性码），记住就不再逐项撞一遍。 */
    @Volatile private var rememberedFocusTarget: Int? = null


    /** 联机参数面板可读的属性：曝光四项 + 曝光模式 + 对焦/测光/白平衡 + 画质/尺寸/释放/定时。 */
    val PANEL_PROPERTIES: List<Short> = listOf(
        PROP_FNUMBER, PROP_SHUTTER_SPEED, PROP_ISO, PROP_EXPOSURE_BIAS, PROP_EXPOSURE_PROGRAM,
        0x500A.toShort(),   // 对焦模式
        0x500B.toShort(),   // 测光模式
        0x5005.toShort(),   // 白平衡
        0x5004.toShort(),   // 图像品质/压缩
        0x5003.toShort(),   // 图像尺寸
        0x5013.toShort(),   // 释放/驱动模式
        0xD063.toShort(),   // 自拍定时
        0xD0F0.toShort(),   // 对焦区域（候选位 1）
        0xD0F3.toShort(),   // 对焦区域（候选位 2）
        0xD056.toShort(),   // 对焦区域（候选位 3）



    )

    /**
     * 📖 从相机读取指定属性的当前值 (GetDevicePropValue, OpCode 0x1015)
     * @return 属性值的原始字节数组, 无则 null
     */
    suspend fun getDevicePropValue(propCode: Short): ByteArray? = withContext(Dispatchers.IO) {
        if (!_isConnected.value) return@withContext null
        try {
            val resp = sendOperation(0x1015.toShort(), intArrayOf(propCode.toInt() and 0xFFFF))
            if (resp != null && resp.isNotEmpty()) {
                return@withContext resp
            }
            return@withContext null
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            Log.e(TAG, "读取属性失败: 0x${"%04X".format(propCode.toInt() and 0xFFFF)}", e)
            return@withContext null
        }
    }

    /**
     * ⚙️ 向相机设置指定属性值 (SetDevicePropValue, OpCode 0x1016)
     * @param propCode 属性码 (如 0x500D=快门 0x5007=光圈)
     * @param valueBytes 要设置的值的字节表示
     * @return true=设置成功
     */
    suspend fun setDevicePropValue(propCode: Short, valueBytes: ByteArray): Boolean {
        if (!_isConnected.value) return false
        val result = operation(0x1016, intArrayOf(propCode.toInt() and 0xffff), valueBytes)
        lastResponseCode = result.response.code
        return result.response.code == 0x2001
    }

    /**
     * 便捷方法: 设置 UINT32 类型的属性值     */
    suspend fun setDevicePropValueUint32(propCode: Short, value: Int): Boolean {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(value)
        return setDevicePropValue(propCode, buf.array())
    }

    /**
     * 便捷方法: 设置 UINT16 类型的属性值     */
    suspend fun setDevicePropValueUint16(propCode: Short, value: Short): Boolean {
        val buf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(value)
        return setDevicePropValue(propCode, buf.array())
    }

    /**
     * 便捷方法: 设置 UINT8 类型的属性值     */
    suspend fun setDevicePropValueUint8(propCode: Short, value: Byte): Boolean {
        return setDevicePropValue(propCode, byteArrayOf(value))
    }

    /**
     * 📋 获取属性描述 (GetDevicePropDesc, OpCode 0x1014)
     * 返回包含当前值、默认值、可选范围的原始字节数组
     */
    suspend fun getDevicePropDesc(propCode: Short): ByteArray? = withContext(Dispatchers.IO) {
        if (!_isConnected.value) return@withContext null
        try {
            val resp = sendOperation(0x1014.toShort(), intArrayOf(propCode.toInt() and 0xFFFF))
            if (resp != null && resp.isNotEmpty()) {
                return@withContext resp
            }
            return@withContext null
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            Log.e(TAG, "获取属性描述失败: 0x${"%04X".format(propCode.toInt() and 0xFFFF)}", e)
            return@withContext null
        }
    }

    /** PTP 数据类型码与字节宽度；0xFFFF 一类异常码返回 0，表示机身没声明。 */
    private fun ptpTypeSize(dataType: Int): Int = when (dataType) {
        0x0001, 0x0002 -> 1
        0x0003, 0x0004 -> 2
        0x0005, 0x0006 -> 4
        0x0007, 0x0008 -> 8
        else -> 0
    }

    /**
     * 机身没声明类型码时的宽度，口径与参考实现（妮妮 encodePropValue）一致：
     * Z 系把这些属性都按 UINT16 报，少数私有位是 UINT8，其余按 4 字节。
     */
    private fun fallbackWidth(code: Int): Int = when (code and 0xffff) {
        0xD10B, 0xD1A6, 0xD1F0 -> 1
        0x5001, 0x5003, 0x5004, 0x5005, 0x5007, 0x5008, 0x500A, 0x500B, 0x500C,
        0x500E, 0x500F, 0x5013, 0x5018, 0xD063, 0xD0F5, 0xD1AC -> 2
        else -> 4
    }

    /** 下发值的字节宽度：先按机身声明的类型码，声明无效再按参考实现的宽度表。 */
    private fun writeWidthFor(code: Int, dataType: Int): Int = when (code and 0xffff) {
        0x5010 -> 2   // 曝光补偿固定小端 2 字节有符号
        0x500D -> 4   // 快门按 100µs 单位、4 字节下发
        else -> ptpTypeSize(dataType).takeIf { it > 0 } ?: fallbackWidth(code)
    }

    private fun readLeRaw(bytes: ByteArray, offset: Int, size: Int): Long {
        if (offset < 0 || offset + size > bytes.size) return 0L
        var v = 0L
        for (i in 0 until size) {
            v = v or ((bytes[offset + i].toLong() and 0xFF) shl (8 * i))
        }
        return v
    }

    /**
     * 机身把对焦/画质的类型码报成 0xFFFF，通用解析器在这种情况下要求"整段刚好读完"，
     * 尼康末尾常带 padding，于是整条描述被丢掉；而且试解析按有符号读，0x8010 以上的档位
     * （AF-S/AF-C/AF-A、RAW+JPEG）会变成负数，档位表就全认不出来了。
     * 这里按"声明宽度未知时视作 2 字节 + 无符号 + 不要求读完"再解析一遍，把机身真正的
     * 可写位、当前值、枚举表捞出来。
     */
    private fun lenientDesc(bytes: ByteArray): PropDesc? {
        if (bytes.size < 6) return null
        val type = (bytes[2].toInt() and 0xff) or ((bytes[3].toInt() and 0xff) shl 8)
        // 可写位（getSet）紧跟在 code/type 之后，偏移固定，跟宽度无关，最可信。
        val writable = (bytes[4].toInt() and 0xff) == 1
        val size = ptpTypeSize(type).takeIf { it > 0 } ?: 2
        if (size < 1 || bytes.size < 5 + size * 2 + 1) return null
        var current = readLeRaw(bytes, 5 + size, size)
        // 曝光补偿是 int16：宽松解析按无符号读会把 -700 变成 64836，这里还原符号。
        val descCode = (bytes[0].toInt() and 0xff) or ((bytes[1].toInt() and 0xff) shl 8)
        if (descCode == 0x5010 && size == 2 && current > 0x7FFF) current -= 0x10000
        var values = LongArray(0)
        var min = 0L
        var max = 0L
        var step = 0L
        when (val form = bytes[5 + size * 2].toInt() and 0xff) {
            1 -> {
                min = readLeRaw(bytes, 5 + size * 2 + 1, size)
                max = readLeRaw(bytes, 5 + size * 3 + 2, size)
                step = readLeRaw(bytes, 5 + size * 4 + 3, size)
            }
            2 -> {
                val at = 5 + size * 2 + 1
                val count = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
                if (count in 1..1024 && bytes.size >= at + 2 + count * size) {
                    values = LongArray(count) { readLeRaw(bytes, at + 2 + it * size, size) }
                }
            }
        }
        return PropDesc(type, writable, current, values, min, max, step)
    }

    /**
     * 拉取并解析设备属性描述（含枚举可选值与当前值）。     * DevicePropertyDesc dataset 布局（小端、字节紧凑）：     * u16 code / u16 dataType / u8 getSet / factoryValue(size) / currentValue(size) / u8 formFlag
     * formFlag=2(枚举): u16 count + N×value(size)；formFlag=1(范围): min/max/step 各 size
     */
    suspend fun fetchPropDesc(propCode: Short): PropDesc? {
        val bytes = getDevicePropDesc(propCode) ?: return null
        return try {
            val d = PtpIpWire.numericProperty(bytes)
            if (d.code != (propCode.toInt() and 0xffff)) return null
            val strict = PropDesc(d.type, d.writable, d.current, d.values, d.min, d.max, d.step)
            // 类型码无效时通用解析按有符号试读，0x8010 以上的档位会成负数、整张档位表认不出来，
            // 这种情况改用宽松解析的无符号结果。
            val unusable = strict.enumValues.any { it < 0 } || strict.currentRaw < 0
            if (unusable) lenientDesc(bytes) ?: strict else strict
        } catch (e: java.io.IOException) {
            // 严格解析失败不等于机身没报档位：宽松再读一遍，能读到就用机身的。
            activeListener?.onLog("属性描述无效: ${e.message}")
            lenientDesc(bytes)
        }
    }

    /**
     * 按相机枚举/范围的原生值下发属性 (SetDevicePropValue, 0x1016)。
     * 与参考实现一致：写入前不再发尼康 DeviceReady——本会话里机身对它会回 0xA002，
     * 参考实现也从来没有用它给属性写入开道。
     * @param forceWidth 大于 0 时强制按该宽度下发（被拒后试探宽度用）
     * @return PTP 响应码，0x2001=成功；-1=未连接或异常
     */
    suspend fun setPropRawValue(propCode: Short, dataType: Int, rawValue: Long, forceWidth: Int = 0): Int =
        withContext(Dispatchers.IO) {
            if (!_isConnected.value) return@withContext -1
            try {
                val size = if (forceWidth > 0) forceWidth else writeWidthFor(propCode.toInt(), dataType)
                val bytes = ByteArray(size)
                var v = rawValue
                for (i in 0 until size) { bytes[i] = (v and 0xFF).toByte(); v = v shr 8 }
                setDevicePropValue(propCode, bytes)
                return@withContext lastResponseCode
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                Log.e(TAG, "下发属性原始值失败: 0x${"%04X".format(propCode.toInt() and 0xFFFF)}", e)
                return@withContext -1
            }
        }

    /** 读取属性当前原始值（按给定数据类型宽度解析，宽度无效时按参考实现兜底） */
    suspend fun getPropRawValue(propCode: Short, dataType: Int): Long? {
        val bytes = getDevicePropValue(propCode) ?: return null
        val size = (ptpTypeSize(dataType).takeIf { it > 0 } ?: fallbackWidth(propCode.toInt())).coerceAtMost(bytes.size)
        if (size <= 0) return null
        return readLeRaw(bytes, 0, size)
    }

    /** 诊断用：把属性描述的头字段与原始字节拼成一行，供联机日志打印。 */
    suspend fun describeProp(propCode: Short): String = withContext(Dispatchers.IO) {
        val bytes = runCatching { getDevicePropDesc(propCode) }.getOrNull()
        if (bytes == null || bytes.size < 5) return@withContext "无描述(${bytes?.size ?: -1}B)"
        val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val code = head.short.toInt() and 0xffff
        val type = head.short.toInt() and 0xffff
        val getSet = head.get().toInt() and 0xff
        val size = ptpTypeSize(type)
        val form = if (size > 0 && bytes.size >= 6 + size * 2) bytes[5 + size * 2].toInt() and 0xff else -1
        val hex = bytes.take(28).joinToString("") { "%02x".format(it) }
        "0x%04X type=0x%04X(%d) getSet=%d form=%d len=%d hex=%s".format(code, type, size, getSet, form, bytes.size, hex)
    }

    /** 读取曝光模式码 (0x500E): 1=手动M, 2=程序自动P, 3=光圈优先A, 4=快门优先S；null=读取失败 */
    suspend fun getExposureProgram(): Int? {
        val bytes = getDevicePropValue(PROP_EXPOSURE_PROGRAM) ?: return null
        if (bytes.isEmpty()) return null
        return (bytes[0].toInt() and 0xFF)
    }

    /**
     * 🔄 连接成功后同步相机当前参数值 (快门/光圈/ISO)
     * @return Map<propCode, rawValue> 
     */
    suspend fun syncAllDeviceProps(): Map<Short, Int> = withContext(Dispatchers.IO) {
        val result = mutableMapOf<Short, Int>()
        val propsToSync = listOf(PROP_SHUTTER_SPEED, PROP_FNUMBER, PROP_ISO)
        for (prop in propsToSync) {
            try {
                val bytes = getDevicePropValue(prop)
                if (bytes != null && bytes.size >= 4) {
                    val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
                    result[prop] = value
                    activeListener?.onLog("📖 读取属性 0x${"%04X".format(prop.toInt() and 0xFFFF)} = $value")
                } else if (bytes != null && bytes.size >= 2) {
                    val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt() and 0xFFFF
                    result[prop] = value
                    activeListener?.onLog("📖 读取属性 0x${"%04X".format(prop.toInt() and 0xFFFF)} = $value")
                }
            } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
                Log.w(TAG, "同步属性: 0x${"%04X".format(prop.toInt() and 0xFFFF)} 失败: ${e.message}")
            }
        }
        return@withContext result
    }

    /**
     * 对焦模式 0x500A、画质 0x5004 在 Z 系机身上把描述类型码报成 0xFFFF，通用解析会整条丢掉。
     * 走到这里说明机身连描述都没给全：档位只能兜底，但**可写位必须问机身要**——描述正文前面
     * 固定是 code(2)+type(2)+getSet(1)，getSet=1 才是"可读可写"，0 就是"只读"。
     * Z50 的 0x500A 四个对焦值全部回 0x200f（拒绝访问），就是按这里判定只读。
     * 画质的兜底表用的是本轮在机身上逐档试出来的 7 个码（0/2/4/7/8/10/12）。
     */
    private suspend fun fallbackProp(code: Short): PropDesc? {
        // 类型码填 0xFFFE：日志里一眼能看出这组档位是兜底表，不是机身报的。
        val meta = when (code.toInt() and 0xffff) {
            0x500A -> Pair(0xFFFE, longArrayOf(1L, 32784L, 32785L, 32786L))
            0x5004 -> Pair(0xFFFE, longArrayOf(0L, 2L, 4L, 7L, 8L, 10L, 12L))
            else -> return null
        }
        val desc = runCatching { getDevicePropDesc(code) }.getOrNull()
        // 描述正文第 5 字节是可写位；拿不到描述再按"可写"处理，由写入结果去证伪。
        val writable = if (desc != null && desc.size > 4) (desc[4].toInt() and 0xff) == 1 else true
        val bytes = runCatching { getDevicePropValue(code) }.getOrNull() ?: return null
        val current = when {
            bytes.size >= 2 -> (bytes[0].toInt() and 0xff) or ((bytes[1].toInt() and 0xff) shl 8)
            bytes.size == 1 -> bytes[0].toInt() and 0xff
            else -> -1
        }
        return PropDesc(meta.first, writable, current.toLong(), meta.second, 0L, 0L, 0L)
    }

    /** 一次面板属性写入的结果：响应码、实际下发宽度、写完回读到的原始值（读不到为 Long.MIN_VALUE）。 */
    data class PropWriteResult(val accepted: Boolean, val responseCode: Int, val width: Int, val readback: Long)

    /**
     * 读取面板属性描述（含当前值、枚举/范围），供联机参数面板展示。
     * 单项失败只跳过；连续失败说明这条通道不放行属性读取，立刻收手，避免把 PTP/IP 会话拖乱。
     */
    suspend fun readPanelProps(): Map<Short, PropDesc> {
        val out = mutableMapOf<Short, PropDesc>()
        var failures = 0
        for (code in PANEL_PROPERTIES) {
            if (!_isConnected.value) break
            val desc = runCatching { fetchPropDesc(code) }.getOrNull() ?: fallbackProp(code)
            if (desc != null) {
                out[code] = desc
                failures = 0
            } else if (++failures >= 8) {
                // 个别属性不支持是常态（对焦区域等私有位），不能因此整批放弃；
                // 只有连续 8 项都读不到才判定会话异常（断线/相机拒绝服务）。
                activeListener?.onLog("相机连续拒绝属性读取，本会话不再读取拍摄参数")
                break
            }
            delay(80)
        }
        return out
    }

    /** 面板里三个争议属性的描述原文，一次日志说清楚类型码、可写位、取值域。 */
    suspend fun dumpPanelDiag() {
        for (code in listOf(0x500F.toShort(), 0x500A.toShort(), 0x5004.toShort(), 0x5010.toShort())) {
            val text = runCatching { describeProp(code) }.getOrDefault("描述读取异常")
            activeListener?.onLog("desc $text")
            delay(60)
        }
    }

    /** 体检缓存：机身自己公布的每一项描述，用来找"同一张档位表挂在别的位上"的情况。 */
    private val auditCache = java.util.concurrent.ConcurrentHashMap<Int, PropDesc>()

    /** 属性体检：按机身公布的清单逐条读描述，一行一项打出可写位、类型码、取值域与当前值。 */
    suspend fun dumpPropertyAudit() {
        val codes = declaredProperties.sorted()
        if (codes.isEmpty()) {
            activeListener?.onLog("属性体检：机身没有公布属性清单")
            return
        }
        auditCache.clear()
        activeListener?.onLog("属性体检开始：机身公布 ${codes.size} 项")
        for (code in codes) {
            if (!_isConnected.value) break
            val short = code.toShort()
            val bytes = runCatching { getDevicePropDesc(short) }.getOrNull()
            val d = bytes?.let { lenientDesc(it) }
            if (d == null) {
                activeListener?.onLog("体检 0x%04X 机身没给描述".format(code))
            } else {
                auditCache[code] = d
                val pool = if (d.isEnum) d.enumValues.take(12).joinToString(",") { "${it.toUInt()}" }
                else "范围${d.rangeMin.toUInt()}~${d.rangeMax.toUInt()}/${d.rangeStep}"
                activeListener?.onLog(
                    "体检 0x%04X %s type=0x%04X 当前=%s 取值=%s".format(
                        code, if (d.writable) "可写" else "只读", d.dataType,
                        d.currentRaw.toUInt().toString(), pool,
                    )
                )
            }
            delay(35)
        }
    }

    /**
     * 机身里"取值表和对焦四档重合"的可写属性码——对焦模式在 Z 系机身上常挂在私有位上，
     * 0x500A 被拒的时候按这份表找替身位，而不是继续猜 0xD161。
     */
    fun focusMirrorCodes(): List<Int> = auditCache
        .filter { (code, d) -> code != 0x500A && d.writable && d.enumValues.count { it in AF_MODE_CODES } >= 3 }
        .keys.sorted()

    /** 对焦模式这一位到底能不能写：机身说 0x500A 可写，或者存在替身位，就算能写。 */
    fun focusWritable(): Boolean =
        auditCache[0x500A]?.writable == true || focusMirrorCodes().isNotEmpty()

    /**
     * 对焦模式专用写入：先写 0x500A，机身拒绝（Z50 回 0x200f）就换机身自己公布的替身位，
     * 替身位再按描述位宽、2 字节、4 字节各试一次；成功一次就把这条路线记下来，本会话不再撞墙。
     * 每次尝试的码、宽度、响应码都写日志，一眼能看出是哪一位把门打开了。
     */
    suspend fun writeFocusMode(raw: Long, note: (String) -> Unit): Boolean {
        rememberedFocusTarget?.let { if (tryFocusTarget(it, raw, note)) return true }
        for (target in buildList {
                add(0x500A)
                addAll(focusMirrorCodes())
            }.distinct()) {
            if (tryFocusTarget(target, raw, note)) {
                rememberedFocusTarget = target
                return true
            }
        }
        note("对焦模式：0x500a 与机身公布的替身位都写不进，这一位只能机身自己设")
        return false
    }

    private suspend fun tryFocusTarget(target: Int, raw: Long, note: (String) -> Unit): Boolean {
        val hex = "0x" + target.toString(16)
        val declared = auditCache[target]?.dataType ?: -1
        val widths = listOf(if (declared > 0) ptpTypeSize(declared) else 0, 2, 4).filter { it > 0 }.distinct()
        for (width in widths) {
            if (!_isConnected.value) return false
            val code = runCatching { setPropRawValue(target.toShort(), declared, raw, width) }.getOrDefault(-1)
            if (code == 0x2001) {
                val type = if (declared > 0) declared else 0x0004
                val back = runCatching { getPropRawValue(target.toShort(), type) }.getOrNull()
                if (back == null || back == raw || back == (raw and 0xFFFF)) {
                    note("对焦模式：写 $hex（${width}字节）机身已接受" +
                            if (back == null) "（回读失败）" else "，回读 $back")
                    return true
                }
                note("对焦模式：$hex（${width}字节）收下了但机身没挪值（回读 $back），换下一种写法")
                return false
            }
            note("对焦模式：$hex（${width}字节）被拒 PTP 0x" + Integer.toHexString(code))
            // 机身说不支持这一位就换位；拒绝访问、取值非法这类还值得换个宽度再试一次。
            if (code == 0x2005) return false
        }
        return false
    }

    /**
     * 轻量轮询：只读当前值（0x1015），不重读描述。供参数面板按秒刷新机身改动用。
     * 单项失败只是不更新那一项，整轮不报错。
     */
    suspend fun readPanelValues(codes: List<Int>, typeOf: (Int) -> Int): Map<Int, Long> {
        val out = LinkedHashMap<Int, Long>()
        for (code in codes) {
            if (!_isConnected.value) break
            val raw = runCatching { getPropRawValue(code.toShort(), typeOf(code)) }.getOrNull()
            if (raw != null) out[code] = raw
            delay(12)
        }
        return out
    }

    /**
     * 写回面板属性：与参考实现同口径——直接 SetDevicePropValue，写完立刻 GetDevicePropValue 回读比对。
     * 宽度按机身声明的类型码走，类型码无效（0xFFFF）时按参考实现的 UINT16/UINT8 属性表兜底。
     */
    suspend fun writePanelProp(code: Short, dataType: Int, raw: Long): PropWriteResult {
        val size = writeWidthFor(code.toInt(), dataType)
        var resp = setPropRawValue(code, dataType, raw)
        // 0x2019 = 机身正忙（取景中改对焦模式常见），稍等一下补发一次。
        if (resp == 0x2019) {
            delay(260)
            resp = setPropRawValue(code, dataType, raw)
        }
        if (resp != 0x2001) return PropWriteResult(false, resp, size, Long.MIN_VALUE)
        var back = getPropRawValue(code, dataType) ?: Long.MIN_VALUE
        if (back != Long.MIN_VALUE && (code.toInt() and 0xffff) == 0x5010 && back > 0x7FFF) {
            back -= 0x10000   // 曝光补偿是 int16，回读要还原符号
        }
        return PropWriteResult(true, resp, size, back)
    }

    /**
     * 📸 [真实功能] 获取机身 SD 卡内的真实照片列表 (防爆内存分页拉取设计)
     */
    @Volatile var storageStatus: String = ""
        private set
    /** 把 PTP 数据段里的数组（前 4 字节是元素个数）解析成 Int 列表。 */
    private fun parseIntArray(data: ByteArray?): List<Int> {
        if (data == null || data.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val n = buf.getInt(0)
        if (n <= 0 || n > 100000 || 4 + n * 4 > data.size) return emptyList()
        val out = ArrayList<Int>(n)
        for (i in 0 until n) out.add(buf.getInt(4 + i * 4))
        return out
    }

    /**
     * 读机身存储卡上的对象列表。
     *
     * 这里绝对不能发 0x9010（尼康 AdvancedTransfer）：Z50 收到后会切到"电脑传输"态并主动关掉
     * 机身 Wi-Fi，表现就是刚点读取、连接立刻掉、相机 Wi-Fi 灯灭。
     * 正确做法：GetStorageIDs(0x1004) → 每个存储 GetObjectHandles(0x1007, storage, 0, 0xFFFFFFFF)。
     */
suspend fun fetchCameraPhotos(startIdx: Int = 0, count: Int = 50, prepareTransfer: Boolean = false, newestFirst: Boolean = true): List<com.spektralab.android.data.tether.nikon.CameraStorageFile> = withContext(Dispatchers.IO) {
        storageStatus = "正在读取相机文件列表"
        val resultList = mutableListOf<com.spektralab.android.data.tether.nikon.CameraStorageFile>()
        val c = connection ?: return@withContext resultList
        if (c.command.isClosed || !_isConnected.value) return@withContext resultList
        val wasLiveView = _isLiveViewActive.value
        try {
            if (wasLiveView) stopForStorage(c)
            runCatching { ready(c) }
            val storages = runCatching { parseIntArray(operation(0x1004, expected = c).data) }.getOrDefault(emptyList())
            activeListener?.onLog("0x1004 返回 ${storages.size} 个存储：${storages.joinToString()}")
            val queried = if (storages.isEmpty()) listOf(-1) else storages
            // 根目录只返回 DCIM 这类目录对象，必须逐层下钻；不同固件对 0x1007 的 (parent, format) 要求不同，逐个试。
            val allFiles = mutableListOf<com.spektralab.android.data.tether.nikon.CameraStorageFile>()
            var expanded = 0
            var denied = 0
            suspend fun handlesOf(sid: Int, assoc: Int): List<Int> {
                // PTP: GetObjectHandles(storageId, objectFormat, associationHandle)
                // association = 0xFFFFFFFF 表示全量，0 表示根；格式位必须传 0（传 0xFFFFFFFF 会被 Z50 回 0x2014）
                val values = if (assoc == -1) listOf(-1, 0) else listOf(assoc)
                for (v in values) {
                    val r = operation(0x1007, intArrayOf(sid, 0, v), expected = c)
                    if (r.response.code == 0x2001) {
                        activeListener?.onLog("0x1007 storage=${sid.toUInt()} assoc=${if (v == -1) "0xFFFFFFFF" else v.toUInt().toString()} 成功")
                        return parseIntArray(r.data)
                    }
                    activeListener?.onLog("0x1007 storage=${sid.toUInt()} assoc=${if (v == -1) "0xFFFFFFFF" else v.toUInt().toString()} → 0x${r.response.code.toString(16)}")
                }
                return emptyList()
            }
            // 返回 1=目录（需要继续下钻） 0=已收进文件列表 2=跳过
            suspend fun addObject(sid: Int, handle: Int): Int {
                val info = runCatching { operation(0x1008, intArrayOf(handle), expected = c) }.getOrNull() ?: return 2
                if (info.response.code == 0x200f) { denied++; return 2 }
                if (info.response.code != 0x2001) return 2
                val packet = info.data ?: return 2
                if (packet.size < 53) return 2
                val buf = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
                val size = buf.getInt(8)
                val format = NikonPhotoEvents.formatCode(packet) ?: -1
                var nameRaw = ""
                runCatching {
                    val strLen = packet[52].toInt() and 0xFF
                    if (strLen > 0 && 53 + strLen * 2 <= packet.size)
                        nameRaw = String(packet, 53, (strLen - 1) * 2, Charsets.UTF_16LE)
                }
                val assocType = NikonPhotoEvents.assocType(packet)
                val looksLikeFolder = format == NikonPhotoEvents.FORMAT_ASSOCIATION || assocType == 1 || assocType == 2 ||
                    (size <= 0 && !nameRaw.contains("."))
                if (looksLikeFolder) {
                    activeListener?.onLog("目录「$nameRaw」handle=${handle.toUInt()}")
                    return 1
                }
                val isRaw = NikonPhotoEvents.isRawFormat(format)
                val fileName = nameRaw.ifBlank { if (isRaw) "DSC_${handle}.NEF" else "DSC_${handle}.JPG" }
                allFiles.add(
                    com.spektralab.android.data.tether.nikon.CameraStorageFile(
                        handle = handle,
                        fileName = fileName,
                        sizeBytes = size.toLong().coerceAtLeast(1024L),
                        dateModified = System.currentTimeMillis(),
                        isRaw = isRaw,
                    )
                )
                return 0
            }
            suspend fun expand(sid: Int, parent: Int) {
                val children = handlesOf(sid, parent)
                activeListener?.onLog("storage=${sid.toUInt()} parent=${if (parent == 0) "根" else parent.toUInt().toString()} 有 ${children.size} 个对象")
                for (handle in children) {
                    if (handle == -1) continue
                    if (addObject(sid, handle) == 1 && expanded < 400) {
                        expanded++
                        expand(sid, handle)
                    }
                }
            }
            for (sid in queried) expand(sid, -1)
            if (allFiles.isEmpty()) {
                // 兜底：MTP 里 parent=0xFFFFFFFF 表示“跨所有 parent 全量列举”
                for (sid in queried) {
                    val r = operation(0x1007, intArrayOf(sid, 0, -1), expected = c)
                    activeListener?.onLog("全量枚举 ${sid.toUInt()},-1,-1 → 0x${r.response.code.toString(16)}")
                    if (r.response.code != 0x2001) continue
                    val handles = parseIntArray(r.data)
                    activeListener?.onLog("全量枚举拿到 ${handles.size} 个句柄")
                    for (handle in handles) {
                        if (addObject(sid, handle) == 1 && expanded < 400) {
                            expanded++
                            expand(sid, handle)
                        }
                    }
                }
            }
            activeListener?.onLog("解析得到 ${allFiles.size} 个可显示文件（被拒 ${denied} 个）")
            val ordered = if (newestFirst) allFiles.sortedBy { it.handle } else allFiles.sortedByDescending { it.handle }
            val total = ordered.size
            val from = maxOf(0, minOf(startIdx, total))
            val to = minOf(total, from + count)
            val page = if (from < to) ordered.subList(from, to).toList() else emptyList()
            // 列表页顺带取缩略图与 EXIF：缩略图走 0x100A，EXIF 走 0x101B 只读文件头 32KB
            val enriched = ArrayList<com.spektralab.android.data.tether.nikon.CameraStorageFile>(page.size)
            var thumbFails = 0
            for (file in page) {
                var thumb: ByteArray? = null
                if (thumbFails < 6) {
                    val t = runCatching { operation(0x100A, intArrayOf(file.handle), expected = c) }.getOrNull()
                    if (t != null && t.response.code == 0x2001 && t.data != null && t.data!!.isNotEmpty()) {
                        thumb = t.data
                        thumbFails = 0
                    } else {
                        thumbFails++
                    }
                }
                val exif = if (!file.isRaw) runCatching { readExifSummary(c, file.handle) }.getOrNull() else null
                enriched.add(file.copy(thumb = thumb, exif = exif))
            }
            resultList += enriched
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            storageStatus = "读取失败：${e.message}"
            activeListener?.onLog("读取照片列表失败: ${e.message}")
        } finally {
            if (wasLiveView && _isConnected.value && connection === c) startLiveView()
        }
        if (resultList.isNotEmpty()) storageStatus = "已读取 ${resultList.size} 个文件"
        else if (storageStatus == "正在读取相机文件列表" || storageStatus == "正在启动尼康传输流程") storageStatus = "相机未返回可显示的文件"
        return@withContext resultList
    }
    /** 读机身缩略图（GetThumb 0x100A）。 */
    suspend fun fetchThumb(handle: Int): ByteArray? = withContext(Dispatchers.IO) {
        val c = connection ?: return@withContext null
        val r = runCatching { operation(0x100A, intArrayOf(handle), expected = c) }.getOrNull() ?: return@withContext null
        if (r.response.code != 0x2001) null else r.data
    }

    /** 局部读取对象字节（GetPartialObject 0x101B），读 EXIF 头而不整张下载。 */
    suspend fun readPartialObject(handle: Int, offset: Int = 0, size: Int = 32768): ByteArray? = withContext(Dispatchers.IO) {
        val c = connection ?: return@withContext null
        val r = runCatching { operation(0x101B, intArrayOf(handle, offset, size), expected = c) }.getOrNull() ?: return@withContext null
        if (r.response.code == 0x2001) r.data else null
    }

    /** 从 JPEG 头读一行 EXIF 摘要（光圈/快门/ISO/焦距）。 */
    private suspend fun readExifSummary(c: Connection, handle: Int): String? {
        val r = runCatching { operation(0x101B, intArrayOf(handle, 0, 32768), expected = c) }.getOrNull() ?: return null
        if (r.response.code != 0x2001) return null
        val bytes = r.data ?: return null
        if (bytes.size < 128) return null
        val exif = runCatching { androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
        val parts = mutableListOf<String>()
        exif.getAttribute("FNumber")?.let { parts.add("F$it") }
        exif.getAttribute("ExposureTime")?.let { parts.add(it) }
        exif.getAttribute("PhotographicSensitivity")?.let { parts.add("ISO $it") }
        exif.getAttribute("FocalLength")?.let { parts.add(it) }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }


    /**
     * 📸 [真实功能] 从机身拉取全尺寸原图字节流 (GetObject)
     */
    suspend fun downloadCameraPhoto(handle: Int): ByteArray? = withContext(Dispatchers.IO) {
        val storageConnection = connection ?: return@withContext null
        val socket = storageConnection.command
        if (socket.isClosed || !_isConnected.value) return@withContext null

        val wasLiveView = _isLiveViewActive.value
        try {
            if (wasLiveView) {
                stopForStorage(storageConnection)
            }

            activeListener?.onLog("📥 正在通过 PTP 高速通道拉取原图 (Handle: $handle)...")
            
            // 1. 发送 GetObject (0x1009)
                val photoBytes = sendOperation(0x1009.toShort(), intArrayOf(handle))



            
            return@withContext photoBytes
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            activeListener?.onLog("下载照片失败: ${e.message}")
            return@withContext null
        } finally {
            if (wasLiveView && _isConnected.value && connection === storageConnection) startLiveView()
        }
    }
}