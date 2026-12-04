package com.spektralab.android.data.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** 缩略图仓：同一套目录、同一套编码，管两种「渲染过一次就永远定住」的小图。
 *
 *  - 效果图 `[assetId]-[参数修订号].webp`：编辑页每渲染出一帧成品就落一张，长边 512；
 *  - 原图底 `[assetId]-orig.webp`：照片第一次进库（或第一次被翻到）时解一张原片落盘，
 *    同样是长边 512。它的作用是「占位也占得死死的」——没进过编辑页的照片不必每次滚到
 *    视口就重解原图（RAW 还要过一遍 EXIF 内嵌图），宫格里也不会再出现只有占位图标的空格。
 *
 *  读取顺序永远是 效果图 → 原图底 → 现场解原片（解出来立刻回写成原图底，下次就是磁盘命中）。
 *  目录放在 noBackupFilesDir：既不在 cacheDir（系统「清除缓存」、手机管家清理不会碰它），
 *  也不进 Auto Backup。老版本在 cacheDir 的那些文件启动后第一次访问时整体搬过来，
 *  搬完删掉旧目录，不让用户已经攒下的渲染成果白白丢一次。
 *
 *  任何一次读写失败都当作未命中静默处理，不向用户报错。
 */
internal object EffectThumbnailStore {
    /** 长边目标：1080 宽机器上首页宫格两列单格 489 物理像素、三列 320，512 已贴住两列的实际显示尺寸。 */
    const val MAX_EDGE = 512

    /** 有损 WebP 在 Android 9 上只能走已废弃但可用的 WEBP 常量，不能用 API 30 才有的 WEBP_LOSSY。 */
    private const val QUALITY = 85
    private const val DIR = "effect-thumbs-512-v1"
    /** 原图底缩略图的键后缀；和修订号同一个命名空间，靠它不是数字这一点区分，
     *  [removeOtherRevisions] 用 toLongOrNull 筛过，绝不会把底图当成旧修订号清掉。 */
    private const val ORIGINAL = "orig"
    /** 总量上限：一千万张才可能碰到，实际是纯保险丝——用户明确要求不要为省空间反复重渲。 */
    private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

    @Volatile
    private var migrated = false

    private fun directory(context: Context): File {
        val target = File(context.noBackupFilesDir, DIR)
        if (!migrated) synchronized(this) {
            if (!migrated) { relocateFromCache(context, target); migrated = true }
        }
        if (!target.isDirectory) target.mkdirs()
        return target
    }

    /** 一次性搬家：cacheDir 里的老文件改名进持久私有目录，改名不成才复制，最后清掉空壳。 */
    private fun relocateFromCache(context: Context, target: File) {
        runCatching {
            val legacy = File(context.cacheDir, DIR)
            if (!legacy.isDirectory) return@runCatching
            target.mkdirs()
            var left = 0
            legacy.listFiles().orEmpty().forEach { file ->
                if (!file.isFile) return@forEach
                val moved = File(target, file.name)
                if (moved.isFile && moved.length() > 0L) { file.delete(); return@forEach }
                val renamed = runCatching { file.renameTo(moved) }.getOrDefault(false)
                if (!renamed) runCatching {
                    file.copyTo(moved, overwrite = true)
                    file.delete()
                }
                if (file.isFile) left++
            }
            if (left == 0) legacy.delete()
            android.util.Log.i("SpekEffect", "搬家完成 → noBackupFilesDir/$DIR")
        }
    }

    private fun safe(assetId: String) = assetId.isNotEmpty() && assetId.length <= 64 &&
        assetId.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private fun fileFor(context: Context, assetId: String, name: String): File? {
        if (!safe(assetId) || name.isEmpty()) return null
        return File(directory(context), "$assetId-$name.webp")
    }

    /** 命中返回新解码的位图（归调用方回收），未命中、文件坏了都返回 null。 */
    fun get(context: Context, assetId: String, revision: Long): Bitmap? =
        decode(fileFor(context, assetId, revision.toString()))

    /** 原图底缩略图。 */
    fun getOriginal(context: Context, assetId: String): Bitmap? =
        decode(fileFor(context, assetId, ORIGINAL))

    private fun decode(source: File?): Bitmap? {
        if (source == null) return null
        return runCatching {
            if (!source.isFile || source.length() <= 0L) return null
            BitmapFactory.decodeFile(source.path)
        }.getOrNull()
    }

    /** 目录快照：一次列目录拿回「已经有小图的 assetId」集合，供批量补齐任务判活，
     *  免得每张照片都去 listFiles 一遍。 */
    fun presentAssetIds(context: Context): Set<String> = runCatching {
        directory(context).listFiles()?.mapNotNull { file ->
            if (!file.isFile || !file.name.endsWith(".webp") || file.length() <= 0L) return@mapNotNull null
            file.name.substringBeforeLast('-').ifEmpty { null }
        }?.toSet() ?: emptySet()
    }.getOrDefault(emptySet())

    /** 复制一张长边不超过 512 的小图，供排队落盘用。
     *  渲染帧随时会被下一帧顶掉、切换照片时还会被回收，所以必须先把像素攥在自己手里，
     *  不然连续翻片时「刚渲染完那张」的效果图就丢了。返回值永远是新实例，归调用方回收。 */
    fun snapshot(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0 || source.isRecycled) throw IllegalStateException("EFFECT_THUMB_SOURCE_UNUSABLE")
        val ratio = MAX_EDGE.toFloat() / maxOf(width, height)
        val scaled = if (ratio < 1f)
            Bitmap.createScaledBitmap(source, (width * ratio).toInt().coerceAtLeast(1),
                (height * ratio).toInt().coerceAtLeast(1), true) else source
        return if (scaled !== source) scaled else source.copy(source.config ?: Bitmap.Config.ARGB_8888, false)
    }

    /** 落盘一张效果图：从渲染帧缩到长边 512 再编码；返回是否真的写了（同键已有也算成功）。 */
    fun put(context: Context, assetId: String, revision: Long, bitmap: Bitmap): Boolean =
        write(context, assetId, revision.toString(), bitmap) {
            // 同一张照片只留最新一版效果图：旧修订号不会再被库里的行读到，留着只是占额度。
            removeOtherRevisions(context, assetId, revision)
        }

    /** 落盘一张原图底：解出来的原片缩略图直接定住，之后每次打开都读它，不再重解原图。 */
    fun putOriginal(context: Context, assetId: String, bitmap: Bitmap): Boolean =
        write(context, assetId, ORIGINAL, bitmap)

    private fun write(context: Context, assetId: String, name: String, bitmap: Bitmap,
                      afterWrite: (() -> Unit)? = null): Boolean {
        if (bitmap.isRecycled) return false
        val target = fileFor(context, assetId, name) ?: return false
        if (target.isFile && target.length() > 0L) { afterWrite?.invoke(); return true }
        return runCatching {
            val scaled = scaleToTarget(bitmap)
            directory(context).mkdirs()
            val temp = File(target.path + ".tmp")
            temp.outputStream().use {
                check(scaled.compress(Bitmap.CompressFormat.WEBP, QUALITY, it)) { "EFFECT_THUMB_WRITE_FAILED" }
            }
            if (scaled !== bitmap) scaled.recycle()
            if (temp.length() <= 0L || !temp.renameTo(target)) {
                temp.delete()
                android.util.Log.i("SpekEffect", "write failed $assetId-$name")
                return false
            }
            afterWrite?.invoke()
            trim(context)
            android.util.Log.i("SpekEffect", "put $assetId-$name ${target.length()}B src=${bitmap.width}x${bitmap.height}")
            true
        }.getOrDefault(false)
    }

    /** 参数又改过一版时清掉旧效果图，避免旧修订号的文件一直堆着。原图底不受影响（键不是数字）。 */
    fun removeOtherRevisions(context: Context, assetId: String, keepRevision: Long) {
        runCatching {
            directory(context).listFiles()?.forEach { file ->
                if (file.name == "$assetId-$keepRevision.webp") return@forEach
                val revision = file.name.removePrefix("$assetId-").removeSuffix(".webp").toLongOrNull() ?: return@forEach
                if (revision != keepRevision && file.name.startsWith("$assetId-")) file.delete()
            }
        }
    }

    /** 照片从库里移除或原片被删：这张的所有缩略图一并清掉，效果图和原图底都不留。
     *  assetId 是 UUID 不会复用，留着只是白占地方，还会让「已移除」的照片在个别缓存路径里复活。 */
    fun removeAsset(context: Context, assetId: String) {
        if (!safe(assetId)) return
        runCatching {
            var deleted = 0
            directory(context).listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("$assetId-") && file.delete()) deleted++
            }
            android.util.Log.i("SpekEffect", "跟删清图 $assetId 共 $deleted 个小图文件")
        }
    }

    /** 孤儿回收：库里已经没有这些 assetId 了，磁盘上残留的小图清掉。传入的 keep 是仍在库中的全部 assetId。 */
    fun pruneOrphans(context: Context, keep: Set<String>): Int {
        if (keep.isEmpty()) return 0
        var removed = 0
        runCatching {
            directory(context).listFiles()?.forEach { file ->
                if (!file.isFile || !file.name.endsWith(".webp")) return@forEach
                val assetId = file.name.substringBeforeLast('-')
                if (assetId.isNotEmpty() && assetId !in keep && file.delete()) removed++
            }
        }
        if (removed > 0) android.util.Log.i("SpekEffect", "孤儿回收 清掉 $removed 个小图文件（在库 ${keep.size} 张）")
        return removed
    }

    private fun scaleToTarget(bitmap: Bitmap): Bitmap {
        val edge = maxOf(bitmap.width, bitmap.height)
        if (edge <= MAX_EDGE || edge <= 0) return bitmap
        val ratio = MAX_EDGE.toFloat() / edge
        return Bitmap.createScaledBitmap(bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun trim(context: Context) {
        runCatching {
            val files = directory(context).listFiles()?.filter { it.isFile && it.name.endsWith(".webp") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_TOTAL_BYTES) return
            files.sortedBy { it.lastModified() }.forEach { file ->
                if (total <= MAX_TOTAL_BYTES) return
                total -= file.length()
                file.delete()
            }
        }
    }
}
