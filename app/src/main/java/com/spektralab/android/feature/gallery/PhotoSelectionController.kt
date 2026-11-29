package com.spektralab.android.feature.gallery

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spektralab.android.R
import com.spektralab.android.core.model.PhotoLibraryFilter
import com.spektralab.android.data.library.SavedPhoto
import com.spektralab.android.data.local.EditStore
import com.spektralab.android.ui.components.UiPrefs
import kotlinx.coroutines.*

/** Selection owns metadata snapshots, never decoded photos or an engine session. */
internal class PhotoSelectionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val canStart: () -> Boolean,
    private val refresh: () -> Unit,
) {
    var active by mutableStateOf(false)
        private set
    var selected by mutableStateOf<Map<String, SavedPhoto>>(emptyMap())
        private set
    var pending by mutableStateOf(false)
        private set
    var confirming by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var committing = false

    fun begin(photo: SavedPhoto? = null) {
        if (pending || !canStart()) return
        active = true
        error = null
        message = null
        if (photo != null) selected = selected + (photo.assetId to photo)
    }

    fun toggle(photo: SavedPhoto) {
        if (pending || !canStart()) return
        if (!active) begin()
        selected = if (photo.assetId in selected) selected - photo.assetId else selected + (photo.assetId to photo)
    }

    fun clear() {
        if (pending) return
        selected = emptyMap()
        active = false
        confirming = false
        confirmingDelete = false
        deleteConsent = null
        deleteQueue = emptyList()
        deletedPhotos = emptyList()
        error = null
    }

    fun selectAll(filter: PhotoLibraryFilter) {
        if (pending || !canStart()) return
        active = true
        pending = true
        error = null
        job = scope.launch {
            try {
                val matches = withContext(Dispatchers.IO) { EditStore.selectablePhotos(context, filter) }
                selected = matches.associateBy { it.assetId }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                val reason = generateSequence<Throwable>(failure) { it.cause }.last().message
                error = context.getString(if (reason == "PHOTO_SELECTION_TOO_LARGE")
                    R.string.photos_selection_limit else R.string.photos_selection_load_error)
            } finally { pending = false }
        }
    }

    fun requestRemoval() {
        if (!pending && canStart() && selected.isNotEmpty()) confirming = true
    }

    fun addToAlbum(albumId: String, albumName: String) {
        if (pending || !canStart() || selected.isEmpty()) return
        val expected = selected.values.map { it.assetId }
        pending = true; error = null
        job = scope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) { EditStore.addPhotosToAlbum(context, expected, albumId) }
                selected = emptyMap(); active = false
                message = context.getString(R.string.photos_added_to_album, albumName, expected.size)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = context.getString(R.string.library_organization_error) }
            finally { pending = false; refresh() }
        }
    }

    fun dismissRemoval() { if (!pending) confirming = false }

    fun remove() {
        if (pending || !confirming || !canStart() || selected.isEmpty()) return
        val expected = selected.values.toList()
        pending = true
        committing = true
        error = null
        job = scope.launch {
            try {
                // Once accepted, let the one SQLite transaction finish even if the screen closes.
                withContext(NonCancellable + Dispatchers.IO) { EditStore.hidePhotos(context, expected) }
                selected = emptyMap()
                active = false
                message = context.getString(R.string.photos_removed, expected.size)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                selected = emptyMap()
                error = context.getString(R.string.photos_remove_error)
            }
            finally {
                pending = false
                committing = false
                confirming = false
                refresh()
            }
        }
    }

    // ── 从手机相册真删 ────────────────────────────────────────────────────
    /** 界面注入：相册里删掉的那几张要顺手从工作台摘掉（图库不直接改编辑器状态）。 */
    var onGalleryDeleted: (List<Uri>) -> Unit = {}
    /** App 自己的二次确认框；勾了「不再提醒」以后不再出现。 */
    var confirmingDelete by mutableStateOf(false)
        private set
    /** 非空 = 界面要用 StartIntentSenderForResult 拉起系统删除授权，结果回 [onGalleryConsent]。 */
    var deleteConsent by mutableStateOf<IntentSenderRequest?>(null)
        private set
    private var deleteQueue = listOf<SavedPhoto>()
    private var deletedPhotos = listOf<SavedPhoto>()

    /** 底栏「相册删除」：先过我们自己的确认框，除非用户勾过不再提醒。 */
    fun requestGalleryDelete() {
        if (pending || !canStart() || selected.isEmpty()) return
        if (!GalleryDelete.supported) {
            error = "Android 9 及以下不允许 App 删相册原图，请在系统相册里删除"
            return
        }
        if (UiPrefs.skipGalleryDeletePrompt) startGalleryDelete() else confirmingDelete = true
    }

    fun dismissGalleryDelete() { if (!pending) confirmingDelete = false }

    /** [neverAsk] 勾上后以后不再弹我们这一层确认（系统授权框跳不过，Android 11+ 每次都会弹）。 */
    fun confirmGalleryDelete(neverAsk: Boolean) {
        if (neverAsk) UiPrefs.updateSkipGalleryDeletePrompt(true)
        confirmingDelete = false
        startGalleryDelete()
    }

    private fun startGalleryDelete() {
        if (pending || !canStart() || selected.isEmpty()) return
        val picked = selected.values.toList()
        val gallery = picked.filter { GalleryDelete.inMediaStore(Uri.parse(it.uri)) }
        if (gallery.isEmpty()) {
            error = "选中的 ${picked.size} 张不是系统相册里的图片（App 内的成片版本或外部文档），没有删除"
            return
        }
        deleteQueue = gallery
        deletedPhotos = emptyList()
        message = if (gallery.size < picked.size)
            "其中 ${picked.size - gallery.size} 张不是相册原图，已跳过" else null
        stepGalleryDelete()
    }

    /** 推进一轮：能自己删的先删，剩下的换成系统授权请求；没有剩余就收口。 */
    private fun stepGalleryDelete() {
        if (deleteQueue.isEmpty()) { finishGalleryDelete(); return }
        pending = true
        error = null
        job = scope.launch {
            try {
                while (deleteQueue.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        // 本 App 自己写进相册的可以静默删，其余打包成一个系统授权框。
                        val mine = withContext(Dispatchers.IO) {
                            deleteQueue.filter { GalleryDelete.ownedByApp(context, Uri.parse(it.uri)) }
                                .map { Uri.parse(it.uri) }
                        }
                        val gone = if (mine.isEmpty()) emptyList()
                            else withContext(Dispatchers.IO) { GalleryDelete.deleteNow(context, mine) }
                        settleGalleryDelete(gone)
                        val goneSet = gone.toSet()
                        deleteQueue = deleteQueue.filterNot { Uri.parse(it.uri) in goneSet }
                        if (deleteQueue.isEmpty()) break
                        deleteConsent = withContext(Dispatchers.IO) {
                            GalleryDelete.batchConsent(context, deleteQueue.map { Uri.parse(it.uri) })
                        }
                        if (deleteConsent == null) error = "系统没有给出删除授权，剩余 ${deleteQueue.size} 张未删除"
                        return@launch
                    }
                    // Android 10：一次一张，多选就是多弹几次系统框，这是平台限制。
                    val head = deleteQueue.first()
                    val uri = Uri.parse(head.uri)
                    val outcome = withContext(Dispatchers.IO) { GalleryDelete.consentOne(context, uri) }
                    if (outcome.alreadyDeleted) {
                        settleGalleryDelete(listOf(uri))
                        deleteQueue = deleteQueue.drop(1)
                        continue
                    }
                    deleteConsent = outcome.request
                    if (deleteConsent == null) error = "这张照片删不了（可能已被系统或其他 App 移走）"
                    return@launch
                }
                finishGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { if (deleteConsent == null) pending = false }
        }
    }

    /** 系统授权框关闭后由界面回调。取消也算收口：已删的照实记账。 */
    fun onGalleryConsent(approved: Boolean) {
        if (deleteConsent == null) return
        deleteConsent = null
        if (!approved) {
            error = if (deletedPhotos.isEmpty()) "已取消，没有删除任何照片"
                else "已取消，剩余 ${deleteQueue.size} 张未删除"
            finishGalleryDelete()
            return
        }
        val batch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) deleteQueue.map { Uri.parse(it.uri) }
            else listOf(Uri.parse(deleteQueue.first().uri))
        pending = true
        error = null
        job = scope.launch {
            try {
                val gone = withContext(NonCancellable + Dispatchers.IO) { GalleryDelete.deleteNow(context, batch) }
                settleGalleryDelete(gone)
                deleteQueue = deleteQueue.filterNot { Uri.parse(it.uri) in gone.toSet() }
                if (deleteQueue.isEmpty()) finishGalleryDelete()
                else if (gone.isEmpty()) {
                    // 授权到手却删不动（文件已被别处移走 / ROM 吞了权限），别再循环要授权。
                    error = "系统已允许删除，但剩余 ${deleteQueue.size} 张没能删掉"
                    finishGalleryDelete()
                } else stepGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { pending = false }
        }
    }

    private fun settleGalleryDelete(gone: List<Uri>) {
        if (gone.isEmpty()) return
        val set = gone.toSet()
        deletedPhotos = deletedPhotos + deleteQueue.filter { Uri.parse(it.uri) in set }
        onGalleryDeleted(gone)
    }

    private fun finishGalleryDelete() {
        val removed = deletedPhotos
        deleteQueue = emptyList()
        deletedPhotos = emptyList()
        confirmingDelete = false
        pending = false
        selected = emptyMap()
        active = false
        if (removed.isEmpty()) {
            if (error == null) error = "删除失败，照片还在手机相册里"
        } else {
            message = "已从手机相册删除 ${removed.size} 张"
            scope.launch {
                // 库里同步：标记隐藏并丢弃缩略图，不物理删 DB 行（版本、相册、工作台引用都指向它）。
                try { withContext(NonCancellable + Dispatchers.IO) { EditStore.hidePhotos(context, removed) } }
                catch (_: Exception) { }
                refresh()
            }
        }
        refresh()
    }

    fun leave() {
        if (committing) return
        job?.cancel()
        job = null
        pending = false
        clear()
    }
}
