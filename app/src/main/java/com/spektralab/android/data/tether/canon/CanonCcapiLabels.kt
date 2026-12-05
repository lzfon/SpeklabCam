/*
 * 无线（CCAPI）侧参数键的中文显示表。纯显示层：键名与分组来自 open-eos-control
 * CcapiClient.kt 的 PRIMARY_SETTING_KEYS / toSettingLabel / 各 ENDPOINTS 表，按 Apache-2.0 移植，
 * 译名是我自己补的。表里没有的键不会丢——走驼峰拆词，原样进「机身自报的其它项」。
 */
package com.spektralab.android.data.tether.canon

data class CanonCcapiLabel(val title: String, val group: String)

object CanonCcapiLabels {

    private const val EXPOSURE = "曝光"
    private const val FOCUS = "对焦"
    private const val COLOR = "色彩"
    private const val QUALITY = "画质"
    private const val VIEW = "取景与视频"
    private const val STORAGE = "存储与文件"
    private const val POWER = "电源与时钟"
    private const val OTHER = "机身自报的其它项"

    private val TABLE: Map<String, CanonCcapiLabel> = linkedMapOf<String, CanonCcapiLabel>().apply {
        put("iso", CanonCcapiLabel("感光度", EXPOSURE))
        put("tv", CanonCcapiLabel("快门速度", EXPOSURE))
        put("shutter", CanonCcapiLabel("快门速度", EXPOSURE))
        put("shutterspeed", CanonCcapiLabel("快门速度", EXPOSURE))
        put("av", CanonCcapiLabel("光圈", EXPOSURE))
        put("aperture", CanonCcapiLabel("光圈", EXPOSURE))
        put("exposurecompensation", CanonCcapiLabel("曝光补偿", EXPOSURE))
        put("ae", CanonCcapiLabel("测光模式", EXPOSURE))
        put("meteringmode", CanonCcapiLabel("测光方式", EXPOSURE))
        put("shootingmode", CanonCcapiLabel("拍摄模式", EXPOSURE))
        put("evbias", CanonCcapiLabel("曝光补偿", EXPOSURE))

        put("wb", CanonCcapiLabel("白平衡", COLOR))
        put("whitebalance", CanonCcapiLabel("白平衡", COLOR))
        put("white_balance", CanonCcapiLabel("白平衡", COLOR))
        put("colortemperature", CanonCcapiLabel("色温", COLOR))
        put("wbshift", CanonCcapiLabel("白平衡偏移", COLOR))
        put("wbshift.ba", CanonCcapiLabel("白平衡偏移 蓝/琥珀", COLOR))
        put("wbshift.mg", CanonCcapiLabel("白平衡偏移 绿/品红", COLOR))
        put("picturestyle", CanonCcapiLabel("照片风格", COLOR))
        put("autolightingoptimizer", CanonCcapiLabel("自动亮度优化", COLOR))
        put("highisonoisereduction", CanonCcapiLabel("高 ISO 降噪", COLOR))
        put("multiaspect", CanonCcapiLabel("多重 aspect 裁切", COLOR))

        put("afmethod", CanonCcapiLabel("对焦方式", FOCUS))
        put("afoperation", CanonCcapiLabel("对焦操作", FOCUS))
        put("focusmode", CanonCcapiLabel("对焦模式", FOCUS))
        put("drivemode", CanonCcapiLabel("驱动模式", FOCUS))
        put("focusbracketing", CanonCcapiLabel("对焦包围", FOCUS))
        put("focusbracketing.numberofshots", CanonCcapiLabel("对焦包围张数", FOCUS))
        put("focusbracketing.focusincrement", CanonCcapiLabel("对焦包围间距", FOCUS))
        put("focusbracketing.exposuresmoothing", CanonCcapiLabel("曝光平滑", FOCUS))
        put("lvzoom", CanonCcapiLabel("取景放大倍率", FOCUS))
        put("afframeposition", CanonCcapiLabel("对焦点位置", FOCUS))
        put("continuousafmode", CanonCcapiLabel("伺服对焦方式", FOCUS))
        put("movieservoaf", CanonCcapiLabel("视频伺服对焦", FOCUS))

        put("stillimagequality", CanonCcapiLabel("图像画质", QUALITY))
        put("stillimagequality.raw", CanonCcapiLabel("RAW 画质", QUALITY))
        put("stillimagequality.jpeg", CanonCcapiLabel("JPEG 画质", QUALITY))
        put("stillimagequality.heif", CanonCcapiLabel("HEIF 画质", QUALITY))
        put("quality", CanonCcapiLabel("图像画质", QUALITY))
        put("imageformat", CanonCcapiLabel("图像记录格式", QUALITY))
        put("aeb", CanonCcapiLabel("包围曝光", EXPOSURE))

        put("moviemode", CanonCcapiLabel("视频模式切换", VIEW))
        put("moviequality", CanonCcapiLabel("视频画质", VIEW))
        put("highframerate", CanonCcapiLabel("高帧率", VIEW))
        put("moviecropping", CanonCcapiLabel("视频裁切", VIEW))
        put("movieformat", CanonCcapiLabel("视频记录格式", VIEW))
        put("fixedmovie", CanonCcapiLabel("固定视频设定", VIEW))
        put("zoom", CanonCcapiLabel("变焦", VIEW))
        put("evfoutputdevice", CanonCcapiLabel("取景输出设备", VIEW))
        put("evfmode", CanonCcapiLabel("取景显示模式", VIEW))
        put("soundrecording", CanonCcapiLabel("录音", VIEW))
        put("soundrecording.mode.intmic", CanonCcapiLabel("内置麦克风模式", VIEW))
        put("soundrecording.mode.extmic", CanonCcapiLabel("外接麦克风模式", VIEW))
        put("soundrecording.mode.acc", CanonCcapiLabel("附件麦克风模式", VIEW))
        put("soundrecording.windfilter", CanonCcapiLabel("风噪抑制", VIEW))
        put("soundrecording.windfilter.intmic", CanonCcapiLabel("内置麦克风风噪抑制", VIEW))
        put("soundrecording.windfilter.extmic", CanonCcapiLabel("外接麦克风风噪抑制", VIEW))
        put("soundrecording.windfilter.acc", CanonCcapiLabel("附件麦克风风噪抑制", VIEW))
        put("soundrecording.attenuator", CanonCcapiLabel("衰减器", VIEW))
        put("soundrecording.attenuator.intmic", CanonCcapiLabel("内置麦克风衰减器", VIEW))
        put("soundrecording.attenuator.extmic", CanonCcapiLabel("外接麦克风衰减器", VIEW))
        put("soundrecording.attenuator.acc", CanonCcapiLabel("附件麦克风衰减器", VIEW))
        put("soundrecording.level", CanonCcapiLabel("录音电平", VIEW))
        put("soundrecording.level.intmic", CanonCcapiLabel("内置麦克风电平", VIEW))
        put("soundrecording.level.extmic", CanonCcapiLabel("外接麦克风电平", VIEW))
        put("soundrecording.level.acc", CanonCcapiLabel("附件麦克风电平", VIEW))

        put("cardselectionstillimage", CanonCcapiLabel("照片存储卡", STORAGE))
        put("cardselectionmovie", CanonCcapiLabel("视频存储卡", STORAGE))
        put("directoryselection", CanonCcapiLabel("拍摄目录", STORAGE))
        put("filenamestills", CanonCcapiLabel("照片文件命名", STORAGE))
        put("filenamemoviesclip", CanonCcapiLabel("视频片段编号", STORAGE))
        put("filenamemoviesindex", CanonCcapiLabel("视频文件编号", STORAGE))
        put("capturedirectory", CanonCcapiLabel("拍摄目录", STORAGE))

        put("beep", CanonCcapiLabel("提示音", POWER))
        put("displayoff", CanonCcapiLabel("自动熄屏", POWER))
        put("autopoweroff", CanonCcapiLabel("自动关机", POWER))
        put("datetime", CanonCcapiLabel("机身日期时间", POWER))
        put("sensormasking", CanonCcapiLabel("传感器清洁", POWER))
        put("cameranickname", CanonCcapiLabel("相机昵称", OTHER))
        put("owner", CanonCcapiLabel("所有者", OTHER))
        put("artist", CanonCcapiLabel("摄影师", OTHER))
        put("copyright", CanonCcapiLabel("版权信息", OTHER))
        put("lensname", CanonCcapiLabel("镜头名称", OTHER))
        put("cameraid", CanonCcapiLabel("相机标识", OTHER))
    }

    /** 未知键名按上游的做法拆词首字母大写，实在拆不出就原样显示，保证一项不丢。 */
    fun of(key: String): CanonCcapiLabel {
        TABLE[key.lowercase()]?.let { return it }
        val title = key.split('_', '-', '.')
            .flatMap { it.chunkCamel() }
            .filter { it.isNotBlank() }
            .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
            .ifBlank { key }
        return CanonCcapiLabel(title, OTHER)
    }

    private fun String.chunkCamel(): List<String> {
        if (isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        val buffer = StringBuilder()
        forEachIndexed { index, char ->
            if (char.isUpperCase() && buffer.isNotEmpty() && !buffer.last().isUpperCase()) {
                out.add(buffer.toString())
                buffer.setLength(0)
            }
            buffer.append(char)
        }
        if (buffer.isNotEmpty()) out.add(buffer.toString())
        return out
    }
}
