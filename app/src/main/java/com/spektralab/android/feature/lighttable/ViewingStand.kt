package com.spektralab.android.feature.lighttable

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.spektralab.android.ui.theme.TheiaShapes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale

/** Materials from the approved contact-sheet design; hue follows the app's theme green. */
internal object StandColors {
    val paper = Color(0xFFF5F7F2)
    val ink = Color(0xFF14241A)
    val muted = Color(0xFF55705E)
    val line = Color(0xFFCBD9CE)
    val brown = Color(0xFF2E9E52)
    val night = Color(0xFF161616)
    val film = Color(0xFF262626)
    val amber = Color(0xFF5CCB7E)
    val white = Color(0xFFF0F7F2)
    val soft = Color(0xFF9AB8A4)
}

internal data class LensTarget(val bitmap: Bitmap, val imageBounds: Rect, val clipBounds: Rect, val rotation: Float = 0f)

@Composable
internal fun ViewingStand(
    photos: List<ViewingPhoto>, importing: Boolean, importCompleted: Int, importTotal: Int,
    actionsEnabled: Boolean, onLoadThumbnail: (String) -> Unit, onLoadDetail: (String) -> Unit,
    onLoadWallDetails: suspend (List<String>) -> Unit,
    onImport: () -> Unit, onRemove: (String) -> Unit, onEdit: (String) -> Unit,
    onBack: () -> Unit, modifier: Modifier = Modifier,
    sharedCanvasState: FilmCanvasState? = null, backDescription: String = "返回暗房",
    onProjects: () -> Unit = {}, onExport: () -> Unit = {},
    onPhotoActions: ((String) -> Unit)? = null, onVisibleItems: (List<String>) -> Unit = {},
) {
    var viewerKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val canvasState = sharedCanvasState ?: rememberFilmCanvasState()
    val lightOn = canvasState.lightOn
    val wallBackground by animateColorAsState(if (lightOn) StandColors.paper else StandColors.night,
        tween(360, easing = FastOutSlowInEasing), label = "light-table")
    val lamp by androidx.compose.animation.core.animateFloatAsState(if (lightOn) 1f else 0f, tween(360), label = "light-output")
    val brightness = .30f + .70f * lamp
    val view = LocalView.current
    DisposableEffect(lightOn, viewerKey != null) {
        val window = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val oldBrightness = window?.attributes?.screenBrightness
        window?.attributes = window?.attributes?.apply { screenBrightness = if (lightOn) .9f else .2f }
        val oldStatus = controller?.isAppearanceLightStatusBars
        val oldNavigation = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = lightOn && viewerKey == null
        controller?.isAppearanceLightNavigationBars = lightOn && viewerKey == null
        onDispose {
            if (window != null && oldBrightness != null) window.attributes = window.attributes.apply { screenBrightness = oldBrightness }
            oldStatus?.let { controller?.isAppearanceLightStatusBars = it }
            oldNavigation?.let { controller?.isAppearanceLightNavigationBars = it }
        }
    }
    LaunchedEffect(photos.map { it.key }) {
        if (selectedKey !in photos.map { it.key }) selectedKey = photos.firstOrNull()?.key
        if (photos.isEmpty()) viewerKey = null
    }
    BackHandler(enabled = viewerKey != null) { viewerKey = null }
    fun removePhoto(key: String) {
        val index = photos.indexOfFirst { it.key == key }
        val replacement = photos.getOrNull(index + 1)?.key ?: photos.getOrNull(index - 1)?.key
        onRemove(key)
        if (selectedKey == key) selectedKey = replacement
        if (viewerKey == key) viewerKey = replacement
    }
    Box(modifier.fillMaxSize().background(if (viewerKey == null) wallBackground else StandColors.night)
        .statusBarsPadding().navigationBarsPadding()) {
        AnimatedContent(targetState = viewerKey != null && photos.isNotEmpty(), modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                (fadeIn(tween(300)) + scaleIn(tween(380, easing = FastOutSlowInEasing), initialScale = .97f))
                    .togetherWith(fadeOut(tween(160)) + scaleOut(tween(250), targetScale = 1.025f))
                    .using(SizeTransform(clip = false))
            }, label = "contact-sheet-viewer") { viewing ->
            if (viewing) {
                StandViewer(photos, viewerKey, brightness, lightOn, actionsEnabled && !importing,
                    canvasState::toggleLight, onLoadDetail,
                    { selectedKey = it; if (viewerKey != null) viewerKey = it },
                    { viewerKey = null }, ::removePhoto, onEdit)
            } else {
                ContactSheet(photos, selectedKey, canvasState, importing, importCompleted, importTotal,
                    actionsEnabled, lightOn, wallBackground, lamp,
                    canvasState::toggleLight, onLoadThumbnail,
                    { selectedKey = it; viewerKey = it }, onImport, onBack, onLoadWallDetails, backDescription,
                    onProjects, onExport, onPhotoActions, onVisibleItems)
            }
        }
    }
}

@Composable
private fun ContactSheet(
    photos: List<ViewingPhoto>, selectedKey: String?, canvasState: FilmCanvasState,
    importing: Boolean, importCompleted: Int, importTotal: Int, actionsEnabled: Boolean,
    lightOn: Boolean, background: Color, lamp: Float,
    onLightChange: () -> Unit, onLoadThumbnail: (String) -> Unit,
    onOpen: (String) -> Unit, onImport: () -> Unit, onBack: () -> Unit,
    onLoadWallDetails: suspend (List<String>) -> Unit,
    backDescription: String,
    onProjects: () -> Unit, onExport: () -> Unit,
    onPhotoActions: ((String) -> Unit)?, onVisibleItems: (List<String>) -> Unit,
) {
    val ink = if (lightOn) StandColors.ink else StandColors.white
    val muted = if (lightOn) StandColors.muted else StandColors.soft
    val accent = if (lightOn) StandColors.brown else StandColors.amber
    var gearOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(background)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, backDescription, tint = ink) }
            Text("观片台", Modifier.weight(1f).padding(start = 4.dp), color = ink, fontSize = 14.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1)
            TextButton(onClick = onLightChange,
                colors = ButtonDefaults.textButtonColors(contentColor = accent)) {
                Icon(if (lightOn) Icons.Rounded.Lightbulb else Icons.Outlined.Lightbulb,
                    if (lightOn) "关灯" else "开灯", Modifier.size(20.dp))
                Spacer(Modifier.width(4.dp)); Text(if (lightOn) "关灯" else "开灯")
            }
            Box {
                IconButton(onClick = { gearOpen = true }) {
                    Icon(Icons.Rounded.Settings, "观片台菜单", tint = StandColors.brown)
                }
                DropdownMenu(gearOpen, onDismissRequest = { gearOpen = false }) {
                    DropdownMenuItem(text = { Text("观片台项目") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                        onClick = { gearOpen = false; onProjects() })
                    DropdownMenuItem(text = { Text("导入照片") }, leadingIcon = { Icon(Icons.Rounded.AddPhotoAlternate, null) },
                        enabled = actionsEnabled && !importing,
                        onClick = { gearOpen = false; onImport() })
                    DropdownMenuItem(text = { Text("导出观片台") }, leadingIcon = { Icon(Icons.Rounded.FileDownload, null) },
                        onClick = { gearOpen = false; onExport() })
                }
            }
        }
        if (importing) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp)) {
                Text("正在载入照片 · $importCompleted / $importTotal", color = ink, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { if (importTotal > 0) importCompleted.toFloat() / importTotal else 0f },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = StandColors.brown,
                    trackColor = if (lightOn) StandColors.line else StandColors.film)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (photos.isEmpty()) EmptyContactSheet(importing, ink, muted, actionsEnabled, onImport, Modifier.align(Alignment.Center))
            else PhotoWallCanvas(photos, selectedKey, canvasState, lamp, false, onLoadThumbnail, onOpen,
                onLoadWallDetails, Modifier.fillMaxSize(), onActions = onPhotoActions, onVisible = onVisibleItems, enabled = actionsEnabled)
            Text("${photos.size} 张照片", Modifier.align(Alignment.BottomStart).padding(16.dp),
                color = muted, style = MaterialTheme.typography.labelMedium)
            if (canvasState.zoom !in 0.99f..1.01f) {
                Text("${(canvasState.zoom * 100).roundToInt()}%", Modifier.align(Alignment.BottomEnd).padding(16.dp),
                    color = muted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun EmptyContactSheet(importing: Boolean, ink: Color, muted: Color, enabled: Boolean,
    onImport: () -> Unit, modifier: Modifier) {
    Column(modifier.widthIn(max = 320.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(44.dp), tint = muted)
        Text(if (importing) "正在载入照片" else "把照片，放在光下", color = ink, style = MaterialTheme.typography.titleLarge)
        Text("保留照片原始比例，完整显示。\n双指缩放、拖动浏览，轻触照片查看。", color = muted,
            style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Button(onClick = onImport, enabled = enabled && !importing,
            colors = ButtonDefaults.buttonColors(containerColor = StandColors.brown, contentColor = StandColors.white)) {
            Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp)); Text("导入照片")
        }
    }
}

@Composable
private fun StandViewer(
    photos: List<ViewingPhoto>, initialKey: String?, brightness: Float, lightOn: Boolean,
    actionsEnabled: Boolean, onLightChange: () -> Unit,
    onLoadDetail: (String) -> Unit, onSelected: (String) -> Unit, onClose: () -> Unit,
    onRemove: (String) -> Unit, onEdit: (String) -> Unit,
) {
    val pager = rememberPagerState(initialPage = photos.indexOfFirst { it.key == initialKey }.coerceAtLeast(0), pageCount = { photos.size })
    val scope = rememberCoroutineScope()
    val thumbnails = rememberLazyListState()
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var menuOpen by remember { mutableStateOf(false) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var hasPlayed by rememberSaveable { mutableStateOf(false) }
    var playSeconds by rememberSaveable { mutableFloatStateOf(2f) }
    val currentPage = pager.currentPage.coerceIn(0, photos.lastIndex.coerceAtLeast(0))
    val photo = photos.getOrNull(currentPage) ?: return
    val currentPhotos by rememberUpdatedState(photos)
    val currentSelected by rememberUpdatedState(onSelected)
    val currentLoad by rememberUpdatedState(onLoadDetail)
    var activeKey by remember { mutableStateOf(photo.key) }
    LaunchedEffect(pager, photos.map { it.key }) {
        val retained = photos.indexOfFirst { it.key == activeKey }
        pager.scrollToPage(if (retained >= 0) retained else currentPage.coerceAtMost(photos.lastIndex))
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { index ->
            val settled = currentPhotos.getOrNull(index) ?: return@collect
            activeKey = settled.key; currentSelected(settled.key); zoom = 1f; pan = Offset.Zero
            currentPhotos.subList((index - 1).coerceAtLeast(0), (index + 2).coerceAtMost(currentPhotos.size)).forEach { currentLoad(it.key) }
            thumbnails.animateScrollToItem((index - 1).coerceAtLeast(0))
        }
    }
    BackHandler(enabled = zoom > 1.01f) { zoom = 1f; pan = Offset.Zero }
    fun navigate(index: Int) {
        zoom = 1f; pan = Offset.Zero
        scope.launch { pager.animateScrollToPage(index, animationSpec = tween(360, easing = FastOutSlowInEasing)) }
    }
    LaunchedEffect(playing, currentPage, playSeconds) {
        if (!playing) return@LaunchedEffect
        if (currentPage >= photos.lastIndex) { playing = false; return@LaunchedEffect }
        delay((playSeconds * 1000).toLong())
        if (playing && currentPage < photos.lastIndex) navigate(currentPage + 1)
    }
    Column(Modifier.fillMaxSize().background(StandColors.night)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "关闭沉浸式观片", tint = StandColors.white) }
            Text(number(currentPage + 1) + " / " + number(photos.size), Modifier.weight(1f).padding(horizontal = 8.dp),
                color = StandColors.soft, style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = onLightChange) { Icon(if (lightOn) Icons.Rounded.Lightbulb else Icons.Outlined.Lightbulb,
                if (lightOn) "关灯" else "开灯", tint = if (lightOn) StandColors.amber else StandColors.soft) }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.Settings, "设置", tint = StandColors.amber) }
                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("在暗房编辑") }, enabled = actionsEnabled,
                        onClick = { menuOpen = false; onEdit(photo.key) })
                    DropdownMenuItem(text = { Text("从观片台移除") }, enabled = actionsEnabled,
                        onClick = { menuOpen = false; onRemove(photo.key) })
                    HorizontalDivider()
                    DropdownMenuItem(onClick = {}, text = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("播放时间  ${String.format(Locale.ROOT, "%.1f", playSeconds)}s",
                                style = MaterialTheme.typography.labelLarge)
                            Slider(playSeconds, { playSeconds = it }, valueRange = 1f..5f, steps = 7,
                                colors = SliderDefaults.colors(thumbColor = StandColors.amber))
                        }
                    })
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            HorizontalPager(state = pager, key = { photos[it].key }, beyondViewportPageCount = 1,
                userScrollEnabled = zoom <= 1.01f, pageSpacing = 20.dp, modifier = Modifier.fillMaxSize()) { index ->
                val distance = abs((pager.currentPage - index) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                ViewerImage(photos[index], brightness, false,
                    if (index == pager.currentPage) zoom else 1f, if (index == pager.currentPage) pan else Offset.Zero,
                    { zoom = it }, { pan = it }, { if (playing) { playing = false; showInfo = true } else showInfo = !showInfo }, { onLoadDetail(photos[index].key) },
                    Modifier.fillMaxSize().graphicsLayer { scaleX = 1f - .035f * distance; scaleY = scaleX; alpha = 1f - .2f * distance })
            }
        }
        androidx.compose.animation.AnimatedVisibility(showInfo, enter = fadeIn(tween(220)), exit = fadeOut(tween(150))) {
            Column(Modifier.fillMaxWidth().background(StandColors.night)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(photo.name, color = StandColors.amber, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val lineMeta = listOf(
                    photo.sourceFormat.takeIf { it.isNotBlank() },
                    if (photo.sourceWidth > 0 && photo.sourceHeight > 0) "${photo.sourceWidth} × ${photo.sourceHeight}" else null,
                    photo.dateTaken.takeIf { it.isNotBlank() }
                ).filterNotNull()
                if (lineMeta.isNotEmpty()) Text(lineMeta.joinToString(" · "), color = StandColors.amber,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val lineParams = listOf(
                    photo.focalLength.takeIf { it.isNotBlank() },
                    photo.aperture.takeIf { it.isNotBlank() },
                    photo.exposure.takeIf { it.isNotBlank() },
                    photo.iso.takeIf { it.isNotBlank() }
                ).filterNotNull()
                if (lineParams.isNotEmpty()) Text(lineParams.joinToString(" · "), color = StandColors.amber,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (photo.cameraModel.isNotBlank()) Text(photo.cameraModel, color = StandColors.amber,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().height(48.dp).padding(vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
            androidx.compose.animation.AnimatedVisibility(!playing, enter = fadeIn(tween(200)), exit = fadeOut(tween(150))) {
                TextButton(onClick = { playing = true; hasPlayed = true; showInfo = false },
                    colors = ButtonDefaults.textButtonColors(contentColor = StandColors.amber)) {
                    Icon(if (hasPlayed) Icons.Rounded.Pause else Icons.Rounded.Videocam,
                        if (hasPlayed) "继续播放" else "放映机", Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp)); Text(if (hasPlayed) "暂停" else "播放")
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(showInfo, enter = fadeIn(tween(220)), exit = fadeOut(tween(150))) {
            LazyRow(state = thumbnails, modifier = Modifier.fillMaxWidth().height(74.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(photos, key = { _, item -> item.key }) { index, item ->
                    Column(Modifier.width(64.dp).clickable { navigate(index) }.semantics(mergeDescendants = true) {
                        contentDescription = "第 " + (index + 1) + " 幅作品"; selected = index == currentPage
                    }) {
                        val image = item.thumbnail
                        Box(Modifier.fillMaxWidth().height(44.dp).background(StandColors.film)
                            .then(if (index == currentPage) Modifier.border(1.5.dp, StandColors.amber, TheiaShapes.compact) else Modifier)) {
                            if (image != null && !image.isRecycled) Image(image.asImageBitmap(), null,
                                Modifier.fillMaxSize().graphicsLayer { alpha = if (index == currentPage) 1f else .55f }, contentScale = ContentScale.Crop)
                        }
                        Text(number(index + 1), color = if (index == currentPage) StandColors.amber else StandColors.soft, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerImage(photo: ViewingPhoto, brightness: Float, magnifierOn: Boolean, zoom: Float, pan: Offset,
    onZoom: (Float) -> Unit, onPan: (Offset) -> Unit, onTap: () -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var loupeBounds by remember { mutableStateOf(Rect.Zero) }
    val bitmap = photo.detail?.takeUnless { it.isRecycled }
    val currentZoom by rememberUpdatedState(zoom)
    val currentPan by rememberUpdatedState(pan)
    val animatedZoom by androidx.compose.animation.core.animateFloatAsState(zoom, tween(220), label = "viewer-zoom")
    val baseRect = bitmap?.let { imageRect(it, viewport, false) } ?: Rect.Zero
    val clamp by rememberUpdatedState<(Offset, Float) -> Offset>({ value, scale ->
        val x = max(0f, (baseRect.width * scale - viewport.width) / 2)
        val y = max(0f, (baseRect.height * scale - viewport.height) / 2)
        Offset(value.x.coerceIn(-x, x), value.y.coerceIn(-y, y))
    })
    Box(modifier.onGloballyPositioned { viewport = it.boundsInRoot() }.clipToBounds()
        .pointerInput(photo.key) { detectTapGestures(onTap = { position ->
            if(!loupeBounds.contains(position+viewport.topLeft))onTap()
        }, onDoubleTap = { position ->
            if(!loupeBounds.contains(position+viewport.topLeft)){
                onZoom(if (currentZoom > 1.01f) 1f else 2.2f); onPan(Offset.Zero)
            }
        }) }
        .pointerInput(photo.key) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed = false)
                if(loupeBounds.contains(down.position+viewport.topLeft))return@awaitEachGesture
                do {
                    val event = awaitPointerEvent()
                    if(event.changes.any{it.isConsumed})return@awaitEachGesture
                    if (event.changes.count { it.pressed } > 1 || currentZoom > 1.01f) {
                        val next = (currentZoom * event.calculateZoom()).coerceIn(1f, 4f)
                        onZoom(next); onPan(clamp(currentPan + event.calculatePan(), next))
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), "沉浸照片 " + photo.name, Modifier.fillMaxSize().graphicsLayer {
                scaleX = animatedZoom; scaleY = animatedZoom; translationX = pan.x; translationY = pan.y; alpha = brightness
            }, contentScale = ContentScale.Fit)
            if (magnifierOn) {
                val center = viewport.center + pan
                val scaled = Rect(center.x - baseRect.width * animatedZoom / 2, center.y - baseRect.height * animatedZoom / 2,
                    center.x + baseRect.width * animatedZoom / 2, center.y + baseRect.height * animatedZoom / 2)
                // Loupe offsets are relative to the viewport, not to its centred child alignment.
                Box(Modifier.matchParentSize()) {
                    PhotoLoupe(viewport, listOf(LensTarget(bitmap, scaled, viewport)), brightness, StandColors.night,
                        onBoundsChange={loupeBounds=it})
                }
            }
        } else if (photo.error != null) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.BrokenImage, null, Modifier.size(36.dp), tint = StandColors.soft)
                Text("无法读取照片", color = StandColors.white, style = MaterialTheme.typography.titleMedium)
                Text(photo.error, color = StandColors.soft, style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                TextButton(onClick = onRetry) { Text("重试读取照片", color = StandColors.amber) }
            }
        } else CircularProgressIndicator(color = StandColors.amber, modifier = Modifier.size(28.dp))
        if (zoom > 1.01f) TextButton(onClick = { onZoom(1f); onPan(Offset.Zero) }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Text("还原 " + (zoom * 100).roundToInt() + "%", color = StandColors.amber)
        }
    }
}

/** Spatial loupe: the pixel under its centre remains fixed at 2.5×. */
@Composable
internal fun PhotoLoupe(viewport: Rect, targets: List<LensTarget>, brightness: Float, background: Color,
    onBoundsChange: (Rect)->Unit = {}) {
    val latestBoundsChange by rememberUpdatedState(onBoundsChange)
    DisposableEffect(Unit){onDispose{latestBoundsChange(Rect.Zero)}}
    val diameter = with(LocalDensity.current) { 128.dp.toPx() }
    val radius = diameter / 2
    var centre by remember { mutableStateOf<Offset?>(null) }
    fun clamp(value: Offset): Offset = Offset(
        value.x.coerceIn(min(radius, viewport.width / 2), max(radius, viewport.width - radius)),
        value.y.coerceIn(min(radius, viewport.height / 2), max(radius, viewport.height - radius)))
    val initial = targets.firstOrNull()?.clipBounds?.center?.minus(viewport.topLeft) ?: Offset(viewport.width / 2, viewport.height / 2)
    val point = clamp(centre ?: initial)
    val rootPoint = point + viewport.topLeft
    val target = targets.lastOrNull { candidate ->
        val bounds = candidate.imageBounds
        candidate.clipBounds.contains(rootPoint) && WallFrame("", bounds, candidate.rotation).contains(rootPoint)
    }
    Box(Modifier.offset { IntOffset((point.x - radius).roundToInt(), (point.y - radius).roundToInt()) }
        .onGloballyPositioned { latestBoundsChange(it.boundsInRoot()) }
        .size(128.dp).shadow(12.dp, CircleShape).clip(CircleShape).background(background).border(3.dp, StandColors.amber, CircleShape)
        .semantics { contentDescription = "拖动放大镜"; stateDescription = "2.5 倍放大" }
        .pointerInput(viewport.size) {
            detectDragGestures(onDragStart = { if (centre == null) centre = point }) { change, amount ->
                change.consume(); centre = clamp((centre ?: point) + amount)
            }
        }) {
        Canvas(Modifier.fillMaxSize()) {
            if (target != null && !target.bitmap.isRecycled) {
                val rect = target.imageBounds
                val canvas = drawContext.canvas.nativeCanvas
                val saved = canvas.save()
                canvas.translate(size.width / 2, size.height / 2)
                canvas.scale(2.5f, 2.5f)
                canvas.translate(-rootPoint.x, -rootPoint.y)
                canvas.rotate(target.rotation, rect.center.x, rect.center.y)
                canvas.drawBitmap(target.bitmap, null, android.graphics.RectF(rect.left, rect.top, rect.right, rect.bottom),
                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                canvas.restoreToCount(saved)
                drawRect(Color.Black.copy(alpha = 1 - brightness))
            }
        }
        Text("2.5×", color = StandColors.white, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 10.dp).background(StandColors.night.copy(alpha = .8f), TheiaShapes.badge).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

private fun imageRect(bitmap: Bitmap, frame: Rect, crop: Boolean): Rect {
    val horizontal = frame.width / bitmap.width.coerceAtLeast(1); val vertical = frame.height / bitmap.height.coerceAtLeast(1)
    val scale = if (crop) max(horizontal, vertical) else min(horizontal, vertical)
    val width = bitmap.width * scale; val height = bitmap.height * scale
    return Rect(frame.center.x - width / 2, frame.center.y - height / 2, frame.center.x + width / 2, frame.center.y + height / 2)
}
private fun number(index: Int): String = index.toString().padStart(2, '0')
