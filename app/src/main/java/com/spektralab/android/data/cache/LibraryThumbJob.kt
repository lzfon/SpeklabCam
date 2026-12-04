package com.spektralab.android.data.cache

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.spektralab.android.core.model.MediaSourceUri
import com.spektralab.android.data.export.ExportMetadata
import com.spektralab.android.data.library.SavedPhoto
import com.spektralab.android.data.local.EditStore
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 库里小图的后台补齐队列。
 *
 *  两件事，同一次开文件顺手一起做完，不额外多读一遍原片：
 *   - 原图底缩略图：这张既没有效果图也没有底图时，解一张长边 512 落盘。
 *     做完之后这张照片在任何宫格/列表里都是「磁盘命中、立刻显示」，
 *     不会再出现只有占位图标的空格，也不会每次滚到视口都重解一次原图。
 *   - 拍摄日期：assets.captured_at 为空时读 EXIF 的 DateTimeOriginal，读不到再退回相册的
 *     DATE_TAKEN，都没有就留空（按日期排列时那几行退回自己的入库时间，不会看不见）。
 *
 *  一次只处理一张，中间歇 200ms：这是后台补图，不能跟正在显示的画面抢 CPU/GPU。
 *  同一个进程里每张只试一次（tried），原片真读不到的不会一直重试。
 */
internal object LibraryThumbJob {
    private val queue = ConcurrentLinkedQueue<Need>()
    private val pending = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val tried = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private var worker: Job? = null
    private var pruned = false

    private class Need(val assetId: String, val uri: Uri, val thumb: Boolean, val date: Boolean)

    /** 分页加载 / 导入之后叫一次；只把「还缺东西」的行排进队，重复调用不打断已在跑的活。 */
    fun ensure(scope: CoroutineScope, context: Context, photos: List<SavedPhoto>) {
        if (photos.isEmpty()) return
        val present = EffectThumbnailStore.presentAssetIds(context)
        photos.forEach { photo ->
            val needThumb = photo.assetId !in present
            val needDate = photo.capturedAt == null
            if (!needThumb && !needDate) return@forEach
            if (photo.assetId in tried || !pending.add(photo.assetId)) return@forEach
            queue.add(Need(photo.assetId, Uri.parse(photo.uri), needThumb, needDate))
        }
        start(scope, context)
    }

    private fun start(scope: CoroutineScope, context: Context) {
        if (worker?.isActive == true) return
        worker = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val next = queue.poll()
                if (next == null) {
                    pending.clear()
                    if (!pruned) { pruned = true; pruneOrphans(context) }
                    break
                }
                pending -= next.assetId
                tried += next.assetId
                runCatching { work(context, next) }
                delay(200)
            }
        }
    }

    private suspend fun work(context: Context, need: Need) = withContext(Dispatchers.IO) {
        // 选择器代理地址先还原成真实相册条目：EXIF、内嵌缩略图、DATE_TAKEN 都在那边才全。
        val source = MediaSourceUri.resolveForOriginal(context, need.uri)
        val resolver = context.contentResolver
        if (need.date) {
            val millis = exifMillis(resolver, source) ?: mediaStoreMillis(resolver, source)
            if (millis != null) runCatching { EditStore.setCapturedAt(context, need.assetId, millis) }
        }
        if (!need.thumb) return@withContext
        if (EffectThumbnailStore.getOriginal(context, need.assetId) != null) return@withContext
        val bitmap = SourceThumbnail.decode(resolver, source) ?: return@withContext
        val wrote = runCatching { EffectThumbnailStore.putOriginal(context, need.assetId, bitmap) }.getOrDefault(false)
        if (bitmap.isRecycled.not()) bitmap.recycle()
        if (wrote) android.util.Log.i("SpekThumb", "原图底落盘 ${need.assetId}")
    }

    private fun exifMillis(resolver: android.content.ContentResolver, uri: Uri): Long? = runCatching {
        resolver.openInputStream(uri)?.use { ExportMetadata.takenMillis(ExifInterface(it)) }
    }.getOrNull()

    /** EXIF 里没日期时间的（有些厂商 RAW、被系统剥过元数据）退回相册自己的拍摄时刻列。 */
    private fun mediaStoreMillis(resolver: android.content.ContentResolver, uri: Uri): Long? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }
    }.getOrNull()

    /** 队列跑空过一次就回收一次孤儿：库里已经没有的记录，磁盘上残留的小图清掉。 */
    private fun pruneOrphans(context: Context) {
        runCatching {
            val removed = EffectThumbnailStore.pruneOrphans(context, EditStore.visibleAssetIds(context))
            if (removed > 0) android.util.Log.i("SpekThumb", "孤儿回收 $removed 个小图文件")
        }
    }
}
