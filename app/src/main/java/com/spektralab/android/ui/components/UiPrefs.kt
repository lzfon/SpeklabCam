package com.spektralab.android.ui.components

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 界面偏好：照片预览是否显示直方图、工作台怎么收起、首页用哪种显示方式，改动即刻生效。 */
object UiPrefs {
    private const val FILE = "theia_ui"
    private const val KEY_SHOW_HISTOGRAM = "preview_histogram"
    private const val KEY_WORKBENCH_AUTO_HIDE = "workbench_auto_hide"
    private const val KEY_WORKBENCH_HIDE_SECONDS = "workbench_hide_seconds"
    private const val KEY_HOME_VIEW = "home_view_mode"
    private const val KEY_SKIP_GALLERY_DELETE_PROMPT = "skip_gallery_delete_prompt"
    /** 图库页的显示形式：列表（默认，一行一张、就地打星打色）或三列宫格。 */
    private const val KEY_GALLERY_VIEW = "gallery_view_mode"
    /** 图库与首页宫格共用的排列方式 id：import / date_asc / date_desc，对应 PhotoSortOrder。 */
    private const val KEY_LIBRARY_SORT = "library_sort"
    /** 相机联机图库页单独一份排列方式：不跟首页串味，但三档口径完全一致。 */
    private const val KEY_CAMERA_GALLERY_SORT = "camera_gallery_sort"
    /** 工作模式：speklab = 现有胶片配方智能显影；lut = LUT 滤镜模式（配方菜单换成 LUT 库）。 */
    private const val KEY_EDIT_MODE = "edit_mode"
    const val MODE_SPEKLAB = "speklab"
    const val MODE_LUT = "lut"
    const val GALLERY_LIST = "list"
    const val GALLERY_GRID_3 = "grid3"
    const val SORT_IMPORT = "import"
    private const val HOME_PREVIEW = "preview"
    /** 老存档里的宫格值，等价于 grid3，读进来时归一化掉。 */
    private const val HOME_GRID_LEGACY = "grid"
    private const val HOME_GRID_2 = "grid2"
    private const val HOME_GRID_3 = "grid3"
    /** 出厂默认改过一次（工作台不再自动收起），用这个号决定要不要把老设备的存档对齐到新一套默认。 */
    private const val DEFAULTS_SYNC = 1
    private const val KEY_DEFAULTS_SYNCED = "ui_defaults_synced"
    private var prefs: SharedPreferences? = null

    /** 照片预览左上角的直方图，默认显示，可在设置里关闭。 */
    var showHistogram by mutableStateOf(true)
        private set

    /** 工作台（照片条）闲置后是否自动收起成一条把手。默认关：收起反而让照片条找不到，想要的人在设置里开。 */
    var workbenchAutoHide by mutableStateOf(false)
        private set

    /** 工作台自动收起的等待秒数，3–10 秒。 */
    var workbenchHideSeconds by mutableStateOf(3)
        private set

    /** 首页预览区显示方式：preview = 当前照片预览框（默认）；grid2 / grid3 = 图库照片宫格，两列或三列。 */
    var homeViewMode by mutableStateOf(HOME_PREVIEW)
        private set

    /** 首页宫格的列数：选宫格两列时是 2，其余一律 3。 */
    val homeGridColumns: Int get() = if (homeViewMode == HOME_GRID_2) 2 else 3

    /**
     * 图库「从手机相册删除」的 App 内二次确认是否跳过。默认不跳。
     * 只影响我们自己那个框；Android 11+ 系统自己的删除授权框仍然每次会弹。
     */
    var skipGalleryDeletePrompt by mutableStateOf(false)
        private set

    /** 首页预览区走的是不是图库宫格（两列或三列都算宫格）。 */
    val homeShowLibraryGrid: Boolean get() = homeViewMode == HOME_GRID_2 || homeViewMode == HOME_GRID_3

    /** 图库页显示形式：list（默认）或 grid3 三列宫格。宫格只换图片显示区域，底栏操作与列表完全一致。 */
    var galleryViewMode by mutableStateOf(GALLERY_LIST)
        private set

    /** 图库页走的是三列宫格吗。 */
    val galleryShowGrid: Boolean get() = galleryViewMode == GALLERY_GRID_3

    /** 排列方式 id（import / date_asc / date_desc）。这里只存字符串，具体枚举由图库那侧解释。 */
    var librarySortId by mutableStateOf(SORT_IMPORT)
        private set

    /**
     * 相机联机图库页的排列方式，三档口径与首页一致（import / date_asc / date_desc）。
     * 默认按日期新→旧：联机拍摄要的就是刚拍的那几张在最上面，日期分隔条也因此默认生效。
     */
    var cameraGallerySortId by mutableStateOf("date_desc")
        private set

    /** 当前工作模式：[MODE_SPEKLAB]（默认）或 [MODE_LUT]。 */
    var editMode by mutableStateOf(MODE_SPEKLAB)
        private set

    /** 是否处在 LUT 滤镜模式。 */
    val isLutMode: Boolean get() = editMode == MODE_LUT

    fun attach(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        if (p.getInt(KEY_DEFAULTS_SYNCED, 0) < DEFAULTS_SYNC)
            // 只对齐这三项，别的偏好（隐藏秒数）不动；对齐过一次就不再覆盖用户后续的手动选择。
            p.edit()
                .putBoolean(KEY_WORKBENCH_AUTO_HIDE, false)
                .putBoolean(KEY_SHOW_HISTOGRAM, true)
                .putString(KEY_HOME_VIEW, HOME_PREVIEW)
                .putInt(KEY_DEFAULTS_SYNCED, DEFAULTS_SYNC)
                .apply()
        showHistogram = p.getBoolean(KEY_SHOW_HISTOGRAM, true)
        workbenchAutoHide = p.getBoolean(KEY_WORKBENCH_AUTO_HIDE, false)
        workbenchHideSeconds = p.getInt(KEY_WORKBENCH_HIDE_SECONDS, 3).coerceIn(3, 10)
        homeViewMode = normalizeHomeView(p.getString(KEY_HOME_VIEW, HOME_PREVIEW))
        skipGalleryDeletePrompt = p.getBoolean(KEY_SKIP_GALLERY_DELETE_PROMPT, false)
        galleryViewMode = if (p.getString(KEY_GALLERY_VIEW, GALLERY_LIST) == GALLERY_GRID_3) GALLERY_GRID_3 else GALLERY_LIST
        librarySortId = p.getString(KEY_LIBRARY_SORT, SORT_IMPORT).orEmpty()
            .takeIf { it == "date_asc" || it == "date_desc" } ?: SORT_IMPORT
        cameraGallerySortId = p.getString(KEY_CAMERA_GALLERY_SORT, "date_desc").orEmpty()
            .takeIf { it == SORT_IMPORT || it == "date_asc" } ?: "date_desc"
        editMode = if (p.getString(KEY_EDIT_MODE, MODE_SPEKLAB) == MODE_LUT) MODE_LUT else MODE_SPEKLAB
    }

    fun updateEditMode(value: String) {
        editMode = if (value == MODE_LUT) MODE_LUT else MODE_SPEKLAB
        prefs?.edit()?.putString(KEY_EDIT_MODE, editMode)?.apply()
    }

    /** 相机联机图库页换排列方式；只认这三档，别的值一律当默认的日期新→旧。 */
    fun updateCameraGallerySortId(value: String) {
        cameraGallerySortId = when (value) {
            SORT_IMPORT, "date_asc" -> value
            else -> "date_desc"
        }
        prefs?.edit()?.putString(KEY_CAMERA_GALLERY_SORT, cameraGallerySortId)?.apply()
    }

    fun updateGalleryViewMode(value: String) {
        galleryViewMode = if (value == GALLERY_GRID_3) GALLERY_GRID_3 else GALLERY_LIST
        prefs?.edit()?.putString(KEY_GALLERY_VIEW, galleryViewMode)?.apply()
    }

    fun updateLibrarySortId(value: String) {
        librarySortId = if (value == "date_asc" || value == "date_desc") value else SORT_IMPORT
        prefs?.edit()?.putString(KEY_LIBRARY_SORT, librarySortId)?.apply()
    }

    fun updateSkipGalleryDeletePrompt(value: Boolean) {
        skipGalleryDeletePrompt = value
        prefs?.edit()?.putBoolean(KEY_SKIP_GALLERY_DELETE_PROMPT, value)?.apply()
    }

    fun updateHistogramVisible(value: Boolean) {
        showHistogram = value
        prefs?.edit()?.putBoolean(KEY_SHOW_HISTOGRAM, value)?.apply()
    }

    fun updateWorkbenchAutoHide(value: Boolean) {
        workbenchAutoHide = value
        prefs?.edit()?.putBoolean(KEY_WORKBENCH_AUTO_HIDE, value)?.apply()
    }

    fun updateHomeViewMode(value: String) {
        homeViewMode = normalizeHomeView(value)
        prefs?.edit()?.putString(KEY_HOME_VIEW, homeViewMode)?.apply()
    }

    private fun normalizeHomeView(value: String?): String = when (value) {
        HOME_GRID_2 -> HOME_GRID_2
        // 老存档里宫格只有一个 "grid"，r62 起它就是三列，照三列认。
        HOME_GRID_3, HOME_GRID_LEGACY -> HOME_GRID_3
        else -> HOME_PREVIEW
    }

    fun updateWorkbenchHideSeconds(value: Int) {
        workbenchHideSeconds = value.coerceIn(3, 10)
        prefs?.edit()?.putInt(KEY_WORKBENCH_HIDE_SECONDS, workbenchHideSeconds)?.apply()
    }
}
