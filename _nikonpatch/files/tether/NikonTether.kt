package com.spektralab.android.data.tether

import android.content.Context
import android.graphics.Bitmap
import com.spektralab.android.data.tether.nikon.NikonDiscovery
import com.spektralab.android.data.tether.nikon.NikonPtpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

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

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log = _log.asStateFlow()

    private val _transfer = MutableStateFlow("")
    val transfer = _transfer.asStateFlow()

    private val _downloading = MutableStateFlow(false)
    val downloading = _downloading.asStateFlow()

    private val _savedTotal = MutableStateFlow(0)
    val savedTotal = _savedTotal.asStateFlow()

    var autoTransfer = true
        private set
    var transferRaw = true
        private set

    private var appContext: Context? = null

    private val listener = object : NikonPtpClient.NikonEventListener {
        override fun onConnected() = note("相机已连接")
        override fun onDisconnected(reason: String) = note("连接断开：$reason")
        override fun onLog(msg: String) = note(msg)
        override fun onTransferStatus(message: String) { _transfer.value = message }

        override suspend fun onAutoFileReceived(fileName: String, bytes: ByteArray) {
            persist(fileName, bytes)
        }

        override fun onLiveViewFrame(bitmap: Bitmap) = Unit
    }

    private fun note(message: String) {
        _log.value = (_log.value + message).takeLast(40)
    }

    fun prepare(context: Context) {
        appContext = context.applicationContext
        CameraImportStore.refresh(context)
    }

    fun connect(context: Context, ip: String, mode: NikonPtpClient.ConnectionMode) {
        prepare(context)
        client.autoTransferJpeg = autoTransfer
        client.autoTransferRaw = transferRaw
        _transfer.value = "正在连接 $ip"
        client.startNikonWiWatch(context, ip, listener, mode)
    }

    fun disconnect() {
        client.stopNikonWatch()
        _transfer.value = ""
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

    fun discover(context: Context) {
        scope.launch {
            runCatching {
                NikonDiscovery.discover(context).collect { device ->
                    note("发现相机：${device.name} @ ${device.ip}")
                }
            }.onFailure { note("扫描失败：${it.message}") }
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
                    if (persist(name, bytes) != null) saved++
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

    private suspend fun persist(fileName: String, bytes: ByteArray) {
        val context = appContext ?: return
        val name = normalizeName(fileName, bytes)
        val item = withContext(Dispatchers.IO) { CameraImportStore.save(context, name, bytes) }
        if (item == null) {
            note("保存失败：$name")
            return
        }
        _savedTotal.value += 1
        _transfer.value = "已存入：${item.fileName}（${item.sizeText}）"
        note("回传完成：${item.fileName} ${item.sizeText}")
        if (bytes.size < 64 * 1024) note("提示：$name 体积异常，可能被相机截断")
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
