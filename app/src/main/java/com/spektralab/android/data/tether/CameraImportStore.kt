package com.spektralab.android.data.tether

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/**
 * 相机回传落盘：只写系统公共目录 `Pictures/SpeklabNikon`（MediaStore），JPG / NEF 保留原始字节。
 * 不再使用应用私有目录 camera-import/。
 *
 * r51 清理：原先这里还维护一份「本次回传列表」的内存 StateFlow（items / refresh / delete / clearAll），
 * 联机页改版成「本次拍摄 / 已回传」计数以后没有任何界面再读它，`refresh` 每次连接还要全量扫一遍
 * MediaStore，属于纯开销，已整块删除。落盘本身只依赖 [save]，同名由系统自动改名，不覆盖上一张。
 */
object CameraImportStore {
    private const val MEDIA_BUCKET = "SpeklabNikon"

    data class Item(
        val fileName: String,
        /** 可直接交给暗房/图库读取的 MediaStore content Uri。 */
        val uri: Uri,
        val sizeBytes: Long,
        val isRaw: Boolean,
    ) {
        val sizeText: String
            get() = when {
                sizeBytes < 1024 -> "$sizeBytes B"
                sizeBytes < 1024 * 1024 -> "%.0f KB".format(sizeBytes / 1024.0)
                else -> "%.1f MB".format(sizeBytes / 1024.0 / 1024.0)
            }
    }

    /** 写入公共目录；失败返回 null（写入被拒时会把半成品条目从 MediaStore 撤掉）。 */
    fun save(context: Context, rawName: String, bytes: ByteArray): Item? {
        if (bytes.isEmpty()) return null
        return insertIntoMediaStore(context, sanitize(rawName, bytes), bytes)
    }

    private fun insertIntoMediaStore(context: Context, name: String, bytes: ByteArray): Item? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val isRaw = isRawName(name)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (isRaw) "image/x-nikon-nef" else "image/jpeg")
            put(MediaStore.MediaColumns.SIZE, bytes.size.toLong())
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$MEDIA_BUCKET")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes); out.flush()
            } ?: run { resolver.delete(uri, null, null); return null }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            Item(name, uri, bytes.size.toLong(), isRaw)
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun isRawName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf("nef", "nrw")

    private fun sanitize(name: String, bytes: ByteArray): String {
        var cleaned = name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("^\\."), "_")
        if (cleaned.isEmpty()) cleaned = "NIKON_${System.currentTimeMillis()}.jpg"
        val ext = cleaned.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("jpg", "jpeg", "nef", "nrw")) {
            val magic = when {
                bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "jpg"
                bytes.size >= 4 && (bytes[0] == 'M'.code.toByte() || bytes[0] == 'I'.code.toByte()) -> "nef"
                else -> "jpg"
            }
            val stem = cleaned.substringBeforeLast('.', cleaned)
            cleaned = "$stem.$magic"
        }
        return cleaned.take(96)
    }
}
