package com.spektralab.android.data.tether.sony

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 本文件为**本仓自写**（非移植）。
 *
 * 为什么要有这一份、而不直接用 [PtpConstants] 里那批 `PROP_SONY_*`：
 * argallo 的上游只在 a6600 上实测过，它的属性码表里有几个**标签是错的**（下表逐条给出处）。
 * 那批常量在它自己仓库里只声明、零调用，所以从没被真机证伪过；而我们打算把它们显示到界面上，
 * 就必须按权威源重建。裁决依据 = libgphoto2 `camlibs/ptp2/ptp.h`
 * （提交 `ce6c5f7c7fdde404e9897f618df6168c01df70f5`）的 `PTP_DPC_SONY_*` 官方名表：
 *
 * ```
 * 0xD218  argallo: F_NUMBER(光圈)   官方: BatteryLevel        → 错；真光圈是 0xD216 ExposeIndex
 * 0xD21D  argallo: SHUTTER_SPEED    官方: MovieRecordingState → 错；真快门是 0xD20D/0xD229
 * 0xD210  argallo: EXPOSURE_MODE    官方: CCFilter            → 错
 * 0xD2C7  argallo: AF_STATUS        官方: RequestOneShooting  → 错
 * 0xD2C8  argallo: PHOTO_CAPTURE    官方: MovieRecButtonHold  → 错且危险：照它发等于在按录像键
 * 0xD208  argallo: FOCUS_MODE       官方: 表里没有这个码      → 无出处；对焦模式用 0xD007
 * 0xD21E / 0xD221 / 0xD222 / 0xD25A / 0xD2C1 / 0xD2C2 / 0xD215 → 官方名与 argallo 语义一致，可用
 * ```
 *
 * 分工因此很明确：**会话、SDIO 握手、快门、取景、下载这些机制照用上游 [SonyPtpCamera]**
 * （那部分被 a6600 实测过），但**凡是要往界面显示、或要按语义写入的属性码一律走本表**。
 *
 * 机型口径（R6II 那套纪律延用）：a6700 / ZV-E10 / A7C2 都不写 if 分支；
 * 机身在 `0x9209` 快照里报上来的码才显示、才允许写，报不上来的既不上界面也不发指令。
 */

/** 索尼厂商操作码，取自 libgphoto2 `ptp.h` 的 `PTP_OC_SONY_*`。 */
object SonyOpCode {
    const val SDIO_CONNECT = 0x9201
    const val SDIO_GET_EXT_DEVICE_INFO = 0x9202
    const val GET_DEVICE_PROP_DESC = 0x9203
    const val GET_DEVICE_PROP_VALUE = 0x9204
    const val SET_CONTROL_DEVICE_A = 0x9205     // 写设置值
    const val GET_CONTROL_DEVICE_DESC = 0x9206
    const val SET_CONTROL_DEVICE_B = 0x9207     // 按钮类动作
    const val GET_ALL_DEVICE_PROP_INFO = 0x9209 // 全量属性快照，本层主数据源
    const val SDIO_OPEN_SESSION = 0x9210
    const val GET_PARTIAL_LARGE_OBJECT = 0x9211
    const val SET_CONTENTS_TRANSFER_MODE = 0x9212

    /** 0x9202 的取值，上游用 `0xC8`(EXT_PTP2) 取到机型名。 */
    const val EXT_DEVICE_INFO_PTP2 = 0xC8
}

/** 索尼专有属性码，命名与 libgphoto2 官方名一一对应。 */
object SonyPropCode {
    const val FOCUS_MODE_SETTING = 0xD007        // FocusModeSetting
    const val IMAGE_STABILIZATION = 0xD0D9       // ImageStabilization
    const val SILENT_MODE = 0xD0DB               // SilentMode
    const val SHUTTER_TYPE = 0xD0DF              // ShutterType
    const val DPC_COMPENSATION = 0xD200          // DPCCompensation
    const val D_RANGE_OPTIMIZE = 0xD201          // DRangeOptimize
    const val IMAGE_SIZE = 0xD203                // ImageSize
    const val SHUTTER_SPEED = 0xD20D             // ShutterSpeed
    const val BATTERY_LEVEL_INDICATOR = 0xD20E   // BatteryLevelIndicator
    const val COLOR_TEMP = 0xD20F                // ColorTemp
    const val CC_FILTER = 0xD210                 // CCFilter
    const val ASPECT_RATIO = 0xD211              // AspectRatio
    const val FOCUS_FOUND = 0xD213               // FocusFound
    const val OBJECT_IN_MEMORY = 0xD215          // ObjectInMemory（有新片待取）
    const val EXPOSE_INDEX = 0xD216              // ExposeIndex —— 这才是光圈
    const val AE_LOCK_INDICATION = 0xD217        // AELockIndication
    const val BATTERY_LEVEL = 0xD218             // BatteryLevel
    const val SENSOR_CROP = 0xD219               // SensorCrop
    const val PICTURE_EFFECT = 0xD21B            // PictureEffect
    const val AB_FILTER = 0xD21C                 // ABFilter
    const val MOVIE_RECORDING_STATE = 0xD21D     // MovieRecordingState
    const val ISO = 0xD21E                       // ISO
    const val FE_LOCK_INDICATION = 0xD21F        // FELockIndication
    const val LIVEVIEW_STATUS = 0xD221           // LiveViewStatus
    const val STILL_IMAGE_STORE_DEST = 0xD222    // StillImageStoreDestination
    const val DATE_TIME_SET = 0xD223             // DateTimeSet
    const val EXPOSURE_COMPENSATION = 0xD224     // ExposureCompensation
    const val ISO2 = 0xD226                      // ISO2
    const val FORMAT_MEDIA_STATUS = 0xD227       // FormatMediaStatus
    const val SHUTTER_SPEED2 = 0xD229            // ShutterSpeed2
    const val FOCUS_AREA = 0xD22C                // FocusArea
    const val MANUAL_FOCUS_ADJUST_ENABLE = 0xD235// ManualFocusAdjustEnableStatus
    const val PICTURE_PROFILE = 0xD23F           // PictureProfile
    const val CREATIVE_STYLE = 0xD240            // CreativeStyle
    const val FILE_FORMAT_MOVIE = 0xD241         // FileFormatMovie
    const val RECORDING_SETTING_MOVIE = 0xD242   // RecordingSettingMovie
    const val DEVICE_OVERHEAT_STATUS = 0xD251    // DeviceOverheatStatus
    const val MEDIA_SLOT1_STATUS = 0xD248        // MediaSLOT1Status
    const val MEDIA_SLOT1_REMAINING = 0xD249     // MediaSLOT1RemainingShots
    const val MEDIA_SLOT2_STATUS = 0xD256        // MediaSLOT2Status
    const val MEDIA_SLOT2_REMAINING = 0xD257     // MediaSLOT2RemainingShots
    const val PRIORITY_MODE = 0xD25A             // PriorityMode
    const val JPEG_QUALITY = 0xD252              // JpegQuality
    const val COMPRESSION_SETTING = 0xD253       // CompressionSetting
    const val AF_TRACKING_SENSITIVITY = 0xD255   // AFTrackingSensitivity
    const val LIVEVIEW_AREA = 0xD267             // LiveViewArea
    const val PC_SAVE_IMAGE_SIZE = 0xD268        // PcSaveImageSize
    const val PC_SAVE_IMAGE_FORMAT = 0xD269      // PcSaveImageFormat
    const val LIVEVIEW_IMAGE_QUALITY = 0xD26A    // LiveViewImageQuality
    const val CUSTOM_WB_CAPTURE_AREA = 0xD26B    // CustomWBCaptureArea
    const val CUSTOM_WB_EXECUTION_STATE = 0xD270 // CustomWBExecutionState
    const val SETTINGS_SAVE_ENABLE = 0xD271      // SettingsSaveEnable
    const val SETTINGS_READ_ENABLE = 0xD272      // SettingsReadEnable
    // 按钮类：只能「按」，不是可保存设定，要发得走 SET_CONTROL_DEVICE_B。
    const val SHUTTER_HALF_RELEASE = 0xD2C1
    const val SHUTTER_RELEASE = 0xD2C2
    const val AE_L_BUTTON = 0xD2C3
    const val AF_L_BUTTON = 0xD2C4
    const val RELEASE_LOCK = 0xD2C5
    const val REQUEST_ONE_SHOOTING = 0xD2C7
    const val MOVIE_REC_BUTTON_HOLD = 0xD2C8
    const val FEL_BUTTON = 0xD2C9
    const val FORMAT_MEDIA_BUTTON = 0xD2CA
    const val MANUAL_FOCUS_ADJUST = 0xD2D1
    const val FOCUS_STEP_NEAR = 0xD2D7
    const val FOCUS_STEP_FAR = 0xD2D8
    const val AWB_L_BUTTON = 0xD2D9
    const val AF_AREA_POSITION = 0xD2DC          // AFAreaPosition —— 点对焦
    const val ZOOM_OPERATION = 0xD2DD
    const val REMOTE_TOUCH = 0xD2E4              // RemoteTouch
    const val REMOTE_TOUCH_CANCEL = 0xD2E5
    const val FORMAT_MEDIA_CARD = 0xD2E2

    /** 主机优先（PriorityMode）：置位后机身把控制权交给手机，收尾必须释放，否则相机会一直「被占用」。 */
    const val PRIORITY_MODE_PC = 1
    const val PRIORITY_MODE_RELEASE = 0

    /** StillImageStoreDestination：1=只存机身/PC 侧，16=存存储卡，17=两者都存。取值口径照上游 argallo 实测。 */
    const val STORE_PC = 1
    const val STORE_CARD = 16
    const val STORE_BOTH = 17
}

/** 索尼快照里 `GetSet` / `IsEnabled` 的含义，逐条照 libgphoto2 `ptp_unpack_Sony_DPD`。 */
object SonyDpdFlag {
    const val GETSET_GET = 0x00
    const val GETSET_GETSET = 0x01

    /** bit7 置位 = 这是「控制量」（可发），低字节区分类型：0x81 按钮 / 0x82 档位 / 0x83 锁定 / 0x84 变量。 */
    const val GETSET_CONTROL_BIT = 0x80

    /** 快照第 5 字节：0=灰掉、1=可用、2=只读显示。 */
    const val ENABLED_DISABLED = 0
    const val ENABLED_ON = 1
    const val ENABLED_DISPLAY_ONLY = 2

    fun controlKind(getSet: Int): String? = when (getSet and 0x0F) {
        0x01 -> "按钮"
        0x02 -> "档位"
        0x03 -> "锁定"
        0x04 -> "变量"
        else -> if ((getSet and GETSET_CONTROL_BIT) != 0) "控制" else null
    }
}

/** 一条解析出来的索尼属性描述。 */
data class SonyDescriptor(
    val code: Int,
    val dataType: Int,
    val getSet: Int,
    val enabled: Int,
    val currentRaw: Long?,
    val currentText: String?,
    /** 枚举档位（已按 [SonyPropValue.format] 成人话）。空表示界面没有可选项。 */
    val options: List<SonyOption>,
    /** 当前值落在哪一档；null = 当前值不在档位表里。 */
    val currentOption: SonyOption?,
) {
    /**
     * 能不能写。**两条同时成立**才算可写，缺一不可：
     * 1. 它是带 bit7 的控制量，或快照说它「可用」；
     * 2. 可选项时它得有档位表，控制量则不论。
     *
     * 刻意不把 `getSet` 单独当门禁：libgphoto2 在 mode2 的老机型上，很多**确实可写**的项
     * （它举了 ISO 的例子）初始 GetSet 是 0，官方是靠一张白名单兜的。我们没有那张表，
     * 所以对这类项按 `enabled` 放行、让机身的写响应去否决——
     * 这既避开了 r58 已否决的「拿描述只读位当可写门禁」，也不会把能用的功能藏起来。
     */
    val writable: Boolean
        get() = (getSet and SonyDpdFlag.GETSET_CONTROL_BIT) != 0 ||
            (enabled == SonyDpdFlag.ENABLED_ON &&
                (getSet == SonyDpdFlag.GETSET_GETSET || options.isNotEmpty()))

    /** 按钮类只能发一次，不该当可保存项摆进参数设置。 */
    val isButton: Boolean
        get() = (getSet and SonyDpdFlag.GETSET_CONTROL_BIT) != 0 && (getSet and 0x0F) == 0x01

    val controlKind: String? get() = SonyDpdFlag.controlKind(getSet)

    fun codeText(): String = "0x%04X".format(code)
}

data class SonyOption(val label: String, val raw: Long)

/** 数值读法。只对**有出处**的换算做格式化，其余一律原样报数，绝不猜。 */
object SonyPropValue {

    /**
     * 快门/光圈在索尼侧是**厂商自定义编码**（快门是 1/8 挡序号、光圈是 ExposeIndex 索引），
     * 官方那张序号→人类读法的映射是**机型相关**的，没有真机我无法核实，
     * 所以这里刻意不做映射：档位怎么报就怎么显示，真机抓到映射后再在这一处补，
     * 不在多处埋换算表。
     */
    fun format(code: Int, raw: Long): String = when (code) {
        SonyPropCode.EXPOSURE_COMPENSATION -> {
            // ExposureCompensation 官方为百分之一 EV 的有符号值。
            val ev = raw / 100.0
            "%s%.2fEV".format(if (ev > 0) "+" else if (ev < 0) "-" else "", kotlin.math.abs(ev))
        }

        SonyPropCode.BATTERY_LEVEL, SonyPropCode.BATTERY_LEVEL_INDICATOR -> "$raw%"

        SonyPropCode.OBJECT_IN_MEMORY -> {
            // 低字节是队列张数，0x80 位表示「有新片可取」，照上游 argallo 已实测的拆法。
            val count = (raw and 0xFF).toInt()
            val ready = ((raw shr 8) and 0xFF) == 0x80L
            "${count}张" + if (ready) "（待取）" else ""
        }

        SonyPropCode.MEDIA_SLOT1_REMAINING, SonyPropCode.MEDIA_SLOT2_REMAINING -> "${raw}张"
        else -> "$raw"
    }

    /** 区间类只在这几项展开成可选档位，其余报端点不编档位表。 */
    fun expandsRange(code: Int): Boolean = code == SonyPropCode.EXPOSURE_COMPENSATION ||
        code == SonyPropCode.COLOR_TEMP
}

/**
 * 解析 `0x9209` 全量属性快照。字段偏移与宽度取自 libgphoto2 `ptp_unpack_Sony_DPD`（LGPL 源，
 * **只取其事实，不搬它的代码**）：
 *
 * ```
 * 整体 = [u32 条目数][u32 保留]，其后若干条**变长**记录：
 *   +0 u16 DevicePropCode  +2 u16 DataType  +4 u8 GetSet  +5 u8 IsEnabled
 *   +6 DV FactoryValue  … DV CurrentValue  … u8 FormFlag（0 无 / 1 区间 / 2 枚举）+ 表单
 * DataType：1/2→1B，3/4→2B，5/6→4B，7/8→8B，0xFFFF→字符串（u8 字符数 + UTF-16LE）
 * ```
 *
 * 唯一没被两家源对齐的是 FormFlag 那个字节究竟夹在两个值中间、还是跟在 CurrentValue 之后：
 * libgphoto2 是「之后」，argallo 注释写「中间」（但它自己的代码也没按注释跳）。
 * 没真机可验就不选边——**两种布局各解一遍，谁把缓冲区吃得干净、条目数又与头部声明相符就用谁**；
 * 都不自洽返回空表并标 `none`，让界面显示「未读到」而不是编出错位值。
 * r41 那次「光圈 F460.8 / 快门 1.6s」就是这么来的，宁可空也不要假。
 */
object SonyDpdBlob {

    /** 本次解析采用的布局口径，写进日志便于真机核对。 */
    var lastLayout: String = "none"
        private set

    /** 头部之后被吃掉的字节数与总长之差，真机排查用（0 = 严丝合缝）。 */
    var lastGap: Int = 0
        private set

    private const val HEADER_BYTES = 8
    private const val DT_INT8 = 0x0001
    private const val DT_UINT8 = 0x0002
    private const val DT_INT16 = 0x0003
    private const val DT_UINT16 = 0x0004
    private const val DT_INT32 = 0x0005
    private const val DT_UINT32 = 0x0006
    private const val DT_INT64 = 0x0007
    private const val DT_UINT64 = 0x0008
    private const val DT_STRING = 0xFFFF
    private const val FORM_NONE = 0
    private const val FORM_RANGE = 1
    private const val FORM_ENUM = 2
    private const val MAX_ENTRIES = 4096
    private const val MAX_FORM_VALUES = 512

    fun parse(data: ByteArray): List<SonyDescriptor> {
        lastLayout = "none"
        lastGap = data.size
        if (data.size <= HEADER_BYTES) return emptyList()
        val declared = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).int
        val candidates = listOf("dpd-after" to false, "dpd-between" to true)
        var winner: List<SonyDescriptor>? = null
        var winnerScore = -1
        var winnerLayout = "none"
        var winnerGap = data.size
        for ((name, flagBetween) in candidates) {
            val walked = runCatching { walk(data, flagBetween) }.getOrNull() ?: continue
            val (list, consumed) = walked
            if (list.isEmpty()) continue
            val gap = data.size - consumed
            // 严丝合缝 = 2；差几字节但条目数对得上 = 1；否则 0（不可信）。
            val score = when {
                gap == 0 -> if (declared in 1..MAX_ENTRIES && declared == list.size) 2 else 2
                gap in 1..8 -> 1
                else -> 0
            }
            if (score > winnerScore) {
                winnerScore = score
                winner = list
                winnerLayout = name
                winnerGap = gap
            }
        }
        if (winnerScore <= 0 || winner == null) return emptyList()
        lastLayout = "$winnerLayout(gap=$winnerGap)"
        return winner!!
    }

    private fun walk(data: ByteArray, flagBetween: Boolean): Pair<List<SonyDescriptor>, Int> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(HEADER_BYTES)
        val out = ArrayList<SonyDescriptor>()
        while (buf.remaining() >= 6 && out.size < MAX_ENTRIES) {
            val parsed = readOne(buf, flagBetween) ?: break
            out += parsed
        }
        return out to buf.position()
    }

    private fun readOne(buf: ByteBuffer, flagBetween: Boolean): SonyDescriptor? {
        val code = buf.short.toInt() and 0xFFFF
        val dataType = buf.short.toInt() and 0xFFFF
        val getSet = buf.get().toInt() and 0xFF
        val enabled = buf.get().toInt() and 0xFF
        if (dataType == DT_STRING) {
            readString(buf) ?: return null            // Factory
            val current = readString(buf) ?: return null
            val flag = if (buf.remaining() >= 1) buf.get().toInt() and 0xFF else FORM_NONE
            val options = if (flag == FORM_ENUM) readEnumStrings(buf) else emptyList()
            return SonyDescriptor(
                code, dataType, getSet, enabled, null, current, options,
                options.firstOrNull { it.label == current },
            )
        }
        val width = widthOf(dataType) ?: return null
        readValue(buf, width) ?: return null          // Factory，界面不用
        if (flagBetween) {
            val flag = if (buf.remaining() >= 1) buf.get().toInt() and 0xFF else return null
            val current = readValue(buf, width) ?: return null
            return numeric(code, dataType, getSet, enabled, current, flag, buf, width)
        }
        val current = readValue(buf, width) ?: return null
        val flag = if (buf.remaining() >= 1) buf.get().toInt() and 0xFF else return null
        return numeric(code, dataType, getSet, enabled, current, flag, buf, width)
    }

    private fun numeric(
        code: Int,
        dataType: Int,
        getSet: Int,
        enabled: Int,
        current: Long,
        flag: Int,
        buf: ByteBuffer,
        width: Int,
    ): SonyDescriptor? {
        val options = when (flag) {
            FORM_NONE -> emptyList()
            FORM_RANGE -> readRange(buf, width, code) ?: return null
            FORM_ENUM -> readEnum(buf, width, code) ?: return null
            else -> return null // 未知 form 类型，整条不信
        }
        return SonyDescriptor(
            code, dataType, getSet, enabled, current,
            SonyPropValue.format(code, current), options,
            options.firstOrNull { it.raw == current },
        )
    }

    private fun widthOf(dataType: Int): Int? = when (dataType) {
        DT_INT8, DT_UINT8 -> 1
        DT_INT16, DT_UINT16 -> 2
        DT_INT32, DT_UINT32 -> 4
        DT_INT64, DT_UINT64 -> 8
        else -> null
    }

    private fun readValue(buf: ByteBuffer, width: Int): Long? {
        if (buf.remaining() < width) return null
        return when (width) {
            1 -> buf.get().toLong()
            2 -> buf.short.toLong()
            4 -> buf.int.toLong()
            else -> buf.long
        }
    }

    private fun readString(buf: ByteBuffer): String? {
        if (buf.remaining() < 1) return null
        val chars = buf.get().toInt() and 0xFF
        if (chars == 0) return ""
        if (buf.remaining() < chars * 2) return null
        val text = StringBuilder()
        repeat(chars) {
            val c = buf.short
            if (c.toInt() != 0) text.append(c.toInt().toChar())
        }
        return text.toString()
    }

    private fun readEnumStrings(buf: ByteBuffer): List<SonyOption> {
        if (buf.remaining() < 2) return emptyList()
        val count = buf.short.toInt() and 0xFFFF
        if (count <= 0 || count > MAX_FORM_VALUES) return emptyList()
        val list = ArrayList<SonyOption>(count)
        repeat(count) {
            val s = readString(buf) ?: return emptyList()
            list += SonyOption(s, 0L)
        }
        return list
    }

    private fun readEnum(buf: ByteBuffer, width: Int, code: Int): List<SonyOption>? {
        if (buf.remaining() < 2) return null
        val count = buf.short.toInt() and 0xFFFF
        if (count <= 0 || count > MAX_FORM_VALUES) return null
        val list = ArrayList<SonyOption>(count)
        repeat(count) {
            val raw = readValue(buf, width) ?: return null
            list += SonyOption(SonyPropValue.format(code, raw), raw)
        }
        return list
    }

    private fun readRange(buf: ByteBuffer, width: Int, code: Int): List<SonyOption>? {
        val min = readValue(buf, width) ?: return null
        val max = readValue(buf, width) ?: return null
        val step = readValue(buf, width) ?: return null
        if (max < min) return null
        if (!SonyPropValue.expandsRange(code) || step <= 0 || (max - min) / step > 64) {
            // 没有明确换算关系的区间只报端点，不凭空造档位。
            return listOf(SonyOption("${SonyPropValue.format(code, min)}~${SonyPropValue.format(code, max)}", min))
        }
        val list = ArrayList<SonyOption>()
        var v = min
        var guard = 0
        while (v <= max && guard <= 64) {
            list += SonyOption(SonyPropValue.format(code, v), v)
            v += step
            guard++
        }
        return list
    }
}

/**
 * 属性码 → 界面标题。口径与佳能线一致：**表外的码不丢弃**，退化成 `官方名 + 码值`，
 * 机身多报的东西一定看得见，只是名字没那么好听。
 */
object SonyPropLabels {

    private val TITLE = linkedMapOf(
        SonyPropCode.FOCUS_MODE_SETTING to "对焦模式",
        SonyPropCode.IMAGE_STABILIZATION to "防抖",
        SonyPropCode.SILENT_MODE to "静音拍摄",
        SonyPropCode.SHUTTER_TYPE to "快门类型",
        SonyPropCode.DPC_COMPENSATION to "D-Optimized 补偿",
        SonyPropCode.D_RANGE_OPTIMIZE to "动态范围优化",
        SonyPropCode.IMAGE_SIZE to "图像尺寸",
        SonyPropCode.SHUTTER_SPEED to "快门速度",
        SonyPropCode.SHUTTER_SPEED2 to "快门速度（细档）",
        SonyPropCode.BATTERY_LEVEL_INDICATOR to "电量档位",
        SonyPropCode.BATTERY_LEVEL to "电量",
        SonyPropCode.COLOR_TEMP to "色温",
        SonyPropCode.CC_FILTER to "色彩补偿滤镜",
        SonyPropCode.AB_FILTER to "A/B 色彩偏移",
        SonyPropCode.ASPECT_RATIO to "宽高比",
        SonyPropCode.FOCUS_FOUND to "合焦提示",
        SonyPropCode.OBJECT_IN_MEMORY to "待取照片",
        SonyPropCode.EXPOSE_INDEX to "光圈",
        SonyPropCode.AE_LOCK_INDICATION to "AE 锁定",
        SonyPropCode.FE_LOCK_INDICATION to "FE 锁定",
        SonyPropCode.AWB_L_BUTTON to "AWB 锁定",
        SonyPropCode.SENSOR_CROP to "传感器裁切",
        SonyPropCode.PICTURE_EFFECT to "照片效果",
        SonyPropCode.MOVIE_RECORDING_STATE to "录像状态",
        SonyPropCode.ISO to "感光度",
        SonyPropCode.ISO2 to "感光度（细档）",
        SonyPropCode.LIVEVIEW_STATUS to "取景状态",
        SonyPropCode.STILL_IMAGE_STORE_DEST to "存储位置",
        SonyPropCode.DATE_TIME_SET to "日期时间",
        SonyPropCode.EXPOSURE_COMPENSATION to "曝光补偿",
        SonyPropCode.FORMAT_MEDIA_STATUS to "格式化状态",
        SonyPropCode.FOCUS_AREA to "对焦区域",
        SonyPropCode.MANUAL_FOCUS_ADJUST_ENABLE to "手动对焦可调",
        SonyPropCode.PICTURE_PROFILE to "图片配置档",
        SonyPropCode.CREATIVE_STYLE to "创意风格",
        SonyPropCode.FILE_FORMAT_MOVIE to "录像文件格式",
        SonyPropCode.RECORDING_SETTING_MOVIE to "录像设置",
        SonyPropCode.MEDIA_SLOT1_STATUS to "卡槽 1 状态",
        SonyPropCode.MEDIA_SLOT1_REMAINING to "卡槽 1 可拍",
        SonyPropCode.MEDIA_SLOT2_STATUS to "卡槽 2 状态",
        SonyPropCode.MEDIA_SLOT2_REMAINING to "卡槽 2 可拍",
        SonyPropCode.DEVICE_OVERHEAT_STATUS to "机身过热",
        SonyPropCode.PRIORITY_MODE to "主机优先",
        SonyPropCode.JPEG_QUALITY to "JPEG 画质",
        SonyPropCode.COMPRESSION_SETTING to "压缩方式",
        SonyPropCode.AF_TRACKING_SENSITIVITY to "AF 追踪灵敏度",
        SonyPropCode.LIVEVIEW_AREA to "取景区域",
        SonyPropCode.PC_SAVE_IMAGE_SIZE to "传主机尺寸",
        SonyPropCode.PC_SAVE_IMAGE_FORMAT to "传主机格式",
        SonyPropCode.LIVEVIEW_IMAGE_QUALITY to "取景画质",
        SonyPropCode.CUSTOM_WB_CAPTURE_AREA to "自定义白平衡区域",
        SonyPropCode.CUSTOM_WB_EXECUTION_STATE to "自定义白平衡状态",
        SonyPropCode.SETTINGS_SAVE_ENABLE to "设置保存",
        SonyPropCode.SETTINGS_READ_ENABLE to "设置读取",
        SonyPropCode.SHUTTER_HALF_RELEASE to "半按快门",
        SonyPropCode.SHUTTER_RELEASE to "全按快门",
        SonyPropCode.AE_L_BUTTON to "AE-L 按钮",
        SonyPropCode.AF_L_BUTTON to "AF-L 按钮",
        SonyPropCode.RELEASE_LOCK to "释放锁定",
        SonyPropCode.REQUEST_ONE_SHOOTING to "请求拍摄一张",
        SonyPropCode.MOVIE_REC_BUTTON_HOLD to "录像按钮",
        SonyPropCode.FEL_BUTTON to "FE-L 按钮",
        SonyPropCode.FORMAT_MEDIA_BUTTON to "格式化（按钮）",
        SonyPropCode.MANUAL_FOCUS_ADJUST to "手动对焦微调",
        SonyPropCode.FOCUS_STEP_NEAR to "对焦向近",
        SonyPropCode.FOCUS_STEP_FAR to "对焦向远",
        SonyPropCode.AF_AREA_POSITION to "对焦点位置",
        SonyPropCode.ZOOM_OPERATION to "变焦",
        SonyPropCode.REMOTE_TOUCH to "触屏动作",
        SonyPropCode.REMOTE_TOUCH_CANCEL to "取消触屏动作",
        SonyPropCode.FORMAT_MEDIA_CARD to "格式化存储卡",
    )

    /** 表外码的兜底名（libgphoto2 官方名），完整表见 ptp.h，不在代码里铺 200 余行。 */
    private val OFFICIAL = mapOf(
        0xD001 to "IrisModeSetting", 0xD004 to "FocalDistanceInMeter", 0xD005 to "FocalDistanceInFeet",
        0xD006 to "FocalDistanceUnitSetting", 0xD156 to "ShutterLagTiming", 0xD214 to "Zoom",
        0xD22D to "FocusMagnifierStatus", 0xD22F to "CurrentFocusMagnifierRatio",
        0xD230 to "FocusMagnifierPosition", 0xD231 to "LiveViewSettingEffect",
        0xD239 to "PixelShiftShootingMode2", 0xD23A to "PixelShiftShootingNumber",
        0xD23B to "PixelShiftShootingInterval", 0xD23C to "PixelShiftShootingStatus",
        0xD23D to "PixelShiftShootingProgress", 0xD24A to "MediaSLOT1ShootingTime",
        0xD24C to "FocalPosition", 0xD24E to "AWBLockIndication", 0xD24F to "IntervalRECModel",
        0xD250 to "IntervalRECStatus", 0xD254 to "FocusMagnifierSetting",
        0xD258 to "MediaSLOT2ShootingTime", 0xD25B to "ZoomEnableStatus", 0xD25C to "ZoomScale",
        0xD25D to "ZoomBarInformation", 0xD25E to "ZoomSpeedRange", 0xD25F to "ZoomSetting",
        0xD260 to "ZoomTypeStatus", 0xD262 to "WirelessFlashSetting", 0xD263 to "RedEyeReduction",
        0xD264 to "RemoteControlRestrictionStatus", 0xD26C to "CustomWBCaptureFrameSize",
        0xD26D to "CustomWBCaptureStandbyEnable", 0xD26E to "CustomWBCaptureStandbyCancelEnable",
        0xD26F to "CustomWBCaptureEnable", 0xD273 to "SettingsSaveReadState",
        0xD274 to "FTPSettingSaveEnable", 0xD275 to "FTPSettingReadEnable",
        0xD276 to "FTPSettingSaveReadState", 0xD2CC to "FocusMagnifierCancel",
        0xD2CD to "RemoteKeyUp", 0xD2CE to "RemoteKeyDown", 0xD2CF to "RemoteKeyLeft",
        0xD2D0 to "RemoteKeyRight", 0xD2D2 to "AFMFHold", 0xD2D3 to "CancelPixelShiftShooting",
        0xD2D4 to "PixelShiftShootingMode", 0xD2D5 to "HFRStandby", 0xD2D6 to "HFRRecordingCancel",
        0xD2DF to "CustomWBCaptureStandby", 0xD2E0 to "CustomWBCaptureStandbyCancel",
        0xD2E1 to "CustomWBCapture", 0xD2E9 to "SaveZoomAndFocusPosition",
        0xD2EA to "LoadZoomAndFocusPosition", 0xD22C to "FocusArea",
    )

    fun title(code: Int): String {
        TITLE[code]?.let { return it }
        OFFICIAL[code]?.let { return it }
        return "属性 0x%04X".format(code)
    }

    /** 分组口径与佳能线同款：界面按组折叠，未归组的进「其它」。 */
    fun group(code: Int): String = when (code) {
        SonyPropCode.SHUTTER_SPEED, SonyPropCode.SHUTTER_SPEED2, SonyPropCode.EXPOSE_INDEX,
        SonyPropCode.ISO, SonyPropCode.ISO2, SonyPropCode.EXPOSURE_COMPENSATION,
        SonyPropCode.DPC_COMPENSATION, SonyPropCode.D_RANGE_OPTIMIZE, SonyPropCode.PRIORITY_MODE,
        -> "曝光"

        SonyPropCode.FOCUS_MODE_SETTING, SonyPropCode.FOCUS_AREA, SonyPropCode.FOCUS_FOUND,
        SonyPropCode.AF_AREA_POSITION, SonyPropCode.AF_TRACKING_SENSITIVITY,
        SonyPropCode.MANUAL_FOCUS_ADJUST, SonyPropCode.MANUAL_FOCUS_ADJUST_ENABLE,
        SonyPropCode.FOCUS_STEP_NEAR, SonyPropCode.FOCUS_STEP_FAR,
        -> "对焦"

        SonyPropCode.COLOR_TEMP, SonyPropCode.CC_FILTER, SonyPropCode.AB_FILTER,
        SonyPropCode.CUSTOM_WB_CAPTURE_AREA, SonyPropCode.CUSTOM_WB_EXECUTION_STATE,
        SonyPropCode.CREATIVE_STYLE, SonyPropCode.PICTURE_PROFILE, SonyPropCode.PICTURE_EFFECT,
        -> "色彩"

        SonyPropCode.IMAGE_SIZE, SonyPropCode.ASPECT_RATIO, SonyPropCode.JPEG_QUALITY,
        SonyPropCode.COMPRESSION_SETTING, SonyPropCode.STILL_IMAGE_STORE_DEST,
        SonyPropCode.PC_SAVE_IMAGE_SIZE, SonyPropCode.PC_SAVE_IMAGE_FORMAT,
        SonyPropCode.SILENT_MODE, SonyPropCode.SHUTTER_TYPE, SonyPropCode.IMAGE_STABILIZATION,
        SonyPropCode.SENSOR_CROP,
        -> "拍摄与画质"

        SonyPropCode.LIVEVIEW_STATUS, SonyPropCode.LIVEVIEW_AREA, SonyPropCode.LIVEVIEW_IMAGE_QUALITY,
        SonyPropCode.ZOOM_OPERATION,
        -> "取景"

        SonyPropCode.FILE_FORMAT_MOVIE, SonyPropCode.RECORDING_SETTING_MOVIE,
        SonyPropCode.MOVIE_RECORDING_STATE, SonyPropCode.MEDIA_SLOT1_STATUS,
        SonyPropCode.MEDIA_SLOT2_STATUS, SonyPropCode.MEDIA_SLOT1_REMAINING,
        SonyPropCode.MEDIA_SLOT2_REMAINING, SonyPropCode.FORMAT_MEDIA_STATUS,
        SonyPropCode.FORMAT_MEDIA_CARD,
        -> "存储与录像"

        SonyPropCode.BATTERY_LEVEL, SonyPropCode.BATTERY_LEVEL_INDICATOR,
        SonyPropCode.DEVICE_OVERHEAT_STATUS, SonyPropCode.DATE_TIME_SET,
        SonyPropCode.OBJECT_IN_MEMORY, SonyPropCode.SETTINGS_SAVE_ENABLE,
        SonyPropCode.SETTINGS_READ_ENABLE,
        -> "机身状态"

        else -> if (code in 0xD2C1..0xD2E5) "按钮动作" else "其它"
    }

    /** 面板默认顺序：对焦模式与曝光三要素在最前，与尼康/佳能同一读感（曝光模式在最前是定案口径）。 */
    private val HEAD = listOf(
        SonyPropCode.FOCUS_MODE_SETTING,
        SonyPropCode.SHUTTER_SPEED,
        SonyPropCode.EXPOSE_INDEX,
        SonyPropCode.ISO,
    )

    fun rank(code: Int): Int {
        val i = HEAD.indexOf(code)
        return if (i >= 0) i else 100 + group(code).hashCode() % 50
    }
}
