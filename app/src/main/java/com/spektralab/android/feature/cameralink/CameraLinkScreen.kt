package com.spektralab.android.feature.cameralink

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.tether.NikonTether
import com.spektralab.android.data.tether.nikon.CameraStorageFile
import com.spektralab.android.data.tether.nikon.NikonPtpClient
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory

private enum class LinkMode(
    val label: String,
    val hint: String,
    val ipLabel: String,
    val defaultIp: String,
    val mode: NikonPtpClient.ConnectionMode?,
) {
    CameraAp("相机热点", "手机连机身发出的热点，相机 IP 一般是 192.168.1.1",
        "相机 IP", NikonTether.AP_DEFAULT_IP, NikonPtpClient.ConnectionMode.CAMERA_AP),
    PhoneHotspot("手机热点", "相机加入手机热点后，填它拿到的那台 IP",
        "相机 IP", NikonTether.AP_DEFAULT_IP, NikonPtpClient.ConnectionMode.PHONE_HOTSPOT),
    Router("同一局域网", "相机与手机连同一台路由器时，填相机的 IP",
        "相机 IP", NikonTether.AP_DEFAULT_IP, NikonPtpClient.ConnectionMode.ROUTER),
    Usb("USB 有线", "",
        "设备", "", null),
}

private enum class LinkTab(val label: String) {
    Connect("连拍导出"),
    Control("取景拍摄"),
    Gallery("相机图库"),
    Settings("设置"),
}

@Composable
internal fun CameraLinkScreen(
    vm: com.spektralab.android.feature.editor.EditorViewModel,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(LinkTab.Connect.name) }
    var mode by rememberSaveable { mutableStateOf(LinkMode.CameraAp.name) }
    var modesOpen by rememberSaveable { mutableStateOf(true) }
    var ip by rememberSaveable { mutableStateOf(NikonTether.AP_DEFAULT_IP) }
    var linkOn by rememberSaveable { mutableStateOf(false) }
    var auto by rememberSaveable { mutableStateOf(NikonTether.autoTransfer) }
    var withRaw by rememberSaveable { mutableStateOf(NikonTether.transferRaw) }
    var hold by rememberSaveable { mutableStateOf(NikonTether.holdMode) }

    val stage by NikonTether.stage.collectAsState()
    val connected by NikonTether.connected.collectAsState()
    val cameraLabel by NikonTether.cameraLabel.collectAsState()
    val transfer by NikonTether.transfer.collectAsState()
    val log by NikonTether.log.collectAsState()
    val downloading by NikonTether.downloading.collectAsState()
    val savedTotal by NikonTether.savedTotal.collectAsState()
    val shots by NikonTether.shotsTaken.collectAsState()
    val held by NikonTether.heldCount.collectAsState()
    val liveActive by NikonTether.liveViewActive.collectAsState()
    val liveBitmap by NikonTether.liveViewBitmap.collectAsState()
    val cameraProps by NikonTether.cameraProps.collectAsState()
    val cameraFiles by NikonTether.cameraFiles.collectAsState()
    val loadingFiles by NikonTether.loadingFiles.collectAsState()
    val sortNewestFirst by NikonTether.sortNewestFirst.collectAsState()

    val current = LinkMode.valueOf(mode)
    val currentTab = LinkTab.valueOf(tab)
    val ink = MaterialTheme.colorScheme.primary

    LaunchedEffect(currentTab, connected) {
        // 轮询与心跳都由连接生命周期起停（见 NikonTether 的 onConnected），这里只负责进页面时补读一次描述，
        // 绝不在离开页签时 stopPolling——一停，链路上就再没包可发，空闲 TCP 会被相机热点回收。
        if (connected && (currentTab == LinkTab.Control || currentTab == LinkTab.Connect)) {
            NikonTether.refreshProps()
            NikonTether.startPolling()
        }
    }

    val onLink: () -> Unit = {
        if (connected || linkOn) {
            NikonTether.disconnect(); linkOn = false
        } else {
            linkOn = true
            if (current == LinkMode.Usb) NikonTether.connectUsb(context)
            else NikonTether.connect(context, ip, current.mode ?: NikonPtpClient.ConnectionMode.CAMERA_AP)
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
                    Text("连接你的相机", Modifier.padding(start = 4.dp), fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold, color = ink)
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(if (connected) Color(0xFF3ED598) else Color(0xFFE05252)),
                    )
                    Text(
                        if (connected) "在线" else "离线",
                        Modifier.padding(start = 6.dp, end = 12.dp), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        bottomBar = { LinkNavigationBar(currentTab) { tab = it.name } },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (currentTab) {
                LinkTab.Connect -> ConnectPane(
                    connected = connected,
                    linkOn = linkOn,
                    stage = stage,
                    cameraLabel = cameraLabel,
                    transfer = transfer,
                    shots = shots,
                    savedTotal = savedTotal,
                    props = cameraProps,
                    ink = ink,
                    onLink = onLink,
                    onCapture = { NikonTether.capture() },
                    onWriteProp = { code, raw -> NikonTether.writeProp(code, raw) },
                )
                LinkTab.Control -> ControlPane(
                    connected = connected,
                    liveActive = liveActive,
                    liveBitmap = liveBitmap,
                    props = cameraProps,
                    shots = shots,
                    savedTotal = savedTotal,
                    hold = hold,
                    held = held,
                    downloading = downloading,
                    ink = ink,
                    linkOn = linkOn,
                    onToggleLive = {
                        if (liveActive) NikonTether.stopLiveView() else NikonTether.startLiveView()
                    },
                    onCapture = { NikonTether.capture() },
                    onWriteProp = { code, raw -> NikonTether.writeProp(code, raw) },
                    onFlushHeld = { NikonTether.flushQueue() },
                    onLink = onLink,
                )
                LinkTab.Gallery -> GalleryPane(
                    connected = connected,
                    files = cameraFiles,
                    loading = loadingFiles,
                    downloading = downloading,
                    transfer = transfer,
                    ink = ink,
                    sortNewestFirst = sortNewestFirst,
                    onToggleSort = { NikonTether.toggleSort() },
                    onLoad = { NikonTether.loadCameraFiles() },
                    onPull = { chosen -> NikonTether.downloadCameraFiles(chosen) },
                )
                LinkTab.Settings -> SettingsPane(
                    current = current,
                    modesOpen = modesOpen,
                    onToggleOpen = { modesOpen = !modesOpen },
                    ip = ip,
                    connected = connected,
                    onIp = { ip = it.trim() },
                    onPickMode = { entry ->
                        mode = entry.name
                        if (ip.isBlank()) ip = entry.defaultIp
                    },
                    auto = auto,
                    onAuto = { auto = it; NikonTether.setAutoTransfer(it) },
                    withRaw = withRaw,
                    onWithRaw = { withRaw = it; NikonTether.setTransferRaw(it) },
                    hold = hold,
                    onHold = { hold = it; NikonTether.setQueueOnly(it) },
                    log = log,
                )
            }
        }
    }
}
@Composable
private fun ConnectPane(
    connected: Boolean,
    linkOn: Boolean,
    stage: String,
    cameraLabel: String,
    transfer: String,
    shots: Int,
    savedTotal: Int,
    props: Map<Int, NikonTether.PanelProp>,
    ink: Color,
    onLink: () -> Unit,
    onCapture: () -> Unit,
    onWriteProp: (Int, Long) -> Unit,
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
                Text(
                    when {
                        !connected && !linkOn -> "未连接 · 在底部点「连接」开始配对联机"
                        !connected -> stage.ifBlank { "正在连接相机…" }
                        else -> "${cameraLabel.ifBlank { "Nikon Z 50" }} · ${stage.ifBlank { "已联机" }}"
                    },
                    fontSize = 13.sp,
                    color = if (connected) ink else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (transfer.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(transfer, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionCard(Modifier.weight(1f), compact = true) {
                    Text("本次拍摄", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$shots 张", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                SectionCard(Modifier.weight(1f), compact = true) {
                    Text("已回传", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$savedTotal 个文件", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            ParamSection(
                connected = connected,
                props = props,
                ink = ink,
                onWriteProp = onWriteProp,
            )
        }
        LinkBottomBar(
            connected = connected,
            linkOn = linkOn,
            enabled = true,
            onLink = onLink,
            onCapture = onCapture,
        )
    }
}

@Composable
private fun ControlPane(
    connected: Boolean,
    liveActive: Boolean,
    liveBitmap: android.graphics.Bitmap?,
    props: Map<Int, NikonTether.PanelProp>,
    shots: Int,
    savedTotal: Int,
    hold: Boolean,
    held: Int,
    downloading: Boolean,
    ink: Color,
    linkOn: Boolean,
    onToggleLive: () -> Unit,
    onCapture: () -> Unit,
    onWriteProp: (Int, Long) -> Unit,
    onFlushHeld: () -> Unit,
    onLink: () -> Unit,
) {
    var focusMark by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusMark) {
        if (focusMark != null) { delay(1400); focusMark = null }
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.fillMaxWidth().height(220.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF101010))
                    .then(
                        if (liveActive) Modifier.pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val bmp = liveBitmap ?: return@detectTapGestures
                                val boxW = size.width.toFloat()
                                val boxH = size.height.toFloat()
                                if (boxW <= 0f || boxH <= 0f) return@detectTapGestures
                                val scale = minOf(boxW / bmp.width, boxH / bmp.height)
                                val dispW = bmp.width * scale
                                val dispH = bmp.height * scale
                                val left = (boxW - dispW) / 2f
                                val top = (boxH - dispH) / 2f
                                val nx = ((offset.x - left) / dispW).coerceIn(0f, 1f)
                                val ny = ((offset.y - top) / dispH).coerceIn(0f, 1f)
                                focusMark = offset
                                NikonTether.focusAt(nx, ny, bmp.width, bmp.height)
                            }
                        } else Modifier
                    ),
            ) {
                if (liveActive && liveBitmap != null) {
                    Image(
                        bitmap = liveBitmap.asImageBitmap(),
                        contentDescription = "取景画面",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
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
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(10.dp)
                        .size(42.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33000000))
                        .clickable(enabled = connected, onClick = onToggleLive),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (liveActive) Icons.Rounded.VideocamOff else Icons.Rounded.Videocam,
                        contentDescription = "取景开关",
                        modifier = Modifier.size(20.dp),
                        tint = Color.White,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionCard(Modifier.weight(1f), compact = true) {
                    Text("本次拍摄", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$shots 张", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                SectionCard(Modifier.weight(1f), compact = true) {
                    Text("已回传", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$savedTotal 个文件", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                if (hold) {
                    SectionCard(Modifier.weight(1f), compact = true) {
                        Text("待回传", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Text("$held 张", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            ParamSection(
                connected = connected,
                props = props,
                ink = ink,
                onWriteProp = onWriteProp,
            )

            if (hold && liveActive && held > 0) {
                Box(
                    Modifier.fillMaxWidth().height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = !downloading, onClick = onFlushHeld),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("回传本组 $held 张", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        LinkBottomBar(
            connected = connected,
            linkOn = linkOn,
            enabled = true,
            showLink = false,
            onLink = onLink,
            onCapture = onCapture,
        )
    }
}

@Composable
private fun GalleryPane(
    connected: Boolean,
    files: List<CameraStorageFile>,
    loading: Boolean,
    downloading: Boolean,
    transfer: String,
    ink: Color,
    sortNewestFirst: Boolean,
    onToggleSort: () -> Unit,
    onLoad: () -> Unit,
    onPull: (List<CameraStorageFile>) -> Unit,
) {
    var selection by remember(files) { mutableStateOf(setOf<Int>()) }
    val chosen = files.filter { it.handle in selection }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("相机存储卡", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onToggleSort, enabled = files.isNotEmpty()) {
                    Text(if (sortNewestFirst) "新→旧" else "旧→新", fontSize = 13.sp)
                }
                TextButton(onClick = onLoad, enabled = connected && !loading) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (loading) "读取中…" else "读取", fontSize = 13.sp)
                }
                TextButton(
                    onClick = { selection = if (selection.size == files.size) emptySet() else files.map { it.handle }.toSet() },
                    enabled = files.isNotEmpty(),
                ) { Text(if (selection.size == files.size && files.isNotEmpty()) "取消全选" else "全选", fontSize = 13.sp) }
            }
            if (transfer.isNotBlank()) {
                Text(transfer, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                !connected -> HintCard("先在「连接导出」把相机连上，再来读机身图库")
                files.isEmpty() && !loading -> HintCard("还没有读到文件，点右上「读取」枚举机身存储卡")
                else -> files.forEach { file ->
                    SelectableFileRow(
                        file = file,
                        checked = file.handle in selection,
                        onChecked = {
                            selection = if (it) selection + file.handle else selection - file.handle
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        BottomActionBar {
            ActionButton(
                text = if (chosen.isEmpty()) "取回选中" else "取回选中 ${chosen.size} 个",
                enabled = chosen.isNotEmpty() && !downloading,
                accent = true,
                onClick = { onPull(chosen); selection = emptySet() },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SelectableFileRow(file: CameraStorageFile, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val thumb = remember(file.handle) {
        file.thumb?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    }
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onChecked(!checked) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChecked)
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = file.fileName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(if (file.isRaw) "RAW" else "JPG", fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(file.fileName, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                (if (file.isRaw) "RAW · " else "JPG · ") + file.sizeFormatted,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            file.exif?.let {
                Text(it, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (file.isDownloaded) {
            Text("已取", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HintCard(text: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 连接导出页与控制页共用：窄「连接/断开」+ 宽「拍摄」；取景页可隐藏左键。 */
@Composable
private fun LinkBottomBar(
    connected: Boolean,
    linkOn: Boolean,
    enabled: Boolean,
    showLink: Boolean = true,
    onLink: () -> Unit,
    onCapture: () -> Unit,
) {
    BottomActionBar {
        if (showLink) {
            ActionButton(
                text = when {
                    connected -> "断开"
                    linkOn -> "连接中"
                    else -> "连接"
                },
                enabled = enabled,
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
            enabled = connected,
            accent = true,
            onClick = onCapture,
            icon = { Icon(Icons.Rounded.CameraAlt, null, Modifier.size(18.dp)) },
            modifier = Modifier.weight(1f),
        )
    }
}
private const val PROP_APERTURE = 0x5007
private const val PROP_SHUTTER = 0x500D
private const val PROP_ISO = 0x500F
private const val PROP_BIAS = 0x5010
private const val PROP_EXPOSURE_MODE = 0x500E
private const val PROP_FOCUS_MODE = 0x500A
private const val PROP_METERING = 0x500B
private const val PROP_WB = 0x5005
private const val PROP_QUALITY = 0x5004
private const val PROP_IMAGE_SIZE = 0x5003
private const val PROP_DRIVE = 0x5013
private const val PROP_SELFTIMER = 0xD063

/** 手机上唯一能下发的四项，其余格子全部只做机身回显。 */
private val EDITABLE_CODES = NikonPtpClient.WRITABLE_PANEL_CODES

private val BASIC_CELLS = listOf(PROP_SHUTTER to "快门", PROP_APERTURE to "光圈", PROP_ISO to "ISO", PROP_BIAS to "补偿")
private val FOCUS_CELLS = listOf(
    PROP_FOCUS_MODE to "对焦模式",
    PROP_METERING to "测光模式",
    PROP_WB to "白平衡",
)
/** 曝光模式按用户要求只读展示（机身转盘的回报），放在「释放」后面。 */
private val IMAGE_CELLS = listOf(PROP_QUALITY to "画质", PROP_DRIVE to "释放", PROP_EXPOSURE_MODE to "曝光模式")

/** 这一格能不能在手机上设：既要在四项白名单里，也要机身自己在描述里说它可写。 */
private fun editableCell(code: Int, prop: NikonTether.PanelProp?): Boolean =
    code in EDITABLE_CODES && prop != null && prop.writable

/**
 * 这一格要不要出现：
 * - 四项可写的：一直出现（没连上/没读到就显示「—」），不然界面会随连接状态抖动；
 * - 只读回显的：机身没公布、读不到、或者档位码认不出名字的，整格删掉——
 *   宁缺毋滥，界面上不再出现裸数字和「档位 N」，机型差异就不体现在面板上了。
 */
private fun cellVisible(code: Int, prop: NikonTether.PanelProp?, connected: Boolean): Boolean {
    if (code in EDITABLE_CODES) return true
    if (!connected) return false
    if (prop == null) return false
    return echoLabelKnown(code, prop.current)
}

/** 只读格的当前值能不能认出档名（画质走实测对照表，其余走枚举表）。 */
private fun echoLabelKnown(code: Int, raw: Long): Boolean = when (code) {
    PROP_QUALITY -> qualityName(raw) != null
    PROP_FOCUS_MODE, PROP_METERING, PROP_WB, PROP_DRIVE, PROP_SELFTIMER, PROP_EXPOSURE_MODE ->
        enumLabel(code, raw) != null
    else -> true
}

/** 枚举类属性的显示文案：以本机实测（4=JPEG精细、7=NEF）与 MTP 规范次序为准，参考实现只当旁证。 */
private fun enumLabel(code: Int, raw: Long): String? = when (code) {
    PROP_FOCUS_MODE -> when (raw) {
        1L -> "MF"; 0x8010L -> "AF-S"; 0x8011L -> "AF-C"; 0x8012L -> "AF-A"; else -> null
    }
    PROP_METERING -> when (raw) {
        2L -> "中央重点"; 3L -> "矩阵"; 4L -> "点测光"; 0x8010L -> "亮部重点"; else -> null
    }
    PROP_WB -> when (raw) {
        2L -> "自动"; 4L -> "白炽灯"; 5L -> "荧光灯"; 6L -> "晴天"; 7L -> "闪光灯"
        0x8010L -> "阴天"; 0x8011L -> "阴影"; 0x8012L -> "色温"; 0x8013L -> "预设"; 0x8016L -> "自然光自动"
        else -> null
    }
    // 0x8019 两家参考资料说法不一致（我方记作"高速连拍(延长)"、参考实现记作"自拍定时"），
    // 没有本机实测依据就不硬贴名字：机身真报这一档时「释放」格直接不显示，免得显示错名。
    PROP_DRIVE -> when (raw) {
        1L -> "单张"; 2L -> "连拍 H"; 0x8010L -> "连拍 L"; 0x8011L -> "静音"; else -> null
    }
    PROP_SELFTIMER -> when (raw) {
        0L -> "关"; 1L -> "2s"; 2L -> "5s"; 3L -> "10s"; 4L -> "20s"; else -> null
    }
    PROP_EXPOSURE_MODE -> when (raw) {
        // Z50 实测（机身转盘挨个试过）：自动 AUTO=0x8010、P=0x8011、S=0x8012、M=0x8052。
        // 参考实现给的 M=1/P=2/A=3/S=4 是另一套写法，一并认，避免换机型时又显示成数字。
        1L -> "M"; 2L -> "P"; 3L -> "A"; 4L -> "S"
        0x8010L -> "AUTO"; 0x8011L -> "P"; 0x8012L -> "S"; 0x8052L -> "M"
        0x8050L -> "U1"; 0x8051L -> "U2"; else -> null
    }
    PROP_QUALITY -> qualityName(raw)
    else -> null
}

/**
 * Z50 画质码 → 机身菜单名称（本轮在机身上逐档试出来的对照，不是推的）：
 * JPEG 一档加 2（0 基本、2 标准、4 精细），NEF 是 7，NEF+JPEG 同样加 2（8 基本、10 标准、12 精细）。
 * 这张表现在**只用于只读回显**：认得出的码显示菜单名，认不出的码整格不出现，
 * 换机型最多是「画质」这一格消失，界面上不会再出现「档位 N」或裸数字。
 */
private val QUALITY_CODES = mapOf(
    0L to "JPEG基本",
    2L to "JPEG标准",
    4L to "JPEG精细",
    7L to "NEF(RAW)",
    8L to "NEF(RAW)+JPEG基本",
    10L to "NEF(RAW)+JPEG标准",
    12L to "NEF(RAW)+JPEG精细",
)

private fun qualityName(raw: Long): String? = QUALITY_CODES[raw]

/** 某格点开后要给的档位列表（值 + 文案）；只有可写的四项会走到这里。 */
private fun choicesOf(code: Int, prop: NikonTether.PanelProp): List<Pair<Long, String>> =
    optionsOf(code, prop).map { it to valueLabel(code, it, prop) }

/** 某格显示什么：可写四项走档位吸附文案，只读回显格走实测名称表，认不出就显示「—」并整格隐藏。 */
private fun paramDisplay(code: Int, prop: NikonTether.PanelProp): String = when (code) {
    PROP_SHUTTER -> shutterLabel(prop.current)
    PROP_APERTURE -> apertureLabel(prop.current)
    PROP_ISO -> if (prop.current == 0xFFFFFFFFL) "AUTO" else "${prop.current}"
    PROP_BIAS -> biasLabel(prop.current)
    PROP_QUALITY -> qualityName(prop.current) ?: "—"
    else -> enumLabel(code, prop.current) ?: "—"
}

/** 尼康菜单里的快门序列（由快到慢），第一项是秒数，第二项是显示文案。 */
private val SHUTTER_LADDER: List<Pair<Double, String>> = listOf(
    1.0 / 4000 to "1/4000", 1.0 / 3200 to "1/3200", 1.0 / 2500 to "1/2500", 1.0 / 2000 to "1/2000",
    1.0 / 1600 to "1/1600", 1.0 / 1250 to "1/1250", 1.0 / 1000 to "1/1000",
    1.0 / 800 to "1/800", 1.0 / 640 to "1/640", 1.0 / 500 to "1/500", 1.0 / 400 to "1/400",
    1.0 / 320 to "1/320", 1.0 / 250 to "1/250", 1.0 / 200 to "1/200",
    1.0 / 160 to "1/160", 1.0 / 125 to "1/125", 1.0 / 100 to "1/100", 1.0 / 80 to "1/80",
    1.0 / 60 to "1/60", 1.0 / 50 to "1/50", 1.0 / 40 to "1/40", 1.0 / 30 to "1/30",
    1.0 / 25 to "1/25", 1.0 / 20 to "1/20", 1.0 / 15 to "1/15", 1.0 / 13 to "1/13",
    1.0 / 10 to "1/10", 1.0 / 8 to "1/8", 1.0 / 6 to "1/6", 1.0 / 5 to "1/5",
    1.0 / 4 to "1/4", 1.0 / 3 to "1/3", 1.0 / 2.5 to "1/2.5", 1.0 / 2 to "1/2",
    1.0 / 1.6 to "1/1.6", 1.0 / 1.3 to "1/1.3",
    1.0 to "1s", 1.3 to "1.3s", 1.6 to "1.6s", 2.0 to "2s", 2.5 to "2.5s", 3.0 to "3s",
    4.0 to "4s", 5.0 to "5s", 6.0 to "6s", 8.0 to "8s", 10.0 to "10s", 13.0 to "13s",
    15.0 to "15s", 20.0 to "20s", 25.0 to "25s", 30.0 to "30s",
)

/** 快门原始值按 1/10000 秒存（1/2000 -> 5，1s -> 10000）。 */
private fun shutterRawOf(seconds: Double): Long = Math.round(seconds * 10000.0)

/** 解码后按最近的尼康菜单档位吸附，避免露出 1/3333 这种非机身档位。 */
private fun shutterLabel(raw: Long): String {
    if (raw <= 0L) return "—"
    val seconds = raw / 10000.0
    return SHUTTER_LADDER.minByOrNull { Math.abs(Math.log(it.first / seconds)) }?.second ?: "—"
}

private fun trimNum(value: Double, decimals: Int): String {
    var text = "%.${decimals}f".format(value)
    if (text.contains('.')) text = text.trimEnd('0').trimEnd('.')
    return text
}

private fun apertureLabel(raw: Long): String =
    if (raw <= 0L) "—" else "F" + trimNum(raw / 100.0, 2)

private fun biasLabel(raw: Long): String {
    val ev = raw / 1000.0
    val sign = if (ev < -0.0001) "" else "+"
    return "$sign${trimNum(ev, 1)} EV"
}

private fun shutterOptions(): List<Long> = SHUTTER_LADDER.map { shutterRawOf(it.first) }.distinct().sorted()

/** 曝光补偿一格 = 1/3 EV；机身要求的单位是毫EV，取整口径与参考实现一致（2/3 档写 666 不是 667）。 */
private fun biasOptions(prop: NikonTether.PanelProp): List<Long> {
    // 机身报的枚举先还原符号（按无符号读 -700 会变成 64836，看着就像"只有正档、范围还很大"），
    // 再要求正负都有、跨度够，才拿来当档位表——各机型上限不同（Z50 ±5、Z8 可选 1/3 或 1/2 步长），
    // 跟随机身枚举比写死一套表通用。
    val cam = prop.options
        .map { if (it > 0x7FFFL && it < 0xFFFFFL) it - 0x10000L else it }
        .filter { it in -5000L..5000L }
        .distinct()
        .sorted()
    if (cam.any { it < 0 } && cam.any { it > 0 } && cam.size >= 7) {
        val capped = cam.filter { it in -3000L..3000L }     // 用户要的范围：正负 3 EV 以内
        if (capped.count { it < 0 } >= 3 && capped.count { it > 0 } >= 3) return capped
    }
    // 机身只给单边（或压根没给枚举）时，退回 ±3 EV 的 1/3 档，正负各 9 档 + 0，共 19 格。
    val out = ArrayList<Long>(19)
    for (i in -9..9) out.add((i * 1000 / 3).toLong())
    return out
}

/** ISO 阶梯（1/3 档）。Z50 的 0x500F 实测报的是真实 ISO（100/200/400…12800），不做对数换算。 */
private val ISO_LADDER = listOf(
    50L, 64L, 80L, 100L, 125L, 160L, 200L, 250L, 320L, 400L, 500L, 640L, 800L,
    1000L, 1250L, 1600L, 2000L, 2500L, 3200L, 4000L, 5000L, 6400L, 8000L,
    10000L, 12800L, 16000L, 20000L, 25600L, 32000L, 40000L, 51200L,
)

private fun isoOptions(prop: NikonTether.PanelProp): List<Long> {
    if (prop.options.isNotEmpty()) return prop.options.sorted()          // 机身枚举的格点最准
    if (prop.max > prop.min && prop.min > 0) {
        val step = if (prop.step > 0) prop.step else 0L
        if (step > 0) {
            val out = ArrayList<Long>()
            var v = prop.min
            while (v <= prop.max && out.size < 120) { out.add(v); v += step }
            if (out.isNotEmpty()) return out
        }
        val ladder = ISO_LADDER.filter { it in prop.min..prop.max }
        if (ladder.isNotEmpty()) return ladder
    }
    return ISO_LADDER
}

private fun rangeOptions(prop: NikonTether.PanelProp): List<Long> {
    val step = if (prop.step > 0) prop.step else 1L
    if (prop.max <= prop.min) return listOf(prop.current)
    val out = ArrayList<Long>()
    var v = prop.min
    while (v <= prop.max && out.size < 120) {
        out.add(v)
        v += step
    }
    if (out.isEmpty()) out.add(prop.current)
    return out
}

/**
 * 可写四项的档位来源：一律优先机身自己报的枚举/范围，套不上才用手上的通用阶梯。
 * 只读回显的属性不再产生档位列表（手机上不能设，列出来没有意义）。
 */
private fun optionsOf(code: Int, prop: NikonTether.PanelProp): List<Long> = when (code) {
    PROP_BIAS -> biasOptions(prop)
    PROP_ISO -> isoOptions(prop)
    PROP_SHUTTER -> if (prop.options.isNotEmpty()) prop.options.sorted() else shutterOptions()
    PROP_APERTURE -> if (prop.options.isNotEmpty()) prop.options.sorted()
        else if (prop.max > prop.min) rangeOptions(prop) else apertureLadder()
    else -> emptyList()
}

/** 机身连光圈范围都没报时用的通用阶梯（按 Nikon Z 常见卡口范围排）。 */
private fun apertureLadder(): List<Long> = listOf(
    100L, 110L, 120L, 140L, 160L, 180L, 200L, 220L, 250L, 280L,
    320L, 350L, 400L, 450L, 500L, 560L, 630L, 710L, 800L, 900L, 1100L, 1600L, 2200L,
)

private fun valueLabel(code: Int, raw: Long, prop: NikonTether.PanelProp): String = enumLabel(code, raw) ?: when (code) {
    PROP_APERTURE -> apertureLabel(raw)
    PROP_SHUTTER -> shutterLabel(raw)
    PROP_ISO -> if (raw == 0xFFFFFFFFL) "AUTO" else "$raw"
    PROP_BIAS -> biasLabel(raw)
    else -> "$raw"
}

/** 参数面板：三行参数，机身值每秒级轮询往上追；「基本曝光」标题行按用户要求去掉。 */
@Composable
private fun ParamSection(
    connected: Boolean,
    props: Map<Int, NikonTether.PanelProp>,
    ink: Color,
    onWriteProp: (Int, Long) -> Unit,
) {
    SectionCard {
        ParamRow(BASIC_CELLS, props, ink, connected, onWriteProp)
        Spacer(Modifier.height(10.dp))
        ParamRow(FOCUS_CELLS, props, ink, connected, onWriteProp)
        Spacer(Modifier.height(10.dp))
        ParamRow(IMAGE_CELLS, props, ink, connected, onWriteProp)
    }
}

/** 一组参数格子：等宽排列，格与格之间有细分隔线；机身给不出的只读格整格删掉。 */
@Composable
private fun ParamRow(
    cells: List<Pair<Int, String>>,
    props: Map<Int, NikonTether.PanelProp>,
    ink: Color,
    connected: Boolean,
    onWriteProp: (Int, Long) -> Unit,
) {
    val shown = cells.filter { cellVisible(it.first, if (connected) props[it.first] else null, connected) }
    if (shown.isEmpty()) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        shown.forEachIndexed { index, cell ->
            if (index > 0) CellDivider()
            ParamCell(
                code = cell.first,
                label = cell.second,
                prop = if (connected) props[cell.first] else null,
                ink = ink,
                onWrite = onWriteProp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CellDivider() {
    Box(Modifier.width(1.dp).height(34.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)))
}

@Composable
private fun ParamCell(
    code: Int,
    label: String,
    prop: NikonTether.PanelProp?,
    ink: Color,
    onWrite: (Int, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember(code) { mutableStateOf(false) }
    val current = prop?.current
    // 只有可写四项弹菜单；只读回显格点开也只能拿到一条"被拒"，直接显示机身值。
    val editable = editableCell(code, prop)
    val choices = remember(code, current, prop?.options, prop?.min, prop?.max, prop?.step) {
        if (!editable) emptyList() else prop?.let { choicesOf(code, it) } ?: emptyList()
    }
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = editable) { open = true }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (prop == null) "—" else paramDisplay(code, prop),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    // 曝光模式按用户要求做成只读回显，用主题绿，跟"能在机身上看"的状态对齐。
                    color = when {
                        prop == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        code == PROP_EXPOSURE_MODE -> Color(0xFF3ED598)
                        !editable -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> ink
                    },
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                choices.forEach { (raw, text) ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text,
                                fontSize = 13.sp,
                                color = if (raw == current) ink else MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        onClick = {
                            onWrite(code, raw)
                            open = false
                        },
                    )
                }
            }
        }
    }
}
@Composable
private fun SettingsPane(
    current: LinkMode,
    modesOpen: Boolean,
    onToggleOpen: () -> Unit,
    ip: String,
    connected: Boolean,
    onIp: (String) -> Unit,
    onPickMode: (LinkMode) -> Unit,
    auto: Boolean,
    onAuto: (Boolean) -> Unit,
    withRaw: Boolean,
    onWithRaw: (Boolean) -> Unit,
    hold: Boolean,
    onHold: (Boolean) -> Unit,
    log: List<String>,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        SectionCard {
            Row(
                Modifier.fillMaxWidth().clickable { onToggleOpen() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("连接方式", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(current.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                LinkMode.entries.forEach { entry ->
                    val selected = entry == current
                    Column {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !connected) { onPickMode(entry) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(16.dp).clip(RoundedCornerShape(50))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surface
                                    ),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                entry.label,
                                fontSize = 13.sp,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selected && entry.hint.isNotBlank()) {
                            Text(
                                entry.hint,
                                Modifier.padding(start = 30.dp, bottom = 6.dp),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (entry.mode != null) {
                                OutlinedTextField(
                                    value = ip,
                                    onValueChange = onIp,
                                    label = { Text(entry.ipLabel, fontSize = 12.sp) },
                                    singleLine = true,
                                    enabled = !connected,
                                    modifier = Modifier.fillMaxWidth().padding(start = 30.dp, bottom = 6.dp),
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        SectionCard {
            Text("回传", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            SwitchRow("拍完自动回传", "关闭后只登记张数，等你在图库或取景页手动取回", auto, onAuto)
            SwitchRow("同时回传 RAW（NEF）", "NEF 体积大，关掉只回 JPG", withRaw, onWithRaw)
        }

        SectionCard {
            Text("连拍排队", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            SwitchRow(
                "拍了先不回传",
                "只在取景打开时生效：按下快门只记在机身，攒够后到「控制与取景」页一键回传本组",
                hold,
                onHold,
            )
        }

        SectionCard {
            Text("联机日志", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (log.isEmpty()) {
                Text("暂无日志", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                log.takeLast(12).reversed().forEach { line ->
                    Text(line, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LinkNavigationBar(current: LinkTab, onSelect: (LinkTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            LinkTab.entries.forEach { tab ->
                val selected = tab == current
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .selectable(selected) { onSelect(tab) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = when (tab) {
                            LinkTab.Connect -> Icons.Rounded.Link
                            LinkTab.Control -> Icons.Rounded.Videocam
                            LinkTab.Gallery -> Icons.Rounded.PhotoLibrary
                            LinkTab.Settings -> Icons.Rounded.Settings
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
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

@Composable
private fun SectionCard(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp),
        content = content,
    )
}

@Composable
private fun BottomActionBar(content: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun ActionButton(
    text: String,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
) {
    val container = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val content = if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(container)
            .clickable(enabled = enabled, onClick = onClick)
            .height(44.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides if (enabled) content else content.copy(alpha = 0.45f),
                ) { icon() }
                Spacer(Modifier.width(6.dp))
            }
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                color = if (enabled) content else content.copy(alpha = 0.45f))
        }
    }
}