/*
 * 移植自 Open EOS Control <https://github.com/js051/open-eos-control>
 * 上游提交 30d29a690cf1eef79429c2ef77363c8e1f3ec44b（Apache License 2.0）。
 * 上游把这三样定义放在 CameraBackend.kt 里，本仓只需要它们，所以单列一个文件；
 * 取值与语义未作修改。改动处以 "SPEKLAB-PATCH" 标记。
 * 完整借用清单见 NOTICE.md，逐条义务对照见 COMPLIANCE.md。
 */

package com.spektralab.android.data.tether.ptp  // SPEKLAB-PATCH: 原 package dev.openeos.control.data

/** 手动对焦驱动方向（佳能 `DriveLens 0x9155` 的 1/2 号参数）。 */
enum class FocusDriveDirection {
    NEAR,
    FAR,
}

/** 手动对焦驱动幅度，对应上游文档里的 Near/Far steps 1-3。 */
enum class FocusDriveStep {
    SMALL,
    MEDIUM,
    LARGE,
}

/** 佳能 USB 厂商号；`UsbPtpDiagnostics` 用它判断"插进来的是不是佳能机身"。 */
const val CANON_USB_VENDOR_ID = 0x04A9
