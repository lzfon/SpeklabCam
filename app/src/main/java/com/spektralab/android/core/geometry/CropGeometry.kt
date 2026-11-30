package com.spektralab.android.core.geometry

/**
 * 比例预设表：横向/纵向成对，「横竖切换」按这张表取倒数。
 * 表里没有的比例（比如自定义）切换时走几何互换，不查表。
 */
val CROP_RATIO_LANDSCAPE = listOf("1:1", "4:3", "3:2", "16:9", "2.39:1", "1.85:1")
val CROP_RATIO_PORTRAIT = listOf("1:1", "3:4", "2:3", "9:16", "1:2.39", "1:1.85")

/** 横竖互为倒数的配对；1:1 自身，未知比例返回 null。 */
fun cropRatioMirror(aspect: String): String? = when (aspect) {
    "1:1" -> "1:1"
    "4:3" -> "3:4"
    "3:4" -> "4:3"
    "3:2" -> "2:3"
    "2:3" -> "3:2"
    "16:9" -> "9:16"
    "9:16" -> "16:9"
    "2.39:1" -> "1:2.39"
    "1:2.39" -> "2.39:1"
    "1.85:1" -> "1:1.85"
    "1:1.85" -> "1.85:1"
    else -> null
}

/** 比例下拉的可选项：前两项固定是「自定义」「原始」，后面按横/纵给对应一组数值比例。 */
fun cropAspectOptions(portrait: Boolean): List<String> =
    listOf("自定义", "原始") + (if (portrait) CROP_RATIO_PORTRAIT else CROP_RATIO_LANDSCAPE)

/**
 * 按目标宽高比计算源图内的**居中**裁剪矩形，返回 [x, y, w, h]（归一化，左上原点）。
 * "原始" 返回全图。供「裁剪预设」下拉使用；自由拖拽则直接改 cropX/Y/W/H。
 */
fun computeCenteredCrop(aspect: String, srcW: Int, srcH: Int): FloatArray {
    if (aspect == "原始" || srcW <= 0 || srcH <= 0) return floatArrayOf(0f, 0f, 1f, 1f)
    val target = cropAspectRatio(aspect) ?: return floatArrayOf(0f, 0f, 1f, 1f)
    return computeCenteredCropByAspect(target, srcW, srcH)
}

internal fun cropAspectRatio(aspect: String): Float? = when (aspect) {
    "1:1" -> 1f
    "4:3" -> 4f / 3f
    "3:2" -> 3f / 2f
    "16:9" -> 16f / 9f
    "2.39:1" -> 2.39f
    "1.85:1" -> 1.85f
    // 纵向比例（本轮新增）：值就是横向的倒数，覆盖竖屏拍摄/竖构图裁切。
    "3:4" -> 3f / 4f
    "2:3" -> 2f / 3f
    "9:16" -> 9f / 16f
    "1:2.39" -> 1f / 2.39f
    "1:1.85" -> 1f / 1.85f
    else -> null
}

/**
 * 以裁剪框中心为基准把宽高互换（归一化坐标，需要源图尺寸换算像素）。
 * 「自定义」框做横竖切换时用；结果钳回源图范围内，框太小（<2%）时保持不动。
 */
fun transposeCropAroundCenter(x: Float, y: Float, w: Float, h: Float, srcW: Int, srcH: Int): FloatArray {
    if (srcW <= 0 || srcH <= 0) return floatArrayOf(x, y, w, h)
    val pw = (w * srcW).coerceAtLeast(1f)          // 框的像素宽高
    val ph = (h * srcH).coerceAtLeast(1f)
    val cx = (x + w / 2f) * srcW                   // 框中心（像素）
    val cy = (y + h / 2f) * srcH
    val newW = (ph / srcW).coerceIn(0.02f, 1f)     // 互换后的归一化宽
    val newH = (pw / srcH).coerceIn(0.02f, 1f)
    val nx = (cx / srcW - newW / 2f).coerceIn(0f, 1f - newW)
    val ny = (cy / srcH - newH / 2f).coerceIn(0f, 1f - newH)
    return floatArrayOf(nx, ny, newW, newH)
}

/** 按数值宽高比计算居中裁剪（归一化）。 */
fun computeCenteredCropByAspect(target: Float, srcW: Int, srcH: Int): FloatArray {
    if (srcW <= 0 || srcH <= 0) return floatArrayOf(0f, 0f, 1f, 1f)
    val srcAspect = srcW.toFloat() / srcH.toFloat()
    return if (srcAspect > target) {
        // 源更宽 → 裁掉左右
        val w = (target / srcAspect).coerceAtMost(1f)
        floatArrayOf((1f - w) / 2f, 0f, w, 1f)
    } else {
        // 源更高 → 裁掉上下
        val h = (srcAspect / target).coerceAtMost(1f)
        floatArrayOf(0f, (1f - h) / 2f, 1f, h)
    }
}

/**
 * 在给定裁剪框**内部**取符合目标宽高比的最大居中子矩形（归一化，左上原点）。
 * 片边开着时用它：用户的裁剪框代表构图意图，只在框内按画幅门径再收一刀，
 * 不再像旧逻辑那样整条丢掉用户裁剪、直接退回全图居中。
 */
fun cropRectFittedToAspect(x: Float, y: Float, w: Float, h: Float, target: Float, srcW: Int, srcH: Int): FloatArray {
    if (srcW <= 0 || srcH <= 0 || target <= 0f || w <= 0f || h <= 0f) return floatArrayOf(x, y, w, h)
    val boxAspect = (w * srcW) / (h * srcH)
    return if (boxAspect > target) {
        val nw = (h * srcH * target / srcW).coerceAtMost(w)   // 框比门径方 → 收左右
        floatArrayOf(x + (w - nw) / 2f, y, nw, h)
    } else {
        val nh = (w * srcW / target / srcH).coerceAtMost(h)   // 框比门径扁 → 收上下
        floatArrayOf(x, y + (h - nh) / 2f, w, nh)
    }
}

/**
 * 门径比例，但**朝向按裁剪框（加上旋转之后）的实际长短边**定，而不是源图原方位。
 * 引擎是先按源图空间裁、再转 90° 的倍数，最后才画片边，所以横图裁成竖框、
 * 或把竖图转成横的，齿孔都必须跟着换边——用源图方向判就会反过来。
 */
fun overscanGateAspectForCrop(
    format: String, cropW: Float, cropH: Float, srcW: Int, srcH: Int, quarterTurns: Int,
): Float {
    val landscape = overscanGateAspect(format)
    if (srcW <= 0 || srcH <= 0) return landscape
    val box = if (cropW > 0f && cropH > 0f) (cropW * srcW) / (cropH * srcH) else srcW.toFloat() / srcH.toFloat()
    val afterTurn = if (Math.floorMod(quarterTurns, 2) == 1) 1f / box else box
    return if (afterTurn >= 1f) landscape else 1f / landscape
}

/**
 * 片边画幅的门径宽高比（横持基准；竖图由重载函数取倒数）。
 * 仅供测试与旧口径参考；渲染与裁剪界面统一走 overscanGateAspectForCrop。
 *
 * Gate ratio in the source image's orientation.
 *
 * Windows treats a film gate as long-edge/short-edge, then rotates the
 * rendered canvas when the source frame is upright. Android used to always
 * return the landscape ratio here, which made a portrait source crop to a
 * landscape gate before the engine ever saw it. Keep the crop in source
 * coordinates: a portrait source gets the reciprocal ratio, while the native
 * engine receives the resulting portrait frame and lays the film vertically.
 */
fun overscanGateAspect(format: String, srcW: Int, srcH: Int): Float {
    val landscapeGate = overscanGateAspect(format)
    return if (srcW > 0 && srcH > srcW) 1f / landscapeGate else landscapeGate
}

fun overscanGateAspect(format: String): Float = when (format) {
    "135" -> 36.25f / 24.3f
    "135_half" -> 24f / 18f
    "135_xpan" -> 65f / 24f
    "120_645" -> 56f / 41.5f
    "120_6x6" -> 1f         // 56×56
    "120_6x7" -> 69.5f / 56f
    "120_6x8" -> 76f / 56f
    "120_6x9" -> 84f / 56f
    "120_6x12" -> 112f / 56f
    "120_6x17" -> 168f / 56f
    else -> 36.25f / 24.3f
}
