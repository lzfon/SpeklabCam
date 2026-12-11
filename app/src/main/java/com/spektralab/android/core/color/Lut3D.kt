package com.spektralab.android.core.color

/**
 * 三维 LUT（sRGB 编码空间 0..1）。
 *
 * 解析与采样内核移植自 Pixelshop 安卓版 `engine/Lut.kt`（LutTable / LutParser / LutInstance）：
 *  - 解析：.cube / .3dl / .vlt，认 TITLE、LUT_3D_SIZE|LUT_SIZE、DOMAIN_MIN/MAX、LUT_3D_INPUT_RANGE，
 *    尺寸缺失时按样本数开立方反推，1D shaper（LUT_1D_SIZE）直接拒绝；12/16 位整数按最大值归一。
 *  - 采样：先按 DOMAIN_MIN/MAX 归一，再三线性插值（8 角点 + 三个方向 lerp），按强度与原色线性混合。
 * 纯 JVM 侧逐像素浮点运算，不写 native、不查纹理，通道间无空间邻域采样。
 */
class Lut3D internal constructor(private val table: LutTable) {

    val size: Int get() = table.size
    val name: String get() = table.name

    private val sampler = LutInstance(table, 1f)

    /** 三线性插值，结果写进 [out]（0..1）。 */
    fun sample(r: Float, g: Float, b: Float, out: FloatArray) {
        val src = srcBuffer.get()!!
        src[0] = r; src[1] = g; src[2] = b
        sampler.sample(src, out)
    }

    /** 按 [amount]（0..1）把 LUT 结果与原色混合，就地写回 [out]。 */
    fun apply(out: FloatArray, amount: Float) {
        if (amount <= 0f) return
        val scratch = scratchBuffer.get()!!
        sampler.sample(out, scratch)
        val a = amount.coerceIn(0f, 1f)
        out[0] += (scratch[0] - out[0]) * a
        out[1] += (scratch[1] - out[1]) * a
        out[2] += (scratch[2] - out[2]) * a
    }

    // 显示条带渲染是双线程流水（主线程 + 后台 worker）同时走 gradeAt，暂存缓冲按线程各留一份。
    private val srcBuffer = ThreadLocal.withInitial { FloatArray(3) }
    private val scratchBuffer = ThreadLocal.withInitial { FloatArray(3) }

    override fun toString(): String = "Lut3D(${table.name}, ${table.size}³)"

    companion object {
        /** 解析 LUT 文本；失败返回 null（面板据此提示不可用），不抛异常。 */
        fun parse(text: String, sourceName: String = "custom.cube"): Lut3D? =
            LutParser.parse(text, sourceName)?.let { Lut3D(it) }

        /** 逐栅格用 [transform] 生成一张表；transform 输入输出均为 0..1。 */
        fun generate(size: Int, transform: (r: Float, g: Float, b: Float, out: FloatArray) -> Unit): Lut3D {
            val data = FloatArray(size * size * size * 3)
            val out = FloatArray(3)
            for (bi in 0 until size) {
                val b = bi / (size - 1f)
                for (gi in 0 until size) {
                    val g = gi / (size - 1f)
                    for (ri in 0 until size) {
                        val r = ri / (size - 1f)
                        transform(r, g, b, out)
                        val idx = ((bi * size + gi) * size + ri) * 3
                        data[idx] = out[0].coerceIn(0f, 1f)
                        data[idx + 1] = out[1].coerceIn(0f, 1f)
                        data[idx + 2] = out[2].coerceIn(0f, 1f)
                    }
                }
            }
            return Lut3D(LutTable(size, data, floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f), "generated"))
        }
    }
}

/** 解析后的三维查找表，域由 DOMAIN_MIN / DOMAIN_MAX 决定。（Pixelshop 同名类原样搬入） */
class LutTable(
    val size: Int,
    val values: FloatArray,
    val domainMin: FloatArray,
    val domainMax: FloatArray,
    val name: String,
)

/**
 * .cube / .vlt / .3dl 文本解析（Pixelshop `LutParser.parse` 原样移植）。
 * 判定顺序：先认 TITLE、LUT_3D_SIZE、DOMAIN_*、LUT_3D_INPUT_RANGE，再按三元组收样本。
 */
object LutParser {

    fun parse(source: String, sourceName: String): LutTable? {
        return try {
            var title = ""
            var size = 0
            val domainMin = floatArrayOf(0f, 0f, 0f)
            val domainMax = floatArrayOf(1f, 1f, 1f)
            val samples = ArrayList<Float>(32 * 32 * 32 * 3)
            val nameLower = sourceName.lowercase()
            val isVlt = nameLower.endsWith(".vlt")

            for (raw in source.removePrefix("\uFEFF").split("\r\n", "\n")) {
                var line = raw.trim()
                if (line.isEmpty()) continue
                val hash = line.indexOf('#')
                if (hash >= 0) line = line.substring(0, hash).trim()
                if (line.isEmpty()) continue
                val upper = line.uppercase()
                when {
                    upper.startsWith("TITLE") -> {
                        title = line.substring(5).replace("\"", "").replace("'", "").trim()
                        continue
                    }
                    upper.startsWith("LUT_3D_SIZE") || upper.startsWith("LUT_SIZE") -> {
                        val parts = line.split(Regex("\\s+"))
                        if (parts.size != 2) return null
                        val parsed = parts[1].toIntOrNull() ?: return null
                        if (parsed < 2 || parsed > 128) return null
                        if (size != 0 && size != parsed) return null
                        size = parsed
                        continue
                    }
                    upper.startsWith("DOMAIN_MIN") -> {
                        val triple = triple(line.substring(10)) ?: return null
                        triple.copyInto(domainMin)
                        continue
                    }
                    upper.startsWith("DOMAIN_MAX") -> {
                        val triple = triple(line.substring(10)) ?: return null
                        triple.copyInto(domainMax)
                        continue
                    }
                    upper.startsWith("LUT_1D_SIZE") -> return null
                    upper.startsWith("LUT_3D_INPUT_RANGE") -> {
                        val parts = line.split(Regex("\\s+"))
                        if (parts.size != 3) return null
                        val low = parts[1].toFloatOrNull() ?: return null
                        val high = parts[2].toFloatOrNull() ?: return null
                        if (high <= low) return null
                        domainMin.fill(low)
                        domainMax.fill(high)
                        continue
                    }
                    upper.startsWith("CHANNELS") -> continue
                }
                val triple = triple(line)
                if (triple != null) {
                    samples.add(triple[0])
                    samples.add(triple[1])
                    samples.add(triple[2])
                    if (samples.size > 128 * 128 * 128 * 3) return null
                    if (size > 0 && samples.size > size * size * size * 3) return null
                } else if (line[0].isDigit() || line[0] == '+' || line[0] == '-' || line[0] == '.') {
                    return null
                }
            }

            if (samples.size < 6) return null
            if (size <= 1) {
                val inferred = Math.cbrt(samples.size / 3.0).roundToIntSafe()
                if (inferred > 1 && inferred * inferred * inferred * 3 == samples.size) size = inferred else return null
            }
            if (size <= 1 || size > 128) return null
            val expected = size * size * size * 3
            if (samples.size != expected) return null
            for (c in 0 until 3) if (domainMax[c] <= domainMin[c]) return null

            val values = samples.toFloatArray()
            var maximum = 1f
            for (v in values) maximum = maxOf(maximum, kotlin.math.abs(v))
            // .vlt 的 12/16 位整数导出：按最大值归一，不动已经在 0..1 的 .cube。
            if (maximum > 1f) {
                val scale = when {
                    isVlt && maximum > 4095f -> 1f / 65535f
                    isVlt -> 1f / 4095f
                    maximum <= 1023.5f -> 1f / 1023f
                    maximum <= 4095.5f -> 1f / 4095f
                    else -> 1f / 65535f
                }
                for (i in values.indices) values[i] *= scale
            }

            val fileName = sourceName.substringAfterLast('/').substringAfterLast('\\')
            val cleanName = fileName.substringBeforeLast('.')
            LutTable(
                size = size,
                values = values,
                domainMin = domainMin,
                domainMax = domainMax,
                name = title.ifBlank { cleanName },
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun triple(text: String): FloatArray? {
        val parts = text.trim().split(Regex("\\s+"))
        if (parts.size != 3) return null
        val result = FloatArray(3)
        for (i in 0 until 3) {
            val value = parts[i].toFloatOrNull() ?: return null
            if (!value.isFinite()) return null
            result[i] = value
        }
        return result
    }

    private fun Double.roundToIntSafe(): Int {
        if (!isFinite()) return 0
        return Math.round(this).toInt()
    }
}

/** 一条生效中的 LUT：表 + 强度（Pixelshop `LutInstance` 移植，sample 提为可复用入口）。 */
class LutInstance(val table: LutTable, val intensity: Float) {

    fun apply(rgb: FloatArray, scratch: FloatArray) {
        if (intensity <= 0f) return
        sample(rgb, scratch)
        val amount = intensity.coerceIn(0f, 1f)
        for (c in 0 until 3) rgb[c] += (scratch[c] - rgb[c]) * amount
    }

    fun sample(src: FloatArray, out: FloatArray) {
        val size = table.size
        val minR = table.domainMin[0]
        val minG = table.domainMin[1]
        val minB = table.domainMin[2]
        val maxR = table.domainMax[0]
        val maxG = table.domainMax[1]
        val maxB = table.domainMax[2]
        val rx = clamp01((src[0] - minR) / (maxR - minR)) * (size - 1)
        val gx = clamp01((src[1] - minG) / (maxG - minG)) * (size - 1)
        val bx = clamp01((src[2] - minB) / (maxB - minB)) * (size - 1)
        val r0 = rx.toInt()
        val g0 = gx.toInt()
        val b0 = bx.toInt()
        val r1 = minOf(size - 1, r0 + 1)
        val g1 = minOf(size - 1, g0 + 1)
        val b1 = minOf(size - 1, b0 + 1)
        val fr = rx - r0
        val fg = gx - g0
        val fb = bx - b0
        val i000 = ((b0 * size + g0) * size + r0) * 3
        val i100 = ((b0 * size + g0) * size + r1) * 3
        val i010 = ((b0 * size + g1) * size + r0) * 3
        val i110 = ((b0 * size + g1) * size + r1) * 3
        val i001 = ((b1 * size + g0) * size + r0) * 3
        val i101 = ((b1 * size + g0) * size + r1) * 3
        val i011 = ((b1 * size + g1) * size + r0) * 3
        val i111 = ((b1 * size + g1) * size + r1) * 3
        val v = table.values
        for (c in 0 until 3) {
            val c000 = v[i000 + c]
            val c100 = v[i100 + c]
            val c010 = v[i010 + c]
            val c110 = v[i110 + c]
            val c001 = v[i001 + c]
            val c101 = v[i101 + c]
            val c011 = v[i011 + c]
            val c111 = v[i111 + c]
            val c00 = c000 + (c100 - c000) * fr
            val c10 = c010 + (c110 - c010) * fr
            val c01 = c001 + (c101 - c001) * fr
            val c11 = c011 + (c111 - c011) * fr
            val c0 = c00 + (c10 - c00) * fg
            val c1 = c01 + (c11 - c01) * fg
            out[c] = c0 + (c1 - c0) * fb
        }
    }

    private fun clamp01(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v
}