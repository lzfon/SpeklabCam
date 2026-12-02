package com.spektralab.android.feature.cameralink

import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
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
import com.spektralab.android.data.tether.CameraLinkEntry
import com.spektralab.android.data.tether.CanonTether
import com.spektralab.android.data.tether.canon.CanonEngine
import com.spektralab.android.data.tether.canon.CanonLabels
import kotlin.math.roundToInt

private val CanonGreen = Color(0xFF3ED598)
private val CanonMuted = Color(0xFF9A9A9A)

/**
 * C 档联机页（开发验证版）。
 *
 * 版式沿用联机页的卡片语言（16dp 圆角、卡间距只由外层 spacedBy(12.dp) 决定、计数行 13sp 且只有数字上主题绿），
 * 但**不套 N 档的四选项卡**：C 档的可用面由机身自报决定，一份滚动清单比四个 tab 更贴近实际能力分布——
 * 参数一格都可能没有，也可能一下子有三十多格。
 *
 * 界面上不出现厂商名：机身名来自设备自报（DeviceInfo），其余文案一律写「机身」。
 */
@Composable
internal fun CanonLinkScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val stage by CanonTether.stage.collectAsState()
    val connected by CanonTether.connected.collectAsState()
    val cameraLabel by CanonTether.cameraLabel.collectAsState()
    val capability by CanonTether.capability.collectAsState()
    val settings by CanonTether.settings.collectAsState()
    val log by CanonTether.log.collectAsState()
    val transfer by CanonTether.transfer.collectAsState()
    val savedTotal by CanonTether.savedTotal.collectAsState()
    val shotsTaken by CanonTether.shotsTaken.collectAsState()
    val busy by CanonTether.busy.collectAsState()
    val liveViewOn by CanonTether.liveViewActive.collectAsState()
    val frame by CanonTether.liveViewBitmap.collectAsState()
    val fps by CanonTether.frameRate.collectAsState()
    val files by CanonTether.files.collectAsState()
    val bulbOn by CanonTether.bulbActive.collectAsState()

    var candidates by remember { mutableStateOf<List<CanonTether.UsbCandidate>>(emptyList()) }
    var pickedDevice by remember { mutableStateOf<UsbDevice?>(null) }
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!touched) {
            candidates = CanonTether.scan(context)
            pickedDevice = candidates.firstOrNull { it.isCanon }?.device ?: pickedDevice
            touched = true
        }
    }

    var choiceTarget by remember { mutableStateOf<CanonEngine.Setting?>(null) }
    var textTarget by remember { mutableStateOf<CanonEngine.Setting?>(null) }
    var tapMode by remember { mutableStateOf(TapMode.FOCUS) }
    var openGroups by remember { mutableStateOf(setOf(CanonEngine.SettingGroup.EXPOSURE)) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 52.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", modifier = Modifier.size(20.dp))
                    }
                    Text("联机 · C 档", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.width(6.dp))
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(if (connected) CanonGreen else Color(0xFFE05252))
                    )
                    Box(Modifier.width(6.dp))
                    Text(
                        if (connected) cameraLabel.ifBlank { "已连接" } else "未连接",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(Modifier.weight(1f))
                    TextButton(onClick = { CameraLinkEntry.open(CameraLinkEntry.Brand.NIKON) }) {
                        Text("切到 N 档", fontSize = 13.sp)
                    }
                }
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CountText("本次拍摄", shotsTaken.toString())
                    Box(Modifier.width(16.dp))
                    CountText("已存图库", savedTotal.toString())
                    Box(Modifier.weight(1f))
                    if (busy) Text("执行中…", fontSize = 12.sp, color = CanonMuted)
                }
            }
        },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 14.dp, end = 14.dp, top = 6.dp, bottom = 18.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CanonCard {
                    SectionTitle("连接机身（USB 有线）")
                    BodyHint("数据线连好后，把机身 USB 模式选成 PTP／图像传输；首次连接要在系统弹窗里点「允许」。")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("重新扫描", enabled = !busy) {
                            candidates = CanonTether.scan(context)
                            if (candidates.isEmpty()) CanonTether.note("扫描结果：USB 上没有设备")
                        }
                        SmallButton(if (connected) "重新连接" else "连接机身", accent = true, enabled = !busy) {
                            CanonTether.connectUsb(context)
                        }
                        if (connected) {
                            SmallButton("断开", enabled = !busy, icon = {
                                Icon(Icons.Rounded.LinkOff, null, Modifier.size(15.dp))
                            }) { CanonTether.disconnect() }
                        }
                    }
                    BodyText(stage, color = CanonMuted, size = 12)
                    if (candidates.isNotEmpty()) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f),
                            thickness = .5.dp,
                        )
                        candidates.forEach { candidate ->
                            DeviceRow(candidate, picked = pickedDevice?.deviceName == candidate.device.deviceName) {
                                pickedDevice = candidate.device
                            }
                        }
                    }
                }
            }

            item {
                CanonCard {
                    SectionTitle("机身报上来的能力")
                    val cap = capability
                    if (cap == null) {
                        BodyHint("连上机身以后，这里列出它自报的遥控、取景、对焦、属性通道；没报的功能界面里不会出现。")
                    } else {
                        BodyText(
                            "操作码 ${cap.operationCount} · 属性 ${cap.propertyCount} · 事件 ${cap.eventCount}",
                            color = CanonMuted, size = 12,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Chip("遥控快门", cap.remoteRelease)
                                Chip("取景", cap.liveView)
                                Chip("对焦驱动", cap.focusDrive)
                                Chip("点对焦", cap.tapFocus)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Chip("属性控制", cap.propertyControl)
                                Chip("文本写入", cap.textProperty)
                                Chip("点白平衡", cap.clickWhiteBalance)
                                Chip("删除文件", cap.deletion)
                            }
                        }
                    }
                }
            }

            item {
                CanonCard {
                    SectionTitle("快门与对焦")
                    val cap = capability
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("单拍一次", accent = true, enabled = connected && !busy &&
                            ((cap?.remoteRelease == true) || (cap?.standardCapture == true))) {
                            CanonTether.capture()
                        }
                        SmallButton("半按对焦", enabled = connected && !busy && cap?.remoteRelease == true) {
                            CanonTether.halfPress()
                        }
                        if (bulbOn) {
                            SmallButton("松开快门", enabled = !busy) { CanonTether.stopBulb() }
                        } else {
                            SmallButton("Bulb 按住", enabled = connected && !busy && cap?.remoteRelease == true) {
                                CanonTether.startBulb()
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("AF-ON", enabled = connected && !busy && cap?.autoFocus == true) {
                            CanonTether.autoFocus()
                        }
                        SmallButton("对焦·近", enabled = connected && !busy && cap?.focusDrive == true) {
                            CanonTether.driveLens(near = true)
                        }
                        SmallButton("对焦·远", enabled = connected && !busy && cap?.focusDrive == true) {
                            CanonTether.driveLens(near = false)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("录像开/关", enabled = connected && !busy &&
                            settings.any { it.code == 0xD1B8 }) { CanonTether.toggleMovie() }
                        SmallButton("同步时钟", enabled = connected && !busy && cap?.clockSync == true) {
                            CanonTether.syncClock()
                        }
                        SmallButton("重读参数", enabled = connected && !busy) { CanonTether.refreshSettings() }
                    }
                    BodyHint(
                        "遥控快门／Bulb／AF-ON／对焦驱动都要机身自报对应厂商指令才可用；" +
                            "没自报的机型只会留下标准快门（0x100E）。",
                    )
                }
            }

            item {
                CanonCard {
                    SectionTitle("取景")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (liveViewOn) "取景中 ${"%.1f".format(fps)} 帧/秒" else "取景未开",
                            fontSize = 13.sp, color = if (liveViewOn) CanonGreen else CanonMuted,
                        )
                        Box(Modifier.weight(1f))
                        Switch(
                            checked = liveViewOn,
                            onCheckedChange = { CanonTether.toggleLiveView() },
                            enabled = connected && capability?.liveView == true,
                        )
                    }
                    val bitmap = frame
                    if (bitmap != null && liveViewOn) {
                        Box(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF101010))
                                .pointerInput(tapMode, connected) {
                                    detectTapGestures { offset ->
                                        val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f).toDouble()
                                        val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f).toDouble()
                                        if (tapMode == TapMode.FOCUS) CanonTether.tapFocus(nx, ny)
                                        else CanonTether.clickWhiteBalance(nx, ny)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "取景画面",
                                modifier = Modifier.fillMaxWidth().height(230.dp),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton(
                                if (tapMode == TapMode.FOCUS) "点击＝对焦（切换为白平衡）" else "点击＝白平衡（切换为对焦）",
                                enabled = capability?.tapFocus == true || capability?.clickWhiteBalance == true,
                            ) {
                                tapMode = if (tapMode == TapMode.FOCUS) TapMode.WB else TapMode.FOCUS
                            }
                        }
                        BodyHint("点取景画面即向机身发一次定位指令，坐标按传感器像素换算，所以必须先开取景。")
                    } else {
                        Box(
                            Modifier.fillMaxWidth().height(120.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.Videocam, null, tint = CanonMuted, modifier = Modifier.size(22.dp))
                                Text(
                                    if (capability?.liveView == true) "打开上面开关开始取景"
                                    else "机身没自报取景通道",
                                    fontSize = 12.sp, color = CanonMuted,
                                )
                            }
                        }
                    }
                }
            }

            item {
                CanonCard {
                    SectionTitle("参数（机身自报全量）")
                    val writable = settings.count { it.writable }
                    BodyText(
                        "共 ${settings.size} 项，可写 $writable 项；档位与标签都取自机身，不预设机型表。",
                        color = CanonMuted, size = 12,
                    )
                    if (settings.isEmpty()) {
                        BodyHint("连接后自动读一次；也可以点上面的「重读参数」。机身没自报的属性不会出现在这里。")
                    }
                    CanonLabels.order.forEach { group ->
                        val items = settings.filter { it.group == group }
                        if (items.isEmpty()) return@forEach
                        val expanded = openGroups.contains(group)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    openGroups = if (expanded) openGroups - group else openGroups + group
                                }
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(group.label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Box(Modifier.weight(1f))
                            Text("${items.size}", fontSize = 12.sp, color = CanonMuted)
                            Box(Modifier.width(4.dp))
                            Icon(
                                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                null, Modifier.size(17.dp), tint = CanonMuted,
                            )
                        }
                        if (expanded) {
                            items.forEach { setting ->
                                SettingRow(
                                    setting = setting,
                                    enabled = connected && !busy,
                                    onClick = {
                                        when {
                                            setting.isText && setting.writable -> textTarget = setting
                                            setting.writable && setting.choices.isNotEmpty() -> choiceTarget = setting
                                            else -> CanonTether.inspect(setting.code)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item {
                CanonCard {
                    SectionTitle("机身存储里的文件")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("读取列表", enabled = connected && !busy && capability?.listObjects == true) {
                            CanonTether.refreshFiles()
                        }
                    }
                    if (files.isEmpty()) {
                        BodyHint("「记录位置」选机身存储时，拍完的文件留在卡里，可以在这里列出、取回或删除。")
                    } else {
                        files.forEach { entry ->
                            FileRow(
                                entry = entry,
                                enabled = connected && !busy,
                                onPull = { CanonTether.pullFile(entry) },
                                onDelete = { CanonTether.deleteFile(entry) },
                            )
                        }
                    }
                }
            }

            item {
                CanonCard(compact = true) {
                    SectionTitle("联机日志")
                    if (transfer.isNotBlank()) BodyText(transfer, color = CanonMuted, size = 12)
                    Column(
                        Modifier.fillMaxWidth().height(220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (log.isEmpty()) BodyHint("还没有记录。")
                        log.forEach { line ->
                            Text(line, fontSize = 11.sp, color = CanonMuted, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
    }

    choiceTarget?.let { setting ->
        ChoiceDialog(
            setting = setting,
            onDismiss = { choiceTarget = null },
            onPick = { choice ->
                choiceTarget = null
                CanonTether.setChoice(setting.code, choice.value, setting.title)
            },
        )
    }

    textTarget?.let { setting ->
        var draft by remember(setting.code) { mutableStateOf(setting.currentText ?: "") }
        AlertDialog(
            onDismissRequest = { textTarget = null },
            title = { Text(setting.title, fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(64) },
                        singleLine = true,
                        label = { Text("写进机身的文本", fontSize = 12.sp) },
                    )
                    BodyHint("文本按机身限制截断；含非 ASCII 字符时机身可能拒收。")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = textTarget
                    textTarget = null
                    if (target != null) CanonTether.setText(target.code, draft, target.title)
                }) { Text("写入") }
            },
            dismissButton = { TextButton(onClick = { textTarget = null }) { Text("取消") } },
        )
    }
}

private enum class TapMode { FOCUS, WB }

@Composable
private fun CanonCard(
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = if (compact) 10.dp else 12.dp),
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
private fun CountText(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.width(4.dp))
        Text(value, fontSize = 13.sp, color = CanonGreen, fontWeight = FontWeight.Medium)
    }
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
            .background(
                if (picked) CanonGreen.copy(alpha = .12f) else Color.Transparent
            )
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

@Composable
private fun SettingRow(
    setting: CanonEngine.Setting,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 8.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(setting.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "0x%04X · %s".format(setting.code, if (setting.writable) "可写" else "只读"),
                fontSize = 10.sp, color = CanonMuted,
            )
        }
        Box(Modifier.width(8.dp))
        Text(
            setting.display.ifBlank { "—" },
            fontSize = 13.sp,
            color = if (setting.writable) CanonGreen else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(60.dp, 150.dp),
        )
        if (setting.writable) {
            Icon(
                if (setting.choices.isNotEmpty() || setting.isText) Icons.Rounded.ExpandMore
                else Icons.Rounded.Refresh,
                null, Modifier.size(16.dp), tint = CanonMuted,
            )
        }
    }
}

@Composable
private fun FileRow(
    entry: CanonEngine.FileEntry,
    enabled: Boolean,
    onPull: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.name.ifBlank { "0x%08X".format(entry.handle) }, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "%s · 0x%04X · %d×%d".format(sizeText(entry.sizeBytes), entry.objectFormat, entry.width, entry.height),
                fontSize = 10.sp, color = CanonMuted,
            )
        }
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(enabled = enabled) { onPull() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Download, "取回", Modifier.size(16.dp))
        }
        Box(Modifier.width(6.dp))
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(enabled = enabled) { onDelete() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Delete, "删除", Modifier.size(16.dp), tint = Color(0xFFE07A7A))
        }
    }
}

@Composable
private fun ChoiceDialog(
    setting: CanonEngine.Setting,
    onDismiss: () -> Unit,
    onPick: (CanonEngine.Choice) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(setting.title, fontSize = 16.sp) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (setting.choices.isEmpty()) BodyHint("机身没给出这一项的可选值，只能进日志取证。")
                setting.choices.forEach { choice ->
                    val current = choice.value == setting.currentRaw
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (current) CanonGreen.copy(alpha = .14f) else Color.Transparent)
                            .clickable { onPick(choice) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(choice.label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (current) Text("当前", fontSize = 11.sp, color = CanonGreen)
                        else Text("0x%X".format(choice.value), fontSize = 11.sp, color = CanonMuted)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1fMB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%dKB".format((bytes / 1024.0).roundToInt())
    else -> "${bytes}B"
}
