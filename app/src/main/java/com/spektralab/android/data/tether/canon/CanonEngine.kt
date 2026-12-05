package com.spektralab.android.data.tether.canon

import android.content.Context
import com.spektralab.android.data.tether.ptp.AndroidUsbPtpTransport
import com.spektralab.android.data.tether.ptp.CanonEosEventCode
import com.spektralab.android.data.tether.ptp.CanonEosLiveViewGeometry
import com.spektralab.android.data.tether.ptp.CanonEosObjectTransferRequest
import com.spektralab.android.data.tether.ptp.CanonEosOperationCode
import com.spektralab.android.data.tether.ptp.CanonEosPropertyCode
import com.spektralab.android.data.tether.ptp.CanonEosPtp
import com.spektralab.android.data.tether.ptp.FocusDriveDirection
import com.spektralab.android.data.tether.ptp.FocusDriveStep
import com.spektralab.android.data.tether.ptp.PtpDataType
import com.spektralab.android.data.tether.ptp.PtpDevicePropertyDescriptor
import com.spektralab.android.data.tether.ptp.PtpDeviceInfo
import com.spektralab.android.data.tether.ptp.PtpOperationCode
import com.spektralab.android.data.tether.ptp.PtpProtocolException
import com.spektralab.android.data.tether.ptp.PtpPropertyCodec
import com.spektralab.android.data.tether.ptp.PtpPropertyForm
import com.spektralab.android.data.tether.ptp.PtpPropertyValue
import com.spektralab.android.data.tether.ptp.PtpResponseCode
import com.spektralab.android.data.tether.ptp.PtpResponseException
import com.spektralab.android.data.tether.ptp.PtpSession
import com.spektralab.android.data.tether.ptp.PtpStandardProperties
import com.spektralab.android.data.tether.ptp.PtpStorageInfo
import com.spektralab.android.data.tether.ptp.PtpTransport
import com.spektralab.android.data.tether.ptp.UsbCameraTarget
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream

/**
 * 佳能 EOS 联机引擎：只讲协议，不碰界面与存储。
 *
 * 协议序列全部照 open-eos-control 的已验证写法（Apache-2.0，来源声明见仓库 NOTICE.md）：
 * 远程模式 0x9114(1) → 事件模式 0x9115(1) → 排空事件；快门按「半按→全按→反序释放」配对；
 * 取景写 0xD1B1=1、0xD1B0=2 后轮询 0x9153；属性写优先 0x9110（佳能宽度表），
 * 表里没有的码退回标准 0x1016。任何一条没被机身自报，功能就不出现，也不硬发。
 */
class CanonEngine(private val onLog: (String) -> Unit) {

    // ---- 界面消费的模型 ------------------------------------------------------

    /** 机身自报能力矩阵。界面用它决定每块面板、每个按钮是否存在。 */
    data class Capability(
        val manufacturer: String,
        val model: String,
        val firmware: String,
        val isCanonEos: Boolean,
        val remoteRelease: Boolean,
        val autoFocus: Boolean,
        val liveView: Boolean,
        val focusDrive: Boolean,
        val tapFocus: Boolean,
        val clickWhiteBalance: Boolean,
        val propertyControl: Boolean,
        val textProperty: Boolean,
        val standardCapture: Boolean,
        val listObjects: Boolean,
        val thumbnail: Boolean,
        val download: Boolean,
        val deletion: Boolean,
        val clockSync: Boolean,
        val operationCount: Int,
        val propertyCount: Int,
        val eventCount: Int,
        /** 机身 DeviceInfo 自报的原始清单，界面直接列出来当取证依据。 */
        val operationCodes: List<Int>,
        val propertyCodes: List<Int>,
        val eventCodes: List<Int>,
    )

    /** 一个可选项：值是机身报上来的原始数，标签是给人看的档位名。 */
    data class Choice(val value: Long, val label: String)

    /** 一条参数：机身自报才进列表。 */
    data class Setting(
        val code: Int,
        val title: String,
        val group: SettingGroup,
        val display: String,
        val currentRaw: Long?,
        val currentText: String?,
        val writable: Boolean,
        val choices: List<Choice>,
        val isText: Boolean,
        val min: Long?,
        val max: Long?,
        val step: Long?,
        val dataType: Int,
    )

    enum class SettingGroup(val label: String) {
        EXPOSURE("曝光与测光"),
        FOCUS("对焦与驱动"),
        COLOR("色彩与影调"),
        QUALITY("画质与存储"),
        MOVIE("取景与视频"),
        POWER("电源与时钟"),
        TEXT("文本信息"),
        OTHER("机身自报的其它项"),
    }

    /** 一次事件排空的产出。 */
    data class EventBatch(
        val propertyUpdates: List<CanonEosPtpPropertyUpdate>,
        val transferRequests: List<CanonEosObjectTransferRequest>,
        val cardObjectAdded: Boolean,
    )

    /** 事件里的属性变化（把上游类型收在本类里，界面不必认识上游）。 */
    data class CanonEosPtpPropertyUpdate(
        val propertyCode: Int,
        val currentValue: Long?,
        val currentText: String?,
        val availableValues: List<Long>?,
    )

    /** 一张刚拍出来的片子。 */
    data class CapturedPhoto(
        val fileName: String,
        val bytes: ByteArray,
        val viaHostTransfer: Boolean,
        val handle: Long,
        val sizeBytes: Long,
    )

    /** 卡内一个文件。 */
    data class FileEntry(
        val handle: Long,
        val name: String,
        val sizeBytes: Long,
        val objectFormat: Int,
        val width: Long,
        val height: Long,
    )

    /** 一帧取景。 */
    data class Frame(val jpeg: ByteArray, val geometry: CanonEosLiveViewGeometry?)

    // ---- 内部状态 ------------------------------------------------------------

    private var transport: PtpTransport? = null
    private var session: PtpSession? = null
    private var device: PtpDeviceInfo? = null
    private var remotePrepared = false
    private var liveViewActive = false
    private var sensorGeometry: CanonEosLiveViewGeometry? = null

    val connected: Boolean get() = session != null
    val isLiveViewActive: Boolean get() = liveViewActive
    val cameraName: String get() = device?.let { "${it.manufacturer} ${it.model}".trim() } ?: ""

    /** 打开会话并读 DeviceInfo。USB 授权没批时这里会抛，调用方负责提示。 */
    suspend fun connect(context: Context, target: UsbCameraTarget): Capability {
        val opened = AndroidUsbPtpTransport.open(context, target)
        transport = opened
        val s = PtpSession(opened)
        session = s
        val info = try {
            s.initialize()
        } catch (e: Exception) {
            runCatching { opened.close() }
            transport = null
            session = null
            throw e
        }
        device = info
        onLog("已识别：${info.manufacturer} ${info.model}（固件 ${info.deviceVersion}）")
        onLog(
            "厂商扩展 0x%08X，操作码 %d 条，属性 %d 条，事件码 %d 条".format(
                info.vendorExtensionId, info.operations.size, info.deviceProperties.size, info.events.size
            )
        )
        if (!CanonEosPtp.isCanonEos(info)) {
            onLog("注意：厂商扩展号不是佳能的 0x0B，按标准 PTP 处理，厂商功能不启用")
        }
        return capability(info)
    }

    suspend fun shutdown() {
        val s = session
        runCatching {
            if (s != null && device != null) {
                if (liveViewActive) stopLiveView()
                if (remotePrepared) {
                    runCatching { s.executeOperation(CanonEosOperationCode.SET_EVENT_MODE, listOf(0L)) }
                    runCatching { s.executeOperation(CanonEosOperationCode.SET_REMOTE_MODE, listOf(0L)) }
                }
            }
        }
        runCatching { s?.shutdown() }
        runCatching { transport?.close() }
        remotePrepared = false
        liveViewActive = false
        sensorGeometry = null
        transport = null
        session = null
        device = null
    }

    private fun requireSession(): PtpSession = session ?: throw PtpProtocolException("佳能会话还没打开")

    private fun requireInfo(): PtpDeviceInfo = device ?: throw PtpProtocolException("还没读到机身信息")

    /** 全部按机身自报推导，不做机型判断。 */
    fun capability(info: PtpDeviceInfo = requireInfo()): Capability = Capability(
        manufacturer = info.manufacturer,
        model = info.model,
        firmware = info.deviceVersion,
        isCanonEos = CanonEosPtp.isCanonEos(info),
        remoteRelease = CanonEosPtp.supportsRemoteRelease(info),
        autoFocus = CanonEosPtp.supportsAutofocus(info),
        liveView = CanonEosPtp.supportsLiveView(info),
        focusDrive = CanonEosPtp.supportsFocusDrive(info),
        tapFocus = CanonEosPtp.supportsTouchAutofocus(info),
        clickWhiteBalance = CanonEosPtp.supportsClickWhiteBalance(info),
        propertyControl = CanonEosPtp.supportsPropertyControl(info),
        textProperty = CanonEosPtp.supportsTextPropertyRead(info),
        standardCapture = info.supports(PtpOperationCode.INITIATE_CAPTURE),
        listObjects = info.supports(PtpOperationCode.GET_OBJECT_HANDLES),
        thumbnail = info.supports(PtpOperationCode.GET_THUMB),
        download = info.supports(PtpOperationCode.GET_OBJECT) || info.supports(PtpOperationCode.GET_PARTIAL_OBJECT),
        deletion = info.supports(PtpOperationCode.DELETE_OBJECT),
        clockSync = (CanonEosPtp.supportsPropertyControl(info) &&
            (CanonEosPropertyCode.UTC_TIME in info.deviceProperties ||
                CanonEosPropertyCode.CAMERA_TIME in info.deviceProperties)),
        operationCount = info.operations.size,
        propertyCount = info.deviceProperties.size,
        eventCount = info.events.size,
        operationCodes = info.operations.sorted(),
        propertyCodes = info.deviceProperties.sorted(),
        eventCodes = info.events.sorted(),
    )

    // ---- 远程模式与事件 ------------------------------------------------------

    /** 进入远程/事件模式。上游要求：0x9114(1) → 0x9115(1) → 排空一次事件。 */
    suspend fun ensureRemoteMode() {
        if (remotePrepared) return
        val info = requireInfo()
        if (!CanonEosPtp.supportsRemotePreparation(info)) {
            throw PtpProtocolException("机身没自报佳能远程/事件模式序列（0x9114/0x9115/0x9116），厂商功能不可用")
        }
        val s = requireSession()
        s.executeOperation(CanonEosOperationCode.SET_REMOTE_MODE, listOf(1L))
        try {
            s.executeOperation(CanonEosOperationCode.SET_EVENT_MODE, listOf(1L))
            drainEvents()
            remotePrepared = true
            onLog("已进入远程模式（事件已排空）")
        } catch (e: Exception) {
            runCatching { s.executeOperation(CanonEosOperationCode.SET_REMOTE_MODE, listOf(0L)) }
            throw e
        }
    }

    /** 排空一次事件队列（0x9116）。 */
    suspend fun drainEvents(): EventBatch {
        if (session == null) return EventBatch(emptyList(), emptyList(), false)
        val payload = runCatching {
            requireSession().executeDataInOperation(CanonEosOperationCode.GET_EVENT)
        }.getOrElse { e ->
            if (e is PtpResponseException && e.responseCode == PtpResponseCode.OPERATION_NOT_SUPPORTED) {
                remotePrepared = false
            }
            return EventBatch(emptyList(), emptyList(), false)
        }
        val updates = CanonEosPtp.propertyUpdates(payload).map {
            CanonEosPtpPropertyUpdate(it.propertyCode, it.currentValue, it.currentText, it.availableValues)
        }
        val requests = CanonEosPtp.objectTransferRequests(payload)
        val cardAdded = CanonEosPtp.containsCardCapturedObjectEvent(payload)
        if (updates.isNotEmpty()) {
            onLog("属性事件 %d 条：" + updates.joinToString(" ") {
                "0x%04X→%s".format(it.propertyCode, it.currentValue?.toString() ?: it.currentText ?: "—")
            })
        }
        return EventBatch(updates, requests, cardAdded)
    }

    // ---- 参数读写 ------------------------------------------------------------

    /** 把机身自报的每个属性都读一遍，组成本地列表。读不到的项跳过并汇总一条日志。 */
    suspend fun readSettings(): List<Setting> {
        val info = requireInfo()
        val s = requireSession()
        val out = ArrayList<Setting>(info.deviceProperties.size)
        var skipped = 0
        for (code in info.deviceProperties.sorted()) {
            val descriptor = runCatching { s.devicePropertyDescriptor(code) }.getOrNull()
            if (descriptor == null) { skipped++; continue }
            out += buildSetting(descriptor)
        }
        if (skipped > 0) onLog("有 $skipped 项属性描述读不到，已跳过（机身自己没给）")
        onLog("参数表：共 ${out.size} 项，其中可写 ${out.count { it.writable }} 项")
        return out
    }

    private fun buildSetting(descriptor: PtpDevicePropertyDescriptor): Setting {
        val code = descriptor.code
        val current = descriptor.currentValue
        val currentLong = asLong(current)
        val text = (current as? PtpPropertyValue.Text)?.value
        val choices = choicesOf(code, descriptor)
        val range = descriptor.form as? PtpPropertyForm.Range
        val known = CanonEosPtp.propertyValueBytes(code) != null
        val display = when {
            text != null -> text
            currentLong != null && CanonEosPtp.settingKey(code) != null ->
                CanonEosPtp.propertyLabel(code, currentLong)
            else -> runCatching { PtpStandardProperties.format(code, current) }.getOrNull()
                ?: (currentLong?.toString() ?: "—")
        }
        val isText = descriptor.dataType.isString || code in TEXT_PROPERTY_CODES
        return Setting(
            code = code,
            title = CanonLabels.title(code),
            group = CanonLabels.groupOf(code),
            display = display,
            currentRaw = currentLong,
            currentText = text,
            // 可写要同时满足：机身说可写，而且我们有把握把值写回去（有档位、有已知宽度、或是文本）。
            writable = descriptor.writable && (choices.isNotEmpty() || known || isText),
            choices = choices,
            isText = isText,
            min = range?.let { asLong(it.minimum) },
            max = range?.let { asLong(it.maximum) },
            step = range?.let { asLong(it.step) },
            dataType = descriptor.dataType.code,
        )
    }

    /** 档位来源：枚举表优先按机身自报值列，其次按范围展开，两者都没有就是只读回显。 */
    private fun choicesOf(code: Int, descriptor: PtpDevicePropertyDescriptor): List<Choice> {
        val fromForm: List<Choice> = when (val form = descriptor.form) {
            is PtpPropertyForm.Enumeration -> form.values.mapNotNull { v ->
                asLong(v)?.let { Choice(it, runCatching { PtpStandardProperties.format(code, v) }.getOrDefault(it.toString())) }
            }.distinctBy { it.value }

            is PtpPropertyForm.Range -> {
                val min = asLong(form.minimum) ?: return emptyList()
                val max = asLong(form.maximum) ?: return emptyList()
                val step = (asLong(form.step) ?: 1L).coerceAtLeast(1L)
                if (max < min || (max - min) / step > RANGE_LIMIT) return emptyList()
                generateSequence(min) { if (it + step <= max) it + step else null }
                    .take(RANGE_LIMIT.toInt())
                    .map { Choice(it, it.toString()) }
                    .toList()
            }

            else -> emptyList()
        }
        // 佳能已知码用上游档位表覆盖标签（枚举值仍必须是机身自报里出现过的）。
        if (CanonEosPtp.settingKey(code) != null && fromForm.isNotEmpty()) {
            val labelled = CanonEosPtp.propertyOptions(code, fromForm.map { it.value })
                .map { Choice(it.value, it.label) }
            if (labelled.isNotEmpty()) return labelled.distinctBy { it.value }
        }
        return fromForm
    }

    /**
     * 写一个数值档位。机身声明支持 0x9110 且上游宽度表里有这一码时走厂商通道，
     * 否则退回标准 0x1016。两条都没被声明就抛，绝不猜。
     */
    suspend fun writeSetting(code: Int, value: Long): String {
        val info = requireInfo()
        val s = requireSession()
        if (CanonEosPtp.supportsPropertyControl(info) &&
            CanonEosPtp.propertyValueBytes(code) != null
        ) {
            ensureRemoteMode()
            s.executeDataOutOperation(
                operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                payload = CanonEosPtp.propertyPayload(code, value),
            )
            val label = CanonEosPtp.propertyLabel(code, value)
            onLog("已写 0x%04X = %s（厂商 0x9110）".format(code, label))
            return label
        }
        if (info.supports(PtpOperationCode.SET_DEVICE_PROP_VALUE)) {
            val descriptor = s.devicePropertyDescriptor(code)
            s.setDevicePropertyValue(code, descriptor.dataType, valueFor(descriptor.dataType, value))
            val label = runCatching { PtpStandardProperties.format(code, valueFor(descriptor.dataType, value)) }
                .getOrDefault(value.toString())
            onLog("已写 0x%04X = $label（标准 0x1016）".format(code))
            return label
        }
        throw PtpProtocolException("机身既没声明 0x9110 也没声明 0x1016，这个码不可写")
    }

    /** 文本项（作者/版权/昵称等）：厂商通道用 ASCII，标准通道直接写字符串。 */
    suspend fun writeTextSetting(code: Int, text: String) {
        val info = requireInfo()
        val s = requireSession()
        if (CanonEosPtp.supportsTextMetadata(info)) {
            ensureRemoteMode()
            s.executeDataOutOperation(
                operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                payload = CanonEosPtp.textPropertyPayload(code, text),
            )
            onLog("已写文本 0x%04X = $text（厂商 0x9110）".format(code))
            return
        }
        if (info.supports(PtpOperationCode.SET_DEVICE_PROP_VALUE)) {
            val descriptor = s.devicePropertyDescriptor(code)
            s.setDevicePropertyValue(code, descriptor.dataType, PtpPropertyValue.Text(text))
            onLog("已写文本 0x%04X = $text（标准 0x1016）".format(code))
            return
        }
        throw PtpProtocolException("机身没声明可写文本属性的通道")
    }

    /** 只读回显项点一下：把当前值和可选值写进日志，方便逐台机型排查。 */
    suspend fun dumpOne(code: Int): Setting {
        val descriptor = requireSession().devicePropertyDescriptor(code)
        return buildSetting(descriptor)
    }

    // ---- 快门 / 对焦 ---------------------------------------------------------

    /** 单拍：半按→全按→反序释放，再等片子。 */
    suspend fun capture(waitMillis: Long = CAPTURE_TIMEOUT_MILLIS): CapturedPhoto? {
        val info = requireInfo()
        val s = requireSession()
        drainEvents()
        val hostTransfer = prepareCaptureDestination()
        if (CanonEosPtp.supportsRemoteRelease(info)) {
            ensureRemoteMode()
            s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_ON, listOf(1L, 0L))
            try {
                s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_ON, listOf(2L, 0L))
            } finally {
                runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(2L)) }
            }
            runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(1L)) }
        } else if (info.supports(PtpOperationCode.INITIATE_CAPTURE)) {
            s.initiateCapture()
        } else {
            throw PtpProtocolException("机身既没声明佳能遥控快门，也没声明标准 0x100E，无法触发拍摄")
        }
        return awaitCaptured(hostTransfer, waitMillis)
    }

    /** 半按（对焦/测光保持），立刻释放。 */
    suspend fun halfPress(holdMillis: Long = AUTOFOCUS_HOLD_MILLIS) {
        val s = requireSession()
        ensureRemoteMode()
        s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_ON, listOf(1L, 0L))
        try {
            delay(holdMillis)
            drainEvents()
        } finally {
            runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(1L)) }
        }
        drainEvents()
        onLog("半按一次并已释放")
    }

    /** Bulb 开始：只按下不释放。调用方务必配 stopBulb。 */
    suspend fun startBulb() {
        val s = requireSession()
        ensureRemoteMode()
        drainEvents()
        val hostTransfer = prepareCaptureDestination()
        s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_ON, listOf(1L, 0L))
        try {
            s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_ON, listOf(2L, 0L))
            bulbHostTransfer = hostTransfer
            bulbActive = true
            onLog("Bulb 已开始（保持按下）")
        } catch (e: Exception) {
            runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(2L)) }
            runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(1L)) }
            throw e
        }
    }

    /** Bulb 结束：反序释放，再等片子。 */
    suspend fun stopBulb(): CapturedPhoto? {
        val s = requireSession()
        if (!bulbActive) return null
        bulbActive = false
        val primary = runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(2L)) }
        runCatching { s.executeOperation(CanonEosOperationCode.REMOTE_RELEASE_OFF, listOf(1L)) }
        onLog("Bulb 已释放")
        if (primary.isFailure) onLog("释放全按阶段有异常：${primary.exceptionOrNull()?.message}")
        return awaitCaptured(bulbHostTransfer, CAPTURE_TIMEOUT_MILLIS)
    }

    private var bulbActive = false
    private var bulbHostTransfer = false

    /** AF-ON：对焦保持一小段后取消，取消路径不可被中断。 */
    suspend fun autoFocus() {
        val info = requireInfo()
        val s = requireSession()
        if (!CanonEosPtp.supportsAutofocus(info)) throw PtpProtocolException("机身没声明 0x9154/0x9160 对焦对")
        ensureRemoteMode()
        s.executeOperation(CanonEosOperationCode.DO_AF)
        try {
            delay(AUTOFOCUS_HOLD_MILLIS)
            drainEvents()
        } finally {
            runCatching { s.executeOperation(CanonEosOperationCode.AF_CANCEL) }
        }
        drainEvents()
        onLog("AF-ON 一次（已取消保持）")
    }

    /** 手动对焦微调。 */
    suspend fun driveLens(direction: FocusDriveDirection, step: FocusDriveStep) {
        val info = requireInfo()
        if (!CanonEosPtp.supportsFocusDrive(info)) throw PtpProtocolException("机身没声明 0x9155 镜头驱动")
        ensureRemoteMode()
        requireSession().executeOperation(
            CanonEosOperationCode.DRIVE_LENS,
            listOf(CanonEosPtp.focusDriveAmount(direction, step)),
        )
        drainEvents()
        val word = if (direction == FocusDriveDirection.NEAR) "近" else "远"
        onLog("手动对焦：向$word ${step.name.lowercase()} 一档")
    }

    /** 点对焦：需要机身声明 0x915B，且取景在跑（要传感器几何）。 */
    suspend fun tapFocus(normalX: Double, normalY: Double) {
        val info = requireInfo()
        if (!CanonEosPtp.supportsTouchAutofocus(info)) throw PtpProtocolException("机身没声明 0x915B 点对焦")
        val (x, y) = sensorCoordinates(normalX, normalY, "点对焦")
        ensureRemoteMode()
        requireSession().executeOperation(CanonEosOperationCode.TOUCH_AF_POSITION, listOf(TOUCH_AF_MODE, x, y))
        autoFocus()
        onLog("点对焦：传感器坐标 $x,$y")
    }

    /** 点白平衡：需要机身声明 0x9157。不额外发对焦指令。 */
    suspend fun clickWhiteBalance(normalX: Double, normalY: Double) {
        val info = requireInfo()
        if (!CanonEosPtp.supportsClickWhiteBalance(info)) throw PtpProtocolException("机身没声明 0x9157 点白平衡")
        val (x, y) = sensorCoordinates(normalX, normalY, "点白平衡")
        ensureRemoteMode()
        requireSession().executeOperation(CanonEosOperationCode.CLICK_WHITE_BALANCE, listOf(x, y))
        onLog("点白平衡：传感器坐标 $x,$y")
    }

    private fun sensorCoordinates(nx: Double, ny: Double, action: String): Pair<Long, Long> {
        if (!liveViewActive) throw PtpProtocolException("佳能 USB $action 需要取景正在运行")
        if (!nx.isFinite() || !ny.isFinite() || nx !in 0.0..1.0 || ny !in 0.0..1.0) {
            throw PtpProtocolException("佳能 USB $action 坐标要归一到 0.0~1.0")
        }
        val geometry = sensorGeometry ?: throw PtpProtocolException("还没从取景数据里读到传感器尺寸，$action 暂时不可用")
        val x = (nx * geometry.width).toInt().coerceIn(0, (geometry.width - 1).coerceAtLeast(0)).toLong()
        val y = (ny * geometry.height).toInt().coerceIn(0, (geometry.height - 1).coerceAtLeast(0)).toLong()
        return x to y
    }

    // ---- 取景 ----------------------------------------------------------------

    /** 打开取景：0xD1B1=1、0xD1B0=2（输出到主机）。第二步失败会把第一步回滚。 */
    suspend fun startLiveView() {
        val info = requireInfo()
        val s = requireSession()
        if (!CanonEosPtp.supportsLiveView(info)) throw PtpProtocolException("机身没声明取景（0x9153 + 0x9110）")
        ensureRemoteMode()
        s.executeDataOutOperation(
            operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
            payload = CanonEosPtp.uint16PropertyPayload(CanonEosPropertyCode.EVF_MODE, 1),
        )
        try {
            s.executeDataOutOperation(
                operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                payload = CanonEosPtp.uint32PropertyPayload(CanonEosPropertyCode.EVF_OUTPUT_DEVICE, 2L),
            )
            liveViewActive = true
            drainEvents()
            onLog("取景已打开（机身输出到手机）")
        } catch (e: Exception) {
            runCatching {
                s.executeDataOutOperation(
                    operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                    payload = CanonEosPtp.uint32PropertyPayload(CanonEosPropertyCode.EVF_OUTPUT_DEVICE, 0L),
                )
            }
            throw e
        }
    }

    suspend fun stopLiveView() {
        val s = session ?: return
        if (!liveViewActive) return
        liveViewActive = false
        runCatching {
            s.executeDataOutOperation(
                operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                payload = CanonEosPtp.uint32PropertyPayload(CanonEosPropertyCode.EVF_OUTPUT_DEVICE, 0L),
            )
        }
        runCatching {
            s.executeDataOutOperation(
                operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
                payload = CanonEosPtp.uint16PropertyPayload(CanonEosPropertyCode.EVF_MODE, 0),
            )
        }
        onLog("取景已关闭")
    }

    /** 取一帧。机身忙时会短退避重试（DEVICE_BUSY / 0xA102）。 */
    suspend fun liveViewFrame(): Frame {
        if (!liveViewActive) throw PtpProtocolException("取景没在跑")
        val s = requireSession()
        val deadline = System.currentTimeMillis() + VIEWFINDER_READY_TIMEOUT_MILLIS
        var retry = 5L
        while (true) {
            try {
                val payload = s.executeDataInOperation(
                    operationCode = CanonEosOperationCode.GET_VIEWFINDER_DATA,
                    parameters = listOf(CanonEosPtp.VIEWFINDER_REQUEST_BYTES, 0L, 0L),
                )
                val data = CanonEosPtp.liveViewData(payload)
                data.geometry?.let { sensorGeometry = it }
                return Frame(data.jpeg, sensorGeometry)
            } catch (e: PtpResponseException) {
                val retryable = e.responseCode == PtpResponseCode.DEVICE_BUSY ||
                    e.responseCode == CanonEosPtp.VIEWFINDER_NOT_READY_RESPONSE
                if (!retryable || System.currentTimeMillis() >= deadline) throw e
                delay(retry)
                retry = (retry + 5L).coerceAtMost(100L)
            }
        }
    }

    // ---- 拍摄目标与等片 ------------------------------------------------------

    /**
     * 主机转存准备：机身声明 0xD11C 且当前值就是"传到主机"时，
     * 把 PC 侧容量告知机身（0x911A），返回 true 表示本次走主机转存。
     */
    private suspend fun prepareCaptureDestination(): Boolean {
        val info = requireInfo()
        val s = requireSession()
        if (CanonEosPropertyCode.CAPTURE_DESTINATION !in info.deviceProperties) return false
        val current = runCatching {
            asLong(s.devicePropertyValue(CanonEosPropertyCode.CAPTURE_DESTINATION, PtpDataType(PtpDataType.UINT32)))
        }.getOrNull() ?: return false
        if (current != CanonEosPtp.CAPTURE_DESTINATION_HOST) return false
        runCatching {
            s.executeOperation(
                CanonEosOperationCode.PC_HDD_CAPACITY,
                listOf(PC_CAPACITY_LO, PC_CAPACITY_HI),
            )
        }.onFailure { onLog("告知主机容量失败（不阻断拍摄）：${it.message}") }
        onLog("本次拍摄目标：传到手机")
        return true
    }

    /** 等一张片子落地：优先事件里的转存请求，其次卡上新增对象。 */
    private suspend fun awaitCaptured(hostTransfer: Boolean, timeoutMillis: Long): CapturedPhoto? {
        val s = requireSession()
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val batch = drainEvents()
            // 机身发了"请主机来取"的事件：分块取回，再告 0x9117 传输完成。
            batch.transferRequests.firstOrNull()?.let { request ->
                val name = request.filename ?: "IMG_%08X.jpg".format(request.handle)
                val bytes = fetchByChunks(request.handle, request.sizeBytes)
                val confirmed = runCatching {
                    s.executeOperation(CanonEosOperationCode.TRANSFER_COMPLETE, listOf(request.handle))
                }
                if (confirmed.isFailure) onLog("传输完成回执失败（片子已到手）：${confirmed.exceptionOrNull()?.message}")
                return CapturedPhoto(name, bytes, hostTransfer, request.handle, request.sizeBytes)
            }
            if (batch.cardObjectAdded) {
                val entry = newestCardObject() ?: continue
                val bytes = runCatching { fetchWhole(entry.handle) }.getOrNull() ?: continue
                return CapturedPhoto(entry.name, bytes, false, entry.handle, entry.sizeBytes)
            }
            delay(60L)
        }
        onLog("等片超时（${timeoutMillis / 1000}s）：机身没发新增对象事件")
        return null
    }

    /** 分块读（GetPartialObject，1 MiB 一块），主机转存专用。 */
    private suspend fun fetchByChunks(handle: Long, declaredSize: Long): ByteArray {
        val s = requireSession()
        val total = if (declaredSize > 0L) declaredSize else runCatching { s.objectInfo(handle).sizeBytes }.getOrDefault(0L)
        if (total <= 0L) throw PtpProtocolException("机身没给这个对象的大小，取不了")
        val out = ByteArrayOutputStream(total.toInt().coerceAtMost(64 * 1024 * 1024))
        var offset = 0L
        while (offset < total) {
            val want = minOf(CHUNK_BYTES.toLong(), total - offset).toInt()
            val piece = s.partialObject(handle, offset, want)
            out.write(piece)
            offset += piece.size
            if (piece.size < want) break
        }
        val bytes = out.toByteArray()
        onLog("已取回 ${bytes.size} 字节（申报 $total）")
        return bytes
    }

    private suspend fun fetchWhole(handle: Long): ByteArray {
        val s = requireSession()
        val out = ByteArrayOutputStream()
        s.downloadObject(handle, out)
        return out.toByteArray()
    }

    private suspend fun newestCardObject(): FileEntry? {
        val s = requireSession()
        val storages = runCatching { s.storageIds() }.getOrDefault(emptyList())
        var best: FileEntry? = null
        for (storage in storages) {
            val handles = runCatching { s.objectHandles(storage) }.getOrDefault(emptyList())
            for (handle in handles.takeLast(LIST_SCAN_LIMIT)) {
                val entry = runCatching { objectEntry(handle) }.getOrNull() ?: continue
                if (best == null || entry.handle > best.handle) best = entry
            }
        }
        return best
    }

    // ---- 卡内文件 ------------------------------------------------------------

    suspend fun storages(): List<PtpStorageInfo> {
        val s = requireSession()
        return runCatching { s.storageIds().map { s.storageInfo(it) } }.getOrDefault(emptyList())
    }

    suspend fun listFiles(limit: Int = FILE_LIMIT): List<FileEntry> {
        val s = requireSession()
        val out = ArrayList<FileEntry>()
        for (storage in storages()) {
            val handles = runCatching { s.objectHandles(storage.storageId) }.getOrDefault(emptyList())
            handles.takeLast(limit).forEach { handle ->
                runCatching { objectEntry(handle) }.getOrNull()?.let { out += it }
            }
        }
        onLog("卡内文件：列出 ${out.size} 个")
        return out
    }

    /**
     * 只枚举对象号，不逐个取对象信息——图库要像尼康那样滑到哪一行才取哪一行的预览，
     * 一次列卡就发几百条 0x1008 会把连接拖死。
     */
    suspend fun listHandles(limit: Int = FILE_LIMIT, newestFirst: Boolean = true): List<Long> {
        val s = requireSession()
        val out = ArrayList<Long>()
        for (storage in storages()) {
            val handles = runCatching { s.objectHandles(storage.storageId) }.getOrDefault(emptyList())
            // 机身给的是按对象号升序的表，新片在尾部；倒序时先取尾部再翻回来
            out += if (newestFirst) handles.takeLast(limit).reversed() else handles.take(limit)
        }
        onLog("卡内对象：枚举 ${out.size} 个")
        return out
    }

    /** 单个对象的信息（大小、格式、尺寸），懒加载时按行取。 */
    suspend fun fileEntry(handle: Long): FileEntry = objectEntry(handle)

    /** 机身是否自报 0x100A 取缩略图；没报就一行预览都不取，界面留空位而不是发一条注定被拒的命令。 */
    suspend fun supportsThumbnail(): Boolean = requireInfo().supports(PtpOperationCode.GET_THUMB)

    private suspend fun objectEntry(handle: Long): FileEntry {
        val info = requireSession().objectInfo(handle)
        return FileEntry(
            handle = info.handle,
            name = info.filename.ifBlank { "%08X.img".format(info.handle) },
            sizeBytes = info.sizeBytes,
            objectFormat = info.objectFormat,
            width = info.imageWidth,
            height = info.imageHeight,
        )
    }

    suspend fun download(handle: Long): ByteArray = fetchWhole(handle)

    suspend fun thumbnail(handle: Long): ByteArray = requireSession().objectThumbnail(handle)

    suspend fun delete(handle: Long) {
        val info = requireInfo()
        if (!info.supports(PtpOperationCode.DELETE_OBJECT)) throw PtpProtocolException("机身没声明 0x100B，不删")
        requireSession().deleteObject(handle)
        onLog("已删除对象 0x%08X".format(handle))
    }

    // ---- 其它厂商动作 --------------------------------------------------------

    /** 录像开关：写 0xD1B8，Card=4 开、None=0 关。需机身先自报这两个值。 */
    suspend fun setMovieRecording(on: Boolean, available: List<Long>): String {
        val recording = if (on) CanonEosPtp.MOVIE_RECORD_TARGET_CARD else CanonEosPtp.MOVIE_RECORD_TARGET_NONE
        if (recording !in available) {
            throw PtpProtocolException("机身没把 ${if (on) "卡录像(4)" else "停止(0)"} 列为可选值，这次不写")
        }
        writeSetting(CanonEosPropertyCode.EVF_RECORD_STATUS, recording)
        return CanonEosPtp.propertyLabel(CanonEosPropertyCode.EVF_RECORD_STATUS, recording)
    }

    /** 时钟同步：优先 UTC 码，写 Unix 秒，等事件回读确认。 */
    suspend fun syncClock(): String {
        val info = requireInfo()
        val code = when {
            CanonEosPropertyCode.UTC_TIME in info.deviceProperties -> CanonEosPropertyCode.UTC_TIME
            CanonEosPropertyCode.CAMERA_TIME in info.deviceProperties -> CanonEosPropertyCode.CAMERA_TIME
            else -> throw PtpProtocolException("机身没自报 0xD17C/0xD113，不做时钟同步")
        }
        val now = System.currentTimeMillis() / 1000L
        ensureRemoteMode()
        drainEvents()
        requireSession().executeDataOutOperation(
            operationCode = CanonEosOperationCode.SET_DEVICE_PROP_VALUE_EX,
            payload = CanonEosPtp.uint32PropertyPayload(code, now),
        )
        val deadline = System.currentTimeMillis() + CLOCK_VERIFY_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            val hit = drainEvents().propertyUpdates.firstOrNull { it.propertyCode == code && it.currentValue != null }
            if (hit != null) {
                val diff = kotlin.math.abs((hit.currentValue ?: 0L) - now)
                if (diff <= 10L) {
                    onLog("机身时间已同步（回读差 ${diff}s）")
                    return diff.toString()
                }
            }
            delay(50L)
        }
        onLog("时钟同步没等到确认事件（写下去了，但机身没回报新值）")
        return "未确认"
    }

    // ---- 小工具 --------------------------------------------------------------

    private fun asLong(value: PtpPropertyValue): Long? = when (value) {
        is PtpPropertyValue.Signed -> value.value
        is PtpPropertyValue.Unsigned -> value.value.toLong()
        is PtpPropertyValue.Sequence -> value.values.firstOrNull()?.let { asLong(it) }
        else -> null
    }

    private fun valueFor(dataType: PtpDataType, raw: Long): PtpPropertyValue {
        val signed = when (dataType.elementCode) {
            PtpDataType.INT8, PtpDataType.INT16, PtpDataType.INT32, PtpDataType.INT64 -> true
            else -> false
        }
        val single: PtpPropertyValue = if (signed) PtpPropertyValue.Signed(raw) else PtpPropertyValue.Unsigned(raw.toULong())
        return if (dataType.isArray) PtpPropertyValue.Sequence(listOf(single)) else single
    }

    companion object {
        private const val CAPTURE_TIMEOUT_MILLIS = 90_000L
        private const val AUTOFOCUS_HOLD_MILLIS = 350L
        private const val TOUCH_AF_MODE = 3L
        private const val CHUNK_BYTES = 1 * 1024 * 1024
        private const val FILE_LIMIT = 120
        private const val LIST_SCAN_LIMIT = 120
        private const val RANGE_LIMIT = 256L
        private const val CLOCK_VERIFY_TIMEOUT_MILLIS = 3_000L
        private const val VIEWFINDER_READY_TIMEOUT_MILLIS = 5_000L
        private const val PC_CAPACITY_LO = 0x0000_0000L
        private const val PC_CAPACITY_HI = 0x0000_0000L
        private val TEXT_PROPERTY_CODES = setOf(
            CanonEosPropertyCode.OWNER,
            CanonEosPropertyCode.ARTIST,
            CanonEosPropertyCode.COPYRIGHT,
            CanonEosPropertyCode.CAMERA_NICKNAME,
            CanonEosPropertyCode.LENS_NAME,
        )
    }
}
