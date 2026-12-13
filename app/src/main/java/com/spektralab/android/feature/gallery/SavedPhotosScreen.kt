package com.spektralab.android.feature.gallery

import android.net.Uri
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.ViewList
import com.spektralab.android.core.model.SavedEditSession
import com.spektralab.android.data.library.SavedPhoto
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.spektralab.android.R
import com.spektralab.android.ui.components.DragSelectState
import com.spektralab.android.ui.components.LibraryDayLine
import com.spektralab.android.ui.components.LibraryRow
import com.spektralab.android.ui.components.LibraryDayCollapse
import com.spektralab.android.ui.components.UiPrefs
import com.spektralab.android.ui.components.dragMultiSelect
import com.spektralab.android.ui.components.dragSelectContainer
import com.spektralab.android.ui.components.dragSelectTarget
import com.spektralab.android.ui.components.libraryRowKey
import com.spektralab.android.ui.components.libraryRows
import com.spektralab.android.ui.components.rememberDragSelectState
import com.spektralab.android.ui.theme.TheiaShapes

/** 图库宫格固定三列（设置里那档「首页显示」管的是首页，这里跟它互不干扰）。 */
private const val GALLERY_GRID_COLUMNS = 3

/**
 * 图库页。两种显示形式，顶栏那个按钮切换，选完记住：
 *  - 列表（默认）：一行一张，缩略图 + 星级/色标/相册就地编辑 + 右侧「⋮」五项菜单；
 *    照片名只在勾选（多选）态出现，浏览态不显示（走 contentDescription 朗读）；
 *  - 三列宫格：只有画面本身，不摆打星打色那组控件（164dp 宽的两行控件塞不进 107dp 的格子），
 *    单击进工作台、长按进勾选，底栏与列表完全一致。
 * 两种形式共用的部分一件没分家：筛选条、计数、多选吸顶行、底栏 PhotoSelectionBar、
 * 拖动连选、按日期排列时的日期分隔条。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class)
@Composable
internal fun SavedPhotosScreen(controller: SavedPhotosController, enabled: Boolean,
                              onBack: () -> Unit, onImport: () -> Unit, onOpen: (Uri) -> Unit,
                              onAddToViewing: (List<Uri>) -> Unit = {},
                              onAddAllToWorkbench: (List<Uri>) -> Unit = {},
                              projects: List<com.spektralab.android.core.model.TableProjectSummary> = emptyList(),
                              onAddToProject: (List<Uri>, com.spektralab.android.core.model.TableProjectSummary) -> Unit = { _, _ -> },
                              onRestore: (SavedEditSession) -> Unit = {}, onRelink: (Uri, Uri) -> Unit = { _, _ -> },
                              onVersionOpen: (Uri) -> Unit = onOpen, versionInUse: (Uri) -> Boolean = { true },
                              prepareVersions: () -> Unit = {}) {
    val context = LocalContext.current
    val selection = controller.selection
    val canAct = enabled && !controller.loading && !controller.organization.pending && !selection.pending
    // 列表滚离顶部后，多选这行只留「选中 N 张放入工作台」几个字吸在顶上。
    val listState = rememberLazyListState()
    // 用「第一项已经不是这块头」判定：如果再加 offset>0，头缩矮后 offset 归零会让它反复展开、闪烁。
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val grid = UiPrefs.galleryShowGrid
    val drag = rememberDragSelectState()
    // 摊平一次：默认排列时就是照片本身；按日期排列时每天前头插一条日期分隔（带张数、可折叠）。
    // 折叠是临时的：离开这个页面就清掉，下次进来所有日期段都是全铺开的（不跨次保留，也不进 prefs）。
    DisposableEffect(Unit) { onDispose { LibraryDayCollapse.reset(LibraryDayCollapse.GALLERY) } }
    val collapsedDays = LibraryDayCollapse.collapsed(LibraryDayCollapse.GALLERY)
    val rows = libraryRows(controller.photos, controller.filter.sort.byDate, collapsedDays)
    fun back() { if (selection.active) selection.clear() else onBack() }
    BackHandler(enabled = selection.active || selection.pending) { if (!selection.pending) selection.clear() }
    var checkTarget by remember { mutableStateOf<SavedPhoto?>(null) }
    val sourcePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) controller.cancelRelinkPicker() else {
            val persistent = uri.scheme == "file" || runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            }.getOrDefault(false)
            controller.relink(uri, onRelink, persistent)
        }
    }
    val owner = LocalLifecycleOwner.current
    // 相册真删的系统授权框：控制器给一个 IntentSenderRequest，这里拉起并把结果原样交回去。
    val galleryDeleteLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            selection.onGalleryConsent(result.resultCode == Activity.RESULT_OK)
        }
    LaunchedEffect(selection.deleteConsent) {
        selection.deleteConsent?.let { galleryDeleteLauncher.launch(it) }
    }
    // 没有「照片」权限就向系统要一次：选择器只给了单张读授权，删不了原图。
    val galleryDeletePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            selection.onGalleryPermission(granted)
        }
    LaunchedEffect(selection.deletePermissionRequested) {
        if (selection.deletePermissionRequested)
            galleryDeletePermissionLauncher.launch(GalleryDelete.accessPermission)
    }
    DisposableEffect(owner, controller) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) controller.refresh() }
        owner.lifecycle.addObserver(observer)
        controller.refresh()
        onDispose { owner.lifecycle.removeObserver(observer); controller.leave() }
    }
    // 拖动连选：拖到哪一格就把哪一张并进勾选集合（只会加、不会反着拖一下就取消）。
    fun dragEnter(assetId: String) {
        controller.photos.firstOrNull { it.assetId == assetId }?.let { selection.begin(it) }
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back, enabled = enabled && !selection.pending) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.photos_back)) }
            // 与编辑页顶栏同一套：只写页面名，不在这里报选择张数。
            Text(stringResource(R.string.photos_title), Modifier.weight(1f),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (selection.active) {
                TextButton(onClick = { selection.clear() }, enabled = canAct) {
                    Text(stringResource(R.string.library_cancel))
                }
            }
            if (!selection.active) {
            // 显示形式只在浏览态切：多选态底栏和操作都在跑，这时候换版式没意义。
            IconButton(onClick = {
                UiPrefs.updateGalleryViewMode(if (grid) UiPrefs.GALLERY_LIST else UiPrefs.GALLERY_GRID_3)
            }, enabled = canAct) {
                Icon(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                    stringResource(if (grid) R.string.gallery_view_list else R.string.gallery_view_grid))
            }
            IconButton(onClick = onImport, enabled = canAct) {
                Icon(Icons.Rounded.AddPhotoAlternate, stringResource(R.string.photos_import))
            }
            }
        }
    }, bottomBar = {
        if (selection.active) PhotoSelectionBar(selection, controller.filter, controller.matchingCount, canAct,
            controller.organization.albums, projects,
            { onAddToViewing(selection.selected.values.map { Uri.parse(it.uri) }); selection.clear() },
            { project -> onAddToProject(selection.selected.values.map { Uri.parse(it.uri) }, project); selection.clear() })
    }) { insets ->
        // 下拉刷新：回到全部照片、默认排序与无星级 / 色标 / 相册筛选，条目与效果图随之重拉。
        PullToRefreshBox(
            isRefreshing = controller.loading,
            onRefresh = controller::swipeRefresh,
            modifier = Modifier.fillMaxSize().padding(insets),
        ) {
        // 这一层 Box 同时是扫选手势的容器：它记下自己在窗口里的位置，条目登记矩形，
        // 拖动时按全局坐标命中哪一格。列表和宫格共用这一套。
        Box(Modifier.fillMaxSize()
            .dragSelectContainer(drag)
            .dragMultiSelect(drag, enabled = enabled && !controller.loading && !selection.pending,
                onEnter = ::dragEnter), contentAlignment = Alignment.TopCenter) {
            if (drag.dragging) Text("拖动中：经过的照片会被选中",
                Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
                    .background(Color.Black.copy(alpha = .55f), RoundedCornerShape(11.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = Color.White)
            if (grid) StaggeredGridBranch(controller, rows, canAct, enabled, drag, onImport, onOpen, onRestore, onAddAllToWorkbench)
            else LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize().navigationBarsPadding(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {

                // 浏览态：筛选条 + 计数行照常跟着列表走。多选态改由下面那条吸顶行渲染。
                if (!selection.active) item {
                    LibraryFilterBar(controller, canAct, onRestore)
                }
                // 只在浏览态提示：多选时列表项里不出现星级/色标控件。
                if (!selection.active) item {
                    Text(stringResource(R.string.photos_double_tap_hint), Modifier.padding(bottom = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // 多选时计数行右侧换成「选中 N 张放入工作台」，位置就是恢复入口那一格。
                // 往下翻，整块压成 compact，只把这几个字吸在列表顶部。
                if (selection.active) stickyHeader {
                    val canPut = canAct && selection.selected.isNotEmpty()
                    // 吸顶后盖在列表上，这一层自己铺底色，不能透。
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 20.dp, vertical = 4.dp)) {
                        LibraryFilterBar(controller, canAct && !selection.active, onRestore,
                            showRestore = false,
                            putCount = selection.selected.size, putEnabled = canPut,
                            onPut = {
                                onAddAllToWorkbench(selection.selected.values.map { Uri.parse(it.uri) })
                                selection.clear()
                            },
                            compact = scrolled)
                    }
                }
                if (controller.loading) item {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (controller.checkingAsset != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (controller.committingSource) R.string.photos_check_committing else R.string.photos_check_running),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = controller::cancelSourceCheck, enabled = !controller.committingSource,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.photos_check_stop)) }
                    }
                }
                if (controller.photos.isEmpty() && !controller.loading && controller.error == null) item {
                    EmptyLibrary(controller, enabled, onImport)
                }
                items(rows, key = ::libraryRowKey) { row ->
                    when (row) {
                        is LibraryRow.Day -> LibraryDayLine(
                            row = row, allPhotos = controller.photos, scope = LibraryDayCollapse.GALLERY,
                            selecting = selection.active,
                            isSelected = { it.assetId in selection.selected },
                            onSelectDay = { selectDay(selection, it) },
                        )
                        is LibraryRow.Photo -> {
                            val photo = row.photo
                            val label = stringResource(if (selection.active) R.string.photos_select_photo else R.string.photos_open, photo.name)
                            Row(Modifier.fillMaxWidth().dragSelectTarget(drag, photo.assetId),
                                verticalAlignment = Alignment.CenterVertically) {
                              Row(Modifier.weight(1f).clip(TheiaShapes.control)
                                .background(if (photo.assetId in selection.selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background)
                                .combinedClickable(enabled = canAct, role = if (selection.active) Role.Checkbox else Role.Button,
                                    onLongClick = { selection.begin(photo) },
                                    onClick = { if (selection.active) selection.toggle(photo) else controller.open(photo, onOpen) })
                                .semantics(mergeDescendants = true) {
                                    contentDescription = label
                                    if (selection.active) {
                                        selected = photo.assetId in selection.selected
                                        toggleableState = ToggleableState(photo.assetId in selection.selected)
                                    }
                                }
                                // 上下各 6dp：行高由右侧那三行控件决定（86dp），不再被文字撑高。
                                .padding(vertical = if (selection.active) 8.dp else 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                // 多选态名字列自带 weight(1f)，间距照旧 8dp；浏览态没有任何占位控件，
                                // 靠 SpaceBetween 把「缩略图靠左、星级/色标/相册靠右」撑出来。
                                horizontalArrangement = if (selection.active) Arrangement.spacedBy(8.dp) else Arrangement.SpaceBetween) {
                                if (selection.active) Checkbox(checked = photo.assetId in selection.selected, onCheckedChange = null,
                                    modifier = Modifier.size(48.dp))
                                GalleryThumb(controller, photo, verified = photo.sourceSha256 != null)
                                if (selection.active) {
                                    // 只有勾选态才摆照片名 + 只读星色：这时候右侧没有打星打色那一列，地方是空的。
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(photo.name, style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        PhotoMarks(photo.rating, photo.label, photo.flagged)
                                    }
                                }
                                // 浏览态不摆名字、「继续显影」和只读星色，一行就是缩略图 + 可点的星级/色标/相册。
                                // 原来那个文字列在 360dp 宽的机器上被挤成 0 宽、照片名一字一行竖排，
                                // 行高从 86dp 撑到 145dp（434px），就是「图片显示框过高」的根因；
                                // 名字改走 contentDescription，原片校验标贴在缩略图角上。
                                if (!selection.active) InlineOrganizer(photo, controller, canAct)
                              }
                              if (!selection.active) GalleryRowMenu(photo, controller, enabled, canAct,
                                  onRemove = { selection.begin(photo); selection.requestRemoval() },
                                  onVersions = { prepareVersions(); controller.versions.open(photo) },
                                  onOrganize = { controller.organization.open(photo) },
                                  onCheck = { checkTarget = photo },
                                  onRelink = {
                                      controller.prepareRelink(photo)
                                      // RAW providers use both image/* and vendor application/* MIME types.
                                      // Byte verification, rather than a MIME guess, authorizes relocation.
                                      sourcePicker.launch(arrayOf("*/*"))
                                  })
                            }
                            controller.sourceErrors[photo.assetId]?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(bottom = 12.dp))
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                if (controller.hasMore) item {
                    TextButton(onClick = controller::more, enabled = !controller.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.photos_more))
                    }
                }
            }
        }
        }
    }
    PhotoRemovalDialog(selection, canAct)
    PhotoDeleteDialog(selection, canAct, onOpenSettings = {
        // 跳到本应用的系统设置页：权限被永久拒绝后只能在这儿开。
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    })
    PhotoOrganizationSheets(controller.organization)
    EditVersionsSheet(controller.versions, enabled && !controller.loading, onOpen = { photo, version ->
        controller.open(photo) { _ -> controller.versions.close(); onVersionOpen(version.editUri) }
    }, inUse = versionInUse)
    checkTarget?.let { photo ->
        AlertDialog(onDismissRequest = { checkTarget = null },
            title = { Text(stringResource(R.string.photos_check_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(photo.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.photos_check_hint))
            } },
            confirmButton = { TextButton(onClick = { checkTarget = null; controller.checkSource(photo) }) {
                Text(stringResource(R.string.photos_check_begin))
            } },
            dismissButton = { TextButton(onClick = { checkTarget = null }) { Text(stringResource(R.string.photos_check_cancel)) } })
    }
    controller.error?.let { message ->
        AlertDialog(onDismissRequest = { controller.dismissError() },
            title = { Text("出错了") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { controller.dismissError() }) { Text("确定") } })
    }
    controller.sessionError?.let { message ->
        AlertDialog(onDismissRequest = { controller.dismissSessionError() },
            title = { Text("出错了") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { controller.dismissSessionError() }) { Text("确定") } })
    }
    if (controller.organization.target == null && !controller.organization.albumManager) controller.organization.error?.let { message ->
        AlertDialog(onDismissRequest = { controller.organization.dismissError() },
            title = { Text("出错了") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { controller.organization.dismissError() }) { Text("确定") } })
    }
}

/**
 * 整日勾选：这一天已经全选中就整日取消，否则把没选上的补齐（不动别的日子已有的勾选）。
 * 只在多选态被日期栏那个按钮调用，browse 态那个位置是折叠按钮。
 */
private fun selectDay(selection: PhotoSelectionController, group: List<SavedPhoto>) {
    if (group.isEmpty()) return
    val allIn = group.all { it.assetId in selection.selected }
    if (!selection.active) selection.begin()
    group.forEach { photo ->
        if (allIn) selection.toggle(photo)
        else if (photo.assetId !in selection.selected) selection.toggle(photo)
    }
}

/** 列表/宫格都要用的空态。 */
@Composable
private fun EmptyLibrary(controller: SavedPhotosController, enabled: Boolean, onImport: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.Image, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(if (controller.filter.active) R.string.library_no_results else R.string.photos_empty), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
        Text(stringResource(if (controller.filter.active) R.string.library_no_results_hint else R.string.photos_empty_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { if (controller.filter.active) controller.applyFilter(com.spektralab.android.core.model.PhotoLibraryFilter(sort = controller.filter.sort)) else onImport() },
            enabled = enabled && !controller.organization.pending, shape = TheiaShapes.control, modifier = Modifier.padding(top = 24.dp).heightIn(min = 48.dp)) {
            Text(stringResource(if (controller.filter.active) R.string.library_filter_clear else R.string.photos_import))
        }
    }
}

/**
 * 列表行左边那张小图：进视口就取，滚走就登记取消，两种显示形式共用。
 * 高度 84dp 是给浏览态那一列控件（星级/色标/相册 三行 = 86dp）配的，两边齐高，行里不留空白。
 * 「原片已校验」原来是一行文字，被挤在 0 宽的文字列里根本画不出来，现在贴在缩略图左下角。
 */
@Composable
private fun GalleryThumb(controller: SavedPhotosController, photo: SavedPhoto,
                         verified: Boolean = false,
                         size: androidx.compose.ui.unit.Dp = if (controller.selection.active) 72.dp else 92.dp,
                         height: androidx.compose.ui.unit.Dp = if (controller.selection.active) 76.dp else 84.dp) {
    DisposableEffect(photo.assetId, photo.uri) {
        controller.thumbnail(photo)
        onDispose { controller.cancelThumbnail(photo.assetId) }
    }
    Box(Modifier.size(size, height).clip(TheiaShapes.thumbnail).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center) {
        val bitmap = controller.thumbnails[photo.assetId]
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (verified) Text(stringResource(R.string.photos_source_verified),
            Modifier.align(Alignment.BottomStart).padding(3.dp)
                .background(Color.Black.copy(alpha = .62f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = Color.White)
    }
}

/** 列表行右侧那五项菜单，宫格不摆它（格子只有 107dp 宽），长按进多选后底栏给同样的动作。 */
@Composable
private fun GalleryRowMenu(photo: SavedPhoto, controller: SavedPhotosController, enabled: Boolean, canAct: Boolean,
                           onRemove: () -> Unit, onVersions: () -> Unit, onOrganize: () -> Unit,
                           onCheck: () -> Unit, onRelink: () -> Unit) {
    var menu by remember(photo.assetId) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled && !controller.loading && !controller.organization.pending) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.photos_source_actions, photo.name))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.photos_remove)) }, onClick = { menu = false; onRemove() })
            DropdownMenuItem(text = { Text(stringResource(R.string.versions_title)) }, onClick = { menu = false; onVersions() })
            DropdownMenuItem(text = { Text(stringResource(R.string.library_organize)) }, onClick = { menu = false; onOrganize() })
            DropdownMenuItem(text = { Text(stringResource(R.string.photos_check_source)) }, onClick = { menu = false; onCheck() })
            DropdownMenuItem(text = { Text(stringResource(R.string.photos_relink_source)) }, onClick = { menu = false; onRelink() })
        }
    }
}

/** 三列宫格：整块只有画面，格子按缩略图真实比例错落；勾选态才出现勾选框与绿描边。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StaggeredGridBranch(controller: SavedPhotosController, rows: List<LibraryRow>,
                                canAct: Boolean, enabled: Boolean, drag: DragSelectState,
                                onImport: () -> Unit,
                                onOpen: (Uri) -> Unit, onRestore: (SavedEditSession) -> Unit,
                                onAddAllToWorkbench: (List<Uri>) -> Unit) {
    val selection = controller.selection
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(GALLERY_GRID_COLUMNS),
        modifier = Modifier.fillMaxSize(),
        // 左右内缩 21dp、列缝 6dp，与首页宫格同一口径：1080 宽机器上单格净宽 320 物理像素，
        // 两处的格子大小完全对齐，切来切去不会跳。
        contentPadding = PaddingValues(start = 21.dp, end = 21.dp, top = 12.dp, bottom = 20.dp),
        verticalItemSpacing = 6.dp,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 筛选条与提示：宫格里跨一整行放，位置跟列表里那一块一致。
        if (!selection.active) item(span = StaggeredGridItemSpan.FullLine) {
            LibraryFilterBar(controller, canAct, onRestore)
        }
        if (!selection.active) item(span = StaggeredGridItemSpan.FullLine) {
            Text(stringResource(R.string.gallery_grid_hint), Modifier.padding(bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 多选态那行计数/放入，宫格里也照列表的样式给出来（宫格没有吸顶能力，就跟在第一行往下走）。
        if (selection.active) item(span = StaggeredGridItemSpan.FullLine) {
            val canPut = canAct && selection.selected.isNotEmpty()
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                LibraryFilterBar(controller, false, onRestore, showRestore = false,
                    putCount = selection.selected.size, putEnabled = canPut,
                    onPut = {
                        onAddAllToWorkbench(selection.selected.values.map { Uri.parse(it.uri) })
                        selection.clear()
                    })
            }
        }
        if (controller.loading) item(span = StaggeredGridItemSpan.FullLine) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (controller.photos.isEmpty() && !controller.loading && controller.error == null)
            item(span = StaggeredGridItemSpan.FullLine) { EmptyLibrary(controller, enabled, onImport) }
        items(rows, key = ::libraryRowKey, span = { row ->
            when (row) {
                is LibraryRow.Day -> StaggeredGridItemSpan.FullLine
                is LibraryRow.Photo -> StaggeredGridItemSpan.SingleLane
            }
        }) { row ->
            when (row) {
                is LibraryRow.Day -> LibraryDayLine(
                    row = row, allPhotos = controller.photos, scope = LibraryDayCollapse.GALLERY,
                    selecting = selection.active,
                    isSelected = { it.assetId in selection.selected },
                    onSelectDay = { selectDay(selection, it) },
                )
                is LibraryRow.Photo -> GalleryGridTile(controller, row.photo, canAct, drag,
                    onClick = {
                        if (selection.active) selection.toggle(row.photo)
                        else controller.open(row.photo, onOpen)
                    },
                    onLongClick = { selection.begin(row.photo) })
            }
        }
        if (controller.hasMore) item(span = StaggeredGridItemSpan.FullLine) {
            TextButton(onClick = controller::more, enabled = !controller.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.photos_more))
            }
        }
    }
}

/** 宫格中的一张：只有画面 + 勾选标记，没有文字、没有星级色标控件（164dp 宽的那组控件塞不进 107dp 的格子）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGridTile(controller: SavedPhotosController, photo: SavedPhoto, canAct: Boolean,
                            drag: DragSelectState, onClick: () -> Unit, onLongClick: () -> Unit) {
    val selection = controller.selection
    DisposableEffect(photo.assetId, photo.uri) {
        controller.thumbnail(photo)
        onDispose { controller.cancelThumbnail(photo.assetId) }
    }
    val bitmap = controller.thumbnails[photo.assetId]
    // 每格按小图的真实比例决定高度，形成错落；还没生成时先占 1:1。
    val ratio = if (bitmap != null && bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else 1f
    val picked = photo.assetId in selection.selected
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.45f, 2.4f))
            .dragSelectTarget(drag, photo.assetId)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (picked) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
            .combinedClickable(enabled = canAct, role = if (selection.active) Role.Checkbox else Role.Button,
                onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = photo.name; this.selected = picked },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Icon(Icons.Rounded.Image, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        // 勾选态才给勾选框；观片台那种「多选完再退出多选」的过程里画面不闪。
        if (selection.active) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp)
            .background(if (picked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = .45f), CircleShape),
            contentAlignment = Alignment.Center) {
            if (picked) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = Color.White)
        }
    }
}

