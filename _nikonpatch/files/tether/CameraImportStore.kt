package com.spektralab.android.data.tether

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * 相机回传落盘：文件全部留在应用私有目录 camera-import/，不写系统相册。
 * 通过 FileProvider 暴露只读 Uri，交给编辑器的导入链（LibRaw / EXIF 都能按 fd 读）。
 */
object CameraImportStore {
    private const val DIR = "camera-import"

    data class Item(
        val fileName: String,
        val file: File,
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

    fun directory(context: Context): File =
        File(context.filesDir, DIR).apply { if (!exists()) mkdirs() }

    fun refresh(context: Context) {
        val dir = directory(context)
        val list = dir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                Item(
                    fileName = file.name,
                    file = file,
                    sizeBytes = file.length(),
                    isRaw = file.extension.lowercase() in setOf("nef", "nrw"),
                    receivedAt = file.lastModified(),
                )
            }
            .orEmpty()
        _items.value = list
    }

    /** 写入并返回条目；同名文件自动加序号，不会覆盖上一张。 */
    fun save(context: Context, rawName: String, bytes: ByteArray): Item? {
        if (bytes.isEmpty()) return null
        val dir = directory(context)
        val safe = sanitize(rawName)
        var target = File(dir, safe)
        if (target.exists()) {
            val stem = safe.substringBeforeLast('.', safe)
            val ext = safe.substringAfterLast('.', "")
            var index = 1
            while (target.exists() && index < 999) {
                target = File(dir, if (ext.isEmpty()) "$stem($index)" else "$stem($index).$ext")
                index++
            }
        }
        val temp = File(dir, ".${target.name}.part")
        temp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            return null
        }
        refresh(context)
        return _items.value.firstOrNull { it.file.absolutePath == target.absolutePath }
    }

    fun uri(context: Context, item: Item): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", item.file)

    fun delete(item: Item) {
        item.file.delete()
        _items.value = _items.value.filterNot { it.file.absolutePath == item.file.absolutePath }
    }

    fun clearAll(context: Context) {
        directory(context).listFiles()?.forEach { it.delete() }
        _items.value = emptyList()
    }

    private fun sanitize(name: String): String {
        val cleaned = name.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("^\\."), "_")
        if (cleaned.isEmpty()) return "NIKON_${System.currentTimeMillis()}.jpg"
        return cleaned.take(96)
    }
}
