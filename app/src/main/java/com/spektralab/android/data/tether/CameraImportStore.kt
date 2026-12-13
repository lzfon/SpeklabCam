package com.spektralab.android.data.tether

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore

/**
 * 相机回传落盘：只写系统公共目录 `Pictures/SpeklabRaw`（MediaStore），JPG / RAW 保留原始字节。
 * 不再使用应用私有目录 camera-import/，也不再在 filesDir 下暂存 JPG。
 *
 * 落盘本身只依赖 [save]，同名由系统自动改名，不覆盖上一张；是否进 App 照片图库 / 自动显影，
 * 由上层自动流水直入链判定（不按同名 RAW+JPG 成对旁路），本类只负责原样存回原图。
 */
object CameraImportStore {
    private const val MEDIA_BUCKET = "SpeklabRaw"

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

    /**
     * 所有回传原图（RAW / JPG）一律原样落公共目录 `Pictures/SpeklabRaw`；
     * 不区分格式、不做同名成对旁路，是否进图库 / 显影由上层自动流水决定，落盘这里不区分。
     */
    fun isRaw(name: String) = isRawName(name)

    private fun insertIntoMediaStore(context: Context, name: String, bytes: ByteArray): Item? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val isRaw = isRawName(name)
        // 同一机身文件被二次取回（自动回传后又在相机图库手动取回、或事件重复派发）时，先按 文件名+大小
        // 查已有条目：命中就复用它的 uri，不再 insert 第二份物理文件——否则库按 uri 去重，第二份必然再出一行。
        findExisting(context, name, bytes.size.toLong())?.let {
            return Item(name, it, bytes.size.toLong(), isRaw)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (isRaw) "image/x-raw" else "image/jpeg")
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

    private fun findExisting(context: Context, name: String, size: Long): Uri? {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.SIZE}=?",
                arrayOf(name, size.toString()),
                null,
            )?.use { c -> if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0)) }
        }
        return null
    }

    private fun isRawName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf("nef", "nrw", "dng", "cr2", "cr3", "crw", "arw", "rw2", "raf")

    private fun sanitize(name: String, bytes: ByteArray): String {
        var cleaned = name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("^\\."), "_")
        if (cleaned.isEmpty()) cleaned = "NIKON_${System.currentTimeMillis()}.jpg"
        val ext = cleaned.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("jpg", "jpeg", "nef", "nrw", "dng", "cr2", "cr3", "crw", "arw", "rw2", "raf")) {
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
