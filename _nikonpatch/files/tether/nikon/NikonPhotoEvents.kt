package com.spektralab.android.data.tether.nikon

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object NikonPhotoEvents {
    fun parse(data: ByteArray): List<Pair<Int, Int>> {
        require(data.size >= 2) { "照片事件数据不完整" }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = b.short.toInt() and 0xffff
        require(count <= (data.size - 2) / 6) { "照片事件数量超出数据长度" }
        return List(count) { (b.short.toInt() and 0xffff) to b.int }
    }
    // null means a non-JPEG object; empty means use a safe generated name.
    fun jpegName(data: ByteArray): String? {
        require(data.size >= 53) { "照片信息不完整" }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if ((b.getShort(4).toInt() and 0xffff) != 0x3801) return null
        val length = data[52].toInt() and 0xff
        if (length == 0) return ""
        require(53 + length * 2 <= data.size) { "照片文件名不完整" }
        val name = String(data, 53, (length - 1) * 2, Charsets.UTF_16LE)
        return name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
    }
    fun isJpeg(data: ByteArray): Boolean = data.size >= 4 &&
        data[0] == 0xff.toByte() && data[1] == 0xd8.toByte() &&
        data[data.size - 2] == 0xff.toByte() && data.last() == 0xd9.toByte()

    /** NEF / NRW 在 PTP 里是 0xB101 / 0xB103 的 TIFF 容器；只认 TIFF 头，避免把别的对象当 RAW。 */
    fun rawName(data: ByteArray): String? = fileNameFor(data, setOf(0xB101, 0xB103, 0xB102))

    fun isRaw(data: ByteArray): Boolean {
        if (data.size < 8) return false
        val little = data[0] == 'I'.code.toByte() && data[1] == 'I'.code.toByte() &&
            data[2] == 0x2a.toByte() && data[3] == 0x00.toByte()
        val big = data[0] == 'M'.code.toByte() && data[1] == 'M'.code.toByte() &&
            data[2] == 0x00.toByte() && data[3] == 0x2a.toByte()
        return little || big
    }

    private fun fileNameFor(data: ByteArray, formats: Set<Int>): String? {
        if (data.size < 53) return null
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if ((b.getShort(4).toInt() and 0xffff) !in formats) return null
        val length = data[52].toInt() and 0xff
        if (length == 0) return ""
        if (53 + length * 2 > data.size) return null
        return String(data, 53, (length - 1) * 2, Charsets.UTF_16LE)
            .substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
    }
}
