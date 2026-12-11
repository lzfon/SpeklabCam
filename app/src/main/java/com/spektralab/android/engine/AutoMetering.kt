package com.spektralab.android.engine

/**
 * 旁路 RAW 的 App 层自动测光。对解码线性源稀疏采样到长边 ~256px，按亮度 Y 求曝光 EV。
 * 底子对齐引擎 pipeline.cpp 的 measure_meter_evs（floor / p1–p99 截尾 / 对数平均对中灰 0.184）。
 * 预览与导出共用同一套算法，避免批量导出时目标片拿不到开图现场算出的测光增益。
 */
object AutoMetering {
    private const val MID_GREY = 0.184

    /** 三档 EV：balanced / protect_highlights / protect_shadows；非法帧回全 0。 */
    fun measureEvs(linear: FloatArray, w: Int, h: Int): FloatArray {
        if (w <= 0 || h <= 0 || linear.size < w * h * 3) return floatArrayOf(0f, 0f, 0f)
        val midgrey = MID_GREY
        val floor = midgrey / 4096.0
        val nEdge = maxOf(w, h)
        val step = if (nEdge > 256) Math.ceil(nEdge / 256.0).toInt() else 1
        val ys = ArrayList<Double>()
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val i = (y * w + x) * 3
                val l = 0.2126 * linear[i] + 0.7152 * linear[i + 1] + 0.0722 * linear[i + 2]
                ys.add(maxOf(l.toDouble(), floor))
                x += step
            }
            y += step
        }
        if (ys.isEmpty()) return floatArrayOf(0f, 0f, 0f)
        ys.sort()
        val n = ys.size
        val p1 = ys[10 * (n - 1) / 1000]
        val p99 = ys[990 * (n - 1) / 1000]
        var lnSum = 0.0
        var count = 0
        for (v in ys) if (v in p1..p99) { lnSum += Math.log(v); count++ }
        val geoMean = Math.exp(lnSum / count)
        fun evFor(target: Double, anchor: Double): Double {
            if (anchor <= 0.0) return 0.0
            val ev = Math.log(target / anchor) / Math.log(2.0)
            return if (ev.isFinite()) ev.coerceIn(-3.0, 3.0) else 0.0
        }
        val balanced = evFor(midgrey, geoMean)
        val highlightLimit = evFor(0.90, p99)
        val shadowLift = evFor(0.006, p1)
        return floatArrayOf(
            balanced.toFloat(),
            minOf(balanced, highlightLimit).toFloat(),
            maxOf(balanced, shadowLift).toFloat(),
        )
    }

    /** 按测光方法从三档里取一档；缺档回 0。 */
    fun evFor(method: String, evs: FloatArray): Float = when (method) {
        "protect_highlights" -> evs.getOrElse(1) { 0f }
        "protect_shadows" -> evs.getOrElse(2) { 0f }
        else -> evs.getOrElse(0) { 0f }
    }
}
