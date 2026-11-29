package com.spektralab.android.feature.gallery

import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import com.spektralab.android.core.model.EditVersionUri

/**
 * 「从手机相册删除」的底层动作——真删原图，不是 App 内隐藏。
 *
 * 平台规则（决定上层能做成什么样）：
 *  - Android 11+：`MediaStore.createDeleteRequest` 可以一次交多张，系统只弹一个授权框；
 *  - Android 10：没有批量接口，只能逐张试删，被拦住时从 `RecoverableSecurityException` 里取授权 intent，
 *    所以多选 N 张就是 N 次系统框，绕不掉；
 *  - Android 9 及以下：需要 `WRITE_EXTERNAL_STORAGE`，本 App 没申请（避免连带触发存储与照片选取器权限口径），
 *    直接不支持，界面提示去系统相册删。
 * 我们自己写进相册的文件（OWNER_PACKAGE_NAME == 本包名）本来就有删除权，不用过系统授权。
 *
 * 注意：系统那道授权框不是我们的 UI，任何 App 都抑制不了；「不再提醒」只能跳过 App 自己的二次确认。
 */
internal object GalleryDelete {
    /** 这颗功能在当前设备上可用吗（Android 10 起）。 */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** 只有系统相册里的媒体条目能这样删；App 派生成片、SAF 文档等一律排除，免得误删别的存储位置。 */
    fun inMediaStore(uri: Uri): Boolean {
        if (EditVersionUri.owns(uri)) return false
        val authority = uri.authority ?: return false
        return authority == "media" || authority.endsWith(".media") ||
            authority == MediaStore.AUTHORITY || authority == "media.external"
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
            try { context.contentResolver.delete(uri, null, null) } catch (_: Exception) { }
            if (!exists(context, uri)) gone += uri
        }
        return gone
    }

    /** Android 11+ 的批量授权：一次弹一个系统框。失败返回 null（上层报“删不了”）。 */
    fun batchConsent(context: Context, uris: List<Uri>): IntentSenderRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return null
        return try {
            IntentSenderRequest.Builder(MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender).build()
        } catch (_: Exception) { null }
    }

    /**
     * Android 10 的单张授权：先试删，成功就说明本来有权（返回 alreadyDeleted=true）；
     * 被拦住则把系统授权 intent 交出去。
     */
    fun consentOne(context: Context, uri: Uri): QConsent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return QConsent(null, false)
        return try {
            context.contentResolver.delete(uri, null, null)
            QConsent(null, !exists(context, uri))
        } catch (security: RecoverableSecurityException) {
            // getUserAction() 返回 RemoteAction，其 actionIntent（PendingIntent）就是系统删除授权动作。
            QConsent(runCatching {
                IntentSenderRequest.Builder(security.userAction.actionIntent).build()
            }.getOrNull(), false)
        } catch (_: Exception) { QConsent(null, false) }
    }

    /** [request] 要拉起的系统授权；[alreadyDeleted] 为 true 表示不用问就已经删掉了。 */
    data class QConsent(val request: IntentSenderRequest?, val alreadyDeleted: Boolean)
}
