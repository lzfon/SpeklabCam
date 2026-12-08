package com.spektralab.android

import com.spektralab.android.core.model.EditorParams
import org.json.JSONObject

/**
 * C4 守护用例：`EditorParams.toJson()`（侧车，106 键）与 `baseJson()`（引擎，74 键，经 `deltaJson` 暴露）
 * 是两份各自独立书写的 `.put` 清单，56 个键重复。加新参数时最容易犯的错是「只写进一份」——
 * 侧车有、引擎没有 → 导出与预览不一致；引擎有、侧车没有 → 重开编辑丢参数。
 *
 * 本用例把当前**允许不对称**的键名固化成两份白名单。任何新键只出现在一侧都会 FAIL，
 * 逼着作者当场决定它该走哪条通道并把名字登记进来（登记本身就是那次「别忘了另一侧」的提醒）。
 * 共有键的取值差异只做汇总上报、不判失败：部分键在引擎侧是派生形式（如 geometry_* 由 crop_* 换算），
 * 口径不同是已知事实，打印出来便于人工复核。
 *
 * 运行方式（纯 JSON 逻辑，不需要相机与引擎句柄；包名注意 applicationId≠namespace）：
 *   adb shell am instrument -w -e audit params-key-parity \
 *     com.spektralabcam.android.test/com.spektralab.android.FunctionalAuditInstrumentation
 */
internal object ParamsKeyParityAudit {
    /** 引擎侧专用键：Android 状态推导后直供内核，侧车不重复存或换了名字。 */
    private val ENGINE_ONLY = setOf(
        "android_film_off", "android_perspective_horizontal", "android_perspective_vertical",
        "c_filter_neutral", "m_filter_neutral", "y_filter_neutral", "filter_shift_scale",
        "geometry_crop_x", "geometry_crop_y", "geometry_crop_w", "geometry_crop_h",
        "geometry_rotation_deg", "geometry_quarter_turns", "geometry_flip_h", "geometry_flip_v",
        "grain_sublayers_active", "scan_film", "scene_curve",
    )

    /** 侧车专用键：界面状态、客户端调色输入、裁剪原始量与智能配方元数据，不进引擎参数。 */
    private val SIDECAR_ONLY = setOf(
        "black_point", "white_point", "brightness", "contrast", "highlights", "shadows",
        "saturation", "grade_exposure", "temperature", "tint",
        "cb_shadow_temp", "cb_shadow_tint", "cb_mid_temp", "cb_mid_tint", "cb_high_temp", "cb_high_tint",
        "camera_wb_custom", "camera_wb_kelvin", "camera_wb_tint",
        "camera_wb_temperature_as_shot", "camera_wb_tint_as_shot",
        "crop_x", "crop_y", "crop_w", "crop_h", "rotation_deg", "quarter_turns", "flip_h", "flip_v",
        "perspective_horizontal", "perspective_vertical", "finished_crop",
        "vignette_amount", "vignette_size", "vignette_feather",
        "tone_curves", "scene_curves", "color_wheels", "color_adjustments", "channel_mixer",
        "film_off", "grain_layered", "date_imprint_show_data",
        "overscan_camera_seed_auto", "overscan_frame_number_auto", "overscan_frame_seed_auto",
        "smart_develop_recipe", "smart_develop_style", "smart_develop_summary", "smart_develop_version",
    )

    fun run(): String {
        val states = listOf(
            "默认" to EditorParams(),
            "胶片/颗粒/放印" to EditorParams().apply {
                filmId = "kodak_portra_400"; grainActive = true; grainLayered = true
                printExposure = .6f; preflashExposure = .02f; extendedDynamicRange = true
            },
            "裁剪/几何/日期后背" to EditorParams().apply {
                cropX = .2f; cropY = .1f; cropW = .6f; cropH = .8f
                quarterTurns = 1; flipH = true; rotationDeg = 1.5f
            },
            "调色/测光/片边" to EditorParams().apply {
                temperature = .4f; tint = -.2f; gradeExposure = 1f; contrast = 1.2f
                autoExposure = true; autoExposureMethod = "protect_highlights"
                overscanActive = true; overscanFormat = "135"
            },
        )
        val valueDrift = ArrayList<String>()
        var minShared = Int.MAX_VALUE
        for ((label, params) in states) {
            val sidecar = params.toJson()
            val engine = JSONObject(params.deltaJson(4000, 3000))
            val side = sidecar.keys().asSequence().toSet()
            val feed = engine.keys().asSequence().toSet()
            val strayFeed = feed - side - ENGINE_ONLY
            val straySide = side - feed - SIDECAR_ONLY
            check(strayFeed.isEmpty()) { "「$label」引擎侧出现未登记键 $strayFeed：新参数只写进了 baseJson，侧车不会保存" }
            check(straySide.isEmpty()) { "「$label」侧车出现未登记键 $straySide：新参数只写进了 toJson，引擎收不到" }
            val shared = side intersect feed
            minShared = minOf(minShared, shared.size)
            for (key in shared.sorted()) {
                val a = sidecar.get(key); val b = engine.get(key)
                val same = if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
                if (!same) valueDrift += "$label/$key: 侧车=$a 引擎=$b"
            }
        }
        check(minShared >= 50) { "四个状态下最小共有键只有 $minShared，两份清单疑似被单边改写" }
        return "共有键最少 $minShared 个、四个状态键名通道归属一致" +
            if (valueDrift.isEmpty()) "，共有键取值也一致"
            else "；取值口径差异 ${valueDrift.size} 处：" + valueDrift.take(10).joinToString("; ")
    }
}
