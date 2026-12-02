package com.spektralab.android.data.tether

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import com.spektralab.android.data.tether.nikon.NikonPtpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val USB_PERMISSION_ACTION = "com.spektralab.android.revamp.USB_PERMISSION"

/**
 * 尼康联机总入口：一个进程只保留一条相机会话。
 * 现阶段只做「拍完自动回传 + 手动拉取最新」，遥控留给下一阶段。
 */
object NikonTether {
    const val AP_DEFAULT_IP = "192.168.1.1"

    val client = NikonPtpClient()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val stage: StateFlow<String> get() = client.connectionStage
    val connected: StateFlow<Boolean> get() = client.isConnected
    val cameraLabel: StateFlow<String> get() = client.cameraLabel
    val liveViewActive: StateFlow<Boolean> get() = client.isLiveViewActive
    val liveViewBitmap: StateFlow<android.graphics.Bitmap?> get() = client.liveViewBitmap

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log = _log.asStateFlow()

    private val _transfer = MutableStateFlow("")
    val transfer = _transfer.asStateFlow()

    private val _downloading = MutableStateFlow(false)
    val downloading = _downloading.asStateFlow()

    private val _savedTotal = MutableStateFlow(0)
    val savedTotal = _savedTotal.asStateFlow()

    /** 待送入暗房的回传片（后台批量入队，不跳编辑页）。 */
    private val _pendingImport = MutableStateFlow<List<Uri>>(emptyList())
    val pendingImport = _pendingImport.asStateFlow()

    /** 本次会话按下的快门张数（事件通道读到就加一，与是否回传无关）。 */
    private val _shotsTaken = MutableStateFlow(0)
    val shotsTaken = _shotsTaken.asStateFlow()

    /** 连拍排队：机身里已经拍了、但刻意没下载的对象数量。 */
    private val _heldCount = MutableStateFlow(0)
    val heldCount = _heldCount.asStateFlow()

    /** 相机图库：机身存储卡上枚举到的文件。 */
    private val _cameraFiles = MutableStateFlow<List<com.spektralab.android.data.tether.nikon.CameraStorageFile>>(emptyList())
    val cameraFiles = _cameraFiles.asStateFlow()

    /** 图库排序：true=新照片在前。 */
    private val _sortNewestFirst = MutableStateFlow(true)
    val sortNewestFirst: StateFlow<Boolean> = _sortNewestFirst.asStateFlow()

    /** 切换图库排序（在已读列表上原地反转，不再重新枚举机身）。 */
    fun toggleSort() {
        _sortNewestFirst.value = !_sortNewestFirst.value
        _cameraFiles.value = _cameraFiles.value.reversed()
    }

    private val _loadingFiles = MutableStateFlow(false)
    val loadingFiles = _loadingFiles.asStateFlow()

    /** 联机参数面板快照：属性码 -> 可读可写状态与当前值/选项。 */
    data class PanelProp(
        val code: Int,
        val writable: Boolean,
        val dataType: Int,
        val current: Long,
        val options: List<Long>,
        val min: Long,
        val max: Long,
        val step: Long,
    )

    private val _cameraProps = MutableStateFlow<Map<Int, PanelProp>>(emptyMap())
    val cameraProps = _cameraProps.asStateFlow()

    fun enqueueImport(uri: Uri) {
        _pendingImport.value = (_pendingImport.value + uri).distinct()
    }

    fun consumeImport(uris: List<Uri>) {
        val removed = uris.toSet()
        _pendingImport.value = _pendingImport.value.filterNot { it in removed }
    }

    /** 把排队里的照片一次性送入待入暗房队列。 */
    fun flushQueue() {
        if (_heldCount.value == 0) return
        scope.launch {
            _downloading.value = true
            _transfer.value = "正在回传本组 ${_heldCount.value} 张"
            val saved = runCatching { client.downloadHeld(listener) }.getOrDefault(0)
            _transfer.value = if (saved > 0) "本组已回传 $saved 个文件" else "本组没有取回文件"
            _downloading.value = false
        }
    }

    var autoTransfer = true
        private set
    var transferRaw = true
        private set

    /** 连拍排队：开着时拍完只记对象、先不下载，等手动点「回传本组」。 */
    var holdMode = false
        private set

    // ---- 断线自动重连 ----
    @Volatile private var manualStop = false
    @Volatile private var lastContext: Context? = null
    @Volatile private var lastIp = AP_DEFAULT_IP
    @Volatile private var lastMode = NikonPtpClient.ConnectionMode.CAMERA_AP
    private var reconnectJob: Job? = null
    /** 本轮是否真的连上过：没连上过就不自动重连，免得相机热点没开时手机一直空转重试。 */
    @Volatile private var everConnected = false
    /** 每次用户主动 connect/disconnect 都换序号；旧重连线程发现序号变了就自行退出，避免偷偷掐掉新连接。 */
    @Volatile private var attemptSeq = 0
    /** 参数面板是否已为本轮连接读过了。 */
    @Volatile private var propsLoaded = false
    /** 每轮连接只打一次属性体检，够定位问题又不刷屏。 */
    @Volatile private var panelDiagDone = false
    /** 被 0x200f 拒绝过的属性码 → 冷却截止时间。只冷却 30 秒，不再一次失败就永久拉黑。 */
    private val deniedWrites = HashMap<Int, Long>()
    private fun deniedUntil(code: Int): Long = deniedWrites[code] ?: 0L
    private fun denyWrites(code: Int) { deniedWrites[code] = SystemClock.elapsedRealtime() + 30_000L }

    // ---- 参数轮询：机身 dial 一转，手机要跟着改 ----
    private var pollJob: Job? = null
    private var pollFails = 0
    private var pollBackoffMs = 2500L
    /** 取景时每帧都在占通道，只查最关键的几项；空闲时整表回读（含只读回显的档位）。 */
    private val pollFull = listOf(
        0x500D, 0x5007, 0x500F, 0x5010,           // 四项可写
        0x500E, 0x5004, 0x500A, 0x500B, 0x5005, 0x5013,  // 曝光模式/画质/对焦/测光/白平衡/释放：只回显机身
    )
    private val pollLight = listOf(0x500E, 0x500D, 0x5007, 0x500F, 0x5010)

    /** 空闲心跳：只要连着，30 秒发一发 GetDeviceInfo，不让命令通道长时间零流量。 */
    private var heartbeatJob: Job? = null
    private fun now(): Long = SystemClock.elapsedRealtime()

    private var appContext: Context? = null

    /** 是否走 USB 有线通道（USB 下取景/快门用 UsbPtpClient，参数与读卡暂未接）。 */
    @Volatile private var usingUsb = false
    private val usbClient = com.spektralab.android.data.tether.nikon.UsbPtpClient()
    private var usbReceiverRegistered = false

    private val listener = object : NikonPtpClient.NikonEventListener {
        private var deviceInfoLogged = false

    override fun onConnected() {
        if (!deviceInfoLogged) {
            deviceInfoLogged = true
            scope.launch { runCatching { client.dumpDeviceInfo() } }
        }
        everConnected = true
        note("相机已连接")
        startHeartbeat()
        // 轮询跟着连接走，不跟页签走：离开参数页、切到别的 App、锁屏以后链路上仍然有包，
        // 相机热点那条空闲 TCP 就不会被回收。
        startPolling()
        }
        override fun onDisconnected(reason: String) {
            note("连接断开：$reason")
            stopHeartbeat()
            stopPolling()
            scheduleReconnect()
        }
        override fun onLog(msg: String) = note(msg)
        override fun onTransferStatus(message: String) { _transfer.value = message }

        override suspend fun onAutoFileReceived(fileName: String, bytes: ByteArray) {
            persist(fileName, bytes)
        }

        override fun onLiveViewFrame(bitmap: Bitmap) = Unit

        override fun onPhotoSeen(handle: Int) {
            _shotsTaken.value += 1
        }

        override fun onPhotosHeld(count: Int) {
            _heldCount.value = count
        }
    }

    private fun note(message: String) {
        _log.value = (_log.value + message).takeLast(40)
    }

    /** 给前台服务用的日志入口：WLAN 链路保住/丢失这类系统层事件也要出现在联机日志里。 */
    fun logFromService(message: String) = note(message)

    /**
     * 心跳随连接起停，不跟界面走。原来只有参数页/连接页停留时才发属性包，
     * 用户返回主界面、切到别的 App、锁屏之后，命令通道可以几分钟没有任何流量，
     * 相机热点上的空闲 TCP 就被回收，回来一看是 `Software caused connection abort`。
     */
    private fun startHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = scope.launch {
            while (true) {
                if (connected.value) {
                    val alive = runCatching { client.keepAlive() }.getOrDefault(false)
                    if (!alive && connected.value) note("心跳没得到回应，等重连")
                }
                delay(30_000)
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }


    /** USB 有线：找到 USB 上的尼康相机，拿到系统授权后连接。Z 50 只有 USB 通道能实时取景。 */
    fun connectUsb(context: Context) {
        val app = context.applicationContext
        appContext = app
        lastContext = app
        val manager = app.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager
        val device = manager.deviceList.values.firstOrNull { it.vendorId == 0x04B0 }
            ?: manager.deviceList.values.firstOrNull { d ->
                (0 until d.interfaceCount).any {
                    d.getInterface(it).interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_STILL_IMAGE
                }
            }
        if (device == null) {
            client.publishStage("未发现 USB 相机")
            note("没有找到 USB 相机：插好数据线，并在相机 USB 模式里选 PTP/图片传输")
            return
        }
        if (!manager.hasPermission(device)) {
            if (!usbReceiverRegistered) {
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: android.content.Intent?) {
                        if (intent?.action != USB_PERMISSION_ACTION) return
                        val granted = intent.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        note(if (granted) "USB 权限已允许，正在连接…" else "USB 权限被拒绝")
                        if (granted) appContext?.let { openUsb(it, device) }
                    }
                }
                androidx.core.content.ContextCompat.registerReceiver(
                    app,
                    receiver,
                    android.content.IntentFilter(USB_PERMISSION_ACTION),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                usbReceiverRegistered = true
            }
            val pending = android.app.PendingIntent.getBroadcast(
                app,
                0,
                android.content.Intent(USB_PERMISSION_ACTION).setPackage(app.packageName),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            manager.requestPermission(device, pending)
            client.publishStage("等待系统 USB 授权")
            note("请在系统弹窗里点“允许”，授权后会自动连接")
            return
        }
        openUsb(app, device)
    }

    private fun openUsb(app: Context, device: android.hardware.usb.UsbDevice) {
        manualStop = false
        attemptSeq++
        reconnectJob?.cancel()
        reconnectJob = null
        usingUsb = true
        everConnected = false
        client.publishStage("正在通过 USB 连接相机…")
        val ok = runCatching {
            usbClient.connectDevice(app, device, object : com.spektralab.android.data.tether.nikon.UsbPtpClient.UsbEventListener {
                override fun onConnected(cameraName: String) {
                    everConnected = true
                    client.publishConnected(true)
                    client.publishCameraLabel(cameraName)
                    client.publishStage("USB 已连接（取景与快门可用）")
                    note("USB 已连接：$cameraName")
                }

                override fun onDisconnected(reason: String) {
                    if (!usingUsb) return
                    client.publishConnected(false)
                    client.publishStage("USB 已断开：$reason")
                    note("USB 断开：$reason")
                }

                override fun onLiveViewFrame(bitmap: android.graphics.Bitmap) {
                    client.publishLiveView(true, bitmap)
                }

                override fun onPhotoCaptured(handle: Int) {
                    _shotsTaken.value = _shotsTaken.value + 1
                }

                override fun onLog(msg: String) {
                    note(msg)
                }
            })
        }.getOrDefault(false)
        if (!ok) {
            usingUsb = false
            client.publishConnected(false)
            client.publishStage("USB 连接失败")
            note("USB 连接失败：确认数据线、相机处于 PTP/图片传输模式、系统已授权")
        }
    }
    fun prepare(context: Context) {
        appContext = context.applicationContext
        CameraImportStore.refresh(context)
    }

    fun connect(context: Context, ip: String, mode: NikonPtpClient.ConnectionMode) {
        prepare(context)
        manualStop = false
        everConnected = false
        attemptSeq++
        reconnectJob?.cancel(); reconnectJob = null
        stopHeartbeat()
        propsLoaded = false
        panelDiagDone = false
        deniedWrites.clear()
        pollFails = 0
        pollBackoffMs = 2500L
        _cameraProps.value = emptyMap()
        lastContext = context.applicationContext
        lastIp = ip
        lastMode = mode
        client.autoTransferJpeg = autoTransfer
        client.autoTransferRaw = transferRaw
        client.holdNewPhotos = holdMode
        _heldCount.value = 0
        _shotsTaken.value = 0
        runCatching {
            context.startForegroundService(Intent(context, TetherService::class.java))
        }
        _transfer.value = "正在连接 $ip"
        client.startNikonWiWatch(context, ip, listener, mode)
    }

    fun disconnect() {
        if (usingUsb) { runCatching { usbClient.disconnect() }; usingUsb = false }
        manualStop = true
        attemptSeq++
        stopHeartbeat()
        reconnectJob?.cancel(); reconnectJob = null
        client.stopNikonWatch()
        propsLoaded = false
        _cameraProps.value = emptyMap()
        _heldCount.value = 0
        appContext?.let { runCatching { it.stopService(Intent(it, TetherService::class.java)) } }
        _transfer.value = ""
    }

    /**
     * 非主动断开后的后台退避重连。同一时刻只允许一个重连线程；
     * 线程记住自己启动时的序号，用户再手动 connect / disconnect 时会换序号让它自动退出，
     * 绝不覆盖用户刚发起的新连接尝试（上一版的"怎么切都连不上"就是这个线程在反复掐新会话）。
     */
    private fun scheduleReconnect() {
        if (manualStop) return
        if (!everConnected) return
        val ctx = lastContext ?: return
        if (reconnectJob?.isActive == true) return
        val seq = attemptSeq
        reconnectJob = scope.launch {
            var backoff = 3000L
            while (!manualStop && seq == attemptSeq) {
                delay(backoff)
                if (manualStop || seq != attemptSeq || connected.value) return@launch
                note("连接已断开，正在自动重连…")
                prepare(ctx)
                client.autoTransferJpeg = autoTransfer
                client.autoTransferRaw = transferRaw
                runCatching { ctx.startForegroundService(Intent(ctx, TetherService::class.java)) }
                client.startNikonWiWatch(ctx, lastIp, listener, lastMode)
                // 给这一次尝试留足握手时间，期间不再叠加新的尝试。
                var waited = 0L
                while (waited < 12_000L && !connected.value && seq == attemptSeq && !manualStop) {
                    delay(250); waited += 250
                }
                if (connected.value || seq != attemptSeq || manualStop) return@launch
                backoff = (backoff * 3 / 2).coerceAtMost(15_000L)
            }
        }
    }

    fun startLiveView() {
        if (usingUsb) { usbClient.startLiveView(); client.publishLiveView(true); return }
        client.startLiveView()
    }

    fun stopLiveView() {
        if (usingUsb) { usbClient.stopLiveView(); client.publishLiveView(false); return }
        client.stopLiveView()
    }

    fun setAutoTransfer(enabled: Boolean) {
        autoTransfer = enabled
        client.autoTransferJpeg = enabled
        note(if (enabled) "已开启拍完自动回传" else "已关闭拍完自动回传")
    }

    fun setTransferRaw(enabled: Boolean) {
        transferRaw = enabled
        client.autoTransferRaw = enabled
        note(if (enabled) "RAW（NEF）也会一起取回" else "只取机内 JPG")
    }

    fun setQueueOnly(enabled: Boolean) {
        holdMode = enabled
        client.holdNewPhotos = enabled
        if (!enabled) _heldCount.value = client.heldCountNow()
        note(if (enabled) "连拍排队：拍完先不回传，攒够再一键取回" else "连拍排队已关闭，拍完照常自动回传")
    }

    /** 遥控按快门；返回码 0x2001 成功，0x200f 为机身拒绝。 */
    fun capture() {
        if (usingUsb) { runCatching { usbClient.triggerCapture() }; note("USB 快门已触发"); return }
        if (!connected.value) {
            note("还没连上相机，按不了快门")
            return
        }
        scope.launch {
            val code = runCatching { client.captureNow() }.getOrDefault(-1)
            val text = when (code) {
                0x2001 -> "快门已触发"
                0x200f -> "机身拒绝了无线快门（0x200f），需在机身开放遥控"
                0x2019 -> "机身正忙，稍后再按"
                else -> "快门失败：0x${Integer.toHexString(code)}"
            }
            note(text)
            _transfer.value = text
        }
    }

    /**
     * 拉取面板属性（光圈/快门/ISO/曝光模式/对焦模式）。
     * 只在进入「控制与取景」页时按需读一轮：连接刚建立就狂发 0x1014 容易把 PTP/IP 通道带偏。
     */
    /** 取景中点击画面 → 点对焦。无线与 USB 都可调用（USB 走 UsbPtpClient 的 0x9206）。 */
    fun focusAt(nx: Float, ny: Float, pixelW: Int, pixelH: Int) {
        if (usingUsb) {
            runCatching { usbClient.setFocusPoint(nx, ny) }
            note("USB 触摸对焦 X=${(nx * 100).toInt()}% Y=${(ny * 100).toInt()}%")
            return
        }
        if (!client.isLiveViewActive.value) {
            note("触摸对焦：请先打开取景")
            return
        }
        scope.launch {
            val code = runCatching { client.focusAt(nx, ny, pixelW, pixelH) }.getOrDefault(-1)
            note(
                when (code) {
                    0x2001 -> "已对焦到触点（${(nx * 100).toInt()}%, ${(ny * 100).toInt()}%）"
                    0x2005 -> "机身不支持屏幕点对焦（0x2005）"
                    0x200f -> "机身拒绝了点对焦（0x200f）"
                    -2 -> "取景未开启"
                    -1 -> "相机未连接"
                    else -> "点对焦返回 0x${code.toString(16)}"
                }
            )
        }
    }

    private fun applyDescs(desc: Map<Short, NikonPtpClient.PropDesc>) {
        _cameraProps.value = desc.mapKeys { (code, _) -> code.toInt() }.mapValues { (code, d) ->
            PanelProp(
                code = code,
                writable = d.writable,
                dataType = d.dataType,
                current = d.currentRaw,
                options = d.enumValues.toList(),
                min = d.rangeMin,
                max = d.rangeMax,
                step = d.rangeStep,
            )
        }
    }

    fun refreshProps(force: Boolean = false) {
        if (!connected.value) return
        if (propsLoaded && !force) return
        propsLoaded = true
        scope.launch {
            runCatching {
                val desc = client.readPanelProps()
                applyDescs(desc)
                val iso = desc[0x500F.toShort()]
                val focus = desc[0x500A.toShort()]
                val quality = desc[0x5004.toShort()]
                note(
                    "参数 raw：快门0x500D=" + (desc[0x500D.toShort()]?.currentRaw ?: -1L) +
                    " 光圈0x5007=" + (desc[0x5007.toShort()]?.currentRaw ?: -1L) +
                    " ISO0x500F=" + (iso?.currentRaw ?: -1L) +
                    " 补偿0x5010=" + (desc[0x5010.toShort()]?.currentRaw ?: -1L) +
                    " 快门档位数=" + (desc[0x500D.toShort()]?.enumValues?.size ?: 0)
                )
                // 三个争议属性的机身原话：类型码、可写位、取值域，日志一次看全。
                note("ISO域 type=0x" + Integer.toHexString(iso?.dataType ?: -1) +
                        " 可写=" + (iso?.writable == true) +
                        " 档位数=" + (iso?.enumValues?.size ?: 0) +
                        " 值=" + (iso?.enumValues?.take(12)?.joinToString(",") ?: "范围${iso?.rangeMin}~${iso?.rangeMax}/${iso?.rangeStep}"))
                note("对焦域 type=0x" + Integer.toHexString(focus?.dataType ?: -1) +
                        " 可写=" + (focus?.writable == true) +
                        " 值=" + (focus?.enumValues?.joinToString(",") ?: "无"))
                note("画质域 type=0x" + Integer.toHexString(quality?.dataType ?: -1) +
                        " 可写=" + (quality?.writable == true) +
                        " 值=" + (quality?.enumValues?.joinToString(",") ?: "无"))
                if (!panelDiagDone) {
                    panelDiagDone = true
                    // 机身自己公布的属性清单逐条体检：可写位、类型码、取值域一次看全。
                    client.dumpPropertyAudit()
                }
                note(if (desc.isEmpty()) "相机没有放行任何拍摄参数（无线 profile 限制）" else "已读取 ${desc.size} 项拍摄参数")
            }.onFailure { note("读取拍摄参数失败：${it.message}") }
        }
    }

    /**
     * 机身拨盘一转，手机要跟着变：每 2.5 秒只读一轮当前值（0x1015），不重读描述。
     * 取景中只读最关键的 5 项，别把帧通道的带宽吃光；连续失败三次自动退避到 10 秒。
     */
    fun startPolling() {
        if (usingUsb || pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                if (connected.value) pollOnce()
                delay(pollBackoffMs)
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private suspend fun pollOnce() {
        if (_downloading.value || _loadingFiles.value) return
        val props = _cameraProps.value
        if (props.isEmpty()) return
        val codes = (if (client.isLiveViewActive.value) pollLight else pollFull).filter { props.containsKey(it) }
        if (codes.isEmpty()) return
        val values = runCatching {
            client.readPanelValues(codes) { props[it]?.dataType ?: -1 }
        }.getOrNull()
        if (values.isNullOrEmpty()) {
            pollFails++
            if (pollFails >= 3) { pollBackoffMs = 10_000L; pollFails = 0 }
            return
        }
        pollFails = 0
        if (pollBackoffMs != 2500L) pollBackoffMs = 2500L
        var next: Map<Int, PanelProp> = props
        var changed: String? = null
        for ((code, raw) in values) {
            val prop = props[code] ?: continue
            // 曝光补偿是 int16，按无符号读回来 64836 这种要还原成 -700。
            val signed = if (code == 0x5010 && raw > 0x7FFF) raw - 0x10000 else raw
            if (signed == prop.current) continue
            next = next + (code to prop.copy(current = signed))
            changed = "0x" + code.toString(16) + "：" + prop.current + " → " + signed
        }
        if (changed != null) {
            _cameraProps.value = next
            // 只在日志里留一条，免得机身抖动的时候刷屏。
            note("机身同步 $changed")
        }
    }

    /**
     * 写回单个面板属性；机身回了什么码、写进去什么值，全部落到日志，失败再回滚显示。
     * 白名单之外的属性一律不下发——对焦、画质、测光、白平衡、释放、曝光模式这些位在 Z 系各型号上
     * 要么被拒（Z50 一代 0x500A 四档全回 0x200f），要么档位名各机型不一样，只回显最稳。
     */
    fun writeProp(code: Int, raw: Long) {
        val prop = _cameraProps.value[code] ?: return
        val hex = "0x" + code.toString(16)
        if (code !in NikonPtpClient.WRITABLE_PANEL_CODES) {
            note("参数只读：$hex 只做机身回显，手机上不下发（可写的只有快门/光圈/ISO/补偿四项）")
            return
        }
        // 描述里的可写位只当参考，不再当门禁：Z50 把 0x500D 快门标成只读，
        // 结果界面上快门直接锁死点不开。四项白名单内的属性一律放行写请求，机身收不收由响应码说。
        if (deniedUntil(code) > now()) {
            note("参数写入冷却中：$hex 刚被机身拒绝过，30 秒后再试（详情见上一条响应码）")
            return
        }
        // 乐观更新：立刻把界面上的值换掉，避免"设成功了但显示还是旧值"
        _cameraProps.value = _cameraProps.value + (code to prop.copy(current = raw))
        scope.launch {
            val result = runCatching { client.writePanelProp(code.toShort(), prop.dataType, raw) }
                .getOrNull()
            if (result == null) {
                note("参数写入异常：$hex = $raw")
                _cameraProps.value = _cameraProps.value + (code to prop)
                return@launch
            }
            if (!result.accepted) {
                // 0x200f = PTP AccessDenied：这一位机身根本不让你写，跟宽度、跟取值都无关。
                val why = when (result.responseCode) {
                    0x200f -> "拒绝访问，属于只读位"
                    0x2015 -> "取值不在机身档位里"
                    0x201c -> "机身不接受这个档位"
                    0x2005 -> "机身不支持这条操作"
                    else -> "PTP 0x" + Integer.toHexString(result.responseCode)
                }
                val rolled = if (result.responseCode == 0x200f) {
                    // 一次 AccessDenied 不再永久拉黑这一位：Z50 一代在很多状态下（机身忙、转盘锁着）
                    // 都会先回一发 0x200f，永久标只读会把本来能写的档位焊死。
                    // 改成 30 秒冷却，冷却期内提示只读，过后允许再试一次，界面上的可写位也跟着保留。
                    denyWrites(code)
                    prop
                } else prop
                note("参数写入被拒：$hex = $raw（${result.width}字节，$why）")
                _cameraProps.value = _cameraProps.value + (code to rolled)
                return@launch
            }
            val back = result.readback
            if (back == Long.MIN_VALUE) {
                note("参数已写入：$hex = $raw（${result.width}字节，回读失败）")
                return@launch
            }
            if (back == raw) {
                note("参数已写入并确认：$hex = $raw（${result.width}字节）")
                return@launch
            }
            // 机身把值挪到了别的档位：界面按机身真值显示，别停在我们发出去的数上。
            note("机身改了值：$hex 发 $raw → 实际 $back（${result.width}字节，按机身值显示）")
            _cameraProps.value = _cameraProps.value + (code to prop.copy(current = back))
        }
    }

    /** 相机图库：枚举机身卡上的照片（按最近优先）。 */
    fun loadCameraFiles(count: Int = 120) {
        if (usingUsb) { _transfer.value = "USB 通道暂不支持读卡，切回无线再用图库"; return }
        if (!connected.value || _loadingFiles.value) return
        scope.launch {
            _loadingFiles.value = true
            _transfer.value = "正在读取相机图库…"
            runCatching {
                val files = withContext(Dispatchers.IO) {
                    client.fetchCameraPhotos(0, count, prepareTransfer = true, newestFirst = _sortNewestFirst.value)
                }
                _cameraFiles.value = files
                _transfer.value = if (files.isEmpty()) (client.storageStatus.ifBlank { "相机没有返回可显示的文件" }) else "相机图库：${files.size} 个文件"
            }.onFailure {
                _transfer.value = "读取相机图库失败：${it.message}"
                note("读取相机图库失败：${it.message}")
            }
            _loadingFiles.value = false
        }
    }

    /** 相机图库：把勾选的文件逐个下载并保存（与自动回传同一套落盘逻辑）。 */
    fun downloadCameraFiles(
        files: List<com.spektralab.android.data.tether.nikon.CameraStorageFile>,
        onDone: (Int) -> Unit = {},
    ) {
        if (files.isEmpty() || _downloading.value) return
        scope.launch {
            _downloading.value = true
            var saved = 0
            try {
                files.forEachIndexed { index, file ->
                    _transfer.value = "正在取回 ${file.fileName}（${index + 1}/${files.size}）"
                    val bytes = withContext(Dispatchers.IO) { client.downloadCameraPhoto(file.handle) }
                    if (bytes == null || bytes.isEmpty()) {
                        note("下载失败：${file.fileName}")
                        return@forEachIndexed
                    }
                    if (persist(file.fileName, bytes)) saved++
                }
                _transfer.value = if (saved > 0) "已取回 $saved 个文件" else "没有取回文件"
            } catch (e: Exception) {
                _transfer.value = "取回失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                _downloading.value = false
                withContext(Dispatchers.Main) { onDone(saved) }
            }
        }
    }

    /** 手动拉取机身最新的若干张（RAW+JPG 各算一张）。 */
    fun pullLatest(context: Context, count: Int = 10, onDone: (Int) -> Unit = {}) {
        if (_downloading.value) return
        scope.launch {
            _downloading.value = true
            var saved = 0
            try {
                val files = withContext(Dispatchers.IO) { client.fetchCameraPhotos(0, count * 2, prepareTransfer = true) }
                val targets = files.take(count)
                if (targets.isEmpty()) {
                    _transfer.value = "相机没有返回可下载的文件"
                }
                for (file in targets) {
                    _transfer.value = "正在下载 ${file.fileName}（${file.sizeFormatted}）"
                    val bytes = withContext(Dispatchers.IO) { client.downloadCameraPhoto(file.handle) }
                    if (bytes == null || bytes.isEmpty()) {
                        note("下载失败：${file.fileName}")
                        continue
                    }
                    val name = normalizeName(file.fileName, bytes)
                    if (persist(name, bytes)) saved++
                }
                _transfer.value = if (saved > 0) "已取回 $saved 个文件" else "没有取回文件"
            } catch (e: Exception) {
                _transfer.value = "拉取失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                _downloading.value = false
                withContext(Dispatchers.Main) { onDone(saved) }
            }
        }
    }

    private suspend fun persist(fileName: String, bytes: ByteArray): Boolean {        val context = appContext ?: return false
        val name = normalizeName(fileName, bytes)
        val item = withContext(Dispatchers.IO) { CameraImportStore.save(context, name, bytes) }
        if (item == null) {
            note("保存失败：$name")
            return false
        }
        _savedTotal.value += 1
        enqueueImport(item.uri)
        _transfer.value = "已存入：${item.fileName}（${item.sizeText}）"
        note("回传完成：${item.fileName} ${item.sizeText}")
        if (bytes.size < 64 * 1024) note("提示：$name 体积异常，可能被相机截断")
        return true
    }

    /** 相机给的文件名可能没扩展名或带了不允许的字符，按文件头补一个。 */
    private fun normalizeName(fileName: String, bytes: ByteArray): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in setOf("jpg", "jpeg", "nef", "nrw")) return fileName
        val magic = when {
            bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "jpg"
            bytes.size >= 4 && (bytes[0] == 'M'.code.toByte() || bytes[0] == 'I'.code.toByte()) -> "nef"
            else -> "jpg"
        }
        return "${fileName.substringBeforeLast('.', fileName)}.$magic"
    }
}