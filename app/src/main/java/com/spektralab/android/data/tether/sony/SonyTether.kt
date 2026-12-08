package com.spektralab.android.data.tether.sony

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.spektralab.android.data.tether.CameraImportStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 索尼 S 档联机状态层：**USB/PTP 与无线 PTP/IP 两条通道，对外只给一套模型**。
 *
 * 形状完全照已定案的佳能 C 档（`CanonTether`）平行建，**两边互不调用**，
 * 免得一家机身的怪癖污染另一家的门禁。差异只有三处：
 *
 * 1. 参数表来自索尼自己的 `0x9209` 快照（[SonyDpdBlob]），不是标准 DevicePropDesc；
 * 2. 快门不是「一条 Capture 指令」，而是半按→全按→松开三段按钮（上游实测首次要预热约 8 秒，
 *    那段代价在 connect 时先付掉，不让它落在用户第一次按拍摄上）；
 * 3. 取景是 `GetObject(0xFFFFC002)` 轮询，两通道同一条句柄，没有独立的开始/停止取景指令。
 *
 * 机型纪律（延用 R6II 定案）：a6700 / ZV-E10 / A7C2 **一律机身自报门禁，不写机型 if 表**。
 * 快照里没报上来的码，既不上界面也不发指令。
 */
object SonyTether {

    enum class Channel { USB, WIFI }

    /** 与佳能同构：id 带前缀分流——`s:` 设置值（走 0x9205），`b:` 按钮（走 0x9207）。 */
    data class Option(val label: String, val token: String)

    data class Control(
        val id: String,
        val title: String,
        val group: String,
        val values: List<Option>,
        val current: String,
        val writable: Boolean,
        val isText: Boolean,
    )

    data class FileItem(
        val id: String,
        val name: String,
        val sizeText: String,
        val folder: String,
        val thumb: Bitmap?,
        val exif: String,
    )

    data class FeatureItem(val title: String, val detail: String, val available: Boolean)

    sealed interface Stage {
        data object Idle : Stage
        data class Connecting(val detail: String) : Stage
        data class Ready(val label: String) : Stage
        data class Failed(val message: String) : Stage
    }

    private const val PREFS = "speklab_sony_link"
    private const val KEY_CHANNEL = "channel"
    private const val KEY_HOST = "host"
    private const val KEY_AUTO = "auto_transfer"
    private const val KEY_RAW = "with_raw"
    private const val KEY_BURST = "burst_queue"

    /** 索尼机身热点默认地址：PlayMemories 系与「智能手机连接」常见为相机自建 AP，网关即相机。 */
    const val DEFAULT_WIFI_HOST = "192.168.1.1"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _stage = MutableStateFlow<Stage>(Stage.Idle)
    val stage: StateFlow<Stage> = _stage

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _channel = MutableStateFlow(Channel.USB)
    val channel: StateFlow<Channel> = _channel

    private val _cameraLabel = MutableStateFlow("—")
    val cameraLabel: StateFlow<String> = _cameraLabel

    private val _features = MutableStateFlow<List<FeatureItem>>(emptyList())
    val features: StateFlow<List<FeatureItem>> = _features

    private val _controls = MutableStateFlow<List<Control>>(emptyList())
    val controls: StateFlow<List<Control>> = _controls

    private val _advertised = MutableStateFlow(emptySet<Int>())
    val advertised: StateFlow<Set<Int>> = _advertised

    private val _health = MutableStateFlow("未连接")
    val health: StateFlow<String> = _health

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    private val _transfer = MutableStateFlow("—")
    val transfer: StateFlow<String> = _transfer

    private val _savedTotal = MutableStateFlow(0)
    val savedTotal: StateFlow<Int> = _savedTotal

    private val _shotsTaken = MutableStateFlow(0)
    val shotsTaken: StateFlow<Int> = _shotsTaken

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _liveViewActive = MutableStateFlow(false)
    val liveViewActive: StateFlow<Boolean> = _liveViewActive

    private val _liveViewBitmap = MutableStateFlow<Bitmap?>(null)
    val liveViewBitmap: StateFlow<Bitmap?> = _liveViewBitmap

    private val _frameRate = MutableStateFlow(0.0)
    val frameRate: StateFlow<Double> = _frameRate

    private val _files = MutableStateFlow<List<FileItem>>(emptyList())
    val files: StateFlow<List<FileItem>> = _files

    private val _loadingFiles = MutableStateFlow(false)
    val loadingFiles: StateFlow<Boolean> = _loadingFiles

    private val _bulbActive = MutableStateFlow(false)
    val bulbActive: StateFlow<Boolean> = _bulbActive

    private var ctx: Context? = null
    private var usbSession: SonyUsbSession? = null
    private var transport: PtpTransport? = null
    private var camera: SonyPtpCamera? = null
    private var usbOps: SonyUsbOps? = null
    private var wifi: SonyPtpIpClient? = null
    private var liveViewJob: Job? = null
    private var propJob: Job? = null
    private var descriptorMap: Map<Int, SonyDescriptor> = emptyMap()

    /** 描述表按码取回来，写值时要拿它的 DataType（宽度不能猜）。 */
    fun descriptorOf(code: Int): SonyDescriptor? = descriptorMap[code]

    fun currentChannel(): Channel = _channel.value

    private fun store() = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun wifiHost(): String = runCatching {
        store()?.getString(KEY_HOST, DEFAULT_WIFI_HOST) ?: DEFAULT_WIFI_HOST
    }.getOrDefault(DEFAULT_WIFI_HOST)

    fun autoTransfer(): Boolean = prefBoolean(KEY_AUTO, true)
    fun withRaw(): Boolean = prefBoolean(KEY_RAW, false)
    fun burstQueue(): Boolean = prefBoolean(KEY_BURST, true)

    fun setAutoTransfer(v: Boolean) = putBoolean(KEY_AUTO, v)
    fun setWithRaw(v: Boolean) = putBoolean(KEY_RAW, v)
    fun setBurstQueue(v: Boolean) = putBoolean(KEY_BURST, v)
    fun setWifiHost(v: String) {
        runCatching { store()?.edit()?.putString(KEY_HOST, v.trim())?.apply() }
    }

    private fun prefBoolean(key: String, def: Boolean): Boolean = runCatching {
        store()?.getBoolean(key, def) ?: def
    }.getOrDefault(def)

    private fun putBoolean(key: String, v: Boolean) {
        runCatching { store()?.edit()?.putBoolean(key, v)?.apply() }
    }

    fun attach(app: android.app.Application) {
        ctx = app
        usbSession = SonyUsbSession(app)
        _channel.value = runCatching {
            if (store()?.getString(KEY_CHANNEL, null) == Channel.WIFI.name) Channel.WIFI else Channel.USB
        }.getOrDefault(Channel.USB)
    }

    private fun log(msg: String) {
        Log.d("SonyTether", msg)
        _log.value = (_log.value + msg).takeLast(200)
    }

    fun scanUsb(): SonyUsbSession.Candidate? = usbSession?.scan()

    /** 网络可达性自检：索尼无线必须先连到相机热点或同一局域网，否则连的一定是手机流量。 */
    fun networkHint(): String {
        val cm = runCatching { ctx?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }
            .getOrNull() ?: return "无法读取网络状态"
        val net = runCatching { cm.activeNetwork }.getOrNull()
        val caps = runCatching { net?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
            ?: return "当前无可用网络"
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
            else -> "未知网络"
        }
        return if (kind == "移动数据") "正在用移动数据，连不到相机——请先接相机热点或同一局域网"
        else "当前 $kind"
    }

    // ───────────────────────── 连接 ─────────────────────────

    fun setChannel(channel: Channel) {
        if (_channel.value == channel) return
        _channel.value = channel
        runCatching { store()?.edit()?.putString(KEY_CHANNEL, channel.name)?.apply() }
        log("切换通道：${channel.name}")
    }

    /**
     * 连接。两通道共用同一条收尾：**握手 → SDIO → `0x9209` 快照 → 建参数表 → 起轮询**。
     *
     * 顺序不能调：索尼专有属性只有在 SDIO 扩展握手（0x9201×2 + 0x9202）成功之后才报得上来，
     * 跳过就直接读会拿到满屏「—」——跟 r30 那次尼康的假象同源，宁可报失败也不要显示空值当已读。
     */
    fun connect() {
        val app = ctx ?: run { _stage.value = Stage.Failed("初始化未完成"); return }
        if (_busy.value) return
        _busy.value = true
        _stage.value = Stage.Connecting(
            if (_channel.value == Channel.USB) "正在识别 USB 相机…" else "正在连接 ${wifiHost()}…"
        )
        scope.launch {
            try {
                if (_channel.value == Channel.USB) connectUsb(app) else connectWifi()
            } catch (e: Exception) {
                log("连接异常：${e.javaClass.simpleName} ${e.message}")
                _stage.value = Stage.Failed(e.message ?: "连接失败")
                _connected.value = false
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun connectUsb(app: Context) = lock.withLock {
        val session = usbSession ?: SonyUsbSession(app).also { usbSession = it }
        val candidate = session.scan()
        if (candidate == null) {
            _connected.value = false
            _stage.value = Stage.Failed(
                "没找到相机。请换支持数据传输的线，并把机身菜单里的 USB 连接方式设为「PC 遥控」（或「自动」）。"
            )
            return
        }
        log("发现索尼设备 ${candidate.productLabel} 接口 ${candidate.interfaceIndex}")
        if (!session.ensurePermission(candidate) { scope.launch { connect() } }) {
            _stage.value = Stage.Connecting("等待授予 USB 权限…")
            return
        }
        val (cam, tp) = session.open(candidate)
        camera = cam
        transport = tp
        usbOps = SonyUsbOps(tp)
        if (!cam.openSession()) {
            teardownUsb()
            _connected.value = false
            _stage.value = Stage.Failed("OpenSession 被拒：相机可能正被电脑或其它 App 占用，断开后重试。")
            return
        }
        val sdio = cam.initSonyExtension()
        log("SDIO 扩展握手 ${if (sdio) "成功" else "失败：只会拿到标准属性，专有档位读不到"}")
        cam.getDeviceInfo()
        cam.deviceName?.takeIf { it.isNotBlank() }?.let { _cameraLabel.value = it }
        setPriorityMode(true)
        // 首次半按快门约 8 秒（上游实测），这段代价在连接时先付掉，别落在用户第一次按拍摄上。
        runCatching { cam.prewarmShutter() }
        _connected.value = true
        _health.value = "USB 已连接 ${candidate.productLabel}"
        refreshProps()
        _stage.value = Stage.Ready(_cameraLabel.value)
        startPropPoll()
    }

    private suspend fun connectWifi() = lock.withLock {
        val host = wifiHost()
        val client = SonyPtpIpClient(host)
        try {
            client.open()
        } catch (e: Exception) {
            client.close()
            log("无线失败：${e.message}")
            _connected.value = false
            _stage.value = Stage.Failed("${e.message ?: "无线连接失败"}（${networkHint()}）")
            return
        }
        wifi = client
        val sdio = runCatching { client.initSonyExtension() }.getOrDefault(false)
        log("无线 SDIO 扩展握手 ${if (sdio) "成功" else "失败"}")
        _connected.value = true
        _cameraLabel.value = "机身 · $host"
        _health.value = "Wi-Fi 已连接 $host"
        refreshProps()
        _stage.value = Stage.Ready(_cameraLabel.value)
        startPropPoll()
    }

    private fun teardownUsb() {
        runCatching { camera?.closeSession() }
        runCatching { transport?.flushPipe() }
        camera = null
        usbOps = null
        transport = null
    }

    fun disconnect() {
        liveViewJob?.cancel(); liveViewJob = null
        propJob?.cancel(); propJob = null
        _liveViewActive.value = false
        _liveViewBitmap.value = null
        scope.launch {
            lock.withLock {
                // 主机优先一定要交还，否则相机会一直挂着「已被电脑占用」，下次连不上。
                setPriorityMode(false)
                runCatching { wifi?.close() }
                wifi = null
                teardownUsb()
            }
            _connected.value = false
            _stage.value = Stage.Idle
            _health.value = "已断开"
            _controls.value = emptyList()
            log("已断开连接")
        }
    }

    private fun setPriorityMode(enable: Boolean) {
        val value = if (enable) SonyPropCode.PRIORITY_MODE_PC else SonyPropCode.PRIORITY_MODE_RELEASE
        val dataType = descriptorOf(SonyPropCode.PRIORITY_MODE)?.dataType ?: 2
        usbOps?.let { runCatching { it.setSetting(SonyPropCode.PRIORITY_MODE, value.toLong(), dataType) }; return }
        wifi?.let { runCatching { it.setSetting(SonyPropCode.PRIORITY_MODE, value.toLong(), dataType) } }
    }

    // ───────────────────────── 属性与参数表 ─────────────────────────

    /** 读 `0x9209` 快照并建表。解析口径由 [SonyDpdBlob] 自选，日志里会写明用了哪一种。 */
    fun refreshProps() {
        val blob = runCatching {
            usbOps?.readAllProps() ?: wifi?.readAllProps()?.second
        }.getOrNull()
        if (blob == null || blob.size <= 8) {
            log("属性快照未取得（机身未响应 0x9209）")
            return
        }
        val list = SonyDpdBlob.parse(blob)
        log("属性快照 ${blob.size}B → 解析 ${list.size} 条，布局 ${SonyDpdBlob.lastLayout}")
        if (list.isEmpty()) {
            _health.value = "已连接，但属性解析不自洽（布局 ${SonyDpdBlob.lastLayout}）"
            descriptorMap = emptyMap()
            _controls.value = emptyList()
            return
        }
        descriptorMap = list.associateBy { it.code }
        _advertised.value = descriptorMap.keys
        _controls.value = list.filter { !it.isButton }.sortedWith(
            compareBy({ SonyPropLabels.rank(it.code) }, { it.code })
        ).map { d ->
            Control(
                id = "s:%04X".format(d.code),
                title = SonyPropLabels.title(d.code),
                group = SonyPropLabels.group(d.code),
                values = d.options.map { Option(it.label, it.raw.toString()) },
                current = d.currentOption?.label ?: d.currentText ?: "—",
                writable = d.writable,
                isText = d.dataType == 0xFFFF,
            )
        }
        // 按钮类单列，供「按住/点按」动作区使用，不进参数设置面板。
        _features.value = list.filter { it.isButton }.sortedBy { it.code }.map { d ->
            FeatureItem(SonyPropLabels.title(d.code), "${d.codeText()} · ${d.controlKind ?: "按钮"}", true)
        }
    }

    private fun startPropPoll() {
        propJob?.cancel()
        propJob = scope.launch {
            while (isActive) {
                repeat(12) {
                    delay(500)
                    if (!isActive) return@repeat
                    // 取景中不抢命令口：PTP 单流水线，并发会互相挤掉应答。
                    if (!_liveViewActive.value && isOpen()) runCatching { refreshProps() }
                }
            }
        }
    }

    private fun isOpen(): Boolean = camera != null || wifi != null

    /**
     * 写一个参数。**必须按快照报上来的 DataType 定宽度**，不一律 2 字节硬发
     * （r58 已否决过批量强制位宽，索尼同样不犯）。
     */
    fun writeControl(code: Int, raw: Long): Boolean {
        if (!_connected.value) return false
        val d = descriptorOf(code) ?: run { log("机身未上报 ${code.toCodeText()}，不发指令"); return false }
        if (!d.writable) {
            log("${SonyPropLabels.title(code)} 机身标为不可写，已拦下")
            return false
        }
        val ok = runCatching {
            usbOps?.setSetting(code, raw, d.dataType)
                ?: wifi?.setSetting(code, raw, d.dataType)
                ?: false
        }.getOrDefault(false)
        if (ok) {
            // 写完立刻回读一次：档位是否真生效以机身说了算，不拿本地猜测值上界面。
            runCatching { refreshProps() }
        } else {
            log("${SonyPropLabels.title(code)} 写入被拒")
        }
        return ok
    }

    /** 按钮动作（半按/全按/放大…）：只发不发本地态，状态一律以回读为准。 */
    fun pressButton(code: Int, value: Int): Boolean {
        if (!_connected.value) return false
        return runCatching {
            usbOps?.press(code, value) ?: wifi?.pressButton(code, value) ?: false
        }.getOrDefault(false)
    }

    private fun Int.toCodeText(): String = "0x%04X".format(this)

    // ───────────────────────── 取景 ─────────────────────────

    /**
     * 取景两通道同一条句柄 `GetObject(0xFFFFC002)`：索尼没有独立的「开始取景」指令，
     * 一直取帧即是取景。取不到帧就停下并记原因，不空转抢命令口。
     */
    fun startLiveView() {
        if (!_connected.value || _liveViewActive.value) return
        _liveViewActive.value = true
        log("取景开启")
        liveViewJob?.cancel()
        liveViewJob = scope.launch {
            var frames = 0
            var mark = System.currentTimeMillis()
            var failures = 0
            while (isActive && _liveViewActive.value) {
                val bytes = runCatching {
                    camera?.getLiveViewFrame() ?: wifi?.liveViewJpeg()
                }.getOrNull()
                if (bytes == null || bytes.size < 1024) {
                    failures++
                    if (failures == 3) log("取景连续取帧失败，暂停轮询")
                    if (failures > 10) {
                        _liveViewActive.value = false
                        _health.value = "取景无响应：机身可能已退出 PC 遥控模式"
                        break
                    }
                    delay(120)
                    continue
                }
                failures = 0
                val bmp = runCatching {
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
                if (bmp != null) {
                    _liveViewBitmap.value = bmp
                    frames++
                    val now = System.currentTimeMillis()
                    if (now - mark >= 1000) {
                        _frameRate.value = frames * 1000.0 / (now - mark)
                        frames = 0
                        mark = now
                    }
                }
                delay(40)
            }
        }
    }

    fun stopLiveView() {
        if (!_liveViewActive.value) return
        _liveViewActive.value = false
        liveViewJob?.cancel()
        liveViewJob = null
        _frameRate.value = 0.0
        log("取景关闭")
    }

    // ───────────────────────── 拍摄与回传 ─────────────────────────

    /**
     * 拍摄一张并回传。
     *
     * USB 走上游已实测的 [SonyPtpCamera.initiateCapture]（半按→全按→松开）；
     * 无线没有现成实现，按同一时序自己发 0x9207 三段。
     * 回传：USB 用上游的队列等待 + 下载；无线按 `0x4002` 事件/`0xD215` 轮询找新对象再 GetObject。
     *
     * **ARW 原片能不能拉、走哪个句柄，必须真机验证**——索尼 PC Remote 默认只保证 JPEG，
     * 这条在代码里以「取到 JPEG 就算成功」实现，RAW 另走 [captureRawProbe] 探测并如实记日志，
     * 不假装已经支持。
     */
    fun capture() {
        if (!_connected.value || _busy.value) return
        _busy.value = true
        scope.launch {
            try {
                val fired = runCatching {
                    if (camera != null) camera!!.initiateCapture()
                    else pressShutterWifi()
                }.getOrDefault(false)
                if (!fired) {
                    log("快门指令未被接受")
                    _health.value = "拍摄失败：机身拒绝快门指令"
                    return@launch
                }
                _shotsTaken.value += 1
                val jpeg = runCatching { downloadShot() }
                    .onFailure { log("取图抛错：${it::class.java.simpleName}: ${it.message}") }.getOrNull()
                if (jpeg == null || jpeg.size < 1024) {
                    _transfer.value = "已拍摄，未取回图像"
                    log("快门已发，但未取回图像（索尼有时需要先设存储位置）")
                    return@launch
                }
                val name = "SONY_%04d.jpg".format(System.currentTimeMillis() % 10000)
                val armed = ctx?.let { com.spektralab.android.data.auto.AutoModeStore.isEnabled(it) } == true
                if (armed) {
                    val privateFile = ctx?.let { CameraImportStore.savePrivate(it, name, jpeg) }
                    if (privateFile != null) {
                        _savedTotal.value += 1
                        _transfer.value = "已暂存原图：$name"
                        log("JPG 私有暂存：${privateFile.name}")
                    } else {
                        _transfer.value = "已拍摄，入库失败"
                    }
                    return@launch
                }
                val item = ctx?.let { CameraImportStore.save(it, name, jpeg) }
                if (item != null && autoTransfer()) {
                    _savedTotal.value += 1
                    _transfer.value = "已回传 ${(jpeg.size / 1024)}KB"
                    log("回传 ${item.fileName} ${item.sizeText}")
                } else {
                    _transfer.value = "已拍摄，入库失败"
                    log("图像已取得但未能写入相册")
                }
            } catch (e: Exception) {
                log("拍摄异常：${e.message}")
            } finally {
                _busy.value = false
                runCatching { refreshProps() }
            }
        }
    }

    private fun pressShutterWifi(): Boolean {
        val client = wifi ?: return false
        val half = SonyPropCode.SHUTTER_HALF_RELEASE
        val full = SonyPropCode.SHUTTER_RELEASE
        val a = client.pressButton(half, 2)
        Thread.sleep(400)
        val b = client.pressButton(full, 2)
        Thread.sleep(220)
        client.pressButton(full, 1)
        client.pressButton(half, 1)
        return a || b
    }

    private fun downloadShot(): ByteArray? {
        camera?.let { cam ->
            val data = cam.downloadQueuedPhoto(12_000)
            if (data != null) return data
            return cam.getLiveViewFrame() // 明确不回退：宁可返回 null 也不要拿取景帧当照片
                ?.let { null }
        }
        val client = wifi ?: return null
        // 无线：先等 0x4002 ObjectAdded，退不到事件就轮询 0xD215。
        val deadline = System.currentTimeMillis() + 12_000
        while (System.currentTimeMillis() < deadline) {
            val ev = client.pollEvent(300)
            if (ev != null && ev.first == EVENT_OBJECT_ADDED) {
                val handle = ev.second.firstOrNull() ?: continue
                return runCatching { client.getObject(handle) }.getOrNull()
            }
        }
        val blob = client.readAllProps()?.second ?: return null
        val list = SonyDpdBlob.parse(blob)
        val pending = list.firstOrNull { it.code == SonyPropCode.OBJECT_IN_MEMORY && (it.currentRaw ?: 0) != 0L }
            ?: return null
        log("事件未至，按 0xD215 判定有新片（${pending.currentText}）")
        return runCatching { client.getObject(SonyPtpIpClient.PHOTO_HANDLE) }.getOrNull()
    }

    /**
     * RAW 探测：**只记录事实，不进界面当已支持**。
     *
     * 索尼 PC 遥控默认只保证 JPEG，ARW 走哪个对象句柄必须真机抓包才能定，
     * 所以这里探一次就把观察结果原样写进状态流，界面上如实显示「未取得 / 取得 N KB + 头四字节」。
     */
    private val _rawProbe = MutableStateFlow<String?>(null)
    val rawProbe: StateFlow<String?> = _rawProbe

    fun captureRawProbe() {
        _rawProbe.value = "探测中…"
        scope.launch {
            val handle = SonyPtpIpClient.PHOTO_HANDLE
            val bytes = runCatching { wifi?.getObject(handle) ?: camera?.getObject(handle) }
                .onFailure { log("ARW 探测抛错：${it::class.java.simpleName}: ${it.message}") }.getOrNull()
            _rawProbe.value = if (bytes == null || bytes.size < 4096) {
                "未取得 ARW：句柄 0xFFFFC001 无响应或过小"
            } else {
                val head = bytes.take(4).joinToString(" ") { "%02X".format(it) }
                "取得 ${bytes.size / 1024}KB，头四字节 $head"
            }
            log("原片探测：${_rawProbe.value}")
        }
    }

    // ───────────────────────── 相机图库 ─────────────────────────

    /**
     * 列机身文件。**USB 走上游的对象句柄快照；无线走标准 0x1004/0x1008/0x1009。**
     * 列不出来的时候如实报「读不到」，不显示空列表骗界面。
     */
    fun loadFiles() {
        if (!_connected.value || _loadingFiles.value) return
        _loadingFiles.value = true
        scope.launch {
            val items = runCatching {
                if (camera != null) listFilesUsb() else listFilesWifi()
            }.getOrDefault(emptyList())
            _files.value = items
            _loadingFiles.value = false
            log("机身文件 ${items.size} 项")
            if (items.isEmpty()) _health.value = "已连接，但未读到机身文件"
        }
    }

    private suspend fun listFilesUsb(): List<FileItem> {
        val cam = camera ?: return emptyList()
        val snap = cam.snapshotObjectHandles() ?: return emptyList()
        val handles = snap.second.toList().take(60)
        return handles.mapIndexed { i, h ->
            FileItem("u$h", "DSC_%04d".format(i + 1), "—", "相机", null, "句柄 0x%08X".format(h))
        }
    }

    private suspend fun listFilesWifi(): List<FileItem> {
        val client = wifi ?: return emptyList()
        val storage = runCatching { client.request(PtpStandardOp.GET_STORAGE_IDS).response.parameters }
            .getOrNull() ?: return emptyList()
        val out = ArrayList<FileItem>()
        for (sid in storage.take(2)) {
            val r = runCatching { client.request(PtpStandardOp.GET_OBJECT_HANDLES, intArrayOf(sid, 0xFFFF0000.toInt(), 0)) }
                .getOrNull() ?: continue
            val handles = r.response.parameters.drop(1).filter { it != 0 }.take(60)
            handles.forEachIndexed { i, h ->
                out += FileItem("w$h", "IMG_%04d".format(i + 1), "—", "存储 $sid", null, "句柄 0x%08X".format(h))
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    fun pullFiles(ids: List<String>) {
        if (ids.isEmpty() || !_connected.value) return
        scope.launch {
            var ok = 0
            ids.forEach { id ->
                if (!isActive) return@forEach // 协程已取消就别再占命令口
                val handle = id.substring(1).toIntOrNull() ?: return@forEach
                val bytes = runCatching {
                    camera?.getObject(handle) ?: wifi?.getObject(handle)
                }.getOrNull()
                if (bytes != null && bytes.size > 1024) {
                    val name = "SONY_%08X.jpg".format(handle)
                    val armed = ctx?.let { com.spektralab.android.data.auto.AutoModeStore.isEnabled(it) } == true
                    if (armed) {
                        val privateFile = ctx?.let { CameraImportStore.savePrivate(it, name, bytes) }
                        if (privateFile != null) {
                            ok++
                            _savedTotal.value += 1
                            _downloaded.value = _downloaded.value + id
                        }
                        return@forEach
                    }
                    val item = ctx?.let { CameraImportStore.save(it, name, bytes) }
                    if (item != null) {
                        ok++
                        _savedTotal.value += 1
                        _downloaded.value = _downloaded.value + id
                    }
                }
            }
            _transfer.value = "取回 $ok/${ids.size}"
            log("图库取回 $ok/${ids.size}")
        }
    }

    private val _downloaded = MutableStateFlow<Set<String>>(emptySet())
    val downloadedIds: StateFlow<Set<String>> = _downloaded
}

/** PTP 事件码 ObjectAdded：标准码，两通道同值。 */
private const val EVENT_OBJECT_ADDED = 0x4002
