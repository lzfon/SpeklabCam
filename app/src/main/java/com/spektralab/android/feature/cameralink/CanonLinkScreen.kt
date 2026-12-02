package com.spektralab.android.feature.cameralink

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.tether.CanonTether
import kotlin.math.roundToInt

private val CanonGreen = Color(0xFF3ED598)
private val CanonMuted = Color(0xFF9A9A9A)

/** 底部四页，名称与 N 档完全一致，避免同一个 App 里两套叫法。 */
private enum class CanonTab(val label: String) {
    Connect("连拍导出"),
    Control("取景拍摄"),
    Gallery("相机图库"),
    Settings("设置"),
}

/** 连接方式：与 N 档一样在设置页里选，这里多一条无线（CCAPI）。 */
private enum class CanonLinkKind(val label: String, val hint: String) {
    Usb("USB 有线", "数据线直连，机身 USB 模式选 PTP/图像传输"),
    Wifi("Wi-Fi 无线", "手机连上相机自己的 Wi-Fi，并在相机里开启「相机控制 API」"),
}

/**
 * C 档联机页。
 *
 * 版式与 N 档同一套：顶部返回条 + 底部四页导航，卡片间距只由外层 spacedBy(12.dp) 决定，
 * 卡内不再塞 Spacer；计数行 13sp 且只有数字上主题绿。
 * 分工按实际用途走：连拍导出只做连接与遥控拍摄，取景页只管取景拍摄，
 * 图库页读机身存储卡，其余参数与连接方式全部收进设置页。
 *
 * 界面上不出现厂商名：机身名来自设备自报，其余文案一律写「机身」。
 */
@Composable
internal fun CanonLinkScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val stage by CanonTether.stage.collectAsState()
    val connected by CanonTether.connected.collectAsState()
    val cameraLabel by CanonTether.cameraLabel.collectAsState()
    val features by CanonTether.features.collectAsState()
    val controls by CanonTether.controls.collectAsState()
    val advertised by CanonTether.advertised.collectAsState()
    val health by CanonTether.health.collectAsState()
    val log by CanonTether.log.collectAsState()
    val transfer by CanonTether.transfer.collectAsState()
    val savedTotal by CanonTether.savedTotal.collectAsState()
    val shotsTaken by CanonTether.shotsTaken.collectAsState()
    val busy by CanonTether.busy.collectAsState()
    val liveViewOn by CanonTether.liveViewActive.collectAsState()
    val frame by CanonTether.liveViewBitmap.collectAsState()
    val fps by CanonTether.frameRate.collectAsState()
    val files by CanonTether.files.collectAsState()
    val loadingFiles by CanonTether.loadingFiles.collectAsState()
    val sortNewestFirst by CanonTether.sortNewestFirst.collectAsState()
    val downloadedIds by CanonTether.downloadedIds.collectAsState()
    val bulbOn by CanonTether.bulbActive.collectAsState()
    val channel by CanonTether.channel.collectAsState()
    var auto by rememberSaveable { mutableStateOf(CanonTether.autoTransfer) }
    var withRaw by rememberSaveable { mutableStateOf(CanonTether.withRaw) }

    var tab by rememberSaveable { mutableStateOf(CanonTab.Connect.name) }
    var kind by rememberSaveable { mutableStateOf(CanonLinkKind.Usb.name) }
    var host by rememberSaveable { mutableStateOf(CanonTether.lastHost) }
    var port by rememberSaveable { mutableStateOf(CanonTether.lastPort.toString()) }
    var candidates by remember { mutableStateOf<List<CanonTether.UsbCandidate>>(emptyList()) }
    var pickedDevice by remember { mutableStateOf<UsbDevice?>(null) }
    var touched by remember { mutableStateOf(false) }

    val currentTab = CanonTab.valueOf(tab)
    val currentKind = CanonLinkKind.valueOf(kind)

    LaunchedEffect(Unit) {
        if (!touched) {
            candidates = CanonTether.scan(context)
            pickedDevice = candidates.firstOrNull { it.isCanon }?.device ?: pickedDevice
            touched = true
        }
    }

    val onLink: () -> Unit = {
        if (connected) {
            CanonTether.disconnect()
        } else if (currentKind == CanonLinkKind.Usb) {
            CanonTether.connectUsb(context)
        } else {
            CanonTether.connectWifi(context, host, port.toIntOrNull() ?: 8080)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", Modifier.size(22.dp))
                    }
                    Text(
                        "连接你的相机",
                        Modifier.padding(start = 4.dp),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Box(Modifier.weight(1f))
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(if (connected) CanonGreen else Color(0xFFE05252)),
                    )
                    Text(
                        if (connected) "在线" else "离线",
                        Modifier.padding(start = 6.dp, end = 12.dp), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        bottomBar = { CanonNavigationBar(currentTab) { tab = it.name } },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (currentTab) {
                CanonTab.Connect -> ConnectPane(
                    connected = connected,
                    busy = busy,
                    stage = stage,
                    cameraLabel = cameraLabel,
                    channel = channel,
                    shots = shotsTaken,
                    savedTotal = savedTotal,
                    transfer = transfer,
                    cells = panelCellsOf(controls),
                    candidates = candidates,
                    pickedDevice = pickedDevice,
                    onPickDevice = { device ->
                        pickedDevice = device
                        if (device != null && currentKind == CanonLinkKind.Usb) onLink()
                    },
                    onRescan = { candidates = CanonTether.scan(context) },
                    onLink = onLink,
                    onCapture = { CanonTether.capture() },
                    onHalfPress = { CanonTether.halfPress() },
                    onAutoFocus = { CanonTether.autoFocus() },
                    bulbOn = bulbOn,
                    onBulb = { if (bulbOn) CanonTether.stopBulb() else CanonTether.startBulb() },
                    onPickCell = { control, option -> CanonTether.setOption(control, option) },
                )
                CanonTab.Control -> ControlPane(
                    connected = connected,
                    busy = busy,
                    liveViewOn = liveViewOn,
                    frame = frame,
                    fps = fps,
                    shots = shotsTaken,
                    savedTotal = savedTotal,
                    cells = panelCellsOf(controls),
                    onToggleLive = { CanonTether.toggleLiveView() },
                    onCapture = { CanonTether.capture() },
                    onTap = { nx, ny, mode ->
                        if (mode == TapMode.FOCUS) CanonTether.tapFocus(nx, ny) else CanonTether.clickWhiteBalance(nx, ny)
                    },
                    onDrive = { near -> CanonTether.driveLens(near) },
                    onPickCell = { control, option -> CanonTether.setOption(control, option) },
                    lvZoomControl = controls.firstOrNull { it.id == "c:lvzoom" },
                    onLvZoom = { option ->
                        controls.firstOrNull { it.id == "c:lvzoom" }?.let { CanonTether.setOption(it, option) }
                    },
                )
                CanonTab.Gallery -> GalleryPane(
                    connected = connected,
                    busy = busy,
                    loading = loadingFiles,
                    files = files,
                    downloaded = downloadedIds,
                    sortNewestFirst = sortNewestFirst,
                    onToggleSort = { CanonTether.toggleSort() },
                    onLoad = { CanonTether.refreshFiles() },
                    onPull = { chosen -> CanonTether.pullFiles(chosen) },
                    onPreview = { CanonTether.requestPreview(it) },
                    onDelete = { CanonTether.deleteFile(it) },
                )
                CanonTab.Settings -> SettingsPane(
                    connected = connected,
                    busy = busy,
                    kind = currentKind,
                    onKind = {
                        kind = it.name
                        if (it == CanonLinkKind.Wifi) CanonTether.lastHost = host
                    },
                    host = host,
                    onHost = { host = it },
                    port = port,
                    onPort = { port = it },
                    onLink = onLink,
                    auto = auto,
                    onAuto = {
                        auto = it
                        CanonTether.autoTransfer = it
                    },
                    withRaw = withRaw,
                    onWithRaw = {
                        withRaw = it
                        CanonTether.withRaw = it
                    },
                    features = features,
                    controls = controls,
                    advertised = advertised,
                    health = health,
                    onRefreshControls = { CanonTether.refreshControls() },
                    onRefreshHealth = { CanonTether.refreshHealth() },
                    onPick = { control, option -> CanonTether.setOption(control, option) },
                    onText = { control, text -> CanonTether.setTextValue(control, text) },
                    onInspect = { CanonTether.inspect(it) },
                    onSyncClock = { CanonTether.syncClock() },
                    onSensorCleaning = { CanonTether.sensorCleaning() },
                    onToggleMovie = { CanonTether.toggleMovie() },
                    log = log,
                )
            }
        }
    }
}

/**
 * 面板固定四格（与 N 档同一口径）：曝光模式只读在最前，光圈 / 快门 / 感光度可调。
 * 佳能的参数面比这宽得多，全量在设置页；这里只留最常用的四项快捷，
 * 机身没自报的项显示「—」且点不开，绝不硬发。
 */
private fun panelCellsOf(controls: List<CanonTether.Control>): List<CanonTether.Control?> {
    fun byTitle(vararg titles: String): CanonTether.Control? =
        controls.firstOrNull { it.title in titles }
    return listOf(
        byTitle("曝光模式"),
        byTitle("光圈", "光圈（标准码）"),
        byTitle("快门速度", "快门（标准码）"),
        byTitle("感光度", "感光度（标准码）"),
    )
}

// ---- 连拍导出：只做连接与遥控拍摄 ------------------------------------------------

@Composable
private fun ConnectPane(
    connected: Boolean,
    busy: Boolean,
    stage: String,
    cameraLabel: String,
    channel: CanonTether.Channel,
    shots: Int,
    savedTotal: Int,
    transfer: String,
    cells: List<CanonTether.Control?>,
    candidates: List<CanonTether.UsbCandidate>,
    pickedDevice: UsbDevice?,
    onPickDevice: (UsbDevice?) -> Unit,
    onRescan: () -> Unit,
    onLink: () -> Unit,
    onCapture: () -> Unit,
    onHalfPress: () -> Unit,
    onAutoFocus: () -> Unit,
    bulbOn: Boolean,
    onBulb: () -> Unit,
    onPickCell: (CanonTether.Control, CanonTether.Option) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            SectionCard {
                Text("连接状态", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                // 未连接时只给一句话，具体原因进联机日志看，与 N 档同一口径。
                Text(
                    if (!connected) {
                        if (busy) "正在连接相机…" else "未连接"
                    } else {
                        "${cameraLabel.ifBlank { "机身" }} · ${if (channel == CanonTether.Channel.USB) "USB 有线" else "Wi-Fi 无线"}"
                    },
                    fontSize = 13.sp,
                    color = if (connected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (connected && transfer.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(transfer, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            CountLine(shots = shots, savedTotal = savedTotal, hold = false, held = 0)

            CellSection(cells = cells, connected = connected, onPickCell = onPickCell)

            if (!connected && candidates.isNotEmpty()) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("USB 上的设备", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onRescan) { Text("重新扫描", fontSize = 13.sp) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "选中一台后点下面「连接」；非本档设备连上也不会有联机功能，只用来排查线。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 15.sp,
                    )
                    candidates.forEach { candidate ->
                        DeviceRow(
                            candidate = candidate,
                            picked = pickedDevice?.deviceId == candidate.device.deviceId,
                            onSelect = { onPickDevice(candidate.device) },
                        )
                    }
                }
            }

            if (connected) {
                SectionCard {
                    Text("遥控", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "半按只合对焦动作；B 门要机身在 M/B 门档，中途别拔线或断 Wi-Fi。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 15.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("半按对焦", !busy, onClick = onHalfPress)
                        SmallButton("AF-ON", !busy, onClick = onAutoFocus)
                        SmallButton(if (bulbOn) "B门结束" else "B门开始", !busy, accent = bulbOn, onClick = onBulb)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        CanonBottomBar(
            connected = connected,
            busy = busy,
            showLink = true,
            onLink = onLink,
            onCapture = onCapture,
        )
    }
}

/**
 * 底部按钮条：与 N 档的 LinkBottomBar 同一比例（连接窄 0.5、拍摄宽 1），
 * 取景页只留拍摄，跟连拍导出页共用一套控件。
 */
@Composable
private fun CanonBottomBar(
    connected: Boolean,
    busy: Boolean,
    showLink: Boolean,
    onLink: () -> Unit,
    onCapture: () -> Unit,
) {
    BottomActionBar {
        if (showLink) {
            ActionButton(
                text = when {
                    connected -> "断开"
                    busy -> "连接中"
                    else -> "连接"
                },
                enabled = !busy,
                accent = false,
                onClick = onLink,
                icon = {
                    Icon(
                        if (connected) Icons.Rounded.LinkOff else Icons.Rounded.Link,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.weight(0.5f),
            )
        }
        ActionButton(
            text = "拍摄",
            enabled = connected && !busy,
            accent = true,
            onClick = onCapture,
            icon = { Icon(Icons.Rounded.CameraAlt, null, Modifier.size(18.dp)) },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 四格快捷面板：曝光模式（只读、最前、主题绿）+ 光圈 / 快门 / 感光度。
 * 机身没自报的那一格显示「—」且点不开；档位来自机身自报清单，不猜码值。
 */
@Composable
private fun CellSection(
    cells: List<CanonTether.Control?>,
    connected: Boolean,
    onPickCell: (CanonTether.Control, CanonTether.Option) -> Unit,
) {
    val titles = listOf("曝光模式", "光圈", "快门", "感光度")
    var picked by remember { mutableStateOf<CanonTether.Control?>(null) }
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            titles.forEachIndexed { index, title ->
                if (index > 0) {
                    Box(
                        Modifier.width(1.dp).height(34.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                    )
                }
                val control = cells.getOrNull(index)
                val editable = index > 0 && control != null && control.writable && control.values.isNotEmpty() && connected
                Column(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = editable) { control?.let { picked = it } }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (control == null || !connected) "—" else control.current.ifBlank { "—" },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 88.dp),
                        color = when {
                            control == null || !connected -> MaterialTheme.colorScheme.onSurfaceVariant
                            index == 0 || !control.writable -> CanonGreen
                            editable -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
    picked?.let { control ->
        OptionDialog(
            control = control,
            onDismiss = { picked = null },
            onPick = { option ->
                onPickCell(control, option)
                picked = null
            },
        )
    }
}

// ---- 取景拍摄：只管取景与快门 ------------------------------------------------------

@Composable
private fun ControlPane(
    connected: Boolean,
    busy: Boolean,
    liveViewOn: Boolean,
    frame: Bitmap?,
    fps: Double,
    shots: Int,
    savedTotal: Int,
    cells: List<CanonTether.Control?>,
    onToggleLive: () -> Unit,
    onCapture: () -> Unit,
    onTap: (Double, Double, TapMode) -> Unit,
    onDrive: (Boolean) -> Unit,
    onPickCell: (CanonTether.Control, CanonTether.Option) -> Unit,
    lvZoomControl: CanonTether.Control?,
    onLvZoom: (CanonTether.Option) -> Unit,
) {
    var tapMode by rememberSaveable { mutableStateOf(TapMode.FOCUS.name) }
    var zoomOpen by rememberSaveable { mutableStateOf(false) }
    var focusMark by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            kotlinx.coroutines.delay(1400)
            focusMark = null
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            // 取景框：与 N 档同一块 220dp 画面，开关做在画面右下角（不在标题行放按钮）。
            Box(
                Modifier.fillMaxWidth().height(220.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF101010))
                    .then(
                        if (liveViewOn) Modifier.pointerInput(focusMark ?: Unit) {
                            detectTapGestures { offset ->
                                if (!connected || !liveViewOn) return@detectTapGestures
                                val boxW = size.width.toFloat()
                                val boxH = size.height.toFloat()
                                if (boxW <= 0f || boxH <= 0f) return@detectTapGestures
                                focusMark = offset
                                onTap(
                                    (offset.x / boxW).coerceIn(0f, 1f).toDouble(),
                                    (offset.y / boxH).coerceIn(0f, 1f).toDouble(),
                                    TapMode.valueOf(tapMode),
                                )
                            }
                        } else Modifier
                    ),
            ) {
                val bitmap = frame
                if (liveViewOn && bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "取景画面",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                } else if (liveViewOn) {
                    Text(
                        "正在等第一帧…",
                        Modifier.align(Alignment.Center),
                        fontSize = 12.sp,
                        color = CanonMuted,
                    )
                } else {
                    Text(
                        "开取景后这里显示画面",
                        Modifier.align(Alignment.Center),
                        fontSize = 12.sp,
                        color = CanonMuted,
                    )
                }
                focusMark?.let { mark ->
                    Box(
                        Modifier
                            .offset { IntOffset((mark.x - 22f).roundToInt(), (mark.y - 22f).roundToInt()) }
                            .size(44.dp)
                            .border(1.5.dp, Color(0xFF7DFF9E), RoundedCornerShape(4.dp)),
                    )
                }
                if (liveViewOn && fps > 0.05) {
                    Text(
                        "%.1f 帧/秒".format(fps),
                        Modifier.align(Alignment.TopStart).padding(10.dp),
                        fontSize = 12.sp,
                        color = CanonGreen,
                    )
                }
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(10.dp)
                        .size(42.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33000000))
                        .clickable(enabled = connected && !busy, onClick = onToggleLive),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (liveViewOn) Icons.Rounded.VideocamOff else Icons.Rounded.Videocam,
                        contentDescription = "取景开关",
                        modifier = Modifier.size(20.dp),
                        tint = Color.White,
                    )
                }
            }

            CountLine(shots = shots, savedTotal = savedTotal, hold = false, held = 0)

            CellSection(cells = cells, connected = connected, onPickCell = onPickCell)

            SectionCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(TapMode.FOCUS to "点对焦", TapMode.WB to "点白平衡").forEach { (mode, label) ->
                        val picked = tapMode == mode.name
                        Box(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (picked) CanonGreen.copy(alpha = .16f) else Color(0xFF1C1C1C))
                                .clickable { tapMode = mode.name }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 12.sp, color = if (picked) CanonGreen else CanonMuted)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("对焦向近", connected && !busy, onClick = { onDrive(true) })
                    SmallButton("对焦向远", connected && !busy, onClick = { onDrive(false) })
                }
                Text(
                    "点画面即按上面的模式发一次指令；机身没自报详细取景几何（flipdetail）时会直接告诉你不能点。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 15.sp,
                )
                if (lvZoomControl != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SmallButton(
                            text = "取景放大倍率",
                            enabled = connected && !busy,
                            icon = {
                                Icon(
                                    if (zoomOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    null, Modifier.size(16.dp),
                                )
                            },
                            onClick = { zoomOpen = !zoomOpen },
                        )
                        Text(
                            lvZoomControl.current.ifBlank { "—" },
                            Modifier.padding(start = 8.dp),
                            fontSize = 12.sp,
                            color = CanonGreen,
                        )
                    }
                    if (zoomOpen) {
                        Text(
                            "这一组值来自机身自报，写下去后机身自己决定取景放大倍率。",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 15.sp,
                        )
                        lvZoomControl.values.forEach { option ->
                            Box(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .clickable { onLvZoom(option) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Text("${option.label} 倍", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        CanonBottomBar(
            connected = connected,
            busy = busy,
            showLink = false,
            onLink = {},
            onCapture = onCapture,
        )
    }
}

// ---- 相机图库：读机身存储卡 --------------------------------------------------------

@Composable
private fun GalleryPane(
    connected: Boolean,
    busy: Boolean,
    loading: Boolean,
    files: List<CanonTether.FileItem>,
    downloaded: Set<String>,
    sortNewestFirst: Boolean,
    onToggleSort: () -> Unit,
    onLoad: () -> Unit,
    onPull: (List<CanonTether.FileItem>) -> Unit,
    onPreview: (CanonTether.FileItem) -> Unit,
    onDelete: (CanonTether.FileItem) -> Unit,
) {
    // 勾选按文件 id 存，不存下标——排序或删除后下标会串位，选中状态跟着错。
    val selected = remember { mutableStateListOf<String>() }
    LaunchedEffect(files) {
        val alive = files.mapTo(HashSet()) { it.id }
        selected.retainAll { it in alive }
    }
    val selectable = remember(files) { files.filterNot { it.folder }.map { it.id } }
    val allOn = selectable.isNotEmpty() && selected.size == selectable.size
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("相机存储卡", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            // 三个动作与 N 档同排：排序/全选没内容时置灰但不藏起来，界面不会因读到没读到而跳版式。
            TextButton(onClick = onToggleSort, enabled = files.isNotEmpty()) {
                Text(if (sortNewestFirst) "新→旧" else "旧→新", fontSize = 13.sp)
            }
            TextButton(onClick = onLoad, enabled = connected && !busy && !loading) {
                if (loading) {
                    Text("读取中…", fontSize = 13.sp)
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("读取", fontSize = 13.sp)
                }
            }
            TextButton(
                onClick = {
                    if (allOn) selected.clear()
                    else {
                        selected.clear()
                        selected.addAll(selectable)
                    }
                },
                enabled = selectable.isNotEmpty(),
            ) {
                Text(if (allOn) "取消全选" else "全选", fontSize = 13.sp)
            }
        }
        // LazyColumn：一次列卡可能上千条，只组合屏幕里那几行，缩略图也才会按需取。
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (files.isEmpty()) {
                item {
                    HintCard(
                        when {
                            loading -> "正在读卡…"
                            connected -> "卡上没读到文件；无线通道要机身自报 /contents，没报就是这条路不通。"
                            else -> "先在「连拍导出」把相机连上，再来读机身图库"
                        },
                    )
                }
            }
            items(files, key = { it.id }) { file ->
                GalleryFileRow(
                    file = file,
                    checked = file.id in selected,
                    downloaded = file.id in downloaded,
                    enabled = connected && !busy,
                    onCheck = { if (file.id in selected) selected.remove(file.id) else selected.add(file.id) },
                    onPreview = { onPreview(file) },
                    onPull = { onPull(listOf(file)) },
                    onDelete = { onDelete(file) },
                )
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
        BottomActionBar {
            ActionButton(
                text = if (selected.isEmpty()) "取回选中" else "取回选中 ${selected.size} 个",
                enabled = connected && !busy && selected.isNotEmpty(),
                accent = true,
                onClick = { onPull(files.filter { it.id in selected }) },
                icon = { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 图库一行：缩略图与大小/时间都是滑到屏幕上才去取，两个字段都空才发一次，取过不重发。 */
@Composable
private fun GalleryFileRow(
    file: CanonTether.FileItem,
    checked: Boolean,
    downloaded: Boolean,
    enabled: Boolean,
    onCheck: () -> Unit,
    onPreview: () -> Unit,
    onPull: () -> Unit,
    onDelete: () -> Unit,
) {
    val raw = listOf("cr2", "cr3", "crw").contains(file.name.substringAfterLast('.', "").lowercase())
    LaunchedEffect(file.id, file.thumb, file.exif) {
        if (!file.folder && file.thumb == null && file.exif == null) onPreview()
    }
    val bitmap = file.thumb?.let { bytes -> remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } }
    SectionCard(compact = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (file.folder) {
                Box(Modifier.size(24.dp))
            } else {
                Checkbox(checked = checked, onCheckedChange = { onCheck() })
            }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        if (file.folder) "目录" else if (raw) "RAW" else "JPG",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name.ifBlank { file.id }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!file.folder) {
                    Text(
                        (if (raw) "RAW · " else "JPG · ") + if (file.sizeText.isNotBlank()) file.sizeText else "大小待取",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                file.exif?.let {
                    Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (downloaded) {
                Text("已取", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!file.folder) {
                // 取回走下面的「取回选中」（与 N 档一致）；卡上删文件是危险动作，留一条单条的路。
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable(enabled = enabled) { onDelete() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Delete, "删除这一条", Modifier.size(16.dp), tint = Color(0xFFE07A7A))
                }
            }
        }
    }
}

// ---- 设置：连接方式 + 全量参数 + 取证 ---------------------------------------------

@Composable
private fun SettingsPane(
    connected: Boolean,
    busy: Boolean,
    kind: CanonLinkKind,
    onKind: (CanonLinkKind) -> Unit,
    host: String,
    onHost: (String) -> Unit,
    port: String,
    onPort: (String) -> Unit,
    onLink: () -> Unit,
    auto: Boolean,
    onAuto: (Boolean) -> Unit,
    withRaw: Boolean,
    onWithRaw: (Boolean) -> Unit,
    features: List<CanonTether.FeatureItem>,
    controls: List<CanonTether.Control>,
    advertised: List<String>,
    health: List<Pair<String, String>>,
    onRefreshControls: () -> Unit,
    onRefreshHealth: () -> Unit,
    onPick: (CanonTether.Control, CanonTether.Option) -> Unit,
    onText: (CanonTether.Control, String) -> Unit,
    onInspect: (CanonTether.Control) -> Unit,
    onSyncClock: () -> Unit,
    onSensorCleaning: () -> Unit,
    onToggleMovie: () -> Unit,
    log: List<String>,
) {
    var modesOpen by rememberSaveable { mutableStateOf(false) }
    var featuresOpen by rememberSaveable { mutableStateOf(true) }
    var advOpen by rememberSaveable { mutableStateOf(false) }
    var healthOpen by rememberSaveable { mutableStateOf(false) }
    var openGroup by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<CanonTether.Control?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
    Spacer(Modifier.height(4.dp))
    SectionCard {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !connected) { modesOpen = !modesOpen },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("连接方式", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(kind.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Icon(
                if (modesOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (modesOpen) {
            Spacer(Modifier.height(6.dp))
            listOf(CanonLinkKind.Usb, CanonLinkKind.Wifi).forEach { option ->
                val selected = option == kind
                Column {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !connected) { onKind(option) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(16.dp).clip(CircleShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface
                                ),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            option.label,
                            fontSize = 13.sp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selected) {
                        Text(
                            option.hint,
                            Modifier.padding(start = 30.dp, bottom = 6.dp),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (option == CanonLinkKind.Wifi) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = onHost,
                                label = { Text("相机 IP", fontSize = 12.sp) },
                                singleLine = true,
                                enabled = !connected,
                                modifier = Modifier.fillMaxWidth().padding(start = 30.dp),
                                textStyle = MaterialTheme.typography.bodyMedium,
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = onPort,
                                label = { Text("端口", fontSize = 12.sp) },
                                singleLine = true,
                                enabled = !connected,
                                modifier = Modifier.fillMaxWidth().padding(start = 30.dp, top = 6.dp),
                                textStyle = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "机身开的是「相机热点」时 IP 一般是 192.168.1.1；手机连机身发出的热点后再连。端口默认 8080。",
                                Modifier.padding(start = 30.dp, top = 6.dp, bottom = 6.dp),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 15.sp,
                            )
                        }
                    }
                }
            }
            if (connected) {
                Text(
                    "已连上的时候不能换通道，先断开再改。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    SectionCard {
        Text("回传", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        SwitchRow("拍完自动回传", "关闭后只登记张数，等你在相机图库手动取回", auto, onAuto)
        SwitchRow("同时回传 RAW", "CR3 体积大，关掉只回 JPG；在图库里点名要某一条不受这条限制", withRaw, onWithRaw)
    }

    if (features.isNotEmpty()) {
        CanonCard {
            Row(
                Modifier.fillMaxWidth().clickable { featuresOpen = !featuresOpen },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle("机身报上来的能力")
                Box(Modifier.weight(1f))
                Icon(
                    if (featuresOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    null, Modifier.size(18.dp), tint = CanonMuted,
                )
            }
            if (featuresOpen) {
                BodyHint("绿点=机身自报有，灰点=没报；没报的动作这里不会出现，也不会硬发试探。")
                features.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { Box(Modifier.weight(1f)) { Chip(it.label, it.present) } }
                    }
                }
            }
        }
    }

    CanonCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("参数设置")
            Box(Modifier.weight(1f))
            SmallButton("读取", enabled = connected && !busy, onClick = onRefreshControls)
        }
        Text(
            "机身自报 ${controls.size} 项，其中 ${controls.count { it.writable }} 项可写",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp,
        )
        if (!connected) {
            BodyHint("连上机身才能读参数。")
        } else if (controls.isEmpty()) {
            BodyHint("机身一项都没自报。这时不猜码值、不硬发，具体原因看下面的联机日志。")
        } else {
            // 上游口径：机身只报出一个档的可写项，列进面板没有任何可选动作，
            // 这里不收（条数在下面提示里说明），只在「自报清单」和联机日志里看得到。
            val single = controls.filter { it.writable && !it.isText && it.values.size < 2 }
            val groups = controls.filterNot { it in single }.groupBy { it.group }
            Text(
                "面板收 ${groups.values.sumOf { it.size }} 项；另有 ${single.size} 项机身只报一个档，" +
                    "没有可选项就不列出来，要看去「自报清单」或联机日志。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 15.sp,
            )
            groups.forEach { (group, items) ->
                val opened = openGroup == group
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { openGroup = if (opened) "" else group }
                        .padding(vertical = 7.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(group, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text("${items.size}", fontSize = 12.sp, color = CanonGreen)
                    Icon(
                        if (opened) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        null, Modifier.size(16.dp), tint = CanonMuted,
                    )
                }
                if (opened) {
                    items.forEach { control ->
                        ControlRow(
                            control = control,
                            enabled = !busy,
                            onClick = {
                                when {
                                    control.isText && control.writable -> picked = control
                                    control.values.isNotEmpty() && control.writable -> picked = control
                                    else -> onInspect(control)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (connected) {
        CanonCard {
            SectionTitle("机身动作")
            BodyHint("这几项按机身自报出现；不支持的会在日志里写清是哪一步缺。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("同步时钟", enabled = !busy, onClick = onSyncClock)
                SmallButton("录像开关", enabled = !busy, onClick = onToggleMovie)
                SmallButton("传感器清洁", enabled = !busy, onClick = onSensorCleaning)
            }
        }
    }

    if (health.isNotEmpty()) {
        CanonCard {
            Row(
                Modifier.fillMaxWidth().clickable { healthOpen = !healthOpen },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle("机身状态")
                Box(Modifier.weight(1f))
                SmallButton("刷新", enabled = !busy, onClick = onRefreshHealth)
                Icon(
                    if (healthOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    null, Modifier.size(18.dp), tint = CanonMuted,
                )
            }
            if (healthOpen) {
                health.forEach { (key, value) -> KeyValueRow(key, value) }
            }
        }
    }

    if (advertised.isNotEmpty()) {
        CanonCard {
            Row(
                Modifier.fillMaxWidth().clickable { advOpen = !advOpen },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle("自报清单")
                Box(Modifier.weight(1f))
                Text("${advertised.size} 条", fontSize = 12.sp, color = CanonGreen)
                Icon(
                    if (advOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    null, Modifier.size(18.dp), tint = CanonMuted,
                )
            }
            if (advOpen) {
                BodyHint("这是机身自己报出来的操作清单，逐机型差异都在这。USB 列操作码/属性码，无线列 method+path。")
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                ) {
                    advertised.forEach { BodyText(it, CanonMuted, 11) }
                }
            }
        }
    }

    CanonCard {
        SectionTitle("联机日志")
        if (log.isEmpty()) BodyHint("还没有记录。")
        Column(
            Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            log.reversed().forEach { BodyText(it, CanonMuted, 11) }
        }
    }

    BodyHint("无线联机与取景的操作定义取自开源项目 open-eos-control（Apache-2.0），已在「关于」页与仓库 NOTICE 中标注。")

    Spacer(Modifier.height(8.dp))
    }
    picked?.let { control ->
        if (control.isText) {
            TextDialog(control = control, onDismiss = { picked = null }, onSubmit = { text ->
                onText(control, text)
                picked = null
            })
        } else {
            OptionDialog(control = control, onDismiss = { picked = null }, onPick = { option ->
                onPick(control, option)
                picked = null
            })
        }
    }
}

@Composable
private fun ControlRow(
    control: CanonTether.Control,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(control.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                control.id.substringAfter(":") + " · " + if (control.writable) "可写" else "只读",
                fontSize = 10.sp,
                color = CanonMuted,
            )
        }
        Box(Modifier.width(8.dp))
        Text(
            control.current.ifBlank { "—" },
            fontSize = 13.sp,
            color = if (control.writable) CanonGreen else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(56.dp, 148.dp),
        )
        if (control.writable) {
            Icon(Icons.Rounded.ExpandMore, null, Modifier.size(16.dp), tint = CanonMuted)
        }
    }
}

@Composable
private fun KeyValueRow(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(key, fontSize = 12.sp, color = CanonMuted, modifier = Modifier.widthIn(max = 150.dp))
        Box(Modifier.width(8.dp))
        Text(value, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun OptionDialog(
    control: CanonTether.Control,
    onDismiss: () -> Unit,
    onPick: (CanonTether.Option) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(control.title, fontSize = 16.sp) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (control.values.isEmpty()) BodyHint("机身没给出这一项的可选值，只能进日志取证。")
                control.values.forEach { option ->
                    val current = option.label == control.current || option.token == control.current
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (current) CanonGreen.copy(alpha = .14f) else Color.Transparent)
                            .clickable { onPick(option) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(option.label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (current) Text("当前", fontSize = 11.sp, color = CanonGreen)
                        else Text(option.token, fontSize = 11.sp, color = CanonMuted)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun TextDialog(
    control: CanonTether.Control,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by remember { mutableStateOf(if (control.current == "—") "" else control.current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(control.title, fontSize = 16.sp) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("写入值", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSubmit(text) }) { Text("写入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun CanonNavigationBar(current: CanonTab, onSelect: (CanonTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CanonTab.entries.forEach { tab ->
                val selected = tab == current
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = when (tab) {
                            CanonTab.Connect -> Icons.Rounded.Link
                            CanonTab.Control -> Icons.Rounded.Videocam
                            CanonTab.Gallery -> Icons.Rounded.PhotoLibrary
                            CanonTab.Settings -> Icons.Rounded.Settings
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(Modifier.height(2.dp))
                    Text(
                        tab.label,
                        fontSize = 11.sp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---- 与 N 档共用的卡片语言 --------------------------------------------------------

private enum class TapMode { FOCUS, WB }

@Composable
private fun CanonCard(
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun BodyText(text: String, color: Color, size: Int) {
    Text(text, fontSize = size.sp, color = color, lineHeight = (size + 4).sp)
}

@Composable
private fun BodyHint(text: String) {
    Text(
        text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        lineHeight = 16.sp,
    )
}

@Composable
private fun Chip(label: String, supported: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(7.dp).clip(CircleShape)
                .background(if (supported) CanonGreen else Color(0xFF5A5A5A))
        )
        Box(Modifier.width(6.dp))
        Text(
            label, fontSize = 12.sp,
            color = if (supported) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SmallButton(
    text: String,
    enabled: Boolean,
    accent: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val container = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val foreground = if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(container)
            .clickable(enabled = enabled, onClick = onClick)
            .height(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides
                        if (enabled) foreground else foreground.copy(alpha = .45f)
                ) { icon() }
                Box(Modifier.width(5.dp))
            }
            Text(
                text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (enabled) foreground else foreground.copy(alpha = .45f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DeviceRow(
    candidate: CanonTether.UsbCandidate,
    picked: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (picked) CanonGreen.copy(alpha = .12f) else Color.Transparent)
            .clickable { onSelect() }
            .padding(vertical = 7.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "VID 0x%04X · PID 0x%04X".format(candidate.device.vendorId, candidate.device.productId),
            fontSize = 12.sp,
        )
        Box(Modifier.width(8.dp))
        Text(
            if (candidate.isCanon) "联机候选" else "非本档设备",
            fontSize = 11.sp,
            color = if (candidate.isCanon) CanonGreen else CanonMuted,
        )
        Box(Modifier.weight(1f))
        Text(
            if (candidate.hasPermission) "已授权" else "未授权",
            fontSize = 11.sp, color = CanonMuted,
        )
    }
}
