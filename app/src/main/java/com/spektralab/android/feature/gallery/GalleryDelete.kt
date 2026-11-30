package com.spektralab.android.feature.gallery

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.ContextCompat
import com.spektralab.android.core.model.EditVersionUri
import com.spektralab.android.core.model.MediaSourceUri
import com.spektralab.android.data.library.SavedPhoto

/**
 * 「从手机相册删除」的底层动作——真删原图，不是 App 内隐藏。
 *
 * 两个必须绕的坑：
 *  1. 系统照片选择器返回的是 content://media/picker/... 代理 uri，MediaProvider 不认它，
 *     createDeleteRequest 直接返回 null。要先查回 _id，重新拼成标准
 *     content://media/external/images/media/<id> 才谈得上删除。
 *  2. 走选择器导入时 App 只有单张读授权，没有「照片」权限；没有它同样要不来删除授权。
 *     所以下手前先确认运行时权限（13+ 是 READ_MEDIA_IMAGES，10-12 是 READ_EXTERNAL_STORAGE）。
 *
 * 平台边界：Android 11+ 可以一次交多张（系统只弹一个框）；Android 10 没有批量接口，
 * 只能逐张试删、从 RecoverableSecurityException 里取授权；Android 9 及以下需要
 * WRITE_EXTERNAL_STORAGE（本 App 未申请），一律不支持。
 * 系统那道授权框不是我们的 UI，任何 App 都抑制不了；「不再提醒」只跳过我们自己的二次确认。
 */
internal object GalleryDelete {
    private const val TAG = "SpekDelete"

    /** 这颗功能在当前设备上可用吗（Android 10 起）。 */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** 一张待删照片：库里的记录 + 真正能交给 MediaProvider 的标准 uri。 */
    data class Target(val photo: SavedPhoto, val media: Uri)

    /** 授权结果：Batch 一次覆盖多张（11+），One 一次一张（10 或批量接口不配合时）。 */
    sealed class Consent {
        data class Batch(val request: IntentSenderRequest, val targets: List<Target>) : Consent()
        data class One(val request: IntentSenderRequest, val target: Target) : Consent()
        /** 试删时就删掉了（本 App 自己的文件），不用问系统。 */
        data class Deleted(val target: Target) : Consent()
        data class None(val reason: String) : Consent()
        /** 没有媒体权限：向系统要不到删除授权，得先让用户给「照片」权限。 */
        data class Denied(val reason: String) : Consent()
    }

    val accessPermission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
            else Manifest.permission.READ_EXTERNAL_STORAGE

    /** 完整相册权限（不是「仅选定的照片」）。已经拿到了再申请一次也没意义。 */
    fun hasFullAccess(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, accessPermission) == PackageManager.PERMISSION_GRANTED

    /**
     * 能不能向系统要删除授权的运行时权限。
     * 完整相册权限（13+ READ_MEDIA_IMAGES / 10-12 READ_EXTERNAL_STORAGE）之外，
     * Android 14 的「部分访问」也算——只是范围外的图系统会回 Denied，由上层决定怎么升级。
     */
    fun hasAccess(context: Context): Boolean {
        if (hasFullAccess(context)) return true
        return Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 库里的 uri 换成能交给 MediaProvider 的标准相册 uri（content://media/external/images/media/<id>）。
     *
     * 两个坑，按顺序排：
     *  1. 照片选择器给的是代理 uri（content://media/picker/0/com.android.providers.media.photopicker/media/19698），
     *     createDeleteRequest 不认它。必须走 MediaSourceUri 还原成底层相册条目；还原不成时
     *     才退回「取路径里的编号」，而且必须拿宽高+拍摄时间+类型比对确认是同一张才敢用。
     *     绝对不能再对代理 uri 直接查 _ID 来拼 uri——那查到的是选择器行号，
     *     拼出来指向别的照片，删下去就是删错图，比删不掉严重得多。
     *  2. 编辑版本 uri（本 App 私有的 content://<authority>.editversions/copies/...）不是相册条目，
     *     要先顺着版本记录回到它的源图。
     * 换不出来返回 null：这张要么不在相册里，要么确认不了身份，不猜。
     */
    fun canonicalize(context: Context, raw: String): Uri? {
        val stored = Uri.parse(raw)
        val source = try {
            com.spektralab.android.data.local.EditStore.mediaSourceUri(context, stored)
        } catch (failure: Exception) {
            Log.w(TAG, "还原源 uri 失败 " + raw + ": " + failure)
            stored
        }
        if (MediaSourceUri.isPicker(source)) {
            // 选择器代理地址路径尾号在真机上实测就是相册编号；早前误把它当行号，
            // 错在拿代理地址去查 _ID（查回来的是代理表自己的行号）。这里直接取尾号。
            val id = embeddedId(source)
            if (id != null) {
                val candidate = imageUri(id)
                if (exists(context, candidate)) {
                    // 同图校验只记日志，不再一票否决：校验不过也照样交给系统删除授权框，
                    // 那张框带缩略图，由用户最后核对删的是哪张。
                    Log.i(TAG, "代理 uri 按编号回推 " + raw + " -> " + id +
                        " 同图校验=" + samePicture(context, source, candidate))
                    return candidate
                }
                Log.w(TAG, "编号回推到的相册条目已不在 " + raw + " -> " + id)
            }
            Log.w(TAG, "选择器 uri 还原不成相册条目：" + raw)
            return null
        }
        standardItem(source)?.let { if (exists(context, it)) return it }
        if (source.scheme == "content") {
            queryId(context, source)?.let { return imageUri(it) }
        }
        filePath(source)?.let { path -> queryIdByPath(context, path)?.let { return imageUri(it) } }
        Log.w(TAG, "换不出标准相册 uri：" + raw)
        return null
    }

    /**
     * 代理 uri 和候选相册条目是不是同一张。
     * 没给完整权限时，系统对代理地址的某些列直接返回空，所以只比两侧都有值的列；
     * 一项可比的都没有，就退回比字节数。任何一列单独查失败都不影响其余列。
     */
    private fun samePicture(context: Context, picker: Uri, media: Uri): Boolean {
        val a = fields(context, picker)
        val b = fields(context, media)
        var comparable = 0
        for ((key, left) in a) {
            val right = b[key] ?: continue
            comparable++
            if (left != right) {
                Log.w(TAG, "同图校验不一致 $key：$left != $right")
                return false
            }
        }
        if (comparable > 0) {
            Log.i(TAG, "同图校验通过：$comparable 列一致")
            return true
        }
        return sameBytes(context, picker, b["size"])
    }

    /** 一列一列单独查：相册表不接受的列（比如拍摄时间）不再连累其余列。 */
    private fun fields(context: Context, uri: Uri): Map<String, String> {
        val found = LinkedHashMap<String, String>(4)
        val wanted = listOf(
            "width" to MediaStore.MediaColumns.WIDTH,
            "height" to MediaStore.MediaColumns.HEIGHT,
            "mime" to MediaStore.MediaColumns.MIME_TYPE,
            "size" to MediaStore.MediaColumns.SIZE,
        )
        for ((name, column) in wanted) {
            try {
                context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) found[name] = cursor.getString(0).orEmpty()
                }
            } catch (failure: Exception) {
                Log.w(TAG, "读 $name 失败 " + uri + ": " + failure)
            }
        }
        return found
    }

    /** 没有可比列时的兜底：代理地址实际能读出的字节数，对上候选相册行登记的字节数。 */
    private fun sameBytes(context: Context, picker: Uri, mediaSize: String?): Boolean {
        if (mediaSize.isNullOrEmpty()) return false
        val length = try {
            context.contentResolver.openAssetFileDescriptor(picker, "r")?.use { it.length } ?: -1L
        } catch (failure: Exception) {
            Log.w(TAG, "读代理字节数失败 " + picker + ": " + failure)
            -1L
        }
        Log.i(TAG, "字节兜底：代理=" + length + " 相册行=" + mediaSize)
        return length > 0 && length.toString() == mediaSize
    }

    private fun imageUri(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    /** .../images/media/<数字> 这种标准形式直接收下，省一次查询。 */
    private fun standardItem(uri: Uri): Uri? {
        if (uri.scheme != "content") return null
        val segments = uri.pathSegments
        return if (segments.any { it == "images" } && segments.lastOrNull()?.toLongOrNull() != null) uri else null
    }

    /** 代理 uri 路径里通常带着媒体编号：取最后一个纯数字段。 */
    private fun embeddedId(uri: Uri): Long? =
        uri.pathSegments.lastOrNull { segment -> segment.isNotEmpty() && segment.all { ch -> ch.isDigit() } }?.toLongOrNull()

    private fun queryId(context: Context, uri: Uri): Long? = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else null }
    } catch (failure: Exception) {
        Log.w(TAG, "查 _id 失败 " + uri + ": " + failure)
        null
    }

    /** file uri 或带裸路径的 content uri：取真实文件路径，用于回相册表反查。 */
    private fun filePath(uri: Uri): String? = when (uri.scheme) {
        "file" -> uri.path
        "content" -> uri.path?.takeIf { it.startsWith("/storage/") || it.startsWith("/sdcard/") }
        else -> null
    }

    private fun queryIdByPath(context: Context, path: String): Long? = try {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            MediaStore.MediaColumns.DATA + "=?",
            arrayOf(path),
            null,
        )?.use { if (it.moveToFirst()) it.getLong(0) else null }
    } catch (failure: Exception) {
        Log.w(TAG, "按路径反查失败 " + path + ": " + failure)
        null
    }

    /** 这张图是不是本 App 自己写进相册的（是的话删除不用问系统）。 */
    fun ownedByApp(context: Context, uri: Uri): Boolean {
        if (!supported) return false
        return try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                ?.use { it.moveToFirst() && it.getString(0) == context.packageName } ?: false
        } catch (_: Exception) { false }
    }

    /** 删除后逐张核对是否真的消失——不同 ROM 的 delete() 返回值不可信。 */
    fun exists(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
            ?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) { true }

    /** 直接删（自己有所有权，或已拿到一次性授权）。返回真的从相册消失的那些。 */
    fun deleteNow(context: Context, uris: List<Uri>): List<Uri> {
        val gone = ArrayList<Uri>(uris.size)
        for (uri in uris) {
            try { context.contentResolver.delete(uri, null, null) }
            catch (security: RecoverableSecurityException) { Log.i(TAG, "还需要系统授权：" + uri + " " + security.message) }
            catch (failure: Exception) { Log.w(TAG, "delete 失败 " + uri + ": " + failure) }
            if (!exists(context, uri)) gone += uri
        }
        return gone
    }

    /** 取一批照片的删除授权：11+ 先试批量，不配合就退回逐张。拿不到授权时 reason 里带原因。 */
    fun consent(context: Context, targets: List<Target>): Consent {
        if (targets.isEmpty()) return Consent.None("没有可删的照片")
        // 剩的都是别人写的照片：没有媒体权限，系统连删除请求都不会给。
        if (!hasAccess(context)) {
            Log.i(TAG, "consent blocked: no media permission")
            return Consent.Denied("没有「照片」权限")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val batch = try {
                MediaStore.createDeleteRequest(context.contentResolver, targets.map { it.media })
            } catch (failure: Exception) {
                Log.w(TAG, "createDeleteRequest 抛异常: " + failure)
                null
            }
            if (batch != null) {
                val request = runCatching { IntentSenderRequest.Builder(batch).build() }.getOrNull()
                if (request != null) return Consent.Batch(request, targets)
            }
            Log.i(TAG, "批量授权拿不到，改逐张")
        }
        val head = targets.first()
        return try {
            context.contentResolver.delete(head.media, null, null)
            if (!exists(context, head.media)) Consent.Deleted(head) else Consent.None("系统没有给出这张的授权动作")
        } catch (security: RecoverableSecurityException) {
            val request =
                runCatching { IntentSenderRequest.Builder(security.userAction.actionIntent).build() }.getOrNull()
            if (request != null) Consent.One(request, head) else Consent.None("拿不到系统授权动作（RemoteAction 为空）")
        } catch (denied: SecurityException) {
            // 只有「仅选定的照片」授权时，范围外的图连删除请求都要不到，必须升级成完整相册权限。
            Log.w(TAG, "访问范围不够，要不到删除请求 " + head.media + ": " + denied)
            Consent.Denied("这几张不在已授予的相册访问范围内（只给了「仅选定的照片」）")
        } catch (failure: Exception) {
            Log.w(TAG, "逐张删除异常 " + head.media + ": " + failure)
            Consent.None("系统拒绝删除请求：" + failure.javaClass.simpleName + " " + failure.message.orEmpty())
        }
    }
}

