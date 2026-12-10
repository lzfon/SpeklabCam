package com.spektralab.android.engine

import android.content.Context
import com.spektralab.android.core.color.Lut3D
import com.spektralab.android.data.local.LutLibrary

/**
 * 进程级 LUT 解析入口：编辑器预览、导出、观片台各条 Grade 构造路径都通过它取表，
 * 避免把 Context 一路传进 EditorGrade。attach 在应用启动时与 UiPrefs 同一处初始化。
 */
internal object LutResolver {
    private var app: Context? = null

    fun attach(context: Context) {
        app = context.applicationContext
    }

    /** 按参数里的 lutId 取表；空 id 或解析失败返回 null（等价不挂 LUT）。 */
    fun resolve(lutId: String): Lut3D? {
        if (lutId.isBlank()) return null
        val context = app ?: return null
        return runCatching { LutLibrary.resolve(context, lutId) }.getOrNull()
    }
}
