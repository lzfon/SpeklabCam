package com.spektralab.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.spektralab.android.app.TheiaRoot
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.ui.theme.TheiaTheme

/**
 * 启动即进入主界面：不再有启动动画、启动页和品牌 logo 动画。
 * 需要预热引擎时由 TheiaRoot 自己的进度提示承担，不再额外画一屏。
 */
class MainActivity : ComponentActivity() {

    private val vm: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Preserve profiled original previews on capable screens; SDR devices keep their normal path.
        if (resources.configuration.isScreenWideColorGamut) {
            window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        }
        // API 35 起系统强制边到边，window.statusBarColor / navigationBarColor 已失效（空操作）。
        // 改用 enableEdgeToEdge 声明系统栏样式：透明状态栏 + 深色底导航栏，图标保持浅色，与主题一致。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(21, 21, 21)),
        )
        vm.restoreUri(savedInstanceState?.getString("currentUri"))
        setContent {
            TheiaTheme {
                TheiaRoot(vm)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("currentUri", vm.currentUri?.toString())
    }
}
