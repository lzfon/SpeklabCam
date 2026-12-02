package com.spektralab.android.data.tether.nikon

/** 相机存储卡上的一张照片（只保留链表与下载需要的字段）。 */
data class CameraStorageFile(
    val handle: Int,
    val fileName: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val isRaw: Boolean,
    val isDownloaded: Boolean = false,
    /** 机身缩略图（GetThumb 0x100A）。RAW 可能没有。 */
    val thumb: ByteArray? = null,
    /** 列表页读到的 EXIF 摘要；读不到为 null。 */
    val exif: String? = null,
) {
    val sizeFormatted: String
        get() = when {
            sizeBytes <= 0L -> "--"
            sizeBytes < 1024 * 1024 -> "%.0f KB".format(sizeBytes / 1024.0)
            else -> "%.1f MB".format(sizeBytes / 1024.0 / 1024.0)
        }
}