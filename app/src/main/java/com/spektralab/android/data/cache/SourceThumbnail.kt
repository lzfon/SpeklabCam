package com.spektralab.android.data.cache

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface

/** 按原片解一张小图：位图缩放（JPEG/PNG/HEIF）走 BitmapFactory 的 inSampleSize，
 *  RAW 只取 EXIF 内嵌缩略图——翻列表绝不去解一份 RAW 的全尺寸数据。
 *  长边与 EffectThumbnailStore.MAX_EDGE 同一档，两边画质看着才一致。
 *  读不到（原片已被删、没有内嵌图、权限没了）返回 null，调用方按未命中处理。 */
internal object SourceThumbnail {
    private const val EDGE = EffectThumbnailStore.MAX_EDGE

    fun decode(resolver: ContentResolver, uri: Uri): Bitmap? =
        decodeBitmap(resolver, uri) ?: decodeEmbedded(resolver, uri)

    private fun decodeBitmap(resolver: ContentResolver, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > EDGE) inSampleSize *= 2
        }
        return runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } }.getOrNull()
    }

    private fun decodeEmbedded(resolver: ContentResolver, uri: Uri): Bitmap? {
        val embedded = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).thumbnail }
        }.getOrNull() ?: return null
        val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(embedded, 0, embedded.size, header)
        if (header.outWidth <= 0 || header.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(header.outWidth, header.outHeight) / inSampleSize > EDGE) inSampleSize *= 2
        }
        return runCatching { BitmapFactory.decodeByteArray(embedded, 0, embedded.size, options) }.getOrNull()
    }
}
