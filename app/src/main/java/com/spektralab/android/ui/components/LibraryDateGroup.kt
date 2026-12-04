package com.spektralab.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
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
    /**
     * 日期分隔条。
     *  - dayMillis：当天本地零点的毫秒值，既是分组身份也是 Lazy 的 key；
     *  - byCapture = false 表示这一组里有照片读不到拍摄日期，是按入库时间归的组；
     *  - count：这一天一共几张照片（折叠起来时也照样报数）。
     */
    data class Day(val dayMillis: Long, val label: String, val byCapture: Boolean, val count: Int) : LibraryRow()
    data class Photo(val photo: SavedPhoto) : LibraryRow()
}

/**
 * Lazy 列表/宫格共用 key。
 * 这里以前写的是 "day-${row.label}-${row.byCapture}"：标签只有「月日」不带年份，
 * 库里一旦有跨年同月日的照片（例如 2025-07-17 与 2026-07-17 都显示成「7月17日」），
 * 两段分隔条就撞成同一个 key，LazyVerticalStaggeredGrid 测量阶段直接抛
 * IllegalArgumentException: Key ... was already used 闪退（r64 装机现场抓到的那次 FATAL）。
 * 改成按当天零点毫秒给 key，同一天在按日期排序下必然连续，不可能重复。
 */
internal fun libraryRowKey(row: LibraryRow): String = when (row) {
    is LibraryRow.Photo -> row.photo.assetId
    is LibraryRow.Day -> "day-${row.dayMillis}"
}

/** 照片在这一轮排列里算哪一天：有拍摄日期用拍摄日期，没有就退回这条记录的入库/编辑时间。 */
internal fun SavedPhoto.groupDay(): Long = capturedAt ?: updatedAt

/** 归到本地零点：分组身份、折叠状态、Lazy key 全用它，不受显示格式和时区显示影响。 */
internal fun libraryDayKey(millis: Long): Long = Calendar.getInstance().apply {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** 有没有真正的拍摄日期：没有的要在分隔条上说明清楚，别让「2025年3月8日」被当成拍照那天。 */
internal fun SavedPhoto.hasCaptureDay(): Boolean = capturedAt != null

/** 某一天一共几张照片（整日勾选要用这张表算总数与已选数）。 */
internal fun dayPhotos(photos: List<SavedPhoto>, dayMillis: Long): List<SavedPhoto> =
    photos.filter { libraryDayKey(it.groupDay()) == dayMillis }

private val fullFormat = ThreadLocal.withInitial { SimpleDateFormat("yyyy年M月d日", Locale.CHINA) }
private val monthDayFormat = ThreadLocal.withInitial { SimpleDateFormat("M月d日", Locale.CHINA) }

/** 今年拍的就只写「12月4日」，跨年才带年份，一屏扫下来不至于全是重复的 2026 年。 */
internal fun formatLibraryDay(millis: Long): String {
    val time = java.util.Date(millis)
    val sameYear = Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR) ==
        Calendar.getInstance().get(Calendar.YEAR)
    val format: SimpleDateFormat = if (sameYear) monthDayFormat.get() else fullFormat.get()
    return format.format(time)
}

/**
 * 日期折叠状态：不进 prefs，而且**不跨次保留**——每次离开页面就清空（`reset`），
 * 所以「每次打开都是全铺开」，折叠只是这一次浏览里的临时动作。
 * 图库页和首页各记各的一份，互不影响。用 mutableStateMapOf 让 Compose 能跟着重算。
 */
internal object LibraryDayCollapse {
    const val GALLERY = "gallery"
    const val HOME = "home"
    private val scopes = mutableStateMapOf<String, Set<Long>>()

    fun collapsed(scope: String): Set<Long> = scopes[scope].orEmpty()

    fun isCollapsed(scope: String, dayMillis: Long): Boolean = dayMillis in collapsed(scope)

    fun toggle(scope: String, dayMillis: Long) {
        val current = collapsed(scope)
        scopes[scope] = if (dayMillis in current) current - dayMillis else current + dayMillis
    }

    /** 离开页面时清掉这一份：下次进来所有日期段都是展开的。 */
    fun reset(scope: String) { if (scopes.containsKey(scope)) scopes.remove(scope) }
}

/**
 * 把已加载的照片按「排列方式」摊平成分隔条 + 照片；默认按导入/编辑先后时不插任何分隔条。
 * collapsed 里的那些天只留分隔条（照样报张数），底下照片整段收掉。
 * 张数顺手在这里算好，别在遍历里再 count 一边——库里上千张时那是 O(n²)。
 *
 * 这里是先把同一天并成一段（LinkedHashMap 保持首次出现的顺序），不是「路过一天插一条」：
 * 查询按 COALESCE(captured_at, updated_at) 排序，读不到拍摄日期的照片是按入库时间落位的，
 * 同一天完全可能被别的日子劈成两段。上一轮拿显示标签当 Lazy key，两段「7月17日」撞成一个 key
 * 直接闪退；换成 dayMillis 后只要不并段，照样可能重复，所以从源头保证一天只出一段。
 */
internal fun libraryRows(photos: List<SavedPhoto>, byDate: Boolean,
                         collapsed: Set<Long> = emptySet()): List<LibraryRow> {
    if (!byDate) return photos.map { LibraryRow.Photo(it) }
    val groups = linkedMapOf<Long, MutableList<SavedPhoto>>()
    photos.forEach { photo -> groups.getOrPut(libraryDayKey(photo.groupDay())) { mutableListOf() }.add(photo) }
    return buildList {
        groups.forEach { (day, group) ->
            // 组内拍摄日期同源，是否读得到以第一张为准，不会一半有一半没有。
            add(LibraryRow.Day(day, formatLibraryDay(day), group.first().hasCaptureDay(), group.size))
            if (day !in collapsed) group.forEach { add(LibraryRow.Photo(it)) }
        }
    }
}

/**
 * 日期分隔条：跟着列表/宫格一起走，跨列时占一整行。三段内容——
 *  左边日期标签（读不到拍摄日期的补一句「按入库日期」）+ 这一天几张；
 *  浏览态右边是折叠/展开按钮；
 *  长按多选态同一个位置换成「全选本日 / 取消本日」，省得一格一格拖。
 */
@Composable
internal fun LibraryDayDivider(
    row: LibraryRow.Day,
    collapsed: Boolean,
    selecting: Boolean,
    selectedCount: Int,
    onToggleCollapse: () -> Unit,
    onSelectDay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        // 拍摄日期读不到的那些行是按入库时间归组的，说清楚，别让人以为照片是那天的。
        if (!row.byCapture) Text("按入库日期", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Text(if (selecting) "已选 $selectedCount/${row.count} 张" else "${row.count} 张",
            style = MaterialTheme.typography.labelSmall, fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        if (selecting) {
            TextButton(onClick = onSelectDay, enabled = row.count > 0,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text(if (row.count > 0 && selectedCount >= row.count) "取消本日" else "全选本日", fontSize = 12.sp)
            }
        } else {
            IconButton(onClick = onToggleCollapse, modifier = Modifier.size(34.dp)) {
                Icon(if (collapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = if (collapsed) "展开 ${row.label}" else "收起 ${row.label}",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 日期栏的现成封装：图库页与首页宫格都用它，折叠状态按 scope 分开记。
 * 已选张数、整日勾选都直接扫 allPhotos，不再多存一份表，免得和数据库顺序打架。
 */
@Composable
internal fun LibraryDayLine(
    row: LibraryRow.Day,
    allPhotos: List<SavedPhoto>,
    scope: String,
    selecting: Boolean,
    isSelected: (SavedPhoto) -> Boolean,
    onSelectDay: (List<SavedPhoto>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val group = if (selecting) dayPhotos(allPhotos, row.dayMillis) else emptyList()
    LibraryDayDivider(
        row = row,
        collapsed = LibraryDayCollapse.isCollapsed(scope, row.dayMillis),
        selecting = selecting,
        selectedCount = if (selecting) group.count { isSelected(it) } else 0,
        onToggleCollapse = { LibraryDayCollapse.toggle(scope, row.dayMillis) },
        onSelectDay = { onSelectDay(dayPhotos(allPhotos, row.dayMillis)) },
        modifier = modifier,
    )
}
