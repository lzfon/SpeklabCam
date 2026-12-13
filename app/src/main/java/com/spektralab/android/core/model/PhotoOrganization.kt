package com.spektralab.android.core.model

import java.text.Normalizer
import java.util.Locale

internal enum class PhotoLabel(val id: String) {
    NONE("none"), RED("red"), YELLOW("yellow"), GREEN("green"), BLUE("blue"), PURPLE("purple");

    companion object {
        fun fromId(id: String): PhotoLabel = entries.firstOrNull { it.id == id } ?: error("UNSUPPORTED_PHOTO_LABEL")
    }
}

internal data class PhotoOrganization(
    val rating: Int = 0,
    val label: PhotoLabel = PhotoLabel.NONE,
    val albums: Set<String> = emptySet(),
    /** 待删除软标记：只打标、不立即删原图也不隐藏，供后续按标筛选批量清理（可逆）。 */
    val flagged: Boolean = false,
    val revision: Long = 0,
) {
    init { require(rating in 0..5 && revision >= 0) }
}

internal data class PhotoAlbum(val id: String, val name: String, val count: Long)

/** 排列方式。IMPORT 是这套库一直以来的默认序（按导入先后与编辑先后）；
 *  DATE_* 按拍摄日期排，读不到拍摄日期的行退回自己的入库/编辑时间，不会掉到最后看不见。 */
internal enum class PhotoSortOrder(val id: String) {
    IMPORT("import"), DATE_ASC("date_asc"), DATE_DESC("date_desc");

    /** 日期序才需要在列表和宫格里插日期分隔标注。 */
    val byDate: Boolean get() = this != IMPORT

    companion object {
        fun fromId(id: String?): PhotoSortOrder = entries.firstOrNull { it.id == id } ?: IMPORT
    }
}

internal data class PhotoLibraryFilter(
    val albumId: String? = null,
    val minimumRating: Int = 0,
    val label: PhotoLabel? = null,
    val unratedOnly: Boolean = false,
    /** 「未分组」：只看没有任何相册归属的照片，与指定相册互斥。 */
    val ungroupedOnly: Boolean = false,
    /** 只看打了「待删除」软标记的照片。 */
    val flaggedOnly: Boolean = false,
    /** 排列方式，只改顺序、不算筛选，所以不进 active。 */
    val sort: PhotoSortOrder = PhotoSortOrder.IMPORT,
) {
    init {
        require(minimumRating in 0..5 && !(unratedOnly && minimumRating > 0))
        require(!ungroupedOnly || albumId == null) { "ALBUM_FILTER_CONFLICT" }
    }
    val active: Boolean get() = albumId != null || minimumRating != 0 || label != null || unratedOnly || ungroupedOnly || flaggedOnly
}

internal object AlbumNames {
    fun normalize(name: String): String = Normalizer.normalize(name.trim(), Normalizer.Form.NFC).also {
        require(it.isNotBlank() && it.codePointCount(0, it.length) <= 40 && it.none(Char::isISOControl)) { "INVALID_ALBUM_NAME" }
    }
    fun key(name: String): String = normalize(name).lowercase(Locale.ROOT)
}
