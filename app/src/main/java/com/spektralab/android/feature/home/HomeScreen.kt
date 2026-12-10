package com.spektralab.android.feature.home

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.basicMarquee
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.spektralab.android.R
import com.spektralab.android.core.model.PhotoLibraryFilter
import com.spektralab.android.data.library.SavedPhoto
import com.spektralab.android.data.tether.CameraLinkEntry
import com.spektralab.android.feature.editor.EditorViewModel
import com.spektralab.android.feature.editor.ui.EditToolsSheet
import com.spektralab.android.feature.editor.ui.ParamHelpScreen
import com.spektralab.android.feature.smartdevelop.SmartDevelopSheet
import com.spektralab.android.ui.components.DarkroomChrome
import com.spektralab.android.ui.components.captureDay
import com.spektralab.android.ui.components.captureReadouts
import com.spektralab.android.ui.components.rememberSourcePhotoInfo
import com.spektralab.android.ui.components.UiPrefs
import com.spektralab.android.ui.components.LibraryDayLine
import com.spektralab.android.ui.components.LibraryDayCollapse
import com.spektralab.android.ui.components.LibraryRow
import com.spektralab.android.ui.components.dragMultiSelect
import com.spektralab.android.ui.components.dragSelectContainer
import com.spektralab.android.ui.components.dragSelectTarget
import com.spektralab.android.ui.components.libraryRowKey
import com.spektralab.android.ui.components.libraryRows
import com.spektralab.android.ui.components.rememberDragSelectState
import com.spektralab.android.ui.theme.TheiaShapes

/**
 * 首页（第五轮版式，参照手机版 Lightroom 图库）。
 *
 *  - 顶栏只剩标题 + 齿轮（中断的任务 / 设置 / 关于 / 参数说明，与编辑页齿轮同一层级）；副标题栏已删。
 *  - 中间一整块显示区，从顶栏下面一直铺到底栏上边缘，两种形式（齿轮设置「首页」那一节切换）：
 *    当前照片的预览框（照片只在上半部分居中显示，参数条压在预览框下部、悬浮按钮正上方，
 *    30% 黑底白字），或图库照片的宫格瀑布流（列数取 UiPrefs.homeGridColumns，2 或 3 列）。
 *  - 瀑布流长按勾选；勾选后底栏三格缓慢换成两格「上次工作台 / 加入工作台」。
 *  - 右下悬浮一列（左边缘对齐）：已选数量、智能配方（带所选配方全名与状态）、导入 / 拍摄胶囊，半透明主题绿底白字，按下谁谁翻成白底绿字。
 *
 * 图库与观片台由 [HomeShell] 以左右滑入的面板承载。
 */
@Composable
internal fun HomeScreen(
    vm: EditorViewModel,
    onImportPhotos: () -> Unit,
    onAddPhotos: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenCameraLink: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenViewingStand: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenSavedPhotos: () -> Unit = {},
    onOpenTasks: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    activePanel: String? = null,
) {
    var moreExpanded by remember { mutableStateOf(false) }
    var cameraMenuExpanded by remember { mutableStateOf(false) }
    var smartVisible by rememberSaveable { mutableStateOf(false) }
    var recipesVisible by rememberSaveable { mutableStateOf(false) }
    var helpVisible by rememberSaveable { mutableStateOf(false) }
    // 瀑布流里的长按勾选集合（存 assetId）。
    var picked by rememberSaveable { mutableStateOf(setOf<String>()) }
    // 预览框形式里没有勾选入口，切换显示形式时把勾选丢掉，免得底栏停在两格「幽灵勾选」态。
    LaunchedEffect(UiPrefs.homeShowLibraryGrid) { picked = emptySet() }
    // 勾选态下按返回键或手势返回，先取消勾选，不退出首页；与点「已选 N 张」那行是同一个出口。
    // 参数说明页开着时，返回先关它（它是整块覆盖层，以前没人接返回，一按就直接退出 App）。
    // 两种情况不抢返回：左右抽屉面板开着（该先收面板）、智能配方与配方两张弹层开着
    // （ModalBottomSheet 自己管返回）。
    BackHandler(
        enabled = (picked.isNotEmpty() || helpVisible) && activePanel == null &&
            !smartVisible && !recipesVisible
    ) {
        if (helpVisible) helpVisible = false else picked = emptySet()
    }
    val preview = vm.rendered ?: vm.sourceBitmap
    val busy = vm.busy || vm.isExporting || vm.isBatchExporting

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 8.dp)) {
                    Text("SpeklabCam", Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary)
                    // 齿轮菜单与编辑页齿轮同一层级：中断的任务 / 参数说明 / 设置 / 关于。
                    Box(Modifier.align(Alignment.CenterEnd)) {
                      Row(verticalAlignment = Alignment.CenterVertically) {
                        // 相机配链接口：左边一个链环图标，点开是品牌列表（目前只有尼康可用）。
                        Box {
                            IconButton(onClick = { cameraMenuExpanded = true }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Rounded.Link, "连接相机", modifier = Modifier.size(20.dp))
                            }
                            DropdownMenu(expanded = cameraMenuExpanded,
                                onDismissRequest = { cameraMenuExpanded = false }) {
                                // 自动冲印：开关置顶；开启后回传照片自动显影并按导出规则出片。
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("自动冲印")
                                            Text(
                                                if (vm.autoModeEnabled)
                                                    "已开启 · 拍完自动显影导出"
                                                else "开启后相机只管拍，其余自动完成",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        Switch(
                                            checked = vm.autoModeEnabled,
                                            onCheckedChange = { vm.toggleAutoMode(it) },
                                        )
                                    },
                                    onClick = { /* 开关单独接管切换，避免行点击与 Switch 双触发 */ },
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), thickness = .5.dp)
                                // 界面一律不出现厂商名（品牌名不写进对外包），只用字母代号区分档位；
                                // 可用项直接进联机页，其余标「正在开发」且不可点。
                                DropdownMenuItem(text = { Text("连接 N 相机") },
                                    onClick = {
                                        cameraMenuExpanded = false
                                        CameraLinkEntry.open(CameraLinkEntry.Brand.NIKON)
                                        onOpenCameraLink()
                                    })
                                // C 档走 USB 联机（协议 + 厂商指令），界面按机身自报能力渲染，仍在开发验证阶段。
                                DropdownMenuItem(text = { Text("连接 C 相机") },
                                    onClick = {
                                        cameraMenuExpanded = false
                                        CameraLinkEntry.open(CameraLinkEntry.Brand.CANON)
                                        onOpenCameraLink()
                                    })
                                // S 档：索尼双通道已接入，与 N/C 一样可点进入。
                                DropdownMenuItem(text = { Text("连接 S 相机") },
                                    onClick = {
                                        cameraMenuExpanded = false
                                        CameraLinkEntry.open(CameraLinkEntry.Brand.SONY)
                                        onOpenCameraLink()
                                    })
                                CameraBrandItem("连接 F 相机（正在开发）", false)
                                CameraBrandItem("连接 P 相机（正在开发）", false)
                            }
                        }
                        IconButton(onClick = { moreExpanded = true }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Settings, "更多操作", modifier = Modifier.size(20.dp))
                        }
                      }
                        DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                            DropdownMenuItem(text = { Text("中断的任务") },
                                onClick = { moreExpanded = false; onOpenTasks() })
                            DropdownMenuItem(text = { Text("参数说明") },
                                onClick = { moreExpanded = false; helpVisible = true })
                            DropdownMenuItem(text = { Text("设置") },
                                onClick = { moreExpanded = false; onOpenSettings() })
                            DropdownMenuItem(text = { Text("关于") },
                                onClick = { moreExpanded = false; onOpenAbout() })
                        }
                    }
                }
            }
        },
        bottomBar = {
            HomeBottomBar(
                enabled = !busy,
                pickedCount = picked.size,
                activePanel = activePanel,
                onLibrary = onOpenSavedPhotos,
                onEditor = onOpenEditor,
                onStand = onOpenViewingStand,
                onRestoreLast = {
                    val uris = pickedUris(vm, picked)
                    // 直接读已加载好的历史工作台：restoreSession 走异步，没有会话时回调根本不发，
                    // 老写法会把勾选清空又什么都不做。这里改成有会话就回工作台，
                    // 没会话就退一步把勾选的照片开成工作台，两条路都只在真的做了事时才清勾选。
                    val session = vm.savedPhotos.savedSession
                    if (session != null && session.photos.isNotEmpty()) {
                        picked = emptySet()
                        vm.restoreWorkbench(session)
                        if (uris.isNotEmpty()) vm.addPhotos(uris, openSelected = true)
                        onOpenEditor()
                    } else if (uris.isNotEmpty()) {
                        picked = emptySet()
                        uris.forEach(vm::persistReadPermission)
                        vm.importPhotos(uris, addToSession = true)
                        onOpenEditor()
                    }
                },
                onAddToWorkbench = {
                    val uris = pickedUris(vm, picked)
                    if (uris.isNotEmpty()) {
                        picked = emptySet()
                        uris.forEach(vm::persistReadPermission)
                        vm.importPhotos(uris, addToSession = true)
                        onOpenEditor()
                    }
                },
            )
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            // 显示区整块到底：预览框或瀑布流。
            Box(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                if (UiPrefs.homeShowLibraryGrid) {
                    HomeLibraryWaterfall(vm, picked, onToggle = { id ->
                        picked = if (picked.contains(id)) picked - id else picked + id
                    }, onSelect = { id -> picked = picked + id }, onOpen = { uri ->
                        if (!busy && !vm.requestLibraryOpen(uri)) onOpenEditor()
                    })
                } else {
                    HomePreviewPane(vm, preview, busy, onOpenEditor, onOpenCamera)
                }
            }
            // 悬浮区：智能配方靠左、导入 · 拍摄靠右，同一行；勾选时「已选xx张」在它上面居中。
            HomeFloatingCluster(
                vm = vm,
                enabled = !busy,
                pickedCount = picked.size,
                onClearPicked = { picked = emptySet() },
                onSmart = { smartVisible = true },
                onImport = onImportPhotos,
                onCamera = onOpenCamera,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }

        if (smartVisible) SmartDevelopSheet(vm, onDismiss = { smartVisible = false },
            onOpenRecipes = { smartVisible = false; recipesVisible = true })
        if (recipesVisible) EditToolsSheet(vm, presets = true, onDismiss = { recipesVisible = false })
    }

    // 参数说明是整块独立覆盖层：挂在 Scaffold 之外，盖住首页顶栏与底栏，口径与编辑页一致。
    if (helpVisible) {
        ParamHelpScreen(onBack = { helpVisible = false },
            modifier = Modifier.fillMaxSize().zIndex(5f))
    }
    }
}

/** 勾选集合（assetId）换算成 Uri 列表，保持图库里的顺序。 */
private fun pickedUris(vm: EditorViewModel, picked: Set<String>): List<Uri> =
    vm.savedPhotos.photos.filter { picked.contains(it.assetId) }.map { Uri.parse(it.uri) }

/**
 * 首页底栏：平时三格「图库 / Speklab / 观片」（上图标下文字）；
 * 一旦瀑布流里有长按勾选的照片，整行缓慢淡出，换成两格「上次工作台 / 加入工作台」。
 */
@Composable
private fun HomeBottomBar(
    enabled: Boolean,
    pickedCount: Int,
    activePanel: String?,
    onLibrary: () -> Unit,
    onEditor: () -> Unit,
    onStand: () -> Unit,
    onRestoreLast: () -> Unit,
    onAddToWorkbench: () -> Unit,
) {
    val navigationHeight = 64.dp + 24.dp * (LocalDensity.current.fontScale - 1f).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f), thickness = .5.dp)
        AnimatedContent(
            targetState = pickedCount > 0,
            transitionSpec = {
                // 「缓慢弹出」：淡入 + 轻微上移 420ms，淡出 240ms。
                (fadeIn(tween(420, easing = FastOutSlowInEasing)) +
                    slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it / 3 }) togetherWith
                    fadeOut(tween(240))
            },
            label = "home-bottom-bar-mode",
            modifier = Modifier.fillMaxWidth().height(navigationHeight).background(DarkroomChrome.navigation),
        ) { selecting ->
            Row(Modifier.fillMaxSize()) {
                if (selecting) {
                    HomeActionBarItem(Modifier.weight(1f), "上次工作台",
                        R.drawable.ic_spk_tab_restore, enabled, onRestoreLast)
                    HomeActionBarItem(Modifier.weight(1f), "加入工作台",
                        R.drawable.ic_spk_tab_addwork, enabled, onAddToWorkbench)
                } else {
                    HomeBarItem(Modifier.weight(1f), "图库", R.drawable.ic_spk_tab_gallery, enabled,
                        lit = activePanel == "library", onClick = onLibrary)
                    // 中间这颗就是应用本体：图标直接用 app 图标，尺寸与左右一致。
                    HomeAppItem(Modifier.weight(1f), "Speklab", enabled, onEditor)
                    HomeBarItem(Modifier.weight(1f), "观片", R.drawable.ic_spk_menu_enlarger, enabled,
                        lit = activePanel == "stand", onClick = onStand)
                }
            }
        }
    }
}

/** 三格平时的样式：上图标下文字，面板开着的那格点亮成主题绿。 */
@Composable
private fun HomeBarItem(
    modifier: Modifier,
    label: String,
    icon: Int,
    enabled: Boolean,
    lit: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(48.dp, 28.dp)
            .background(if (lit) DarkroomChrome.selected else Color.Transparent, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Text(label, color = tint, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** 中间那格用 app 图标本体（不上色），放大一号以与左右两格线条图标视觉等重。 */
@Composable
private fun HomeAppItem(modifier: Modifier, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(48.dp, 28.dp), contentAlignment = Alignment.Center) {
            // app 图标四周自带留白，画得比线条图标大一号才跟左右两格视觉等重。
            Image(painterResource(R.drawable.ic_launcher_foreground), label, Modifier.size(28.dp))
        }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 勾选态的两格：图标 + 文字，主题绿字，按下有深绿底。 */
@Composable
private fun HomeActionBarItem(
    modifier: Modifier,
    label: String,
    icon: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        modifier.fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(if (pressed) DarkroomChrome.selected else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled,
                role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(48.dp, 28.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp))
        }
        Text(label, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, lineHeight = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 悬浮区两行：
 *  1. 勾选时上面一行居中出现「已选xx张」，点它清空勾选，与下面那行隔 16dp，不会误触；
 *  2. 下面一行同一水平线：智能配方（带所选配方全名与状态说明）贴屏幕左边，导入 | 拍摄胶囊贴右边。
 * 同一套形态：半透明主题绿底、白色图标文字；按下谁，谁翻成白底 + 主题绿。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HomeFloatingCluster(
    vm: EditorViewModel,
    enabled: Boolean,
    pickedCount: Int,
    onClearPicked: () -> Unit,
    onSmart: () -> Unit,
    onImport: () -> Unit,
    onCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val green = MaterialTheme.colorScheme.primary
    val lutMode = UiPrefs.isLutMode
    val lutName = vm.luts.items.firstOrNull { it.id == vm.selectedLutId }?.name
        ?: vm.luts.items.firstOrNull { it.id == vm.params.lutId }?.name
        ?: ""
    val (chipTitle, chipName, recipeState) = when {
        lutMode -> Triple(
            "LUT 滤镜",
            lutName.ifBlank { "未选择" },
            if (lutName.isBlank()) "未选择，可导入 .cube" else "已套用到接下来的照片"
        )
        else -> {
            val r = vm.smartRecipe?.name ?: vm.smartStyle.title
            val state = when {
                vm.smartImportRunning -> "准备 ${vm.smartImportCompleted}/${vm.smartImportTotal} 张照片"
                vm.smartAutoEnabled -> "自动分析配光与调色"
                // 三个分支都控制在 9 字上下（≈95dp），否则 126dp 文字区放不下要被截断。
                else -> "已关闭，可手动应用"
            }
            Triple("智能配方", r, state)
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (pickedCount > 0) {
            Surface(shape = TheiaShapes.badge, color = green.copy(alpha = .55f), contentColor = Color.White,
                tonalElevation = 0.dp, shadowElevation = 3.dp) {
                Row(Modifier.clip(TheiaShapes.badge)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClearPicked)
                    .semantics { contentDescription = "取消选择" }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("已选${pickedCount}张，点击取消", color = Color.White, fontSize = 12.sp,
                        lineHeight = 15.sp, maxLines = 1)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            // 两颗胶囊的宽度都是「内容 + 左右各 14dp」算出来的死宽，不随文字变：
            // 智能配方框 = 14 + 21(调色板) + 8 + 124(文字区) + 14 = 181dp；导入|拍摄簇 = 14+23+14 +1+ 14+23+14 = 103dp。
            // 上一版把智能配方框锁在 215dp（文字区 158dp），那是照旧小字「导入后逐张分析，自动选片与调色」（15 字 ≈ 155dp）量的；
            // 小字缩到 9 字（≈94dp）以后，第一行「智能配方 · 电影浓郁」实测只有 117dp，右边空出 41dp，看着很不协调。
            // 现在文字区 124dp：内置四档（自然耐看 / 电影浓郁 / 轻柔复古 / 我的配方）都能整行显示完，左右留白都是 14dp；
            // 自定义长名超过 124dp 时才封顶，第一行走跑马灯，右侧导入|拍摄簇照旧不受挤压。
            Surface(modifier = Modifier.width(RecipeChipWidth),
                shape = RoundedCornerShape(30.dp), color = green.copy(alpha = .72f),
                contentColor = Color.White, tonalElevation = 0.dp, shadowElevation = 4.dp) {
                HomeClusterHalf(enabled = enabled, green = green, height = null, onClick = onSmart,
                    description = "$chipTitle $chipName") { pressed ->
                    val fg = if (pressed) green else Color.White
                    Icon(Icons.Rounded.Palette, null, Modifier.size(21.dp), tint = fg)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.width(RecipeTextWidth), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // 配方名全称可能超过框体：超出的部分循环滚动显示（不超出就不动）。
                        Text("$chipTitle · $chipName", fontSize = 12.sp, lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                            overflow = TextOverflow.Clip, color = fg,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                        Text(recipeState, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (pressed) green.copy(alpha = .85f) else Color.White.copy(alpha = .85f))
                    }
                }
            }
            // requiredWidth：空间不够时也让导入|拍摄簇保持原宽，收缩的是左边那颗。
            Surface(modifier = Modifier.requiredWidth(QuickActionWidth),
                shape = RoundedCornerShape(30.dp), color = green.copy(alpha = .72f),
                contentColor = Color.White, tonalElevation = 0.dp, shadowElevation = 4.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HomeFabHalf(Icons.Rounded.AddPhotoAlternate, "导入照片", enabled, green, onImport)
                    Box(Modifier.width(1.dp).height(28.dp).background(Color.White.copy(alpha = .55f)))
                    HomeFabHalf(Icons.Rounded.CameraAlt, "打开系统相机拍摄", enabled, green, onCamera)
                }
            }
        }
    }
}

/**
 * 首页悬浮簇的固定宽度（真机 1080×2374、密度 3.0，屏宽 360dp，左右页边距各 14dp 实测得出）。
 * 智能配方框 181dp = 14 + 21(调色板) + 8 + 124(文字区) + 14；文字区 124dp 是按
 * 「智能配方 · 电影浓郁」实测 117dp 留 7dp 余量定的，内置四档名字都能整行显示。
 * 导入|拍摄簇 103dp = 14+23+14 + 1(分隔线) + 14+23+14，两颗都是死宽，配方名再长也挤不到它。
 */
private val RecipeChipWidth = 181.dp
private val RecipeTextWidth = 124.dp
private val QuickActionWidth = 103.dp

/** 悬浮簇里可按下的一块：按下翻白底，松开回半透明主题绿。 */
@Composable
private fun HomeClusterHalf(enabled: Boolean, green: Color, onClick: () -> Unit, description: String,
                            height: Dp? = 52.dp,
                            content: @Composable (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        Modifier.then(if (height == null) Modifier else Modifier.height(height))
            .clip(RoundedCornerShape(30.dp))
            .background(if (pressed) Color.White.copy(alpha = .92f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled,
                role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 14.dp, vertical = if (height == null) 9.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content(pressed) }
}

@Composable
private fun HomeFabHalf(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String,
                        enabled: Boolean, green: Color, onClick: () -> Unit) {
    HomeClusterHalf(enabled = enabled, green = green, onClick = onClick, description = description) { pressed ->
        Icon(icon, null, Modifier.size(23.dp),
            tint = if (pressed) green else Color.White.copy(alpha = if (enabled) 1f else .55f))
    }
}

/**
 * 预览框形式：照片只在显示区的上半部分按比例居中（横版竖版都不会被压住），
 * 参数条压在预览框下部（30% 黑底白字），下面再留出一段正好给悬浮按钮那一行。
 */
@Composable
private fun HomePreviewPane(
    vm: EditorViewModel,
    preview: Bitmap?,
    busy: Boolean,
    onOpenEditor: () -> Unit,
    onOpenCamera: () -> Unit,
) {
    if (vm.hasPhoto && preview != null) {
        val identity = rememberSourcePhotoInfo(vm.currentUri,
            vm.photoInfo.firstOrNull { it.first == "文件名" }?.second, vm.currentIsRaw)
        val film = vm.films.firstOrNull { it.id == vm.params.filmId }?.name ?: "胶片"
        val paper = vm.papers.firstOrNull { it.id == vm.params.paperId }?.name ?: "相纸"
        Box(
            Modifier.fillMaxSize()
                .clip(TheiaShapes.panel)
                .background(Color.Black)
                .clickable(role = Role.Button, onClick = onOpenEditor),
        ) {
            Column(Modifier.fillMaxSize()) {
                // 上半部分：照片按自身比例居中，横版竖版都完整可见。
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(bitmap = preview.asImageBitmap(), contentDescription = "继续显影",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                }
            // 参数条：压在预览框下部，位置就是悬浮按钮上面那一格。
            Column(
                Modifier.fillMaxWidth()
                    .background(Color.Black.copy(alpha = .3f))
                    .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 6.dp)
                    .semantics { contentDescription = "首页照片参数" },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("$film / $paper", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall,
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(identity.detail, style = MaterialTheme.typography.labelSmall, color = Color.White)
                    Spacer(Modifier.weight(1f))
                    val dimensions = vm.photoInfo.firstOrNull { it.first == "原始尺寸" }?.second
                        ?: "预览 ${preview.width} × ${preview.height}"
                    Text(dimensions, style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
                val readouts = captureReadouts(vm.photoInfo) + listOfNotNull(captureDay(vm.photoInfo))
                if (readouts.isNotEmpty()) Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    readouts.forEach { value ->
                        Text(value, style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
                // 悬浮那一簇 52dp + 上下间距，正好空出来不压参数。
                Spacer(Modifier.height(74.dp))
            }
        }
    } else {
        // 预览框形式但编辑页还没载入照片（刚打开 App）：别空着一句「打开系统相机拍摄」，
        // 工作台里有活就该把当前那张摆上来。
        HomeSessionPane(vm, busy, onOpenEditor, onOpenCamera)
    }
}

/** 首页预览框在冷启动时的样子：读工作台存档「当前那张」的画面——渲染过的取效果图缓存，
 *  没渲染过的解一张原片；点一下＝恢复工作台并进编辑页。
 *  确实没有存档（或画面读不出来）才退回原来的相机引导。 */
@Composable
private fun HomeSessionPane(
    vm: EditorViewModel,
    busy: Boolean,
    onOpenEditor: () -> Unit,
    onOpenCamera: () -> Unit,
) {
    var shot by remember { mutableStateOf<Bitmap?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        shot = vm.sessionPreview()
        loaded = true
    }
    val bitmap = shot
    if (loaded && bitmap == null) {
        Surface(
            modifier = Modifier.fillMaxSize().clickable(enabled = !busy, onClick = onOpenCamera),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = TheiaShapes.control,
        ) {
            Column(Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.CameraAlt, null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp))
                Spacer(Modifier.size(14.dp))
                Text("打开系统相机拍摄", style = MaterialTheme.typography.titleMedium)
                Text("拍完回到这里，新照片按当前配方直接冲印。", Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else if (bitmap != null) {
        Box(
            Modifier.fillMaxSize()
                .clip(TheiaShapes.panel)
                .background(Color.Black)
                .clickable(role = Role.Button, enabled = !busy) {
                    vm.savedPhotos.restoreSession { session ->
                        vm.restoreWorkbench(session)
                        onOpenEditor()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(bitmap = bitmap.asImageBitmap(), contentDescription = "继续显影",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            Text("工作台当前照片 · 点开继续显影",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 86.dp)
                    .background(Color.Black.copy(alpha = .45f), TheiaShapes.badge)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp),
                strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * 瀑布流形式：图库照片按设定列数（2 或 3 列）错落铺开（每格保持原片比例，参照 Lightroom），只显示缩略图本身。
 * 单击进编辑页，长按进入勾选，按住再拖动就连着选（拖过的每一格自动进集合，列表不会跟着滚）。
 * 勾选态下返回键与手势返回先清空勾选。「按日期排列」时每天前头插一条日期分隔，跨整行。
 */
@Composable
private fun HomeLibraryWaterfall(
    vm: EditorViewModel,
    picked: Set<String>,
    onToggle: (String) -> Unit,
    onSelect: (String) -> Unit,
    onOpen: (Uri) -> Unit,
) {
    val controller = vm.savedPhotos
    val state = rememberLazyStaggeredGridState()
    val drag = rememberDragSelectState()
    val rows = libraryRows(controller.photos, controller.filter.sort.byDate,
        LibraryDayCollapse.collapsed(LibraryDayCollapse.HOME))
    LaunchedEffect(Unit) {
        // 只看整个图库：把图库页可能留下的筛选条件清掉；排列方式是用户自己选的，留着不动。
        if (controller.filter.active) controller.applyFilter(PhotoLibraryFilter(sort = controller.filter.sort))
        controller.refresh()
    }
    // 日期折叠不跨次保留：离开这一屏就清空，下次进首页宫格所有日期段都是全铺开的。
    DisposableEffect(Unit) { onDispose { LibraryDayCollapse.reset(LibraryDayCollapse.HOME) } }
    val atEnd by remember(state) {
        derivedStateOf {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()
            last != null && last.index >= state.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(atEnd) { if (atEnd) controller.more() }

    if (controller.photos.isEmpty() && !controller.loading) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Icon(Icons.Rounded.Image, null, Modifier.size(34.dp),
                tint = MaterialTheme.colorScheme.primary)
            Text("图库里还没有照片", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall)
            Text("先用右下角胶囊按钮导入，或去「图库」里整理。", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    Box(Modifier.fillMaxSize()
        .dragSelectContainer(drag)
        .dragMultiSelect(drag, enabled = !controller.loading && !controller.selection.pending, onEnter = onSelect)) {
        if (drag.dragging) Text("拖动中：经过的照片会被选中",
            Modifier.align(Alignment.TopCenter).padding(top = 2.dp)
                .background(Color.Black.copy(alpha = .55f), RoundedCornerShape(11.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = Color.White)
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(UiPrefs.homeGridColumns),
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(top = 2.dp, bottom = 74.dp),
            verticalItemSpacing = 6.dp,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(rows, key = ::libraryRowKey, span = { row ->
                when (row) {
                    is LibraryRow.Day -> StaggeredGridItemSpan.FullLine
                    is LibraryRow.Photo -> StaggeredGridItemSpan.SingleLane
                }
            }) { row ->
                when (row) {
                    is LibraryRow.Day -> LibraryDayLine(
                        row = row, allPhotos = controller.photos, scope = LibraryDayCollapse.HOME,
                        selecting = picked.isNotEmpty(),
                        isSelected = { picked.contains(it.assetId) },
                        onSelectDay = { group ->
                            // 本日已经全选中就整日取消，否则把没选上的补齐（别的日子的勾选不动）。
                            val allIn = group.isNotEmpty() && group.all { picked.contains(it.assetId) }
                            group.forEach { photo ->
                                if (allIn) { if (picked.contains(photo.assetId)) onToggle(photo.assetId) }
                                else if (!picked.contains(photo.assetId)) onSelect(photo.assetId)
                            }
                        },
                    )
                    is LibraryRow.Photo -> {
                        val photo = row.photo
                        DisposableEffect(photo.assetId, photo.uri) {
                            controller.thumbnail(photo)
                            onDispose { controller.cancelThumbnail(photo.assetId) }
                        }
                        HomeWaterfallTile(photo, controller.thumbnails[photo.assetId], picked.contains(photo.assetId),
                            modifier = Modifier.dragSelectTarget(drag, photo.assetId),
                            onClick = { if (picked.isEmpty()) onOpen(Uri.parse(photo.uri)) else onToggle(photo.assetId) },
                            onLongClick = { onToggle(photo.assetId) })
                    }
                }
            }
            if (controller.loading) item {
                Box(Modifier.fillMaxWidth().heightIn(min = 96.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HomeWaterfallTile(photo: SavedPhoto, bitmap: Bitmap?, selected: Boolean,
                              modifier: Modifier = Modifier,
                              onClick: () -> Unit, onLongClick: () -> Unit) {
    // 每格按缩略图的真实比例决定高度，形成错落；还没解码出来时先占 1:1。
    val ratio = if (bitmap != null && bitmap.height > 0) {
        bitmap.width.toFloat() / bitmap.height.toFloat()
    } else 1f
    Box(
        modifier.fillMaxWidth()
            .aspectRatio(ratio.coerceIn(0.45f, 2.4f))
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                  else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .semantics { contentDescription = photo.name; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        } else {
            Icon(Icons.Rounded.Image, null, Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) {
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = Color.White)
            }
        }
    }
}

/** 相机品牌菜单项：未开发的品牌灰掉、点不动。 */
@Composable
private fun CameraBrandItem(label: String, enabled: Boolean) {
    DropdownMenuItem(
        text = { Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)) },
        onClick = {},
        enabled = enabled,
    )
}
