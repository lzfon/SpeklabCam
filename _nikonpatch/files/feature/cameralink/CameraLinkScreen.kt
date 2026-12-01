package com.spektralab.android.feature.cameralink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektralab.android.data.tether.CameraImportStore
import com.spektralab.android.data.tether.NikonTether
import com.spektralab.android.data.tether.nikon.NikonPtpClient
import com.spektralab.android.feature.editor.EditorViewModel

private enum class LinkMode(val label: String, val mode: NikonPtpClient.ConnectionMode?) {
    CameraAp("相机热点", NikonPtpClient.ConnectionMode.CAMERA_AP),
    PhoneHotspot("手机热点", NikonPtpClient.ConnectionMode.PHONE_HOTSPOT),
    Router("同一局域网", NikonPtpClient.ConnectionMode.ROUTER),
    Usb("USB 有线", null),
}

@Composable
internal fun CameraLinkScreen(
    vm: EditorViewModel,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
) {
    val context = LocalContext.current
    var mode by rememberSaveable { mutableStateOf(LinkMode.CameraAp.name) }
    var ip by rememberSaveable { mutableStateOf(NikonTether.AP_DEFAULT_IP) }
    var auto by rememberSaveable { mutableStateOf(NikonTether.autoTransfer) }
    var withRaw by rememberSaveable { mutableStateOf(NikonTether.transferRaw) }

    val stage by NikonTether.stage.collectAsState()
    val connected by NikonTether.connected.collectAsState()
    val cameraLabel by NikonTether.cameraLabel.collectAsState()
    val transfer by NikonTether.transfer.collectAsState()
    val log by NikonTether.log.collectAsState()
    val downloading by NikonTether.downloading.collectAsState()
    val savedTotal by NikonTether.savedTotal.collectAsState()
    val items by CameraImportStore.items.collectAsState()
    val current = LinkMode.valueOf(mode)
    val ink = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, "返回", Modifier.size(22.dp))
                    }
                    Text("连接尼康相机", Modifier.padding(start = 4.dp), fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold, color = ink)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp))
                        .background(if (connected) Color(0xFF2E7D32) else Color(0xFFB71C1C)))
                    Text(
                        if (connected) "在线" else "离线",
                        Modifier.padding(start = 6.dp, end = 10.dp), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---- 连接方式 ----
            Text("连接方式", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinkMode.entries.forEach { entry ->
                    FilterChip(
                        selected = current == entry,
                        onClick = {
                            mode = entry.name
                            if (entry == LinkMode.PhoneHotspot) ip = NikonTether.AP_DEFAULT_IP
                        },
                        label = { Text(entry.label, fontSize = 12.sp) },
                        leadingIcon = {
                            Icon(
                                when (entry) {
                                    LinkMode.Usb -> Icons.Rounded.Usb
                                    else -> Icons.Rounded.Wifi
                                },
                                null, Modifier.size(15.dp),
                            )
                        },
                    )
                }
            }

            if (current == LinkMode.Usb) {
                InfoCard(
                    title = "USB 有线还没接上",
                    body = "有线要先把 PTP 的 GetObjectHandles/GetObject 搬到 USB 通道上，这一版只开了 Wi-Fi 回传。" +
                        "先按下面任意一种无线方式跑通，USB 会在下一轮补。",
                )
            } else {
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it.trim() },
                    label = { Text("相机 IP") },
                    singleLine = true,
                    enabled = !connected,
                    supportingText = {
                        Text(
                            when (current) {
                                LinkMode.CameraAp -> "连上机身热点后一般就是 192.168.1.1（机身屏上会显示）"
                                LinkMode.PhoneHotspot -> "相机加入手机热点后，填它拿到的那台 IP"
                                else -> "相机与手机在同一路由器下时填相机的 IP"
                            },
                            fontSize = 11.sp,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (connected) MaterialTheme.colorScheme.surfaceVariant else ink.copy(alpha = .85f),
                        contentColor = if (connected) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                    ) {
                        Row(
                            Modifier.clip(RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = {
                                if (connected) NikonTether.disconnect()
                                else NikonTether.connect(context, ip, current.mode ?: NikonPtpClient.ConnectionMode.CAMERA_AP)
                            }) {
                                Icon(Icons.Rounded.CameraAlt, null, Modifier.size(18.dp),
                                    tint = if (connected) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                                Text(if (connected) "断开" else "连接", Modifier.padding(start = 6.dp),
                                    fontWeight = FontWeight.Medium,
                                    color = if (connected) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                            }
                        }
                    }
                    TextButton(onClick = { NikonTether.discover(context) }) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(17.dp))
                        Text("扫描", Modifier.padding(start = 4.dp))
                    }
                }
            }

            // ---- 状态 ----
            InfoCard(
                title = if (connected) (cameraLabel.ifBlank { "尼康相机" }) else "连接状态",
                body = buildString {
                    append(stage)
                    if (transfer.isNotBlank()) append("\n").append(transfer)
                    if (savedTotal > 0) append("\n本次已回传 ").append(savedTotal).append(" 个文件")
                },
            )

            // ---- 自动回传开关 ----
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    SwitchRow("拍完自动回传", "相机每按一次快门，就把新照片抓回本机", auto) {
                        auto = it; NikonTether.setAutoTransfer(it)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant)
                    SwitchRow("同时取 RAW（NEF）", "关掉只取机内 JPG；开着 NEF 也一起下载", withRaw) {
                        withRaw = it; NikonTether.setTransferRaw(it)
                    }
                }
            }

            // ---- 操作 ----
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    TextButton(onClick = { NikonTether.pullLatest(context, 10) }, enabled = connected && !downloading) {
                        if (downloading) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, null, Modifier.size(17.dp))
                        Text("取回最新 10 张", Modifier.padding(start = 6.dp))
                    }
                }
                Surface(shape = RoundedCornerShape(24.dp), color = ink.copy(alpha = if (items.isEmpty()) .35f else .85f)) {
                    TextButton(
                        enabled = items.isNotEmpty(),
                        onClick = {
                            runCatching {
                                vm.importPhotos(items.map { CameraImportStore.uri(context, it) }, addToSession = true)
                            }
                            onOpenEditor()
                        },
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(17.dp),
                            tint = if (items.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                        Text("送入暗房 ${items.size} 张", Modifier.padding(start = 6.dp),
                            color = if (items.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                    }
                }
            }

            // ---- 已回传列表 ----
            if (items.isNotEmpty()) {
                Text("本次回传（${items.size}）", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items.take(12).forEach { item ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (item.isRaw) "RAW" else "JPG", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = ink, modifier = Modifier.width(34.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.fileName, fontSize = 12.sp, maxLines = 1)
                        Text(item.sizeText, fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { CameraImportStore.delete(item) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, "删除", Modifier.size(15.dp))
                    }
                }
            }

            // ---- 日志 ----
            if (log.isNotEmpty()) {
                Text("连接日志", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f))
                    .padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    log.takeLast(8).forEach { line ->
                        Text(line, fontSize = 10.sp, lineHeight = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .7f)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (body.isNotBlank()) {
                Text(body, fontSize = 11.sp, lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}
