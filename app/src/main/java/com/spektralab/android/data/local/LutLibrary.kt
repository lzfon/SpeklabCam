package com.spektralab.android.data.local

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.spektralab.android.core.color.Lut3D
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 一条用户导入的自定义 LUT 条目。 */
data class LutEntry(
    val id: String,
    val name: String,
    val description: String,
)

/**
 * LUT 库：只收录用户导入的自定义 .cube，文本落在 filesDir/luts/，索引写进 luts.json。
 * 解析结果按 id 内存缓存，重复预览不再重读文件。
 */
internal object LutLibrary {
    private const val INDEX_FILE = "luts.json"
    private const val LUT_DIR = "luts"

    private data class CustomEntry(val id: String, val name: String, val origName: String)

    private val lutCache = HashMap<String, Lut3D>()

    /** 最近一次导入/解析失败的原因，供面板提示；成功时清空。 */
    var lastError: String? = null
        private set

    private fun lutDir(context: Context) = File(context.filesDir, LUT_DIR).apply { mkdirs() }

    // ---- 自定义索引 ----

    private fun readIndex(context: Context): MutableList<CustomEntry> {
        val file = AtomicFile(File(context.filesDir, INDEX_FILE))
        if (!file.baseFile.exists()) return mutableListOf()
        val root = runCatching { JSONObject(file.openRead().bufferedReader().use { it.readText() }) }
            .getOrNull() ?: return mutableListOf()
        val arr = root.optJSONArray("custom") ?: return mutableListOf()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            CustomEntry(o.optString("id"), o.optString("name"), o.optString("orig_name", ""))
        }.toMutableList()
    }

    private fun writeIndex(context: Context, entries: List<CustomEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("name", e.name).put("orig_name", e.origName))
        }
        val root = JSONObject().put("version", 1).put("custom", arr)
        writeAtomicJson(File(context.filesDir, INDEX_FILE), root.toString())
    }

    /** 全部自定义 LUT，按导入顺序列出。 */
    fun entries(context: Context): List<LutEntry> =
        readIndex(context).map { LutEntry(it.id, it.name, "导入的自定义 LUT") }

    fun resolve(context: Context, id: String): Lut3D? {
        if (id.isBlank()) return null
        lutCache[id]?.let { return it }
        val file = File(lutDir(context), "$id.cube")
        if (!file.exists()) return null
        // 原始文件名带扩展名：.vlt 的 12/16 位整数归一靠它判定，所以传原名而不是落盘名。
        val origName = runCatching { readIndex(context).firstOrNull { it.id == id }?.origName }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "$id.cube"
        val table = runCatching { Lut3D.parse(file.readText(), origName) }.getOrNull() ?: return null
        lutCache[id] = table
        return table
    }

    /** 从 SAF Uri 读入 .cube：解析通过才落盘；同名更新。返回新条目，失败返回 null。 */
    fun importCube(context: Context, uri: Uri, displayName: String?): LutEntry? {
        lastError = null
        val text = runCatching {
            requireNotNull(context.contentResolver.openInputStream(uri))
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        if (text == null) { lastError = "无法读取所选文件"; return null }
        if (text.length > 4_000_000) { lastError = "文件过大（超过 4MB）"; return null }

        val parsed = Lut3D.parse(text, displayName ?: "custom.cube")
        if (parsed == null) {
            lastError = "不是有效的 3D LUT（需 .cube / .3dl / .vlt，2..128 级）"
            return null
        }

        val index = readIndex(context)
        val baseName = (displayName ?: "自定义 LUT").substringBeforeLast('.').ifBlank { "自定义 LUT" }
        val existing = index.firstOrNull { it.name.equals(baseName, ignoreCase = true) }
        val id = existing?.id ?: UUID.randomUUID().toString()
        File(lutDir(context), "$id.cube").writeText(text, Charsets.UTF_8)
        if (existing == null) index.add(CustomEntry(id, baseName, displayName ?: baseName))
        else index[index.indexOf(existing)] = existing.copy(name = baseName, origName = displayName ?: baseName)
        writeIndex(context, index)
        lutCache.remove(id)
        return LutEntry(id, baseName, "导入的自定义 LUT")
    }

    fun deleteCustom(context: Context, id: String) {
        val index = readIndex(context)
        if (index.none { it.id == id }) return
        File(lutDir(context), "$id.cube").delete()
        writeIndex(context, index.filterNot { it.id == id })
        lutCache.remove(id)
    }

    fun forgetCache() = lutCache.clear()
}
