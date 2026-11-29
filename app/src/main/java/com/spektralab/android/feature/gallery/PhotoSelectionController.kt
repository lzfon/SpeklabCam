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
    /** 置位 = 界面去申请「照片」运行时权限，结果回 [onGalleryPermission]。 */
    var deletePermissionRequested by mutableStateOf(false)
        private set
    private var deleteQueue = listOf<GalleryDelete.Target>()
    private var deleteBatch = listOf<GalleryDelete.Target>()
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

    /** 权限结果：给了继续删，没给就到此为止（不动相册，也不动库）。 */
    fun onGalleryPermission(granted: Boolean) {
        deletePermissionRequested = false
        if (!granted) {
            error = "没有「照片」访问权限就删不了相册原图；要么去系统设置里允许，要么在系统相册里删"
            return
        }
        startGalleryDelete()
    }

    private fun startGalleryDelete() {
        if (pending || !canStart() || selected.isEmpty()) return
        val picked = selected.values.toList()
        pending = true
        error = null
        deletedPhotos = emptyList()
        job = scope.launch {
            try {
                if (!GalleryDelete.hasAccess(context)) {
                    deletePermissionRequested = true
                    return@launch
                }
                // 选择器给的 picker uri 不能直接删，先按 _id 换成标准相册 uri。
                val targets = withContext(Dispatchers.IO) {
                    picked.mapNotNull { photo ->
                        GalleryDelete.canonicalize(context, photo.uri)?.let { GalleryDelete.Target(photo, it) }
                    }
                }
                if (targets.isEmpty()) {
                    error = "选中的 ${picked.size} 张已经不是手机相册里的图片（原片被移走或已删），没有可删的"
                    return@launch
                }
                if (targets.size < picked.size) message = "其中 ${picked.size - targets.size} 张不是相册原图，已跳过"
                deleteQueue = targets
                stepGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { if (!deletePermissionRequested && deleteConsent == null) pending = false }
        }
    }

    /** 推进一轮：有所有权的先删，剩下的换成系统授权请求；没有剩余就收口。 */
    private fun stepGalleryDelete() {
        if (deleteQueue.isEmpty()) { finishGalleryDelete(); return }
        pending = true
        error = null
        job = scope.launch {
            try {
                while (deleteQueue.isNotEmpty()) {
                    // 本 App 自己写进相册的可以静默删，不必问系统。
                    val mine = withContext(Dispatchers.IO) {
                        deleteQueue.filter { GalleryDelete.ownedByApp(context, it.media) }.map { it.media }
                    }
                    if (mine.isNotEmpty()) {
                        val gone = withContext(Dispatchers.IO) { GalleryDelete.deleteNow(context, mine) }
                        settleGalleryDelete(gone)
                        val goneSet = gone.toSet()
                        deleteQueue = deleteQueue.filterNot { it.media in goneSet }
                    }
                    if (deleteQueue.isEmpty()) break
                    val consent = withContext(Dispatchers.IO) { GalleryDelete.consent(context, deleteQueue) }
                    when (consent) {
                        // 11+ 批量：一个系统框覆盖剩下的全部。
                        is GalleryDelete.Consent.Batch -> {
                            deleteBatch = consent.targets
                            deleteConsent = consent.request
                            return@launch
                        }
                        // 10（或批量接口不配合）：一次一张，多选就是多弹几次，这是平台限制。
                        is GalleryDelete.Consent.One -> {
                            deleteBatch = listOf(consent.target)
                            deleteConsent = consent.request
                            return@launch
                        }
                        is GalleryDelete.Consent.Deleted -> {
                            settleGalleryDelete(listOf(consent.target.media))
                            deleteQueue = deleteQueue.filterNot { it.media == consent.target.media }
                        }
                        is GalleryDelete.Consent.None -> {
                            error = consent.reason
                            break
                        }
                    }
                }
                finishGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { if (!deletePermissionRequested && deleteConsent == null) pending = false }
        }
    }

    /** 系统授权框关闭后由界面回调。取消也算收口：已删的照实记账。 */
    fun onGalleryConsent(approved: Boolean) {
        if (deleteConsent == null) return
        deleteConsent = null
        val batch = deleteBatch
        deleteBatch = emptyList()
        if (!approved) {
            error = if (deletedPhotos.isEmpty()) "已取消，没有删除任何照片"
            else "已取消，剩余 ${deleteQueue.size} 张未删除"
            finishGalleryDelete()
            return
        }
        if (batch.isEmpty()) { finishGalleryDelete(); return }
        pending = true
        error = null
        job = scope.launch {
            try {
                // 一次性授权到手，这几张现在能直接删。
                val gone = withContext(NonCancellable + Dispatchers.IO) {
                    GalleryDelete.deleteNow(context, batch.map { it.media })
                }
                settleGalleryDelete(gone)
                val goneSet = gone.toSet()
                deleteQueue = deleteQueue.filterNot { it.media in goneSet }
                if (deleteQueue.isEmpty()) finishGalleryDelete()
                else if (gone.isEmpty()) {
                    // 授权到手却删不动（文件已被别处移走 / ROM 吞了权限），别再循环要授权。
                    error = "系统已允许删除，但剩余 ${deleteQueue.size} 张没能删掉"
                    finishGalleryDelete()
                } else stepGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { if (!deletePermissionRequested && deleteConsent == null) pending = false }
        }
    }

    private fun settleGalleryDelete(gone: List<Uri>) {
        if (gone.isEmpty()) return
        val set = gone.toSet()
        deletedPhotos = deletedPhotos + deleteQueue.filter { it.media in set }.map { it.photo }
        onGalleryDeleted(gone)
    }

    private fun finishGalleryDelete() {
        val removed = deletedPhotos
        deleteQueue = emptyList()
        deleteBatch = emptyList()
        deletedPhotos = emptyList()
        confirmingDelete = false
        deletePermissionRequested = false
        pending = false
        selected = emptyMap()
        active = false
        if (removed.isEmpty()) {
            if (error == null) error = "删除失败，照片还在手机相册里"
        } else {
            message = "已从手机相册删除 ${removed.size} 张"
            scope.launch {
                // 库里同步：标记隐藏，不物理删 DB 行（版本、相册、工作台引用都指向它）。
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
