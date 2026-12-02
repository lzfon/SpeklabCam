package com.spektralab.android.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektralab.android.FilmFilter
import com.spektralab.android.R
import com.spektralab.android.engine.Stock
import com.spektralab.android.engine.StockCatalog
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.feature.editor.ui.PhotoCanvas
import com.spektralab.android.ui.theme.TheiaShapes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*

/** Photo-first workspace: one live preview and a compact horizontal filter strip. */
@Composable
internal fun FilmStockScreen(vm: EditorViewModel, onBack: () -> Unit, startWithPaper: Boolean = false) {
    var paperTab by rememberSaveable { mutableStateOf(startWithPaper) }
    var filter by rememberSaveable { mutableStateOf(FilmFilter.All) }
    var comparing by rememberSaveable(vm.currentUri) { mutableStateOf(false) }
    val enabled = !vm.busy && !vm.isExporting && !vm.isBatchExporting
    val papers = vm.papers.filter { StockCatalog.canPrint(vm.params.filmId, it.id) }
    val films = remember(vm.films, filter) {
        vm.films.filter { stock ->
            when (filter) {
                FilmFilter.All -> true
                FilmFilter.Negative -> stock.type != "positive" && !stock.monochrome && !stock.isCinema()
                FilmFilter.Positive -> stock.type == "positive" && !stock.monochrome
                FilmFilter.Monochrome -> stock.monochrome
                FilmFilter.Cinema -> stock.isCinema()
            }
        }.sortedBy { filmDisplayOrder.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回暗房",
                tint = MaterialTheme.colorScheme.onBackground) }
            Text("胶片与相纸", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onBackground)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val sidePanel = maxWidth >= 700.dp && maxWidth > maxHeight
            if (sidePanel) {
                Row(Modifier.fillMaxSize()) {
                    StockPhotoPreview(vm, comparing, { comparing = it }, Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(340.dp).fillMaxHeight().clip(TheiaShapes.panel)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .verticalScroll(rememberScrollState())) {
                        StockFilterPanel(vm, paperTab, { paperTab = it }, filter, { filter = it }, films, papers, enabled, onBack)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    StockPhotoPreview(vm, comparing, { comparing = it }, Modifier.weight(1f).fillMaxWidth())
                    StockFilterPanel(vm, paperTab, { paperTab = it }, filter, { filter = it }, films, papers, enabled, onBack)
                }
            }
        }
    }
}

@Composable
private fun StockPhotoPreview(vm: EditorViewModel, comparing: Boolean, onCompare: (Boolean) -> Unit, modifier: Modifier) {
    val source = vm.sourceBitmap
    val rendered = vm.rendered
    val canCompare = source != null && rendered != null && vm.hasPhoto
    val previewLabel = stringResource(R.string.stock_photo_preview)
    // 预览窗口直接复用编辑页那一只 PhotoCanvas：显示与功能完全一致
    // ——按住画面看原图、双指缩放、左上角直方图、前后分割对比都在同一套逻辑里。
    Box(modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { contentDescription = previewLabel }) {
        PhotoCanvas(
            vm = vm,
            comparing = comparing,
            onImport = {},
            modifier = Modifier.fillMaxSize(),
            zoomable = true,
        )
        // 与编辑页那颗一致：不带底色，直接叠在画面上。
        IconToggleButton(checked = comparing, onCheckedChange = onCompare, enabled = canCompare,
            modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
            Icon(painterResource(R.drawable.ic_darkroom_columns_2), stringResource(
                if (comparing) R.string.stock_close_comparison else R.string.stock_compare),
                tint = if (comparing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun StockFilterPanel(vm: EditorViewModel, paperTab: Boolean, onPaperTab: (Boolean) -> Unit,
    filter: FilmFilter, onFilter: (FilmFilter) -> Unit, films: List<Stock>, papers: List<Stock>, enabled: Boolean,
    onDone: () -> Unit = {}) {
    val stocks = if (paperTab) papers else films
    // 相纸 tab 前面挂三格「不打印」模式；它们不是材料，选中的是开关状态而不是纸名。
    val modeCardId = when {
        !paperTab -> null
        vm.params.filmOff -> "mode:direct"
        vm.params.paperMode == "digital_inversion" -> "mode:digital_inversion"
        vm.params.paperMode == "no_paper_scan" -> "mode:no_paper_scan"
        else -> null
    }
    val selectedId = if (paperTab) (modeCardId ?: vm.params.paperId) else vm.params.filmId
    val selected = (if (paperTab) vm.papers else vm.films).firstOrNull { it.id == vm.params.paperId }
    val filmIsPositive = paperTab && StockCatalog.isPositive(vm.params.filmId)
    val modeHint = when (modeCardId) {
        "mode:digital_inversion" -> "数字反转：不套相纸，按目标相纸读负片、逐波长减掉片基橙罩后反转成正片"
        "mode:no_paper_scan" -> "不套相纸：跳过放大机与相纸，只按这卷自己的扫描特性出图（负片会保留负像）"
        "mode:direct" -> "原片直通：胶片与相纸都不套，直接显示数字原片，原设置原样保留"
        else -> null
    }
    val filmState = rememberLazyListState()
    val paperState = rememberLazyListState()
    val state = if (paperTab) paperState else filmState
    // Keep the active emulsion visible on entry, after filtering and after a paper auto-pair.
    LaunchedEffect(paperTab, filter, selectedId, stocks.map { it.id }) {
        if (modeCardId != null) return@LaunchedEffect  // 选中的是模式格，本来就在列表最前面
        val index = stocks.indexOfFirst { it.id == selectedId }
        val target = stocks.getOrNull(index.coerceAtLeast(0))
        if (target != null && state.layoutInfo.visibleItemsInfo.none { it.key == target.id }) {
            state.animateScrollToItem(index.coerceAtLeast(0))
        }
    }
    Column(Modifier.fillMaxWidth().clip(TheiaShapes.sheet).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(bottom = 8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f), thickness = .5.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(false to "胶片库", true to "相纸").forEach { (paper, label) ->
                Column(Modifier.heightIn(min = 48.dp).clip(TheiaShapes.control).selectable(selected = paperTab == paper, role = Role.Tab,
                    onClick = { onPaperTab(paper) }).padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(label, fontSize = 13.sp, fontWeight = if (paperTab == paper) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (paperTab == paper) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.weight(1f))
            Text(if (paperTab) "3 种不打印 · ${papers.size} 款相纸" else "${films.size} 款胶片",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!paperTab) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).selectableGroup().semantics { contentDescription = "胶片分类" }) {
            FilmFilter.entries.forEach { option ->
                Box(Modifier.heightIn(min = 48.dp).clip(TheiaShapes.control).selectable(selected = filter == option, role = Role.Tab,
                    onClick = { onFilter(option) }).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(option.label, fontSize = 11.sp,
                        color = if (filter == option) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (stocks.isEmpty()) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("正在载入材料…", style = MaterialTheme.typography.bodySmall)
        } else {
            LazyRow(state = state, modifier = Modifier.fillMaxWidth().selectableGroup()
                .semantics { contentDescription = if (paperTab) "相纸列表" else "胶片列表" },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (paperTab) {
                    // 三格排在真实相纸前面：数字反转对正片无意义（正片没有橙罩也不需要反转），置灰不给选
                    item(key = "mode:digital_inversion") {
                        PaperModeItem("数字反转", Icons.Rounded.SwapVert, modeCardId == "mode:digital_inversion",
                            enabled && !filmIsPositive) { vm.selectPaperMode("digital_inversion") }
                    }
                    item(key = "mode:no_paper_scan") {
                        PaperModeItem("不套相纸", Icons.Rounded.PhotoLibrary, modeCardId == "mode:no_paper_scan",
                            enabled) { vm.selectPaperMode("no_paper_scan") }
                    }
                    item(key = "mode:direct") {
                        PaperModeItem("原片直通", Icons.Rounded.Image, modeCardId == "mode:direct",
                            enabled) { vm.selectPaperMode("direct") }
                    }
                }
                items(stocks, key = { it.id }) { stock ->
                    StockFilterItem(stock, stock.id == selectedId, enabled) {
                        if (paperTab) vm.selectPaper(stock.id) else vm.selectFilm(stock.id)
                    }
                }
            }
        }
        Text(modeHint ?: selected?.name ?: "选择材料", Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StockFilterItem(stock: Stock, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val width = 76.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
    val shape = TheiaShapes.thumbnail
    Column(Modifier.width(width).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = stock.name },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().height(88.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)) {
            StockArtwork(stock.id, Modifier.fillMaxSize())
            if (selected) Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.BottomEnd).padding(3.dp).size(13.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Text(stock.stripLabel(), fontSize = 10.sp, lineHeight = 14.sp, minLines = 2, maxLines = 2,
            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 「不打印」模式格：与材料卡同宽同高、同一套选中边框与勾角标，
 * 只是图形用图标（引擎资源里没有这三种模式的插画，留白会像加载失败）。
 */
@Composable
private fun PaperModeItem(label: String, glyph: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val width = 76.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
    val shape = TheiaShapes.thumbnail
    Column(Modifier.width(width).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().height(88.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
            .then(if (selected) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
            contentAlignment = Alignment.Center) {
            Icon(glyph, null, Modifier.size(26.dp),
                tint = if (!enabled) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .38f)
                    else if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (selected) Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.BottomEnd).padding(3.dp).size(13.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Text(label, fontSize = 10.sp, lineHeight = 14.sp, minLines = 2, maxLines = 2,
            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Stock.stripLabel(): String = name.removePrefix("Kodak Professional ").removePrefix("Kodak ")
    .removePrefix("Fujifilm ").removePrefix("Ilford ").replace("Professional ", "")
    .replace("Neopan 100 Acros II", "Acros II 100").replace("(Push 1)", "+1").replace("(Push 2)", "+2")

private fun Stock.isCinema() = id.startsWith("kodak_vision3_") || id == "kodak_verita_200d" || id == "cinestill_800t"

private val filmDisplayOrder = listOf(
    "kodak_portra_400", "kodak_gold_200", "fujifilm_pro_400h", "kodak_ektar_100",
    "kodak_portra_160", "kodak_portra_800", "kodak_ultramax_400", "fujifilm_c200", "fujifilm_xtra_400",
    "kodak_portra_800_push1", "kodak_portra_800_push2", "kodak_ektachrome_100", "fujifilm_provia_100f",
    "fujifilm_velvia_100", "kodak_kodachrome_64", "ilford_hp5_plus_400", "kodak_tri_x_400",
    "kodak_tmax_100", "fujifilm_neopan_acros_100_ii", "kodak_vision3_50d", "kodak_vision3_200t",
    "kodak_vision3_250d", "kodak_vision3_500t", "cinestill_800t", "kodak_verita_200d",
)
