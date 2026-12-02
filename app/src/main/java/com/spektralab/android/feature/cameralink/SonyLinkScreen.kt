package com.spektralab.android.feature.cameralink

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.tether.sony.SonyPropCode
import com.spektralab.android.data.tether.sony.SonyTether

private val SonyGreen = Color(0xFF3ED598)
private val SonyMuted = Color(0xFF9A9A9A)

/** 底部四页，名称与 N 档 / C 档完全一致，同一个 App 里不出现两套叫法。 */
private enum class SonyTab(val label: String) {
    Connect("连拍导出"),
    Control("取景拍摄"),
    Gallery("相机图库"),
    Settings("设置"),
}

/**
 * S 档联机页。版式与 N 档逐处对齐：顶部返回条 + 底部四页；卡片间距只由外层 spacedBy(12.dp)
 * 决定，卡内不再塞 Spacer；计数行复用 CountLine（13sp、只有数字上主题绿）；
 * 取景开关在画面右下角 42dp；图库 LazyColumn 懒加载；连拍导出页不放「最近几条」。
 *
 * 界面上不出现厂商名：机身名来自设备自报，其余文案一律写「机身」。
 */
@Composable
internal fun SonyLinkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val stage by SonyTether.stage.collectAsState()
    val connected by SonyTether.connected.collectAsState()
    val cameraLabel by SonyTether.cameraLabel.collectAsState()
    val controls by SonyTether.controls.collectAsState()
    val health by SonyTether.health.collectAsState()
    val logLines by SonyTether.log.collectAsState()
    val transfer by SonyTether.transfer.collectAsState()
    val savedTotal by SonyTether.savedTotal.collectAsState()
    val shotsTaken by SonyTether.shotsTaken.collectAsState()
    val busy by SonyTether.busy.collectAsState()
    val liveViewOn by SonyTether.liveViewActive.collectAsState()
    val frame by SonyTether.liveViewBitmap.collectAsState()
    val fps by SonyTether.frameRate.collectAsState()
    val files by SonyTether.files.collectAsState()
    val loadingFiles by SonyTether.loadingFiles.collectAsState()
    val downloaded by SonyTether.downloadedIds.collectAsState()
    val probeResult by SonyTether.rawProbe.collectAsState()
    val channel = SonyTether.currentChannel()

    var tab by rememberSaveable { mutableStateOf(SonyTab.Connect.name) }
    var host by rememberSaveable { mutableStateOf(SonyTether.wifiHost()) }
    var auto by rememberSaveable { mutableStateOf(SonyTether.autoTransfer()) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    val currentTab = runCatching { SonyTab.valueOf(tab) }.getOrDefault(SonyTab.Connect)

    LaunchedEffect(Unit) {
        (context.applicationContext as? android.app.Application)?.let { SonyTether.attach(it) }
    }

    fun onLink() {
        if (connected) {
            SonyTether.disconnect()
        } else {
            SonyTether.connect()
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
                            .background(if (connected) SonyGreen else Color(0xFFE05252)),
                    )
                    Text(
                        if (connected) "在线" else "离线",
                        Modifier.padding(start = 6.dp, end = 12.dp), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        bottomBar = { SonyNavigationBar(currentTab) { tab = it.name } },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (currentTab) {
                SonyTab.Connect -> SonyConnectPane(
                    connected = connected,
                    busy = busy,
                    stage = stage,
                    cameraLabel = cameraLabel,
                    channel = channel,
                    shots = shotsTaken,
                    savedTotal = savedTotal,
                    transfer = transfer,
                    controls = controls,
                    health = health,
                    onLink = { onLink() },
                    onCapture = { SonyTether.capture() },
                    onPick = { code, raw -> SonyTether.writeControl(code, raw) },
                    onShowLog = { showLog = true },
                )

                SonyTab.Control -> SonyControlPane(
                    connected = connected,
                    liveViewOn = liveViewOn,
                    frame = frame,
                    fps = fps,
                    shots = shotsTaken,
                    savedTotal = savedTotal,
                    controls = controls,
                    onToggleLive = { if (liveViewOn) SonyTether.stopLiveView() else SonyTether.startLiveView() },
                    onCapture = { SonyTether.capture() },
                    onPick = { code, raw -> SonyTether.writeControl(code, raw) },
                    onTapFocus = { SonyTether.pressButton(SonyPropCode.AF_AREA_POSITION, it) },
                )

                SonyTab.Gallery -> SonyGalleryPane(
                    connected = connected,
                    loading = loadingFiles,
                    files = files,
                    downloaded = downloaded,
                    onLoad = { SonyTether.loadFiles() },
                    onPull = { chosen -> SonyTether.pullFiles(chosen) },
                )

                SonyTab.Settings -> SonySettingsPane(
                    channel = channel,
                    host = host,
                    auto = auto,
                    connected = connected,
                    busy = busy,
                    onChannel = { SonyTether.setChannel(it) },
                    onHost = { host = it; SonyTether.setWifiHost(it) },
                    onAuto = { auto = it; SonyTether.setAutoTransfer(it) },
                    onLink = { onLink() },
                    onProbe = { SonyTether.captureRawProbe() },
                    probeResult = probeResult,
                )
            }
        }
    }

    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            confirmButton = { TextButton(onClick = { showLog = false }) { Text("关闭") } },
            title = { Text("联机日志") },
            text = {
                Column(
                    Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState()),
                ) {
                    logLines.forEach {
                        Text(it, fontSize = 11.sp, color = SonyMuted)
                    }
                }
            },
        )
    }
}

@Composable
private fun SonyConnectPane(
    connected: Boolean,
    busy: Boolean,
    stage: SonyTether.Stage,
    cameraLabel: String,
    channel: SonyTether.Channel,
    shots: Int,
    savedTotal: Int,
    transfer: String,
    controls: List<SonyTether.Control>,
    health: String,
    onLink: () -> Unit,
    onCapture: () -> Unit,
    onPick: (Int, Long) -> Unit,
    onShowLog: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (connected) "已连接" else when (stage) {
                        is SonyTether.Stage.Connecting -> stage.detail
                        is SonyTether.Stage.Failed -> "连接失败"
                        else -> "未连接"
                    },
                    fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    color = if (connected) SonyGreen else MaterialTheme.colorScheme.onSurface,
                )
                Box(Modifier.weight(1f))
                Text(if (channel == SonyTether.Channel.USB) "USB 有线" else "Wi-Fi 无线", fontSize = 12.sp, color = SonyMuted)
            }
            Text(
                cameraLabel,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!connected) {
                when (stage) {
                    is SonyTether.Stage.Failed -> Text(stage.message, fontSize = 12.sp, color = SonyMuted)
                    else -> Text(
                        // 提示必须跟着通道走：无线时讲数据线就是答非所问。
                        if (channel == SonyTether.Channel.USB)
                            "数据线直连，机身菜单里把 USB 连接方式设为「PC 遥控」（或「自动」）。"
                        else
                            "先在手机 Wi-Fi 里连上相机自己的热点（或让两者在同一局域网），再点下面的连接。",
                        fontSize = 12.sp, color = SonyMuted,
                    )
                }
            }
            Text(health, fontSize = 12.sp, color = SonyMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        CountLine(shots = shots, savedTotal = savedTotal, hold = false, held = 0)

        // 断连也显示四格，值为「—」，与 N 档定案一致。
        SonyParamGrid(controls = controls, enabled = connected, onPick = onPick)

        SectionCard(compact = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("回传", fontSize = 13.sp, color = SonyMuted)
                Box(Modifier.weight(1f))
                Text(transfer, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        }

        TextButton(onClick = onShowLog, Modifier.fillMaxWidth()) {
            Text("查看联机日志", fontSize = 13.sp, color = SonyMuted)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        BottomActionBar {
            ActionButton(
                text = if (connected) "断开" else "连接",
                enabled = !busy,
                accent = false,
                onClick = onLink,
                modifier = Modifier.weight(0.5f),
            )
            Spacer(Modifier.width(10.dp))
            ActionButton(
                text = "拍摄",
                enabled = connected && !busy,
                accent = true,
                onClick = onCapture,
                modifier = Modifier.weight(1f),
                icon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
private fun SonyControlPane(
    connected: Boolean,
    liveViewOn: Boolean,
    frame: android.graphics.Bitmap?,
    fps: Double,
    shots: Int,
    savedTotal: Int,
    controls: List<SonyTether.Control>,
    onToggleLive: () -> Unit,
    onCapture: () -> Unit,
    onPick: (Int, Long) -> Unit,
    onTapFocus: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF14161A)),
        ) {
            if (frame != null && liveViewOn) {
                Image(
                    bitmap = frame.asImageBitmap(),
                    contentDescription = "取景画面",
                    modifier = Modifier.fillMaxSize().pointerInput(connected) {
                        detectTapGestures { offset ->
                            // 只把归一化横坐标交出去当对焦点，纵坐标索尼那边没有实测依据，不硬发。
                            val nx = ((offset.x / size.width) * 1000).toInt().coerceIn(0, 1000)
                            onTapFocus(nx)
                        }
                    },
                    contentScale = ContentScale.Fit,
                )
            } else {
                Column(
                    Modifier.align(Alignment.Center).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (liveViewOn) "正在等待画面…" else "取景未开启",
                        fontSize = 13.sp, color = SonyMuted,
                    )
                    if (connected && !liveViewOn) {
                        Text("用右下角的开关开启取景", fontSize = 11.sp, color = SonyMuted)
                    }
                }
            }
            if (liveViewOn && fps > 0) {
                Text(
                    "%.1f fps".format(fps),
                    Modifier.align(Alignment.TopStart).padding(10.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0x66000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    fontSize = 11.sp, color = Color.White,
                )
            }
            // 取景开关固定画面右下角 42dp，与 N/C 档同位同尺寸。
            Box(
                Modifier.align(Alignment.BottomEnd).padding(10.dp).size(42.dp)
                    .clip(CircleShape)
                    .background(if (liveViewOn) SonyGreen else Color(0x9920232A))
                    .clickable(enabled = connected, onClick = onToggleLive),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Videocam,
                    "取景开关",
                    Modifier.size(20.dp),
                    tint = if (liveViewOn) Color(0xFF0E1116) else Color.White,
                )
            }
        }

        CountLine(shots = shots, savedTotal = savedTotal, hold = false, held = 0)

        SonyParamGrid(controls = controls, enabled = connected, onPick = onPick)

        ActionButton(
            text = "拍摄一张",
            enabled = connected,
            accent = true,
            onClick = onCapture,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SonyGalleryPane(
    connected: Boolean,
    loading: Boolean,
    files: List<SonyTether.FileItem>,
    downloaded: Set<String>,
    onLoad: () -> Unit,
    onPull: (List<String>) -> Unit,
) {
    // 勾选集按文件 id 存，滚动回收后不丢（懒加载那次定案的做法）。
    val chosen = androidx.compose.runtime.remember { mutableStateListOf<String>() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(compact = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("相机存储卡", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Box(Modifier.weight(1f))
                Text("新 → 旧", fontSize = 12.sp, color = SonyMuted)
                TextButton(onClick = { if (chosen.size == files.size) chosen.clear() else files.forEach { if (!chosen.contains(it.id)) chosen.add(it.id) } }) {
                    Text(if (chosen.size == files.size && files.isNotEmpty()) "取消全选" else "全选", fontSize = 12.sp, color = SonyMuted)
                }
            }
        }
        if (!connected) {
            HintCard("先连接机身，才能读取它存储卡里的文件。")
        } else if (loading) {
            HintCard("正在读取机身文件列表…")
        } else if (files.isEmpty()) {
            HintCard("没有读到机身文件。部分机型需要先按一次快门，或把「存储位置」设为同时存卡片。")
            ActionButton(text = "重新读取", enabled = true, accent = false, onClick = onLoad, modifier = Modifier.fillMaxWidth())
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(files, key = { it.id }) { item ->
                    val picked = chosen.contains(item.id)
                    SectionCard(compact = true) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = picked, onCheckedChange = {
                                if (it) chosen.add(item.id) else chosen.remove(item.id)
                            }, Modifier.size(30.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.exif, fontSize = 11.sp, color = SonyMuted)
                            }
                            if (downloaded.contains(item.id)) {
                                Icon(Icons.Rounded.Check, "已取回", Modifier.size(16.dp), tint = SonyGreen)
                            }
                        }
                    }
                }
            }
            BottomActionBar {
                ActionButton(
                    text = "取回选中 ${chosen.size}",
                    enabled = chosen.isNotEmpty(),
                    accent = true,
                    onClick = { onPull(chosen.toList()) },
                    modifier = Modifier.weight(1f),
                    icon = { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

@Composable
private fun SonySettingsPane(
    channel: SonyTether.Channel,
    host: String,
    auto: Boolean,
    connected: Boolean,
    busy: Boolean,
    onChannel: (SonyTether.Channel) -> Unit,
    onHost: (String) -> Unit,
    onAuto: (Boolean) -> Unit,
    onLink: () -> Unit,
    onProbe: () -> Unit,
    probeResult: String?,
) {
    var hostInput by androidx.compose.runtime.remember { mutableStateOf(host) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard {
            Text("连接方式", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            SonyChannelRow("USB 有线", "数据线直连，机身 USB 模式设为「PC 遥控」", channel == SonyTether.Channel.USB) {
                onChannel(SonyTether.Channel.USB)
            }
            SonyChannelRow("Wi-Fi 无线", "手机先连上相机自己的热点或同一局域网", channel == SonyTether.Channel.WIFI) {
                onChannel(SonyTether.Channel.WIFI)
            }
            if (channel == SonyTether.Channel.WIFI) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("相机地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { onHost(hostInput) }, Modifier.fillMaxWidth()) {
                    Text("保存地址", fontSize = 13.sp, color = SonyMuted)
                }
            }
        }

        SectionCard {
            SwitchRow("拍摄后自动回传", "快门完成后把图像写进本机相册", auto) { onAuto(it) }
        }

        SectionCard(compact = true) {
            Text("原片（ARW）支持状态", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                "机身 PC 遥控默认只保证 JPEG，ARW 走哪个对象句柄必须真机抓包才能定。" +
                    "这里只做一次探测并记录事实，不代表已支持原片回传。",
                fontSize = 11.sp, color = SonyMuted,
            )
            probeResult?.let { Text(it, fontSize = 11.sp, color = SonyGreen) }
            ActionButton(
                text = "探测原片句柄",
                enabled = connected,
                accent = false,
                onClick = onProbe,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        ActionButton(
            text = if (connected) "断开当前连接" else "按上面的方式连接",
            enabled = !busy,
            accent = !connected,
            onClick = onLink,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SonyChannelRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(18.dp).clip(CircleShape)
                .background(if (selected) SonyGreen else Color(0xFF2A2E36)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(12.dp), tint = Color(0xFF0E1116))
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(title, fontSize = 13.sp)
            Text(subtitle, fontSize = 11.sp, color = SonyMuted)
        }
    }
}

/**
 * 四格参数：按机身自报的属性排序取前四项，读不到也照样子摆出「—」，
 * 这样界面不会因为某台机身少报一个码就塌陷变形（N 档定案）。
 * 格子本身可点，点开该属性的档位；只读项的值上主题绿，不可点。
 */
@Composable
private fun SonyParamGrid(
    controls: List<SonyTether.Control>,
    enabled: Boolean,
    onPick: (Int, Long) -> Unit,
) {
    val cells = controls.sortedBy { it.title }.take(4)
    var picked by androidx.compose.runtime.remember(cells.map { it.id }) { mutableStateOf<SonyTether.Control?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        cells.forEach { c ->
            val openable = enabled && c.writable && c.values.size > 1
            SonyParamCell(c.title, c.current, c.writable, openable, Modifier.weight(1f)) { picked = c }
        }
        repeat(4 - cells.size) { SonyParamCell("—", "—", false, false, Modifier.weight(1f), {}) }
    }
    val target = picked
    if (target != null) {
        SonyOptionPicker(target) { code, raw -> onPick(code, raw); picked = null }
    }
}

@Composable
private fun SonyParamCell(
    title: String,
    value: String,
    writable: Boolean,
    openable: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // weight(1f) 必须由 Row 侧传进来：它是 RowScope 扩展，在子函数里拿不到作用域。
    SectionCard(compact = true, modifier = modifier.then(
        if (openable) Modifier.clickable(onClick = onClick) else Modifier
    )) {
        Text(title, fontSize = 11.sp, color = SonyMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // 只读项上绿是定案口径；可写项保持常规色，避免整屏都在喊绿。
            color = if (!writable && value != "—") SonyGreen else MaterialTheme.colorScheme.onSurface,
        )
        Text(if (writable) "可设" else "只读", fontSize = 10.sp, color = SonyMuted)
    }
}

/** 档位选择。令牌解析不出数值就不发——宁可点不动，也不要往机身硬塞猜出来的码。 */
@Composable
private fun SonyOptionPicker(control: SonyTether.Control, onPick: (Int, Long) -> Unit) {
    AlertDialog(
        onDismissRequest = { },
        confirmButton = { TextButton(onClick = { onPick(-1, -1L) }) { Text("关闭") } },
        title = { Text(control.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                control.values.forEach { opt ->
                    val current = opt.label == control.current
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val token = opt.token.trim()
                                val raw = token.toLongOrNull()
                                val code = control.id.removePrefix("s:").toIntOrNull(16)
                                if (raw != null && code != null) {
                                    onPick(code, raw)
                                } else {
                                    onPick(-1, -1L) // 解析不了就关窗，不发指令
                                }
                            }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(opt.label, fontSize = 14.sp, color = if (current) SonyGreen else MaterialTheme.colorScheme.onSurface)
                        Box(Modifier.weight(1f))
                        if (current) Text("当前", fontSize = 11.sp, color = SonyMuted)
                    }
                }
            }
        },
    )
}

@Composable
private fun SonyNavigationBar(current: SonyTab, onSelect: (SonyTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SonyTab.entries.forEach { tab ->
                val selected = tab == current
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = when (tab) {
                            SonyTab.Connect -> Icons.Rounded.Link
                            SonyTab.Control -> Icons.Rounded.Videocam
                            SonyTab.Gallery -> Icons.Rounded.PhotoLibrary
                            SonyTab.Settings -> Icons.Rounded.Settings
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
