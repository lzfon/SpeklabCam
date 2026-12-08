package com.spektralab.android.data.tether.sony

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.util.Log
import java.io.IOException

/**
 * 索尼 USB 枚举层（**本仓自写**）。
 *
 * 为什么不复用佳能的 [com.spektralab.android.data.tether.ptp.AndroidUsbPtpTransport]：
 * 那份已经跑通两家机器，但它的 `open()` 只把设备开起来、**不返回 connection 与端点**，
 * 而搬进来的 [PtpTransport] 需要自己拿到 `UsbDeviceConnection + bulkOut + bulkIn (+ interruptIn)`
 * 才能构造；去改佳能那份的返回签名会牵动已定案的 C 档，r58 刚定案不动它。
 * 所以这里写一个只对索尼负责的小枚举层，构造 [PtpTransport]。
 *
 * 过滤条件照上游：VID `0x054C`(1356)、接口 class 6 / subclass 1 / protocol 1（Still Image / PTP），
 * 机身菜单须 **USB → PC Remote**（或 Auto），否则枚举到的是充电口不是 PTP 口。
 * 上游 README 另有一条重要告诫：**不要额外做激进的二次 USB 复位**，会把 a6600 那族的
 * 取景引擎搞死；本层只在异常收尾时调 [PtpTransport.clearEndpoints]，不做 bus reset。
 */
class SonyUsbSession(private val context: Context) {

    companion object {
        const val SONY_VENDOR_ID = 0x054C
        const val USB_PERMISSION_ACTION = "com.spektralab.android.revamp.USB_PERMISSION_SONY"
        private const val CLASS_STILL_IMAGE = 6
        private const val SUBCLASS_PTP = 1
        private const val PROTOCOL_PTP = 1
    }

    private val manager = requireNotNull(context.getSystemService(Context.USB_SERVICE) as? UsbManager) {
        "USB_SERVICE 不可用"
    }

    /** 一个候选：设备 + 匹配到的接口与三个端点。 */
    data class Candidate(
        val device: UsbDevice,
        val interfaceIndex: Int,
        val bulkIn: UsbEndpoint,
        val bulkOut: UsbEndpoint,
        val interruptIn: UsbEndpoint?,
    ) {
        val productLabel: String get() = "%04X:%04X".format(device.vendorId, device.productId)
    }

    fun scan(): Candidate? {
        for (device in manager.deviceList.values) {
            if (device.vendorId != SONY_VENDOR_ID) continue
            for (i in 0 until device.interfaceCount) {
                val it = device.getInterface(i) ?: continue
                if (it.interfaceClass != CLASS_STILL_IMAGE ||
                    it.interfaceSubclass != SUBCLASS_PTP ||
                    it.interfaceProtocol != PROTOCOL_PTP
                ) continue
                var bulkIn: UsbEndpoint? = null
                var bulkOut: UsbEndpoint? = null
                var interruptIn: UsbEndpoint? = null
                for (e in 0 until it.endpointCount) {
                    val ep = it.getEndpoint(e) ?: continue
                    when (ep.type) {
                        UsbConstants.USB_ENDPOINT_XFER_BULK ->
                            if (ep.direction == UsbConstants.USB_DIR_IN) bulkIn = ep else bulkOut = ep

                        UsbConstants.USB_ENDPOINT_XFER_INT ->
                            if (ep.direction == UsbConstants.USB_DIR_IN) interruptIn = ep
                    }
                }
                if (bulkIn != null && bulkOut != null) {
                    // interrupt IN 缺失不致命：上游也把它当可选，事件改由轮询 0xD215 兜。
                    if (interruptIn == null) Log.w("SonyUsb", "无中断 IN 端点，事件走轮询")
                    return Candidate(device, i, bulkIn, bulkOut, interruptIn)
                }
            }
        }
        return null
    }

    /**
     * 打开并构造 [SonyPtpCamera]。调用方必须已持有权限（[ensurePermission]）。
     *
     * 注意 `claimInterface` 只声明接口、不重置设备——索尼在别的 App（PlayMemories 等）
     * 占着的时候这里会失败，此时提示用户断开其它连接，不做暴力复位。
     */
    @Throws(IOException::class)
    fun open(candidate: Candidate): Pair<SonyPtpCamera, PtpTransport> {
        if (!manager.hasPermission(candidate.device)) throw IOException("未取得 USB 权限")
        val connection: UsbDeviceConnection = manager.openDevice(candidate.device)
            ?: throw IOException("USB 设备打不开（可能被其它 App 占用）")
        val iface = candidate.device.getInterface(candidate.interfaceIndex)
            ?: run { connection.close(); throw IOException("接口消失") }
        if (!connection.claimInterface(iface, true)) {
            connection.close()
            throw IOException("claimInterface 失败：请先断开电脑或其它 App 与该相机的连接")
        }
        val transport = PtpTransport(connection, candidate.bulkOut, candidate.bulkIn, candidate.interruptIn)
        return SonyPtpCamera(transport) to transport
    }

    /** 权限：先请求，回调里再由上层重试连接；已授权直接返回 true。 */
    fun ensurePermission(candidate: Candidate, onGranted: () -> Unit): Boolean {
        if (manager.hasPermission(candidate.device)) return true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != USB_PERMISSION_ACTION) return
                runCatching { ctx.unregisterReceiver(this) }
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    Log.i("SonyUsb", "USB 权限已授予")
                    onGranted()
                } else {
                    Log.w("SonyUsb", "USB 权限被拒绝")
                }
            }
        }
        // targetSdk 34+ 起，注册非系统广播必须显式声明导出性，否则 registerReceiver 直接抛
        // SecurityException；被 runCatching 吞掉后就成了「用户点了允许、App 永远收不到回调」。
        // 与佳能/尼康两处写法保持一致：NOT_EXPORTED + PendingIntent 显式 setPackage。
        val registered = runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(USB_PERMISSION_ACTION),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        if (!registered) Log.w("SonyUsb", "USB 授权广播注册失败，请重新插拔相机")
        val flags = if (android.os.Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        }
        val pi = PendingIntent.getBroadcast(
            context, 0, Intent(USB_PERMISSION_ACTION).setPackage(context.packageName), flags,
        )
        manager.requestPermission(candidate.device, pi)
        return false
    }
}

/**
 * 直接驱动 [PtpTransport] 补上游 [SonyPtpCamera] 没公开的属性/回放操作。
 *
 * 包格式姿势照抄上游已实测的两条路径（读 0x9205 之前先看过 0x9207 的写法）：
 * ```
 * 读全量属性  sendCommandWithData(0x9209)                        → 数据入
 * 写设置值    sendCommandWithDataOut(0x9205, data, code)         data 宽度 = 快照里的 DataType
 * 按钮动作    sendCommandWithDataOut(0x9207, u16, code)          2=按下 1=松开（上游注释）
 * ```
 * 上游 `initiateCapture` 的注释里把 0x9207 误写成 0x920A，实际用的是
 * `PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B = 0x9207`，与 libgphoto2 的
 * `PTP_OC_SONY_SDIO_ControlDevice = 0x9207` 一致，本层按 0x9207 走。
 */
class SonyUsbOps(private val transport: PtpTransport) {

    fun readAllProps(): ByteArray? {
        val r = runCatching { transport.sendCommandWithData(SonyOpCode.GET_ALL_DEVICE_PROP_INFO) }
            .getOrNull() ?: return null
        if (!r.isSuccess) {
            Log.w("SonyUsbOps", "0x9209 → ${PtpConstants.responseCodeName(r.responseCode)}")
            return null
        }
        return r.data
    }

    fun readPropValue(code: Int): ByteArray? {
        val r = runCatching { transport.sendCommandWithData(SonyOpCode.GET_DEVICE_PROP_VALUE, code) }
            .getOrNull() ?: return null
        return if (r.isSuccess) r.data else null
    }

    /**
     * 写设置。**宽度按快照报上来的 DataType 走**，不一律按 2 字节硬发——
     * 这正是 r58 已否决的「批量强制位宽」，索尼这边同样不犯。
     */
    fun setSetting(code: Int, raw: Long, dataType: Int): Boolean {
        val data = when (dataType) {
            1, 2 -> byteArrayOf((raw and 0xFF).toByte())
            3, 4 -> java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putShort((raw and 0xFFFF).toShort()).array()
            5, 6 -> java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(raw.toInt()).array()
            7, 8 -> java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(raw).array()
            else -> {
                Log.w("SonyUsbOps", "0x%04X 类型 $dataType 不可写".format(code))
                return false
            }
        }
        val r = runCatching {
            transport.sendCommandWithDataOut(SonyOpCode.SET_CONTROL_DEVICE_A, data, code)
        }.getOrNull() ?: return false
        if (!r.isSuccess) {
            Log.w("SonyUsbOps", "写 0x%04X 被拒：".format(code) + PtpConstants.responseCodeName(r.responseCode))
        }
        return r.isSuccess
    }

    fun press(code: Int, value: Int): Boolean {
        val data = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putShort(value.toShort()).array()
        val r = runCatching {
            transport.sendCommandWithDataOut(SonyOpCode.SET_CONTROL_DEVICE_B, data, code)
        }.getOrNull() ?: return false
        // 上游实测：a6600 发完 0x9207 会卡住 IN 端点不回应答。命令与数据已发出即视为生效，
        // 这里只做记录，并把管线冲干净，不让它拖坏后面的取景。
        if (!r.isSuccess) transport.flushPipe()
        return true
    }

    /** 主机优先收尾必须释放，否则机身一直显示「被电脑占用」。 */
    fun releasePriority() {
        runCatching {
            transport.sendCommandWithDataOut(
                SonyOpCode.SET_CONTROL_DEVICE_A,
                byteArrayOf(SonyPropCode.PRIORITY_MODE_RELEASE.toByte()),
                SonyPropCode.PRIORITY_MODE,
            )
        }
    }
}
