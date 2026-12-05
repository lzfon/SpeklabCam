package com.spektralab.android.data.tether.ptp

/**
 * 本仓自写文件（非移植）。
 *
 * 上游 Open EOS Control 用 `CameraConnection.AndroidUsbPtp`（一个包含在整棵连接模型里的
 * sealed 分支）描述"要打开哪台 USB 相机"。我们只需要那三个字段，所以单独提出来，
 * 避免把上游的领域模型整体拖进来。语义与上游一致：
 *
 * - [vendorId] / [productId] 用来在 `UsbManager.deviceList` 里筛设备；
 *   `productId` 为 null 表示只按厂商号匹配（同一厂商只插一台时最省事）。
 * - [deviceName] 是 `UsbDevice.deviceName`（例如 `/dev/bus/usb/001/002`）。
 *   多机同型号时用它精确指定，为 null 表示"匹配到的那一台必须唯一"。
 *
 * 注意：这只是"选设备"的坐标，不含任何权限语义——USB 授权走 [UsbPtpDiagnostics]。
 */
data class UsbCameraTarget(
    val vendorId: Int,
    val productId: Int? = null,
    val deviceName: String? = null,
) {
    /** 给人看的标识，用于界面与日志；不含序列号。 */
    fun describe(): String = buildString {
        append("VID %04X".format(vendorId))
        if (productId != null) append(" / PID %04X".format(productId))
        if (!deviceName.isNullOrBlank()) append(" · $deviceName")
    }

    companion object {
        /** 佳能 USB 厂商号（0x04A9）。 */
        const val CANON_VENDOR_ID = 0x04A9

        /** 尼康 USB 厂商号（0x2D23），联机排查时用来判断"插的到底是哪家的机器"。 */
        const val NIKON_VENDOR_ID = 0x2D23
    }
}
