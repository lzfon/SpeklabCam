package com.spektralab.android.feature.gallery

import android.content.Context
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spektralab.android.R
import com.spektralab.android.core.model.PhotoLibraryFilter
import com.spektralab.android.core.model.MediaSourceUri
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
        error = null
        resetDeleteWait()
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
                withContext(NonCancellable + Dispatchers.IO) { EditStore.hidePhotosByUri(context, expected.map { it.uri }) }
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
    /** 为什么这轮要不到删除授权：升级成完整相册权限后，拒绝提示要说清卡在哪儿。 */
    private var deniedReason: String? = null
    /** 本轮用户操作里是否已经为删除升过一次权限，防循环。 */
    private var escalated = false
    /** 同一轮用户操作向系统要了几次授权，硬闸用。 */
    private var consentRounds = 0

    /** 每一步记一行：真机上一闪一闪又不干活时，只能靠这条时间线看出卡在哪个分支。 */
    private fun dlog(msg: String) { android.util.Log.i("SpekDelete", "sel: " + msg) }

    /**
     * 收口后让列表重取。必须排到当前协程体之后：`SavedPhotosController.fetch` 有
     * 「selection.pending 期间不取」的守卫，而这次收口的 finally 要等协程体跑完才把 pending
     * 落回 false——就地直接调 refresh() 会被守卫吞掉，界面就得等杀进程重启才更新。
     */
    private fun refreshSoon() { scope.launch { refresh() } }

    /** 等用户（权限框、系统授权框）期间不占进度条，否则回调一旦不回来，整页就被 pending 锁死。 */
    private fun resetDeleteWait() {
        deleteQueue = emptyList()
        deleteBatch = emptyList()
        deletedPhotos = emptyList()
        deleteConsent = null
        deletePermissionRequested = false
        confirmingDelete = false
        deniedReason = null
        escalated = false
        consentRounds = 0
        pending = false
    }

    /** 底栏「相册删除」：先过我们自己的确认框，除非用户勾过「不再提醒」。 */
    fun requestGalleryDelete() {
        if (pending) return
        // 上一次停在等权限/等授权上：先清干净再重开，不留悬空状态。
        if (deletePermissionRequested || deleteConsent != null) resetDeleteWait()
        if (!canStart() || selected.isEmpty()) return
        if (!GalleryDelete.supported) {
            error = "Android 9 及以下不允许 App 删相册原图，请在系统相册里删除"
            return
        }
        if (UiPrefs.skipGalleryDeletePrompt) startGalleryDelete() else confirmingDelete = true
    }

    fun dismissGalleryDelete() { if (!pending) confirmingDelete = false }

    /** [neverAsk] 勾上以后不再弹我们这一层确认；系统那道授权框跳不过，Android 11+ 每次都弹。 */
    fun confirmGalleryDelete(neverAsk: Boolean) {
        if (neverAsk) UiPrefs.updateSkipGalleryDeletePrompt(true)
        confirmingDelete = false
        startGalleryDelete()
    }

    /** 把勾选的几张换成能交给 MediaProvider 的标准相册 uri，剩下的交给 [stepGalleryDelete] 推进。 */
    private fun startGalleryDelete() {
        if (pending || !canStart() || selected.isEmpty()) {
            dlog("start 不发：pending=$pending，选中 " + selected.size + " 张")
            return
        }
        val picked = selected.values.toList()
        error = null
        message = null
        deletedPhotos = emptyList()
        escalated = false
        consentRounds = 0
        deniedReason = null
        dlog("start 选中 " + picked.size + " 张")
        job = scope.launch {
            try {
                // 选择器给的是 picker 代理 uri，删之前必须按 _id 换回标准相册 uri。
                val resolved = withContext(Dispatchers.IO) {
                    picked.map { photo ->
                        val media = GalleryDelete.canonicalize(context, photo.uri)
                        dlog(if (media == null) "换不出相册条目：" + photo.uri else "对应相册条目：" + photo.uri + " -> " + media)
                        photo to media
                    }
                }
                val targets = resolved.mapNotNull { (photo, media) -> media?.let { GalleryDelete.Target(photo, it) } }
                val missing = resolved.filter { entry -> entry.second == null }.map { it.first }
                if (missing.isNotEmpty()) {
                    // 相册里根本没有这张（选择器留下的空位）：App 记录顺手清掉，省得他再手动「移除」一遍。
                    withContext(NonCancellable + Dispatchers.IO) {
                        EditStore.hidePhotosByUri(context, missing.map { it.uri })
                    }
                    dlog("失效空位 " + missing.size + " 条，已清掉 App 记录")
                    // 库里都清了，勾选里那几条空位也一并摘掉，并让列表立刻重取：
                    // 不能日志都对上了、界面还挂着原来的张数，等用户杀进程重启才更新。
                    val gone = missing.map { it.assetId }.toSet()
                    selected = selected.filterKeys { it !in gone }
                    refreshSoon()
                }
                if (targets.isEmpty()) {
                    error = "这 " + missing.size + " 张在手机相册里已经不存在了，那是系统照片选择器留下的空位（原图早已被删），App 里没有东西可删。" +
                        "它们在本 App 图库里的记录已顺手清掉；选择器里的白格要等系统相册刷新缓存或重启手机才会消失。"
                    dlog("全是失效空位，收口")
                    return@launch
                }
                if (targets.size < picked.size) message =
                    "其中 " + missing.size + " 张在相册里已不存在，已跳过并清掉它们的 App 记录"
                deleteQueue = targets
                stepGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                error = "删除没走通：" + failure.javaClass.simpleName + " " + failure.message.orEmpty()
                dlog("start 异常 " + failure)
            } finally {
                if (deleteConsent == null && !deletePermissionRequested) pending = false
            }
        }
    }

    /**
     * 推进一轮：本 App 自己写进相册的先静默删（不用问系统），剩下的向系统要一次性删除授权。
     * 所有要用户动手的出口（权限框、授权框）都从这里交出去，交出去之前先把进度条放下。
     */
    private fun stepGalleryDelete() {
        if (deleteQueue.isEmpty()) { finishGalleryDelete(); return }
        consentRounds++
        // 硬闸：一次用户操作最多问系统三回，杜绝来回要授权造成的闪屏循环。
        if (consentRounds > 3) {
            error = "反复拿不到系统授权，已停止（剩 " + deleteQueue.size + " 张未删）"
            finishGalleryDelete()
            return
        }
        pending = true
        error = null
        dlog("step 第 " + consentRounds + " 轮，待处理 " + deleteQueue.size)
        job = scope.launch {
            try {
                while (deleteQueue.isNotEmpty()) {
                    val mine = withContext(Dispatchers.IO) {
                        deleteQueue.filter { !MediaSourceUri.isPicker(Uri.parse(it.photo.uri)) && GalleryDelete.ownedByApp(context, it.media) }.map { it.media }
                    }
                    if (mine.isNotEmpty()) {
                        val gone = withContext(Dispatchers.IO) { GalleryDelete.deleteNow(context, mine) }
                        settleGalleryDelete(gone)
                        val goneSet = gone.toSet()
                        deleteQueue = deleteQueue.filterNot { it.media in goneSet }
                        dlog("自有照片静默删掉 " + gone.size + " 张")
                    }
                    if (deleteQueue.isEmpty()) break
                    val consent = withContext(Dispatchers.IO) { GalleryDelete.consent(context, deleteQueue) }
                    dlog("consent -> " + consent.javaClass.simpleName)
                    when (consent) {
                        is GalleryDelete.Consent.Denied -> {
                            deniedReason = consent.reason
                            pending = false
                            // 已经有完整相册权限还被拒，再要一次也白要；只有还没拿到的才去申请。
                            if (escalated || GalleryDelete.hasFullAccess(context)) {
                                error = "系统不认这次删除：" + consent.reason
                                finishGalleryDelete()
                            } else {
                                escalated = true
                                deletePermissionRequested = true
                                dlog("去申请「照片」权限，剩 " + deleteQueue.size)
                            }
                            return@launch
                        }
                        // 11+ 批量：一个系统框覆盖剩下的全部。
                        is GalleryDelete.Consent.Batch -> {
                            deleteBatch = consent.targets
                            pending = false
                            deleteConsent = consent.request
                            dlog("交出批量授权请求，覆盖 " + consent.targets.size + " 张")
                            return@launch
                        }
                        // Android 10（或批量接口不配合）：一次一张，多选就是多弹几次，平台限制。
                        is GalleryDelete.Consent.One -> {
                            deleteBatch = listOf(consent.target)
                            pending = false
                            deleteConsent = consent.request
                            dlog("交出单张授权请求")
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
            catch (failure: Exception) {
                error = "删除没走通：" + failure.javaClass.simpleName + " " + failure.message.orEmpty()
                dlog("step 异常 " + failure)
            } finally {
                if (deleteConsent == null && !deletePermissionRequested) pending = false
            }
        }
    }

    /** 权限结果：给了就接着删剩下的；没给就说清去哪儿开，绝不把进度留着。 */
    fun onGalleryPermission(granted: Boolean) {
        deletePermissionRequested = false
        dlog("权限结果 granted=" + granted + "，待删剩 " + deleteQueue.size)
        if (!granted) {
            val why = if (deniedReason == null) "" else "（" + deniedReason + "）"
            error = "还是没拿到完整的「照片」权限" + why + "。只给「仅选定的照片」删不了范围外的原图；" +
                "请到 设置 - 应用 - SpeklabCam - 权限 - 照片和视频 改成「所有照片」，或直接在系统相册里删这几张。"
            finishGalleryDelete()
            return
        }
        if (deleteQueue.isNotEmpty()) stepGalleryDelete() else startGalleryDelete()
    }

    /** 系统授权框关闭后由界面回调。取消也算收口：已经删掉的照实记账。 */
    fun onGalleryConsent(approved: Boolean) {
        if (deleteConsent == null) { dlog("授权回调但手里没有请求，忽略"); return }
        deleteConsent = null
        val batch = deleteBatch
        deleteBatch = emptyList()
        dlog("授权结果 approved=" + approved + "，覆盖 " + batch.size + " 张")
        if (!approved) {
            error = if (deletedPhotos.isEmpty()) "已取消，没有删除任何照片"
            else "已取消，剩余 " + deleteQueue.size + " 张未删除"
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
                dlog("授权后实删 " + gone.size + " 张，剩 " + deleteQueue.size)
                if (deleteQueue.isEmpty()) finishGalleryDelete()
                else if (gone.isEmpty()) {
                    // 授权到手却删不动（原片被别处移走 / ROM 吞了权限），别再循环要授权。
                    error = "系统已允许删除，但剩余 " + deleteQueue.size + " 张没能删掉"
                    finishGalleryDelete()
                } else stepGalleryDelete()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                error = "删除没走通：" + failure.javaClass.simpleName + " " + failure.message.orEmpty()
                finishGalleryDelete()
            } finally {
                if (deleteConsent == null && !deletePermissionRequested) pending = false
            }
        }
    }

    private fun settleGalleryDelete(gone: List<Uri>) {
        if (gone.isEmpty()) return
        val set = gone.toSet()
        val hit = deleteQueue.filter { it.media in set }
        deletedPhotos = deletedPhotos + hit.map { it.photo }
        // 工作台里存的是原始 uri（不是换出来的标准相册 uri），摘除必须按原始 uri 找。
        onGalleryDeleted(hit.map { Uri.parse(it.photo.uri) })
    }

    private fun finishGalleryDelete() {
        val removed = deletedPhotos
        // 一张都没删成时保留勾选，让他能原地重来；删掉了才退出多选。
        val keepSelection = removed.isEmpty()
        resetDeleteWait()
        if (!keepSelection) {
            selected = emptyMap()
            active = false
        }
        dlog("收口，共删掉 " + removed.size + " 张")
        if (removed.isEmpty()) {
            if (error == null) error = "删除失败，照片还在手机相册里"
            refreshSoon()
        } else {
            message = "已从手机相册删除 " + removed.size + " 张"
            scope.launch {
                // 库里同步：标记隐藏，不物理删 DB 行（版本、相册、工作台引用都指向它）。
                val outcome = runCatching {
                    withContext(NonCancellable + Dispatchers.IO) {
                        EditStore.hidePhotosByUri(context, removed.map { it.uri })
                    }
                }
                outcome.exceptionOrNull()?.let { failure ->
                    dlog("图库同步隐藏失败 " + failure)
                    error = "相册里已经删掉了，但本应用图库没能同步移除：" + failure.message.orEmpty()
                }
                dlog("图库同步隐藏 " + outcome.getOrNull() + " 条")
                refresh()
            }
        }
    }

    fun leave() {
        if (committing) return
        job?.cancel()
        job = null
        pending = false
        clear()
    }
}
