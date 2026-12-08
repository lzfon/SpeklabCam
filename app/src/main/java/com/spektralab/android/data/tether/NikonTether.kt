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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/** 授权广播里带上的轮次号 key，用来挡过期回调。 */

private const val USB_ATTEMPT_EXTRA = "com.spektralab.android.revamp.USB_ATTEMPT"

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
    /**
     * 曝光模式档位名。**档位码与界面上那格（enumLabel）必须一张表**：上一版这里把 raw=3 写成了 "AUTO"，
     * 而界面显示的是 "A"，于是光圈优先被判成 P/AUTO 那一类，光圈也跟着被锁死 —— 用户看到的
     * 「除了 M 档其余全锁」就是这么来的。认不出来的码一律返回 null，宁可放开也别乱锁。
     */
    fun modeName(modeRaw: Long?): String? = when (modeRaw) {
        1L, 0x8052L -> "M"
        2L, 0x8011L -> "P"
        3L -> "A"
        4L, 0x8012L -> "S"
        0x8010L -> "AUTO"
        0x8050L -> "U1"
        0x8051L -> "U2"
        else -> null
    }

    /** 日志/提示用的档位名：认不出来就写「未知档位」，别把 null 印给用户。 */
    fun modeNameText(modeRaw: Long?): String = modeName(modeRaw) ?: "未知档位"

        /**
     * 按曝光模式判断这一格是不是机身自己定死的：返回要拦的中文格名，null 表示可以下发。
     *
     * 口径（现场拍板）：只有 A / S / M / P / AUTO 这五档的参数是机身自己在动、手机能跟着设；
     * **其余一切档位**（场景、特效、夜景、U1/U2 以及认不出来的码）机身上根本不给设光圈快门，
     * 手机一下发必然被拒并掉线，所以光圈、快门两格一律锁死，只留 ISO 可调、其余照实回显机身值。
     * - A：光圈机身自定 → 锁快门；S：快门机身自定 → 锁光圈；
     * - P / AUTO：两格都是机身定的 → 都锁；M：两格都归手机；
     * - 档位还没读到（null）先不锁：刚连上那半秒面板本来就空，别把整块弄成灰的。
     * （0x500D 快门 / 0x5007 光圈：面板上那两个常量在界面文件里是私有的，这里按 PTP 码直写。）
     */
    fun cellLockedByMode(code: Int, modeRaw: Long?): String? {
        if (code != 0x500D && code != 0x5007) return null // ISO 等其余格子任何档位都可调
        if (modeRaw == null) return null
        return when (modeName(modeRaw)) {
            "A" -> if (code == 0x500D) "快门" else null
            "S" -> if (code == 0x5007) "光圈" else null
            "M" -> null
            "P", "AUTO" -> if (code == 0x500D) "快门" else "光圈"
            else -> if (code == 0x500D) "快门" else "光圈" // 场景/特效/U1/U2/未知：机身不给设
        }
    }

    /**
     * 这一轮读回的原始值能不能显示：枚举位必须落在机身自己公布的档位里；
     * 有范围位的落在范围内；两者都没有的只认非零值（0 一般是「没读到」）。
     */
    private fun PanelProp.showsFineAt(raw: Long): Boolean = when {
        options.isNotEmpty() -> raw in options
        max > min -> raw in min..max
        else -> raw > 0L
    }

        /**
     * 机身这轮报回的描述里，USB 面板四格有几格拿到了「真能显示」的当前值。
     *
     * 只判「描述非空」不够严：机身刚醒时 GetPropDesc 会把四项描述都列出来、Current 却全是 0，
     * 界面就是四道横杠；而面板非空，补读整块描述那条路永远走不到 —— 现场反复出现的
     * 「参数要切一下页面再切回来才显示」就是这么来的（切页面那一次走了 force 重读才捞到真值）。
     */
    private fun usbTrustedCells(desc: Map<Int, com.spektralab.android.data.tether.nikon.NikonUsbTether.PropInfo>): Int =
        USB_PANEL_CODES.count { code ->
            val info = desc[code] ?: return@count false
            when {
                info.options.isNotEmpty() -> info.current in info.options
                info.max > info.min -> info.current in info.min..info.max
                else -> info.current > 0L
            }
        }

    /** 界面上那格面板值能不能算出值：和 pollOnce 用的 showsFineAt 同一口径。 */
    private fun Map<Int, PanelProp>.trustedCells(): Int = USB_PANEL_CODES.count { code ->
        val prop = this[code] ?: return@count false
        prop.showsFineAt(prop.current)
    }

    /** 图库排序：true=新照片在前。 */
    private val _sortNewestFirst = MutableStateFlow(true)
    val sortNewestFirst: StateFlow<Boolean> = _sortNewestFirst.asStateFlow()

    /** 切换图库排序（在已读列表上原地反转，不再重新枚举机身）。 */
    fun toggleSort() {
        _sortNewestFirst.value = !_sortNewestFirst.value
        _cameraFiles.value = _cameraFiles.value.reversed()
    }

    /**
     * 相机图库页换排列方式（三档）：这里只调取数方向——只有「日期 旧→新」需要机身反过来给，
     * 其余按机身默认顺序。分隔条、折叠、按日期全选都在界面里做，不再原地 reverse，
     * 免得界面分了组又被这里翻一次。
     */
    fun applyGallerySort(sortId: String) {
        _sortNewestFirst.value = sortId != "date_asc"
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
        val usb = if (usingUsb) usbEngine else null
        if (usb != null) {
            scope.launch {
                _downloading.value = true
                _transfer.value = "正在回传本组 ${usb.heldCount()} 张"
                val saved = runCatching { usb.flushHeld() }.getOrDefault(0)
                _transfer.value = if (saved > 0) "本组已回传 $saved 个文件" else "本组没有取回文件"
                _downloading.value = false
            }
            return
        }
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
    /** 本次 USB 授权的序号：PendingIntent 与广播回调对得上号才认，防止上一轮的「拒绝」串台。 */
    @Volatile private var usbAuthTag = 0
    /** 等着授权的那台机身：广播里不能再闭包 device，重新插拔后那是个过期的对象。 */
    @Volatile private var pendingUsbDevice: android.hardware.usb.UsbDevice? = null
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
    /** 面板只剩四格，空闲与取景期间读的是同一批属性，不再分两套清单。 */
    private val pollCodes = listOf(0x500E, 0x5007, 0x500D, 0x500F)
    /** USB 首轮读取面板用的码表（顺序即面板顺序）。 */
    private val USB_PANEL_CODES = listOf(0x500E, 0x5007, 0x500D, 0x500F)

    /** 空闲心跳：只要连着，30 秒发一发 GetDeviceInfo，不让命令通道长时间零流量。 */
    private var heartbeatJob: Job? = null
    private fun now(): Long = SystemClock.elapsedRealtime()

    private var appContext: Context? = null

    /** 是否走 USB 有线通道。USB 与无线现在共用同一套参数表、图库与回传口径，只是引擎不同。 */
    @Volatile private var usingUsb = false
    /** USB 会话引擎（PTP over USB，复用 ptp 包的通用栈）；断开后置空。 */
    @Volatile private var usbEngine: com.spektralab.android.data.tether.nikon.NikonUsbTether? = null
    private var usbReceiverRegistered = false

    /** 「连接中」的唯一真相：一次尝试开始置 true，连上 / 失败 / 超时 / 取消都必须落回 false。 */
    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    /** 让「连接中」不会永远挂着：15 秒还没连上就判失败，用户可以直接再点一次重试。 */
    private var connectWatchdog: Job? = null

    /** 让「连接中」不会永远挂着：20 秒还没连上就判失败，用户可以直接再点一次重试。 */
    private fun startConnectWatchdog() {
        connectWatchdog?.cancel()
        connectWatchdog = scope.launch {
            delay(20_000)
            if (_connecting.value && !connected.value) {
                _connecting.value = false
                note("连接超时：20 秒没有握手完成，检查数据线 / 相机 PTP 模式 / 授权后再试")
            }
        }
    }

    private val listener = object : NikonPtpClient.NikonEventListener {
        private var deviceInfoLogged = false

    override fun onConnected() {
        if (!deviceInfoLogged) {
            deviceInfoLogged = true
            scope.launch { runCatching { client.dumpDeviceInfo() } }
        }
        everConnected = true
        _connecting.value = false
        connectWatchdog?.cancel(); connectWatchdog = null
        note("相机已连接")
        startHeartbeat()
        // 轮询跟着连接走，不跟页签走：离开参数页、切到别的 App、锁屏以后链路上仍然有包，
        // 相机热点那条空闲 TCP 就不会被回收。
        startPolling()
        }
        override fun onDisconnected(reason: String) {
            note("连接断开：$reason")
            _connecting.value = false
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
        // 同步进 logcat：现场只靠截图里的日志行太难取证，adb logcat -s SpekLabTether 才够定位。
        android.util.Log.i("SpekLabTether", message)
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


    /** USB 上一轮断开的收尾协程；下一次连接开始前必须先等它把 CloseSession 发完。 */
    private var usbCloseJob: Job? = null
    /** 同一时刻只允许一次 USB 开会话：授权广播与轮询兜底可能同时到。 */
    @Volatile private var usbOpening = false

    /**
     * 授权广播在 ColorOS 上不一定落地（现场表现是点了「允许」还卡在连接中，必须再点一次）。
     * 广播照旧注册，另外加一条轮询兜底：最多等 20 秒，机身权限一到位就直接开会话。
     */
    private fun watchUsbPermission(app: Context, device: android.hardware.usb.UsbDevice, manager: android.hardware.usb.UsbManager) {
        if (usbPermissionJob?.isActive == true) return
        usbPermissionJob = scope.launch {
            var waited = 0L
            while (waited < 20_000L) {
                delay(400); waited += 400
                if (usbOpening || connected.value) break
                if (manager.hasPermission(device)) {
                    note("已确认系统放行 USB，正在连接")
                    pendingUsbDevice = device
                    openUsb(app, device)
                    break
                }
            }
            if (!usbOpening && !connected.value && !manager.hasPermission(device)) {
                note("等了 20 秒没拿到 USB 授权：弹窗里点「允许」（可以勾选「always allow」），再点一次连接")
                _connecting.value = false
            }
        }
    }

    private var usbPermissionJob: Job? = null

    /** USB 有线：找到 USB 上的尼康相机，拿到系统授权后连接。 */
    fun connectUsb(context: Context) {
        val app = context.applicationContext
        appContext = app
        lastContext = app
        val manager = app.getSystemService(Context.USB_SERVICE) as? android.hardware.usb.UsbManager
        if (manager == null) {
            // 个别 ROM 在受限场景（工作资料/无障碍隔离）会返回 null，直接 NPE 会让"点了没反应"
            client.publishStage("系统 USB 服务不可用")
            _connecting.value = false
            note("系统没有交出 USB 服务：请确认当前用户环境允许访问 USB，或重启手机后重试")
            return
        }
        // 尼康有两个厂商号：老机型 0x04B0、Z 系新固件 0x2D23；都没有就退回按 Still Image 接口找
        val device = manager.deviceList.values.firstOrNull {
            it.vendorId == 0x04B0 || it.vendorId == 0x2D23
        } ?: manager.deviceList.values.firstOrNull { d ->
            (0 until d.interfaceCount).any {
                d.getInterface(it).interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_STILL_IMAGE
            }
        }
        if (device == null) {
            client.publishStage("未发现 USB 相机")
            _connecting.value = false
            note("没有找到 USB 相机：插好数据线，并在相机 USB 模式里选 PTP/图片传输")
            return
        }
        if (!manager.hasPermission(device)) {
            pendingUsbDevice = device
            usbAuthTag++
            val tag = usbAuthTag
            if (!usbReceiverRegistered) {
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: android.content.Intent?) {
                        if (intent?.action != USB_PERMISSION_ACTION) return
                        val granted = intent.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        val from = intent.getIntExtra(USB_ATTEMPT_EXTRA, -1)
                        if (from != usbAuthTag) {
                            // 上一轮那次授权（哪怕回的是「拒绝」）会在这一轮才飘回来：现场 22:17 用户明明点了
                            // 「确定」，日志却写着「USB 权限被拒绝」，就是串了这一发过期广播。
                            note("收到一次过期的 USB 授权回调（第 $from 次，本轮是第 $usbAuthTag 次），忽略")
                            return
                        }
                        if (granted) {
                            note("USB 权限已允许，正在连接…")
                            usbPermissionJob?.cancel(); usbPermissionJob = null
                            val target = pendingUsbDevice
                            if (target != null) openUsb(app, target)
                        } else {
                            note("USB 授权没通过（系统回了拒绝），再点一次连接")
                            _connecting.value = false
                        }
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
            _connecting.value = true
            startConnectWatchdog()
            val pending = android.app.PendingIntent.getBroadcast(
                app,
                tag,
                android.content.Intent(USB_PERMISSION_ACTION)
                    .setPackage(app.packageName)
                    .putExtra(USB_ATTEMPT_EXTRA, tag),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT,
            )
            manager.requestPermission(device, pending)
            client.publishStage("等待系统 USB 授权")
            note("请在系统弹窗里点“允许”，授权后会自动连接")
            watchUsbPermission(app, device, manager)
            return
        }
        openUsb(app, device)
    }

    /**
     * 真正建立 USB PTP 会话。整个过程只有一个入口、一个出口：
     * 开头把状态清干净、连接中置 true；成功 / 失败 / 超时都必须在 finally 里把「连接中」放掉，
     * 否则按钮就会永远停在「连接中」，用户再点一下又变成断开——这正是 1.3.9 用户报的那个循环。
     */
    private fun openUsb(app: Context, device: android.hardware.usb.UsbDevice) {
        if (usbOpening) {
            note("已经在连接中了，这一次先不叠加")
            return
        }
        usbOpening = true
        manualStop = false
        attemptSeq++
        reconnectJob?.cancel()
        reconnectJob = null
        usbPermissionJob?.cancel(); usbPermissionJob = null
        usingUsb = true
        everConnected = false
        _connecting.value = true
        client.publishStage("正在通过 USB 连接相机…")
        startConnectWatchdog()
        scope.launch {
            var ok = false
            val engine = com.spektralab.android.data.tether.nikon.NikonUsbTether(app, usbEvents)
            try {
                // **先把上一轮的会话关干净再开新的**：断开是异步的，上一发 CloseSession 迟到就会把
                // 刚建立的新会话一起关掉，机身侧就此卡在残留会话里（现场表现为重连后参数全是横杠、
                // 只能重启相机）。这里等收尾协程跑完，并把还活着的旧引擎就地关掉。
                withTimeoutOrNull(8_000) { usbCloseJob?.join() }
                usbCloseJob = null
                val stale = usbEngine
                if (stale != null) {
                    usbEngine = null
                    runCatching { stale.disconnect() }
                }
                val info = engine.connect(device)
                usbEngine = engine
                ok = true
                everConnected = true
                client.publishConnected(true)
                client.publishCameraLabel(engine.cameraLabel())
                client.publishStage("USB 已连接（取景 · 快门 · 参数 · 图库）")
                                note("USB 已连接：${info.model.ifBlank { engine.cameraLabel() }}")
                _transfer.value = ""
                                // 连上不自动开取景：默认关掉，要看在「取景拍摄」页右下角自己开。
                propsLoaded = false
                // startPolling() 只挂在无线那条 onConnected 回调里，USB 走的是 publishConnected 直接置状态，
                // 从来没起过轮询：连接尾部这一次 GetPropDesc 只要空手而归（机身还没醒透、或值还是 0），
                // 之后就没有任何人再补读，四格一路停在「—」，直到用户切页面触发那一次 force 重读才出值。
                // 这条被反复提了三遍，根子在这里，不在 refreshProps 的门禁上（r74/r76 都改偏了）。
                startPolling()
                refreshProps(force = true)
            } catch (t: Throwable) {
                runCatching { engine.disconnect() }
                client.publishConnected(false)
                val reason = t.message ?: t.javaClass.simpleName
                client.publishStage("USB 连接失败：$reason")
                note("USB 连接失败：$reason（确认数据线、相机处于 PTP/图片传输模式、系统已授权）")
            } finally {
                connectWatchdog?.cancel()
                connectWatchdog = null
                if (!ok) {
                    usingUsb = false
                    usbEngine = null
                }
                usbOpening = false
                _connecting.value = false
            }
        }
    }

    /** USB 引擎回调：全部转成与无线同一套 UI 状态。 */
    private val usbEvents = object : com.spektralab.android.data.tether.nikon.NikonUsbTether.Events {
        override fun onLog(message: String) = note(message)

        override fun onConnected(label: String) {
            client.publishConnected(true)
            client.publishCameraLabel(label)
        }

                override fun onDisconnected(reason: String) {
            if (!usingUsb) return
            client.publishConnected(false)
            // 链路断了就别再对着死管子轮询；重连成功后尾部会重新 startPolling()。
            stopPolling()
            client.publishStage("USB 已断开：$reason")
            note("USB 断开：$reason")
            _connecting.value = false
        }

        override fun onLiveViewFrame(bitmap: android.graphics.Bitmap) {
            client.publishLiveView(true, bitmap)
        }

        /** 取景状态只认引擎自己报的：启动协程真发了 0x9201 才算开，收尾发完 0x9202 才算关。 */
        override fun onLiveViewActive(active: Boolean) {
            client.publishLiveView(active)
        }

        override fun onPhotoSeen(handle: Int) {
            _shotsTaken.value = _shotsTaken.value + 1
        }

        override fun onHeldCount(count: Int) {
            _heldCount.value = count
        }

        override fun onTransferStatus(text: String) {
            _transfer.value = text
        }

        override suspend fun onPhotoReady(fileName: String, bytes: ByteArray) {
            persist(fileName, bytes)
        }
    }
    fun prepare(context: Context) {
        appContext = context.applicationContext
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
        _connecting.value = true
        startConnectWatchdog()
        client.startNikonWiWatch(context, ip, listener, mode)
    }

    fun disconnect() {
        // 断开必须同步收口：先把「连接中」放掉、把引擎置空，再让协程去关 PTP 会话，
        // 免得下一次点连接又被上一轮的清理抢走链路。
        _connecting.value = false
        connectWatchdog?.cancel(); connectWatchdog = null
        val engine = usbEngine
        usbEngine = null
        usingUsb = false
        if (engine != null) {
            // 收尾交给 usbCloseJob 记着：下一次 openUsb 必须先等它跑完，迟到的 CloseSession
            // 才不会把刚建立的新会话关掉。
            usbCloseJob = scope.launch { runCatching { engine.disconnect() } }
        }
        usbOpening = false
        usbPermissionJob?.cancel(); usbPermissionJob = null
        manualStop = true
        attemptSeq++
        stopHeartbeat()
        stopPolling()
        reconnectJob?.cancel(); reconnectJob = null
        client.stopNikonWatch()
        propsLoaded = false
        _cameraProps.value = emptyMap()
        _heldCount.value = 0
        client.publishConnected(false)
        client.publishLiveView(false)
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
        if (usingUsb) {
            // 状态由引擎的 onLiveViewActive 回报，这里不抢着 publish，免得按钮显示开着其实没起帧。
            usbEngine?.startLiveView()
            return
        }
        client.startLiveView()
    }

    fun stopLiveView() {
        if (usingUsb) {
            usbEngine?.stopLiveView()
            return
        }
        client.stopLiveView()
    }

    fun setAutoTransfer(enabled: Boolean) {
        autoTransfer = enabled
        client.autoTransferJpeg = enabled
        usbEngine?.autoTransferJpeg = enabled
        note(if (enabled) "已开启拍完自动回传" else "已关闭拍完自动回传")
    }

    fun setTransferRaw(enabled: Boolean) {
        transferRaw = enabled
        client.autoTransferRaw = enabled
        usbEngine?.autoTransferRaw = enabled
        note(if (enabled) "RAW（NEF）也会一起取回" else "只取机内 JPG")
    }

    fun setQueueOnly(enabled: Boolean) {
        holdMode = enabled
        client.holdNewPhotos = enabled
        val usb = usbEngine
        if (usb != null && !enabled) {
            _heldCount.value = usb.heldCount()
            usb.holdNewPhotos = false
        }
        if (usb != null && enabled) usb.holdNewPhotos = true
        if (usb == null && !enabled) _heldCount.value = client.heldCountNow()
        note(if (enabled) "连拍排队：拍完先不回传，攒够再一键取回" else "连拍排队已关闭，拍完照常自动回传")
    }

    /** 遥控按快门；返回码 0x2001 成功，0x200f 为机身拒绝。 */
    fun capture() {
        if (usingUsb) {
            val engine = usbEngine ?: return
            scope.launch {
                // 上一版这里只把 -1 打成 0xffffffff，把真实原因全吞了；现在必须带 detail。
                val outcome = runCatching { engine.capture() }
                    .getOrElse { com.spektralab.android.data.tether.nikon.NikonUsbTether
                        .CommandOutcome(false, -1, it.message ?: it.javaClass.simpleName) }
                val text = when {
                    outcome.ok -> "USB 快门已触发"
                    outcome.responseCode == 0x200f -> "机身拒绝 USB 快门（0x200f）"
                    outcome.responseCode == 0x2019 -> "机身正忙（0x2019），稍后再按"
                    else -> "USB 快门失败：${outcome.detail}" +
                        (if (outcome.responseCode != -1) "（0x${Integer.toHexString(outcome.responseCode)}）" else "")
                }
                note(text)
                _transfer.value = text
            }
            return
        }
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

    /** 取景中点击画面 → 点对焦。无线与 USB 都走各自通道的 0x9206。 */
    fun focusAt(nx: Float, ny: Float, pixelW: Int, pixelH: Int) {
        if (usingUsb) {
            val engine = usbEngine ?: return
            if (!engine.isLiveViewActive()) {
                note("USB 触摸对焦：请先打开取景（机身只在取景中认这条命令）")
                return
            }
            scope.launch {
                val outcome = runCatching { engine.touchFocus(nx, ny, pixelW, pixelH) }
                    .getOrElse { com.spektralab.android.data.tether.nikon.NikonUsbTether
                        .CommandOutcome(false, -1, it.message ?: it.javaClass.simpleName) }
                note(
                    if (outcome.ok) "USB 触摸对焦 X=${(nx * 100).toInt()}% Y=${(ny * 100).toInt()}%"
                    else "USB 触摸对焦失败：${outcome.detail}"
                )
            }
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
        val before = _cameraProps.value
        _cameraProps.value = desc.mapKeys { (code, _) -> code.toInt() }.mapValues { (code, d) ->
            val fresh = PanelProp(
                code = code,
                writable = d.writable,
                dataType = d.dataType,
                current = d.currentRaw,
                options = d.enumValues.toList(),
                min = d.rangeMin,
                max = d.rangeMax,
                step = d.rangeStep,
            )
            val old = before[code]
            if (old == null || fresh.showsFineAt(fresh.current) || !old.showsFineAt(old.current)) fresh else old
        }
    }

    // 面板一直空着时的补读节流：每三支轮询才真去重读一次描述，免得机身忙的时候刷屏。
    private var emptyPropsPolls = 0
    fun refreshProps(force: Boolean = false) {
        // 刚连上那一次读不到参数、切个页面回来才有的原因就在这句：connected 是无线侧的 StateFlow，
        // publishConnected(true) 要等主线程派发才见得到值，而 USB 连接尾部紧接着就调了本函数。
        // USB 引擎自己说连着，就该让它读。
                // USB 会话中只认 USB 引擎：引擎还没就绪（connect 竞态窗口）就等下一轮，绝不回退无线 client——
        // 无线 socket 此刻不代表机身，读出的空/坏描述会把已经显示好的面板整块刷空（闪一下又横杠）。
        if (usingUsb) {
            if (usbEngine?.isConnected() != true) return
        } else if (!connected.value) return
        if (propsLoaded && !force) return
        propsLoaded = true
        val usb = if (usingUsb) usbEngine else null
        if (usb != null) {
            scope.launch {
                runCatching {
                                        // 机身刚连上时常常先不回属性描述（忙、还没醒透），也可能四项描述齐全而 Current 全是 0。
                    // 两种都算「没出值」：没出值就隔 500 毫秒再问一轮，最多三轮；三轮里留最可信的那一轮，不被后面更差的覆盖。
                    // 判据必须是「出了几格可信值」而不是「desc 空不空」——读到 0 值时 desc 非空，
                    // 面板是四道横杠却再没人补读，用户看到的就是「参数要切页面才显示」。
                                        var desc = usb.readPanel(USB_PANEL_CODES)
                    var best = desc
                    var bestScore = usbTrustedCells(desc)
                    var round = 1
                    while (bestScore < 3 && round < 3 && usingUsb && usb.isConnected()) {
                        delay(500)
                        desc = usb.readPanel(USB_PANEL_CODES)
                        val score = usbTrustedCells(desc)
                        if (score > bestScore) { best = desc; bestScore = score }
                        round++
                    }
                    desc = best
                if (round > 1 && desc.isNotEmpty()) note("USB 参数第 $round 轮才读到")
                // 「连上闪一下又全变横线、切个页面回来又有了」：机身忙的那一轮 GetPropDesc 当前值是 0、
                // 档位表也是空的，整块替换会把已显示好的四格刷没。按格合并：新描述这一格不可信，
                // 就把上一轮可信的整格（档位表/可写位/类型）原样保留，只在新格可信时才整体换新。
                val before = _cameraProps.value
                _cameraProps.value = desc.mapValues { (code, d) ->
                    val fresh = PanelProp(
                        code = code,
                        writable = d.writable,
                        dataType = d.dataType,
                        current = d.current,
                        options = d.options,
                        min = d.min,
                        max = d.max,
                        step = d.step,
                    )
                    val old = before[code]
                    if (old == null || fresh.showsFineAt(fresh.current) || !old.showsFineAt(old.current)) {
                        fresh
                    } else {
                                                note("USB 机身这轮 0x" + Integer.toHexString(code) + " 描述当前值 " + fresh.current +
                            " 不像话，保留上一轮可信整格（档位表/可写位/类型沿用旧格）")
                        old
                    }
                }
                    note(
                        "USB 参数：光圈0x5007=" + (desc[0x5007]?.current ?: -1L) +
                        " 快门0x500D=" + (desc[0x500D]?.current ?: -1L) +
                        " ISO0x500F=" + (desc[0x500F]?.current ?: -1L) +
                        " 曝光模式0x500E=" + (desc[0x500E]?.current ?: -1L) +
                        "（可调档位：光圈 " + (desc[0x5007]?.options?.size ?: 0) +
                        " / 快门 " + (desc[0x500D]?.options?.size ?: 0) +
                        " / ISO " + (desc[0x500F]?.options?.size ?: 0) + "）"
                    )
                                                note(if (usbTrustedCells(desc) == 0) "USB：机身没有放行拍摄参数（保留上一次的值）"
                            else "USB：已读取 ${desc.size} 项拍摄参数，出值 ${usbTrustedCells(desc)} 格（第 $round 轮）")
                        // 三轮都拿不到可信值就别把 propsLoaded 钉成 true：钉上之后每次「补读一次描述」都
                        // 被 if (propsLoaded && !force) 挡回去，四格整场会议都是横线，只能靠切页面重读捞。
                        if (usbTrustedCells(desc) < 3) propsLoaded = false
                }.onFailure { note("USB 读取拍摄参数失败：${it.message}") }
            }
                        return
        }
        if (usingUsb) return
        scope.launch {
            runCatching {
                val desc = client.readPanelProps()
                applyDescs(desc)
                val iso = desc[0x500F.toShort()]
                val shutter = desc[0x500D.toShort()]
                val aperture = desc[0x5007.toShort()]
                val prog = desc[0x500E.toShort()]
                note(
                    "参数 raw：快门0x500D=" + (shutter?.currentRaw ?: -1L) +
                    " 光圈0x5007=" + (aperture?.currentRaw ?: -1L) +
                    " ISO0x500F=" + (iso?.currentRaw ?: -1L) +
                    " 曝光模式0x500E=" + (prog?.currentRaw ?: -1L) +
                    " 快门档位数=" + (shutter?.enumValues?.size ?: 0)
                )
                // 剩下这几项是面板上真正会用到的，日志只打它们；对焦/画质那两位已经不在面板里，
                // 需要看机身原话时用「属性体检」（dumpPropertyAudit 走机身公布的完整清单）。
                note("ISO域 type=0x" + Integer.toHexString(iso?.dataType ?: -1) +
                        " 可写=" + (iso?.writable == true) +
                        " 档位数=" + (iso?.enumValues?.size ?: 0) +
                        " 值=" + (iso?.enumValues?.take(12)?.joinToString(",") ?: "范围${iso?.rangeMin}~${iso?.rangeMax}/${iso?.rangeStep}"))
                note("快门域 type=0x" + Integer.toHexString(shutter?.dataType ?: -1) +
                        " 可写=" + (shutter?.writable == true) +
                        " 值=" + (shutter?.enumValues?.take(12)?.joinToString(",") ?: "范围${shutter?.rangeMin}~${shutter?.rangeMax}/${shutter?.rangeStep}"))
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
     * 机身拨盘一转，手机要跟着变：默认每 2.5 秒读一轮面板四项的当前值（0x1015），不重读描述。
     * 连续失败三次退避到 10 秒，读通即恢复；正在读卡或批量下载时直接跳过本轮，别跟大文件抢通道。
     */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                                if (connected.value || (usingUsb && usbEngine?.isConnected() == true)) pollOnce()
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
        if (props.isEmpty() || props.trustedCells() < 3) {
            // 四格空着或读回的全是 0 = 一次描述都没真读成功，光问当前值永远问不出来：
            // USB 侧按节流补读整块描述（含档位表）。判据不能只写 isEmpty()——机身忙的时候
            // 描述齐全、Current 全 0，面板非空却一道值都没有，这条补读路永远进不来。
            if (usingUsb && usbEngine?.isConnected() == true) {
                emptyPropsPolls++
                if (emptyPropsPolls % 3 == 0) {
                    propsLoaded = false
                    refreshProps(force = true)
                }
            }
            return
        }
        emptyPropsPolls = 0
        val codes = pollCodes.filter { props.containsKey(it) }
        if (codes.isEmpty()) return
        val usb = if (usingUsb) usbEngine else null
        var readFailure: Throwable? = null
        val values = if (usb != null) {
            val types = codes.associateWith { props[it]?.dataType ?: -1 }
            runCatching { usb.readValues(types) }.onFailure { readFailure = it }.getOrNull()
        } else {
            runCatching { client.readPanelValues(codes) { props[it]?.dataType ?: -1 } }.onFailure { readFailure = it }.getOrNull()
        }
        if (values.isNullOrEmpty()) {
            // #53 取证：参数读回空时到底抛的是什么，原先被 runCatching 直接丢掉。连续失败只在首轮记一条，不刷屏。
            if (pollFails == 0 && readFailure != null) {
                note("参数读取失败原因：${readFailure::class.java.simpleName}: ${readFailure.message}")
            }
            pollFails++
            if (pollFails >= 3) {
                pollFails = 0
                pollBackoffMs = 10_000L
                if (usb != null && usb.isConnected()) {
                    // 会话刚自愈重开过，光靠 0x1015 问不回值：把整块描述（含档位表）重新读一遍。
                    propsLoaded = false
                    refreshProps(force = true)
                }
            }
            return
        }
        pollFails = 0
        if (pollBackoffMs != 2500L) pollBackoffMs = 2500L
        var next: Map<Int, PanelProp> = props
        var changed: String? = null
        for ((code, raw) in values) {
            val prop = props[code] ?: continue
            if (raw == prop.current) continue
            // 现场「四个参数闪一下又全变横线」就是这么来的：第一次读描述拿到的是机身自己列出的
            // 档位值，能认；2.5 秒后这轮 0x1015 报回一个不在它自己档位表里的数（半截包/没读全），
            // 界面查不到档名就刷成「—」。这种值没有显示意义，保留上一次的好值，别刷空面板。
            if (!prop.showsFineAt(raw)) {
                note("机身同步 0x" + Integer.toHexString(code) + " 报了档位外的值 " + raw + "，保留上一次")
                continue
            }
            next = next + (code to prop.copy(current = raw))
            changed = "0x" + code.toString(16) + "：" + prop.current + " → " + raw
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
        // 按曝光模式把机身自定的那一格拦下来：光圈优先（A）快门是机身算的，速度优先（S）光圈是机身算的，
        // P / AUTO 两者都是机身算的。上一版照「白名单内就放行」硬写 0x500D，机身回 0x200f 之后管线上
        // 多吐一个包，下一次读卡就错位，自愈又撞 0x201e，最后整条 USB 断开——现场「拍一下就掉线」是这么来的。
        val lockedBy = cellLockedByMode(code, _cameraProps.value[0x500E]?.current)
        if (lockedBy != null) {
            note("参数只读：$hex 在 ${modeNameText(_cameraProps.value[0x500E]?.current)} 档由机身自己定（$lockedBy），手机上不下发")
            return
        }
        if (code !in NikonPtpClient.WRITABLE_PANEL_CODES) {
            note("参数只读：$hex 只做机身回显，手机上不下发（面板可调的是光圈 / 快门 / 感光度）")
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
        val usb = if (usingUsb) usbEngine else null
        if (usb != null) {
            scope.launch {
                val result = runCatching { usb.writeProp(code, prop.dataType, raw) }
                    .onFailure { note("写入抛错 $hex = $raw：${it::class.java.simpleName}: ${it.message}") }.getOrNull()
                if (result == null) {
                    note("USB 参数写入异常：$hex = $raw")
                    _cameraProps.value = _cameraProps.value + (code to prop)
                    return@launch
                }
                if (!result.accepted) {
                    val why = when (result.responseCode) {
                        0x200f -> "拒绝访问，属于只读位"
                        0x2015 -> "取值不在机身档位里"
                        0x201c -> "机身不接受这个档位"
                        0x2005 -> "机身不支持这条操作"
                        else -> "PTP 0x" + Integer.toHexString(result.responseCode)
                    }
                    if (result.responseCode == 0x200f) denyWrites(code)
                    note("USB 参数写入被拒：$hex = $raw（$why）")
                    _cameraProps.value = _cameraProps.value + (code to prop)
                    return@launch
                }
                val back = result.readback
                if (back == Long.MIN_VALUE) {
                    note("USB 参数已写入：$hex = $raw（回读失败）")
                } else if (back == raw) {
                    note("USB 参数已写入并确认：$hex = $raw")
                } else {
                    note("USB 机身改了值：$hex 发 $raw → 实际 $back（按机身值显示）")
                    _cameraProps.value = _cameraProps.value + (code to prop.copy(current = back))
                }
            }
            return
        }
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

    /** 相机图库：枚举机身卡上的照片（按最近优先）。预览只给前 [previewLimit] 张，其余滑到才补。 */
    fun loadCameraFiles(count: Int = 120, previewLimit: Int = 36) {
        if (!connected.value || _loadingFiles.value) return
        previewPending.clear()
        previewTried.clear()
        val usb = if (usingUsb) usbEngine else null
        if (usb != null) {
            scope.launch {
                _loadingFiles.value = true
                _transfer.value = "正在读取相机图库（USB）…"
                runCatching { usb.listFiles(count) }
                    .onSuccess { files ->
                        _cameraFiles.value = files
                        _transfer.value = if (files.isEmpty()) "机身没有返回可显示的画面（确认存储卡有照片）"
                        else "相机图库：${files.size} 个文件"
                        note("USB 图库：${files.size} 个画面")
                    }
                    .onFailure {
                        _transfer.value = "读取相机图库失败：${it.message}"
                        note("USB 读取相机图库失败：${it.message}")
                    }
                _loadingFiles.value = false
            }
            return
        }
        scope.launch {
            _loadingFiles.value = true
            _transfer.value = "正在读取相机图库…"
            runCatching {
                val files = withContext(Dispatchers.IO) {
                    client.fetchCameraPhotos(0, count, prepareTransfer = true, newestFirst = _sortNewestFirst.value, previewLimit = previewLimit)
                }
                _cameraFiles.value = files
                _transfer.value = if (files.isEmpty()) (client.storageStatus.ifBlank { "相机没有返回可显示的文件" }) else "相机图库：${files.size} 个文件（前 ${minOf(previewLimit, files.size)} 张已取预览）"
            }.onFailure {
                _transfer.value = "读取相机图库失败：${it.message}"
                note("读取相机图库失败：${it.message}")
            }
            _loadingFiles.value = false
        }
    }

    /** 已经试过一次的句柄（RAW 机身常不给缩略图，别每帧重试）。 */
    private val previewTried = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
    private val previewPending = java.util.Collections.synchronizedSet(mutableSetOf<Int>())

    /**
     * 图库懒加载补一张预览：界面滑到某一行、这一行还没有缩略图/摘要时才调。
     * 取景中不抢命令通道（0x9203 每帧都在排队），下载中同理，等空闲再滑过去。
     */
    fun requestPreview(file: com.spektralab.android.data.tether.nikon.CameraStorageFile) {
        if (!connected.value) return
        if (_loadingFiles.value || _downloading.value) return
        if (file.thumb != null || file.exif != null) return
        if (!previewTried.add(file.handle)) return
        if (!previewPending.add(file.handle)) return
        val usb = if (usingUsb) usbEngine else null
        if (usb != null) {
            scope.launch {
                val thumb = try {
                    withContext(Dispatchers.IO) { usb.thumbnail(file.handle) }
                } finally {
                    previewPending.remove(file.handle)
                }
                if (thumb == null) return@launch
                _cameraFiles.value = _cameraFiles.value.map {
                    if (it.handle == file.handle) it.copy(thumb = thumb) else it
                }
            }
            return
        }
        if (client.isLiveViewActive.value) return
        scope.launch {
            val (thumb, exif) = try {
                withContext(Dispatchers.IO) { client.fetchPreview(file.handle, file.isRaw) }
            } finally {
                previewPending.remove(file.handle)
            }
            if (thumb == null && exif == null) return@launch
            _cameraFiles.value = _cameraFiles.value.map {
                if (it.handle == file.handle) it.copy(thumb = thumb ?: it.thumb, exif = exif ?: it.exif) else it
            }
        }
    }


    /** 相机图库：把勾选的文件逐个下载并保存（与自动回传同一套落盘逻辑）。 */
    fun downloadCameraFiles(
        files: List<com.spektralab.android.data.tether.nikon.CameraStorageFile>,
        onDone: (Int) -> Unit = {},
    ) {
        if (files.isEmpty() || _downloading.value) return
        val usb = if (usingUsb) usbEngine else null
        scope.launch {
            _downloading.value = true
            var saved = 0
            try {
                files.forEachIndexed { index, file ->
                    _transfer.value = "正在取回 ${file.fileName}（${index + 1}/${files.size}）"
                    val bytes = withContext(Dispatchers.IO) {
                        if (usb != null) usb.download(file.handle) else client.downloadCameraPhoto(file.handle)
                    }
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

    private suspend fun persist(fileName: String, bytes: ByteArray): Boolean {
        val context = appContext ?: return false
        val name = normalizeName(fileName, bytes)
        // 自动冲印模式下：JPG 只写应用私有目录，不进图库/工作台；RAW 仍落公共目录供显影导出。
        if (com.spektralab.android.data.auto.AutoModeStore.isEnabled(context) &&
            !CameraImportStore.isRaw(name)
        ) {
            val privateFile = withContext(Dispatchers.IO) { CameraImportStore.savePrivate(context, name, bytes) }
            if (privateFile == null) { note("保存失败：$name"); return false }
            _savedTotal.value += 1
            _transfer.value = "已暂存原图：$name"
            note("JPG 私有暂存：${privateFile.name}")
            return true
        }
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