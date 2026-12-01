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
        val pendingPhotos = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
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
    private var watchJob: Job? = null
    private var liveViewJob: Job? = null
    private val liveControl = Mutex()
    private var activeListener: NikonEventListener? = null
    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()
    private val _isLiveViewActive = MutableStateFlow(false)
    val isLiveViewActive = _isLiveViewActive.asStateFlow()
    private val _liveViewBitmap = MutableStateFlow<Bitmap?>(null)
    val liveViewBitmap = _liveViewBitmap.asStateFlow()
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
                val wifi = if (mode == ConnectionMode.PHONE_HOTSPOT) null else cm?.allNetworks?.firstOrNull {
                    cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                        cm.getLinkProperties(it)?.routes?.any { route -> !route.isDefaultRoute && route.matches(address) } == true
                }
                if (mode == ConnectionMode.CAMERA_AP && wifi != null &&
                    cm?.getNetworkCapabilities(wifi)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                    listener?.onLog("当前 Wi-Fi 能访问互联网，可能是家用路由器。相机热点模式请先连接机身显示的 Wi-Fi，再连接 192.168.1.1。")
                    trace?.note("AP_NETWORK_WARNING wifi=$wifi is validated; target=$cameraIp may be a router")
                }
                val c = Connection(wifi?.socketFactory?.createSocket() ?: Socket(),
                    wifi?.socketFactory?.createSocket() ?: Socket(), trace)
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
                    listener?.onLog("相机 ${device.model}，固件 ${device.firmware}，上报 ${device.operations.size} 个命令和 ${device.properties.size} 个属性")
                }
                withContext(Dispatchers.Main) {
                    synchronized(lifecycle) {
                        if (generation != token) throw CancellationException()
                        _isConnected.value = true
                        _connectionStage.value = if (c.restricted) "基础会话已建立；相机仅公布有限命令，尚未确认配对或取景权限" else "会话已建立，准备取景"
                        listener?.onConnected()
                    }
                }
                launch { listenEvents(c) }
                launch { receiveNewPhotos(c, listener) }
                launch { pollPhotoEvents(c) }
                if (!c.restricted) startLiveView()
                else listener?.onLog("受限能力诊断：暂停自动取景及曝光同步，保留事件监听。请记录相机屏幕的配对提示，等待 15 秒后导出日志。")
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
                    val sampled = code != 0x9203 || c.transaction % 30 == 0
                    val startedAt = System.nanoTime()
                    if (sampled) c.trace?.note("${c.label} OP_BEGIN opcode=0x${code.toString(16)} transaction=${c.transaction} params=${params.joinToString()} outbound=${data?.size ?: 0}")
                    val timeout = when (code) { 0x9203 -> 4000L; 0x1009 -> 90000L; else -> 12000L }
                    val deadline = System.nanoTime() + timeout * 1_000_000
                    val result = PtpIpWire.transaction(c.command.inputStream, c.command.outputStream,
                        c.transaction++, code, params, data,
                        if (code == 0x9203) 16 * 1024 * 1024 else PtpIpWire.MAX_DATA, trace = { direction, bytes ->
                            if (sampled || direction.startsWith("RX_PARTIAL") || direction == "RX_INVALID_HEADER")
                                c.record("command")(direction, bytes)
                        }) {
                        c.command.soTimeout = PtpIpWire.remainingMillis(deadline)
                    }
                    val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                    if (code == 0x9203 && (elapsedMs >= 250 || result.response.code != 0x2001))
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
        c.trace?.note("${c.label} PHOTO_EVENT code=0x${code.toString(16)} handle=$handle enabled=$autoTransferJpeg")
        if (!autoTransferJpeg || connection !== c || handle == 0 || !c.pendingPhotos.add(handle)) return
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
            var resume = false
            try {
                if (!autoTransferJpeg || handle in c.deliveredPhotos) continue
                listener?.onTransferStatus("发现新照片，正在读取 JPG…")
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
                var declaredRaw = false
                if (info.response.code == 0x2001) {
                    val jpeg = NikonPhotoEvents.jpegName(info.data)
                    val raw = if (jpeg == null && autoTransferRaw) NikonPhotoEvents.rawName(info.data) else null
                    val metadata = jpeg ?: raw
                    if (metadata == null) {
                        listener?.onTransferStatus(if (autoTransferRaw) "新文件既不是 JPG 也不是 NEF，已跳过" else "新文件不是 JPG，已跳过；请设置 JPG 或 RAW+JPG")
                        continue
                    }
                    declaredRaw = raw != null
                    if (metadata.isNotBlank()) name = metadata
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
                val isJpeg = NikonPhotoEvents.isJpeg(photo.data)
                val isRaw = NikonPhotoEvents.isRaw(photo.data)
                if (!isJpeg && !(declaredRaw || autoTransferRaw) ) throw IOException("相机返回的文件不是完整 JPG，未保存")
                require(isJpeg || isRaw) { "相机返回的文件头不像 JPG/NEF，未保存（可能被截断）" }
                if (!isJpeg && name.substringAfterLast('.', "").uppercase() !in setOf("NEF", "NRW")) {
                    name = name.substringBeforeLast('.', name) + ".nef"
                }
                if (!autoTransferJpeg || connection !== c) continue
                listener?.onTransferStatus("JPG 已下载，正在保存…")
                listener?.onAutoFileReceived(name, photo.data)
                c.deliveredPhotos.add(handle)
                if (c.deliveredPhotos.size > 256) c.deliveredPhotos.remove(c.deliveredPhotos.first())
                // Nikon SDRAM may reuse its handle for the next exposure.
                if ((handle ushr 16) == 0xffff) c.deliveredPhotos.remove(handle)
                c.trace?.note("${c.label} AUTO_FILE_ACCEPTED handle=$handle bytes=${photo.data.size} raw=${!isJpeg}")
                listener?.onTransferStatus((if (isJpeg) "JPG" else "RAW") + " 已接收并暂存：$name")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                c.trace?.note("${c.label} AUTO_JPEG_FAILED handle=$handle ${e.message}")
                listener?.onTransferStatus("JPG 回传失败：${e.message}")
                listener?.onLog("JPG 回传失败：${e.message}")
            } finally {
                c.pendingPhotos.remove(handle)
                if (resume && connection === c && _isConnected.value) startLiveView()
            }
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
            ready(c)
            var retries = 0
            var reactivations = 0
            var badImages = 0
            while (isActive && connection === c && _isLiveViewActive.value) {
                val start = System.nanoTime()
                val result = operation(0x9203, expected = c)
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
                        ready(c)
                    }
                    else -> throw CameraResponse(result.response.code)
                }
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (connection === c) {
                _connectionStage.value = "已连接，取景失败：${e.message}"
                activeListener?.onLog(_connectionStage.value)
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
    fun triggerAf() = control(0x90c1)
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
    private val PROP_WHITE_BALANCE: Short = 0x5005.toShort()
    // 尼康专用属性码
                private val PROP_NIKON_AF_MODE: Short = 0xD161.toShort()  // AF-S / AF-C / MF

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

    /** PTP 数据类型码与字节宽度 */
    private fun ptpTypeSize(dataType: Int): Int = when (dataType) {
        0x0001, 0x0002, 0xFFFF -> 1
        0x0003, 0x0004 -> 2
        0x0005, 0x0006 -> 4
        0x0007, 0x0008 -> 8
        else -> 4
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
     * 拉取并解析设备属性描述（含枚举可选值与当前值）。     * DevicePropertyDesc dataset 布局（小端、字节紧凑）：     * u16 code / u16 dataType / u8 getSet / factoryValue(size) / currentValue(size) / u8 formFlag
     * formFlag=2(枚举): u16 count + N×value(size)；formFlag=1(范围): min/max/step 各 size
     */
    suspend fun fetchPropDesc(propCode: Short): PropDesc? {
        val bytes = getDevicePropDesc(propCode) ?: return null
        return try {
            val d = PtpIpWire.numericProperty(bytes)
            if (d.code != (propCode.toInt() and 0xffff)) return null
            PropDesc(d.type, d.writable, d.current, d.values, d.min, d.max, d.step)
        } catch (e: java.io.IOException) {
            activeListener?.onLog("属性描述无效: ${e.message}")
            null
        }
    }

    /**
     * 按相机枚举/范围的原生值下发属性（设置前先发尼康 DeviceReady 0x90C0）。     * @param dataType 由 fetchPropDesc 返回的 PTP 数据类型码     */
    suspend fun setPropRawValue(propCode: Short, dataType: Int, rawValue: Long): Boolean = withContext(Dispatchers.IO) {
        if (!_isConnected.value) return@withContext false
        try {
            sendOperation(OP_NIKON_DEVICE_READY)
            delay(60)
            val size = ptpTypeSize(dataType)
            val bytes = ByteArray(size)
            var v = rawValue
            for (i in 0 until size) { bytes[i] = (v and 0xFF).toByte(); v = v shr 8 }
            return@withContext setDevicePropValue(propCode, bytes)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            Log.e(TAG, "下发属性原始值失败: 0x${"%04X".format(propCode.toInt() and 0xFFFF)}", e)
            return@withContext false
        }
    }

    /** 读取属性当前原始值（按给定数据类型宽度解析） */
    suspend fun getPropRawValue(propCode: Short, dataType: Int): Long? {
        val bytes = getDevicePropValue(propCode) ?: return null
        val size = ptpTypeSize(dataType).coerceAtMost(bytes.size)
        if (size <= 0) return null
        return readLeRaw(bytes, 0, size)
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
                    activeListener?.onLog("📖 读取灞炴€?0x${"%04X".format(prop.toInt() and 0xFFFF)} = $value")
                } else if (bytes != null && bytes.size >= 2) {
                    val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt() and 0xFFFF
                    result[prop] = value
                    activeListener?.onLog("📖 读取灞炴€?0x${"%04X".format(prop.toInt() and 0xFFFF)} = $value")
                }
            } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
                Log.w(TAG, "同步属性: 0x${"%04X".format(prop.toInt() and 0xFFFF)} 失败: ${e.message}")
            }
        }
        return@withContext result
    }

    /**
     * 📸 [真实功能] 获取机身 SD 卡内的真实照片列表 (防爆内存分页拉取设计)
     */
    @Volatile var storageStatus: String = ""
        private set
    suspend fun fetchCameraPhotos(startIdx: Int = 0, count: Int = 50, prepareTransfer: Boolean = false): List<com.spektralab.android.data.tether.nikon.CameraStorageFile> = withContext(Dispatchers.IO) {
        storageStatus = "正在读取相机文件列表"
        val resultList = mutableListOf<com.spektralab.android.data.tether.nikon.CameraStorageFile>()
        val storageConnection = connection ?: return@withContext resultList
        val socket = storageConnection.command
        if (socket.isClosed || !_isConnected.value) return@withContext resultList

        val wasLiveView = _isLiveViewActive.value
        try {
            // Drain the current transaction before transferring files.
            if (wasLiveView) {
                stopForStorage(storageConnection)
            }
            if (prepareTransfer && _cameraLabel.value.startsWith("Z 30")) {
                activeListener?.onLog("Z 30 上无参数 AdvancedTransfer 已实测返回 0x2006；直接重读已标记照片")
            } else if (prepareTransfer) {
                storageStatus = "正在启动尼康传输流程"
                val transfer = operation(0x9010, expected = storageConnection)
                if (transfer.response.code == 0x2001) activeListener?.onLog("尼康 AdvancedTransfer 已返回成功，重新尝试读取文件信息")
                else if (transfer.response.code == 0x2006) activeListener?.onLog("本机身拒绝无参数 AdvancedTransfer（0x2006），继续检查文件列表")
                else throw CameraResponse(transfer.response.code)
            }

            // 1. 发送 GetObjectHandles (0x1007)
                val dataPacket = sendOperation(0x1007.toShort(), intArrayOf(-1, 0, 0))
            
            // 2. 解析 Data Packet
                if (dataPacket != null && dataPacket.isNotEmpty()) {
                val buffer = ByteBuffer.wrap(dataPacket).order(ByteOrder.LITTLE_ENDIAN)
                if (dataPacket.size >= 4) {
                    val arrayLen = buffer.getInt(0) // PTP 数组第一项是长度
                if (arrayLen > 0 && arrayLen < 100000) {
                        val endIdx = minOf(startIdx + count, arrayLen)
                        val validStart = minOf(startIdx, arrayLen)
                        
                        activeListener?.onLog("📂 查找到真实机身照片 $arrayLen 张，正在拉取区间 [$validStart - $endIdx]...")
                        
                        val targetHandles = mutableListOf<Int>()
                        for (i in arrayLen - 1 downTo 0) {
                            if (4 + i * 4 + 4 <= dataPacket.size) {
                                val handle = buffer.getInt(4 + i * 4)
                                val reverseIdx = arrayLen - 1 - i
                                if (reverseIdx in validStart until endIdx) {
                                    targetHandles.add(handle)
                                }
                            }
                        }

                        // 3. 对每个目标 Handle 发送 GetObjectInfo (0x1008) 获取文件真实信息
                var denied = 0
                for (handle in targetHandles) {
                            val infoPacket = try { sendOperation(0x1008.toShort(), intArrayOf(handle)) }
                            catch (e: CameraResponse) {
                                if (e.code != 0x200f && e.code != 0x2009) throw e
                                activeListener?.onLog("跳过不可读取的对象 $handle，返回 0x${e.code.toString(16)}")
                                if (e.code == 0x200f && ++denied >= 8 && resultList.isEmpty()) {
                                    storageStatus = "最新 8 个文件均被相机拒绝读取（0x200F）。请检查机身“连接到计算机→选项→自动上传”，并导出连接日志。"
                                    break
                                }
                                continue
                            }
                            if (infoPacket != null && infoPacket.isNotEmpty()) {
                                val infoBuf = ByteBuffer.wrap(infoPacket).order(ByteOrder.LITTLE_ENDIAN)
                                if (infoPacket.size >= 53) {
                                    val compressedSize = infoBuf.getInt(8)
                                    val format = infoBuf.getShort(4)
                                    if (format == 0x3001.toShort()) continue // Association/folder, not a RAW photo.
                                    val isRaw = format == 0x3001.toShort() || format == 0xB101.toShort() || format == 0xB103.toShort()
                                    
                                    var fileName = "DSC_${handle}.JPG"
                                    try {
                                        val strLen = infoPacket[52].toInt() and 0xFF
                                        if (strLen > 0 && 53 + strLen * 2 <= infoPacket.size) {
                                            fileName = String(infoPacket, 53, (strLen - 1) * 2, Charsets.UTF_16LE)
                                        }
                                    } catch (e: Exception) {
                                        if (isRaw) fileName = "DSC_${handle}.RAW"
                                    }
                                    
                                    resultList.add(
                                        com.spektralab.android.data.tether.nikon.CameraStorageFile(
                                            handle = handle,
                                            fileName = fileName,
                                            sizeBytes = compressedSize.toLong().coerceAtLeast(1024L),
                                            dateModified = System.currentTimeMillis(),
                                            isRaw = isRaw
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }


        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            storageStatus = "读取失败：${e.message}"
            activeListener?.onLog("读取照片列表失败: ${e.message}")
        } finally {
            if (wasLiveView && _isConnected.value && connection === storageConnection) startLiveView()
        }
        if (resultList.isNotEmpty()) storageStatus = "已读取 ${resultList.size} 个文件"
        else if (storageStatus == "正在读取相机文件列表" || storageStatus == "正在启动尼康传输流程") storageStatus = "相机未返回可显示的文件"
        return@withContext resultList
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


