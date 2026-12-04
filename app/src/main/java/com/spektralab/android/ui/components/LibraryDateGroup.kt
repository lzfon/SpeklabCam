package com.spektralab.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.library.SavedPhoto
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** 列表/宫格的一行内容：日期分隔条，或者一张照片。 */
internal sealed class LibraryRow {
    /** byCapture = false 表示这一组里有照片读不到拍摄日期，是按入库时间归的组。 */
    data class Day(val label: String, val byCapture: Boolean) : LibraryRow()
    data class Photo(val photo: SavedPhoto) : LibraryRow()
}

/** 照片在这一轮排列里算哪一天：有拍摄日期用拍摄日期，没有就退回这条记录的入库/编辑时间。 */
internal fun SavedPhoto.groupDay(): Long = capturedAt ?: updatedAt

/** 有没有真正的拍摄日期：没有的要在分隔条上说明清楚，别让「2025年3月8日」被当成拍照那天。 */
internal fun SavedPhoto.hasCaptureDay(): Boolean = capturedAt != null

private val fullFormat = ThreadLocal.withInitial { SimpleDateFormat("yyyy年M月d日", Locale.CHINA) }
private val monthDayFormat = ThreadLocal.withInitial { SimpleDateFormat("M月d日", Locale.CHINA) }

/** 今年拍的就只写「12月4日」，跨年才带年份，一屏扫下来不至于全是重复的 2026 年。 */
internal fun formatLibraryDay(millis: Long): String {
    val time = java.util.Date(millis)
    val sameYear = Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR) ==
        Calendar.getInstance().get(Calendar.YEAR)
    return if (sameYear) monthDayFormat.get().format(time) else fullFormat.get().format(time)
}

/** 把已加载的照片按「排列方式」摊平成分隔条 + 照片；默认按导入/编辑先后时不插任何分隔条。 */
internal fun libraryRows(photos: List<SavedPhoto>, byDate: Boolean): List<LibraryRow> {
    if (!byDate) return photos.map { LibraryRow.Photo(it) }
    return buildList {
        var current: String? = null
        photos.forEach { photo ->
            val label = formatLibraryDay(photo.groupDay())
            if (label != current) {
                current = label
                add(LibraryRow.Day(label, photo.hasCaptureDay()))
            }
            add(LibraryRow.Photo(photo))
        }
    }
}

/** 日期分隔条：跟着列表/宫格一起走；小字一行，跨列时占一整行。 */
@Composable
internal fun LibraryDayDivider(row: LibraryRow.Day, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        // 拍摄日期读不到的那些行是按入库时间归组的，说清楚，别让人以为照片是那天的。
        if (!row.byCapture) Text("按入库日期", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    }
}
