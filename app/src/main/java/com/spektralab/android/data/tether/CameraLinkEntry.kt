package com.spektralab.android.data.tether

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 联机页品牌档位：首页选哪一档，进联机页就渲染哪一套界面。
 *
 * 只在内存里，不落盘：首页每点一次档位都会先写这里再进联机页，所以不存在残留档位带错会话。
 */
object CameraLinkEntry {

    enum class Brand { NIKON, CANON, SONY }

    private val _brand = MutableStateFlow(Brand.NIKON)
    val brand: StateFlow<Brand> = _brand.asStateFlow()

    fun open(brand: Brand) {
        _brand.value = brand
    }
}
