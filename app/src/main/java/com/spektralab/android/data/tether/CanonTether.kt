package com.spektralab.android.data.tether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.app.PendingIntent
import androidx.core.content.ContextCompat
import android.net.Uri
import com.spektralab.android.data.tether.canon.CanonEngine
import com.spektralab.android.data.tether.ptp.CanonEosPropertyCode
import com.spektralab.android.data.tether.ptp.CanonEosPtp
import com.spektralab.android.data.tether.ptp.CANON_USB_VENDOR_ID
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
 * 佳能联机总入口（测试线首版框架）。与 NikonTether 平行，互不调用、互不影响。
 *
 * 一条进程只允许一条相机会话；所有协议动作串行在一把锁里，避免取景轮询和写参数打架。
 * 界面上的每个按钮先问机身自报能力，没声明就不出现（见 CanonEngine.Capability）。
 */
object CanonTether {

    private const val USB_PERMISSION_ACTION = "com.spektralab.android.revamp.USB_PERMISSION_CANON"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val engine = CanonEngine { line -> note(line) }
    private val lock = Mutex()

    private var appContext: Context? = null
    private var permissionReceiverRegistered = false
    private var liveViewJob: Job? = null

    // ---- 界面状态 ------------------------------------------------------------

    private val _stage = MutableStateFlow("未连接")
    val stage: StateFlow<String> = _stage.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _cameraLabel = MutableStateFlow("")
    val cameraLabel: StateFlow<String> = _cameraLabel.asStateFlow()

    private val _capability = MutableStateFlow<CanonEngine.Capability?>(null)
    val capability: StateFlow<CanonEngine.Capability?> = _capability.asStateFlow()

    private val _settings = MutableStateFlow<List<CanonEngine.Setting>>(emptyList())
    val settings: StateFlow<List<CanonEngine.Setting>> = _settings.asStateFlow()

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

    private val _files = MutableStateFlow<List<CanonEngine.FileEntry>>(emptyList())
    val files: StateFlow<List<CanonEngine.FileEntry>> = _files.asStateFlow()

    private val _bulbActive = MutableStateFlow(false)
    val bulbActive: StateFlow<Boolean> = _bulbActive.asStateFlow()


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
        open(app, device)
    }

    private fun registerPermissionReceiver(app: Context, device: UsbDevice) {
        if (permissionReceiverRegistered) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != USB_PERMISSION_ACTION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                note(if (granted) "USB 权限已允许，正在连接…" else "USB 权限被拒绝")
                if (granted) appContext?.let { open(it, device) }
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

    private fun open(app: Context, device: UsbDevice) {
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
                    _capability.value = cap
                    _cameraLabel.value = cap.model.ifBlank { cap.manufacturer }
                    _connected.value = true
                    _stage.value = "USB 已连接（厂商码 %d 条）".format(cap.operationCount)
                    note("连接成功：${cap.manufacturer} ${cap.model}")
                    note("能力：遥控快门 ${yes(cap.remoteRelease)}｜取景 ${yes(cap.liveView)}｜对焦驱动 ${yes(cap.focusDrive)}｜属性控制 ${yes(cap.propertyControl)}")
                    refreshSettingsLocked()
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

    fun disconnect() {
        liveViewJob?.cancel()
        liveViewJob = null
        _liveViewActive.value = false
        _liveViewBitmap.value = null
        _bulbActive.value = false
        scope.launch {
            lock.withLock {
                runCatching { engine.shutdown() }
                _connected.value = false
                _capability.value = null
                _settings.value = emptyList()
                _files.value = emptyList()
                _stage.value = "已断开"
                note("已断开连接")
            }
        }
    }

    // ---- 参数 ----------------------------------------------------------------

    fun refreshSettings() = guarded("读取参数表") { refreshSettingsLocked() }

    private suspend fun refreshSettingsLocked() {
        if (!_connected.value) return
        val list = engine.readSettings()
        _settings.value = list
        list.firstOrNull { it.code == CanonEosPropertyCode.AVAILABLE_SHOTS }?.let {
            note("可拍张数：${it.display}")
        }
    }

    /** 写一个档位，写完立刻回读整表（机身可能顺带改关联项）。 */
    fun setChoice(code: Int, value: Long, title: String) = guarded("写「$title」") {
        engine.ensureRemoteMode()
        engine.writeSetting(code, value)
        _settings.value = engine.readSettings()
    }

    fun setText(code: Int, text: String, title: String) = guarded("写「$title」") {
        engine.ensureRemoteMode()
        engine.writeTextSetting(code, text)
        _settings.value = engine.readSettings()
    }

    /** 只读项点一下：把它的当前值和可选值打到日志，便于逐机型取证。 */
    fun inspect(code: Int) = guarded("读取 0x%04X".format(code)) {
        val item = engine.dumpOne(code)
        note("0x%04X ${item.title}：当前 ${item.display}，可选 ${item.choices.size} 档，可写 ${yes(item.writable)}")
    }

    // ---- 快门 / 对焦 ----------------------------------------------------------

    fun capture() = guarded("拍摄") {
        engine.ensureRemoteMode()
        val photo = engine.capture()
        _shotsTaken.value += 1
        if (photo == null) {
            note("已触发快门，但没等到片子事件（机身可能只写卡）")
            return@guarded
        }
        note("已拍：${photo.fileName}（${photo.sizeBytes} 字节，${if (photo.viaHostTransfer) "主机转存" else "卡内对象"}）")
        persist(photo.fileName, photo.bytes)
    }

    fun halfPress() = guarded("半按对焦") { engine.halfPress() }

    fun startBulb() = guarded("Bulb 开始") {
        engine.startBulb()
        _bulbActive.value = true
    }

    fun stopBulb() = guarded("Bulb 结束") {
        val photo = engine.stopBulb()
        _bulbActive.value = false
        _shotsTaken.value += 1
        if (photo == null) note("Bulb 已释放，但没等到片子事件") else persist(photo.fileName, photo.bytes)
    }

    fun autoFocus() = guarded("AF-ON") { engine.autoFocus() }

    fun driveLens(near: Boolean) = guarded(if (near) "对焦向近" else "对焦向远") {
        engine.driveLens(
            if (near) FocusDriveDirection.NEAR else FocusDriveDirection.FAR,
            FocusDriveStep.MEDIUM,
        )
    }

    /** 取景画面上点一下：归一化坐标交给引擎换算成传感器坐标。 */
    fun tapFocus(nx: Double, ny: Double) = guarded("点对焦") { engine.tapFocus(nx, ny) }

    fun clickWhiteBalance(nx: Double, ny: Double) = guarded("点白平衡") { engine.clickWhiteBalance(nx, ny) }

    fun syncClock() = guarded("同步机身时钟") { engine.syncClock() }

    fun toggleMovie() = guarded("录像开关") {
        val setting = _settings.value.firstOrNull { it.code == CanonEosPropertyCode.EVF_RECORD_STATUS }
            ?: throw PtpProtocolException("机身没自报录像状态属性 0xD1B8")
        val available = setting.choices.map { it.value }
        val on = setting.currentRaw != CanonEosPtp.MOVIE_RECORD_TARGET_CARD
        engine.setMovieRecording(on, available)
        _settings.value = engine.readSettings()
    }

    // ---- 取景 ----------------------------------------------------------------

    fun toggleLiveView() {
        if (_liveViewActive.value) {
            stopLiveView()
            return
        }
        val app = appContext ?: return note("先连接相机")
        _liveViewActive.value = true
        liveViewJob = scope.launch {
            lock.withLock {
                runCatching { engine.startLiveView() }.onFailure {
                    _liveViewActive.value = false
                    note("取景启动失败：${it.message}")
                }
            }
            if (!_liveViewActive.value) return@launch
            var frames = 0
            var windowStart = System.currentTimeMillis()
            while (_liveViewActive.value) {
                val frame = lock.withLock {
                    runCatching { engine.liveViewFrame() }
                        .onFailure { e ->
                            if (e is PtpProtocolException) note("取景中断：${e.message}")
                        }.getOrNull()
                }
                if (frame == null) {
                    if (!engine.isLiveViewActive) break
                    delay(120L)
                    continue
                }
                val bitmap = withContext(Dispatchers.Default) { decode(frame.jpeg) }
                if (bitmap != null) {
                    _liveViewBitmap.value = bitmap
                    frames++
                    val elapsed = System.currentTimeMillis() - windowStart
                    if (elapsed >= 1000L) {
                        _frameRate.value = frames * 1000.0 / elapsed
                        frames = 0
                        windowStart = System.currentTimeMillis()
                    }
                }
                // 取景期间顺带把事件排空，属性变化和转存请求都不会漏。
                lock.withLock { runCatching { engine.drainEvents() } }
                delay(LIVE_VIEW_INTERVAL_MILLIS)
            }
            lock.withLock { runCatching { engine.stopLiveView() } }
            _liveViewActive.value = false
            _frameRate.value = 0.0
        }
        Unit
    }

    fun stopLiveView() {
        liveViewJob?.cancel()
        liveViewJob = null
        _liveViewActive.value = false
        scope.launch {
            lock.withLock { runCatching { engine.stopLiveView() } }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? = runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    // ---- 卡内文件 ------------------------------------------------------------

    fun refreshFiles() = guarded("列卡内文件") {
        _files.value = engine.listFiles()
    }

    fun pullFile(entry: CanonEngine.FileEntry) = guarded("取回文件") {
        val bytes = engine.download(entry.handle)
        persist(entry.name.ifBlank { "IMG_%08X".format(entry.handle) }, bytes)
    }

    fun deleteFile(entry: CanonEngine.FileEntry) = guarded("删除文件") {
        engine.delete(entry.handle)
        _files.value = engine.listFiles()
    }

    // ---- 落盘 ----------------------------------------------------------------

    private suspend fun persist(fileName: String, bytes: ByteArray) {
        val context = appContext ?: return note("没有可用上下文，${fileName} 没保存")
        val name = normalizeName(fileName, bytes)
        val item = withContext(Dispatchers.IO) { CameraImportStore.save(context, name, bytes) }
        if (item == null) {
            note("保存失败：$name")
            return
        }
        _savedTotal.value += 1
        NikonTether.enqueueImport(item.uri)
        _transfer.value = "已存入：${item.fileName}（${item.sizeText}）"
        note("回传完成：${item.fileName} ${item.sizeText}")
        if (bytes.size < 64 * 1024) note("提示：$name 体积异常，可能被机身截断")
    }

    /** 机身给的名字可能没扩展名，按文件头补（佳能 RAW 是 CR3/CR2）。 */
    private fun normalizeName(fileName: String, bytes: ByteArray): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in setOf("jpg", "jpeg", "cr2", "cr3", "crw", "tif", "tiff")) return fileName
        val magic = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp" -> "cr3"
            bytes.size >= 10 && bytes[8] == 'C'.code.toByte() && bytes[9] == 'R'.code.toByte() -> "cr2"
            else -> "jpg"
        }
        return "${fileName.substringBeforeLast('.', fileName)}.$magic"
    }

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

    /** 取景轮询间隔：约 8 帧/秒，同时给指令留出 USB 窗口。 */
    private const val LIVE_VIEW_INTERVAL_MILLIS = 120L
}
