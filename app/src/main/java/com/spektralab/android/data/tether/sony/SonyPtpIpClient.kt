package com.spektralab.android.data.tether.sony

import android.util.Log
import com.spektralab.android.data.tether.nikon.PtpIpWire
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 索尼 PTP/IP 无线客户端（TCP 15740）。**本仓自写，未复制任何第三方代码。**
 *
 * 协议事实取自 `lehotanhiep/Sony-Multiple-Monitor-App`（提交 `56f0f243ea61918343a43c0f333477b891944e44`，
 * 文件 `SonyPtpIpClient.kt`）。该仓库**根目录没有 LICENSE、GitHub API 的 license 字段为空**，
 * 属「源码公开、版权保留」，所以只取它实机验证过的**码值与时序**，实现自己写：
 *
 * ```
 * 端口 15740；命令口与事件口是两条独立 TCP
 * 容器 = [u32 总长][u32 类型][payload]     —— 与家里 PtpIpWire 同构，复用它、不改它
 * 1 InitCommand / 2 InitCommandAck / 5 InitFail
 * 3 InitEvent   / 4 InitEventAck         —— 事件口用，带命令口的 connectionNumber
 * 6 OperationRequest / 7 OperationResponse / 8 Event
 * 9 StartData / 10 Data / 12 EndData / 11 Cancel
 * 13 Ping → 原样 payload 回 14 Pong（不回，机身过会儿自己断线）
 * InitCommand payload = 16B initiator GUID + UTF-16LE+NUL 发起方名 + u32 0x00010000
 * InitCommandAck payload≥24：u32 connectionNumber @0；responder 名 UTF-16LE 起于 @20
 * OpenSession(0x1002) 用 transactionId=0 发，成功后 tx 从 1 起自增
 * 取景 = GetObject(0xFFFFC002)，一帧约 140KB JPEG（SOI FFD8 起）
 * SDIO 码与 USB 侧同一套：0x9201 / 0x9202 / 0x9205 / 0x9207 / 0x9209
 * ```
 *
 * 尼康/佳能线教训照用：裸 Socket 手写，不引任何第三方 SDK。
 */
class SonyPtpIpClient(
    private val host: String,
    private val port: Int = DEFAULT_PORT,
    private val initiatorName: String = "SpekLabCam",
    private val connectTimeoutMs: Int = 6000,
    private val commandTimeoutMs: Int = 20000,
) {

    companion object {
        const val DEFAULT_PORT = 15740
        // 0xFFFFC002 超出 Int 范围，Kotlin 会推成 Long；PTP 句柄全程按 u32 当 Int 用，
        // 少一次 toInt() 就会把类型一路顶到调用方（本次编译就是这么报的）。
        const val LIVEVIEW_HANDLE: Int = -0x3FFE   // 0xFFFFC002
        const val PHOTO_HANDLE: Int = -0x3FFF      // 0xFFFFC001
        private const val T_INIT_CMD = 1
        private const val T_INIT_ACK = 2
        private const val T_INIT_EVENT = 3
        private const val T_INIT_EVENT_ACK = 4
        private const val T_INIT_FAIL = 5
        private const val T_EVENT = 8
        private const val T_PING = 13

        /** 事件口不允许超时，靠线程阻塞读。 */
        private const val EVENT_SOCKET_TIMEOUT = 0
        private const val PONG = 14

        /** 上游自述：StartData 声明的 u64 size 可能是哨兵值，超过此数就不预分配。 */
        private const val MAX_PREALLOC = 8L * 1024 * 1024
    }

    private val lines = ArrayList<String>()

    /** 界面日志口径与佳能/尼康一致，只留尾部。 */
    fun logTail(limit: Int = 60): List<String> = synchronized(lines) {
        if (lines.size <= limit) lines.toList() else lines.takeLast(limit)
    }

    private fun trace(msg: String) {
        Log.d("SonyPtpIp", msg)
        synchronized(lines) {
            lines += msg
            if (lines.size > 400) lines.subList(0, lines.size - 400).clear()
        }
    }

    private var commandSocket: Socket? = null
    private var eventSocket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var connectionNumber = 0
    private var nextTx = 1
    private val closed = AtomicBoolean(false)
    private val events = ConcurrentLinkedQueue<Pair<Int, IntArray>>()
    private var readerThread: Thread? = null

    val isOpen: Boolean get() = commandSocket != null && !closed.get()

    private fun utf16z(text: String): ByteArray {
        val buf = ByteBuffer.allocate(text.length * 2 + 2).order(ByteOrder.LITTLE_ENDIAN)
        text.forEach { buf.putShort(it.code.toShort()) }
        buf.putShort(0)
        return buf.array()
    }

    /** 索尼只要求 GUID 唯一，不对应任何注册表。 */
    private fun initiatorGuid(): ByteArray {
        val u = UUID.randomUUID()
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()
    }

    private fun decodeUtf16(packet: ByteArray, from: Int): String {
        if (packet.size <= from) return ""
        val b = PtpIpWire.le(packet)
        val chars = CharArray((packet.size - from) / 2) { b.getShort(from + it * 2).toInt().toChar() }
        return String(chars).trim { it <= ' ' }
    }

    private fun connectSocket(timeoutMs: Int): Socket {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.tcpNoDelay = true
        return s
    }

    /**
     * 两条连接 + 索尼特有的 Init 握手。
     *
     * 事件口**必须**在命令口握手成功之后建（InitEvent 要带命令口返回的 connectionNumber），
     * 顺序颠倒机身直接拒绝——这是这套时序里唯一有硬因果的一步。
     */
    @Throws(IOException::class)
    fun open() {
        if (isOpen) return
        val cmd = connectSocket(connectTimeoutMs)
        cmd.soTimeout = commandTimeoutMs
        val name = utf16z(initiatorName)
        val payload = ByteBuffer.allocate(name.size + 20).order(ByteOrder.LITTLE_ENDIAN)
            .put(initiatorGuid()).put(name).putInt(0x00010000).array()
        cmd.getOutputStream().write(PtpIpWire.packet(T_INIT_CMD, payload))
        cmd.getOutputStream().flush()
        val ack = PtpIpWire.read(cmd.getInputStream(), {}, { _, _ -> })
        when (PtpIpWire.type(ack)) {
            T_INIT_ACK -> {
                if (ack.size - 8 < 24) throw IOException("InitCommandAck 过短：${ack.size}")
                connectionNumber = PtpIpWire.le(ack).getInt(8)
                trace("InitAck conn=$connectionNumber responder=${decodeUtf16(ack, 28)}")
            }

            T_INIT_FAIL -> throw IOException(
                "机身拒绝无线会话（InitFail）。通常是相机未开启「智能手机连接 / 遥控拍摄」，" +
                    "或已被电脑、另一台手机占用。"
            )

            else -> throw IOException("Init 回包类型异常：${PtpIpWire.type(ack)}")
        }
        commandSocket = cmd
        input = cmd.getInputStream()
        output = cmd.getOutputStream()
        startEventChannel()
    }

    private fun startEventChannel() {
        val ev = connectSocket(connectTimeoutMs)
        ev.soTimeout = EVENT_SOCKET_TIMEOUT
        val body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(connectionNumber).array()
        ev.getOutputStream().write(PtpIpWire.packet(T_INIT_EVENT, body))
        ev.getOutputStream().flush()
        val stream = ev.getInputStream()
        var ready = false
        var guard = 0
        while (!ready && guard++ < 8) {
            val p = PtpIpWire.read(stream, {}, { _, _ -> })
            when (PtpIpWire.type(p)) {
                T_INIT_EVENT_ACK -> {
                    ready = true
                    trace("InitEventAck 事件通道就绪")
                }

                T_PING -> {
                    ev.getOutputStream().write(PtpIpWire.packet(PONG, p.copyOfRange(8, p.size)))
                    ev.getOutputStream().flush()
                }

                else -> trace("InitEvent 阶段忽略类型 ${PtpIpWire.type(p)}")
            }
        }
        if (!ready) {
            runCatching { ev.close() }
            throw IOException("事件通道未建立：命令口已连上但机身不接受 PTP/IP 事件通道，一般是遥控权限没开")
        }
        eventSocket = ev
        readerThread = thread(isDaemon = true, name = "sony-ptpip-event") {
            while (!closed.get()) {
                val p = runCatching { PtpIpWire.read(stream, {}, { _, _ -> }) }.getOrNull() ?: break
                when (PtpIpWire.type(p)) {
                    T_PING -> runCatching {
                        ev.getOutputStream().write(PtpIpWire.packet(PONG, p.copyOfRange(8, p.size)))
                        ev.getOutputStream().flush()
                    }

                    T_EVENT -> if (p.size >= 14) {
                        // 事件 payload = code(u16) + transaction(u32) + params(u32…)
                        val b = PtpIpWire.le(p)
                        val code = b.getShort(8).toInt() and 0xFFFF
                        val params = IntArray((p.size - 14) / 4) { b.getInt(14 + it * 4) }
                        events.offer(code to params)
                    }

                    else -> Unit
                }
            }
            trace("事件通道结束")
        }
    }

    fun pollEvent(timeoutMs: Int = 120): Pair<Int, IntArray>? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            events.poll()?.let { return it }
            Thread.sleep(10)
        }
        return null
    }

    /**
     * 一次完整事务。**必须串行调用**：PTP/IP 命令口是单流水线，并发发会串应答。
     *
     * `outgoing` 传空数组表示「有数据出相位但长度 0」——索尼 SDIO 的 0x9205 / 0x9207
     * 就吃这种空/短数据段，相位本身不能省。
     */
    @Synchronized
    internal fun request(
        opcode: Int,
        params: IntArray = IntArray(0),
        outgoing: ByteArray? = null,
        deadlineMs: Int = commandTimeoutMs,
    ): PtpIpWire.Result {
        val ins = input ?: throw IOException("无线未连接")
        val outs = output ?: throw IOException("无线未连接")
        val id = nextTx
        nextTx = if (nextTx == 0) 2 else nextTx + 1
        val deadline = System.nanoTime() + deadlineMs * 1_000_000L
        return PtpIpWire.transaction(
            input = ins, output = outs, id = id, opcode = opcode, params = params,
            outgoing = outgoing,
            trace = { tag, bytes -> if (tag != "TX_ATTEMPT") trace("tx$id $tag ${bytes.size}B") },
            beforeRead = { commandSocket?.soTimeout = PtpIpWire.remainingMillis(deadline) },
        )
    }

    /**
     * 握手专用事务：OpenSession 要求 transactionId=0，且失败不能占号，
     * 否则后续应答全部错位（家里尼康也踩过这个）。
     */
    @Synchronized
    private fun requestWithId(
        id: Int,
        opcode: Int,
        params: IntArray,
        outgoing: ByteArray?,
    ): PtpIpWire.Result {
        val ins = input ?: throw IOException("无线未连接")
        val outs = output ?: throw IOException("无线未连接")
        val deadline = System.nanoTime() + commandTimeoutMs * 1_000_000L
        return PtpIpWire.transaction(
            input = ins, output = outs, id = id, opcode = opcode, params = params,
            outgoing = outgoing,
            trace = { tag, bytes -> if (tag != "TX_ATTEMPT") trace("tx$id $tag ${bytes.size}B") },
            beforeRead = { commandSocket?.soTimeout = PtpIpWire.remainingMillis(deadline) },
        )
    }

    /** 取一段数据（取景帧、照片、属性快照都走这条）。 */
    fun getObject(handle: Int, maxBytes: Long = PtpIpWire.MAX_DATA.toLong()): ByteArray {
        val r = request(PtpStandardOp.GET_OBJECT, intArrayOf(handle), deadlineMs = 30000)
        if (r.response.code != 0x2001) {
            trace("GetObject ${handle.toHex()} 响应 ${r.response.code.toHex()}")
            throw IOException("GetObject 失败 ${r.response.code.toHex()}")
        }
        return r.data
    }

    /** 0x9209 全量属性快照，交给 [SonyDpdBlob] 解析。 */
    fun readAllProps(): Pair<Int, ByteArray>? {
        val r = runCatching { request(SonyOpCode.GET_ALL_DEVICE_PROP_INFO) }.getOrNull() ?: return null
        if (r.response.code != 0x2001) {
            trace("0x9209 响应 ${r.response.code.toHex()}")
            return null
        }
        return r.response.code to r.data
    }

    /**
     * 索尼 SDIO 三段握手：`0x9201 (1,0,0)` → `0x9201 (2,0,0)` → `0x9202 EXT_PTP2`。
     * 少任何一步，`0x9209` 会只回标准属性、索尼专有那一串全不见，
     * 界面就会变成「参数全 —」——与 r30 那次尼康假象同源，必须整段跑。
     */
    @Throws(IOException::class)
    fun initSonyExtension(): Boolean {
        if (!requestWithId(0, PtpStandardOp.OPEN_SESSION, intArrayOf(0), null).response.code.ok()) {
            trace("OpenSession 未接受，仍继续 SDIO")
        }
        val first = runCatching { request(SonyOpCode.SDIO_CONNECT, intArrayOf(1, 0, 0)) }.getOrNull()
        val second = runCatching { request(SonyOpCode.SDIO_CONNECT, intArrayOf(2, 0, 0)) }.getOrNull()
        trace("SDIO_CONNECT 1/2 → ${first?.response?.code?.toHex()}/${second?.response?.code?.toHex()}")
        val info = runCatching {
            request(SonyOpCode.SDIO_GET_EXT_DEVICE_INFO, intArrayOf(SonyOpCode.EXT_DEVICE_INFO_PTP2))
        }.getOrNull()
        if (info != null && info.response.code == 0x2001) {
            trace("SDIO 扩展信息 ${info.data.size}B")
            return true
        }
        trace("SDIO 扩展信息未取得：${info?.response?.code?.toHex() ?: "无响应"}")
        return false
    }

    /** 设置值：0x9205 数据段宽度跟快照里的 DataType 走，不能一律按 2 字节硬发。 */
    fun setSetting(code: Int, raw: Long, dataType: Int): Boolean {
        val data = encode(raw, dataType) ?: return false
        val r = runCatching { request(SonyOpCode.SET_CONTROL_DEVICE_A, intArrayOf(code), data) }.getOrNull()
            ?: return false
        val ok = r.response.code == 0x2001
        trace("写 ${code.toHex()} = $raw → ${r.response.code.toHex()}${if (ok) "" else "（机身拒绝）"}")
        return ok
    }

    /** 按钮类：0x9207，参数带属性码，数据段 2=按下 / 1=松开（照上游已实测的姿势）。 */
    fun pressButton(code: Int, value: Int): Boolean {
        val data = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()
        val r = runCatching { request(SonyOpCode.SET_CONTROL_DEVICE_B, intArrayOf(code), data) }.getOrNull()
            ?: return false
        trace("按 ${code.toHex()} v=$value → ${r.response.code.toHex()}")
        return r.response.code == 0x2001
    }

    fun liveViewJpeg(): ByteArray? = runCatching { getObject(LIVEVIEW_HANDLE, MAX_PREALLOC) }
        .getOrNull()?.takeIf { it.size > 1024 && it[0].toInt() and 0xFF == 0xFF && it[1].toInt() and 0xFF == 0xD8 }

    private fun encode(raw: Long, dataType: Int): ByteArray? = when (dataType) {
        1, 2 -> ByteBuffer.allocate(1).put((raw and 0xFF).toByte()).array()
        3, 4 -> ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((raw and 0xFFFF).toShort()).array()
        5, 6 -> ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(raw.toInt()).array()
        7, 8 -> ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(raw).array()
        else -> null
    }

    @Synchronized
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { requestWithId(nextTx, PtpStandardOp.CLOSE_SESSION, IntArray(0), null) }
            .onFailure { trace("CloseSession 忽略：${it.message}") }
        nextTx++
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { commandSocket?.close() }
        runCatching { eventSocket?.close() }
        readerThread?.interrupt()
        readerThread = null
        commandSocket = null
        eventSocket = null
        input = null
        output = null
        events.clear()
        trace("无线连接已关闭")
    }

    private fun Int.toHex(): String = "0x%04X".format(this)
    private fun Int.ok(): Boolean = this == 0x2001 || this == 0x2002
}

/** 标准 PTP 操作码（无线侧只用这几个，USB 侧在 [PtpConstants] 里另有一套完整表）。 */
object PtpStandardOp {
    const val OPEN_SESSION = 0x1002
    const val CLOSE_SESSION = 0x1003
    const val GET_DEVICE_INFO = 0x1001
    const val GET_OBJECT = 0x101C
    const val GET_PARTIAL_OBJECT = 0x101B
    const val GET_NUM_OBJECTS = 0x1007
    const val GET_OBJECT_HANDLES = 0x1008
    const val GET_OBJECT_INFO = 0x1009
    const val GET_STORAGE_IDS = 0x1004
    const val DELETE_OBJECT = 0x100B
}
