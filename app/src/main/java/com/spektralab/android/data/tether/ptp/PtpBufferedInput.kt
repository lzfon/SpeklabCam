/*
 * 移植自 Open EOS Control <https://github.com/js051/open-eos-control>
 * 上游提交 30d29a690cf1eef79429c2ef77363c8e1f3ec44b（Apache License 2.0）。
 * 本文件的改动仅限：包名改为 SpekLab相机；连接描述类型由
 * CameraConnection.AndroidUsbPtp 换成本仓的 UsbCameraTarget；其余协议语义未作修改。
 * 具体改动处以 "SPEKLAB-PATCH" 注释标记。完整借用清单见仓库 NOTICE.md，
 * 逐条义务对照见 COMPLIANCE.md。
 */
package com.spektralab.android.data.tether.ptp  // SPEKLAB-PATCH: 原 package dev.openeos.control.data

internal class PtpBufferedInput(
    chunkBytes: Int,
    private val readChunk: suspend (ByteArray) -> Int,
) {
    private val buffer = ByteArray(chunkBytes.coerceAtLeast(1))
    private var offset = 0
    private var limit = 0

    suspend fun readExact(byteCount: Int): ByteArray {
        require(byteCount >= 0) { "Byte count cannot be negative." }
        if (byteCount == 0) return byteArrayOf()
        val result = ByteArray(byteCount)
        var resultOffset = 0
        while (resultOffset < result.size) {
            resultOffset += readInto(result, resultOffset, result.size - resultOffset)
        }
        return result
    }

    suspend fun readInto(destination: ByteArray, destinationOffset: Int, requested: Int): Int {
        require(destinationOffset >= 0 && requested > 0 && destinationOffset <= destination.size - requested) {
            "Invalid destination range offset=$destinationOffset, count=$requested, size=${destination.size}."
        }
        if (offset >= limit) refill()
        val count = minOf(requested, limit - offset)
        buffer.copyInto(
            destination,
            destinationOffset = destinationOffset,
            startIndex = offset,
            endIndex = offset + count,
        )
        offset += count
        return count
    }

    private suspend fun refill() {
        val count = readChunk(buffer)
        if (count !in 1..buffer.size) {
            throw PtpProtocolException(
                "PTP bulk reader returned $count bytes for a ${buffer.size}-byte input buffer."
            )
        }
        offset = 0
        limit = count
    }
}
