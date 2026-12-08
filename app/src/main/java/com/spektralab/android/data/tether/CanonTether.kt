package com.spektralab.android.data.tether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.spektralab.android.data.tether.canon.CanonCcapi
import com.spektralab.android.data.tether.canon.CanonEngine
import com.spektralab.android.data.tether.canon.CanonHttpChannel
import com.spektralab.android.data.tether.canon.CanonHttpException
import com.spektralab.android.data.tether.canon.CanonLiveViewKind
import com.spektralab.android.data.tether.canon.CanonLiveViewPlan
import com.spektralab.android.data.tether.canon.CanonMultipartStream
import com.spektralab.android.data.tether.canon.CcapiControl
import com.spektralab.android.data.tether.canon.CcapiMedia
import com.spektralab.android.data.tether.ptp.CANON_USB_VENDOR_ID
import com.spektralab.android.data.tether.ptp.CanonEosPropertyCode
import com.spektralab.android.data.tether.ptp.CanonEosPtp
import com.spektralab.android.data.tether.ptp.FocusDriveDirection
import com.spektralab.android.data.tether.ptp.FocusDriveStep
import com.spektralab.android.data.tether.ptp.PtpProtocolException
import com.spektralab.android.data.tether.ptp.UsbCameraTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 佳能联机总入口（测试线）。与 NikonTether 平行，互不调用、互不影响。
 *
 * 一条进程只允许一条相机会话；所有协议动作串行在一把锁里，避免取景与写参数打架。
 * 两条通道（USB/PTP 与 无线/CCAPI）在上面对外呈现同一份模型：
 * 界面只认 [CanonTether.Control]、[CanonTether.FileItem] 和 [CanonTether.FeatureItem]，
 * 每个能力都必须机身自报才出现——这条口径与 USB 侧、与尼康侧完全一致。
 */
object CanonTether {

    private const val USB_PERMISSION_ACTION = "com.spektralab.android.revamp.USB_PERMISSION_CANON"
    private const val PREFS = "speklab_canon_link"

    /** 走哪条链路。同一时刻只可能一条在线。 */
    enum class Channel { USB, WIFI }

    /** 统一后的可选值：token 对 USB 是数字串，对无线是机身给的字符串。 */
    data class Option(val label: String, val token: String)

    /** 统一后的一项参数。id 带通道前缀，写回时按前缀分流。 */
    data class Control(
        val id: String,
        val title: String,
        val group: String,
        val values: List<Option>,
        val current: String,
        val writable: Boolean,
        val isText: Boolean,
    )

    /**
     * 卡内一条文件。thumb / exif 都是**懒加载**字段：列卡时只拿对象号或路径，
     * 滑到哪一行才去机身补那一行的预览（与尼康 r52 同一套路子）。
     */
    data class FileItem(
        val id: String,
        val name: String,
        val sizeText: String,
        val folder: Boolean,
        val thumb: ByteArray? = null,
        val exif: String? = null,
    )

    data class FeatureItem(val label: String, val present: Boolean)

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val engine = CanonEngine { line -> note(line) }
    private val ccapi = CanonCcapi { line -> note(line) }
    private val lock = Mutex()

    private var appContext: Context? = null
    private var permissionReceiverRegistered = false
    private var liveViewJob: Job? = null
    private var multipartStream: CanonMultipartStream? = null
    private var liveViewPlan: CanonLiveViewPlan? = null

    // ---- 界面状态 ------------------------------------------------------------

    private val _stage = MutableStateFlow("未连接")
    val stage: StateFlow<String> = _stage.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _channel = MutableStateFlow(Channel.USB)
    val channel: StateFlow<Channel> = _channel.asStateFlow()

    private val _cameraLabel = MutableStateFlow("")
    val cameraLabel: StateFlow<String> = _cameraLabel.asStateFlow()

    private val _features = MutableStateFlow<List<FeatureItem>>(emptyList())
    val features: StateFlow<List<FeatureItem>> = _features.asStateFlow()

    private val _controls = MutableStateFlow<List<Control>>(emptyList())
    val controls: StateFlow<List<Control>> = _controls.asStateFlow()

    /** 机身自报的原始清单：USB 是操作码条数与属性数，无线是 method+path。 */
    private val _advertised = MutableStateFlow<List<String>>(emptyList())
    val advertised: StateFlow<List<String>> = _advertised.asStateFlow()

    /** 电池/镜头/温度这类只读健康信息，无线侧才有成块的端点。 */
    private val _health = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val health: StateFlow<List<Pair<String, String>>> = _health.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _transfer = MutableStateFlow("")
    val transfer: StateFlow<String> = _transfer.asStateFlow()

    private val _savedTotal = MutableStateFlow(0)
    val savedTotal: StateFlow<Int> = _savedTotal.asStateFlow()

    private val _shotsTaken = MutableStateFlow(0)
    val shotsTaken: StateFlow<Int> = _shotsTaken.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _liveViewActive = MutableStateFlow(false)
    val liveViewActive: StateFlow<Boolean> = _liveViewActive.asStateFlow()

    private val _liveViewBitmap = MutableStateFlow<Bitmap?>(null)
    val liveViewBitmap: StateFlow<Bitmap?> = _liveViewBitmap.asStateFlow()

    private val _frameRate = MutableStateFlow(0.0)
    val frameRate: StateFlow<Double> = _frameRate.asStateFlow()

    private val _files = MutableStateFlow<List<FileItem>>(emptyList())
    val files: StateFlow<List<FileItem>> = _files.asStateFlow()

    private val _loadingFiles = MutableStateFlow(false)
    val loadingFiles: StateFlow<Boolean> = _loadingFiles.asStateFlow()

    /** 排序口径与尼康一致：默认新→旧；机身不认倒序参数时由界面自己倒着列。 */
    private val _sortNewestFirst = MutableStateFlow(true)
    val sortNewestFirst: StateFlow<Boolean> = _sortNewestFirst.asStateFlow()

    /** 已经取回过的条目 id，图库行上标「已取」，不重复占带宽。 */
    private val _downloadedIds = MutableStateFlow(setOf<String>())
    val downloadedIds: StateFlow<Set<String>> = _downloadedIds.asStateFlow()

    private val _bulbActive = MutableStateFlow(false)
    val bulbActive: StateFlow<Boolean> = _bulbActive.asStateFlow()

    // ---- 上次用过的无线地址（只为少打字，不做任何自动连接）--------------------

    var lastHost: String
        get() = prefs()?.getString("host", CanonCcapi.DEFAULT_IP) ?: CanonCcapi.DEFAULT_IP
        set(value) { prefs()?.edit()?.putString("host", value)?.apply() }

    var lastPort: Int
        get() = prefs()?.getInt("port", CanonCcapi.DEFAULT_PORT) ?: CanonCcapi.DEFAULT_PORT
        set(value) { prefs()?.edit()?.putInt("port", value)?.apply() }

    /**
     * 拍完是否自动回传。关掉只影响**本机自动保存**这一步：拍摄指令照发、张数照记，
     * 文件留在卡上，由用户在「相机图库」自己挑着取——与尼康那侧同名开关一个意思。
     */
    var autoTransfer: Boolean
        get() = prefs()?.getBoolean("auto_transfer", true) ?: true
        set(value) {
            prefs()?.edit()?.putBoolean("auto_transfer", value)?.apply()
            note(if (value) "拍完自动回传：开" else "拍完自动回传：关（拍完只记张数，去相机图库手动取）")
        }

    /**
     * 自动回传时是否连 RAW 一起取。佳机的 RAW 是 CR3/CR2；关掉后自动路径只留 JPEG，
     * 但用户在相机图库里显式点某一条时**照原样取**，不替他做删除决定。
     */
    var withRaw: Boolean
        get() = prefs()?.getBoolean("with_raw", true) ?: true
        set(value) {
            prefs()?.edit()?.putBoolean("with_raw", value)?.apply()
            note(if (value) "自动回传含 RAW" else "自动回传只留 JPEG，RAW 仍可在相机图库手动取")
        }

    private fun prefs(): android.content.SharedPreferences? =
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** USB 上看到的候选相机（含非佳能的，方便排查线/模式问题）。 */
    data class UsbCandidate(val device: UsbDevice, val isCanon: Boolean, val hasPermission: Boolean)

    fun scan(context: Context): List<UsbCandidate> {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return manager.deviceList.values.sortedByDescending { it.vendorId == CANON_USB_VENDOR_ID }.map { d ->
            UsbCandidate(
                device = d,
                isCanon = d.vendorId == CANON_USB_VENDOR_ID,
                hasPermission = manager.hasPermission(d),
            )
        }
    }

    // ---- 连接 ----------------------------------------------------------------

    /** 找佳能（或任意 PTP）USB 设备，需要时先申请系统授权，再开会话。 */
    fun connectUsb(context: Context) {
        val app = context.applicationContext
        appContext = app
        val manager = app.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (manager == null) {
            _stage.value = "系统不支持 USB"
            return
        }
        val device = manager.deviceList.values.firstOrNull { it.vendorId == CANON_USB_VENDOR_ID }
            ?: manager.deviceList.values.firstOrNull { d ->
                (0 until d.interfaceCount).any {
                    d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE
                }
            }
        if (device == null) {
            _stage.value = "未发现 USB 相机"
            note("没找到 USB 相机：插好数据线，并把相机的 USB 模式选成 PTP/图像传输")
            return
        }
        if (!manager.hasPermission(device)) {
            registerPermissionReceiver(app, device)
            val pending = PendingIntent.getBroadcast(
                app,
                0,
                Intent(USB_PERMISSION_ACTION).setPackage(app.packageName),
                PendingIntent.FLAG_IMMUTABLE,
            )
            manager.requestPermission(device, pending)
            _stage.value = "等待系统 USB 授权"
            note("请在系统弹窗点“允许”，授权后自动连接")
            return
        }
        openUsb(app, device)
    }

    private fun registerPermissionReceiver(app: Context, device: UsbDevice) {
        if (permissionReceiverRegistered) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != USB_PERMISSION_ACTION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                note(if (granted) "USB 权限已允许，正在连接…" else "USB 权限被拒绝")
                if (granted) appContext?.let { openUsb(it, device) }
            }
        }
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter(USB_PERMISSION_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        permissionReceiverRegistered = true
    }

    private fun openUsb(app: Context, device: UsbDevice) {
        _stage.value = "正在通过 USB 连接…"
        _busy.value = true
        scope.launch {
            lock.withLock {
                runCatching {
                    val target = UsbCameraTarget(
                        vendorId = device.vendorId,
                        productId = device.productId,
                        deviceName = device.deviceName,
                    )
                    val cap = engine.connect(app, target)
                    _channel.value = Channel.USB
                    _cameraLabel.value = cap.model.ifBlank { cap.manufacturer }
                    _features.value = usbFeatures(cap)
                    _advertised.value = cap.operationCodes.map { "操作 0x%04X".format(it) } +
                        cap.propertyCodes.map { "属性 0x%04X".format(it) } +
                        cap.eventCodes.map { "事件 0x%04X".format(it) }
                    _connected.value = true
                    _stage.value = "USB 已连接（厂商码 %d 条）".format(cap.operationCount)
                    note("连接成功：${cap.manufacturer} ${cap.model}")
                    note("能力：遥控快门 ${yes(cap.remoteRelease)}｜取景 ${yes(cap.liveView)}｜对焦驱动 ${yes(cap.focusDrive)}｜属性控制 ${yes(cap.propertyControl)}")
                    refreshControlsLocked()
                }.onFailure { e ->
                    _connected.value = false
                    _stage.value = "连接失败"
                    note("连接失败：${e.message ?: e.javaClass.simpleName}")
                    if (e is PtpProtocolException) note("提示：${e.message}")
                }
            }
            _busy.value = false
        }
    }

    /**
     * 无线（CCAPI）连接。三条前提由用户在设置页里自己确认：手机已连相机 Wi-Fi、
     * 相机已开「相机控制 API」、地址端口正确——这三条任何一条不成立都连不上，
     * 所以失败时把 discovery 试过的路径原样吐进日志，别只说「连接失败」。
     */
    fun connectWifi(context: Context, host: String, port: Int) {
        val app = context.applicationContext
        appContext = app
        val address = host.trim()
        if (address.isEmpty()) {
            _stage.value = "先填相机地址"
            return
        }
        lastHost = address
        lastPort = port
        _stage.value = "正在通过 Wi-Fi 连接…"
        _busy.value = true
        scope.launch {
            lock.withLock {
                runCatching {
                    val identity = ccapi.connect(address, port)
                    _channel.value = Channel.WIFI
                    _connected.value = true
                    _cameraLabel.value = identity.label.ifBlank { address }
                    _features.value = wifiFeatures()
                    _advertised.value = ccapi.advertisedOperations()
                        .map { "${it.method} ${it.path}" }
                        .sorted()
                        .take(400)
                    _stage.value = "Wi-Fi 已连接（$address:$port）"
                    note("无线已连：$address:$port，自报操作 ${ccapi.advertisedOperations().size} 条")
                    refreshControlsLocked()
                    refreshHealthLocked()
                }.onFailure { e ->
                    _connected.value = false
                    _stage.value = "Wi-Fi 连接失败"
                    val detail = when (e) {
                        is CanonHttpException -> e.message
                        else -> e.message ?: e.javaClass.simpleName
                    }
                    note("无线连接失败：$detail")
                }
            }
            _busy.value = false
        }
    }

    fun disconnect() {
        stopLiveView()
        _bulbActive.value = false
        scope.launch {
            lock.withLock {
                runCatching { engine.shutdown() }
                ccapi.close()
                _connected.value = false
                _controls.value = emptyList()
                _files.value = emptyList()
                _loadingFiles.value = false
                _features.value = emptyList()
                _advertised.value = emptyList()
                _health.value = emptyList()
                _liveViewBitmap.value = null
                _stage.value = "已断开"
                note("已断开连接")
            }
        }
    }

    // ---- 参数 ----------------------------------------------------------------

    fun refreshControls() = guarded("读取参数表") { refreshControlsLocked() }

    private suspend fun refreshControlsLocked() {
        if (!_connected.value) return
        _controls.value = when (_channel.value) {
            Channel.USB -> engine.readSettings().map { it.toControl() }
            Channel.WIFI -> ccapi.readControls().map { it.toControl() }
        }
        val groupCount = _controls.value.groupBy { it.group }.size
        val writableCount = _controls.value.count { it.writable }
        note(
            "参数表：${_controls.value.size} 项，分 $groupCount 组，可写 $writableCount 项" +
                if (_controls.value.isEmpty()) "（机身一项都没自报，界面保持空，也不会硬发试探）" else "",
        )
        _controls.value.firstOrNull { it.title.contains("可拍") || it.id.endsWith("availableshots") }
            ?.let { note("可拍张数：${it.current}") }
    }

    private fun CanonEngine.Setting.toControl(): Control = Control(
        id = "u:%04X".format(code),
        title = title,
        group = group.label,
        values = choices.map { Option(it.label, it.value.toString()) },
        current = display,
        writable = writable,
        isText = isText,
    )

    private fun CcapiControl.toControl(): Control = Control(
        id = "c:$key",
        title = title,
        group = group,
        values = values.map { Option(it, it) },
        current = current.ifBlank { "—" },
        writable = writable,
        isText = false,
    )

    /** 写一项。token 是界面选中的字符串，内部按通道前缀还原成机身要的形态。 */
    fun setOption(control: Control, option: Option) = guarded("写「${control.title}」") {
        when (_channel.value) {
            Channel.USB -> {
                val code = control.usbCode() ?: return@guarded note("参数标识异常：${control.id}")
                val value = option.token.toLongOrNull()
                    ?: return@guarded note("档位值不是数字：${option.token}")
                engine.ensureRemoteMode()
                engine.writeSetting(code, value)
            }
            Channel.WIFI -> {
                val raw = ccapi.readControls().firstOrNull { "c:${it.key}" == control.id }
                    ?: return@guarded note("机身已经不再自报「${control.title}」")
                ccapi.writeControl(raw, option.token)
            }
        }
        _controls.value = when (_channel.value) {
            Channel.USB -> engine.readSettings().map { it.toControl() }
            Channel.WIFI -> ccapi.readControls().map { it.toControl() }
        }
    }

    fun setTextValue(control: Control, text: String) = guarded("写「${control.title}」") {
        if (_channel.value != Channel.USB) {
            return@guarded note("无线侧的文本项（昵称/所有者/版权）本轮只读，写回走 USB")
        }
        val code = control.usbCode() ?: return@guarded note("参数标识异常：${control.id}")
        engine.ensureRemoteMode()
        engine.writeTextSetting(code, text)
        _controls.value = engine.readSettings().map { it.toControl() }
    }

    /** 只读项点一下：把当前值和可选值打进日志，逐机型取证就靠这个。 */
    fun inspect(control: Control) = guarded("读取「${control.title}」") {
        when (_channel.value) {
            Channel.USB -> {
                val code = control.usbCode() ?: return@guarded note("参数标识异常：${control.id}")
                val item = engine.dumpOne(code)
                note("0x%04X ${item.title}：当前 ${item.display}，可选 ${item.choices.size} 档，可写 ${yes(item.writable)}")
            }
            Channel.WIFI -> {
                val raw = ccapi.readControls().firstOrNull { "c:${it.key}" == control.id }
                note("「${control.title}」(${control.id.removePrefix("c:")})：当前 ${raw?.current ?: "—"}，可选 ${raw?.values?.size ?: 0} 档，可写 ${yes(raw?.writable == true)}")
            }
        }
    }

    private fun Control.usbCode(): Int? = id.removePrefix("u:").toIntOrNull(16)

    fun refreshHealth() = guarded("读取机身状态") { refreshHealthLocked() }

    private suspend fun refreshHealthLocked() {
        if (_channel.value != Channel.WIFI || !_connected.value) return
        _health.value = ccapi.readStatus() + ccapi.readDeviceHealth()
        note("机身状态：${_health.value.size} 条")
    }

    // ---- 快门 / 对焦 ----------------------------------------------------------

    fun capture() = guarded("拍摄") {
        when (_channel.value) {
            Channel.USB -> {
                engine.ensureRemoteMode()
                val photo = engine.capture()
                _shotsTaken.value += 1
                if (photo == null) {
                    note("已触发快门，但没等到片子事件（机身可能只写卡）")
                    return@guarded
                }
                note("已拍：${photo.fileName}（${photo.sizeBytes} 字节，${if (photo.viaHostTransfer) "主机转存" else "卡内对象"}）")
                if (autoTransfer) persist(photo.fileName, photo.bytes, auto = true) else note("按开关没回传：${photo.fileName} 留在卡上，可在相机图库取")
            }
            Channel.WIFI -> {
                ccapi.capture(af = true)
                _shotsTaken.value += 1
                note("已发送无线快门指令；机身的片子事件要靠 /event/polling，本轮先按手动取回")
            }
        }
    }

    fun halfPress() = guarded("半按对焦") {
        when (_channel.value) {
            Channel.USB -> engine.halfPress()
            Channel.WIFI -> {
                ccapi.shutterPress()
                delay(AUTOFOCUS_HOLD_MILLIS)
                runCatching { ccapi.shutterRelease() }
            }
        }
    }

    fun startBulb() = guarded("Bulb 开始") {
        when (_channel.value) {
            Channel.USB -> engine.startBulb()
            Channel.WIFI -> ccapi.bulbStart()
        }
        _bulbActive.value = true
    }

    fun stopBulb() = guarded("Bulb 结束") {
        when (_channel.value) {
            Channel.USB -> {
                val photo = engine.stopBulb()
                _shotsTaken.value += 1
                if (photo == null) note("Bulb 已释放，但没等到片子事件") else if (autoTransfer) persist(photo.fileName, photo.bytes, auto = true) else note("按开关没回传 Bulb 片子，可在相机图库取")
            }
            Channel.WIFI -> {
                ccapi.bulbStop()
                _shotsTaken.value += 1
            }
        }
        _bulbActive.value = false
    }

    fun autoFocus() = guarded("AF-ON") {
        when (_channel.value) {
            Channel.USB -> engine.autoFocus()
            Channel.WIFI -> ccapi.autoFocus()
        }
    }

    fun driveLens(near: Boolean) = guarded(if (near) "对焦向近" else "对焦向远") {
        when (_channel.value) {
            Channel.USB -> engine.driveLens(
                if (near) FocusDriveDirection.NEAR else FocusDriveDirection.FAR,
                FocusDriveStep.MEDIUM,
            )
            Channel.WIFI -> ccapi.driveFocus(near, step = 2)
        }
    }

    /**
     * 取景画面上点一下。两条链路都**不许按 JPEG 尺寸猜**：
     * USB 用取景数据 block 0x0E 的传感器几何（CanonEngine.sensorCoordinates），
     * 无线用机身 flipdetail?kind=both 自报的 positionx/y/width/height（上游 L4246-4268）。
     * 拿不到几何就明确报缺，不发一个可能写偏的坐标。
     */
    fun tapFocus(nx: Double, ny: Double) = guarded("点对焦") {
        when (_channel.value) {
            Channel.USB -> engine.tapFocus(nx, ny)
            Channel.WIFI -> {
                if (!ccapi.supportsCoordinateTap()) {
                    return@guarded note("机身没同时自报点对焦控制与详细取景（flipdetail），这一项不做")
                }
                val (x, y) = ccapi.cameraPosition(nx, ny)
                    ?: return@guarded note("机身没给出取景帧坐标范围，点对焦需要这个范围，先别发")
                ccapi.tapFocus(x, y)
                note("点对焦：取景帧坐标 $x,$y")
            }
        }
    }

    fun clickWhiteBalance(nx: Double, ny: Double) = guarded("点白平衡") {
        when (_channel.value) {
            Channel.USB -> engine.clickWhiteBalance(nx, ny)
            Channel.WIFI -> {
                if (!ccapi.supportsCoordinateClickWb()) {
                    return@guarded note("机身没同时自报点白平衡控制与详细取景（flipdetail），这一项不做")
                }
                val (x, y) = ccapi.cameraPosition(nx, ny)
                    ?: return@guarded note("机身没给出取景帧坐标范围，点白平衡需要这个范围，先别发")
                ccapi.clickWhiteBalance(x, y)
                note("点白平衡：取景帧坐标 $x,$y")
            }
        }
    }

    fun syncClock() = guarded("同步机身时钟") {
        when (_channel.value) {
            Channel.USB -> note(engine.syncClock())
            Channel.WIFI -> {
                val format = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
                ccapi.syncClock(format.format(System.currentTimeMillis()), false)
                note("已按手机时间写入机身时钟（无线路径带 dst=false，机身若在北半球夏令时区请改走 USB）")
            }
        }
    }

    fun toggleMovie() = guarded("录像开关") {
        when (_channel.value) {
            Channel.USB -> {
                val setting = engine.readSettings().firstOrNull { it.code == CanonEosPropertyCode.EVF_RECORD_STATUS }
                    ?: throw PtpProtocolException("机身没自报录像状态属性 0xD1B8")
                val available = setting.choices.map { it.value }
                val on = setting.currentRaw != CanonEosPtp.MOVIE_RECORD_TARGET_CARD
                note(engine.setMovieRecording(on, available))
                _controls.value = engine.readSettings().map { it.toControl() }
            }
            Channel.WIFI -> {
                ccapi.setMovieMode(!_bulbActive.value)
                note("已发送视频模式切换；机身是否进入录像，看下一行状态回读")
                refreshHealthLocked()
            }
        }
    }

    fun sensorCleaning() = guarded("传感器清洁") {
        if (_channel.value != Channel.WIFI) return@guarded note("传感器清洁本轮只接了无线路径")
        ccapi.sensorCleaning()
    }

    // ---- 取景 ----------------------------------------------------------------

    fun toggleLiveView() {
        if (_liveViewActive.value) {
            stopLiveView()
            return
        }
        if (!_connected.value) {
            note("先连接相机")
            return
        }
        _liveViewActive.value = true
        liveViewJob = scope.launch {
            when (_channel.value) {
                Channel.USB -> runUsbLiveView()
                Channel.WIFI -> runWifiLiveView()
            }
            _liveViewActive.value = false
            _frameRate.value = 0.0
        }
    }

    private suspend fun runUsbLiveView() {
        lock.withLock {
            runCatching { engine.startLiveView() }.onFailure {
                _liveViewActive.value = false
                note("取景启动失败：${it.message}")
            }
        }
        if (!_liveViewActive.value) return
        val meter = FrameMeter()
        while (_liveViewActive.value) {
            val frame = lock.withLock {
                runCatching { engine.liveViewFrame() }
                    .onFailure { e -> if (e is PtpProtocolException) note("取景中断：${e.message}") }
                    .getOrNull()
            }
            if (frame == null) {
                if (!engine.isLiveViewActive) break
                delay(USB_LIVE_VIEW_INTERVAL_MILLIS)
                continue
            }
            showFrame(frame.jpeg, meter)
            lock.withLock { runCatching { engine.drainEvents() } }
            delay(USB_LIVE_VIEW_INTERVAL_MILLIS)
        }
        lock.withLock { runCatching { engine.stopLiveView() } }
    }

    /**
     * 无线取景：机身报了 multipart 就吃持续流（上游实测 R63 的 RTP 起流会被拒 503，
     * multipart 是唯一稳定出帧的路径），否则退回逐帧 GET。
     */
    private suspend fun runWifiLiveView() {
        val plan = lock.withLock {
            runCatching { ccapi.liveViewPlan() }.getOrElse {
                _liveViewActive.value = false
                note("取景启动失败：${it.message}")
                return
            }
        }
        liveViewPlan = plan
        lock.withLock {
            runCatching { ccapi.startLiveView(plan) }.onFailure {
                _liveViewActive.value = false
                note("取景开启被拒：${it.message}")
            }
        }
        if (!_liveViewActive.value) return
        val meter = FrameMeter()
        if (plan.kind == CanonLiveViewKind.MULTIPART) {
            val stream = lock.withLock {
                runCatching { ccapi.openLiveViewStream(plan) }
                    .onFailure { note("取景流打不开：${it.message}") }
                    .getOrNull()
            }
            if (stream == null) {
                _liveViewActive.value = false
            } else {
                multipartStream = stream
                while (_liveViewActive.value) {
                    val frame = withContext(Dispatchers.IO) { runCatching { stream.nextFrame() }.getOrNull() }
                    if (frame == null) {
                        note("取景流结束")
                        break
                    }
                    showFrame(frame, meter)
                }
            }
        } else {
            while (_liveViewActive.value) {
                val frame = lock.withLock {
                    runCatching { ccapi.pollFrame(plan) }.getOrNull()
                }
                if (frame != null) showFrame(frame, meter)
                delay(WIFI_LIVE_VIEW_INTERVAL_MILLIS)
            }
        }
        lock.withLock {
            runCatching { multipartStream?.close() }
            multipartStream = null
            runCatching { ccapi.stopLiveView(plan) }
        }
    }

    private suspend fun showFrame(jpeg: ByteArray, meter: FrameMeter) {
        val bitmap = withContext(Dispatchers.Default) { decode(jpeg) } ?: return
        _liveViewBitmap.value = bitmap
        meter.tick()?.let { _frameRate.value = it }
    }

    fun stopLiveView() {
        liveViewJob?.cancel()
        liveViewJob = null
        _liveViewActive.value = false
        scope.launch {
            lock.withLock {
                runCatching { engine.stopLiveView() }
                runCatching { multipartStream?.close() }
                multipartStream = null
                liveViewPlan?.let { runCatching { ccapi.stopLiveView(it) } }
                liveViewPlan = null
            }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? = runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    /** 滚动窗口算帧率，一秒一跳，避免界面数字乱闪。 */
    private class FrameMeter {
        private var frames = 0
        private var windowStart = System.currentTimeMillis()

        fun tick(): Double? {
            frames++
            val elapsed = System.currentTimeMillis() - windowStart
            if (elapsed < 1000L) return null
            val rate = frames * 1000.0 / elapsed
            frames = 0
            windowStart = System.currentTimeMillis()
            return rate
        }
    }

    // ---- 卡内文件 ------------------------------------------------------------

    /**
     * 列卡：只拿对象号 / 路径，不发对象信息与缩略图请求。
     * USB 一次列卡要发几百条 0x1008 才会把连接拖死；无线一次几百个 HTTP 同理。
     */
    fun refreshFiles() {
        // 没连上时 guarded 会直接返回，loading 标志就永远留在 true（界面上「读取中…」不熄）。
        if (!_connected.value) {
            note("列卡内文件：还没连接相机")
            return
        }
        _loadingFiles.value = true
        guarded("列卡内文件") {
            try {
                _files.value = when (_channel.value) {
                    Channel.USB -> engine.listHandles(newestFirst = _sortNewestFirst.value).map {
                        FileItem("u:%d".format(it), "", "", false)
                    }
                    Channel.WIFI -> ccapi.listMedia(newestFirst = _sortNewestFirst.value).map {
                        FileItem("c:${it.path}", it.name, "", it.isFolder)
                    }
                }
                note("卡内条目：${_files.value.size} 项（预览按行懒加载）")
            } finally {
                _loadingFiles.value = false
            }
        }
    }

    /**
     * 补一行预览：USB 取 0x1001 对象信息 + 0x100A 缩略图；无线取 `?kind=info` + `?kind=thumbnail`。
     * 机身没报 0x100A 就留空位，不发注定被拒的命令。失败也写回条目，避免滑回来反复重取。
     */
    fun requestPreview(item: FileItem) {
        if (item.thumb != null || item.exif != null) return
        if (!_connected.value) return
        scope.launch {
            val filled = lock.withLock {
                val entry = runCatching {
                    when (_channel.value) {
                        Channel.USB -> {
                            val handle = item.id.removePrefix("u:").toLongOrNull() ?: return@runCatching null
                            val info = engine.fileEntry(handle)
                            val thumb = if (engine.supportsThumbnail()) {
                                runCatching { engine.thumbnail(handle) }.getOrNull()
                            } else {
                                null
                            }
                            item.copy(
                                name = info.name,
                                sizeText = sizeText(info.sizeBytes),
                                thumb = thumb,
                                exif = if (info.width > 0 && info.height > 0) {
                                    "${info.width}×${info.height}"
                                } else {
                                    null
                                },
                            )
                        }
                        Channel.WIFI -> {
                            val media = CcapiMedia(item.id.removePrefix("c:"), item.name, item.folder)
                            val (size, time) = ccapi.mediaInfo(media)
                            item.copy(
                                sizeText = size,
                                thumb = ccapi.thumbnail(media).takeIf { it.isNotEmpty() },
                                exif = time.takeIf { it.isNotBlank() },
                            )
                        }
                    }
                }.getOrNull() ?: item
                // 标记这一行取过了（哪怕没取到），否则每次滑回来都会再发一遍
                if (entry === item) entry.copy(exif = item.exif ?: "—") else entry
            }
            _files.value = _files.value.map { if (it.id == item.id) filled else it }
        }
    }

    /** 排序切换：与尼康一样只在已经读到列表时才重列，没连上就是空操作。 */
    fun toggleSort() {
        _sortNewestFirst.value = !_sortNewestFirst.value
        if (_files.value.isNotEmpty()) refreshFiles()
    }

    fun pullFile(item: FileItem) = pullFiles(listOf(item))

    /** 批量取回：一次只发一条链路请求，队列串行，避免机身并发转存报错。 */
    fun pullFiles(items: List<FileItem>) = guarded("取回 ${items.size} 个文件") {
        items.forEach { item ->
            when (_channel.value) {
                Channel.USB -> {
                    val handle = item.id.removePrefix("u:").toLongOrNull()
                        ?: return@forEach note("对象号异常：${item.id}")
                    val name = item.name.ifBlank { "IMG_%08X".format(handle) }
                    persist(name, engine.download(handle), item.id)
                }
                Channel.WIFI -> {
                    val media = CcapiMedia(item.id.removePrefix("c:"), item.name, item.folder)
                    if (media.isFolder) return@forEach note("目录先不取，点里面的文件")
                    persist(media.name.ifBlank { "IMG.jpg" }, ccapi.download(media), item.id)
                }
            }
        }
    }

    fun deleteFile(item: FileItem) = guarded("删除文件") {
        when (_channel.value) {
            Channel.USB -> {
                val handle = item.id.removePrefix("u:").toLongOrNull()
                    ?: return@guarded note("对象号异常：${item.id}")
                engine.delete(handle)
                _files.value = _files.value.filter { it.id != item.id }
            }
            Channel.WIFI -> {
                ccapi.delete(CcapiMedia(item.id.removePrefix("c:"), item.name, item.folder))
                _files.value = _files.value.filter { it.id != item.id }
            }
        }
        note("已从卡内列表移除：${item.name.ifBlank { item.id }}")
    }

    // ---- 落盘 ----------------------------------------------------------------

    /**
     * 落盘；itemId 非空时在图库列表上标「已取」。
     * [auto] 为 true 表示这是拍摄后自动回传的那一路，受「同时回传 RAW」开关约束；
     * 用户在图库里显式点某一条时 auto=false，开关不拦他。
     */
    private suspend fun persist(fileName: String, bytes: ByteArray, itemId: String? = null, auto: Boolean = false) {
        val context = appContext ?: return note("没有可用上下文，$fileName 没保存")
        val name = normalizeName(fileName, bytes)
        val ext = name.substringAfterLast('.', "").lowercase()
        if (auto && !withRaw && ext in setOf("cr2", "cr3", "crw")) {
            note("按开关跳过 RAW：$name（需要的话去相机图库手动取那一条）")
            return
        }
        // 自动冲印模式下：JPG 只写应用私有目录，不进图库/工作台；RAW 仍落公共目录供显影导出。
        if (com.spektralab.android.data.auto.AutoModeStore.isEnabled(context) &&
            !CameraImportStore.isRaw(name)
        ) {
            val privateFile = withContext(Dispatchers.IO) { CameraImportStore.savePrivate(context, name, bytes) }
            if (privateFile == null) { note("保存失败：$name"); return }
            if (itemId != null) _downloadedIds.value = _downloadedIds.value + itemId
            _savedTotal.value += 1
            _transfer.value = "已暂存原图：$name"
            note("JPG 私有暂存：${privateFile.name}")
            return
        }
        val item = withContext(Dispatchers.IO) { CameraImportStore.save(context, name, bytes) }
        if (item == null) {
            note("保存失败：$name")
            return
        }
        if (itemId != null) _downloadedIds.value = _downloadedIds.value + itemId
        _savedTotal.value += 1
        NikonTether.enqueueImport(item.uri)
        _transfer.value = "已存入：${item.fileName}（${item.sizeText}）"
        note("回传完成：${item.fileName} ${item.sizeText}")
        if (bytes.size < 64 * 1024) note("提示：$name 体积异常，可能被机身截断")
    }

    /** 机身给的名字可能没扩展名，按文件头补（佳能 RAW 是 CR3/CR2）。 */
    private fun normalizeName(fileName: String, bytes: ByteArray): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in setOf("jpg", "jpeg", "cr2", "cr3", "crw", "tif", "tiff", "mp4", "mov")) return fileName
        val magic = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp" -> "cr3"
            bytes.size >= 10 && bytes[8] == 'C'.code.toByte() && bytes[9] == 'R'.code.toByte() -> "cr2"
            else -> "jpg"
        }
        return "${fileName.substringBeforeLast('.', fileName)}.$magic"
    }

    private fun sizeText(bytes: Long): String = when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "%d KB".format(bytes / 1024)
        else -> "$bytes B"
    }

    // ---- 能力清单（界面只显示，不做逻辑判断）------------------------------------

    private fun usbFeatures(cap: CanonEngine.Capability): List<FeatureItem> = listOf(
        FeatureItem("遥控快门", cap.remoteRelease),
        FeatureItem("半按对焦", cap.remoteRelease),
        FeatureItem("取景", cap.liveView),
        FeatureItem("AF-ON", cap.autoFocus),
        FeatureItem("对焦驱动", cap.focusDrive),
        FeatureItem("点对焦", cap.tapFocus),
        FeatureItem("点白平衡", cap.clickWhiteBalance),
        FeatureItem("属性读写", cap.propertyControl),
        FeatureItem("文本属性", cap.textProperty),
        FeatureItem("标准快门", cap.standardCapture),
        FeatureItem("列卡内文件", cap.listObjects),
        FeatureItem("缩略图", cap.thumbnail),
        FeatureItem("下载", cap.download),
        FeatureItem("删除卡内文件", cap.deletion),
        FeatureItem("机身时钟可写", cap.clockSync),
    )

    private fun wifiFeatures(): List<FeatureItem> = listOf(
        FeatureItem("单拍", ccapi.supports("POST", "/shooting/control/shutterbutton") ||
            ccapi.supports("POST", "/shooting/control/shutterbutton/manual")),
        FeatureItem("快门半按", ccapi.supports("POST", "/shooting/control/shutterbutton/manual")),
        FeatureItem("取景·持续流", ccapi.supports("GET", "/shooting/liveview/multipart")),
        FeatureItem("取景·逐帧", ccapi.supports("GET", "/shooting/liveview/flip")),
        FeatureItem("点对焦", ccapi.supports("PUT", "/shooting/liveview/afframeposition")),
        FeatureItem("点白平衡", ccapi.supports("POST", "/shooting/liveview/clickwb")),
        FeatureItem("对焦驱动", ccapi.supports("POST", "/shooting/control/drivefocus")),
        FeatureItem("变焦", ccapi.supports("POST", "/shooting/control/zoom")),
        FeatureItem("参数读写", ccapi.supports("GET", "/shooting/settings")),
        FeatureItem("卡内文件", ccapi.supports("GET", "/contents")),
        FeatureItem("机身状态", ccapi.supports("GET", "/status")),
        FeatureItem("电池", ccapi.supports("GET", "/devicestatus/battery")),
        FeatureItem("镜头", ccapi.supports("GET", "/devicestatus/lens")),
        FeatureItem("时钟同步", ccapi.supports("PUT", "/functions/datetime")),
        FeatureItem("传感器清洁", ccapi.supports("POST", "/functions/sensorcleaning")),
    )

    // ---- 公共小工具 -----------------------------------------------------------

    private fun guarded(tag: String, block: suspend () -> Unit) {
        if (!_connected.value) {
            note("$tag：还没连接相机")
            return
        }
        if (_busy.value) {
            note("$tag：上一条指令还在跑，稍等")
            return
        }
        _busy.value = true
        note("$tag：开始")
        scope.launch {
            lock.withLock {
                runCatching { block() }.onFailure { e ->
                    note("$tag 失败：${e.message ?: e.javaClass.simpleName}")
                }.onSuccess {
                    note("$tag：完成")
                }
            }
            _busy.value = false
        }
    }

    fun note(line: String) {
        val stamp = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
        _log.value = (_log.value + "$stamp  $line").takeLast(240)
    }

    private fun yes(flag: Boolean) = if (flag) "有" else "无"

    /** USB 取景轮询间隔：约 8 帧/秒，同时给指令留出 USB 窗口。 */
    private const val USB_LIVE_VIEW_INTERVAL_MILLIS = 120L

    /** 无线逐帧轮询间隔：Wi-Fi 往返本身有耗时，压到 100ms 反而堆队列。 */
    private const val WIFI_LIVE_VIEW_INTERVAL_MILLIS = 100L

    private const val AUTOFOCUS_HOLD_MILLIS = 350L

    /** 供界面显示当前地址用。 */
    fun currentHost(): String = lastHost

    fun currentPort(): Int = lastPort

    /** 通道是否已经具备某项无线能力，界面据此决定按钮是否出现。 */
    fun supportsWifi(method: String, suffix: String): Boolean =
        _channel.value == Channel.WIFI && ccapi.supports(method, suffix)

    /** 保留给后续的 HTTP 探活，现在不在连接流程里调用。 */
    internal fun probe(host: String, port: Int): Boolean = runCatching {
        CanonHttpChannel(host, port, 1500).request("GET", "/ccapi").isSuccessful
    }.getOrDefault(false)
}
