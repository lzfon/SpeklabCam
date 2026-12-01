package com.spektralab.android.data.tether.nikon

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object NikonPhotoEvents {
    /** PTP ObjectFormat 码：JPEG。 */
    const val FORMAT_JPEG = 0x3801
    /** Association / 目录关联对象，不是可保存的照片。 */
    const val FORMAT_ASSOCIATION = 0x3001
    /** 厂商私有 RAW 可能上报的格式码集合；真正的类型判定以下载后的文件头为准，这里只用于取名。 */
    private val RAW_FORMATS = setOf(0xB101, 0xB102, 0xB103, 0x3802)

    /** GetObjectInfo 包 offset 4 的 ObjectFormat（little-endian short）。 */
    fun formatCode(data: ByteArray): Int? =
        if (data.size >= 6) ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            .getShort(4).toInt() and 0xffff else null

    /** 取文件头前 n 字节的十六进制，供诊断日志定位未知对象。 */
    fun hexHead(data: ByteArray, n: Int = 16): String =
        data.take(n).joinToString(" ") { "%02x".format(it.toInt() and 255) }

    /** GetObjectInfo 包 offset 42 的 AssociationType：1/2 表示目录或文件夹容器。 */
    fun assocType(data: ByteArray): Int =
        if (data.size >= 44) ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            .getShort(42).toInt() and 0xffff else 0

    /** 元数据格式码是否属于候选 RAW（最终类型仍以下载后的 TIFF 头为准）。 */
    fun isRawFormat(format: Int): Boolean = format in RAW_FORMATS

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
        if ((b.getShort(4).toInt() and 0xffff) != FORMAT_JPEG) return null
        val length = data[52].toInt() and 0xff
        if (length == 0) return ""
        require(53 + length * 2 <= data.size) { "照片文件名不完整" }
        val name = String(data, 53, (length - 1) * 2, Charsets.UTF_16LE)
        return name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
    }
    fun isJpeg(data: ByteArray): Boolean = data.size >= 4 &&
        data[0] == 0xff.toByte() && data[1] == 0xd8.toByte() &&
        data[data.size - 2] == 0xff.toByte() && data.last() == 0xd9.toByte()

    /** NEF / NRW 在 PTP 里多为 Undefined/TIFF 容器；最终仍以下载后的 TIFF 头校验为准。 */
    fun rawName(data: ByteArray): String? = fileNameFor(data, RAW_FORMATS)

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
