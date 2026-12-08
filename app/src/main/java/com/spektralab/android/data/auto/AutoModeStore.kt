package com.spektralab.android.data.auto

import android.content.Context
import com.spektralab.android.core.model.EditorParams
import com.spektralab.android.core.model.ExportNaming
import com.spektralab.android.core.model.ExportOptions
import com.spektralab.android.core.model.ExportSize
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 自动冲印模式（暗房代班）的持久化快照。
 *
 * 开启瞬间把「智能配方开关 / 选中配方 / 冻结各级调参参数 / 导出规格 / 导出目录 / 已出片身份」
 * 全部固化到本地文件；后台流水按这份快照逐张处理，不再读取前台可变状态，保证导出规格与设定一致。
 */
internal object AutoModeStore {
    private const val FILE = "auto-mode.json"
    private const val MAX_DONE = 500

    internal data class Snapshot(
        val enabled: Boolean,
        /** 镜像开启时刻「导入后自动显影」：开 = 套选中智能配方；关 = 套冻结胶片/相纸与各级参数。 */
        val autoDevelop: Boolean,
        val recipeId: String,
        val styleId: String,
        /** 非自动显影分支使用的冻结参数（EditorParams.toJson）。 */
        val frozenParamsJson: String,
        val options: ExportOptions,
        val exportDir: String?,
        val done: List<String>,
    )

    private fun file(context: Context) = File(context.filesDir, FILE)

    fun load(context: Context): Snapshot {
        val root = runCatching { file(context).takeIf { it.exists() }?.readText() }
            .getOrNull()?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return disabled()
        return runCatching { fromJson(root) }.getOrNull() ?: disabled()
    }

    fun isEnabled(context: Context) = load(context).enabled

    fun save(context: Context, snapshot: Snapshot) {
        val dir = context.filesDir
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(toJson(snapshot).toString())
        tmp.renameTo(file(context))
    }

    /** 记录一张已导出的源身份；同一份原片不会被自动流水二次导出。 */
    fun markDone(context: Context, sourceRef: String) {
        val current = load(context)
        if (sourceRef in current.done) return
        val next = (listOf(sourceRef) + current.done).distinct().take(MAX_DONE)
        save(context, current.copy(done = next))
    }

    fun isDone(context: Context, sourceRef: String) = sourceRef in load(context).done

    fun clearDone(context: Context) = save(context, load(context).copy(done = emptyList()))

    private fun disabled() = Snapshot(
        enabled = false,
        autoDevelop = true,
        recipeId = "",
        styleId = "",
        frozenParamsJson = EditorParams().toJson().toString(),
        options = ExportOptions(
            format = "JPEG", resolution = 0, colorSpace = "sRGB", jpegQuality = 95,
            keepCapture = true, keepLocation = false, correctLens = false,
        ),
        exportDir = null,
        done = emptyList(),
    )

    private fun toJson(s: Snapshot): JSONObject = JSONObject()
        .put("version", 1)
        .put("enabled", s.enabled)
        .put("autoDevelop", s.autoDevelop)
        .put("recipeId", s.recipeId)
        .put("styleId", s.styleId)
        .put("frozenParams", JSONObject(s.frozenParamsJson))
        .put("options", optionsToJson(s.options))
        .put("exportDir", s.exportDir)
        .put("done", JSONArray(s.done))

    private fun fromJson(root: JSONObject): Snapshot {
        val frozen = root.optJSONObject("frozenParams")?.toString() ?: EditorParams().toJson().toString()
        val doneList = root.optJSONArray("done")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        } ?: emptyList()
        return Snapshot(
            enabled = root.optBoolean("enabled", false),
            autoDevelop = root.optBoolean("autoDevelop", true),
            recipeId = root.optString("recipeId", ""),
            styleId = root.optString("styleId", ""),
            frozenParamsJson = frozen,
            options = optionsFromJson(root.optJSONObject("options") ?: return disabled()),
            exportDir = root.optString("exportDir").takeIf { it != "null" },
            done = doneList,
        )
    }

    private fun optionsToJson(o: ExportOptions): JSONObject = JSONObject()
        .put("format", o.format)
        .put("resolution", o.resolution)
        .put("colorSpace", o.colorSpace)
        .put("jpegQuality", o.jpegQuality)
        .put("keepCapture", o.keepCapture)
        .put("keepLocation", o.keepLocation)
        .put("correctLens", o.correctLens)
        .put("tiffDeflate", o.tiffDeflate)
        .put("customSize", o.customSize?.toJson())
        .put("naming", o.naming.toJson())

    private fun optionsFromJson(j: JSONObject): ExportOptions = ExportOptions(
        format = j.optString("format", "JPEG"),
        resolution = j.optInt("resolution", 0),
        colorSpace = j.optString("colorSpace", "sRGB"),
        jpegQuality = j.optInt("jpegQuality", 95).coerceIn(1, 100),
        keepCapture = j.optBoolean("keepCapture", true),
        keepLocation = j.optBoolean("keepLocation", false),
        correctLens = j.optBoolean("correctLens", false),
        customSize = j.optJSONObject("customSize")?.let { runCatching { ExportSize.fromJson(it) }.getOrNull() },
        naming = j.optJSONObject("naming")?.let { runCatching { ExportNaming.fromJson(it) }.getOrNull() } ?: ExportNaming(),
        tiffDeflate = j.optBoolean("tiffDeflate", false),
    )
}
