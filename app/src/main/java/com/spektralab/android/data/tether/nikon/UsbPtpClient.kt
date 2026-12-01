package com.spektralab.android.data.tether.nikon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.*
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 🚀 原生 USB PTP 驱动引擎 (USB 线控 + 超低延迟实时图传 LiveView 30fps)
 * 直接通过 USB Bulk 端点与尼康相机交互，彻底解决 MtpDevice 无法取景与线控快门的缺陷 */
class UsbPtpClient {

    companion object {
        private const val TAG = "UsbPtpClient"

        // PTP 容器类型 (USB)
                private const val USB_CONTAINER_COMMAND: Short = 1
        private const val USB_CONTAINER_DATA: Short = 2
        private const val USB_CONTAINER_RESPONSE: Short = 3
        private const val USB_CONTAINER_EVENT: Short = 4

        // 标准与尼康 PTP 操作码
                private const val OP_OPEN_SESSION: Short = 0x1002.toShort()
        private const val OP_CLOSE_SESSION: Short = 0x1003.toShort()
        private const val OP_NIKON_DEVICE_READY: Short = 0x90C0.toShort()
        private const val OP_NIKON_AF_CAPTURE: Short = 0x9207.toShort()
        private const val OP_NIKON_START_LIVE_VIEW: Short = 0x9201.toShort()
        private const val OP_NIKON_END_LIVE_VIEW: Short = 0x9202.toShort()
        private const val OP_NIKON_GET_LIVE_VIEW: Short = 0x9203.toShort()

        val defaultInstance = UsbPtpClient()
    }

    interface UsbEventListener {
        fun onConnected(cameraName: String) {}
        fun onDisconnected(reason: String) {}
        fun onLiveViewFrame(bitmap: Bitmap) {}
        fun onPhotoCaptured(handle: Int) {}
        fun onLog(msg: String) {}
    }

    private var usbConnection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var bulkInEndpoint: UsbEndpoint? = null
    private var bulkOutEndpoint: UsbEndpoint? = null
    private var interruptEndpoint: UsbEndpoint? = null

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var liveViewJob: Job? = null
    private var interruptJob: Job? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _isLiveViewActive = MutableStateFlow(false)
    val isLiveViewActive = _isLiveViewActive.asStateFlow()

    private val _liveViewBitmap = MutableStateFlow<Bitmap?>(null)
    val liveViewBitmap = _liveViewBitmap.asStateFlow()

    private var transactionId = 1
    private var listener: UsbEventListener? = null
    private val bufferLock = Any()

    /**
     * 连接 USB 相机并初始化 PTP 会话     */
    fun connectDevice(
        context: Context,
        device: UsbDevice,
        eventListener: UsbEventListener? = null
    ): Boolean {
        this.listener = eventListener
        disconnect()

        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(device)) {
            eventListener?.onLog("USB permission not granted")
            return false
        }

        // 查找支持 PTP (Still Image / Vendor Spec) 的接口与端点
                var matchedInterface: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        var intEp: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            val clazz = iface.interfaceClass
            if (clazz == UsbConstants.USB_CLASS_STILL_IMAGE || clazz == UsbConstants.USB_CLASS_VENDOR_SPEC || clazz == 0) {
                var foundIn = false
                var foundOut = false

                for (j in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(j)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN) {
                            inEp = ep
                            foundIn = true
                        } else {
                            outEp = ep
                            foundOut = true
                        }
                    } else if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN) {
                        intEp = ep
                    }
                }

                if (foundIn && foundOut) {
                    matchedInterface = iface
                    break
                }
            }
        }

        if (matchedInterface == null || inEp == null || outEp == null) {
            eventListener?.onLog("⚠️ 未找到相机的 PTP USB 通讯端点")
            return false
        }

        val conn = usbManager.openDevice(device)
        if (conn == null) {
            eventListener?.onLog("Cannot establish USB connection")
            return false
        }

        if (!conn.claimInterface(matchedInterface, true)) {
            conn.close()
            eventListener?.onLog("⚠️ 抢占 USB 接口失败 (可能被系统独占)")
            return false
        }

        usbConnection = conn
        usbInterface = matchedInterface
        bulkInEndpoint = inEp
        bulkOutEndpoint = outEp
        interruptEndpoint = intEp

        // 开启 PTP 会话
                scope.launch(Dispatchers.IO) {
            try {
                sendPtpCommand(OP_OPEN_SESSION, intArrayOf(1))
                val resp = readPtpResponse()
                Log.d(TAG, "USB OpenSession success: ${resp.size} bytes")

                _isConnected.value = true
                val cameraName = device.productName ?: "USB 尼康相机"
                withContext(Dispatchers.Main) {
                    listener?.onConnected(cameraName)
                    listener?.onLog("🟢 USB 线控通道就绪: $cameraName")
                }

                // 启动中断事件监听
                startInterruptWatch()

                // 自动开启 LiveView
                startLiveView()
            } catch (e: Exception) {
                Log.e(TAG, "USB init PTP failed", e)
                withContext(Dispatchers.Main) {
                    listener?.onDisconnected("PTP 初始化失败: ${e.message}")
                }
                disconnect()
            }
        }

        return true
    }

    fun disconnect() {
        _isConnected.value = false
        stopLiveView()

        interruptJob?.cancel()
        interruptJob = null

        scope.launch(Dispatchers.IO) {
            synchronized(bufferLock) {
                try {
                    usbInterface?.let { usbConnection?.releaseInterface(it) }
                    usbConnection?.close()
                } catch (e: Exception) {}
                usbConnection = null
                usbInterface = null
                bulkInEndpoint = null
                bulkOutEndpoint = null
                interruptEndpoint = null
            }
        }
    }

    /**
     * 开启 USB 超低延迟实时图传 LiveView
     */
    fun startLiveView() {
        if (!_isConnected.value || _isLiveViewActive.value) return
        _isLiveViewActive.value = true

        liveViewJob = scope.launch(Dispatchers.IO) {
            try {
                sendPtpCommand(OP_NIKON_START_LIVE_VIEW)
                val resp = readPtpResponse()
                delay(100)

                withContext(Dispatchers.Main) {
                    listener?.onLog("🚀 USB LiveView 实时图传启动 (超低延迟)")
                }

                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }

                while (isActive && _isLiveViewActive.value && _isConnected.value) {
                    val frameBytes = fetchUsbLiveViewFrame()
                    if (frameBytes != null && frameBytes.isNotEmpty()) {
                        val bmp = BitmapFactory.decodeByteArray(frameBytes, 0, frameBytes.size, options)
                        if (bmp != null) {
                            _liveViewBitmap.value = bmp
                            withContext(Dispatchers.Main) {
                                listener?.onLiveViewFrame(bmp)
                            }
                        }
                    }
                    delay(30) // ~30 fps 极速回传
                }
            } catch (e: Exception) {
                Log.w(TAG, "USB LiveView 轮询异常: ${e.message}")
            } finally {
                _isLiveViewActive.value = false
            }
        }
    }

    fun stopLiveView() {
        _isLiveViewActive.value = false
        liveViewJob?.cancel()
        liveViewJob = null

        scope.launch(Dispatchers.IO) {
            try {
                sendPtpCommand(OP_NIKON_END_LIVE_VIEW)
                readPtpResponse()
            } catch (e: Exception) {}
        }
    }

    /**
     * USB 线控快门拍摄     */
    fun triggerCapture() {
        if (!_isConnected.value) return
        scope.launch(Dispatchers.IO) {
            try {
                withContext(Dispatchers.Main) { listener?.onLog("📸 USB 线控触发快门...") }
                sendPtpCommand(OP_NIKON_DEVICE_READY)
                readPtpResponse()
                delay(80)
                sendPtpCommand(OP_NIKON_AF_CAPTURE, intArrayOf(-1, 0))
                readPtpResponse()
            } catch (e: Exception) {
                Log.e(TAG, "USB trigger capture failed", e)
                withContext(Dispatchers.Main) { listener?.onLog("📸 USB 快门触发失败: ${e.message}") }
            }
        }
    }

    /**
     * USB 触发 AF 对焦     */
    fun triggerAf() {
        if (!_isConnected.value) return
        scope.launch(Dispatchers.IO) {
            try {
                sendPtpCommand(OP_NIKON_DEVICE_READY)
                readPtpResponse()
                withContext(Dispatchers.Main) { listener?.onLog("🎯 USB 触发自动对焦 (AF)") }
            } catch (e: Exception) {
                Log.e(TAG, "USB AF 对焦异常", e)
            }
        }
    }

    /**
     * USB 屏幕触控点对焦     */
    fun setFocusPoint(normX: Float, normY: Float) {
        if (!_isConnected.value) return
        scope.launch(Dispatchers.IO) {
            try {
                val x = (normX.coerceIn(0f, 1f) * 1000).toInt()
                val y = (normY.coerceIn(0f, 1f) * 1000).toInt()
                withContext(Dispatchers.Main) { listener?.onLog("🎯 USB 屏幕触控对焦 X=${(normX * 100).toInt()}% Y=${(normY * 100).toInt()}%") }
                sendPtpCommand(0x9206.toShort(), intArrayOf(x, y))
                readPtpResponse()
                sendPtpCommand(OP_NIKON_DEVICE_READY)
                readPtpResponse()
            } catch (e: Exception) {
                Log.e(TAG, "USB touch AF error", e)
            }
        }
    }

    /**
     * USB 切换视频录制     */
    fun toggleMovieRecord(startRecord: Boolean) {
        if (!_isConnected.value) return
        scope.launch(Dispatchers.IO) {
            try {
                if (startRecord) {
                    withContext(Dispatchers.Main) { listener?.onLog("🔴 USB 启动视频录制...") }
                    sendPtpCommand(0x920A.toShort())
                } else {
                    withContext(Dispatchers.Main) { listener?.onLog("USB stop movie") }
                    sendPtpCommand(0x920B.toShort())
                }
                readPtpResponse()
            } catch (e: Exception) {
                Log.e(TAG, "USB movie recording error", e)
            }
        }
    }

    private fun startInterruptWatch() {
        val intEp = interruptEndpoint ?: return
        val conn = usbConnection ?: return

        interruptJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(64)
            while (isActive && _isConnected.value) {
                val len = conn.bulkTransfer(intEp, buffer, buffer.size, 1000)
                if (len >= 12) {
                    val eventBuffer = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
                    val eventCode = eventBuffer.getShort(6)
                    if (eventCode == 0x4002.toShort()) {
                        // ObjectAdded
                val handle = if (len >= 16) eventBuffer.getInt(12) else 0
                        withContext(Dispatchers.Main) {
                            listener?.onLog("📸 USB 捕获实体快门动作！生成新文件 Handle: $handle")
                            listener?.onPhotoCaptured(handle)
                        }
                    }
                }
            }
        }
    }

    private fun fetchUsbLiveViewFrame(): ByteArray? {
        synchronized(bufferLock) {
            try {
                sendPtpCommand(OP_NIKON_GET_LIVE_VIEW)
                val rawData = readPtpDataStream() ?: return null

                // 从数据流中提取内部 JPEG
                val jpegStart = findJpegMarker(rawData, 0xFF.toByte(), 0xD8.toByte())
                if (jpegStart >= 0) {
                    val jpegEnd = findJpegMarker(rawData, 0xFF.toByte(), 0xD9.toByte(), jpegStart + 2)
                    if (jpegEnd > jpegStart) {
                        val length = (jpegEnd + 2) - jpegStart
                        val jpegBytes = ByteArray(length)
                        System.arraycopy(rawData, jpegStart, jpegBytes, 0, length)
                        return jpegBytes
                    }
                }
            } catch (e: Exception) {
                // 读取超时或单帧跳过
                }
            return null
        }
    }

    private fun sendPtpCommand(opCode: Short, params: IntArray = IntArray(0)) {
        val conn = usbConnection ?: return
        val outEp = bulkOutEndpoint ?: return

        val transId = transactionId++
        val length = 12 + params.size * 4
        val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(length)
        buffer.putShort(USB_CONTAINER_COMMAND)
        buffer.putShort(opCode)
        buffer.putInt(transId)
        for (p in params) buffer.putInt(p)

        conn.bulkTransfer(outEp, buffer.array(), length, 3000)
    }

    private fun readPtpResponse(): ByteArray {
        val conn = usbConnection ?: return ByteArray(0)
        val inEp = bulkInEndpoint ?: return ByteArray(0)
        val buffer = ByteArray(512)
        val len = conn.bulkTransfer(inEp, buffer, buffer.size, 3000)
        if (len <= 0) return ByteArray(0)
        return buffer.copyOf(len)
    }

    private fun readPtpDataStream(): ByteArray? {
        val conn = usbConnection ?: return null
        val inEp = bulkInEndpoint ?: return null

        val headerBuffer = ByteArray(512)
        val firstLen = conn.bulkTransfer(inEp, headerBuffer, headerBuffer.size, 1500)
        if (firstLen < 12) return null

        val byteBuffer = ByteBuffer.wrap(headerBuffer).order(ByteOrder.LITTLE_ENDIAN)
        val totalLength = byteBuffer.getInt(0)
        val containerType = byteBuffer.getShort(4)

        if (containerType == USB_CONTAINER_RESPONSE) {
            val fullData = ByteArray(totalLength)
            System.arraycopy(headerBuffer, 0, fullData, 0, firstLen)
            return fullData
        } else if (containerType != USB_CONTAINER_DATA) {
            return null
        }

        if (totalLength < 12 || totalLength > 5 * 1024 * 1024) return null
        val fullData = ByteArray(totalLength)
        System.arraycopy(headerBuffer, 0, fullData, 0, firstLen)

        var readBytes = firstLen
        val chunk = ByteArray(16 * 1024)
        while (readBytes < totalLength) {
            val want = (totalLength - readBytes).coerceAtMost(chunk.size)
            val read = conn.bulkTransfer(inEp, chunk, want, 1500)
            if (read <= 0) break
            System.arraycopy(chunk, 0, fullData, readBytes, read)
            readBytes += read
        }

        if (containerType != USB_CONTAINER_RESPONSE) {
            // 读取随后的 Response 容器
                val respBuffer = ByteArray(64)
            conn.bulkTransfer(inEp, respBuffer, respBuffer.size, 500)
        }

        return fullData
    }

    private fun sendPtpData(opCode: Short, params: IntArray, data: ByteArray) {
        val conn = usbConnection ?: return
        val outEp = bulkOutEndpoint ?: return
        val transId = transactionId++

        // 1. 发送 Command 容器
                val cmdLength = 12 + params.size * 4
        val cmdBuffer = ByteBuffer.allocate(cmdLength).order(ByteOrder.LITTLE_ENDIAN)
        cmdBuffer.putInt(cmdLength)
        cmdBuffer.putShort(USB_CONTAINER_COMMAND)
        cmdBuffer.putShort(opCode)
        cmdBuffer.putInt(transId)
        for (p in params) cmdBuffer.putInt(p)
        conn.bulkTransfer(outEp, cmdBuffer.array(), cmdLength, 3000)

        // 2. 发送 Data 容器
                val dataLength = 12 + data.size
        val dataBuffer = ByteBuffer.allocate(dataLength).order(ByteOrder.LITTLE_ENDIAN)
        dataBuffer.putInt(dataLength)
        dataBuffer.putShort(USB_CONTAINER_DATA)
        dataBuffer.putShort(opCode)
        dataBuffer.putInt(transId)
        dataBuffer.put(data)
        conn.bulkTransfer(outEp, dataBuffer.array(), dataLength, 3000)
    }

    // ========== 🎛️ 相机属性 读取/设置/描述 (PTP 标准操作码) ==========
                private val PROP_SHUTTER_SPEED: Short = 0x500D.toShort()
    private val PROP_FNUMBER: Short = 0x5007.toShort()
    private val PROP_ISO: Short = 0x500F.toShort()
    private val PROP_NIKON_AF_MODE: Short = 0xD161.toShort()

    fun getDevicePropValue(propCode: Short): ByteArray? {
        synchronized(bufferLock) {
            try {
                sendPtpCommand(0x1015.toShort(), intArrayOf(propCode.toInt() and 0xFFFF))
                val dataPacket = readPtpDataStream()
                if (dataPacket != null && dataPacket.size >= 12) {
                    val buf = ByteBuffer.wrap(dataPacket).order(ByteOrder.LITTLE_ENDIAN)
                    val containerType = buf.getShort(4)
                    if (containerType == USB_CONTAINER_DATA && dataPacket.size > 12) {
                        val length = dataPacket.size - 12
                        val result = ByteArray(length)
                        System.arraycopy(dataPacket, 12, result, 0, length)
                        return result
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "USB Read Property Failed", e)
            }
            return null
        }
    }

    fun setDevicePropValue(propCode: Short, valueBytes: ByteArray): Boolean {
        synchronized(bufferLock) {
            try {
                sendPtpData(0x1016.toShort(), intArrayOf(propCode.toInt() and 0xFFFF), valueBytes)
                val resp = readPtpResponse()
                if (resp.size >= 12) {
                    val buf = ByteBuffer.wrap(resp).order(ByteOrder.LITTLE_ENDIAN)
                    val respCode = buf.getShort(6).toInt() and 0xFFFF
                    return respCode == 0x2001 // OK
                }
            } catch (e: Exception) {
                Log.e(TAG, "USB Set Property Failed", e)
            }
            return false
        }
    }

    fun setDevicePropValueUint32(propCode: Short, value: Int): Boolean {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(value)
        return setDevicePropValue(propCode, buf.array())
    }

    fun setDevicePropValueUint16(propCode: Short, value: Short): Boolean {
        val buf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(value)
        return setDevicePropValue(propCode, buf.array())
    }

    fun setDevicePropValueUint8(propCode: Short, value: Byte): Boolean {
        return setDevicePropValue(propCode, byteArrayOf(value))
    }

    fun syncAllDeviceProps(): Map<Short, Int> {
        val result = mutableMapOf<Short, Int>()
        val propsToSync = listOf(PROP_SHUTTER_SPEED, PROP_FNUMBER, PROP_ISO)
        for (prop in propsToSync) {
            try {
                val bytes = getDevicePropValue(prop)
                if (bytes != null && bytes.size >= 4) {
                    val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
                    result[prop] = value
                } else if (bytes != null && bytes.size >= 2) {
                    val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt() and 0xFFFF
                    result[prop] = value
                }
            } catch (e: Exception) {}
        }
        return result
    }

    private fun findJpegMarker(bytes: ByteArray, b1: Byte, b2: Byte, offset: Int = 0): Int {
        for (i in offset until bytes.size - 1) {
            if (bytes[i] == b1 && bytes[i + 1] == b2) return i
        }
        return -1
    }
}



