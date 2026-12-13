package com.spektralab.android.feature.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektralab.android.R
import com.spektralab.android.core.model.AlbumNames
import com.spektralab.android.core.model.PhotoAlbum
import com.spektralab.android.core.model.PhotoLabel
import com.spektralab.android.core.model.PhotoLibraryFilter
import com.spektralab.android.data.library.SavedPhoto
import com.spektralab.android.ui.theme.TheiaShapes

internal fun PhotoLabel.textResource(): Int = when (this) {
    PhotoLabel.NONE -> R.string.library_label_none
    PhotoLabel.RED -> R.string.library_label_red
    PhotoLabel.YELLOW -> R.string.library_label_yellow
    PhotoLabel.GREEN -> R.string.library_label_green
    PhotoLabel.BLUE -> R.string.library_label_blue
    PhotoLabel.PURPLE -> R.string.library_label_purple
}

internal fun PhotoLabel.shortResource(): Int = when (this) {
    PhotoLabel.NONE -> R.string.library_label_short_none
    PhotoLabel.RED -> R.string.library_label_short_red
    PhotoLabel.YELLOW -> R.string.library_label_short_yellow
    PhotoLabel.GREEN -> R.string.library_label_short_green
    PhotoLabel.BLUE -> R.string.library_label_short_blue
    PhotoLabel.PURPLE -> R.string.library_label_short_purple
}

@Composable
internal fun PhotoLabel.dotColor(): Color = when (this) {
    PhotoLabel.NONE -> MaterialTheme.colorScheme.outline
    PhotoLabel.RED -> Color(0xFFE99D94)
    PhotoLabel.YELLOW -> Color(0xFFE5C679)
    PhotoLabel.GREEN -> Color(0xFF9CBF9A)
    PhotoLabel.BLUE -> Color(0xFF9CB9D6)
    PhotoLabel.PURPLE -> Color(0xFFC3A6D0)
}

/** 紧凑色标单选：一行均分不换行，色点 + 单字短标签，供整理弹窗与编辑页复用。 */
@Composable
internal fun LabelChipRow(selected: PhotoLabel, enabled: Boolean, onSelect: (PhotoLabel) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PhotoLabel.entries.forEach { label ->
            val picked = selected == label
            Row(
                Modifier.weight(1f).height(34.dp).clip(TheiaShapes.control)
                    .background(if (picked) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(label) }
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(label.dotColor()))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(label.shortResource()), fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** 待删除 chip：方框 + 底色，垃圾箱图标 + 短文字；未选轮廓、选中实心。 */
@Composable
internal fun FlagChip(checked: Boolean, enabled: Boolean, label: String,
    checkedTint: Color = MaterialTheme.colorScheme.primary,
    uncheckedTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit) {
    Row(
        Modifier.height(34.dp).clip(TheiaShapes.control)
            .background(if (checked) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
            .clickable(enabled = enabled, role = Role.Checkbox) { onClick() }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (checked) Icons.Rounded.Delete else Icons.Outlined.Delete, label,
            Modifier.size(18.dp), tint = if (checked) checkedTint else uncheckedTint)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
internal fun PhotoMarks(rating: Int, label: PhotoLabel, flagged: Boolean = false) {
    if (rating == 0 && label == PhotoLabel.NONE && !flagged) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (flagged) {
            Icon(Icons.Rounded.Delete, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.library_filter_flagged), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (rating > 0) {
            Icon(Icons.Rounded.Star, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.library_rating_value, rating), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (label != PhotoLabel.NONE) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(label.dotColor()))
            Text(stringResource(label.textResource()), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryFilterBar(controller: SavedPhotosController, enabled: Boolean,
                              onRestore: (com.spektralab.android.core.model.SavedEditSession) -> Unit = {},
                              showRestore: Boolean = true,
                              putCount: Int? = null, putEnabled: Boolean = true, onPut: () -> Unit = {},
                              compact: Boolean = false) {
    var albumMenu by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val activeAlbum = controller.organization.albums.firstOrNull { it.id == controller.filter.albumId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // compact（滚动到顶后）只留右侧那行字，筛选控件、计数都不占位置。
        if (!compact) {
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                val ungrouped = controller.filter.ungroupedOnly
                OutlinedButton(onClick = { albumMenu = true }, enabled = enabled, shape = TheiaShapes.control,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.heightIn(min = 40.dp).fillMaxWidth()) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text((if (ungrouped) stringResource(R.string.library_ungrouped) else activeAlbum?.name)
                        ?: stringResource(R.string.library_all_photos), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp))
                }
                DropdownMenu(expanded = albumMenu, onDismissRequest = { albumMenu = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                    // 未分组＝没有任何相册归属的照片，和指定相册互斥。
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_all_photos)) }, onClick = {
                        albumMenu = false; controller.applyFilter(controller.filter.copy(albumId = null, ungroupedOnly = false))
                    }, leadingIcon = {
                        Icon(if (!ungrouped && activeAlbum == null) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            null, Modifier.size(18.dp))
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_ungrouped)) }, onClick = {
                        albumMenu = false; controller.applyFilter(controller.filter.copy(albumId = null, ungroupedOnly = true))
                    }, leadingIcon = {
                        Icon(if (ungrouped) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(18.dp))
                    }, trailingIcon = { Text(controller.ungroupedCount.toString(), style = MaterialTheme.typography.labelSmall) })
                    controller.organization.albums.forEach { album ->
                        DropdownMenuItem(text = { Text(album.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }, onClick = {
                            albumMenu = false; controller.applyFilter(controller.filter.copy(albumId = album.id, ungroupedOnly = false))
                        }, leadingIcon = {
                            Icon(if (!ungrouped && activeAlbum?.id == album.id) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                null, Modifier.size(18.dp))
                        }, trailingIcon = { Text(album.count.toString(), style = MaterialTheme.typography.labelSmall) })
                    }
                }
            }
            // 排列方式：紧挨在筛选左边，只改顺序、不改筛选条件，选完记住（首页宫格跟着一起变）。
            Box {
                OutlinedButton(onClick = { sortMenu = true }, enabled = enabled, shape = TheiaShapes.control,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(sortShortLabel(controller.filter.sort), maxLines = 1, fontSize = 13.sp)
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    com.spektralab.android.core.model.PhotoSortOrder.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(sortLabel(option)) }, onClick = {
                            sortMenu = false; controller.applySort(option)
                        }, leadingIcon = {
                            Icon(if (controller.filter.sort == option) Icons.Rounded.CheckCircle
                                else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(18.dp))
                        })
                    }
                }
            }
            FilledTonalButton(onClick = { filters = true }, enabled = enabled, shape = TheiaShapes.control,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.heightIn(min = 40.dp)) {
                Icon(Icons.Rounded.FilterList, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(if (controller.filter.minimumRating != 0 || controller.filter.label != null || controller.filter.unratedOnly || controller.filter.flaggedOnly)
                    R.string.library_filters_active else R.string.library_filters), maxLines = 1, fontSize = 13.sp)
            }
            IconButton(onClick = controller.organization::manageAlbums, enabled = enabled, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.FolderCopy, contentDescription = stringResource(R.string.library_album_manage))
            }
        }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 滚动到顶后计数让位，但保留占位，让右边那行字仍贴右边缘。
            if (compact) {
                Spacer(Modifier.weight(1f))
            } else {
                Text(stringResource(R.string.library_result_count, controller.matchingCount, controller.totalCount),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 多选态：原来单独那条「选中 N 张…放入」并进这一行，位置就是恢复入口的位置。
            if (putCount != null) TextButton(onClick = onPut, enabled = putEnabled,
                contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(40.dp)) {
                Text(stringResource(R.string.photos_put_session, putCount), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    color = if (putEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 上次的工作台不再占一整块卡片，恢复入口收进这一行。
            // 这一行放不下三段长文字：恢复入口折成两行小字、清除筛选收成一个叉。
            if (!compact && showRestore) controller.savedSession?.takeIf { it.photos.isNotEmpty() }?.let { session ->
                TextButton(onClick = { controller.restoreSession(onRestore) }, enabled = enabled && !controller.loading,
                    contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(40.dp)) {
                    Text(stringResource(R.string.photos_session_resume_count, session.photos.size),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            // 清除筛选只清条件，排列方式保持用户选的这一档。
            if (!compact && controller.filter.active) TextButton(onClick = {
                controller.applyFilter(PhotoLibraryFilter(sort = controller.filter.sort))
            }, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.height(40.dp)) {
                Text(stringResource(R.string.library_filter_clear), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
    }
    if (filters) LibraryFilterSheet(controller.filter, onDismiss = { filters = false }) {
        filters = false; controller.applyFilter(it)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LibraryFilterSheet(current: PhotoLibraryFilter, onDismiss: () -> Unit, onApply: (PhotoLibraryFilter) -> Unit) {
    var rating by remember { mutableIntStateOf(if (current.unratedOnly) -1 else current.minimumRating) }
    var label by remember { mutableStateOf(current.label) }
    var flaggedOnly by remember { mutableStateOf(current.flaggedOnly) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).padding(horizontal = 24.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.library_filter_title), style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.weight(1f, fill = false).padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    Text(stringResource(R.string.library_rating), style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = rating == -1, onClick = { rating = -1 }, label = { Text(stringResource(R.string.library_unrated)) },
                            modifier = Modifier.heightIn(min = 48.dp))
                        for (value in 0..5) FilterChip(selected = rating == value, onClick = { rating = value },
                            label = { Text(if (value == 0) stringResource(R.string.library_all_ratings) else stringResource(R.string.library_rating_minimum, value)) },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                item {
                    Text(stringResource(R.string.library_color_label), style = MaterialTheme.typography.titleMedium)
                    LabelChoices(label, true) { label = it }
                }
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.library_filter_flagged), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = flaggedOnly, onCheckedChange = { flaggedOnly = it })
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_cancel)) }
                Button(onClick = { onApply(current.copy(minimumRating = rating.coerceAtLeast(0), label = label, unratedOnly = rating == -1, flaggedOnly = flaggedOnly)) }, shape = TheiaShapes.control,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.library_filter_apply)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabelChoices(selected: PhotoLabel?, allowAll: Boolean, enabled: Boolean = true, onSelect: (PhotoLabel?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (allowAll) FilterChip(selected = selected == null, onClick = { onSelect(null) }, enabled = enabled,
            label = { Text(stringResource(R.string.library_all_labels)) }, modifier = Modifier.heightIn(min = 48.dp))
        PhotoLabel.entries.forEach { label ->
            FilterChip(selected = selected == label, onClick = { onSelect(label) }, enabled = enabled,
                leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(label.dotColor())) },
                label = { Text(stringResource(label.textResource())) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhotoOrganizationSheets(controller: PhotoOrganizationController) {
    val target = controller.target
    var albumMenu by remember { mutableStateOf(false) }
    if (target != null) ModalBottomSheet(onDismissRequest = controller::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true,
            confirmValueChange = { !controller.pending || it != SheetValue.Hidden })) {
        Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(horizontal = 24.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.library_organize), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = controller::close, enabled = !controller.pending) { Icon(Icons.Rounded.Close, stringResource(R.string.library_organization_close)) }
            }
            Text(target.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false).padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                item {
                    Text(stringResource(R.string.library_rating), style = MaterialTheme.typography.titleMedium)
                    FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (value in 1..5) IconToggleButton(checked = controller.draft.rating >= value,
                            onCheckedChange = { controller.rating(if (controller.draft.rating == value) 0 else value) }, enabled = !controller.pending,
                            modifier = Modifier.size(48.dp)) {
                            Icon(if (controller.draft.rating >= value) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                stringResource(R.string.library_rating_action, value), tint = if (controller.draft.rating >= value)
                                    MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { controller.rating(0) }, enabled = !controller.pending) { Text(stringResource(R.string.library_unrated)) }
                    }
                }
                item {
                    Text(stringResource(R.string.library_color_label), style = MaterialTheme.typography.titleMedium)
                    LabelChipRow(controller.draft.label, !controller.pending) { controller.label(it) }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.library_filter_flagged), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.library_flagged_hint), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FlagChip(controller.draft.flagged, !controller.pending,
                        label = stringResource(R.string.library_flagged_short)) { controller.flag(!controller.draft.flagged) }
                }
                item {
                    Text(stringResource(R.string.library_albums), style = MaterialTheme.typography.titleMedium)
                    val albumSummary = controller.draft.albums
                        .mapNotNull { id -> controller.albums.firstOrNull { it.id == id }?.name }
                        .joinToString("、").ifBlank { stringResource(R.string.photos_choose_album) }
                    Box {
                        Row(Modifier.fillMaxWidth().clip(TheiaShapes.control)
                            .clickable(enabled = !controller.pending, role = Role.Button) { albumMenu = true }
                            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(albumSummary, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (controller.draft.albums.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary)
                            Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = albumMenu, onDismissRequest = { albumMenu = false },
                            modifier = Modifier.heightIn(max = 320.dp)) {
                            if (controller.albums.isEmpty()) DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_album_empty_hint), style = MaterialTheme.typography.labelSmall) },
                                onClick = { albumMenu = false })
                            controller.albums.forEach { album ->
                                val selected = album.id in controller.draft.albums
                                DropdownMenuItem(
                                    text = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingIcon = {
                                        Icon(if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            null, Modifier.size(18.dp),
                                            tint = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant)
                                    },
                                    onClick = { controller.album(album.id, !selected) })
                            }
                        }
                    }
                }
                controller.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) } }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = controller::close, enabled = !controller.pending) { Text(stringResource(R.string.library_cancel)) }
                Button(onClick = controller::save, enabled = !controller.pending && controller.hasChanges, shape = TheiaShapes.control,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.library_save)) }
            }
        }
    }
    if (controller.albumManager) AlbumManagerSheet(controller)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumManagerSheet(controller: PhotoOrganizationController) {
    var naming by remember { mutableStateOf(false) }
    var renamed by remember { mutableStateOf<PhotoAlbum?>(null) }
    var deletion by remember { mutableStateOf<PhotoAlbum?>(null) }
    ModalBottomSheet(onDismissRequest = controller::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { !controller.pending || it != SheetValue.Hidden })) {
        Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).padding(horizontal = 24.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.library_album_manage), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = controller::close, enabled = !controller.pending) { Icon(Icons.Rounded.Close, stringResource(R.string.library_organization_close)) }
            }
            TextButton(onClick = { renamed = null; naming = true; controller.dismissError() }, enabled = !controller.pending,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.library_album_create))
            }
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (controller.albums.isEmpty()) item { Text(stringResource(R.string.library_album_empty), Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(controller.albums, key = { it.id }) { album ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(album.name, style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.library_album_count, album.count), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { renamed = album; naming = true; controller.dismissError() }, enabled = !controller.pending) {
                            Icon(Icons.Rounded.Edit, stringResource(R.string.library_album_rename_action, album.name))
                        }
                        IconButton(onClick = { deletion = album; controller.dismissError() }, enabled = !controller.pending) {
                            Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.library_album_delete_action, album.name))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                controller.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (naming) AlbumNameDialog(renamed, controller, onDismiss = { naming = false; controller.dismissError() }) { name ->
        val album = renamed
        if (album == null) controller.createAlbum(name) { naming = false } else controller.renameAlbum(album.id, name) { naming = false }
    }
    deletion?.let { album -> AlertDialog(onDismissRequest = { if (!controller.pending) { deletion = null; controller.dismissError() } },
        title = { Text(stringResource(R.string.library_album_delete)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.library_album_delete_hint, album.name))
            controller.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        dismissButton = { TextButton(onClick = { deletion = null; controller.dismissError() }, enabled = !controller.pending) { Text(stringResource(R.string.library_cancel)) } },
        confirmButton = { TextButton(onClick = { controller.deleteAlbum(album.id) { deletion = null } }, enabled = !controller.pending) { Text(stringResource(R.string.library_delete)) } }) }
}

@Composable
private fun AlbumNameDialog(album: PhotoAlbum?, controller: PhotoOrganizationController, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember(album?.id) { mutableStateOf(album?.name.orEmpty()) }
    val valid = remember(name) { runCatching { AlbumNames.normalize(name) }.isSuccess }
    AlertDialog(onDismissRequest = { if (!controller.pending) onDismiss() },
        title = { Text(stringResource(if (album == null) R.string.library_album_create else R.string.library_album_rename)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it; controller.dismissError() }, enabled = !controller.pending, singleLine = true,
                label = { Text(stringResource(R.string.library_album_name)) }, supportingText = { Text(stringResource(R.string.library_album_name_hint)) },
                isError = name.isNotEmpty() && !valid, shape = TheiaShapes.control)
            controller.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !controller.pending) { Text(stringResource(R.string.library_cancel)) } },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = valid && !controller.pending) { Text(stringResource(R.string.library_save)) } })
}

/**
 * 列表行里内联的整理控件：星级 / 色标 / 待删垃圾箱+相册 三行排列，单击选中、双击取消，
 * 点一下就就地落盘，不再需要打开「整理照片」面板。数据来源仍是同一份记录。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun InlineOrganizer(photo: SavedPhoto, controller: SavedPhotosController, enabled: Boolean) {
    val org = controller.organization
    var albumMenu by remember(photo.assetId) { mutableStateOf(false) }
    val labelWidth = 34.dp
    val cell = 26.dp
    val rowHeight = 30.dp
    Column(Modifier.width(164.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
            Text("星级", Modifier.width(labelWidth), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (value in 1..5) {
                Box(Modifier.size(cell).clip(CircleShape)
                    .combinedClickable(enabled = enabled, role = Role.Button,
                        onClick = { org.setRatingInline(photo, value) },
                        onDoubleClick = { org.setRatingInline(photo, 0) }),
                    contentAlignment = Alignment.Center) {
                    Icon(if (photo.rating >= value) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = stringResource(R.string.library_rating_action, value),
                        modifier = Modifier.size(18.dp),
                        tint = if (photo.rating >= value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .85f))                }
            }
        }
        Row(Modifier.height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
            Text("色标", Modifier.width(labelWidth), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 只有 5 种颜色：不选就是无色标，双击取消。
            PhotoLabel.entries.filter { it != PhotoLabel.NONE }.forEach { label ->
                val picked = photo.label == label
                Box(Modifier.size(cell).clip(CircleShape)
                    .combinedClickable(enabled = enabled, role = Role.Button,
                        onClick = { org.setLabelInline(photo, label) },
                        onDoubleClick = { org.setLabelInline(photo, PhotoLabel.NONE) }),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(if (picked) 18.dp else 16.dp).clip(CircleShape).background(label.dotColor()),
                        contentAlignment = Alignment.Center) {
                        if (picked) Box(Modifier.size(6.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .55f)))
                    }
                }
            }
        }
        Row(Modifier.height(rowHeight).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.library_flagged_short), Modifier.width(labelWidth),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 待删垃圾箱与相册同一排：绿色轮廓＝未标记，实心绿＝待删除。
            Box(Modifier.size(cell).clip(CircleShape)
                .combinedClickable(enabled = enabled, role = Role.Button,
                    onClick = { org.setFlaggedInline(photo, !photo.flagged) }),
                contentAlignment = Alignment.Center) {
                Icon(if (photo.flagged) Icons.Rounded.Delete else Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.library_flagged_action),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            val mine = org.inlineMembership[photo.assetId]
            val summary = if (mine == null) "选择相册"
                else org.albums.filter { it.id in mine }.joinToString("、") { it.name }.ifBlank { "选择相册" }
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { albumMenu = true; org.loadInlineMembership(photo) }, enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.heightIn(min = 28.dp)) {
                    Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = albumMenu, onDismissRequest = { albumMenu = false },
                    modifier = Modifier.heightIn(max = 320.dp)) {
                    if (org.albums.isEmpty()) DropdownMenuItem(text = { Text("还没有相册", style = MaterialTheme.typography.labelSmall) },
                        onClick = { albumMenu = false })
                    org.albums.forEach { album ->
                        val inAlbum = album.id in org.inlineMembership[photo.assetId].orEmpty()
                        DropdownMenuItem(
                            text = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(if (inAlbum) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    null, Modifier.size(18.dp),
                                    tint = if (inAlbum) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            },
                            onClick = { org.toggleAlbumInline(photo, album.id) })
                    }
                }
            }
        }
    }
}

/** 排列方式：按钮上要短，一行四控件挤不动；下拉里再写全。 */
internal fun sortShortLabel(sort: com.spektralab.android.core.model.PhotoSortOrder): String = when (sort) {
    com.spektralab.android.core.model.PhotoSortOrder.IMPORT -> "默认"
    com.spektralab.android.core.model.PhotoSortOrder.DATE_ASC -> "日期↑"
    com.spektralab.android.core.model.PhotoSortOrder.DATE_DESC -> "日期↓"
}

internal fun sortLabel(sort: com.spektralab.android.core.model.PhotoSortOrder): String = when (sort) {
    com.spektralab.android.core.model.PhotoSortOrder.IMPORT -> "按导入先后与编辑先后"
    com.spektralab.android.core.model.PhotoSortOrder.DATE_ASC -> "按日期排列 · 早到晚"
    com.spektralab.android.core.model.PhotoSortOrder.DATE_DESC -> "按日期排列 · 晚到早"
}
