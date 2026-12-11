/*
 * 本仓自写文件（非移植）。尼康 USB（PTP over USB）会话引擎。
 *
 * 为什么要重写：旧的 UsbPtpClient 一进 connectDevice() 就先 disconnect()，而 disconnect() 把
 * releaseInterface/close 扔进另一个协程异步执行，新连接经常在「刚建立、又被上一轮清理协程关掉」
 * 之间翻车——第一次点连接永远卡在「连接中」，第二次点变成断开，第三次才连上。参数、回传、读卡
 * 也完全没接。
 *
 * 现在改为复用本仓已有的通用 PTP 栈（ptp/PtpProtocol.kt + ptp/AndroidUsbPtpTransport.kt，
 * 佳能 C 档与索尼 S 档都在用同一套容器编解码与 USB 传输），会话、事务号、数据相/响应相的
 * 拼装全部交给 PtpSession，尼康侧只补厂商操作码与业务编排：
 *
 *   - 参数：GetDevicePropDesc 0x1014 / GetDevicePropValue 0x1015 / SetDevicePropValue 0x1016
 *   - 图库：GetStorageIDs 0x1004 → GetObjectHandles 0x1007 → GetObjectInfo 0x1008
 *     → GetThumb 0x100A / GetObject 0x1009
 *   - 回传：连上时给机身现存对象拍一份基线，之后定期比对句柄集合，多出来的就是新拍的照片，
 *     按开关自动取回（连拍排队则只记句柄，等「回传本组」）
 *   - 遥控：DeviceReady 0x90C0、AF 释放 0x9207、取景 0x9201/0x9203/0x9202、触摸对焦 0x9206
 *
 * 本次真机反馈后补的三件事（都是「非重启相机不可」这类要命问题的根）：
 *   1. 会话号进程内递增、绝不复用，并且每次失败/收尾都先把 CloseSession 发出去——尼康不会因为
 *      拔线自己关会话，旧会话残留时新会话能开但之后所有属性读写全废；失败的尝试还必须把已抢占的
 *      USB 接口还回去，否则同一台相机上挂着三个抢占者；
 *   2. 取景的启动与停止只由一支常驻协程负责，绝不在帧流中间从别的协程插 0x9202；
 *   3. 任何一次「管线里多出包」的协议错只算一次污染，下一条命令前先重开会话自愈，
 *      不再一路烂到必须给相机断电。
 */
package com.spektralab.android.data.tether.nikon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import com.spektralab.android.data.tether.ptp.AndroidUsbPtpTransport
import com.spektralab.android.data.tether.ptp.DEFAULT_PTP_METADATA_BYTES
import com.spektralab.android.data.tether.ptp.PtpCodec
import com.spektralab.android.data.tether.ptp.PtpContainerType
import com.spektralab.android.data.tether.ptp.PtpDataType
import com.spektralab.android.data.tether.ptp.PtpDeviceInfo
import com.spektralab.android.data.tether.ptp.PtpDevicePropertyDescriptor
import com.spektralab.android.data.tether.ptp.PtpOperationCode
import com.spektralab.android.data.tether.ptp.PtpPropertyForm
import com.spektralab.android.data.tether.ptp.PtpProtocolException
import com.spektralab.android.data.tether.ptp.PtpPropertyValue
import com.spektralab.android.data.tether.ptp.PtpResponseCode
import com.spektralab.android.data.tether.ptp.PtpResponseException
import com.spektralab.android.data.tether.ptp.PtpSession
import com.spektralab.android.data.tether.ptp.PtpTransport
import com.spektralab.android.data.tether.ptp.UsbCameraTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class NikonUsbTether(context: Context, private val events: Events) {

    interface Events {
        fun onLog(message: String)
        fun onConnected(label: String)
        fun onDisconnected(reason: String)
        /** 取景到底有没有在出帧，界面以这里为准，不在按钮里自己猜。 */
        fun onLiveViewActive(active: Boolean)
        fun onLiveViewFrame(bitmap: Bitmap)
        /** 机身多出一个拍摄对象（自动回传与「本次拍摄张数」都靠它）。 */
        fun onPhotoSeen(handle: Int)
        /** 连拍排队里攒下的对象数量变化。 */
        fun onHeldCount(count: Int)
        fun onTransferStatus(text: String)
        /** 取回一张：由上层落盘、入待入暗房队列。 */
        suspend fun onPhotoReady(fileName: String, bytes: ByteArray)
    }

    /** 面板一格的完整信息，NikonTether 再翻成自己的 PanelProp。 */
    data class PropInfo(
        val code: Int,
        val dataType: Int,
        val writable: Boolean,
        val current: Long,
        val options: List<Long>,
        val min: Long,
        val max: Long,
        val step: Long,
    )

    data class WriteOutcome(val accepted: Boolean, val responseCode: Int, val detail: String, val readback: Long)

    /** 快门 / 对焦这类「只有响应相」的操作结果；detail 是真实原因，不再糊成一个 0xffffffff。 */
    data class CommandOutcome(val ok: Boolean, val responseCode: Int, val detail: String)

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var transport: PtpTransport? = null
    @Volatile private var session: PtpSession? = null
    /** 最近一次开出去过的会话号；重开与收尾拿它去补 CloseSession。 */
    @Volatile private var lastSessionId = 0L
    @Volatile private var device: UsbDevice? = null
    @Volatile private var connectedFlag = false
    @Volatile private var deviceLabel = ""
    @Volatile private var storageId = 0L

    /** 管线里读到过不该读的包：下一条命令前必须先自愈。 */
    @Volatile private var poisoned = false

    /** 重活（读参数 / 读卡 / 回传）正在独占命令通道，取景循环要让路。 */
    @Volatile private var heavyOp = false
    /** 界面想要的取景状态。 */
    @Volatile private var liveWanted = false
    /** 真在出帧。 */
    @Volatile private var liveStreaming = false
    /** 取景帧头 Whole Size 解析出的活动传感器整幅像素；0 = 尚未取到有效帧。 */
    @Volatile private var wholeW = 0
    @Volatile private var wholeH = 0
    /** 取景帧头里的 AF 框尺寸（16 位大端，偏移 48/50）：点对焦中心要留出半个框，否则贴边会被机身挪位。 */
    @Volatile private var afFrameW = 0
    @Volatile private var afFrameH = 0
    private var pollJob: Job? = null
    private var liveJob: Job? = null

    /** 点对焦串行闸：同一时刻只放一发点对焦进机身，连发时只保留最后一个触点。 */
    private val focusMutex = Mutex()
    @Volatile private var focusBusy = false
    /** 上一发还在跑期间新来的触点（nx, ny, pixelW, pixelH）；只留最后一个，不叠命令。 */
    private var pendingFocus: FloatArray? = null
    /** 守护 focusBusy ↔ pendingFocus 的配对判定，避开「排空后、放开 busy 前」的触点落单。 */
    private val pendingLock = Any()

    /** 交接会话的临界区：连接、断开、自愈三处都要它，别让两条路径同时改 session。 */
    private val reinit = Mutex()

    /** 已经处理过的对象句柄（连上时的基线 + 之后每轮新增）。 */
    private val seenHandles = java.util.Collections.synchronizedSet(LinkedHashSet<Int>())
    /** 连拍排队：拍了但没取的对象，按拍摄顺序。 */
    private val heldLock = Any()
    private val heldHandles = ArrayDeque<Int>()

    var autoTransferJpeg = true
    var autoTransferRaw = true
    var holdNewPhotos = false

    /** 连上时记基线的对象上限：机身里有几千张也只取最近这些，避免握手就卡住。 */
    private val baselineLimit = 400

    // ---------------------------------------------------------------- 连接 / 断开

    /**
     * 打开 USB PTP 会话：最多三次，每次失败都自己把这一轮占用的东西收拾干净（补 CloseSession +
     * 归还 USB 接口），绝不留着半只接口往下跑。
     */
    suspend fun connect(usbDevice: UsbDevice, timeoutMs: Long = 20_000L): PtpDeviceInfo = withTimeout(timeoutMs) {
        closeInternal(announce = false)
        device = usbDevice
        var lastError: Throwable? = null
        var info: PtpDeviceInfo? = null
        for (attempt in 1..3) {
            try {
                info = openOnce(usbDevice)
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                lastError = t
                events.onLog("USB 会话打开失败（第 $attempt/3 次）：${describe(t)}")
                if (attempt < 3) delay(if (attempt == 1) 500L else 1_200L)
            }
        }
        val ready = info ?: run {
            connectedFlag = false
            throw (lastError ?: IllegalStateException("USB 会话未建立"))
        }
        events.onLog("USB PTP 就绪：${ready.model.ifBlank { deviceLabel }} 固件=${ready.deviceVersion} " +
            "会话号=0x${lastSessionId.toString(16)} 存储=" +
            (if (storageId == 0L) "无" else "0x${storageId.toString(16)}"))
        events.onConnected(deviceLabel)
        startLiveWorker()
        awaitBaseline()
        startPhotoWatch()
        ready
    }

    /** 真正开一次会话。成功才把 transport / session 交接给字段，失败就地全部归还再抛。 */
    private suspend fun openOnce(device: UsbDevice): PtpDeviceInfo = reinit.withLock {
        var handed = false
        var link: PtpTransport? = null
        var id = 0L
        try {
            // 上一轮可能还有个会话挂在机身上（进程被杀、拔线、崩溃都会）：先用旧号把它关掉。
            val stale = lastSessionId
            if (stale != 0L) {
                runCatching {
                    val clean = AndroidUsbPtpTransport.open(appContext, targetOf(device))
                    closeSessionOf(clean, stale)
                    clean.close()
                }
            }
                        link = AndroidUsbPtpTransport.open(appContext, targetOf(device))
            id = SESSION_SEQ.incrementAndGet()
                        var candidate = PtpSession(link!!, sessionId = id)
            // r74 在这里加过一发「正式开会话前先探一发」，r75 撤掉：链路干净时它照样会
            // OpenSession(我们的号) → CloseSession(同一个号) → 再 OpenSession(同一个号)，
            // Z50 对同号的开开关关不应答，首连就卡在那发 10 秒的收包超时上（现场 22:16「一直显示连接中」）。
            // 探测只在真撞到 0x201e 之后做，而且绝不碰我们正式要用的那个会话号。
                        // OpenSession 被机身回 0x201e（SessionAlreadyOpen）= 链路上还挂着一个会话没关。
            // r74/r75 赌的是「0x201e 响应的 Param[0] 里带着机身认的那个号」，现场 23:09 证伪：
            // 探针那发同样只回 0x201e、一个参数都没带，于是只能回退去关我们自己的旧号，关完再开
            // 还是 0x201e，自愈判死、整条 USB 断开。Z50 压根不肯报这个号，所以按 PTP 规范的通配口径来：
            // CloseSession(0) 关的就是「机身当前挂着的那个会话」，不管它叫什么号。
            // 每清一轮就重试一次开会话，最多三轮；第二轮前把 transport 整条推倒重建（重新要接口），
            // 因为号关不干净多半是管线本身错位，继续在坏管线上发号是没用的。
            val info = try {
                candidate.initialize()
            } catch (busy: PtpResponseException) {
                if (busy.responseCode != RC_SESSION_ALREADY_OPEN) {
                    events.onLog("USB 开会话机身回 0x" + Integer.toHexString(busy.responseCode) + "：这次连接放弃")
                    throw busy
                }
                events.onLog("USB 开会话机身回 0x201e：机身挂着会话又不肯报号，按通配 CloseSession(0) 清一遍再重开")
                var opened: PtpDeviceInfo? = null
                var lastError: Throwable = busy
                for (round in 1..3) {
                    clearBodySessions(link!!, id)
                    runCatching { candidate.initialize() }
                        .onSuccess { opened = it }
                        .onFailure { lastError = it }
                    if (opened != null) {
                        if (round > 1) events.onLog("USB 第 $round 轮清完会话才开起来")
                        break
                    }
                    if (round < 3) {
                        events.onLog("USB 会话还没开起来，重建整条链路再清一轮…")
                        runCatching { link?.close() }
                        val rebuilt = AndroidUsbPtpTransport.open(appContext, targetOf(device))
                        link = rebuilt
                        candidate = PtpSession(rebuilt, sessionId = id)
                    }
                }
                opened ?: run {
                    events.onLog("USB 清完残留会话仍然开不起来：${lastError.javaClass.simpleName} ${lastError.message}")
                    throw lastError
                }
            }
            transport = link
            session = candidate
            lastSessionId = id
            connectedFlag = true
            poisoned = false
            // 每次新会话都给点对焦一次机会：旧的「拉黑」是上一台机身/上一轮残留会话的结论，
            // 带到新连接上会让点对焦整段时间静默失效（现场表现就是「点半天没反应」）。
            touchAfBanned = false
            handed = true
            deviceLabel = listOf(info.manufacturer, info.model).filter { it.isNotBlank() }
                .joinToString(" ").ifBlank { device.productName ?: "Nikon" }
            // 尼康要求 OpenSession 之后先发一发 DeviceReady，后续 GetDevicePropDesc 才不会被回 DeviceBusy。
            runCatching { candidate.executeOperation(OP_DEVICE_READY) }
            storageId = runCatching { candidate.storageIds().firstOrNull { it != 0L } ?: 0L }.getOrDefault(0L)
            if (storageId == 0L) events.onLog("机身没有报存储卡（可能没插卡，读卡与回传都会空）")
            info
        } finally {
            if (!handed) {
                runCatching { if (id != 0L && link != null) closeSessionOf(link, id) }
                runCatching { link?.close() }
                transport = null
                session = null
                connectedFlag = false
            }
        }
    }

    fun isConnected(): Boolean = connectedFlag

    fun cameraLabel(): String = deviceLabel

    suspend fun disconnect() = reinit.withLock { closeInternal() }

    private suspend fun closeInternal(announce: Boolean = true) {
        val wasConnected = connectedFlag
        connectedFlag = false
        liveWanted = false
        liveStreaming = false
        // 换机身重连后整幅像素缓存失效，下一轮取景帧重新探。
        wholeW = 0; wholeH = 0; afFrameW = 0; afFrameH = 0
        pollJob?.cancel(); pollJob = null
        liveJob?.cancel(); liveJob = null
        synchronized(heldLock) { heldHandles.clear() }
        seenHandles.clear()
        val s = session
        val t = transport
        session = null
        transport = null
        poisoned = false
        storageId = 0L
        if (s != null) {
            // 先 CloseSession 再放接口；卡住最多等 3 秒，之后照样硬关。
            runCatching { withTimeoutOrNull(3_000) { s.shutdown() } }
        }
        runCatching { t?.close() }
        if (announce && wasConnected) events.onDisconnected("已主动断开")
    }

    /**
     * 对管线补一发 CloseSession 并把回到的容器读到 response 为止。PtpSession 里的会话号是私有状态，
     * 这里只用最底层的收发，不动移植文件。
     */
    private suspend fun closeSessionOf(link: PtpTransport, id: Long): Int {
        val tx = (System.currentTimeMillis() and 0x3FFF_FFFFL) + 1L
        link.send(PtpCodec.command(PtpOperationCode.CLOSE_SESSION, tx, listOf(id)))
        var dropped = 0
        repeat(2) {
            val container = link.receive(DEFAULT_PTP_METADATA_BYTES)
            dropped++
            if (container.type == PtpContainerType.RESPONSE) return dropped
        }
        return dropped
    }

    /**
     * 自愈：管线被一次错乱的收发搞脏以后，与其让后面每一条命令都报错，不如关掉旧会话换个新号重开。
     * 用户遇到的「关掉取景后什么都读不出来、断开也连不回来，只能重启相机」走的就是这里。
     */
    private suspend fun selfHeal(): Boolean {
        val d = device ?: return false
        events.onLog("USB 链路里有错位的包，正在重开会话自愈…")
        val old = transport
        val oldId = lastSessionId
        session = null
        transport = null
        connectedFlag = false
        runCatching { withTimeoutOrNull(2_500) { if (old != null && oldId != 0L) closeSessionOf(old, oldId) } }
        runCatching { old?.close() }
        return try {
            openOnce(d)
            events.onLog("会话已自愈（新会话号 0x${lastSessionId.toString(16)}）")
            // 自愈期间取景常驻协程可能已经退出：想要取景就把它重新拉起来，别留黑预览。
            if (liveWanted) startLiveWorker()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled        } catch (t: Throwable) {
            // bulk write failed / bulkTransfer 这类是传输层被机身甩了：光重开会话救不回来，
            // 但整条链路隔一秒多再重开一次通常能活（现场 22:38 触摸对焦之后就是这么死的）。
            val transportDead = describe(t).contains("bulk write failed") || describe(t).contains("bulkTransfer")
            if (transportDead) {
                events.onLog("USB 自愈写不进（${describe(t)}），等 1.2 秒整条链路再重开一次…")
                delay(1_200)
                try {
                    openOnce(d)
                    events.onLog("会话已自愈（整条链路重开，新会话号 0x${lastSessionId.toString(16)}）")
                    if (liveWanted) startLiveWorker()
                    return true
                } catch (again: CancellationException) {
                    throw again
                } catch (again: Throwable) {
                    events.onLog("自愈失败（第二次仍然写不进）：${describe(again)}")
                    events.onDisconnected("USB 链路异常：${describe(again)}")
                    return false
                }
            }
            events.onLog("自愈失败：${describe(t)}")
            events.onDisconnected("USB 链路异常：${describe(t)}")
            false
        }
    }

    // ---------------------------------------------------------------- 命令通道

    /**
     * 所有会话操作统一走这里：让取景让路、失败如实报原因；读到不该读的容器只标一次污染，
     * 下一条命令前先自愈重开会话。
     */
    private suspend fun <T> call(label: String, block: suspend (PtpSession) -> T): Result<T> {
        if (!connectedFlag) return Result.failure(IllegalStateException("USB 会话未建立"))
        if (poisoned && !selfHeal()) return Result.failure(IllegalStateException("自愈没有成功"))
        val s = session ?: return Result.failure(IllegalStateException("USB 会话已释放"))
        heavyOp = true
        val outcome = try {
            runCatching { block(s) }
        } finally {
            heavyOp = false
        }
        outcome.onFailure { t ->
            events.onLog("$label 失败：${describe(t)}")
            if (t is PtpResponseException && t.responseCode == PtpResponseCode.INVALID_STORAGE_ID) {
                storageId = 0L
                events.onLog("存储号已失效，下一次会重新问机身要")
            }
            if (t is PtpProtocolException) {
                // 被机身拒掉的命令（典型是触摸对焦回 0x2006）常常只是没发数据相，管线里剩下的是
                // 这一条自己的回包。先把多出来的包吃掉：能吃干净就还算不上污染，不必重开会话，
                // 更不能把整条链路判死——现场「点一下触摸对焦就全线断线」就是从这儿滚出去的。
                val cleaned = runCatching { transport?.drainUntilResponse() }.getOrNull()
                if (cleaned != null) {
                    events.onLog("USB ${label}：已清掉管线上多出来的 $cleaned 个包，链路继续用")
                } else {
                    poisoned = true
                    events.onLog("管线里有多出来的包，下一条命令会先自愈重开会话")
                }
            }
        }
        return outcome
    }

    private suspend fun command(label: String, code: Int, params: List<Long> = emptyList()): CommandOutcome =
        call<Unit>(label) { it.executeOperation(code, params) }.fold(
            onSuccess = { CommandOutcome(true, PtpResponseCode.OK, "") },
            onFailure = { t ->
                val rc = (t as? PtpResponseException)?.responseCode ?: NO_RESPONSE
                CommandOutcome(false, rc, describe(t))
            },
        )

    // ---------------------------------------------------------------- 参数

    /** 面板四格：描述读不到时退回按已知宽度读当前值，绝不因为一个码不支持就整块空着。 */
    suspend fun readPanel(codes: List<Int>): Map<Int, PropInfo> =
        call("读取拍摄参数") { s ->
            val out = LinkedHashMap<Int, PropInfo>()
            for (code in codes) {
                                delay(40)
                val desc = runCatching { s.devicePropertyDescriptor(code) }.getOrNull()
                if (desc != null) {
                    out[code] = desc.toPropInfo()
                    continue
                }
                val type = fallbackType(code)
                val value = runCatching { s.devicePropertyValue(code, PtpDataType(type)) }.getOrNull()
                if (value != null) {
                    out[code] = PropInfo(
                        code = code,
                        dataType = type,
                        writable = code in WRITABLE_CODES,
                        current = value.asLong() ?: 0L,
                        options = emptyList(),
                        min = 0L, max = 0L, step = 0L,
                    )
                }
            }
            out
        }.getOrElse { emptyMap() }

    /** 机身拨盘一转，手机跟着改：只读当前值，不重读描述。 */
    suspend fun readValues(codes: Map<Int, Int>): Map<Int, Long> =
        call("同步拍摄参数") { s ->
            val out = LinkedHashMap<Int, Long>()
            for ((code, type) in codes) {
                val dt = runCatching { PtpDataType(type) }.getOrNull() ?: continue
                val value = runCatching { s.devicePropertyValue(code, dt) }.getOrNull() ?: continue
                value.asLong()?.let { out[code] = it }
            }
            out
        }.getOrElse { emptyMap() }

    /** 写一格参数；0x2001 成功，其余把响应码与真实原因一起交回上层写日志。 */
    suspend fun writeProp(code: Int, dataType: Int, raw: Long): WriteOutcome {
        val dt = runCatching { PtpDataType(dataType) }.getOrNull() ?: PtpDataType(fallbackType(code))
        val value: PtpPropertyValue = when (dt.elementCode) {
            PtpDataType.INT8, PtpDataType.INT16, PtpDataType.INT32, PtpDataType.INT64 ->
                PtpPropertyValue.Signed(raw)
            else -> {
                val unsigned = if (raw < 0L) raw and 0xFFFF_FFFFL else raw
                PtpPropertyValue.Unsigned(unsigned.toULong())
            }
        }
        return call("写入拍摄参数 0x${code.toString(16)}") { s ->
            s.setDevicePropertyValue(code, dt, value)
            val back = runCatching { s.devicePropertyValue(code, dt).asLong() }.getOrNull()
            WriteOutcome(true, PtpResponseCode.OK, "", back ?: Long.MIN_VALUE)
        }.fold(
            onSuccess = { it },
            onFailure = { t ->
                WriteOutcome(false, (t as? PtpResponseException)?.responseCode ?: NO_RESPONSE, describe(t), Long.MIN_VALUE)
            },
        )
    }

    private fun PtpDevicePropertyDescriptor.toPropInfo(): PropInfo {
        val options = when (val f = form) {
            is PtpPropertyForm.Enumeration -> f.values.mapNotNull { it.asLong() }
            else -> emptyList()
        }
        val range = form as? PtpPropertyForm.Range
        return PropInfo(
            code = code,
            dataType = dataType.code,
            writable = writable,
            current = currentValue.asLong() ?: 0L,
            options = options,
            min = range?.minimum?.asLong() ?: 0L,
            max = range?.maximum?.asLong() ?: 0L,
            step = range?.step?.asLong() ?: 0L,
        )
    }

    // ---------------------------------------------------------------- 图库 / 回传

    /** 枚举机身存储卡上的画面（最新在前），只取最近 [limit] 个对象。 */
    suspend fun listFiles(limit: Int = 120): List<CameraStorageFile> =
        call("读取相机图库") { s ->
            val sid = ensureStorage(s)
            if (sid == 0L) return@call emptyList()
            val handles = s.objectHandles(sid).takeLast(limit)
            val out = ArrayList<CameraStorageFile>(handles.size)
            val emitted = HashSet<Int>()
            for (handle in handles.asReversed()) {
                val info = runCatching { s.objectInfo(handle) }.getOrNull() ?: continue
                // 部分机身把 DCIM 里的日期目录当成关联对象（0x3001）返回，根下只有一个「文件夹」：
                // 不递归下去就一张也读不出来（无线侧 R33 踩过同一个坑）。
                if (info.objectFormat == 0x3001) {
                    for (f in collectFromAssociation(s, sid, handle.toInt(), depth = 0)) {
                        if (emitted.add(f.handle)) out += f
                    }
                    continue
                }
                val name = info.filename
                if (!looksLikeImage(name, info.objectFormat)) continue
                if (!emitted.add(handle.toInt())) continue
                out += CameraStorageFile(
                    handle = handle.toInt(),
                    fileName = name,
                    sizeBytes = info.sizeBytes,
                    dateModified = parsePtpDate(info.modificationDate),
                    isRaw = isRawName(name),
                )
            }
            out
        }.getOrElse { emptyList() }

    /** 关联对象（目录）递归：最多下钻三层、单层两百个，防止机身回环把手机拖死。 */
    private suspend fun collectFromAssociation(s: PtpSession, sid: Long, handle: Int, depth: Int): List<CameraStorageFile> {
        if (depth > 3) return emptyList()
        val children = runCatching { s.objectHandles(sid, objectFormat = 0, associationHandle = handle.toLong()) }
            .getOrDefault(emptyList())
        val out = ArrayList<CameraStorageFile>(children.size)
        for (child in children.take(200)) {
            val info = runCatching { s.objectInfo(child) }.getOrNull() ?: continue
            if (info.objectFormat == 0x3001) {
                out += collectFromAssociation(s, sid, child.toInt(), depth + 1)
                continue
            }
            if (!looksLikeImage(info.filename, info.objectFormat)) continue
            out += CameraStorageFile(
                handle = child.toInt(),
                fileName = info.filename,
                sizeBytes = info.sizeBytes,
                dateModified = parsePtpDate(info.modificationDate),
                isRaw = isRawName(info.filename),
            )
        }
        return out
    }

    /** 列表里的缩略图：RAW 机身常不给，读不到返回 null，界面继续显示 JPG/RAW 占位。 */
    suspend fun thumbnail(handle: Int): ByteArray? =
        call("读取预览 $handle") { s ->
            runCatching { s.objectThumbnail(handle.toLong()) }.getOrNull()?.takeIf { it.isNotEmpty() }
        }.getOrNull()

    /** 取回一个对象（JPG 或 NEF 不限），失败返回 null。 */
    suspend fun download(handle: Int): ByteArray? =
        call("取回对象 $handle") { s ->
            runCatching {
                val out = ByteArrayOutputStream(1 shl 20)
                s.downloadObject(handle.toLong(), out)
                out.toByteArray()
            }.getOrNull()
        }.getOrNull()

    /** 连拍排队：把攒下的对象一次性取回，返回成功张数。 */
    suspend fun flushHeld(): Int {
        val pending = synchronized(heldLock) {
            val list = heldHandles.toList()
            heldHandles.clear()
            list
        }
        if (pending.isEmpty()) return 0
        events.onHeldCount(0)
        var saved = 0
        for ((index, handle) in pending.withIndex()) {
            events.onTransferStatus("正在回传本组 ${index + 1}/${pending.size}")
            val name = fileNameOf(handle) ?: "IMG_$handle.jpg"
            val bytes = download(handle) ?: continue
            if (bytes.isEmpty()) continue
            events.onPhotoReady(name, bytes)
            saved++
        }
        return saved
    }

    fun heldCount(): Int = synchronized(heldLock) { heldHandles.size }

    fun clearHeld() {
        synchronized(heldLock) { heldHandles.clear() }
        events.onHeldCount(0)
    }

    // ---------------------------------------------------------------- 遥控 / 取景

    /**
     * 按快门。取景在跑时先把帧停下来再发 0x9207：尼康在帧流中间收释放命令常回 0x2019，
     * 而且会把响应相留在管线上，之后每一条命令都错。发完自动把取景接回去。
     */
    suspend fun capture(): CommandOutcome {
        val resume = liveWanted
        if (resume) {
            liveWanted = false
            var waited = 0
            while (liveStreaming && waited < 40) { delay(100); waited++ }
        }
        // 尼康 AF 释放 0x9207 第一参数「按下并释放」的原话是有符号 -1，但 PTP 参数一律按无符号
        // 32 位编码（PtpProtocol 里 putU32 直接 require 0..0xFFFFFFFF），写 -1 会在打包阶段就抛
        // "Value -1 does not fit in an unsigned 32-bit field."——现场那句快门报错就是这个，
        // 根本没到机身。补码等价写法：0xFFFFFFFF。
        val outcome = command("USB 快门", OP_AF_CAPTURE, listOf(AF_RELEASE_ALL, 0L))
        if (resume) liveWanted = true
        return outcome
    }

    /**
     * 屏幕点对焦。真机取证（22:52，PLJ110 + Z50）：这台机身认 0x9205 像素坐标，单发、300ms 间隔
     * 都回 0x2001；崩在 150ms 连发——上一发 AF 驱动刚回 2ms，下一发命令就进去，机身回
     * 0x2019 DeviceBusy。旧逻辑把忙态当「写法不认」继续扫候选，残余包清不掉就拉黑、自愈、
     * 取景关掉起不回来。这一版收口为：
     *   1. 整段点对焦走 focusMutex 串行，连发只保留最后一个触点，不把第二发命令叠进机身；
     *   2. 0x2019 单独按忙态：退避后同一触点重试一次，不换 opcode、不标污染、不拉黑；
     *   3. 只有硬不支持码才继续扫候选；传输层坏 / 无响应直接收手；
     *   4. 一发成功后留 settle 间隔再放开闸口，下一发不贴着上一发的 AF 驱动进去。
     */
    suspend fun touchFocus(normX: Float, normY: Float, pixelW: Int = 0, pixelH: Int = 0): CommandOutcome {
        if (touchAfBanned)
            return CommandOutcome(false, NO_RESPONSE, "这台机身的 USB 不认屏幕点对焦，已停用（再发会被机身甩掉整条链路）")
        if (!liveWanted && !liveStreaming)
            return CommandOutcome(false, NO_RESPONSE, "取景没开着：机身只在取景中认这条命令")
        val fx = normX.coerceIn(0f, 1f)
        val fy = normY.coerceIn(0f, 1f)
        val coords = floatArrayOf(fx, fy, pixelW.toFloat(), pixelH.toFloat())
        // 判定忙态与写排队触点必须同锁，否则触点可能落在「已排空、未放开 busy」的窗口里。
        val enqueued = synchronized(pendingLock) {
            if (focusBusy) {
                pendingFocus = coords
                true
            } else false
        }
        if (enqueued) {
            events.onLog("USB 点对焦：上一发未完成，连点已合并为最后触点")
            return CommandOutcome(true, PtpResponseCode.OK, "已合并到最后触点")
        }
        return focusMutex.withLock {
            focusBusy = true
            try {
                var current = coords
                var last = CommandOutcome(false, NO_RESPONSE, "没有可发的写法")
                do {
                    last = runTouchFocusOnce(current[0], current[1], current[2].toInt(), current[3].toInt())
                    val next = synchronized(pendingLock) { val n = pendingFocus; pendingFocus = null; n }
                    if (next != null && alive()) {
                        events.onLog("USB 点对焦：补处理排队的最后触点")
                        delay(FOCUS_SETTLE_MS)
                        current = next
                    }
                } while (next != null && alive())
                last
            } finally {
                focusBusy = false
                // 兜底：若触点在排空窗口瞬间写入，这里同锁捞回并补派，不拖到下次点击。
                val leftover = synchronized(pendingLock) { val n = pendingFocus; pendingFocus = null; n }
                if (leftover != null) {
                    scope.launch {
                        runCatching { touchFocus(leftover[0], leftover[1], leftover[2].toInt(), leftover[3].toInt()) }
                    }
                }
            }
        }
    }

    /** 单次点对焦：先把触点换算进 whole 空间并留出半个 AF 框，再发 0x9205；只有硬不支持才换 0x9206 同一坐标。 */
    private suspend fun runTouchFocusOnce(fx: Float, fy: Float, pixelW: Int, pixelH: Int): CommandOutcome {
        // whole 空间才是 0x9205 的口径（见 probeWholeSize）。AF 框有一半宽高，中心点必须内缩，
        // 否则贴边触点会被机身挪到最近的合法格——观感就是「点这儿却对那儿」。
        val spaceW = if (wholeW > 0) wholeW else FALLBACK_SENSOR_W
        val spaceH = if (wholeH > 0) wholeH else FALLBACK_SENSOR_H
        val insetX = if (afFrameW > 0 && afFrameW * 2 < spaceW) afFrameW / 2 else 0
        val insetY = if (afFrameH > 0 && afFrameH * 2 < spaceH) afFrameH / 2 else 0
        val x = (fx * spaceW).toInt().coerceIn(insetX, (spaceW - 1 - insetX).coerceAtLeast(insetX)).toLong()
        val y = (fy * spaceH).toInt().coerceIn(insetY, (spaceH - 1 - insetY).coerceAtLeast(insetY)).toLong()
        val coords = listOf(x, y)
        val attempts = listOf(
            OP_MOVE_AF_AREA to "0x9205 whole=${spaceW}×${spaceH}",
            OP_TOUCH_AF to "0x9206 whole=${spaceW}×${spaceH}",
        )
        events.onLog("USB 点对焦 触点 ${(fx * 100).toInt()}%,${(fy * 100).toInt()}% → ${x},${y}（AF框 ${afFrameW}×${afFrameH}）")
        var last = CommandOutcome(false, NO_RESPONSE, "没有可发的写法")
        var hardRejected = false
        for ((index, trial) in attempts.withIndex()) {
            val outcome = command("USB 触摸对焦 第${index + 1}种", trial.first, coords)
            last = outcome
            events.onLog("USB 触摸对焦 第${index + 1}种 ${trial.second} ${coords.joinToString()} -> 0x" +
                Integer.toHexString(outcome.responseCode))
            if (outcome.ok) {
                driveAfAfterFocus()
                delay(FOCUS_SETTLE_MS)
                return outcome
            }
            // 0x2019 = 机身忙（上一发 AF 还没释放完）。忙不是写法不认：不换候选、不标污染、不拉黑，
            // 退避后用同一条命令同一触点重试一次；仍忙就收手，把忙态如实交回上层。
            if (outcome.responseCode == PtpResponseCode.DEVICE_BUSY) {
                events.onLog("USB 点对焦机身忙（0x2019 DeviceBusy），退避 ${FOCUS_BUSY_BACKOFF_MS}ms 后重试同一触点")
                delay(FOCUS_BUSY_BACKOFF_MS)
                val retry = command("USB 触摸对焦忙态重试", trial.first, coords)
                last = retry
                events.onLog("USB 触摸对焦忙态重试 -> 0x" + Integer.toHexString(retry.responseCode))
                if (retry.ok) {
                    driveAfAfterFocus()
                    delay(FOCUS_SETTLE_MS)
                    return retry
                }
                return last
            }
            // 传输层坏（bulk -1 / endpoint 停摆 / 设备脱离）：再发下一条只会撞自愈、把链路判死，当场收手。
            if (outcome.detail.contains("bulk", true) ||
                outcome.detail.contains("endpoint", true) ||
                outcome.detail.contains("attached", true)) {
                events.onLog("USB 触摸对焦：传输层已坏（${outcome.detail}），剩下的写法不再发")
                return last
            }
            if (outcome.responseCode == NO_RESPONSE) return last
            if (outcome.responseCode in HARD_REJECT_CODES) hardRejected = true
            // 被拒 vendor 命令可能在管线留残余包：当场收，收不干净就停在这一层，别把包留给下一条命令去自愈。
            if (poisoned) {
                val cleaned = withTimeoutOrNull(2_500) {
                    runCatching { transport?.drainUntilResponse(6) }.getOrNull()
                }
                if (cleaned == null) {
                    events.onLog("USB 触摸对焦：管线没收干净，剩下的写法不再试（不能把整条链路拖下去）")
                    return last
                }
                poisoned = false
                events.onLog("USB 触摸对焦：已收掉管线上多出来的包，链路继续用")
            }
        }
        if (!last.ok && hardRejected) {
            events.onLog("USB 触摸对焦：0x9205/0x9206 机身都不认（最后一次 0x" +
                Integer.toHexString(last.responseCode) + "）")
            if (!touchAfBanned) {
                touchAfBanned = true
                events.onLog("USB 点对焦已停用：这台机身不认，点对焦请半按快门或在机身上选对焦点")
            }
        }
        return last
    }

    /** 对焦点定下来之后补一发 AF 驱动；参数口径同无线侧，机身不认就作罢。 */
    private suspend fun driveAfAfterFocus() {
        for ((index, params) in listOf(emptyList<Long>(), listOf(0L), listOf(-1L)).withIndex()) {
            val outcome = command("USB AF 驱动 第${index + 1}种", OP_AF_DRIVE, params)
            events.onLog("USB AF 驱动 第${index + 1}种参数[${params.joinToString()}] -> 0x" +
                Integer.toHexString(outcome.responseCode))
            if (outcome.ok || outcome.responseCode == 0x2005 || outcome.responseCode == 0x200f) return
        }
    }

    /**
     * 0x201e 的自救：机身不肯说它挂着的那个会话叫什么号，就按 PTP 的通配口径关 ——
     * CloseSession(0) 关的就是「当前会话」本身，与号无关；再把我们自己用过的号（本轮正式号、
     * 上一轮旧号）各补一发，别留第二个挂在机身上。
     * 每一发都限 1.5 秒，而且第一发就没等到回包时本轮立刻收手：closeSessionOf 底下是 10 秒级的
     * 收包超时，机身不该答的时候（r74 拿正式号预探，同号开→关→再开，机身不应答）会把首连挂死几十秒。
     */
    private suspend fun clearBodySessions(link: PtpTransport, currentId: Long) {
        for (sid in listOf(0L, currentId, lastSessionId).distinct()) {
            val got = withTimeoutOrNull(1_500) { runCatching { closeSessionOf(link, sid) }.getOrNull() }
            if (got == null) {
                events.onLog("USB 通配关会话 0x" + sid.toString(16) + "：机身 1.5 秒没回话，本轮到此为止")
                return
            }
            events.onLog("USB 通配关会话 0x" + sid.toString(16) + "：机身回了 " + got + " 个容器")
        }
    }


    /** 想要取景：只改意图，真正的 0x9201/0x9202 全由那支常驻协程发，绝不在帧流中间插命令。 */
    fun startLiveView() {
        if (!connectedFlag || liveWanted) return
        liveWanted = true
        startLiveWorker()
    }

    fun stopLiveView() { liveWanted = false }

    fun isLiveViewActive(): Boolean = liveStreaming

    /** 等取景真正停下来（收尾的 0x9202 发完）；读卡与批量回传前拿它让路。 */
    suspend fun awaitLiveViewStopped(timeoutMs: Long = 6_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (liveStreaming && System.currentTimeMillis() < deadline) delay(80)
        return !liveStreaming
    }

    private suspend fun alive(): Boolean = currentCoroutineContext().isActive

    private fun startLiveWorker() {
        if (liveJob?.isActive == true) return
        liveJob = scope.launch { liveLoop() }
    }

    private suspend fun liveLoop() {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        var lvOp = OP_GET_LIVE_VIEW
        var opFails = 0
        while (alive() && connectedFlag) {
            if (!liveWanted || poisoned) { delay(150); continue }
            val s = session
            if (s == null) { delay(400); continue }
            val started = call("启动 USB 取景") { it.executeOperation(OP_START_LIVE_VIEW) }.isSuccess
            if (!started) { delay(1_200); continue }
            liveStreaming = true
            events.onLiveViewActive(true)
            events.onLog("USB 取景已启动")
            var misses = 0
            while (alive() && liveWanted && connectedFlag) {
                // 读卡 / 回传 / 读参数期间取景让路，别把命令通道占满
                if (heavyOp) { delay(90); continue }
                val frame = runCatching { s.executeDataInOperation(lvOp) }
                val rawFrame = frame.getOrNull()
                probeWholeSize(rawFrame)
                val jpeg = rawFrame?.let { extractJpeg(it) }
                if (jpeg == null) {
                    misses++
                    // 取帧连续失败：先换 0x9418 这一套写法再试，别把「这台机身不吃 0x9203」当成相机掉线。
                    // 换过一次还不成就是真没帧（机身睡眠 / 卡在菜单），照旧退出去重开取景。
                    if (++opFails == 6) {
                        val alt = if (lvOp == OP_GET_LIVE_VIEW) OP_GET_LIVE_VIEW_ALT else OP_GET_LIVE_VIEW
                        lvOp = alt
                        events.onLog("取景取帧改用 0x" + Integer.toHexString(alt) + " 再试")
                    }
                    if (misses >= 5) break
                    delay(120); continue
                }
                opFails = 0
                misses = 0
                val bmp = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) }.getOrNull()
                if (bmp != null) events.onLiveViewFrame(bmp)
                delay(20)
            }
            liveStreaming = false
            events.onLiveViewActive(false)
            // 收尾也在这支协程里做：另开协程插 0x9202 正是上一版「关掉取景后整条链路废掉」的入口。
            call("停止 USB 取景") { it.executeOperation(OP_END_LIVE_VIEW) }
            events.onLog("USB 取景已关闭")
            delay(200)
        }
        liveStreaming = false
        events.onLiveViewActive(false)
    }

    // ---------------------------------------------------------------- 新照片看门狗

    /**
     * 连上后先把机身现存对象记成基线，**必须等它做完再开看门狗**：
     * 否则第一轮比对会把整张卡都当成「新照片」一次性往手机里拉。
     */
    private suspend fun awaitBaseline() {
        val handles = call("记录机身基线") { s ->
            val sid = ensureStorage(s)
            if (sid == 0L) emptyList() else s.objectHandles(sid).takeLast(baselineLimit)
        }.getOrElse { emptyList() }
        if (handles.isEmpty()) return
        synchronized(seenHandles) {
            seenHandles.clear()
            seenHandles.addAll(handles.map { it.toInt() })
        }
        events.onLog("已记录机身基线：${handles.size} 个对象")
    }

    /**
     * 定期比对句柄集合。用「对象句柄差集」而不是中断事件：一是 Android 侧读中断端点会跟取景抢
     * 同一条链路，二是尼康的 ObjectAdded 事件在部分机身状态下不发。差集对「手机按快门」和
     * 「手按机身快门」一视同仁。取景在跑时放慢到 3 秒一轮，别跟帧抢通道。
     */
    private fun startPhotoWatch() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var misses = 0
            while (isActive && connectedFlag) {
                delay(if (liveStreaming) 3_000 else 2_000)
                if (!connectedFlag) break
                val handles = call("检查机身新照片") { s ->
                    val sid = ensureStorage(s)
                    if (sid == 0L) emptyList() else s.objectHandles(sid)
                }
                if (handles.isFailure) {
                    misses++
                    // 连着三轮问不出东西、又不是管线错位：按链路掉了处理（拔线、机身休眠）。
                    if (misses >= 3 && !poisoned) {
                        connectedFlag = false
                        events.onLog("USB 链路连续 $misses 轮没有回应，按断开处理")
                        events.onDisconnected("USB 链路中断")
                        break
                    }
                    continue
                }
                misses = 0
                val list = handles.getOrDefault(emptyList())
                val fresh = ArrayList<Int>()
                synchronized(seenHandles) {
                    for (h in list) {
                        val i = h.toInt()
                        if (seenHandles.add(i)) fresh += i
                    }
                    // 机身删过照片时把已消失的句柄摘掉，别让集合无限增长
                    if (seenHandles.size > 4_000) {
                        seenHandles.retainAll(list.map { it.toInt() }.toSet())
                    }
                }
                if (fresh.isEmpty()) continue
                handleFresh(fresh.take(20))
            }
        }
    }

    private suspend fun handleFresh(handles: List<Int>) {
        for (handle in handles) {
            events.onPhotoSeen(handle)
            val name = fileNameOf(handle) ?: "IMG_$handle.jpg"
            // 连拍排队按设定口径：**只在取景打开时生效**（liveStreaming 为真）。
            // 取景关着就按普通自动回传走，别把照片闷在机身里（上一版把这个条件去掉了，行为与设置页说明打架）。
            if (holdNewPhotos && liveStreaming) {
                synchronized(heldLock) { heldHandles.addLast(handle) }
                events.onHeldCount(heldCount())
                continue
            }
            if (holdNewPhotos && !liveStreaming) events.onLog("取景没开，本张照常自动取回（连拍排队只在取景打开时生效）")
            val raw = isRawName(name)
            if (raw && !autoTransferRaw) continue
            if (!raw && !autoTransferJpeg) continue
            events.onTransferStatus("正在回传 $name")
            val bytes = download(handle)
            if (bytes == null || bytes.isEmpty()) {
                events.onLog("回传失败：$name")
                continue
            }
            events.onPhotoReady(name, bytes)
        }
    }

    private suspend fun fileNameOf(handle: Int): String? =
        call("读文件名 $handle") { s ->
            runCatching { s.objectInfo(handle.toLong()).filename }.getOrNull()?.takeIf { it.isNotBlank() }
        }.getOrNull()

    // ---------------------------------------------------------------- 底层小工具

    private suspend fun ensureStorage(s: PtpSession): Long {
        val current = storageId
        if (current != 0L) return current
        val found = runCatching { s.storageIds().firstOrNull { it != 0L } }.getOrNull() ?: 0L
        storageId = found
        return found
    }

    private fun targetOf(device: UsbDevice) = UsbCameraTarget(
        vendorId = device.vendorId,
        productId = device.productId,
        deviceName = device.deviceName,
    )

    private fun describe(t: Throwable?): String = when (t) {
        is PtpResponseException -> "0x${t.responseCode.toString(16)}（${PtpResponseCode.label(t.responseCode)}）"
        is PtpProtocolException -> "管线错位：${t.message}"
        null -> "没有回应"
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun PtpPropertyValue.asLong(): Long? = when (this) {
        is PtpPropertyValue.Signed -> value
        is PtpPropertyValue.Unsigned -> if (value > Long.MAX_VALUE.toULong()) null else value.toLong()
        is PtpPropertyValue.Text -> value.toLongOrNull()
        else -> null
    }

    private fun fallbackType(code: Int): Int = when (code) {
        0x500E, 0x5007 -> PtpDataType.UINT16
        0x500D, 0x500F, 0x5010 -> PtpDataType.UINT32
        else -> PtpDataType.UINT16
    }

    private fun looksLikeImage(name: String, format: Int): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in setOf("jpg", "jpeg", "nef", "nrw", "heic", "tif", "tiff")) return true
        return format == 0x3801 || format == 0x381D || format == 0x381E
    }

    private fun isRawName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "nef" || ext == "nrw"
    }

    private fun parsePtpDate(text: String): Long {
        if (text.isBlank()) return 0L
        return runCatching {
            SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).parse(text)?.time ?: 0L
        }.getOrDefault(0L)
    }

    /**
     * 从取景帧前导头解析 0x9205 用的坐标空间。
     *
     * 旧实现按「32 位大端、宽在 16、高在 20」读，实际尼康 0x9203 头部是**一串 16 位大端**：
     *   偏移 16/18 = whole（活动取景画面整幅）宽/高
     *   偏移 48/50 = AF 框宽/高
     * 按 32 位读会把宽高拼成一个四千万量级的数，范围检查一律失败 → 永远退回 3984×2240 静态兜底，
     * 于是触点被换算到错误空间，机身照样回 0x2001「成功」，焦点却落在别处（就是那个「点对焦很飘」）。
     * 照相机型的口径：只用 16 位大端读，读不到合法值才退回兜底。只在第一帧解析一次并缓存。
     */
    private fun probeWholeSize(bytes: ByteArray?) {
        if (bytes == null || bytes.size < 52 || wholeW > 0) return
        val jpegStart = if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) 0
        else findMarker(bytes, 0xFF.toByte(), 0xD8.toByte(), 0)
        // 整帧直接就是 JPEG（无前导头）：用兜底传感器尺寸映射。
        if (jpegStart <= 0) {
            wholeW = FALLBACK_SENSOR_W
            wholeH = FALLBACK_SENSOR_H
            events.onLog("取景帧无 Whole Size 头，点对焦按兜底 ${wholeW}×${wholeH} 映射")
            return
        }
        val w = readU16(bytes, 16)
        val h = readU16(bytes, 18)
        if (w in 320..10_000 && h in 240..10_000 && w.toFloat() / h in 1.0f..2.2f) {
            wholeW = w; wholeH = h
            val fw = readU16(bytes, 48)
            val fh = readU16(bytes, 50)
            if (fw in 1..w && fh in 1..h) { afFrameW = fw; afFrameH = fh }
            events.onLog(
                "取景帧几何 whole=${wholeW}×${wholeH} AF框=${afFrameW}×${afFrameH}" +
                    "（点对焦按 16 位大端 16/18 与 48/50 解析）"
            )
            return
        }
        val headHex = bytes.copyOfRange(0, jpegStart.coerceAtMost(56)).joinToString(" ") { "%02x".format(it.toInt() and 0xFF) }
        wholeW = FALLBACK_SENSOR_W
        wholeH = FALLBACK_SENSOR_H
        events.onLog("取景帧头解析不出 Whole Size（头: $headHex），按兜底 ${wholeW}×${wholeH} 映射")
    }

    /** 取景帧头里的 16 位大端无符号整数。 */
    private fun readU16(bytes: ByteArray, offset: Int): Int {
        if (offset + 1 >= bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    /** 取景帧里扒出内嵌 JPEG（尼康 0x9203 一般直接给 JPEG，个别型号前面带 128 字节头）。 */
    private fun extractJpeg(bytes: ByteArray?): ByteArray? {
        if (bytes == null || bytes.size < 4) return null
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            val end = findMarker(bytes, 0xFF.toByte(), 0xD9.toByte(), 2)
            return if (end > 0) bytes.copyOfRange(0, end + 2) else bytes
        }
        val start = findMarker(bytes, 0xFF.toByte(), 0xD8.toByte(), 0)
        if (start < 0) return null
        val end = findMarker(bytes, 0xFF.toByte(), 0xD9.toByte(), start + 2)
        if (end <= start) return null
        return bytes.copyOfRange(start, end + 2)
    }

    private fun findMarker(bytes: ByteArray, b1: Byte, b2: Byte, offset: Int): Int {
        var i = offset.coerceAtLeast(0)
        while (i < bytes.size - 1) {
            if (bytes[i] == b1 && bytes[i + 1] == b2) return i
            i++
        }
        return -1
    }

    private companion object {
        /** 会话号进程内只增不减、绝不复用：迟到的 CloseSession 不会把新会话一起关掉。 */
        private val SESSION_SEQ = AtomicLong(0x1000L)
        /** 根本没有响应相（会话没开、管线被拆、自愈失败）时的占位码，界面必须连带 detail 一起显示。 */
        const val NO_RESPONSE = -1
        const val OP_DEVICE_READY = 0x90C0
        const val OP_AF_CAPTURE = 0x9207
        /** 0x9207 的「按下并释放」= 有符号 -1 的无符号 32 位补码写法。 */
        const val AF_RELEASE_ALL = 0xFFFF_FFFFL
        const val OP_START_LIVE_VIEW = 0x9201
        const val OP_END_LIVE_VIEW = 0x9202
        const val OP_GET_LIVE_VIEW = 0x9203
    /** 取景取帧的另一套写法（0x9418 / 37928）：DeskImage 先试这一发再退 0x9203，Z8/Z9 一系认它。 */
    const val OP_GET_LIVE_VIEW_ALT = 0x9418
        const val OP_TOUCH_AF = 0x9206
        const val OP_MOVE_AF_AREA = 0x9205
        const val OP_AF_DRIVE = 0x90C1
        /** 机身：会话已经开着（自愈重开时正是撞上它）。 */
        // 探残留会话用的号：刻意远离 SESSION_SEQ（从 0x1000 起递增），免得跟正式会话撞同一个号。
        private const val PROBE_SESSION_ID = 0x7FFF_FFFEL

        // 触摸对焦被机身连拒四种写法后置 true：本进程内不再发 0x9205/0x9206（见 touchFocus）。

        @Volatile var touchAfBanned = false

        private const val RC_SESSION_ALREADY_OPEN = 0x201E
        val WRITABLE_CODES = setOf(0x5007, 0x500D, 0x500F, 0x5010)

        /** 一发点对焦 + AF 驱动结束后留给机身的沉降间隔：下一发别贴着上一发进去（现场 2ms 间隔必撞 0x2019）。 */
        private const val FOCUS_SETTLE_MS = 300L
        /** 机身回 DeviceBusy 后的退避时长：同一触点重试一次，不扫候选、不拉黑。 */
        private const val FOCUS_BUSY_BACKOFF_MS = 400L

        /** 帧头取不到 Whole Size 时的兜底：Z50（DX）活动传感器整幅像素。 */
        private const val FALLBACK_SENSOR_W = 3984
        private const val FALLBACK_SENSOR_H = 2240

        /** 硬不支持的响应码：只有这类才换下一种写法扫尾；忙态/传输坏/无响应不算。 */
        private val HARD_REJECT_CODES = setOf(
            PtpResponseCode.GENERAL_ERROR,
            PtpResponseCode.OPERATION_NOT_SUPPORTED,
            0x2006,
            PtpResponseCode.ACCESS_DENIED,
            PtpResponseCode.INVALID_PARAMETER,
            0xa00b,
        )
    }
}
