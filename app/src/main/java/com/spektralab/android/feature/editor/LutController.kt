package com.spektralab.android.feature.editor

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spektralab.android.data.local.LutEntry
import com.spektralab.android.data.local.LutLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** LUT 库的元数据与导入/删除操作，离预览线程与渲染器。只列用户导入的自定义 .cube。 */
internal class LutController(private val context: Context, private val scope: CoroutineScope) {
    var items by mutableStateOf<List<LutEntry>>(emptyList())
        private set
    var ready by mutableStateOf(false)
        private set
    var pending by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** 导入/删除结果提示，由弹窗显示。 */
    var transferMessage by mutableStateOf<String?>(null)
        private set

    init { reload() }

    fun clearTransferMessage() { transferMessage = null }

    fun reload() {
        if (pending) return
        pending = true
        error = null
        scope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) { LutLibrary.entries(context) }
                items = catalog
                ready = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "LUT 库读取失败"
            } finally { pending = false }
        }
    }

    fun delete(id: String) {
        if (pending) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { LutLibrary.deleteCustom(context, id) }
                transferMessage = "已删除 LUT"
                reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                transferMessage = "删除失败"
            }
        }
    }

    /** 读入一个 .cube：解析通过才落盘；同名更新。 */
    fun importCube(uri: Uri?) {
        if (uri == null || pending) return
        scope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    val name = queryDisplayName(uri)
                    val entry = LutLibrary.importCube(context, uri, name)
                        ?: return@withContext "导入失败：${LutLibrary.lastError ?: "不是有效的 .cube 文件"}"
                    "已导入 ${entry.name}"
                }
                reload()
                transferMessage = summary
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                transferMessage = "导入失败：请换一个 .cube 文件重试"
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
