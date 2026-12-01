package com.spektralab.android.data.tether

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 相机回传落盘：只写系统公共目录 `Pictures/SpeklabNikon`（MediaStore），JPG / NEF 保留原始字节。
 * 不再使用应用私有目录 camera-import/。
 *
 * 列表条目只是本次会话的索引：保存成功后直接把条目追加进内存列表（不依赖 MediaStore 重新索引，
 * 避免刚写入的照片在系统索引滞后时被漏掉）；`refresh` 仅在启动 / 进程重启后从公共目录重建。
 * 「清空 / 单条 ×」只移除记录，不删除磁盘原图。
 */
object CameraImportStore {
    private const val MEDIA_BUCKET = "SpeklabNikon"

    data class Item(
        val fileName: String,
        /** 可直接交给暗房/图库读取的 MediaStore content Uri。 */
        val uri: Uri,
        val sizeBytes: Long,
        val isRaw: Boolean,
        val receivedAt: Long,
    ) {
        val sizeText: String
            get() = when {
                sizeBytes < 1024 -> "$sizeBytes B"
                sizeBytes < 1024 * 1024 -> "%.0f KB".format(sizeBytes / 1024.0)
                else -> "%.1f MB".format(sizeBytes / 1024.0 / 1024.0)
            }
    }

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items = _items.asStateFlow()

    /** 启动 / 重启后从公共目录重建列表。 */
    fun refresh(context: Context) {
        _items.value = queryMediaStore(context)
    }

    /** 写入公共目录并把条目追加进内存列表；同名由系统自动改名，不覆盖上一张。 */
    fun save(context: Context, rawName: String, bytes: ByteArray): Item? {
        if (bytes.isEmpty()) return null
        val name = sanitize(rawName, bytes)
        val item = insertIntoMediaStore(context, name, bytes) ?: return null
        _items.value = (listOf(item) + _items.value).distinctBy { it.uri }
        return item
    }

    fun uri(context: Context, item: Item): Uri = item.uri

    /** 只从本次回传列表移除记录，不删除磁盘原图。 */
    fun delete(item: Item) {
        _items.value = _items.value.filterNot { it.uri == item.uri }
    }

    /** 只清空本次回传列表记录，不删除磁盘原图。 */
    fun clearAll(context: Context) {
        _items.value = emptyList()
    }

    private fun queryMediaStore(context: Context): List<Item> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return runCatching {
            val resolver = context.contentResolver
            val proj = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
            )
            resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                proj,
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/$MEDIA_BUCKET%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val name = cursor.getString(1) ?: continue
                        val size = cursor.getLong(2)
                        val added = cursor.getLong(3)
                        val itemUri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id,
                        )
                        add(Item(name, itemUri, size, isRawName(name), added))
                    }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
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
            Item(name, uri, bytes.size.toLong(), isRaw, System.currentTimeMillis())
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
