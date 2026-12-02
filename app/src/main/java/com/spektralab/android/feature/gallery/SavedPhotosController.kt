package com.spektralab.android.feature.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.exifinterface.media.ExifInterface
import com.spektralab.android.R
import com.spektralab.android.data.cache.EffectThumbnailStore
import com.spektralab.android.data.library.SavedPhoto
import com.spektralab.android.data.local.EditStore
import com.spektralab.android.data.library.SourceProbe
import com.spektralab.android.core.model.SavedEditSession
import com.spektralab.android.core.model.SourceEvidence
import com.spektralab.android.core.model.PhotoLibraryFilter
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Metadata loads and at most two bounded thumbnail reads; never starts the film engine. */

/** 列表缩略图的长边：与 EffectThumbnailStore.MAX_EDGE 保持一致。 */
private const val THUMB_EDGE = 512
internal class SavedPhotosController(
    private val context: Context,
    private val scope: CoroutineScope,
    /** 相册真删成功后的收尾：把这些 uri 从工作台摘掉（由编辑器注入，图库不直接改编辑器状态）。 */
    onGalleryDeleted: (List<Uri>) -> Unit = {},
) {
    val organization = PhotoOrganizationController(context, scope, ::refresh)
    val versions = EditVersionsController(context, scope)
    val selection = PhotoSelectionController(context, scope,
        { !loading && !organization.pending && sourceJob?.isActive != true && !opening }, ::refresh)
        .also { it.onGalleryDeleted = onGalleryDeleted }
    var filter by mutableStateOf(PhotoLibraryFilter())
        private set
    var matchingCount by mutableStateOf(0L)
        private set
    var totalCount by mutableStateOf(0L)
        private set
    /** 「未分组」目录的张数，相册下拉菜单里显示。 */
    var ungroupedCount by mutableStateOf(0L)
        private set
    fun applyFilter(value: PhotoLibraryFilter) {
        if (selection.active || selection.pending || sourceJob?.isActive == true || opening || organization.pending || filter == value) return
        filter = value
        fetch(false)
    }
    var photos by mutableStateOf<List<SavedPhoto>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var sourceErrors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var thumbnails by mutableStateOf<Map<String, Bitmap>>(emptyMap())
        private set
    var savedSession by mutableStateOf<SavedEditSession?>(null)
        private set
    var sessionError by mutableStateOf<String?>(null)
        private set
    var sourceMessage by mutableStateOf<String?>(null)
        private set
    var checkingAsset by mutableStateOf<String?>(null)
        private set
    var committingSource by mutableStateOf(false)
        private set
    var pendingRelink: SavedPhoto? = null
        private set
    private var sourceJob: Job? = null
    private val reads = Semaphore(2)
    private var load: Job? = null
    private var opening = false
    private val thumbJobs = mutableMapOf<String, Job>()
    private val visibleThumbnails = mutableSetOf<String>()
    /** 每张已缓存缩略图对应的参数修订号：效果图写盘后修订号会变，据此把看旧的换掉。 */
    private val thumbnailRevisions = mutableMapOf<String, Long>()

    fun refresh() = fetch(false)
    fun more() { if (hasMore && !loading) fetch(true) }
    private fun fetch(append: Boolean) {
        if (selection.pending || sourceJob?.isActive == true || opening) return
        load?.cancel()
        loading = true; error = null
        val offset = if (append) photos.size else 0
        val requestedFilter = filter
        // Register ownership before a cache-fast request can finish inline.
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val (page, session) = withContext(Dispatchers.IO) {
                    EditStore.photoLibraryPage(context, requestedFilter, offset) to runCatching { EditStore.savedSession(context) }
                }
                if (requestedFilter != filter) return@launch
                // A deleted album falls back to All. No hidden empty filter remains selected.
                if (requestedFilter.albumId != null && page.albums.none { it.id == requestedFilter.albumId }) {
                    filter = requestedFilter.copy(albumId = null)
                    fetch(false)
                    return@launch
                }
                organization.albums = page.albums
                organization.primeInlineMembership(page.memberships)
                matchingCount = page.matchingCount
                totalCount = page.totalCount
                ungroupedCount = page.ungroupedCount
                photos = if (append) (photos + page.photos).distinctBy { it.assetId } else page.photos
                dropStaleThumbnails()
                savedSession = session.getOrNull()
                sessionError = if (session.isFailure) context.getString(R.string.photos_session_load_error) else null
                hasMore = photos.size < matchingCount
                sourceErrors = emptyMap()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = context.getString(R.string.photos_load_error) }
            finally { if (load === currentCoroutineContext()[Job]) loading = false }
        }
        load = request
        request.start()
    }

    fun thumbnail(photo: SavedPhoto) {
        visibleThumbnails += photo.assetId
        if (thumbnails.containsKey(photo.assetId) || thumbJobs[photo.assetId]?.isActive == true) return
        loadThumbnail(photo)
    }

    /** 取一张缩略图放进缓存。屏上已经有画面时不先清空：新图取到才替换，
     *  否则首页宫格会出现整格只有占位图标的空位，要滚出屏幕再滚回来才补上。 */
    private fun loadThumbnail(photo: SavedPhoto) {
        thumbJobs.remove(photo.assetId)?.cancel()
        thumbJobs[photo.assetId] = scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { reads.withPermit {
                    // 先取编辑页落盘的效果图；列表里的修订号可能比库里旧，未命中就按库里最新那条再试一次，
                    // 这样刚从编辑页返回、列表还没重拉的行也能立刻显示成品画面。都没有才解原图。
                    effectThumbnail(photo) ?: decode(Uri.parse(photo.uri))
                } }
                if (bitmap != null) {
                    val next = LinkedHashMap(thumbnails)
                    next[photo.assetId] = bitmap
                    thumbnailRevisions[photo.assetId] = photo.revision
                    // Detached bitmaps may still belong to a Compose draw; let GC own their release.
                    thumbnails = trimThumbnails(next)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Opening a row reports actionable permission/missing errors. */ }
            finally { if (thumbJobs[photo.assetId] === currentCoroutineContext()[Job]) thumbJobs.remove(photo.assetId) }
        }
    }
    fun cancelThumbnail(id: String) {
        visibleThumbnails -= id
        thumbJobs.remove(id)?.cancel()
        thumbnails = trimThumbnails(LinkedHashMap(thumbnails))
        // 修订号跟着缓存位图走：位图还在，记录就还得留着，否则刷新时没人知道这行已经旧了。
        // 之前是无条件清记录，结果是这行滚出屏幕期间参数改过版，回到视口时缓存里那张旧效果图
        // 会一直显示下去（首页宫格、图库都会碰到）。
        if (!thumbnails.containsKey(id)) thumbnailRevisions -= id
    }

    /** 列表刷新后，参数已经改过版的行重新取一次：正在显示的那几张留着旧画面等 replacement，
     *  屏幕外的直接丢掉，回到视口时自然按新参数取。 */
    private fun dropStaleThumbnails() {
        if (thumbnailRevisions.isEmpty()) return
        photos.forEach { row ->
            val seen = thumbnailRevisions[row.assetId] ?: return@forEach
            if (seen == row.revision) return@forEach
            if (row.assetId in visibleThumbnails) loadThumbnail(row)
            else {
                thumbnails = thumbnails - row.assetId
                thumbnailRevisions -= row.assetId
                thumbJobs.remove(row.assetId)?.cancel()
            }
        }
    }

    private fun trimThumbnails(next: LinkedHashMap<String, Bitmap>): Map<String, Bitmap> {
        // 效果图缩略图比原来的 384 长边大一档，内存里同时留 16 张：平板一屏可能Compose更多行，
        // 且正在显示的那张绝不能被淘汰——否则它的效果要等重新组合才恢复。
        while (next.size > 16) {
            val retired = next.keys.firstOrNull { it !in visibleThumbnails } ?: break
            next.remove(retired)
        }
        return next
    }

    fun open(photo: SavedPhoto, onReady: (Uri) -> Unit) {
        if (loading) return
        load?.cancel()
        loading = true
        opening = true
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val uri = Uri.parse(photo.uri)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.close() ?: error("SOURCE_MISSING")
                    val latest = EditStore.savedPhoto(context, photo.assetId) ?: error("EDIT_MISSING")
                    check(latest.uri == photo.uri) { "SOURCE_RELINKED" }
                    if (latest.sourceSha256 != null) {
                        val job = currentCoroutineContext()
                        val source = SourceProbe.inspect(context, uri) { job.ensureActive() }
                        job.ensureActive()
                        EditStore.checkSavedSource(context, latest, source)
                    }
                    EditStore.load(context, uri) ?: error("EDIT_MISSING")
                }
                sourceErrors = sourceErrors - photo.assetId
                onReady(uri)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { sourceErrors = sourceErrors + (photo.assetId to sourceFailure(error)) }
            finally {
                if (load === currentCoroutineContext()[Job]) {
                    opening = false
                    loading = false
                }
            }
        }
        load = request
        request.start()
    }

    fun prepareRelink(photo: SavedPhoto) {
        if (!loading) pendingRelink = photo
    }

    fun cancelRelinkPicker() { pendingRelink = null }

    fun leave() {
        selection.leave()
        versions.leave()
        val abandoned = load
        load = null
        opening = false
        abandoned?.cancel()
        if (checkingAsset == null) loading = false
        cancelSourceCheck()
    }

    fun cancelSourceCheck() {
        if (committingSource) return
        val abandoned = sourceJob
        sourceJob = null
        checkingAsset = null
        if (abandoned != null) loading = false
        abandoned?.cancel()
    }

    fun checkSource(photo: SavedPhoto) = sourceOperation(photo) {
        val evidence = inspect(Uri.parse(photo.uri))
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            committingSource = true
            withContext(Dispatchers.IO) { EditStore.checkSavedSource(context, photo, evidence) }
            replaceRow(photo.assetId)
            sourceMessage = context.getString(R.string.photos_source_checked)
        }
    }

    fun relink(uri: Uri, onRelink: (Uri, Uri) -> Unit, persistentAccess: Boolean = true) {
        val photo = pendingRelink ?: run {
            error = context.getString(R.string.photos_source_selection_expired)
            return
        }
        pendingRelink = null
        if (sourceJob?.isActive == true || opening) return
        // A document picker can resume the screen and start a refresh before its result arrives.
        // The explicit selection owns this operation; do not silently drop it behind that refresh.
        load?.cancel()
        loading = false
        sourceOperation(photo) {
            val evidence = inspect(uri)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                committingSource = true
                withContext(Dispatchers.IO) { EditStore.relinkSavedSource(context, photo, evidence) }
                onRelink(Uri.parse(photo.uri), uri)
                cancelThumbnail(photo.assetId)
                thumbnails = thumbnails - photo.assetId
                replaceRow(photo.assetId)
                photos.firstOrNull { it.assetId == photo.assetId }?.let(::thumbnail)
                savedSession = withContext(Dispatchers.IO) { EditStore.savedSession(context) }
                sourceMessage = context.getString(if (persistentAccess) R.string.photos_source_relinked else R.string.photos_source_temporary)
            }
        }
    }

    fun restoreSession(onRestore: (SavedEditSession) -> Unit) {
        if (loading) return
        load?.cancel()
        loading = true
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val session = withContext(Dispatchers.IO) { EditStore.savedSession(context) }
                savedSession = session
                if (session != null && session.photos.isNotEmpty()) onRestore(session)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = context.getString(R.string.photos_session_load_error) }
            finally { if (load === currentCoroutineContext()[Job]) loading = false }
        }
        load = request
        request.start()
    }

    /** 关闭列表加载失败弹窗：清掉错误态，空态判断随之恢复。 */
    fun dismissError() { error = null }
    /** 关闭工作台会话读取失败弹窗。 */
    fun dismissSessionError() { sessionError = null }

    private fun sourceOperation(photo: SavedPhoto, action: suspend () -> Unit) {
        if (loading) return
        load?.cancel()
        loading = true
        checkingAsset = photo.assetId
        sourceMessage = null
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                action()
                sourceErrors = sourceErrors - photo.assetId
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { sourceErrors = sourceErrors + (photo.assetId to sourceFailure(error)) }
            finally {
                if (sourceJob === currentCoroutineContext()[Job]) {
                    loading = false
                    checkingAsset = null
                    committingSource = false
                }
            }
        }
        sourceJob = request
        request.start()
    }

    private suspend fun inspect(uri: Uri): SourceEvidence = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        SourceProbe.inspect(context, uri) { job.ensureActive() }
    }

    private suspend fun replaceRow(assetId: String) {
        val row = withContext(Dispatchers.IO) { EditStore.savedPhoto(context, assetId) } ?: error("EDIT_MISSING")
        photos = photos.map { if (it.assetId == assetId) row else it }
    }

    private fun sourceFailure(error: Exception): String {
        val reason = generateSequence<Throwable>(error) { it.cause }.last().message
        return context.getString(when (reason) {
            "SOURCE_CONTENT_CHANGED" -> R.string.photos_source_changed
            "SOURCE_BASELINE_MISSING" -> R.string.photos_source_baseline_missing
            "SOURCE_ALREADY_REGISTERED" -> R.string.photos_source_conflict
            "EDIT_TARGET_CHANGED", "SOURCE_RELINKED" -> R.string.photos_source_stale
            else -> R.string.photos_source_error
        })
    }

    /** 这张照片有没有渲染过并落过盘的效果图：先按行上的修订号取，取不到再按库里最新的取。 */
    private suspend fun effectThumbnail(photo: SavedPhoto): Bitmap? {
        EffectThumbnailStore.get(context, photo.assetId, photo.revision)?.let { return it }
        val latest = runCatching { EditStore.savedPhoto(context, photo.assetId) }.getOrNull() ?: return null
        if (latest.revision == photo.revision) return null
        return EffectThumbnailStore.get(context, photo.assetId, latest.revision)
    }

    /** 编辑页刚落盘一张效果图：正在显示的这张后台重取，新图到了才替换旧画面；
     *  没在屏幕上的先丢掉，等它进视口再取。全程不出现空白格。 */
    fun invalidateThumbnail(assetId: String) {
        val row = photos.firstOrNull { it.assetId == assetId }
        if (row != null && assetId in visibleThumbnails) {
            loadThumbnail(row)
            return
        }
        if (thumbnails.containsKey(assetId) || thumbnailRevisions.containsKey(assetId)) {
            thumbnails = thumbnails - assetId
            thumbnailRevisions -= assetId
            thumbJobs.remove(assetId)?.cancel()
        }
    }

    private fun decode(uri: Uri): Bitmap? {
        // 512 跟编辑页落盘的效果图同一档：原来解 384，同一屏里渲染过的那几张明显更清晰，
        // 未渲染的反而糊，看着像两种画质。
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > THUMB_EDGE) inSampleSize *= 2
            }
            return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
        // RAW embedded thumbnail only; a gallery scroll never demosaics an original RAW.
        val embedded = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).thumbnail } ?: return null
        val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(embedded, 0, embedded.size, header)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(header.outWidth, header.outHeight) / inSampleSize > THUMB_EDGE) inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(embedded, 0, embedded.size, options)
    }
}
