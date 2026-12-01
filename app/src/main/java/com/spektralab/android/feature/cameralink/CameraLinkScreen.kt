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

    val current = LinkMode.valueOf(mode)
    val currentTab = LinkTab.valueOf(tab)
    val ink = MaterialTheme.colorScheme.primary

    LaunchedEffect(currentTab, connected) {
        if (connected && (currentTab == LinkTab.Control || currentTab == LinkTab.Connect)) {
            NikonTether.refreshProps()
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
                SectionCard(Modifier.weight(1f)) {
                    Text("本次拍摄", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$shots 张", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                SectionCard(Modifier.weight(1f)) {
                    Text("已回传", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$savedTotal 个文件", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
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
                SectionCard(Modifier.weight(1f)) {
                    Text("本次拍摄", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$shots 张", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                SectionCard(Modifier.weight(1f)) {
                    Text("已回传", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text("$savedTotal 个文件", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                if (hold) {
                    SectionCard(Modifier.weight(1f)) {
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
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onChecked(!checked) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChecked)
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f)) {
            Text(file.fileName, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                if (file.isRaw) "RAW · ${file.sizeFormatted}" else "JPG · ${file.sizeFormatted}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

/** 连接导出页与控制页共用：左边小「连接」，右边宽「拍摄」。 */
@Composable
private fun LinkBottomBar(
    connected: Boolean,
    linkOn: Boolean,
    enabled: Boolean,
    onLink: () -> Unit,
    onCapture: () -> Unit,
) {
    BottomActionBar {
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

private fun biasOptions(): List<Long> = (-9..9).map { Math.round(it / 3.0 * 1000.0) }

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

private fun optionsOf(code: Int, prop: NikonTether.PanelProp): List<Long> = when (code) {
    PROP_BIAS -> biasOptions()
    PROP_SHUTTER -> if (prop.options.isNotEmpty()) prop.options.sorted() else shutterOptions()
    else -> if (prop.options.isNotEmpty()) prop.options.sorted() else rangeOptions(prop)
}

private fun valueLabel(code: Int, raw: Long): String = when (code) {
    PROP_APERTURE -> apertureLabel(raw)
    PROP_SHUTTER -> shutterLabel(raw)
    PROP_ISO -> "$raw"
    PROP_BIAS -> biasLabel(raw)
    else -> "$raw"
}

/** 机身没报值时按手动档给一个默认：1/200、最大光圈、ISO 100、0 EV。 */
private fun defaultLabel(code: Int, prop: NikonTether.PanelProp): String = when (code) {
    PROP_SHUTTER -> "1/200"
    PROP_APERTURE -> if (prop.min > 0) apertureLabel(prop.min) else "F1.8"
    PROP_ISO -> "100"
    PROP_BIAS -> "+0.0 EV"
    else -> "—"
}

/** 一张卡里横排四个主参数；点开某格后，在卡下方横向滚动条里选档位。 */
@Composable
private fun ParamSection(
    connected: Boolean,
    props: Map<Int, NikonTether.PanelProp>,
    ink: Color,
    onWriteProp: (Int, Long) -> Unit,
) {
    var stripCode by remember { mutableStateOf(0) }
    SectionCard {
        if (!connected) {
            Text("连上相机后显示机身当前参数", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val shutter = props[PROP_SHUTTER]
        val aperture = props[PROP_APERTURE]
        val iso = props[PROP_ISO]
        val bias = props[PROP_BIAS]
        if (shutter == null && aperture == null && iso == null && bias == null) {
            Text("机身没有返回参数，稍后会自动重读", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ParamCell(
                label = "快门",
                display = when {
                    shutter == null -> "—"
                    shutter.current > 0 -> shutterLabel(shutter.current)
                    else -> defaultLabel(PROP_SHUTTER, shutter)
                },
                enabled = shutter != null,
                ink = ink,
                modifier = Modifier.weight(1f),
                onClick = { stripCode = if (stripCode == PROP_SHUTTER) 0 else PROP_SHUTTER },
            )
            CellDivider()
            ParamCell(
                label = "光圈",
                display = when {
                    aperture == null -> "—"
                    aperture.current > 0 -> apertureLabel(aperture.current)
                    else -> defaultLabel(PROP_APERTURE, aperture)
                },
                enabled = aperture != null,
                ink = ink,
                modifier = Modifier.weight(1f),
                onClick = { stripCode = if (stripCode == PROP_APERTURE) 0 else PROP_APERTURE },
            )
            CellDivider()
            ParamCell(
                label = "ISO",
                display = when {
                    iso == null -> "—"
                    iso.current > 0 -> "${iso.current}"
                    else -> defaultLabel(PROP_ISO, iso)
                },
                enabled = iso != null,
                ink = ink,
                modifier = Modifier.weight(1f),
                onClick = { stripCode = if (stripCode == PROP_ISO) 0 else PROP_ISO },
            )
            CellDivider()
            ParamCell(
                label = "曝光补偿",
                display = bias?.let { biasLabel(it.current) } ?: "—",
                enabled = bias != null,
                ink = ink,
                modifier = Modifier.weight(1f),
                onClick = { stripCode = if (stripCode == PROP_BIAS) 0 else PROP_BIAS },
            )
        }

        val selectedProp = props[stripCode]
        if (stripCode != 0 && selectedProp != null) {
            val choices = optionsOf(stripCode, selectedProp).map { it to valueLabel(stripCode, it) }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                choices.forEach { (raw, text) ->
                    val active = raw == selectedProp.current
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surface
                            )
                            .clickable { onWriteProp(stripCode, raw); stripCode = 0 }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text,
                            fontSize = 12.sp,
                            color = if (active) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CellDivider() {
    Box(Modifier.width(1.dp).height(34.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)))
}

@Composable
private fun ParamCell(
    label: String,
    display: String,
    enabled: Boolean,
    ink: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(display, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (enabled) ink else MaterialTheme.colorScheme.onSurface)
            if (enabled) {
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = 12.dp),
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