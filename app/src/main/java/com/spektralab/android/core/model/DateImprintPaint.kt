package com.spektralab.android.core.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 照片内的日期/参数印记，完全按像素坐标画，所以角落和排版是可控的。
 *
 * 引擎那边只在「有片边 + 位置=胶片边缘」时印字（那是真实胶片在片边上的样子，
 * 字随胶片方向旋转属于正常）。其余情况（位置=照片内，或者干脆没开片边）
 * 都走这里，保证正立在所选角落、不会被画面裁掉。
 *
 * 两种用法：
 * - [apply]：直接画进一张可变的 Bitmap（预览落地、位图回退导出）。
 * - [overlay]：只渲染日期所在的那一条带（[Overlay]），供逐行流式导出的
 *   PNG / JPEG / TIFF 写入器按像素混合 —— 不额外占一整张图的堆内存。
 */
internal object DateImprintPaint {

    private const val ARGB_R = 255
    private const val ARGB_G = 138
    private const val ARGB_B = 50

    /** 日期所在的一条带（含 alpha），[top] 是它在成片里的首行。 */
    internal class Overlay(val bitmap: Bitmap, val top: Int) {
        val height: Int get() = bitmap.height
        fun row(y: Int, out: IntArray) {
            val local = y - top
            if (local < 0 || local >= bitmap.height) return
            bitmap.getPixels(out, 0, bitmap.width, 0, local, bitmap.width, 1)
        }
        fun recycle() = bitmap.recycle()
    }

    /** 有片边 + 位置=胶片边缘时引擎自己印，这里不动。 */
    private fun paintParams(params: EditorParams): Boolean =
        params.dateImprintActive && params.imprintInFrame

    private fun linesOf(params: EditorParams): List<Pair<String, Float>> {
        val dateText = params.effectiveDateText()
        val dataText = params.effectiveDataText()
        // 样式=拍摄数据：只印参数（参数空就退回日期）；其余样式：日期为主，
        // 打开「打印拍摄参数」时在日期上方多一行小字参数。
        return when {
            params.dateImprintStyle == "data" ->
                listOfNotNull((dataText.ifBlank { dateText }).takeIf { it.isNotBlank() }?.let { it to 1f })
            dataText.isNotBlank() -> listOf(dataText to 0.62f, dateText to 1f)
            dateText.isNotBlank() -> listOf(dateText to 1f)
            else -> emptyList()
        }
    }

    private class Block(val image: Bitmap, val x: Int, val y: Int)

    /** 排出每一行字的位置（绝对坐标），失败返回 null。 */
    private fun layout(width: Int, height: Int, params: EditorParams, lines: List<Pair<String, Float>>): List<Block>? {
        if (width <= 0 || height <= 0) return null
        val base = width * 0.030f * params.dateImprintSize          // 主行字号
        val margin = width * 0.030f
        val gap = base * 0.28f
        val alpha = (0.55f + params.dateImprintEv.coerceIn(-2f, 8f) / 8f * 0.45f).coerceIn(0.25f, 1f)
        val color = Color.argb((alpha * 255).toInt(), ARGB_R, ARGB_G, ARGB_B)

        // 按引擎的排版习惯：字号固定、不为了塞下而缩字，超宽就由画面/片门裁掉；
        // 只把起点夹进画面内（否则右对齐的长行会整段跑出左边，等于什么都没印）。
        val right = params.dateImprintCorner == "br" || params.dateImprintCorner == "tr"
        val bottom = params.dateImprintCorner == "br" || params.dateImprintCorner == "bl"
        // 上角落时把日期放在最上、参数排到它下面，否则参数会被顶出画面外裁掉。
        val ordered = if (bottom) lines else lines.reversed()

        val rendered = ordered.map { (text, weight) ->
            val size = base * weight
            render(text, size, params, color) to (size * 1.28f)
        }
        val totalHeight = rendered.sumOf { it.second.toDouble() }.toFloat() + gap * (rendered.size - 1)

        val blocks = mutableListOf<Block>()
        var y = if (bottom) height - margin - totalHeight else margin
        try {
            rendered.forEach { (image, lineHeight) ->
                val x = if (right) width - margin - image.width else margin
                // 小字号的那一行在底部对齐时贴着自己的行高，避免上浮过大。
                val dy = (lineHeight - image.height) / 2f
                blocks += Block(image, x.toInt().coerceAtLeast(0), (y + dy).toInt())
                y += lineHeight + gap
            }
        } catch (failure: Throwable) {
            rendered.forEach { it.first.recycle() }
            throw failure
        }
        return blocks
    }

    fun apply(bitmap: Bitmap, params: EditorParams): Bitmap {
        if (!paintParams(params)) return bitmap
        val lines = linesOf(params)
        if (lines.isEmpty()) return bitmap

        val target = try {
            if (bitmap.isMutable) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: return bitmap
        } catch (_: Exception) { return bitmap }

        return runCatching {
            val blocks = layout(target.width, target.height, params, lines) ?: return@runCatching bitmap
            val canvas = Canvas(target)
            blocks.forEach { block ->
                canvas.drawBitmap(block.image, block.x.toFloat(), block.y.toFloat(), null)
                block.image.recycle()
            }
            target
        }.getOrDefault(bitmap)
    }

    /**
     * 只渲染日期占用的那一条带，供流式导出按行混合。
     * 调用方负责 [Overlay.recycle]。
     */
    fun overlay(width: Int, height: Int, params: EditorParams): Overlay? {
        if (!paintParams(params)) return null
        val lines = linesOf(params)
        if (lines.isEmpty()) return null
        return runCatching {
            val blocks = layout(width, height, params, lines) ?: return@runCatching null
            if (blocks.isEmpty()) return@runCatching null
            val first = blocks.minOf { it.y }.coerceIn(0, height - 1)
            val last = blocks.maxOf { min(height, it.y + it.image.height) }.coerceIn(first + 1, height)
            val band = Bitmap.createBitmap(width, max(1, last - first), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(band)
            blocks.forEach { block ->
                canvas.drawBitmap(block.image, block.x.toFloat(), (block.y - first).toFloat(), null)
                block.image.recycle()
            }
            Overlay(band, first)
        }.getOrNull()
    }

    /** 把带 alpha 的印记像素叠到 8-bit ARGB 输出上。 */
    fun blend(base: Int, top: Int): Int {
        val a = Color.alpha(top)
        if (a == 0) return base
        val t = a / 255f
        val br = (base ushr 16) and 255; val bg = (base ushr 8) and 255; val bb = base and 255
        val r = (br + (Color.red(top) - br) * t + 0.5f).toInt().coerceIn(0, 255)
        val g = (bg + (Color.green(top) - bg) * t + 0.5f).toInt().coerceIn(0, 255)
        val b = (bb + (Color.blue(top) - bb) * t + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun textPaint(size: Float, style: String, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = size
        this.color = color
        letterSpacing = if (style == "lcd") 0.04f else 0.02f
    }

    // ── 七段液晶 ─────────────────────────────────────────────────────────────
    // 液晶样式以前只是「等宽 + 加粗」，那不是七段。开了片边时日期由引擎印（真七段），
    // 没片边或全景画幅时由这里印，两边必须同一个字形，否则开关片边会顺带换个字体。
    // 所以这里按段码自己拼字形，不依赖任何字体文件。

    /** 段位：bit0=a(上) 1=b(右上) 2=c(右下) 3=d(下) 4=e(左下) 5=f(左上) 6=g(中)。 */
    private const val SEG_BLANK = 0
    private const val SEG_FALLBACK = -1   // 段码拼不出这个字符，退回等宽
    private const val SEG_APOS = -2       // '  后背里的年份撇号
    private const val SEG_DOT = -3        // .
    private const val SEG_SLASH = -4      // /

    private fun segmentsOf(raw: Char): Int = when (raw) {
        ' ' -> SEG_BLANK
        '\'' -> SEG_APOS
        '.' -> SEG_DOT
        '/' -> SEG_SLASH
        '-' -> 0b1000000
        '=' -> 0b1001000
        '0' -> 0b0111111
        '1' -> 0b0000110
        '2' -> 0b1011011
        '3' -> 0b1001111
        '4' -> 0b1100110
        '5' -> 0b1101101
        '6' -> 0b1111101
        '7' -> 0b0000111
        '8' -> 0b1111111
        '9' -> 0b1101111
        else -> when (raw.uppercaseChar()) {
            'A' -> 0b1110111
            'B', 'b' -> 0b1111100
            'C', 'c' -> 0b0111001
            'D', 'd' -> 0b1011110
            'E', 'e' -> 0b1111001
            'F', 'f' -> 0b1110001
            'H', 'h' -> 0b1110110
            'I', 'i' -> 0b0000110
            'J', 'j' -> 0b0011110
            'L', 'l' -> 0b0111000
            'O', 'o' -> 0b0111111
            'P', 'p' -> 0b1110011
            'Q', 'q' -> 0b1100111
            'R', 'r' -> 0b1001000
            'S', 's' -> 0b1101101
            'T', 't' -> 0b1111000
            'U', 'u' -> 0b0111110
            'Y', 'y' -> 0b1101110
            'Z', 'z' -> 0b1011011
            else -> SEG_FALLBACK
        }
    }

    /** 一段水平条：两端 45° 切角，中间留缝，才像真的液晶段而不是一根线。 */
    private fun hBar(path: Path, cx0: Float, cx1: Float, cy: Float, thick: Float, bevel: Float) {
        val half = thick / 2f
        path.moveTo(cx0, cy)
        path.lineTo(cx0 + bevel, cy - half)
        path.lineTo(cx1 - bevel, cy - half)
        path.lineTo(cx1, cy)
        path.lineTo(cx1 - bevel, cy + half)
        path.lineTo(cx0 + bevel, cy + half)
        path.close()
    }

    /** 一段垂直条。 */
    private fun vBar(path: Path, cy0: Float, cy1: Float, cx: Float, thick: Float, bevel: Float) {
        val half = thick / 2f
        path.moveTo(cx, cy0)
        path.lineTo(cx + half, cy0 + bevel)
        path.lineTo(cx + half, cy1 - bevel)
        path.lineTo(cx, cy1)
        path.lineTo(cx - half, cy1 - bevel)
        path.lineTo(cx - half, cy0 + bevel)
        path.close()
    }

    /** 一个字符的点亮段拼成一个 Path；段码为 0（空格）返回 null。 */
    private fun glyphPath(bits: Int, left: Float, top: Float, w: Float, h: Float, thick: Float, gap: Float): Path? {
        if (bits == SEG_BLANK) return null
        val bevel = thick * 0.5f
        val path = Path()
        val xL = left + thick * 0.5f
        val xR = left + w - thick * 0.5f
        val yT = top + thick * 0.5f
        val yM = top + h * 0.5f
        val yB = top + h - thick * 0.5f
        // bevel 是段自身两端的斜角，不能再从长度里扣一遍，扣两遍段会被削成小菱形。
        val inset = gap
        if (bits and 0b0000001 != 0) hBar(path, xL + inset, xR - inset, yT, thick, bevel)
        if (bits and 0b01000000 != 0) hBar(path, xL + inset, xR - inset, yM, thick, bevel)
        if (bits and 0b00001000 != 0) hBar(path, xL + inset, xR - inset, yB, thick, bevel)
        if (bits and 0b0000010 != 0) vBar(path, yT + inset, yM - inset, xR, thick, bevel)
        if (bits and 0b0000100 != 0) vBar(path, yM + inset, yB - inset, xR, thick, bevel)
        // 左列：bit5=f 在上、bit4=e 在下（段位按标准 gfedcba 排，接反会把 2 画成带左上竖的字）。
        if (bits and 0b0010000 != 0) vBar(path, yM + inset, yB - inset, xL, thick, bevel)
        if (bits and 0b0100000 != 0) vBar(path, yT + inset, yM - inset, xL, thick, bevel)
        return path
    }

    /** 斜条（撇号与斜杠都用它）：一个平行四边形，方向 slant 决定往哪边倒。 */
    private fun slantBar(
        path: Path, x: Float, y: Float, dx: Float, dy: Float, width: Float, rise: Boolean
    ): Path {
        val topX = if (rise) x + dx else x
        val bottomX = if (rise) x else x + dx
        path.moveTo(topX, y)
        path.lineTo(topX + width, y)
        path.lineTo(bottomX + width, y + dy)
        path.lineTo(bottomX, y + dy)
        path.close()
        return path
    }

    /** 七段液晶：按段码自己拼字形，只在字够大时才补一点橙色辉光。 */
    private fun renderLcd(text: String, size: Float, color: Int): Bitmap {
        val thick = size * 0.135f            // 段厚
        val charW = size * 0.56f             // 字符宽（液晶数字瘦高）
        val advance = charW + size * 0.30f   // 字距
        val gap = thick * 0.30f              // 段间缝
        val pad = ceil(size * 0.15f)
        val outW = ceil(text.length * advance + pad * 2).toInt().coerceIn(1, 4096)
        val outH = ceil(size * 1.30f).toInt().coerceIn(1, 2048)   // 与字体版行高一致，切角落位置不跳
        val top = (outH - size) / 2f
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val shapes = ArrayList<Path>(text.length)
        val inks = ArrayList<Pair<String, Float>>(text.length)   // 段码画不出来的字符
        var left = pad
        for (ch in text) {
            val bits = segmentsOf(ch)
            when {
                bits >= SEG_BLANK -> glyphPath(bits, left, top, charW, size, thick, gap)?.let { shapes += it }
                bits == SEG_APOS -> shapes += slantBar(
                    Path(), left + charW * 0.52f, top + size * 0.02f,
                    thick * 1.15f, size * 0.30f, thick * 0.72f, rise = false
                )
                bits == SEG_DOT -> shapes += slantBar(
                    Path(), left + charW * 0.62f, top + size * 0.84f,
                    0f, thick * 1.1f, thick * 1.1f, rise = false
                )
                bits == SEG_SLASH -> shapes += slantBar(
                    Path(), left + charW * 0.14f, top, charW * 0.72f, size, thick * 0.72f, rise = true
                )
                else -> inks += ch.toString() to left
            }
            left += advance
        }

        val ink = Color.argb(
            (Color.alpha(color) * 0.24f).toInt().coerceAtLeast(8), ARGB_R, ARGB_G, ARGB_B
        )
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = ink
            // 字小的时候辉光会把段缝填死，只剩大字号才加。
            if (size >= 26f) {
                maskFilter = android.graphics.BlurMaskFilter(
                    size * 0.05f, android.graphics.BlurMaskFilter.Blur.NORMAL
                )
            }
        }
        val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        shapes.forEach { canvas.drawPath(it, glow) }
        shapes.forEach { canvas.drawPath(it, solid) }

        if (inks.isNotEmpty()) {
            val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = size * 0.86f
                this.color = color
            }
            inks.forEach { (glyph, x) -> canvas.drawText(glyph, x, top + size * 0.92f, fallback) }
        }
        return out
    }

    /** 点阵样式：小字号栅格化后再按点距铺圆点，得到老式后背的点阵观感。 */
    private fun render(text: String, size: Float, params: EditorParams, color: Int): Bitmap {
        if (params.dateImprintStyle == "lcd") return renderLcd(text, size, color)
        if (params.dateImprintStyle != "dots") {
            val paint = textPaint(size, params.dateImprintStyle, color)
            val w = ceil(paint.measureText(text)).toInt().coerceIn(1, 4096)
            val h = ceil(size * 1.30f).toInt().coerceIn(1, 2048)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(out).drawText(text, 0f, h * 0.80f, paint)
            return out
        }

        val maskHeight = 9
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = maskHeight.toFloat()
            this.color = Color.WHITE
        }
        val maskWidth = ceil(maskPaint.measureText(text)).toInt().coerceIn(1, 512)
        val mask = Bitmap.createBitmap(maskWidth, maskHeight, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawText(text, 0f, maskHeight - 1f, maskPaint)

        val pitch = (size / 9f).coerceAtLeast(1.4f)
        val outW = ceil(maskWidth * pitch).toInt().coerceAtLeast(1)
        val outH = ceil(maskHeight * pitch).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        for (row in 0 until maskHeight) for (col in 0 until maskWidth) {
            if (Color.alpha(mask.getPixel(col, row)) < 90) continue
            canvas.drawCircle((col + 0.5f) * pitch, (row + 0.5f) * pitch, pitch * 0.46f, dot)
        }
        mask.recycle()
        return out
    }
}
