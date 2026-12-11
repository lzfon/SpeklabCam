package com.spektralab.android.feature.cameralink
import com.spektralab.android.ui.components.dragMultiSelect
import com.spektralab.android.ui.components.dragSelectContainer
import com.spektralab.android.ui.components.dragSelectTarget
import com.spektralab.android.ui.components.rememberDragSelectState

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.DisposableEffect
import com.spektralab.android.ui.components.LibraryDayCollapse
import com.spektralab.android.ui.components.LibraryDayDivider
import com.spektralab.android.ui.components.LibraryRow
import com.spektralab.android.ui.components.UiPrefs
import com.spektralab.android.ui.components.formatLibraryDay
import com.spektralab.android.ui.components.libraryDayKey
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.tether.CameraLinkEntry
import com.spektralab.android.data.tether.NikonTether
import com.spektralab.android.data.tether.TetherDiscovery
import com.spektralab.android.data.tether.nikon.CameraStorageFile
import com.spektralab.android.data.tether.nikon.NikonPtpClient
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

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

/**
 * 联机保活全靠前台服务那条通知说话：Android 13+ 没有 POST_NOTIFICATIONS 时通知不显示，
 * 用户看不到联机状态，部分国产 ROM 也更愿意把服务收掉。进联机页申请一次；
 * 用户拒绝不拦任何功能，只是通知栏里看不到那张卡片。
 */
@Composable
private fun TetherNotificationPermission() {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) runCatching { launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    }
}

@Composable
internal fun CameraLinkScreen(
    vm: com.spektralab.android.feature.editor.EditorViewModel,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
) {
    TetherNotificationPermission()
    val context = LocalContext.current
    // 档位分流：C 档用独立版式（按机身自报能力渲染一整份清单，不套下面 N 档的四选项卡）。
    val entryBrand by CameraLinkEntry.brand.collectAsState()
    if (entryBrand == CameraLinkEntry.Brand.CANON) {
        CanonLinkScreen(onBack = onBack)
        return
    }
    // S 档：索尼，USB/PTP 与无线 PTP/IP 双通道，版式沿用与 N 档共用的那套 internal 版式件。
    if (entryBrand == CameraLinkEntry.Brand.SONY) {
        SonyLinkScreen(onBack = onBack)
        return
    }
    var tab by rememberSaveable { mutableStateOf(LinkTab.Connect.name) }
    var mode by rememberSaveable { mutableStateOf(LinkMode.CameraAp.name) }
    var modesOpen by rememberSaveable { mutableStateOf(true) }
    var ip by rememberSaveable { mutableStateOf(NikonTether.AP_DEFAULT_IP) }
    // 「连接中」不再由界面自己记：一次尝试的开始/成功/失败/超时全由 NikonTether.connecting 决定，
    // 否则一次没连上的尝试会把按钮永久钉在「连接中」，再点一下又变成断开（1.3.9 报的就是这个循环）。
    val linkOn by NikonTether.connecting.collectAsState()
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
    // 相机图库排列方式：与首页照片图库同一套三档，独立存档不串味
    val cameraSortId = UiPrefs.cameraGallerySortId

    val current = LinkMode.valueOf(mode)
    val currentTab = LinkTab.valueOf(tab)
    val ink = MaterialTheme.colorScheme.primary

    LaunchedEffect(currentTab, connected) {
        // 轮询与心跳都由连接生命周期起停（见 NikonTether 的 onConnected），这里只负责进页面时补读一次描述，
        // 绝不在离开页签时 stopPolling——一停，链路上就再没包可发，空闲 TCP 会被相机热点回收。
        if (connected && (currentTab == LinkTab.Control || currentTab == LinkTab.Connect)) {
                        // 四格空着就是「连接那一次描述没读成」：这里强制补读一次，别等轮询（轮询只问当前值，
            // 面板里没有档位表它压根不开口）。
            if (cameraProps.isEmpty()) NikonTether.refreshProps(force = true) else NikonTether.refreshProps()
            NikonTether.startPolling()
        }
    }

    val onLink: () -> Unit = {
        if (connected || linkOn) {
            NikonTether.disconnect()
        } else {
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
                    sortId = cameraSortId,
                    onSortChange = {
                        UiPrefs.updateCameraGallerySortId(it)
                        NikonTether.applyGallerySort(UiPrefs.cameraGallerySortId)
                    },
                    onLoad = { NikonTether.loadCameraFiles() },
                    onPull = { chosen -> NikonTether.downloadCameraFiles(chosen) },
                    onPreview = { NikonTether.requestPreview(it) },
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
                    // 未连接时只给一句话，不再把断开原因（ECONNABORTED、0x200f 这类码）铺在界面上；
                    // 详细原因仍然只写进联机日志，要查的时候去日志看。
                    if (!connected) { if (linkOn) "正在连接相机…" else "未连接" }
                    else "${cameraLabel.ifBlank { "Nikon Z 50" }} · ${stage.ifBlank { "已联机" }}",
                    fontSize = 13.sp,
                    color = if (connected) ink else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (connected && transfer.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(transfer, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            CountLine(shots = shots, savedTotal = savedTotal, hold = false, held = 0)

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
                    // 方框是 44dp，偏移必须是同单位换算出来的半边长（22dp→px），不能直接写 22f：
                    // 22f 是「22 像素」，在高密度屏上只有半个框的一小半，方框就整体往右下长出去，
                    // 看上去像「对焦框偏大、机身其实对在左上角」——机身对的是触点，错的是这个指示框。
                    val halfPx = with(LocalDensity.current) { 22.dp.roundToPx() }
                    Box(
                        Modifier
                            .offset { IntOffset(mark.x.roundToInt() - halfPx, mark.y.roundToInt() - halfPx) }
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

            CountLine(shots = shots, savedTotal = savedTotal, hold = hold, held = held)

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

/** 文件名尾部的 IMG_/DSC_ 序号，就是拍摄先后；取不到数字退回对象句柄。 */
private fun cameraSeq(file: CameraStorageFile): Long =
    file.fileName.substringBeforeLast('.').reversed().takeWhile { it.isDigit() }.reversed()
        .toLongOrNull() ?: file.handle.toLong()

/**
 * 机身没回日期时按 IMG_ 序号推一天：挑序号最邻近的那张有日期文件的日期。
 * 距离相等取更晚的那个（连拍里没日期的那张通常是后写入的那张）。
 * 一张有日期的都没有就不猜，退回界面上的「机身未报日期」那一段。
 */
private fun inferDayBySequence(seq: Long, anchors: List<Pair<Long, Long>>): Long {
    if (anchors.isEmpty()) return 0L
    var best = anchors.first()
    var bestGap = Long.MAX_VALUE
    anchors.forEach { (other, day) ->
        val gap = kotlin.math.abs(other - seq)
        if (gap < bestGap || (gap == bestGap && day > best.second)) {
            bestGap = gap
            best = other to day
        }
    }
    return best.second
}

/** 相机图库页的日期折叠位单独一份 scope，不与首页/本地图库页互相影响。 */
private const val CAM_GALLERY_SCOPE = "camera-gallery"

/** 相机图库的一行：日期分隔条（带这一天的全部句柄）或者一个文件。 */
private sealed class CamRow {
    data class Day(val head: LibraryRow.Day, val handles: List<Int>) : CamRow()
    data class File(val file: CameraStorageFile) : CamRow()
}


/**
 * 按「排列方式」把机身文件摊成分隔条 + 行，口径与首页照片图库完全一致：
 *  1. 按导入顺序 = 机身给什么顺序就什么顺序，不插分隔条；
 *  2. 按日期 = 同一天并成一段（带张数、可折叠、多选态变「全选本日」）；
 *  3. 尼康的 GetObjectInfo 经常不回日期（dateModified 为 0），这些不插假日期，
 *     统一收到最后一段「机身未报日期」里，仍按机身顺序排，保持可预期。
 * 折叠的那些天只留分隔条，张数照样报。
 */
private fun cameraRows(filesIn: List<CameraStorageFile>, sortId: String, collapsed: Set<Long>): List<CamRow> {
    // 同一句柄出现两次会把 LazyColumn 的 key 撞掉（Key was already used → 直接闪退），
    // 读卡那条链路里根目录与关联目录可能都报同一个对象，这里先按句柄去重兜底。
    val files = ArrayList<CameraStorageFile>(filesIn.size)
    val seenHandles = HashSet<Int>()
    filesIn.forEach { if (seenHandles.add(it.handle)) files.add(it) }
    if (sortId == UiPrefs.SORT_IMPORT) return files.map { CamRow.File(it) }
    // 机身不回日期的那批（尼康 GetObjectInfo 常回 0）按 **IMG_ 序号**推：序号就是拍摄先后，
    // 取「序号最邻近的那张有日期文件」的日期顶上；同张连拍的 JPG/NEF 序号相同，会并进同一日。
    val anchors = files.filter { it.dateModified > 0L }.map { cameraSeq(it) to it.dateModified }
    val dayOf = HashMap<Int, Long>()
    files.forEach { f ->
        dayOf[f.handle] = if (f.dateModified > 0L) f.dateModified else inferDayBySequence(cameraSeq(f), anchors)
    }
    val dated = files.filter { dayOf[it.handle]!! > 0L }
    val undated = files.filter { dayOf[it.handle]!! <= 0L }
    val ordered = if (sortId == "date_asc") dated.sortedBy { dayOf[it.handle] }
    else dated.sortedByDescending { dayOf[it.handle] }
    val groups = LinkedHashMap<Long, MutableList<CameraStorageFile>>()
    ordered.forEach { groups.getOrPut(libraryDayKey(dayOf.getValue(it.handle))) { mutableListOf() }.add(it) }
    val keys = groups.keys.toList()
    return buildList {
        keys.forEach { day ->
            val group = groups.getValue(day)
            // 推断出来的日期与机身报的日期共用一段，不再额外标注，免得日期栏刷成一排小字。
            add(CamRow.Day(LibraryRow.Day(day, formatLibraryDay(day), true, group.size), group.map { it.handle }))
            if (day !in collapsed) group.forEach { add(CamRow.File(it)) }
        }
        if (undated.isNotEmpty()) {
            // 没日期的这一组固定用 -1 当 key，既不会和真实日期段撞，也永远排在最后。
            add(CamRow.Day(LibraryRow.Day(-1L, "机身未报日期", true, undated.size), undated.map { it.handle }))
            if (-1L !in collapsed) undated.forEach { add(CamRow.File(it)) }
        }
    }
}

/**
 * 相机图库的排列文案（用户口径）：「按日期排列↑」= 新的在上（就是原来那行「日期 新→旧」），
 * 「按日期排列↓」= 旧的在上；第三档仍是首页那套「按导入顺序」。
 */
private fun camSortLabel(id: String): String = when (id) {
    UiPrefs.SORT_IMPORT -> "按导入顺序"
    "date_asc" -> "按日期排列↓"
    else -> "按日期排列↑"
}

@Composable
private fun GalleryPane(
    connected: Boolean,
    files: List<CameraStorageFile>,
    loading: Boolean,
    downloading: Boolean,
    transfer: String,
    ink: Color,
    sortId: String,
    onSortChange: (String) -> Unit,
    onLoad: () -> Unit,
    onPull: (List<CameraStorageFile>) -> Unit,
    onPreview: (CameraStorageFile) -> Unit,
) {
    // 勾选按句柄存，不能用 remember(files)：懒加载补预览会替换整个列表，那样勾一次就丢一次
    var selection by remember { mutableStateOf(setOf<Int>()) }
    val chosen = files.filter { it.handle in selection }
    var sortMenu by remember { mutableStateOf(false) }
    // 折叠位每次离开本页都清空：与首页同口径，进来永远是全铺开
    DisposableEffect(Unit) { onDispose { LibraryDayCollapse.reset(CAM_GALLERY_SCOPE) } }
    val collapsed = LibraryDayCollapse.collapsed(CAM_GALLERY_SCOPE)
    val rows = cameraRows(files, sortId, collapsed)
    // 拖动连续选择：与首页照片图库完全同一套机械式（按住够长按阈值之后才动才进扫选）
    val drag = rememberDragSelectState()
    val selecting = selection.isNotEmpty()

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                // 顶栏一行要塞四个动作，原来不给间距又允许折行，「取消全选」被挤成一列竖字。
                // 现在标题撤掉、文案收短、每个 Text 都锁一行，怎么都折不动。
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("相机存储卡", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                // 用户口径：标题恢复原样式原位（排在最左），排列按钮紧跟其后；一行塞不下就让按钮文案自己收短。
                Spacer(Modifier.weight(1f))
                // 排列方式三档，和首页照片图库那套一致
                Box {
                    TextButton(onClick = { sortMenu = true }, enabled = files.isNotEmpty()) {
                        Text(camSortLabel(sortId), fontSize = 13.sp, maxLines = 1, softWrap = false)
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = sortMenu,
                        onDismissRequest = { sortMenu = false },
                    ) {
                        listOf(UiPrefs.SORT_IMPORT, "date_asc", "date_desc").forEach { id ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(camSortLabel(id), fontSize = 14.sp) },
                                trailingIcon = {
                                    if (id == sortId) Text("✓", fontSize = 14.sp, color = ink) else Spacer(Modifier.width(0.dp))
                                },
                                onClick = {
                                    sortMenu = false
                                    onSortChange(id)
                                },
                            )
                        }
                    }
                }
                TextButton(onClick = onLoad, enabled = connected && !loading) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (loading) "读取中" else "读取", fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = { selection = if (selection.size == files.size) emptySet() else files.map { it.handle }.toSet() },
                    enabled = files.isNotEmpty(),
                ) { Text(if (selection.size == files.size && files.isNotEmpty()) "取消" else "全选", fontSize = 13.sp, maxLines = 1, softWrap = false) }
            }
            if (transfer.isNotBlank()) {
                Text(transfer, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        // 必须 LazyColumn：预览是「滑到那一行才去机身取」，整列一次性组合就等于没有懒加载
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 16.dp).dragSelectContainer(drag),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                !connected -> item { HintCard("先在「连接导出」把相机连上，再来读机身图库") }
                files.isEmpty() -> item {
                    HintCard(if (loading) "正在读取相机图库…" else "还没有读到文件，点右上「读取」枚举机身存储卡")
                }
                else -> {
                    items(rows, key = { row ->
                        when (row) {
                            is CamRow.Day -> "day-${row.head.dayMillis}"
                            is CamRow.File -> "file-${row.file.handle}"
                        }
                    }) { row ->
                        when (row) {
                            is CamRow.Day -> LibraryDayDivider(
                                row = row.head,
                                collapsed = LibraryDayCollapse.isCollapsed(CAM_GALLERY_SCOPE, row.head.dayMillis),
                                selecting = selecting,
                                selectedCount = row.handles.count { it in selection },
                                onToggleCollapse = {
                                    LibraryDayCollapse.toggle(CAM_GALLERY_SCOPE, row.head.dayMillis)
                                },
                                // 长按多选态点「全选本日」：整天的文件一次性勾上，再点取消
                                onSelectDay = {
                                    val day = row.handles.toSet()
                                    selection = if (day.all { it in selection }) selection - day else selection + day
                                },
                            )
                            is CamRow.File -> {
                                val handle = row.file.handle
                                Box(
                                    Modifier
                                        .dragSelectTarget(drag, "f$handle")
                                        .dragMultiSelect(drag, enabled = files.isNotEmpty(), onEnter = { id ->
                                            val h = id.removePrefix("f").toIntOrNull() ?: return@dragMultiSelect
                                            if (h !in selection) selection = selection + h
                                        })
                                ) {
                                    SelectableFileRow(
                                        file = row.file,
                                        checked = handle in selection,
                                        onChecked = {
                                            selection = if (it) selection + handle else selection - handle
                                        },
                                        onPreview = onPreview,
                                    )
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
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
private fun SelectableFileRow(
    file: CameraStorageFile,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    onPreview: (CameraStorageFile) -> Unit,
) {
    // 只有真正组合出来的行（= 滑到可视区）才补这一张的预览；键含 thumb，补到才重解码
    LaunchedEffect(file.handle, file.thumb) {
        if (file.thumb == null && file.exif == null) onPreview(file)
    }
    val thumb = remember(file.handle, file.thumb) {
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
internal fun HintCard(text: String) {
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
private const val PROP_EXPOSURE_MODE = 0x500E

/**
 * 面板固定四格，按用户口径一次定死：**曝光模式（只读，放最前）+ 光圈 / 快门 / 感光度（可调）**。
 * 画质、对焦模式、测光、白平衡、释放、曝光补偿全部撤下面板——这些位的档名各机型不一致
 * （Z50 的 0x8011 在机身菜单里是"自拍"，参考实现按别家表标成"静音"），
 * 不显示就永远不会显示错，也最兼容 Z 系各型号。协议层连读都不再读它们（见 PANEL_PROPERTIES）。
 */
private val PANEL_CELLS = listOf(
    PROP_EXPOSURE_MODE to "曝光模式",
    PROP_APERTURE to "光圈",
    PROP_SHUTTER to "快门",
    PROP_ISO to "感光度",
)

/** 手机上能调的三项。 */
private val EDITABLE_CODES = setOf(PROP_APERTURE, PROP_SHUTTER, PROP_ISO)

/**
 * 这一格能不能在手机上设：在可调三项里、且机身把这一位报上来了（没报上来就列不出档位，点了也是空的）。
 * **不拿描述里的可写位当门禁**——Z50 的 0x500D 描述位把快门标成只读，界面上就整个锁死点不开，
 * 而快门是该能调的项之一。可写位只作参考，真正能不能写由机身对写请求的响应说了算。
 */
private fun editableCell(code: Int, prop: NikonTether.PanelProp?): Boolean =
    code in EDITABLE_CODES && prop != null

/**
 * 只读回显格的档名表。**面板上目前只有「曝光模式」走这张表**，
 * 其余属性（对焦 / 测光 / 白平衡 / 释放 / 画质）的实测对照值已全部挪进 `docs/camera-link-tether-log.md`
 * （r50 之前的版本把它们硬编码在这里，是机型差异和错名的来源）。
 * 曝光模式按 Z50 机身转盘逐档实测：AUTO=0x8010、P=0x8011、S=0x8012、M=0x8052（与参考实现给的
 * M=1/P=2/A=3/S=4 一并认，换机型时不至于显示成裸数字）；认不出来的码返回 null → 界面显示「—」。
 */
private fun enumLabel(code: Int, raw: Long): String? = when (code) {
    PROP_EXPOSURE_MODE -> when (raw) {
        1L -> "M"; 2L -> "P"; 3L -> "A"; 4L -> "S"
        0x8010L -> "AUTO"; 0x8011L -> "P"; 0x8012L -> "S"; 0x8052L -> "M"
        0x8050L -> "U1"; 0x8051L -> "U2"; else -> null
    }
    else -> null
}

/** 某格点开后要给的档位列表（值 + 文案）；只有可调的三项会走到这里。 */
private fun choicesOf(code: Int, prop: NikonTether.PanelProp): List<Pair<Long, String>> =
    optionsOf(code, prop).map { it to valueLabel(code, it, prop) }

/** 某格显示什么：可调三项走档位吸附文案，曝光模式走实测对照；读不到一律「—」（格子本身始终保留）。 */
private fun paramDisplay(code: Int, prop: NikonTether.PanelProp): String = when (code) {
    PROP_SHUTTER -> shutterLabel(prop.current)
    PROP_APERTURE -> apertureLabel(prop.current)
    PROP_ISO -> if (prop.current == 0xFFFFFFFFL) "AUTO" else "${prop.current}"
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

private fun shutterOptions(): List<Long> = SHUTTER_LADDER.map { shutterRawOf(it.first) }.distinct().sorted()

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
    else -> "$raw"
}

/**
 * 计数行：本次拍摄 / 已回传（开连拍排队时再加待回传）排在同一行。
 * 字号跟界面正文一致（原来标题 11sp、数值 17sp，比正文明显大一档，看着不协调）；
 * 只有数字用主题绿加粗，标签与"张 / 个文件"这些单位保持次要灰，一眼扫到数字又不扎眼。
 */
@Composable
internal fun CountLine(shots: Int, savedTotal: Int, hold: Boolean, held: Int) {
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val green = Color(0xFF3ED598)
    SectionCard(compact = true) {
        Text(
            buildAnnotatedString {
                fun piece(label: String, value: Int, unit: String) {
                    withStyle(SpanStyle(color = faint)) { append(label) }
                    append(' ')
                    withStyle(SpanStyle(color = green, fontWeight = FontWeight.SemiBold)) { append("$value") }
                    withStyle(SpanStyle(color = faint)) { append(unit) }
                }
                piece("本次拍摄", shots, " 张")
                append("    ")
                piece("已回传", savedTotal, " 个文件")
                if (hold) {
                    append("    ")
                    piece("待回传", held, " 张")
                }
            },
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 参数面板：固定一排四格（曝光模式只读在最前 + 光圈 / 快门 / 感光度可调），机身值轮询往上追。
 * 「基本曝光」标题行、以及画质/对焦/测光/白平衡/释放/补偿这些格都按用户口径撤掉了。
 * **断连时这块卡片照样显示**（值全是「—」）：上一版一断连整块消失，界面空出一截、还要跳版式。
 */
@Composable
private fun ParamSection(
    connected: Boolean,
    props: Map<Int, NikonTether.PanelProp>,
    ink: Color,
    onWriteProp: (Int, Long) -> Unit,
) {
    // 卡片之间的间距由外层 Column 的 spacedBy 统一给（原来这里又塞了一个 14dp 的 Spacer，
    // 叠成 26dp，比"连接状态↔计数行"的 12dp 明显宽一截，看着不协调）。
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PANEL_CELLS.forEachIndexed { index, cell ->
                if (index > 0) CellDivider()
                ParamCell(
                    code = cell.first,
                    label = cell.second,
                    // 没连上 / 机身没报这一位：格子保留，值显示「—」，点不开（下面 editableCell 会把住）。
                    prop = if (connected) props[cell.first] else null,
                    modeRaw = props[PROP_EXPOSURE_MODE]?.current,
                    ink = ink,
                    onWrite = onWriteProp,
                    modifier = Modifier.weight(1f),
                )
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
    code: Int,
    label: String,
    prop: NikonTether.PanelProp?,
    modeRaw: Long?,
    ink: Color,
    onWrite: (Int, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember(code) { mutableStateOf(false) }
    val current = prop?.current
    // 只有可调三项（光圈 / 快门 / 感光度）弹档位菜单；曝光模式只读，直接显示机身档名。
    // 再叠一层按曝光模式的锁：A 档的快门、S 档的光圈、P/AUTO 的这两格都由机身自己定，
    // 手机上点不开才不会再出现「写了被拒 → 管线错位 → 掉线」。
    val lockedByMode = NikonTether.cellLockedByMode(code, modeRaw)
    val editable = editableCell(code, prop) && lockedByMode == null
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
            // 用户口径：格名后面不要加「·机身」这类字，看着像文案污染；锁没锁只由「点不点得开」体现。
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (prop == null) "—" else paramDisplay(code, prop),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    // 用户口径：机身自定的那一格**颜色照旧用主题绿**，只是点不开、不弹档位列表；
                    // 上一版把它刷成次要灰，看上去像没读到值，四格一起看着像坏了。
                    color = if (prop == null) MaterialTheme.colorScheme.onSurfaceVariant else ink,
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var scanNote by remember { mutableStateOf<String?>(null) }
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
                                // 自动发现：mDNS 找尼康、SSDP 找佳能/索尼，扫到就填进上面这一格。
                                // 扫不到不算失败 —— 老路（手填 IP）照旧可用，所以这里只给一行提示，不弹窗。
                                Text(
                                    text = if (scanning) "正在扫描局域网…" else "扫描局域网相机",
                                    fontSize = 12.sp,
                                    color = if (connected || scanning) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(start = 30.dp, bottom = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !connected && !scanning) {
                                            scanning = true
                                            scanNote = null
                                            scope.launch {
                                                val found = runCatching { TetherDiscovery.scan(context) }
                                                    .getOrDefault(emptyList())
                                                scanning = false
                                                if (found.isEmpty()) {
                                                    scanNote = "没扫到相机：确认机身已开「Wi-Fi 连接/智能设备」，手机连的是相机热点或同一台路由"
                                                } else {
                                                    onIp(found.first().host)
                                                    scanNote = found.joinToString("、") { "${it.label} ${it.host}" } +
                                                        "（已填入第一台）"
                                                }
                                            }
                                        }
                                        .padding(vertical = 6.dp),
                                )
                                scanNote?.let {
                                    Text(
                                        it,
                                        Modifier.padding(start = 30.dp, bottom = 6.dp),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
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
internal fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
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

/**
 * 下面六个是 N 档与 C 档共用的版式件（SectionCard / BottomActionBar / ActionButton /
 * CountLine / HintCard / SwitchRow）。原来是 private，C 档只能另抄一份，两边一改就漂；
 * 现在改成 internal，两档用的是同一份像素。内部逻辑一字未动。
 */
@Composable
internal fun SectionCard(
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
internal fun BottomActionBar(content: @Composable RowScope.() -> Unit) {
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
internal fun ActionButton(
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