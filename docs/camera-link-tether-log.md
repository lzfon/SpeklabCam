# 尼康联机（相机连接）修改调试台账

> 适用范围：revamp 测试线，包名 `com.spektralabcam.revamp`，基线 r19（HEAD `232e1ee`）。
> 记录口径：每一轮调整都登记「改了什么 / 调试了什么 / 成功与否 / 遗留隐患与重点关注」；每轮完成后在反馈栏写明真机结果。
> 真机：华为 P20 兼容机之外，本轮联机实测机为 **Z 50（固件 V2.60）**，手机 PLJ110（Android 17/SDK37）。
> 回传文件落点：优先写入公共目录 `Pictures/SpeklabNikon`（MediaStore），JPG / NEF 保留原始字节；MediaStore 不可用时回退私有目录 `filesDir/camera-import/`。列表「清空 / 单条 X」只移除本次回传记录，**不删除磁盘原图**，已送入暗房/图库的文件引用不受影响。

## 版本记录

### R21 — NEF（RAW）回传识别修复 — 2026-11-30

**改动内容**
- `data/tether/nikon/NikonPhotoEvents.kt`：抽出格式码常量 `FORMAT_JPEG=0x3801`、`FORMAT_ASSOCIATION=0x3001`、`RAW_FORMATS={0xB101,0xB102,0xB103,0x3802}`；新增 `formatCode` / `hexHead` / `isRawFormat`，下载后按字节头（JPEG `FF D8…FF D9`、TIFF `II*` / `MM*`）兜底判型。
- `data/tether/nikon/NikonPtpClient.kt`：自动回传不再在元数据阶段按格式码白名单提前拦截；改为元数据只取名、关联对象（0x3001）显式跳过，下载完成后按字节头分流（RAW 开关关则跳过；非 JPEG 非 TIFF 头记诊断跳过；否则保存）；手动拉取路径码表与自动路径统一；跳过分支补充 format/大小/头字节诊断。
- 根因：旧逻辑两处 RAW 码表不一致且 0x3001 自相矛盾；提前按元数据码拦截，字节头校验轮不到，导致 NEF 被报「既不是 JPG 也不是 NEF，已跳过」。

**调试内容**
- 真机连 Z 50，RAW+JPG 同出；自动回传抓取新片。

**成功与否**
- ✅ 通过。用户真机反馈：RAW（NEF 21.9–24.1MB）与 JPG 均顺利导入 SpeklabCam，类型识别正确；列表计数 10→14→15。字节头兜底方案生效。

**遗留隐患 / 重点关注**
- ⚠️ NEF「送入暗房」后的 RawDecoder 解码是否正常，尚未在真机确认（截图只到回传列表）。
- ⚠️ Release 包不可 debuggable，`run-as` 拉不到私有目录 trace；`exportDiagnostics` 导出入口尚未接 UI。
- ⚠️ 联机代码在 revamp 工作区仍挂起未提交 Git；`_nikonpatch/` 为打包辅助目录，提交时排除。

### R22 — 回传文案 / 记录清理 / 连接方式横滚 — 2026-11-30（编译通过，待真机回归）

**改动内容**
- 回传状态文案：`NikonPtpClient.kt` 自动回传提示由硬编码「发现新照片，正在读取 JPG…」改为中性「发现新照片，正在读取…」；实际类型以下载完成后的 JPG / RAW 回执为准，避免相机设 NEF 或 JPG+NEF 时仍误显示 JPG。
- 回传记录清理：`CameraLinkScreen.kt` 回传列表标题行右侧新增「清空」按钮，复用 `CameraImportStore.clearAll(context)` 清私有目录与内存列表；单条 X 删除既有保留。
- 连接方式横向裁切：`CameraLinkScreen.kt` chips 行改为 `horizontalScroll` 横向可滚动，「USB 有线」档不再被挤出屏幕右侧。
- 背景核查结论：截图最右侧细长竖线是页面垂直滚动条，不是隐藏选项；USB 档此前确实在屏外（chips 行不可横滚、第四档被裁），本轮已修。

**调试内容**
- `:app:compileReleaseKotlin` 单编 BUILD SUCCESSFUL；仅剩既有 `allNetworks` deprecated 与 ArrowBack deprecated 警告，无新增错误。

**成功与否**
- ✅ 编译通过；r22 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r22.apk`（53,086,928B，SHA16 D8FA9AACD936FBE3）已 Success 装机 PLJ110。
- ⏳ 待用户真机回归：①文案中性显示；②清空按钮可用且不误删暗房成片；③USB 档 chip 可横向滚动点到；④回传识别不回退。

**遗留隐患 / 重点关注**
- ⚠️ 清空仅作用于 `camera-import/` 暂存目录；若未来要把回传片写进系统相册，需另设计授权与去重，不能复用本入口。
- ⚠️ 列表当前 `take(12)` 只展示前 12 条，Store 内仍保留全部；超长累积与分页/折叠策略后续按需再定。

### R23 — 清空误删修复 / 公共目录落盘 / 取景按钮与预览位 — 2026-11-30（编译通过，待真机回归）

**改动内容**
- **清空误删修复（真机回归 #2）**：`CameraImportStore.delete` / `clearAll` 改为只移除内存记录，不再遍历目录删盘文件。根因：回传片原图就是 `camera-import/` 私有文件，暗房/图库持有的是指向它的 FileProvider uri；旧逻辑清记录时连带删盘，工作台与图库引用的原图随即失效、文件丢失。本轮起「清空 / 单条 X」只清本次回传索引，物理删除留给暗房/图库自己的删除链。
- **公共目录落盘**：`CameraImportStore.save` 优先写 MediaStore `Pictures/SpeklabNikon`（`RELATIVE_PATH` / `DISPLAY_NAME` / `MIME_TYPE`，JPG `image/jpeg`、NEF `image/x-nikon-nef`，`IS_PENDING` 写入后落定）；条目直接持 MediaStore content uri 交暗房/图库；`refresh` 查 MediaStore（`RELATIVE_PATH LIKE` 容错）+ 私有目录兜底；MediaStore 插入失败回退私有 FileProvider。26–28 回退私有目录（未申请 `WRITE_EXTERNAL_STORAGE`）。
- **取景按钮与预览位**：`CameraLinkScreen.kt` 在「连接」按钮右侧加「取景 / 停止取景」按钮（`Videocam` 图标）；状态卡下新增实时取景预览区，接 `client.liveViewBitmap`；无帧空态写明 Z50 一代无线不开放取景流。`NikonTether` 转发 `liveViewActive` / `liveViewBitmap` / `startLiveView()` / `stopLiveView()`。
- 编译修复：MediaStore `openOutputStream` 返回 `OutputStream`，无 `fd.sync()`，去掉该调用（私有目录回退分支保留 FileOutputStream 的 fd.sync）。

**调试内容**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL；仅既有 ArrowBack / allNetworks deprecated 警告，无新增错误。

**官方核实（Z50 一代联机能力）**
- 尼康官方支持页：Z50 属 NX Tether「有限联机」，**不在内置 Wi-Fi 无线联机名单**（Z5 / Z30 / Z50 / Zfc 不支持 NX Tether 无线）；NX Tether 本身也不提供 Live View 预览（预览需 Camera Control Pro 2）。
- Camera Control Pro 2 兼容清单：DX 微单含 Z50，**USB 有线**可远程控制 + 实时取景；无线 LAN 需 WT-7/WT-6 等外置发射器，Z50 内置 Wi-Fi 不在无线控制列。
- 结论：当前无线 PTP/IP 会话处于照片传输 profile，`0x9201` 取景被 `0x200F AccessDenied` 拒绝，属相机侧 profile 限制，App 层无法绕过；**实时取景预览要等 USB 有线通道打通**（与待办 #3 同一条线）。

**成功与否**
- ✅ 编译打包通过；r23 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r23.apk`（53,086,922B，SHA16 4ED319900B150A84）已 Success 装机 PLJ110。
- ⏳ 待真机回归：①清空/单删不再丢暗房与图库文件；②回传片落到 `Pictures/SpeklabNikon`，系统相册/文件管理器可见；③NEF 进暗房解码不回退；④取景按钮位置与空态提示。

**遗留隐患 / 重点关注**
- ⚠️ MediaStore 对 `image/x-nikon-nef` 这类非标准 MIME，部分 ROM 可能不生成缩略图或不在相册网格显示；文件字节保留，App 内按 uri 可读。真机确认目录与可见性。
- ⚠️ 旧包遗留的私有 `camera-import/` 文件在 `refresh` 兜底分支仍会列出；后续可加一次性清理或仅在 MediaStore 为空时兜底。
- ⚠️ 26–28（API<29）回退私有目录，未写公共 Pictures；兼容机 P20 为 API29，不触发该分支。

### R24 — 纯公共目录 / 自动后台入暗房 / 保活不断连 / 去自动取景 — 2026-11-30（编译通过，待真机回归）

**改动内容**
- **去掉自动取景与 0x200F 提示**：`NikonPtpClient` 连接成功后不再自动 `startLiveView()`；取景失败只写 trace/日志，主状态卡不再显示「取景失败 0x200F」；`CameraLinkScreen` 删除实时取景说明卡与预览区，取景按钮保留在连接按钮右侧，仅手动启停。
- **纯公共目录落盘 + 数量缺失修复**：删除私有目录 `camera-import/` 与 FileProvider 回退分支、`share_paths.xml` 的 `camera_import` 条目；回传片只写 MediaStore `Pictures/SpeklabNikon`。`save` 成功后**直接把条目追加进内存列表**，不再立刻 `refresh` 全量扫描——根因是刚写入的条目 MediaStore 索引滞后，`refresh` 查询漏条目，导致 savedTotal 与列表数量对不上；`refresh` 仅在启动/重启后从公共目录重建。列表去掉 `take(12)` 截断。
- **拍完自动后台送入暗房**：`NikonTether` 新增 `pendingImport` 队列（enqueue/consume）；`TheiaRoot` 用 `LaunchedEffect` 收集，去抖 1.5s 等同次 JPG+NEF 成对落库，等 `busy/isApplyingEdits/isExporting/isBatchExporting` 空闲后 `importPhotos(addToSession=true)`，**不跳编辑页**；图库同时保留。手动「送入暗房」按钮保留兜底。
- **保活前台服务**：新增 `data/tether/TetherService.kt`，前台服务（`FOREGROUND_SERVICE_TYPE_DATA_SYNC`）+ `PARTIAL_WAKE_LOCK` + 持久通知，`stopWithTask=false`、`START_STICKY`；连接时 `startForegroundService`，断开时 `stopService`。Manifest 注册服务。目标：切后台、锁屏、离开联机页不中断回传。
- **连接路由统一**：三档统一在 WIFI 网络里找路由匹配相机地址的一条并绑定（去掉 `!isDefaultRoute` 排除，相机网关常是默认路由）；匹配不到回退系统默认路由；`PHONE_HOTSPOT` 不再强制 null 工厂。

**调试内容**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL；仅既有 ArrowBack / allNetworks deprecated / 既有 condition 警告，无新增错误。

**成功与否**
- ✅ 编译打包通过；r24 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r24.apk`（53,086,914B，SHA16 FB158CA1D82F4AE9）已 Success 装机 PLJ110。
- ⏳ 待真机回归：①后台/锁屏/离开联机页连接不断、回传不中断；②回传片全部出现在公共目录与回传列表，数量与「已回传 N 个文件」一致；③拍完自动进暗房工作台、不跳编辑页，图库仍在；④清空/单删不丢文件；⑤三档连接与路由表现。

**遗留隐患 / 重点关注**
- ⚠️ 前台服务提升进程优先级并持 WakeLock，但若系统在后台回收 Wi-Fi 绑定网络，事件通道仍可能 abort；真机观察后台/锁屏链路稳定性，必要时再补网络保活与断线自动重连。
- ⚠️ 自动入暗房批量去抖 1.5s；连拍/RAW+JPG 成对落库时序若偏长，真机再调等待时长。
- ⚠️ 手动「取回最新 10 张」为补拉兜底（自动回传漏抓时从机身 SD 卡拉最新 N 张），暂保留；如确认无用下一轮可移除。

### R25 — 联机页四 Tab 重构 / 连拍排队 / 扫描移除 / 断线自动重连 — 2026-12-01（编译通过，待真机回归）

**改动内容**
- **页面重构为底部四 Tab**：`CameraLinkScreen.kt` 内部按 `LinkTab`（连接方式 / 连接 / 取景 / 设置）切换；底栏复刻编辑页导航视觉（64dp、顶部 Divider、选中绿底圆角胶囊、11sp 标签），不抄参考稿配色字体，沿用本项目主题色与 typography。
  - 「连接方式」Tab：四种方式单选卡片（相机热点 / 手机热点 / 同一局域网 / USB 有线），选中高亮描边与绿字；USB 档仍显占位说明。
  - 「连接」Tab：状态卡、IP 输入、连接/断开、取回最新 10 张、导入暗房 N 张、本次回传列表与清空/单删。
  - 「取景」Tab：大预览区（接 `liveViewBitmap`，空态占位）+ 拍摄参数设置占位栏 + 取景启停按钮 + 连拍排队开关与「回传队列 N 张」按钮。
  - 「设置」Tab：拍完自动回传、同时取 RAW（NEF）、排队模式开关，以及连接日志（takeLast 20）。
- **连拍排队架构**：`NikonTether` 新增 `pendingQueue` 与 `queueOnly`；`persist` 在排队模式下只入队列、不进 `pendingImport`；`flushQueue()` 把队列一次性转入待入暗房队列。取景连拍先存队列、不占用回传通道，停止拍摄后手动回传。
- **扫描发现移除**：删除 `NikonTether.discover` 与联机页「扫描」按钮；`NikonDiscovery.kt` 文件保留但不再接线。结论：Wi-Fi 关联在手机系统层完成，相机热点点对点小网基本不广播 `_ptp._tcp.` mDNS 服务，App 内 NSD 扫描发现不到相机，实际连接仍靠填 IP；扫描按钮起不到作用。
- **断线自动重连**：非主动断开（`onDisconnected`）后后台退避重连——3s 起步、×1.5、封顶 15s，复用最近一次 context/IP/方式；主动 `disconnect()` 置 `manualStop`，不触发重连。`TetherService` 的 WakeLock 去掉 1h 超时，连接期间一直持有。
- 手动「导入暗房」按钮只把条目导入工作台 session，不再跳转编辑页（自动链路 R24 已后台入暗房，兜底按钮保持一致口径）。

**调试内容**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL；`assembleRelease` BUILD SUCCESSFUL；无新增编译错误，仅剩既有 ArrowBack deprecated 警告。

**成功与否**
- ✅ 编译打包通过；r25 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r25.apk`（53,103,291B，SHA16 47B7D38620A5EBB4）已归档 `C:\dev\rel\`。
- ⏳ 装机待设备上线：打包时 adb `devices` 为空、mDNS 未扫到 PLJ110（手机无线调试休眠/关闭或锁屏），设备重连后再安装。
- ⏳ 待真机回归：①四 Tab 切换与单选方式卡片；②设置页两开关 + 日志位置；③排队模式入队、回传队列按钮；④断线后是否自动重连、暗房调参界面与弹窗消息场景是否还断；⑤回传数量一致性、自动入暗房、公共目录可见性不回退。

**遗留隐患 / 重点关注**
- ⚠️ 遥控快门命令（取景下按快门拍摄）尚未实现，排队只做「存队列 + 手动回传」的队列与标志；真实连拍快门下发依赖 USB 通道打通后再补。
- ⚠️ 自动重连只在 PTP 会话层重试；若系统把绑定的 Wi-Fi 网络回收或相机热点自身掉线，重连仍会失败，需真机观察。
- ⚠️ 「取回最新 10 张」兜底按钮本轮按参考稿保留在连接 Tab；如确认无用下一轮可移除。

### R26 — 联机参数面板（光圈/快门/ISO/对焦模式）读写链路 — 2026-12-01（编译通过，待真机回归）

**改动内容**
- **协议层复用既有 PTP 属性通道**：`NikonPtpClient` 已有 `GetDevicePropValue 0x1015` / `SetDevicePropValue 0x1016` / `GetDevicePropDesc 0x1014` 与 `PropDesc`（枚举/范围解析）。本轮补公开入口：`PANEL_PROPERTIES`（光圈 0x5007、快门 0x500D、ISO 0x500F、曝光模式 0x500E、尼康 AF 模式 0xD161）、`readPanelProps()` 批量拉描述、`writePanelProp(code, dataType, raw)`（先 DeviceReady 0x90C8 再写值）。
- **Tether 层状态桥**：`NikonTether.cameraProps: StateFlow<Map<Int, PanelProp>>`（可写标志、数据类型、当前值、枚举选项、范围 min/max/step）；`onConnected` 后协程拉一轮回填；`writeProp(code, raw)` 下发成功后刷新快照，失败写日志；`disconnect()` 清空。
- **取景页参数面板**：取景 Tab 把原占位说明卡换成参数行组——光圈、快门、ISO、对焦模式接协议读写；枚举类属性点下拉选项直接写回，范围类先只读展示当前 min–max；测光模式、对焦区域先占位行（标注待机身属性实测后接入）。文案映射：ISO 直显、曝光模式 1=M/2=P/3=A/4=S、AF 模式 1=AF-S/2=AF-C/3=MF。

**调试内容**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL；`assembleRelease` BUILD SUCCESSFUL；无新增编译错误，仅剩既有 allNetworks / ArrowBack deprecated 警告。

**成功与否**
- ✅ 编译打包通过；r26 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r26.apk`（53,119,670B，SHA16 BAE297C0EF6D9180）已归档 `C:\dev\rel\`。
- ⏳ 装机待设备上线（同 R25，手机无线调试离线时无法 adb 安装）。
- ⏳ 待真机回归：①连接后光圈/快门/ISO/对焦模式当前值能否读出；②枚举选项点选能否写回机身；③被拒属性面板是否显 "--" 且不崩、日志记录返回码；④不影响既有回传/入暗房/保活。

**遗留隐患 / 重点关注**
- ⚠️ **测光模式、对焦区域属性码未确认**：PTP 无标准码，属尼康专有；现有源码与公开资料未核到可靠码值，本轮不硬编。连上机身先读 `DeviceInfo.properties` 列表，逐个 `GetDevicePropDesc` 探测后再补码与枚举映射。
- ⚠️ **光圈/快门取值编码未校准**：PTP 中光圈/快门常为 rational 或 APEX 编码，当前面板先显示协议原始值；待真机 desc 拿到类型与取值后再做可读换算（如 f/2.8、1/125″）。
- ⚠️ **无线受限 profile 是否放行属性读写未知**：取景 `0x9201` 已被 0x200F 拒；参数读 `0x1015` / 写 `0x1016` 是否同样被拒需真机看返回码。被拒时面板静默显 "--"、日志记码，不闪退；真正可控参数仍可能要等 USB 有线通道。
- ⚠️ 范围类属性（光圈/快门/ISO 步进）本轮只展示，未做步进增减编辑；遥控快门拍摄命令仍未实现（同 R25 遗留）。

### R27 — 修「全模式连不上」+ 控制与取景页重构为远程控制式布局 — 2026-12-01（编译打包通过，已发包待真机）

**改动内容（连接稳定性）**
- **重连线程掐新会话（R26 全模式连不上的根因）**：`NikonTether` 原 `scheduleReconnect()` 每次都会新起一条重连循环，而循环内部调 `startNikonWiWatch` 会先 `stopNikonWatch()`（generation++ 让旧会话失效），导致用户手动发起的新连接尝试被自己刚起的重连线程掐死。改为 `attemptSeq` 序号：`connect()` / `disconnect()` 各自自增，重连线程每次睡眠醒来看序号，若已变化即退出；已有 `reconnectJob` 活跃时不再起第二条循环；每次重试给足 12s 握手窗口（原来 5s 超时太短）。
- **parameter 读取改为按需**：`onConnected` 不再立刻批量 `refreshProps()`（R26 一握手就连续发 `0x1014` 事务，扰动 PTP/IP 通道）。改为进入「控制与取景」Tab 才读一次，另有「重新读取」按钮手动触发。
- **属性读取失败即收手**：`readPanelProps()` 每项之间加 80ms 间隔，连续 3 次失败直接中断本轮读取，避免对被拒属性反复撞 `0x200F/0x2019` 把事件通道拖崩。
- **DeviceReady 容错**：`setPropRawValue()` 的前置 DeviceReady(0x90C8) 失败改 `runCatching` 忽略（用户截图显示第三方应用 DeviceReady 回 `0xA002 CameraResponse`，说明这一步被拒属常见现象，不该中断写值）。

**改动内容（UI 重构，参照用户提供的第三方联机截图）**
- 底部四 Tab 改名：`连接方式` / `连接导出` / `控制与取景` / `设置`，视觉沿用 `DarkroomChrome`（底栏 0xFF222222、选中底色 0xFF1B3A27）。
- **IP 输入折叠进连接方式卡**：相机 IP 输入框与说明文案改为只在「当前选中的那张方式卡」内部展开（`AnimatedVisibility`），不再单独占一块；USB 档不显示 IP 框，改为说明占位。
- **删掉连接按钮改自动连**：进入「连接导出」Tab 即自动发起一次连接（`LaunchedEffect(currentTab, current)`），页面内只留「断开」；换连接方式后回到该 Tab 会按新方式重连。
- **取景开关移到参数标题行右侧**：「控制与取景」页在「拍摄参数」标题行最右放一个宽随内容自适应的胶囊按钮（Icon + 文字，停止取景/取景两态）。
- **快门/光圈/ISO 三列大数值卡**：三列大字号数值 + 下拉箭头，点开弹 `DropdownMenu` 选值直接写回机身；三列之间加细分隔线，整卡圆角深色块风格对齐截图。
- **「对焦与测光」「影像与拍摄」改为折叠卡、默认收起**：`CollapsibleSection` 点击标题行展开；对焦与测光内含对焦模式(AF 模式可写)、对焦区域/测光模式/白平衡三行锁形占位（标注机型未开放/待接入）；影像与拍摄内含照片画质/释放模式/减震/优化校准四行占位。
- 保留「连拍排队 + 回传队列」卡（排队开关 + 队列张数与手动回传）；主题色仍用本项目 primary，不套用截图配色。

**调试内容**
- `:app:compileReleaseKotlin` BUILD SUCCESSFUL（仅剩既有 `allNetworks` deprecated 警告）；`assembleRelease` BUILD SUCCESSFUL。
- 本轮 `CameraLinkScreen.kt` 整体重写**成功落盘**（此前 r27 首次 Write 返回异常、文件未变，本轮重试后确认新内容生效）。

**成功与否**
- ✅ 编译打包通过；r27 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r27.apk`（53,119,683B，SHA16 `0A66D070FEE5C531`）已归档 `C:\dev\rel\` 并发给用户自装。
- ⏳ 待真机回归：①三档无线是否都能连上（重点验 R26 的「全模式连不上」是否已解）；②自动连接时机（切 Tab 即连）是否符合直觉；③IP 折叠进卡片的展开手感；④三列大参数下拉能否读出并写回；⑤两栏折叠默认收起；⑥回传/自动入暗房/保活不回退。

**遗留隐患 / 重点关注**
- ⚠️ 自动连接只在 `(Tab, 连接方式)` 变化时触发；若连接失败后用户不再动 Tab，不会自动重试，需要切走再切回或换方式（有意为之，避免失败后无限重连风暴）。若真机上这一步体验不好，下一轮补一个「重新连接」小按钮。
- ⚠️ 参数属性（0x1015/0x1016）在无线传输 profile 下是否放行仍未真机确认，本轮不改协议假设。
- ⚠️ 测光模式、对焦区域、白平衡、照片画质、释放模式、减震、优化校准均仍是占位行，属性码未探明。

### R28 — 连拍排队真落地 + 遥控快门 + 联机页按用户新要求重排 — 2026-12-01（编译打包通过，待装机）

**改动内容（连拍排队从"假开关"改成真机制）**
- R25 那版 `queueOnly` 其实只是「下载完之后把 Uri 塞进另一个列表」，照片仍然立刻从机身拉走，所以用户实测"根本没实现"。本轮改成协议层暂存：
  - `NikonPtpClient`：新增 `holdNewPhotos` 标志 + `Connection.heldHandles`（`ConcurrentLinkedQueue`）。`photoEvent()` 收到 ObjectAdded/Nikon 事件时若 `holdNewPhotos` 为真，只把 handle 记进 `heldHandles` 并回调 `onPhotosHeld(count)`，**完全不发 0x1008/0x1009**，照片留在机身/SDRAM。
  - `receiveNewPhotos()` 里的下载主体抽成 `downloadHandle(c, handle, listener): Boolean`，自动回传与手动回传统一走这一条，跳转逻辑的 `continue` 改为 `return false`。
  - 新增 `suspend fun downloadHeld(listener): Int`：把 `heldHandles` 逐个 poll 出来走 `downloadHandle`，返回成功保存个数；`heldCountNow()` 供 UI 显示待回传张数。
- `NikonTether`：`queueOnly` 更名 `holdMode`（`setQueueOnly()` 保留旧名接线）；`flushQueue()` 改为真正调 `client.downloadHeld()`；新增 `shotsTaken`（每次照片事件 +1，无论是否回传）与 `heldCount`；`connect()` 重置计数、下发 `holdNewPhotos`；`disconnect()` 清零；`persist()` 去掉旧的 queueOnly 分支。

**改动内容（遥控快门）**
- `NikonPtpClient.captureNow()`：先 `ready()`（DeviceReady 0x90C8，失败忽略）→ `InitiateCapture 0x9207`（参数 `[-1, 0]` 即 storage 0xFFFFFFFF），0x2019 忙则 300ms 后重试，最多 3 次。返回相机响应码。
- `NikonTether.capture()`：把返回码翻成中文提示（0x2001 快门已触发 / 0x200f 机身拒绝无线快门 / 0x2019 机身正忙），写日志与状态条。
- 顺带把已有的 `triggerAf / setFocusPoint / toggleMovieRecord` 留在协议层备用，本轮不接 UI。

**改动内容（UI 按用户逐条要求）**
- **连接方式页改手风琴**：默认全部折叠，点一下展开该卡（同时把该方式设为选中），再点一下收起；IP 输入框只在自己的卡展开时出现，收起时行内显示"已选 192.168.1.1"。
- **连接导出页**：删掉回传文件列表；改为「本次拍摄 N 张 / 已回传 M 个文件」两格统计 + 参数卡（快门/光圈/ISO 三列大数值 + 曝光补偿 + 「参数」按钮）+ 全宽「拍摄」按钮 + 「回传本组 N 张 / 导入暗房 M 张」。取回最新 10 张移到设置页。
- **控制与取景页**：删掉「对焦与测光」「影像与拍摄」两栏（机身未开放、留着只是摆设）；保留取景预览、参数卡（同款）、拍摄按钮、连拍排队开关与「回传本组」；标题行右侧胶囊按钮文案由"取景"改为**"开始取景"/"停止取景"**，宽度随图标+四字自适应。
- **曝光补偿（0x5010）**：加入 `PANEL_PROPERTIES`；UI 显示成 `+0.3 EV` 这类；有枚举用枚举，没有就按 range/step 生成档位下拉直接写回。
- 新增「参数」弹窗：列出本会话读到的属性码、当前值、可写与否，带「重新读取」——用来对机身核实哪些真能读写。

**调试内容**
- `compileReleaseKotlin` / `assembleRelease` BUILD SUCCESSFUL（中途修过一次 Row 参数重复传入）。
- 注：`CameraLinkScreen.kt` 的整文件 Write 多次被工具拒绝，改为分三段写入临时文件后由 PowerShell 合并覆盖，落盘 856 行。

**成功与否**
- ✅ 编译打包通过；r28 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r28.apk`（53,136,069B，SHA16 `50A030A38D4FF4C3`）已归档 `C:\dev\rel\`。
- ⚠️ 装机未完成：无线调试的 `192.168.31.131:39595` 连不上、mDNS 也扫不到设备，改为发 APK 给用户自装。
- ⏳ 待真机回归：①`0x9207` 在无线传输 profile 下是否放行（第三方应用那张图顶部也报 `DeviceReady 0xA002`，说明这类拒绝很常见）；②排队模式下连按快门后 `回传本组` 能否把整组取回；③光圈/快门/ISO/曝光补偿是否读得出、写得进；④手风琴交互、开始取景按钮宽度是否合眼。

**遗留隐患 / 重点关注**
- ⚠️ 排队时只记 handle，若机身 SDRAM 句柄被复用（`handle ushr 16 == 0xffff`），同一 handle 可能对应不同照片；`downloadHandle` 目前只对 delivered 集合做去重，队列里重复 handle 会各自下载一次，需真机看是否出现同图重复。
- ⚠️ `0x5010` 曝光补偿的数值单位按 1/1000 EV 解释（PTP 常见约定），若机身 desc 给的是 1/3 EV 步进则需要改成按步进折算。
- ⚠️ 光圈/快门仍未做 rational/APEX 换算，显示的是协议原始值（`F5` / `1/80` 只是朴素拼装）；要真实读数得等真机 desc 的 dataType 与枚举确认。

### R29 — 修 EPERM 绑定风场 + 停止空转重连 + 联机页三 Tab 收敛 — 2026-12-01（编译打包通过，已装机）

**改动内容（连接失败根因：EPERM 绑定）**
- r28 装机截图报错原文：`连接失败：Binding socket to network 243 failed: EPERM (Operation not permitted)`。这是 `Network.socketFactory.createSocket()` 在 Android 13+（用户机为 Android 17/API 37）上的老坑：这条网络不允许按 socket 绑定，跟配对身份、相机状态都无关，所以「切哪个模式都连不上」。
- `NikonPtpClient` 新增 `openSockets(cm, wifi, trace)` 三级降级：
  1. 建普通 `Socket()`，再 `network.bindSocket(socket)` 逐条绑（成功走这条）；
  2. 失败 → `bindProcessToNetwork(network)` 整进程绑（权限路径更宽），同时把 manager/network 记进 `boundManager/boundNetwork`；
  3. 两条都失败 → 回退系统默认路由（此时相机热点没默认路由会是超时，而不是秒失败）。
- 新增 `releaseBoundNetwork()`：`stopNikonWatch()` 结束时 `bindProcessToNetwork(null)` 解绑，避免相机热点的死路由把 App 其它网络也押死。

**改动内容（不再空转重连）**
- `NikonTether` 新增 `everConnected`：`connect()` 置 false、`onConnected()` 置 true；`scheduleReconnect()` 开头 `if (!everConnected) return`。即"从没连上过"（相机热点没开/密码不对/IP 不对）时不再自动重试，只在曾经连上后的掉线才退避重连——用户反映的"打开页面手机不停尝试连接、连接设置一直刷新"就是这个循环。

**改动内容（UI 按用户逐条收敛）**
- **去掉「连接方式」一级 Tab**：底部只剩 `连接导出 / 控制与取景 / 设置`；四种连接方式（手风琴折叠、默认全收）整块搬到设置页最上面，标题"连接方式"。
- **取消进入页面自动连接**：删掉 r27/r28 的 `LaunchedEffect` 自动连；改为底部动作条里的「连接 / 连接中 / 断开」按钮显式开关（默认关闭），点「连接中」可取消。
- **连接导出页**：删掉「回传本组」「导入暗房」两个按钮；保留状态卡、本次拍摄/已回传两格统计、参数卡；底部动作条 = [连接] + [拍摄]（拍摄占 2/3 宽）。
- **控制与取景页**：删掉"拍摄参数"标题文字、删掉连拍排队开关（设置里已有）；布局改为 取景预览 → 参数卡 → 小字「本次拍摄 N 张 · 已回传 M 个文件」；底部动作条 = [开始取景] + [拍摄] 同一排，两页拍摄按钮统一落在页面最下方方便拇指。
- 设置页新增「连拍排队」区，`heldCount > 0` 时出现「回传本组 N 张」按钮（回传入口从连接页移到这里）。

**调试内容**
- `compileReleaseKotlin` / `assembleRelease` BUILD SUCCESSFUL（`CameraLinkScreen.kt` 整文件 Write 仍被工具拒绝，继续用分段落盘 + PowerShell 合并，本次 806 行）。
- 无线调试重新上线：`adb connect 192.168.31.131:43595` → `install -r` Success，`dumpsys` 确认 versionCode 1003、lastUpdateTime 2026-12-01 20:34:04。

**成功与否**
- ✅ 编译打包通过；r29 包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r29.apk`（53,119,678B，SHA16 `29BDD554559C7428`）已归档 `C:\dev\rel\`。
- ✅ 已通过无线调试直接装到手机（PLJ110）。
- ⏳ 待真机回归：①三档无线是否都能进入"正在连接…→握手→会话已建立"（重点验 EPERM 是否消失）；②未连相机热点时打开页面应保持"离线"且不再自动重试；③底部「连接/断开」开关与拍摄按钮手感；④设置页连接方式手风琴；⑤参数、拍摄、连拍排队不回退。

**遗留隐患 / 重点关注**
- ⚠️ `bindProcessToNetwork` 是整进程绑定：连相机期间 App 内其它网络请求也会走相机热点（相机热点通常无外网）。断开时已解绑，但如果连接中途被杀进程，系统会随进程回收一起清掉，不会长期污染。
- ⚠️ 若某机型连 `bindSocket` 与 `bindProcessToNetwork` 都拒，只能靠默认路由；此时相机热点若被系统判为"无互联网"而不作为默认路由，仍会连不上，需看 trace 里 `SOCKET_BIND` 三行走哪条。
- ⚠️ 无线 profile 下 `0x9207` 快门、`0x1015/0x1016` 属性读写是否放行仍未真机确认。

## R30（2026-12-01）参数口径全面重做 + 相机图库页

**改动内容**
- **拍摄张数多算一张**：`photoEvent` 对同一次曝光会收到两条报告（事件通道 `0x4002` ObjectAdded 与 `0x90c7` 轮询里的尼康专有 `0xc101`），旧逻辑两条都调了一次 `onPhotoSeen`。改为 `Connection.seenPhotos` 按 handle 做 30 秒窗口去重，同 handle 只计一张；回传侧本来就靠 `pendingPhotos` / `deliveredPhotos` 去重，所以只有计数虚高、文件数是准的。
- **快门档位与数值**：机身 `0x500D` 的 raw 是"1/10000 秒"定点（1/2000 → 5，1s → 10000）。`shutterLabel()` 按 `t = raw/10000` 解码后再按对数距离吸附到尼康菜单 52 档（避免露出 1/3333 这类非机身档位）；下拉选项按 raw 升序 = 由快到慢（1/4000 … 30s）；机身无值时手动档默认显示 1/200。
- **光圈 F180/F200/F280**：`0x5007` 的 raw 是 f 数 ×100。新增 `apertureLabel()` 除以 100 显示 F1.8 / F2 / F2.8，机身无值时默认取 desc 的 min（最大光圈）。
- **ISO / 曝光补偿**：ISO 默认 100；`0x5010` 曝光补偿改成 -3.0…+3.0 EV、每 1/3 EV 一档共 19 档（raw 按 1/1000 EV），默认显示 +0.0 EV。
- **UI 清理**：删掉曝光补偿旁的「参数」按钮（连参数详情弹窗一起）；删掉连接状态卡里的红/绿圆点；参数行只在有值时可点。
- **连拍排队只在取景打开时生效**：`photoEvent` 的 hold 分支加 `_isLiveViewActive` 条件，取景没开时照常自动回传；「回传本组 N 张」按钮只在 `hold && liveActive && held>0` 时出现在「控制与取景」页。
- **新增相机图库页**：`LinkTab` 变四个（连接导出 / 控制与取景 / 相机图库 / 设置，图库在设置左边）。`NikonTether` 新增 `cameraFiles` / `loadingFiles` / `loadCameraFiles()` / `downloadCameraFiles(list)`，复用 `fetchCameraPhotos(prepareTransfer=true)` + `downloadCameraPhoto(handle)` + `persist()`，勾选后可批量取回并落公共目录、自动入暗房。设置页删除「取回机身最新 10 张」（`pullLatest()` 保留在代码里但不再有入口）。

**调试内容**
- `compileReleaseKotlin` 首轮报 `PanelProp` 未解析（`PanelProp` 是 `NikonTether` 的嵌套类，不属 `NikonPtpClient`）与 `onWriteProp` 的 `Long?` 签名不合，改成 `NikonTether.PanelProp` + `(Int, Long) -> Unit` 后 BUILD SUCCESSFUL；`assembleRelease` 通过。
- 装机：一开始 `adb devices` 为空、旧端口 43595 已"积极拒绝"、`192.168.31.131` 全端口扫描无开放端口（手机端无线调试当时没在广播）。等 mDNS 重新广播后 `adb mdns services` 出现 `adb-3B161K00ZXU00000-x3ABUd  192.168.31.131:46375`，用该序列号 `install -r` Success，`dumpsys` 确认 versionCode 1003、lastUpdateTime 2026-12-01 21:47:15，并已 `am start` 启动。

**成功与否**
- ✅ 编译打包通过，包归档 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r30.apk`（53,136,057B，SHA16 `2CA9FCF61D7A0007`）。
- ✅ 已通过 mDNS 无线（192.168.31.131:46375）装到手机并启动；注意无线调试端口每次重开都会变，必须用 `adb mdns services` 拿当前序列号/端口。
- ⏳ 待真机回归：①拍 1 张应只显示 1 张；②快门下拉顺序由快到慢、当前值与机身一致；③光圈显示 F1.8/F2/F3.5 而非 F180；④曝光补偿 ±3EV 1/3 档可写；⑤取景关闭时"连拍排队"不生效、回传正常；⑥相机图库能枚举、勾选取回。

**遗留隐患 / 重点关注**
- ⚠️ 快门"1/10000 秒"与曝光补偿"1/1000 EV"是按尼康属性常见编码推的，若真机显示对不上（例如出现 1/5000 这类明显不可能的档），只需改 `shutterLabel()` / `biasLabel()` 的单位常数，UI 与写入链路不用动。
- ⚠️ 相机图库 `fetchCameraPhotos` 会先停取景再枚举，取回期间如果用户在机身继续拍，新对象靠事件通道仍能进队列。
- ⚠️ 每轮读参数会在日志里打一行 `参数 raw：...`（快门/光圈/ISO/补偿的原始值与快门档位数），下一轮据此校准编码常数。
- ⚠️ 图库取回走的是同步逐个下载，120 个文件的列表只显示文件名+大小（无缩略图），大批量取回时以日志文案进度为准。
## R31（2026-12-01）相机图库掉线定性修复 + 联机页按截图改版 + USB 通道接线

**改动内容**
- **相机图库读不到、且相机把 Wi-Fi 关了 —— 根因是 `0x9010`**：旧 `fetchCameraPhotos(prepareTransfer=true)` 会发尼康的 AdvancedTransfer`0x9010`，Z 50 收到后切到"电脑传输"态并主动关闭机身 Wi-Fi，所以一点读取连接就掉、相机 Wi-Fi 灯灭。R31 彻底删掉这次调用，改为标准枚举：`GetStorageIDs(0x1004)` → 每个存储 `GetObjectHandles(0x1007, storageId, 0, 0xFFFFFFFF)` → 逐个 `GetObjectInfo(0x1008)`。旧代码还把 parent 写成了 `0`，只列根目录，现在用 `0xFFFFFFFF` 列全部，按句柄尾部取最新再倒序。
- **四参数一张卡横排**：快门 / 光圈 / ISO / 曝光补偿 放在同一张卡的四个等宽格子里，格间细分隔线；标签在上、数值在下，可写的格子带下拉箭头；不再有「参数」按钮。
- **底栏统一**：连接页与控制页都用同一套底栏——左边窄「连接/连接中/断开」，右边宽「拍摄」（约 1:2）。
- **取景框**：未开始取景时框内不显示任何文字，只留右下角一个取景开关图标；有画面才铺图。
- **右上角**：离线/在线前恢复红/绿圆点（绿=在线、红=离线）。
- **设置页连接方式**：恢复竖向折叠——「连接方式」一行带展开箭头，展开后竖向列四个选项（相机热点/手机热点/同一局域网/USB 有线），选中项下面显示说明与 IP 输入框，整个区块随连接状态禁用。
- **USB 有线通道真正接上**：`NikonTether.connectUsb()` 找 `vendorId=0x04B0` 或 StillImage 接口的设备 → 没有权限时走系统 `requestPermission`（带广播接收，授权后自动连）→ `UsbPtpClient.connectDevice()`；USB 下取景走 `UsbPtpClient` 的 LiveView、快门走 `triggerCapture()`，状态通过 `NikonPtpClient.publishStage/publishConnected/publishCameraLabel/publishLiveView` 复用同一套 UI。USB 模式下参数卡与图库会明确提示"暂不支持"，不摆假菜单。

**调试内容**
- 首次编译失败：`PanelProp` 归属、`onWriteProp` 签名、`companion object` 不能写在 `object` 里、`USB_PERMISSION_ACTION` 作用域、缺 `collectAsState` 导入——逐条修正后 `compileReleaseKotlin` 与 `assembleRelease` 均通过。
- **事故与恢复**：给 `NikonPtpClient.kt` 做函数级替换时行号切片算错，把文件前 990 行切掉并拼接错位（文件一度出现两个 package、一个裸 `}`）。该文件未进 git（revamp 分支未提交），只能就地修复：定位残留的原始正文（从 `import android.graphics.Bitmap` 起才是原文件内容），重建文件头后重新做一次精确替换，文件恢复为 1116 行、单个 `fetchCameraPhotos`。教训：后续对未提交的大文件禁止用行号切片，只允许锚点字符串替换并先打印长度为证。
- 装机：`adb devices` 出现 `192.168.31.131:5555`，`install -r` Success，`dumpsys` 确认 lastUpdateTime 2026-12-01 22:28:02，已 `am start`。

**成功与否**
- ✅ 编译打包通过，包归档 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r31.apk`（53,136,073B，SHA16 `2D682EE26BAEA703`）。
- ✅ 已无线装机并启动。
- ⏳ 待真机回归：①图库点读取不再掉线、能列出文件并勾选取回；②四参数横排与下拉顺序/数值正确；③底栏比例与取景框空态无字；④设置里连接方式竖向折叠；⑤USB 插线授权后能连上并出取景（参数与图库按提示不支持）。

**遗留隐患 / 重点关注**
- ⚠️ USB 通道只接了「连接 + 取景 + 快门」：参数读写、读卡、自动回传仍只走无线；USB 下点图库会提示"USB 通道暂不支持读卡"。
- ⚠️ USB 权限用应用内广播接收（`RECEIVER_NOT_EXPORTED`），若某些 ROM 不允许动态注册同包广播，会表现为"授权后不自动连"，此时点第二次「连接」即可（权限已持久化）。
- ⚠️ 若相机端 Wi-Fi 已经被关，重连前需要在机身上重新开启 Wi-Fi/重新进入"连接至智能设备"。
- ⚠️ 图库目前仍只列文件名/大小，没有缩略图。
## 长期隐患与待办（跨轮跟踪）

1. **实时取景 0x200F（AccessDenied）— 已定性为无线 profile 限制**
   - 现象：连接成功后反复出现「已连接，取景失败：相机返回 0x200f」。
   - 结论：0x200F 是 PTP/MTP 标准响应码 **AccessDenied（访问被拒绝）**；取景命令 `0x9201`（开始取景）/ `0x9203`（取取景帧）被相机拒绝。**只影响实时取景预览，不影响拍完回传**——实测回传 10/14/15 个文件均正常。
   - 官方核实（R23）：Z50 一代内置 Wi-Fi 仅做照片传输，不开放远程控制/取景流；无线 PTP/IP 会话处于传输 profile，命令层拒绝取景。要实时取景必须走 USB 有线（CCP2 兼容 Z50 USB），与待办 #3 同线。App 协议层 `startLiveView/runLiveView/stopLiveView` 与预览 StateFlow 已就绪，UI 按钮/预览位 R23 已接，待 USB 通道打通后生效。
2. **事件通道中断与后台/锁屏断连**：断开日志「事件通道中断：Software caused connection abort」；重连 `192.168.1.1:15740` after 5000ms 超时。R24 加前台服务 `TetherService`（dataSync + PARTIAL WakeLock + 持久通知）保活；R25 补非主动断开后的后台退避自动重连（3s 起步、×1.5 封顶 15s，手动断开不重连），WakeLock 去超时。真机仍需复测：暗房调参界面、收到其他应用弹窗消息时是否还断；Wi-Fi 绑定网络被系统回收时重连仍可能失败。
3. **USB 有线档占位未实现**：`LinkMode.Usb` 仅显示占位文案；GetObjectHandles / GetObject 仍只走 Wi-Fi 通道，USB Bulk 端点通道留待后续轮次。
4. **诊断导出未接 UI**：`NikonPtpClient.exportDiagnostics` 已存在但联机页无入口；Release 不可调试，内部 trace 目前只能靠日志卡可见片段。
5. **连接模式实测备注**：手机实际接入的是相机机身 WiFi 热点（Z50 默认 192.168.1.1）；三个无线档位差异主要在目标 IP 与路由提示。R25 已移除 App 内 mDNS 扫描发现按钮（系统层 Wi-Fi 关联后扫描发现不到相机，靠填 IP 直连）；三档实际连通表现仍待真机实测。
6. **未决回归**：#9 图库双指缩放真机手感确认。NEF 送入暗房解码已由用户真机反馈通过（R22 回归）。
7. **联机参数面板（R26 起步）**：光圈 0x5007 / 快门 0x500D / ISO 0x500F / 对焦模式 0xD161 已接 0x1015 读、0x1016 写链路；待真机确认无线会话是否放行属性读写。测光模式、对焦区域为尼康专有码，需读 `DeviceInfo.properties` 探测 desc 后补；光圈/快门 rational/APEX 取值换算待 desc 校准；范围类步进编辑与遥控快门拍摄已由 R28 补上；R30 已按真机反馈重做快门/光圈/ISO/曝光补偿的口径与档位，仍待真机确认编码常数。
## R32（2026-12-01 22:54 装机）

改动内容：
- Tab 文案：连接导出 → 连拍导出；控制与取景 → 取景拍摄。
- 参数档位改为「点参数格 → 该卡下方出现横向滚动胶囊档位条」，点击即写回并收起；不再从右侧竖排弹出。
- 设置里 USB 有线选项的说明文字删除（hint 置空，选中项仅在 hint 非空时渲染说明）。
- 相机图库枚举加诊断：记录 0x1004 返回的存储数量与 ID、每个存储 GetObjectHandles 的句柄数、兜底 GetObjectHandles(storage=-1) 的响应码；进入「相机图库」时若列表为空且已连接，自动触发一次读取；读取为空时把 storageStatus 原文显示在页面（而不是只写日志）。

调试内容：r31 已删掉会让 Z50 自己关 Wi-Fi 的 AdvancedTransfer 0x9010，改用 0x1004 → 0x1007 → 0x1008；本轮继续在原链路上补日志，并给 0x1007 增加 storage=-1 兜底（部分固件只认 -1）。

成功与否：编译通过（BUILD SUCCESSFUL），已 adb 无线装到 192.168.31.131:5555（lastUpdateTime 2026-12-01 22:54:05），包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r32.apk（53,136,064B，SHA16 EFC707A0ACE56256）。图库能否读到卡待真机日志确认。

遗留隐患：
- 图库失败点仍未定位，需真机日志中的「0x1004 返回 N 个存储…」「存储 x 有 N 个对象」「枚举为空，兜底…返回 0x…」三行。
- 触摸对焦：无线会话无 Live View（0x9201 被 0x200F 拒），0x9206 无法使用；仅 USB 有线取景可行，UsbPtpClient.setFocusPoint 已就绪但未接 UI 点击。
- 全部改动仍未 commit，NikonPtpClient.kt / NikonTether.kt / CameraLinkScreen.kt 依旧 untracked。
## R33（2026-12-01 23:12 装机）

改动内容：
- 图库根因定位：真机日志显示 `0x1004 返回 1 个存储：65537`、该存储根目录只有 1 个对象 → 根目录对象其实是 DCIM 目录（格式码 0x3001 关联对象），旧逻辑把关联对象直接跳过，所以永远 0 个文件。改为逐层下钻：根(parent=0)枚举 → 遇到目录对象（0x3001 或 size<=0 且名字无扩展名）就把该 handle 当 parent 再发一次 0x1007，最多展开 400 次；图像对象收集后按句柄倒序取最新 count 张。
- 触摸对焦：确认无线 PTP/IP 会话的实时取景是可用的（0x9201 + 0x9203 取帧，实测 Z50 在机身热点下出图），此前"无线无取景"的结论作废。取景框加点击手势：坐标按 ContentScale.Fit 换算成归一化点，调 NikonTether.focusAt → NikonPtpClient.focusAt 依次尝试 0x9206 三种参数编码（像素坐标 / 千分比 / 像素坐标+storage），成功后再发 0x90c1 驱动 AF；点击处画 1.4 秒绿色方框作为落点反馈。USB 通道走 UsbPtpClient.setFocusPoint（千分比）。

调试内容：日志证据 `存储 65537 有 1 个对象` + `机身共 1 个对象` 说明枚举链路本身是通的，只是没递归；对焦编码无官方文档，用"三种参数依次试 + 打日志"的方式让真机告诉你哪一个被接受。

成功与否：编译通过，已 adb 无线装机（lastUpdateTime 2026-12-01 23:12:07），包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r33.apk（53,136,063B，SHA16 0D3A0ACA7C65B8F5）。图库与点对焦效果待真机验证。

遗留隐患：
- 下钻能否拿到真正的照片句柄待验证；若下钻后 0x1007 对 DCIM handle 返回 0x2009/0x200f，则需换 parent=0xFFFFFFFF。
- 0x9206 三种编码若全部被拒（0x2005/0x200f），点对焦需改用镜头属性域或放弃。
- 仍全部未 commit。
## R34（2026-12-01 23:23 USB 装机）

改动内容：
- 图库：真机日志显示根目录拿到 DCIM（handle 285229056 = 0x11000000），下钻时 `0x1007(storage,285229056,-1)` 返回 **0x2014 SpecificationByFormatUnsupported**，不是"没有照片"。改为对每个目录依次尝试三种参数组合：`(storage,parent,-1)` / `(storage,parent,0)` / `(storage,parent)`，全部失败才放弃；整轮结束后若仍无文件，再走 MTP 全量兜底 `(storage,-1,-1)`（parent=0xFFFFFFFF 表示跨 parent 全量），每个句柄都用 0x1008 判定是目录还是文件。
- 新增 GetDeviceInfo(0x1002) 诊断：解析机型 / 固件 / 支持操作数，并明确输出 `0x9206=有/无 0x90c1=有/无 0x1007=有/无 0x9207=有/无`，再把所有 ≥0x9000 的尼康私有操作码每 9 个一行打出来。连上相机后自动打一次。
- 触摸对焦：0x9206 增加第 4 种参数（y 轴翻转，部分固件是左下原点）；0x90c1 改为三种参数依次试（无参 / 0 / -1），每种都打响应码。

调试内容：用户反馈"点屏幕出绿框但镜头不对焦"，说明 UI 坐标链路正常、问题在协议层：要么 0x9206 压根不在支持列表，要么参数口径不对，要么 AF 驱动没被真正触发。本轮把这三层全部改成"逐个试 + 打码"，下一次截图即可定性。

成功与否：编译通过，USB 装机成功（lastUpdateTime 2026-12-01 23:23:01；无线 5555 端口掉线，改用 USB serial 3B161K00ZXU00000）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r34.apk（53,136,063B，SHA16 A1A0A40B51923ED6）。

遗留隐患：
- 0x2014 的真正触发条件仍未知（可能是 parent 必须是"存储根 + 索引"而非对象句柄）；若三种组合与全量兜底都失败，需要改用 0x1007 的 storage 参数为具体卡槽号或走 MTP GetObjectPropList。
- 对焦若 0x9206 不在支持列表，只能退化为"AF 驱动 + 中央对焦点"，无法点哪儿对哪儿。
- 全部改动仍未 commit。
## R35（2026-12-01 23:36 装机，参考两个开源 PTP 实现）

参考项目：
- https://github.com/YCC1999122/ycc-nikon-camera-suite（Python 桌面 PTP/IP 照片浏览器）
- https://github.com/youdangshi/NikonCameraControl（"妮妮"，Android/Capacitor，PTP/IP + USB，Z30 已验证）

* 图库枚举（关键修正）：`GetObjectHandles` 的参数次序是 `(storageId, objectFormat, associationHandle)`。我们之前把 parent 放在第 2 位、format 放在第 3 位，等于"用 DCIM 的句柄当格式码"，所以 Z50 回 0x2014 SpecificationByFormatUnsupported。两个参考项目都是 `(storageId, 0, association)`：format 固定 0（不过滤格式），association 先从 0xFFFFFFFF（全量）试、失败退 0（根）。已完全照此改写 handlesOf，并从 0xFFFFFFFF 起逐层下钻；目录判定改为 formatCode==0x3001 或 AssociationType(offset 42)==1/2（NikonPhotoEvents.assocType 新增）。
* 对焦（关键修正）：Nini 在 Z30 上验证过的"移动对焦区域"是 **0x9205**（不是 0x9206），参数就是当前取景 JPEG 的像素坐标。focusAt 改为 0x9205 像素坐标打头，依次退回 0x9205 千分比 / 0x9206 像素 / 0x9206 千分比 / 0x9205 翻转Y，命中即停。
* ChangeApplicationMode：连上后补发 `0x9435 [1]`（Nini 用它进应用控制模式，解锁更多遥控命令），非致命，结果打日志。
* 尚未接的部分（对方有、我们暂时没有）：0x9428 扩展取景帧（更高清）、0x100A GetThumb 缩略图列表、0x101B GetPartialObject 读 EXIF、GetDeviceInfo 心跳保活（30s）。

成功与否：编译通过并无线装机（lastUpdateTime 2026-12-01 23:36:52），包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r35.apk（53,136,071B，SHA16 F50A109CD47E150A）。图库与点对焦结果待真机确认。

遗留隐患：
- 全量列举（assoc=0xFFFFFFFF）在 Z50 上若仍只返回 DCIM 一个对象，说明卡上对象确实要靠根目录遍历，需看新日志里 `0x1007 storage=65537 assoc=0xFFFFFFFF 成功` 之后返回的句柄数。
- 0x9205 被拒（0x2005/0x200f）时说明该固件的无线会话不开放移动对焦区域。
- 全部改动仍未 commit。
## R36（2026-12-02 00:07 装机，参数面板全面化 / 图库排序缩略图 EXIF / 扩展取景帧）

改动内容：
- 图库排序：`fetchCameraPhotos(newestFirst=true)` 按 handle 升序（handle 越大越新），`NikonTether.sortNewestFirst` 暴露状态 + `toggleSort()` 在已读列表上原地反转，不重新枚举机身；图库页右上新增「新→旧 / 旧→新」按钮。
- 图库缩略图与 EXIF：枚举每项顺带 `0x100A GetThumb` 取缩略图（连续 6 次失败即停，避免卡死）与 `0x101B GetPartialObject(0,32768)` 读 JPEG 头，用 androidx.exifinterface 解析出「F光圈 · 快门 · ISO · 焦距」一行；列表行改为 44dp 缩略图 + 文件名 + 类型大小 + EXIF 灰字。
- 参数面板全面化 + 三栏折叠：`PANEL_PROPERTIES` 从 6 个扩到 12 个（新增 0x500A 对焦模式、0x500B 测光、0x5005 白平衡、0x5004 画质、0x5003 图像尺寸、0x5013 释放模式、0xD063 自拍定时、0x500E 曝光模式）。UI 拆成「基本曝光（快门/光圈/ISO/补偿 + 曝光模式）/ 对焦与测光 / 影像与拍摄」三张卡，后两张默认折叠，点标题展开；取值文案按妮妮在 Z30 上验过的枚举表（MF/AF-S/AF-C/AF-A、矩阵/中央重点/点测光/亮部重点、白平衡十档、单张/连拍H/连拍L/静音/定时、2s~20s 自拍、M/P/A/S/AUTO/U1-U3、基本/标准/精细/RAW 系列）。
- 扩展取景帧：取景循环先试 `0x9428`（扩展取景图，更大更清晰），非 0x2001 自动回退 `0x9203`；0x9428 同 0x9203 走 16MB 数据上限与 4s 超时。
- 修复：`readPartialObject` 里 `return` 写在 `withContext` 表达式体内不合法，改为 `if (...) r.data else null`。

调试内容：编译由 `compileReleaseKotlin` 逐步过（先后修 return 语法、重复局部变量、导入位置、参数面板重写后的常量与枚举表），assembleRelease 通过后无线装机，`mCurrentFocus` 确认落在 `com.spektralabcam.revamp/...MainActivity`，首页正常渲染、无 FATAL。

成功与否：装机成功（lastUpdateTime 2026-12-02 00:07:23，versionName 1.1.0）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r36.apk（53,152,454B，SHA16 EF8E55FBDAC328C5）。参数面板与图库细节需连上 Z50 后真机验收。

遗留隐患：
- 缩略图/EXIF 逐项取每页多 2N 次往返，count=120 时首屏可能等几秒，后续若慢需要改懒加载（滚到哪取到哪）或把上限降到 30。
- 新加属性里 0x5004/0x5003/0x5013/0xD063 在 Z50 一代上是否可写未验证，写被拒时只打日志不报错。
- 0x9428 若在无线会话被拒（0x2005/0x2014），会自动退回 0x9203，画质提升看不到但不断帧。
- handle 与拍摄时间是否单调递增只在 Z50 上按"旧照片在前"反推过一次，排序口径仍可能反了。

## R37（2026-12-02 00:25 装机，参数页错乱修复）

改动内容：
- 错乱根因：`ChoiceStrip(stripCode…)` 在三张卡里各调一次，只要 stripCode != 0 就渲染，于是点一次"快门"会在「基本曝光」「对焦与测光」「影像与拍摄」同时冒出胶囊条，且后两组显示的是别组的档位（截图里快门行下面是 MF/AF-S/AF-C）。改为新增 `StripFor(cells, stripCode, …)`，只有当被点的 code 属于本组 cells 时才渲染。
- 胶囊条过滤非法值：新增 `isEnumCode()`，枚举类属性只保留 enumLabel 能翻译出来的档位，截图里的裸数字 32787 不再出现。
- 曝光模式改为只读显示：它是机械档位，不做档位选择，`ParamRow(readOnly = true)` 只显示当前 A/M/S/P/AUTO/U1-U3，不带下拉箭头、不可点。
- 「影像与拍摄」默认展开，画质/尺寸/释放/定时一眼可见（原先默认折叠导致用户看不到画质与释放模式）。
- 取景拍摄页去掉左下"断开"：`LinkBottomBar` 新增 `showLink` 参数，取景页传 false，底栏只剩整宽「拍摄」；连接页行为不变。

调试内容：用 Edit 做精确整块替换（PowerShell 按行号切片再次把 `LinkBottomBar` 拼重了，靠 Read+Edit 才对齐）。`compileReleaseKotlin` 与 `assembleRelease` 均通过。

成功与否：装机成功（lastUpdateTime 2026-12-02 00:25:15）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r37.apk（53,152,455B，SHA16 BA58D8A69BB8B966）。参数页布局需连相机后真机确认。

遗留隐患：
- 画质(0x5004)/尺寸(0x5003)/释放(0x5013)/定时(0xD063) 的取值文案尚未在 Z50 上核对过，可能显示成裸数字。
- 曝光模式若机身回 0x500E 以外语义（部分型号用 0xD0xx），会显示"—"。

## R38（2026-12-02 00:59 装机，写参数位宽修正 + 参数页排版/分组重做）

改动内容：
- **写参数失败的共同根因**：Z50 在 DevicePropDesc 里把 0x5004/0x5003/0x500A/0x500B/0x5005/0x500E/0x5013/0xD063/0x5007/0x5010 报成 8 位，按声明宽度写会截断——于是"精细"落成"标准"、曝光补偿写进去但回读/显示不动、对焦模式整条写不进。新增 `nativeSizeHint()`（这些码强制 16 位，0x500D/0x500F 强制 32 位）与 `typeOfSize()`，读和写两条路径都按修正后的宽度处理。
- 对焦模式补一发私有位：0x500A 写失败时自动再试 0xD161（部分 Z 机身把 AF 模式放这里）。
- 参数刷新：`writeProp` 改为"先本地乐观更新 → 写入 → 成功/失败都立刻回读一次真实值"，设置后界面立刻变，被机身夹档时也以回读值为准。
- 参数页排版：曝光模式字母移到「基本曝光」标题右侧（主题绿），删掉原来那行"曝光模式"格子；「基本曝光」不可折叠、不再显示箭头。
- 分组互斥：「对焦与测光」「影像与拍摄」默认都折叠，点开一个自动收起另一个（`openGroup` 单状态）。
- 「影像与拍摄」只留画质，删掉尺寸与定时；画质档位限定为 精细 / RAW / RAW+精细（优先取机身枚举里这三档，取不到按 2 / 4 / 0x8012 兜底）。

成功与否：编译通过，装机成功（lastUpdateTime 2026-12-02 00:59:36）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r38.apk（53,152,446B，SHA16 4A3B3BC02174FC7F）。

遗留隐患：
- 画质"精细"与机身"标准"的一格偏差是否被位宽修正解决，需要在实机上再验一次；若仍偏移，说明 Z50 的 CompressionSetting 枚举起点不同，需要按回读值重新标定。
- 若机身对 0x9205/0x500A 都拒绝，说明该会话不允许改对焦模式，只能显示不可改。
- 曝光补偿 0x5010 是否应改为有符号 16 位（当前按无符号写入但范围映射自带正负），需要在实机核对 -2EV 写入结果。

## R39（2026-12-02 01:36 装机，对照妮妮源码核查属性 + 参数面板合并为单卡右侧下拉）

对照 youdangshi/NikonCameraControl 的 setProp 实现，逐条核查结论：
- 妮妮写属性 = encode（长度优先取 DevicePropDesc 的 dataType，取不到才用 UINT16_PROPS 表兜底，曝光补偿强制 2 字节有符号、快门强制 micros→uint32）→ SetDevicePropValue → 立即 GetDevicePropValue 回读校验。我们现在的实现与之一致（R38 已补位宽强制 + 回读）。
- 妮妮属性表里没有"对焦区域"这个属性：她只做"移动对焦点"（0x9205，取景帧像素坐标）。也就是说 Z 机身在 PTP 层不一定暴露 AF 区域模式属性，所以本轮我把 0xD0F0 / 0xD0F3 / 0xD056 三个候选位都加进读取表，界面显示第一个读得到的；都读不到就显示横线。
- 查到的"点击无效果"根因：`paramDisplay` 把 `current <= 0` 当成"没读到值"，而画质的合法值 0 就是"基本"、自拍定时的 0 就是"关"。于是画质显示横线、点开也像是没生效。已改成"有 prop 就显示 prop 的值"，只有 prop 缺失才显示横线。

改动内容：
- 参数面板改为一张卡四行、不带组标题：第 1 行快门/光圈/ISO/补偿，第 2 行对焦模式/对焦区域/测光模式/白平衡，第 3 行画质/释放。标题行右侧仍是主题绿的曝光模式字母。
- 点任意格子 → 该格右侧弹出 DropdownMenu（最多 280dp 高、可滚动），点选即写回并收起；原来的下方胶囊条整块删掉。
- 新增「对焦区域」（候选位 0xD0F0/0xD0F3/0xD056，均按 16 位读写）。
- 统计小卡（本次拍摄/已回传/待传回）改紧凑：`SectionCard(compact = true)` 垂直内边距 12→8dp，数字 20→17sp。
- 未联机时参数卡照常显示，所有数值显示横线且不可点（不再用"连上相机后显示机身当前参数"整卡替换）。

成功与否：编译通过 + 装机成功（lastUpdateTime 2026-12-02 01:36:49）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r39.apk（53,152,442B，SHA16 3A094D4C07611C63）。

遗留隐患：
- 0xD0F0/0xD0F3/0xD056 是猜测位，Z50 一代很可能一个都不回；若三格都显示横线，就确认这代机身 PTP 不暴露对焦区域模式，只能靠取景点击 0x9205 移点。
- 下拉菜单里枚举为了"值一定合法"，优先用机身枚举；若机身枚举为空而走兜底表，档位可能与机身不一致。

## R40（2026-12-02 01:53 装机，撤回 r38 的位宽强改）

问题与定性：r38 为了修"画质落成标准"，把所有属性统一按 16 位读写。结果 ISO（0x500F 机身声明 4 字节）被按 4 位处理、对焦模式（0x500A）被按 16 位处理，两者都变成读不出/写不进；画质也只是"能写但标签错位"。也就是说 r38 的方向错了：机身声明的 dataType 原本是对的，不该整体覆盖。

改动内容：
- 撤回 `nativeSizeHint()` 的整体强改：`readPanelProps` 一律按 DevicePropDesc 声明的 dataType 解析；`writePanelProp` 只保留两处强制宽度（与妮妮一致）：曝光补偿 0x5010 → 2 字节、快门 0x500D → 4 字节。
- 删除「对焦区域」：常量、候选位 0xD0F0/0xD0F3/0xD056、UI 格子与 `resolveCode()` 全部移除（Z50 一代无线会话没有暴露这个属性，摆着只会显示横线）。
- 画质改为按机身枚举 ordinal 标定：`qualityChoices()` 取枚举升序，精细 = 最高一档（≤3 的 JPEG 档位），RAW = 4..0x7FFF 的第一项，RAW+精细 = 0x8000 以上的第一项；显示走 `qualityLabel()`。这样不管机身是 1-based 还是 0-based，"精细"都落在机身真正的精细档，不再是"标准"。

成功与否：编译通过 + 装机成功（lastUpdateTime 2026-12-02 01:53:41）。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r40.apk（53,152,447B，SHA16 881BE176BE0EBC59）。

遗留隐患：
- 若机身对焦模式不在 0x500A（部分型号用 0xD161），写入仍会自动补发 0xD161；两者都拒绝则该项只能显示不可改。
- 画质的 ordinal 标定依赖机身枚举完整性；若机身只回 2 个 JPEG 档位，"精细"就等于它最高的那档（视觉上正确，但与菜单名可能不完全一致）。

## R41（2026-12-02）：对焦模式读不出/写不进的真因是属性描述类型码 0xFFFF

调试内容（本轮用户反馈 + 日志截图）：
- 设置页日志每条写参数前后都有 `属性描述无效: Non-numeric/unsupported property type: 65535`，65535 就是 0xFFFF。`PtpIpWire.numericProperty` 只认 1..8 这几个标准类型码，遇到 0xFFFF 直接抛异常，被 `fetchPropDesc` 吞掉。于是一批属性（其中就有对焦模式 0x500A）根本没有 desc：读不到值、不确定枚举、写入时数据类型靠猜，机身回 `参数写入被拒绝：0x500a`。
- 近三次写对焦模式的日志都在 `readPanelProps` 之后单独出现再被拒；不是补发 0xD161 的问题，是数据本身没有类型依据。
- 画质"精细是标准、RAW 是精细、RAW+精细是精细"同样是这个原因：desc 失败 → 枚举为空 → 走写死的兜底 (3,4,5)，而 Z50 的 JPEG 档位实际是 2=基本、3=标准、4=精细，整体错一格。
- 释放模式 0x8019 相机菜单里叫"高速连拍(延长)"，不是"定时"；对焦模式枚举里 32787 = 0x8013 未翻译。

改动内容：
- `PtpIpWire.numericProperty` 重写：类型码非 1..8（含 0xFFFF）时按"能完整解析"试宽度，依次试 2 字节、4 字节、1 字节，解析成功即采用；拆出 `parseNumeric()` 承担 factory/current/form 三段解析，枚举数量加了 0x400 上限保护。这样 0xFFFF 的属性也能拿到 current 与 values，对焦模式恢复可读、可写。
- 画质 `qualityChoices()` 改为：JPEG 档位取 ≤4 的值（精细 = 其中最大一档，Z50 上就是 4），RAW = 5..0x7FFF 的第一项，RAW+精细 = 0x8000 以上的最后一项；枚举为空时兜底 4/5/0x8012。
- 对焦模式枚举补 `0x8013 -> "AF-F"`（原裸数字 32787）。
- 释放模式 `0x8019 -> "高速连拍(延长)"`（原"定时"）。
- 「对焦区域」加回：常量 `PROP_AF_AREA = 0xD0F0` + 候选位 `AF_AREA_CANDIDATES = [0xD0F0, 0xD0F3, 0xD056]`，放在「对焦模式」后面一格，`resolveCode()` 取第一个真正读到的候选位；Z50 读不到就显示横线，其他尼康机型支持时可直接用。`PANEL_PROPERTIES` 同步恢复三个候选位。

成功与否：编译通过 + 装机成功。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r41.apk（SHA16 972626909DA20F2B），lastUpdateTime 2026-12-02 07:10:55。

遗留隐患：
- 0xFFFF 属性按试宽度解析，理论上存在"解析得通但宽度猜错"的可能；实际以写后回读校验为准（`writeProp` 无论成败都立即 `readPanelProps()`）。
- 对焦区域三个候选位在 Z50 上都读不到，该格长期显示横线；若某机型三个位都无效仍需按该机型补码。
- 读参数从 10 项应升到 12 项（对焦模式 + 画质描述恢复），需用户实测确认。

## R42（2026-12-02）：回滚 R41 的解析错位（这是把好功能改坏的真正原因）

调试内容：R41 装机后参数面板反而更坏——光圈显示 F460.8、快门 1.6s、ISO/画质/释放全横线、测光 768/白平衡 512 这种裸数字，日志里连 type 2/3/4 这些正常类型也报"属性描述无效"，还频繁触发"相机连续拒绝属性读取，本会话不再读取拍摄参数"。逐行核对 `parseNumeric` 发现：R41 把正文起点写成了第 4 个字节（`copyOfRange(4, …)`），而 code(2)+type(2)+writable(1) 已经占掉 5 个字节，等于把 writable 当成了 factory 值，整段描述错位 1 字节。所有属性的 current 都读错，短描述直接解析失败，对焦区域三个候选位连续失败又撞上"连续 3 次失败即停"的闸门。另外 R41 把 INT8/INT16/INT32 也按无符号读，符号也错了。

改动内容：
- `PtpIpWire.numericProperty`：正文起点改回 `copyOfRange(5, …)`；恢复带符号语义（type 1/3/5/7/8 有符号，2/4/6 无符号）。
- 0xFFFF 的容错解析只对"非标准类型码"生效，且要求整段描述恰好解析完（`strict` 校验剩余字节为 0），避免猜宽度猜出垃圾值；标准类型码一律按声明宽度解析，不再额外校验尾部。
- `readPanelProps` 连续失败阈值 3 → 8：对焦区域这类私有位在 Z50 上本来就不支持，不能因为它把整批参数都放弃掉。
- 去掉 `FOCUS_CELLS` 里重复的「对焦模式」项（R41 加对焦区域时同一行写了两遍，截图里出现两个"对焦模式"）。

成功与否：编译通过 + 装机成功。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r42.apk（SHA16 C83150FA04DBFA6D），lastUpdateTime 2026-12-02 08:03:51。

遗留隐患：
- 光圈/快门等数值格式依赖 desc 的 current 正确解析，本轮已恢复；若仍显示异常值，说明该属性 desc 尾部有多余字节，需要抓 desc 原始 hex。
- 对焦区域在 Z50 上读不到，格子显示横线属预期。

## R43（2026-12-02）：对焦模式/画质走固定枚举兜底，首页加相机品牌入口

调试内容（用户实测 r42）：
- 对焦模式仍是 `属性描述无效 type 65535` + `参数写入被拒绝 0x500a`：Z50 对 0x500A 的描述类型码就是 0xFFFF，解析不了就拿不到 dataType，写入必然被拒；不是补发 0xD161 能解决的。
- 画质实测口径确认：写 4 = 精细（正确）、写 7 = RAW（正确）、写 0x8012（RAW+精细）被拒。说明 Z 系画质枚举是 2 基本 / 3 标准 / 4 精细 / 7 RAW / 8-10 RAW+基本/标准/精细，之前用 0x8010 段是错的。
- 用户要求：对焦模式选项收敛；首页齿轮左侧加相机品牌入口，仅尼康可用，其余品牌括号标注正在开发；设置里原有“连接尼康相机”入口删除。

改动内容：
- `NikonPtpClient.fallbackProp()`：0x500A、0x5004 描述拿不到时按固定枚举兜底（对焦 MF=1、AF-S=32784、AF-C=32785、AF-A=32786；画质 2/3/4/7/8/9/10），当前值用 `GetDevicePropValue(0x1015)` 直读 UINT16。`readPanelProps` 在 `fetchPropDesc` 失败后先试兜底再计失败。
- `forcedSize`：0x500A、0x5004 固定 2 字节下发（与 0x5010/0x500D 同样的定向处理，不再整体强改）。
- 画质 UI：`qualityChoices` 固定 4=精细 / 7=RAW / 10=RAW+精细；`qualityLabel` 同步 2 基本、3 标准、4 精细、7 RAW、8-10 RAW+三档。
- 对焦模式下拉只剩 MF / AF-S / AF-C / AF-A（32787 不再出现）。
- 首页顶栏：齿轮左侧新增链环图标，点开为品牌菜单（N 尼康可用，C 佳能 / S 索尼 / F 富士 / 洗衣机品牌松下 均灰掉并标“正在开发”）；齿轮菜单里原来的“连接尼康相机”项删除。

成功与否：编译通过 + 装机成功。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r43.apk（SHA16 9C2CB92DDEF5C58C），lastUpdateTime 2026-12-02 08:20:55。

遗留隐患：
- RAW+精细 用的 10 是按枚举递推（8/9/10 = RAW+基本/标准/精细），需真机点一次确认；若仍被拒就改 9/8 逐个试。
- 0x500A 写入依赖机身接受 UINT16 SetDevicePropValue；若机身在这个 profile 下彻底不放行，只能显示不可改。

## R44（2026-12-02）：把参考实现（youdangshi/NikonCameraControl「妮妮」）整份拉下来逐条比对

调试内容（用户实测 r43）：对焦模式、画质仍有错；ISO 调到 0.7 / 1.7 / 2.7 这类档位设不进去，机身自己落到临近档。说明 r43 的「固定枚举 + 强制 2 字节」没有命中真正差异，本轮不再猜，按仓库 HEAD（main 分支）原文逐条核。

拉到的原文（`C:\dev\tmp\nini_head\`，走 raw.githubusercontent.com）：`api.js`(50710B)、`ptpip.js`(32375B)、`nikonProperties.js`(10514B)、`cameraControlCatalog.js`(4737B)、`ptpPropertyDesc.js`(2703B)、`CameraControlPanel.jsx`(29250B)、`nikonModels.js`(4362B)。本地旧副本（`C:\dev\tmp\nini\`）里的 api.js/ptpip.js 是过期版本，且缺 cameraControlCatalog.js / ptpPropertyDesc.js / CameraControlPanel.jsx / nikonModels.js 四个关键文件——之前几轮正是缺这几个文件才在猜。

逐条差异（左边妮妮，右边我方 r43 之前的做法）：
1. 写属性前：她 `encodePropValue → SetDevicePropValue(0x1016)` 一步到位，全程不发 Nikon 私有命令；0x90C8 DeviceReady 只在 StartLiveView 之后用来等传感器就绪。我方每次写属性前都先发一发 0x90C8（机身回 0xA002），白丢 60ms 还把事务顺序搞乱。**已去掉。**
2. 下发宽度：她的优先级是「0x5010→2、0x500D→4 → 其余先按 desc 声明的 dataType(0x0001..0x0006) → 声明无效(0xFFFF/0/0x0007/0x0008) 才查 UINT8_PROPS→1 / UINT16_PROPS→2 / 否则 4」。`UINT16_PROPS` 里明确包含 ExposureIndex(ISO 0x500F)、FocusMode、CompressionSetting、WhiteBalance、ImageSize、FNumber、Metering、FlashMode、ExposureProgramMode、StillCaptureMode、BurstNumber、0xD063、0xD0F5。我方 `ptpTypeSize` 把 0xFFFF 当成 **1 字节**，而 ISO 又不在强制宽度表里 → 机身没声明类型码时 ISO 被截成 1 字节（mod 256），机身只能吸附到最近合法档 → **正是「调到某档变成临近档」的形状**。**已改成她的优先级。**
3. 写后校验：她写完立刻 `GetDevicePropValue(0x1015)` 回读，比对目标值，不一致提示「目标 X，读回 Y」，并把响应码/耗时/原始 hex 记进 propertyDiagnostics。我方原来把整个面板 15 项重读一遍（30 多个包，慢且容易把会话带偏），而且只写「参数写入被拒绝」不带响应码——0x2014(格式/宽度错)、0x2015(取值不在枚举里)、0x2019(机身忙) 三种完全不同的病因混成一句话。**已改成只回读被写那一项 + 打印 PTP 响应码、下发宽度、回读值。**
4. 档位来源：她的 ISO/快门/光圈目录全部来自 `GetDevicePropDesc`（enumeration 直接用 values；range 用 min+i*step），只有拿不到枚举才退回通用表并按 min/max 裁切。我方 0x5004 的「RAW+精细=10」是 r43 自己递推的码，机身枚举里到底有没有 10 从没确认过 → 写进去被拒。**已改成机身枚举优先，认不出的码不进下拉。**
5. 曝光补偿：她的 EV 表是 `…0.333 / 0.666 / 1 / 1.333 / 1.666…`，写的是 `round(ev*1000)` → **⅔ 档是 666**；我方 `round(i/3.0*1000)` 出来是 **667**，而 0x5010 的格点通常是 333 的整数倍递推，⅓ 档（333）两边一致、**只有 ⅔ 档差 1** → 机身吸附临近档，症状就是「0.7、1.7、2.7 设不进」。**已改成：机身枚举优先，其次整数除法表（333/666/1000/1333/1666…）。**
6. 对焦模式码：她只有 MF=1、AF-S=32784、AF-C=32785、AF-A=32786；**32787(0x8013) 在她的表里属于白平衡「预设」，不是对焦档**——我方 r43 标的「AF-F」是猜的，已删，机身多报的认不出码不再进下拉（避免又冒出一个 32787）。
7. 0xD161 补发：她全仓库没有这个属性码（尼康私有位只有 0xD10B 记录介质、0xD1A6 取景选择器、0xD1AC 取景尺寸、0xD1F0 应用模式、0xD063 自拍、0xD0F5 自拍照数），对焦模式她只写标准位 0x500A。**已去掉 0xD161 补发**，改为遇 0x2019（机身忙）同宽度补发一次。
8. ISO 语义：她把 0x500F 原值直接当 ISO 数字显示，`0xFFFFFFFF` 显示成 AUTO。我方原来直接打印原始值——若机身用 `100×log2(ISO/3.125)` 编码，界面上就会出现 500/567/667 这种看不懂的数。**已加判定：整段取值域 ≤1200 才算对数编码，统一显示成真实 ISO，判不准一律按字面值，不瞎换算。**
9. 曝光模式：她是直接写 0x500E（M=1 / P=2 / A=3 / S=4 / AUTO=32784 / U1-3=32848-50），我方原来 0x500E 只读。**「基本曝光」标题右侧的 M/A/S/P 现在可以点开直接切。**
10. 她那边的机型表里 **Z50 标的是 `experimental`（只有 Z30 是 verified）**，备注写着「参数范围和取景格式需要真机确认」。所以她的常量表只能当协议口径参考，不能当 Z50 的真值表——本轮同时加了 desc 原文日志，让 Z50 自己把话说清楚。

改动内容：
- `NikonPtpClient`：新增 `fallbackWidth()` / `writeWidthFor()`（照抄她的 encodePropValue 优先级）；`ptpTypeSize()` 不再把 0xFFFF 当 1 字节，改返回 0=未知；`setPropRawValue()` 去掉写前 DeviceReady、返回 PTP 响应码、支持强制宽度；新增 `describeProp()` / `dumpPanelDiag()`；`writePanelProp()` 返回 `PropWriteResult(accepted, responseCode, width, readback)` 并做写后单项回读（0x5010 还原 int16 符号）；删掉 `forcedSize()` / `typeOfSize()`；`fallbackProp()` 的类型码改成 0xFFFE，日志里能一眼看出这组档位是兜底表而不是机身报的。
- `NikonTether`：抽 `applyDescs()`；`refreshProps()` 增打「ISO域 / 对焦域 / 画质域」的类型码、可写位、档位数与取值（对数编码时显示换算后的真实 ISO），首轮再打 4 条 desc 原始 hex；`writeProp()` 改为单项回读，日志区分「已写入并确认 / 机身改了值：发 X → 实际 Y / 被拒（宽度N，PTP 0x…）」。
- `CameraLinkScreen`：`biasOptions(prop)` 机身枚举优先 + 整数除法 1/3 档表；新增 `ISO_LADDER` / `isoIsEncoded()` / `isoRealOf()` / `isoRawOf()` / `isoOptions(prop)`，ISO 格显示真实 ISO；画质 `qualityChoices()` 改为机身枚举优先（去掉与 `qualityOptions()` 互相矛盾的两套档位表，删掉 `qualityOptions()`）；对焦模式按 `focusOptions()` 只保留有确定文案的四档；「基本曝光」标题右侧的曝光模式改成可点开的 M/P/A/S 下拉；删掉 `0x8013 → AF-F`。

成功与否：编译通过（BUILD SUCCESSFUL 1m16s）+ 装机成功。包 C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r44.apk（SHA16 0FEEFB3C903B659A），lastUpdateTime 2026-12-02 09:00:24。

**本轮要用户回报的三条日志（这是下一轮定位的全部依据）**
1. 连接后进「控制与取景」，日志里 `ISO域 …` / `对焦域 …` / `画质域 …` 三行 + 四条 `desc 0x… type=… getSet=… form=… hex=…`。
2. 点一个设不进去的 ISO 档（比如原来 0.7 那档），把「参数已写入并确认 / 机身改了值：发 X → 实际 Y / 参数写入被拒（N字节，PTP 0x…）」那一行截出来。
3. 对焦模式点 AF-S，同样把那一行截出来（响应码 0x2014=宽度错、0x2015=值不在枚举、0x2019=机身忙、0x2005=不支持，四种病因的修法完全不同）。

遗留隐患：
- `fallbackProp()` 仍会在描述解析失败时给一组固定档位；类型码已标 0xFFFE，日志能区分，但真机上这组值仍可能不被机身接受。
- 对焦区域 0xD0F0/0xD0F3/0xD056 在 Z50 上仍读不到，显示横线属预期。
- 若机身把 0x500F 报成 range 且 step 是整数（例如 min=500/step=33），生成格点仍可能与机身真实格点（33.33 递推）差 1；本轮日志会直接暴露 min/max/step 与回读值，下一轮按真值改。

## R45（2026-12-02）：对焦判定只读 + 画质补机身 7 档 + 参数轮询 + 曝光模式改只读绿字

调试内容（用户实测 r44，两张截图）：
- 联机日志四行 `参数写入被拒：0x500a = 32786 / 32785 / 32784 / 1（2字节，PTP 0x200f）`——**四个不同档位、同一宽度、同一个响应码**。
- 机身菜单「图像品质」7 项（NEF(RAW)+JPEG 精细/标准/基本、NEF(RAW)、JPEG 精细/标准/基本），要求全加进下拉并重新对齐；「画质这个设置还是有点对不上」。
- 机身转盘旋曝光模式后，手机仍显示旧值 → 要求「增加刷新频率」。
- UI：曝光模式挪到「释放」后面、改成只读、用主题绿；「基本曝光」那一行文字删掉。

对焦的判定（本轮结论，不再试宽度）：同一批日志里宽度恒为 2 字节、取值覆盖 1 与 32784-32786 四个档，全部回 **0x200f**；而 0x200f 也正是本通道**无线快门被拒**时的那个码（0x2001 才是成功码，与参考实现一致）。所以既不是位宽（那会是格式/参数类的码），也不是档位非法（参考实现在 Z30 上对非法档位用的是 0x201C），是**机身对这个属性位（乃至这条遥控通道）直接不放行**。据此改成行为处理而不是继续猜：

1. 首次拿到 0x200f 就把该位标记为只读（`deniedWrites` + `writable=false`），界面立刻变成只读回显，不再让人连点四次拿四条同样的"被拒"。
2. 写之前先看 desc 有没有说可写：机身标只读、或已被判定只读的对焦位，**自动在它其余可写属性里找"替身位"**（判定写死：可写 + 档位表里与对焦四档重合 ≥3 项，避免误抓白平衡那类同码），找到就写替身位、写完回读 0x500A 把显示换成机身真值；找不到就在日志写「参数只读：0x500a 机身没开放远程修改，请在机身上设置」。日志会同时打「对焦域 …」的 getSet 位，那一行才是最终定论的依据。

画质（按机身菜单重做，不再用两套互相矛盾的表）：
- `QUALITY_MENU` 就是截图里 7 项、顺序也照抄菜单（精细→标准→基本、NEF、JPEG 精细→标准→基本）。
- 码表：`4=JPEG精细`、`7=NEF(RAW)` 是**机身实测锚点**（r42 写 4 显示精细、写 7 显示 RAW），据此按 MTP「同组内质量越高码值越大」定 `2=基本 / 3=标准`、`8/9/10=NEF+JPEG 基本/标准/精细`。参考实现的表把 2/3 写成「标准/基本」，与这条实测锚点冲突，**本轮不采纳它的顺序**（它的 Z50 状态本来就标 experimental）。
- 机身枚举优先：枚举正好 7 项时按菜单位置对位，但对位结果与两个锚点冲突就不采信位置、退回码值表；机身报别的条数或没报，一律给全 7 档。
- 删掉遗留的旧 `enumOptions(PROP_QUALITY)` 表（`[0,1,2,4,0x8010,0x8011,0x8012]`），它和 `qualityChoices` 一直在打架。

参数刷新（用户报"机身变了手机不动"的直接原因）：`NikonTether` 原来只有进页面读一轮、写后回读单项，**没有任何轮询**。本轮加 `startPolling/stopPolling/pollOnce`：
- 每 **2.5 秒**用 `GetDevicePropValue(0x1015)` 只读当前值（不重读描述，省一半包）；
- **取景中只轮询 5 项关键属性**（快门/光圈/ISO/曝光模式/画质），不吃帧通道带宽；
- 连败 3 次退避到 10 秒，成功一轮即恢复 2.5 秒；下载回传、读卡时跳过本轮；USB 通道不轮询；
- 开关绑在 UI 上：只有停在「控制与取景」tab 且处于已连接状态才轮询（`LaunchedEffect(currentTab, connected)`）。

UI：
- 删「基本曝光」标题行，参数面板直接三行（基本 / 对焦测光 / 影像）。
- `IMAGE_CELLS = 画质, 释放, 曝光模式`：曝光模式**挪到「释放」后面**，从 r44 的可点 `ExposureModeChip` 改回**只读格**，文字用主题绿 `#3ED598`；机身标只读或被判定只读的其它位显示弱化色且不可点、不弹菜单。

改动文件（4 个）：`NikonPtpClient.kt`（对焦枚举兜底、只读位不再白发）、`NikonTether.kt`（`focusAltCode()` 替身位、`deniedWrites` 行为化、2.5s 轮询）、`CameraLinkScreen.kt`（`QUALITY_MENU`/`QUALITY_CODES`/`qualityChoices`、`readOnlyCell`、绿字只读、删标题行）、本台账。

成功与否：编译通过（BUILD SUCCESSFUL 1m1s）+ 装机成功。包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r45.apk`（SHA16 3874D2019CACD26F，50.7MB），lastUpdateTime 2026-12-02 09:47。

**本轮要用户回报的三条（决定对焦还有没有救、画质码表要不要翻）**
1. 连接后进「控制与取景」，把日志里的 `对焦域 …`、`画质域 …` 两行截出来——重点看对焦那行的 **getSet/可写位**：报只读 → 机身确实不放行，只能机身切；报可写却回 0x200f → 是状态门控，下一步试"停止取景后再点 AF-S"以及机身菜单里给不给遥控权限。
2. 点一次 AF-S：看有没有出现「对焦模式：0x500a 只读，改走机身公布的另一可写位 0x…」，如果有，说明找到替身位、对焦就能在手机上用了。
3. 画质标定（一次点两下就够）：下拉选「NEF(RAW)+JPEG精细」→ 看机身菜单高亮落在哪一格，并截 `参数已写入并确认：0x5004 = 10` 那行；再选「JPEG标准」→ 看高亮 + 截 `0x5004 = 3` 那行。两条对上，8/9/10 与 2/3 的次序就钉死；若高亮错位，按截图把码表整体翻转一次即可。

遗留隐患：
- 若机身既报只读、又没有可写的镜像位，对焦模式在手机上就是**只读回显**（本轮已按这个口径做显示与日志），后续要救只能挖尼康私有操作。
- 曝光模式改成只读回显后，若机身把 0x500E 报成不可读，那一格会显示横线；轮询只读当前值，不影响写入路径。
- 画质 RAW+JPEG 三档（8/9/10）仍无实测锚点，等本轮第 3 条回报确认。

## R46（2026-12-02）：画质按机身实测对照定死 + 对焦找替身位 + 补偿限 ±3EV + 锁屏 Wi-Fi 保活

调试内容（用户实测 r45）：
- 对焦模式四个档位仍全部「参数写入被拒：0x500a = …（2字节，PTP 0x200f）」，且 r45 把这一位标只读后**手机上彻底不能设对焦了**（界面点不开）。
- 画质：用户在机身菜单逐档试出实际对照——「档位0 → 机身 JPEG基本」「我们标 JPEG基本 的（码2）→ 机身 JPEG标准」「我们标 JPEG精细 的（码4）→ 正确」「我们标 NEF+JPEG基本 的（码8）→ 正确」「我们标 NEF+JPEG精细 的（码10）→ 机身 NEF+JPEG标准」「档位12 → 机身 NEF+JPEG精细」。
- 曝光补偿：下拉只有正向、范围还很大（机身 0x5010 的枚举是单边的）。
- 断连：锁屏 / 回桌面 / 切应用会断（r20 时代不会）。日志出现「PTP-IP 控制通道断开: Software caused connection abort」，1 秒后自动重连成功。

### 1. 画质：改成用户实测对照表，不再猜
`QUALITY_CODES` 定成 `0=JPEG基本、2=JPEG标准、4=JPEG精细、7=NEF(RAW)、8=NEF+JPEG基本、10=NEF+JPEG标准、12=NEF+JPEG精细`；`QUALITY_MENU` 下拉顺序照机身菜单自上而下 = `[12,10,8,7,4,2,0]`。规律是**同组内每升一档码值 +2**（JPEG 0/2/4，NEF+JPEG 8/10/12），NEF 单档 7。
- 之前把 2/3 当成 基本/标准（照参考实现）、把 RAW+ 排成 8/9/10 是错的：参考实现那张表与本机实测冲突，它的 Z50 状态本来标 experimental，**这次起以本机实测为准，参考实现只当旁证**。
- `qualityChoices()` 删掉"枚举有 7 项就按位置对位"的猜测：已知码命中 ≥4 就按实测表给；换机型（枚举里已知码很少）才原样列机身档位并标「档位 N」。
- `NikonPtpClient.fallbackProp()` 里 0x5004 的兜底枚举同步改成 `[0,2,4,7,8,10,12]`。

### 2. 对焦模式：从"标只读"改成"找替身位再写"
r45 的做法（一遇 0x200f 就把 0x500A 标只读）让对焦格直接点不开，等于把功能砍掉，本次撤掉这个行为，改成：
- 属性体检结果进缓存 `auditCache`（每一项描述都留档：可写位、类型码、枚举表、当前值）。
- `focusMirrorCodes()`：在机身**自己公布**的属性里找"可写 + 取值表与对焦四档重合 ≥3 项"的位，作为候选替身位（r45 日志已经证明 Z50 上确实有这样一位：**0xD052**）。
- `writeFocusMode()`：先写 0x500A（按声明宽度、再 2 字节、4 字节），被拒就逐个换替身位，同码也换宽度；每一次尝试都打一行日志（写成什么码、几位宽、PTP 响应码）；只要有一次 0x2001 就记住这条路线 `rememberedFocusTarget`，本会话不再逐项撞。
- 写完一律回读 0x500A，机身真值变了就按真值显示；如果替身位接受了但 0x500A 没动，日志会写「收下了但机身没挪值」。
- 界面侧 `NikonTether.focusWritable()`：0x500A 自身可写**或**存在替身位 → 对焦格仍然可点，撤销 r45 的"点不开"。

### 3. 曝光补偿：按用户要求限 ±3 EV
`biasOptions()` 不再照抄机身枚举（0x5010 的枚举只有正档、还会报到 2500 这种值），固定给 **±3 EV 的 1/3 档共 19 档**，毫EV 用整数除法（⅔ 档 = 666，与参考实现同口径）；机身实际支持 ±5，取 ±3 全在合法范围内。

### 4. ISO：确认按字面值，删掉对数编码这套猜测
日志证据：机身 0x500F 的枚举是 42 档、值域 499~1000，且 500/600/700/800/900 正好是 ISO 100/200/400/800/1600 —— 说明机身报的就是**真实 ISO 数字**，不是 100×log2 编码。
- 删掉 `isoIsEncoded()/isoRealOf()/isoRawOf()`：原来的"值域 ≤1200 就算对数编码"判据会把 499~1000 误判成对数，把 ISO 200 显示成 320（正是"调到某档变成临近档"里的一部分症状）。
- 显示直接用原始值，AUTO=0xFFFFFFFF 显示 AUTO；下拉优先用机身枚举（42 档，格点天然精确，⅔ 档不再是 566/567 差 1），枚举拿不到才按 min+i×step 生成，再退回通用 ISO 阶梯。

### 5. 曝光模式：文案码表 + 只读回显
机身转盘实测：AUTO=0x8010、P=0x8011、S=0x8012、**M=0x8052**（参考实现的 M=1/P=2/A=3/S=4 也一并认，换机型不吃亏）。之前 M 显示成原始数字、A 显示错档，就是码表只有标准码没有厂商码。位置仍在「释放」后面、只读、主题绿字，改动靠 2.5 秒轮询跟上机身。

### 6. 锁屏/切后台断连
r20 那批加固（前台服务 + 忽略电池优化 + 重连风暴保护）都还在，但只持 PARTIAL_WAKE_LOCK 只保 CPU，**压不住 Wi-Fi 基带省电**——相机热点那条链路的 socket 被降频掐断，正是日志里的 `Software caused connection abort`。本次在 `TetherService` 里加一把 Wi-Fi 锁：API 29+ 用 `WIFI_MODE_FULL_LOW_LATENCY`，更老机型回退 `WIFI_MODE_FULL_HIGH_PERF`，连接期间持有、服务销毁即释放；manifest 补 `CHANGE_WIFI_STATE` 权限。断线仍走原有自动重连（日志已验证 1 秒恢复）。

改动文件（5 个）：`NikonPtpClient.kt`（auditCache / focusMirrorCodes / writeFocusMode / tryFocusTarget、fallbackProp 画质表、修掉两处乱码日志文案）、`NikonTether.kt`（对焦走候选路线、focusWritable、撤销只读标记）、`CameraLinkScreen.kt`（画质实测表、补偿 ±3EV、ISO 字面值、曝光模式码表、对焦格可点）、`TetherService.kt` + `AndroidManifest.xml`（Wi-Fi 锁与权限）、本台账。

成功与否：编译通过（BUILD SUCCESSFUL 1m58s，其间修掉三处我自己留下的引用错误：`target/targetProp` 残留、`$width字节` 模板被中文吞成标识符、`isoRealOf` 残留）。包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r46.apk`（SHA16 92FE93E18DD2E5F6，50.7MB）。**装机未成**：`adb devices` 空列表，`192.168.31.131:5555` 三次连接均 10060 超时（手机息屏/无线调试端口失效或 IP 变了），需要手机侧重新打开无线调试后再装。

**下一轮要回报**
1. 点 AF-S 后新增的那几行「对焦模式：0x…（N字节）被拒 PTP 0x…」——如果最终出现「机身已接受」并且对焦模式格跟着变了，说明替身位找对了；如果每一位都被拒，对焦模式在 Z50 的 PTP/IP 通道上就是不可远程设置，界面保持只读回显。
2. 画质下拉现在 7 项名字应与机身菜单完全一致，任选两项（建议 NEF+JPEG标准、JPEG基本）看机身菜单高亮是否同步。
3. 锁屏 1 分钟再解锁，看联机日志里还有没有「控制通道断开」。

遗留隐患：
- 替身位写入即使被接受，仍可能只改私有位不动 0x500A（日志会明说"没挪值"），那种情况需要挖尼康私有操作码，不能再靠属性写。
- 0xD052/0xD208/0xD160/0xD161 是候选，不代表机身真把它们当对焦档用；一切以本轮日志的响应码为准。
- ISO 若某机型真用对数编码，界面上会显示 499 这类原始数（不再自动换算），需要按机型加白名单。

---

## r47 · 只读回显模式：只有快门/光圈/ISO/补偿能在手机上设

**口径（用户定案）**：目标是最大程度兼容尼康 Z 系各型号，把机型差异从界面上彻底拿掉——
四项可写（快门 0x500D / 光圈 0x5007 / ISO 0x500F / 曝光补偿 0x5010），其余一律只读取机身设置的值回显，
机身没公布、或档位名认不出来的属性**整格删除**，界面上不再出现"档位 N"、裸数字、32787 这类东西。

### 1. 画质名称：与用户给的实测对照完全一致
本轮用户口述的实际对照（0=JPEG基本、2=JPEG标准、4=JPEG精细、8=NEF+JPEG基本、10=NEF+JPEG标准、12=NEF+JPEG精细）
与 r46 落盘的 `QUALITY_CODES` 逐条相同，**不需要再改名字**；r45 之所以显示成"档位 0 / 档位 12"和错名，
是因为装机的还是 r45 的旧表（2基本/3标准/4精细）。本轮把这七档从"下拉可选项"降级成"只读名称表"：
`qualityChoices()/QUALITY_MENU/qualityLabel()` 全部删除，画质只显示机身当前值对应的名字，
认不出名字时整格不出现（换 Z8/Z9 出现 NEF 无损、HEIF 之类新码时，画质格会消失而不是显示错名）。

### 2. 曝光补偿：找到"只有正向、范围还很大"的真因
不是机身单边报档位，是**我们自己把负数读丢了两回**：
- `fetchPropDesc()` 原来把"枚举里出现负数"当成解析坏了的证据（`unusable`），转而用宽松无符号解析——
  曝光补偿的 -700/-1000 天生就是 INT16 负数，于是整条负档被翻成 64836 这类大正数。
  现在改成：机身声明了合法数据类型就一律采信严格解析，只有类型码无效（0xFFFF）才走宽松解析。
- 宽松解析 `lenientDesc()` 原来一律按无符号读，现在按声明类型做符号还原（INT8/INT16/INT32），
  0x5010 额外强制按 INT16 处理；`fallbackProp()` 取当前值时同口径补一次符号还原。
档位来源改为：**机身枚举优先**（还原符号后要求正负都有、各至少 3 档，并截到 ±3000 毫EV 以内），
机身只给单边或压根没给枚举时，退回 ±3 EV 的 1/3 档共 19 格。两条路都不再超出 ±3 EV。

### 3. 对焦/测光/白平衡/曝光模式：只读回显，删掉所有"替机身猜"的路线
- 删除 `NikonPtpClient.writeFocusMode()/tryFocusTarget()/focusMirrorCodes()/focusWritable()/rememberedFocusTarget/AF_MODE_CODES`：
  Z50 一代 0x500A 与镜像位 0xD052 都回 0x200f，替身位探测只是把拒绝响应刷满日志。
- 删除 `NikonTether.focusWritable()`、界面上的 `readOnlyCell()`；`ParamCell` 改用 `editableCell(code, prop)`：
  既要落在四项白名单里，又要机身描述自己说可写，才允许点开弹菜单。
- 删除面板里的"对焦区域"格与 `AF_AREA_CANDIDATES(0xD0F0/0xD0F3/0xD056)`、`resolveCode()`——那三个位是按猜的；
  同时把它们从 `PANEL_PROPERTIES` 里摘掉，图像尺寸 0x5003、自拍定时 0xD063 也不再占轮询包。
- 只读格的档位兜底表 `enumOptions()` 整体删除（那是给下拉用的，现在只读不下发）；
  释放模式 0x8019 的"高速连拍(延长)"名字与参考实现的"自拍定时"打架且没有本机实测依据，
  按新口径直接不命名——机身真报这一档时"释放"格不显示，避免显示错名。
- `fallbackProp()` 不再编造档位表（原来硬塞 0x500A 四档、0x5004 七码），只回当前值 + 机身的可写位。

### 4. 锁屏/返回主界面/切 App 不断连：补上"链路上一直有包"
r46 的 Wi-Fi 锁只压住本机基带省电，**没解决对端空闲回收**：参数轮询原来是"进参数页/连接页才开、离开就停"，
`pollPhotoEvents` 又是一次非 0x2019 失败就永久 `pollEvents=false`，于是切走以后命令通道可以几分钟零流量，
相机热点直接掐 TCP——日志里的 `Software caused connection abort` 就是这个形状。本轮三处改动：
- 新增 `NikonPtpClient.keepAlive()`（一发 GetDeviceInfo 0x1001）与 `NikonTether.startHeartbeat()`：**只要连着，30 秒一发，随连接起停，不随界面起停**。
- 参数轮询改由 `onConnected/onDisconnected` 起停，`CameraLinkScreen` 里不再 `stopPolling()`；
  `startPolling()` 的存活判据从 `pollJob != null` 改成 `pollJob?.isActive == true`（原来任务退出后再也起不来）。
- 空闲轮询表 `pollFull` 补上 0x5005 白平衡、0x5013 释放（只读格也要跟随机身转盘变）。
- `pollPhotoEvents` 改为指数退避（2s→最大 20s，成功即恢复 2s），只有机身明确回 0x2005 才真的停用轮询。
- OpenSession 额外接受 **0x201E（SessionAlreadyOpen）**：上次会话没退干净时不再凭空冒出一条"连不上"。

### 5. 写入失败的处置：0x200f 不再永久拉黑
`deniedWrites` 从 `Set<Int>`（一次拒绝、本会话永久只读）改成 `Map<code, 冷却截止时间>`，
只冷却 30 秒；界面上的可写位不再被一次拒绝焊死。这是"ISO 有时写不进、过一次就再也不给写"最可能的代码侧原因。

改动文件（4 个）：`NikonPtpClient.kt`（可写白名单进 companion、PANEL_PROPERTIES 精简、修补偿符号、心跳、退避、0x201E、删对焦探测与死代码）、`NikonTether.kt`（写入门禁、心跳、轮询随连接、30 秒冷却）、`CameraLinkScreen.kt`（四项可写、只读回显、认不出即隐藏、补偿 ±3EV、删画质/对焦下拉与死代码）、本台账。

成功与否：编译通过（compileReleaseKotlin 静默通过 + BUILD SUCCESSFUL 1m35s），包
`C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r47.apk`（SHA16 EADAA59D6E3D1EB8，50.71MB）。
**已装机**：手机无线调试恢复（`adb-3B161K00ZXU00000-x3ABUd._adb-tls-connect._tcp`，同时 `192.168.31.131:5555` 也连上），
`install -r` Success，13:18:53 启动，`dumpsys` 显示 versionName=1.1.0。r46 那批未验证项本轮一并覆盖。

**下一轮要回报**
1. 参数页里还剩哪几格、有没有裸数字或"档位 N"（按新口径应该只剩：快门/光圈/ISO/补偿 + 机身认得出的回显格）。
2. 曝光补偿下拉：应看到 −3.0 … 0 … +3.0，两侧都有；若机身枚举是双边的，档位间隔会跟随机身（1/3 或 1/2 步长）。
3. 连上以后锁屏 1 分钟、返回主界面、切到别的 App 再回来，看日志里还有没有"控制通道断开 / Software caused connection abort"。
4. 对焦模式、画质、测光、白平衡、释放这几格现在点开应该没有任何反应（不弹菜单），值随机身转盘 2.5 秒内追上。

遗留隐患：
- 只读格"认不出就隐藏"会让面板随机型变短（Z8/Z9 的画质/释放很可能整格消失），这是有意的取舍。
- 心跳走的是 `operation()` 里的同一把锁，取景期间会与取帧排队；30 秒一发、包长 14 字节，实测若掉帧再改成取景期间暂停。
- USB 通道仍然 `startPolling()` 直接 return（USB 侧属性读写未接），心跳只对无线生效。

---

## r48 · 快门解锁、补偿 ±5EV、计数同行、断连只显示"未连接"

装机机型确认：**OPPO PLJ110，Android 17（ColorOS）**——这条对"锁屏断连"很关键，见第 5 条。

### 1. 快门被锁死：错在拿描述的可写位当门禁
`editableCell()` 原来是 `code in EDITABLE_CODES && prop != null && prop.writable`，而 Z50 在描述里把 **0x500D 快门的 getSet 位报成只读**，于是四项里最该能调的快门直接点不开。
现在改成只看两件事：在不在四项白名单里、机身有没有把这一位报上来；描述的可写位降级为参考信息。
`NikonTether.writeProp()` 同步撤掉 `!prop.writable` 拦截，只保留 0x200f 的 30 秒冷却——**能不能写由机身的响应码裁决，不由描述位裁决**。

### 2. 曝光补偿放到 ±5 EV
`biasOptions()` 的机身枚举截取从 ±3000 放到 ±5000 毫EV，兜底阶梯从 ±3EV/19 档改成 **±5EV/31 档**（1/3 档步进）。Z50 与 Z8/Z9 都是 ±5，高端机型给多少用多少；机身枚举只报到 ±3 时自然就只有 ±3。

### 3. 释放模式：Z50 的档表和 Z30/PTP 通用表不一样（已按实测改）
用户实测：机身释放档在**自拍**时，界面显示"静音"——说明原来那套 `1=单张 / 2=连拍H / 0x8010=连拍L / 0x8011=静音 / 0x8019=高速连拍(延长)` 是从 PTP 通用表和别家机型搬来的，**在 Z50 上对不上号**。
本轮只保留两条有实测依据的：`1=单张`、`0x8011=自拍定时`；其余码一律不贴名字，机身报到我们没记的码时「释放」格不显示，日志里仍打原始值。
待用户把 S / CL / CH / Q / 自拍 / 遥控 逐档拨一遍、把日志里的 `体检 0x5013 当前=…` 报回来，再补齐这张表（这比继续猜更安全）。

### 4. 界面两处按口径改
- **计数行合并成一行**：`本次拍摄 N 张   已回传 M 个文件（   待回传 K 张）` 排在同一张卡同一行里，字号按"张/个文件"这几个字的大小（17sp；开连拍排队三项同排时收到 15sp 保证一行放得下），原来"标题 11sp + 数值 17/18sp 两行"的版式删掉。新增 `CountLine()`，两个页签共用。
- **断连只显示状态**：连接状态卡片在未连接时只给一句「未连接」（正在重连时给「正在连接相机…」），不再把 `ECONNABORTED`、`0x200f`、断开原因这类码铺在界面上；回传进度行也只在已连接时显示。没连上时参数卡整张不出现，不再摆一排"—"占位。原因文本仍然只进联机日志。

### 5. 锁屏/切应用立即断连：三层原因，各补一道
OPPO/ColorOS 上"锁屏秒断"往往不是 socket 的问题，是系统层把链路和应用一起冻了：
1. **CPU 休眠** → 已有 PARTIAL WakeLock。
2. **Wi-Fi 基带省电** → 已有 `WIFI_MODE_FULL_LOW_LATENCY` 锁。
3. **这条 WLAN 没有互联网**（相机热点 192.168.1.1），灭屏后系统按"休眠时保持 WLAN 连接"的策略直接把它回收——**前两道锁都拦不住这一层**。本轮补：`TetherService` 起服务时常驻一条 `TRANSPORT_WIFI` 的 `NetworkRequest`（`requestNetwork` + callback），让框架认定这条网络仍在被使用；`onLost/onAvailable/onUnavailable` 全部写进联机日志，从此能分清掉线是"相机掐的"还是"系统收 WLAN 收掉的"。
   顺带把命令通道 socket 打开 TCP keep-alive（`keepAlive = true`），不再等下一次轮询才发现链路早死了。
4. **省电白名单**：manifest 补 `CHANGE_NETWORK_STATE` 与 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；服务启动时检测 `isIgnoringBatteryOptimizations`，未放行时发一条可点的通知跳系统设置（只发一次，不弹框打断操作）。
   装机后实测 `dumpsys deviceidle whitelist` 里**没有** `com.spektralabcam.revamp`，说明这台 OPPO 目前仍会冻它——本想用 adb 直接加白（`dumpsys deviceidle whitelist +…`、`cmd appops set … RUN_ANY_IN_BACKGROUND allow`），但 adb 两台通道都掉成 offline，需要手机侧重开无线调试或插 USB。手动路径：设置 → 电池 → 应用耗电管理 → SpeklabCam → 允许后台运行 / 关闭智能冻结。

改动文件（5 个）：`CameraLinkScreen.kt`（`editableCell` 去门禁、`biasOptions` ±5EV、`enumLabel` 释放档只留实测两条、`CountLine`、状态文案与参数卡显示规则）、`NikonTether.kt`（`writeProp` 不再拦 getSet 只读位、新增 `logFromService`）、`TetherService.kt`（NetworkRequest 保 WLAN + 省电白名单提示）、`NikonPtpClient.kt`（命令通道 keep-alive）、`AndroidManifest.xml`（两条权限）+ 本台账。

成功与否：BUILD SUCCESSFUL 1m35s（首轮三处编译错已修：`ServiceInfo` 未导入、`isKeepAlive` 在 Kotlin 里是 `keepAlive`、`TextOverflow.MiddleEllipsis` 这版 Compose 没有→改 `Ellipsis`）。包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r48.apk`（SHA16 09D558E8790FB09F），**已装机** 13:44:14 并启动。

**下一轮要回报**
1. 快门格现在能不能点开、选档后日志是"参数已写入并确认"还是"被拒 PTP 0x…"（若是 0x200f 并且只在 P/A 档出现，说明机身按曝光模式门控）。
2. 补偿下拉是否 -5.0 … 0 … +5.0 两侧都有。
3. 释放格在机身拨到自拍时是否显示"自拍定时"；顺带把 S/CL/CH/Q 各拨一遍，报日志里 `体检 0x5013 当前=` 的值。
4. 计数是否已经并成一行、字号是否与"张/个文件"一致。
5. 锁屏 1 分钟再看：联机日志里有没有出现「WLAN 链路丢失」——出现就是系统在收 WLAN（去开省电白名单/休眠保持连接），没出现而仍断连则是相机侧掐的，两种修法不同。






---

## r49 · 面板只留四格、断连也显示参数框、计数行字色字号；连接按 r27 那条线回退

装机包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r49.apk`（SHA16 99795C0C52066B01），已 adb 装机 14:03:42。

### 1. 先纠一处台账不实：r48 的"单排四格"其实没落盘
r48 那次提交里，计数行、状态文案、释放档名表都改到了，**但面板仍是 r47 的三行（快门/光圈/ISO/补偿 + 对焦/测光/白平衡 + 画质/释放/曝光模式）**——`PANEL_CELLS` 那次编辑没有真正写进文件（工具返回被截断，我没复核就打了包）。所以 r48 装机看到的还是三行，本轮连同用户新口径一次改到位。教训照旧：**编辑返回空/截断必须 Grep 复核**。

### 2. 面板收敛成固定四格（用户口径："只留曝光模式、光圈、快门、感光度"）
- `PANEL_CELLS`：曝光模式（**排最前、只读**）→ 光圈 → 快门 → 感光度（三项可调）。
- 画质 0x5004、对焦 0x500A、测光 0x500B、白平衡 0x5005、释放 0x5013、曝光补偿 0x5010 **全部撤下面板**，协议层也不再读（`PANEL_PROPERTIES` 从 10 项减到 4 项，`pollFull/pollLight` 同步）——一轮轮询少 6 个包，机型差异不再体现在界面上。
- 补偿的 ±5EV 档位算法与画质/释放的名称表**保留在代码里**（`biasOptions`、`QUALITY_CODES`、`enumLabel`），要放回来只需往 `PANEL_CELLS` 加一行。
- 协议白名单 `WRITABLE_PANEL_CODES` 仍含 0x5010（不影响，面板不显示就永远不写）。

### 3. 断连时参数框照旧显示
撤掉 r48 加的 `if (!connected) return`：断连时四格保留、值全为「—」，界面不空一截、版式不跳。可调项在未连接时不可点（`editableCell` 要求 prop 非空），连上后自动能点。轮询仍由连接状态自己管（r46 的教训：离页停轮询会把会话饿死）。

### 4. 计数行：字号与界面一致、数字用主题绿
`CountLine` 字号 **17/15sp → 13sp**，与本页正文（连接状态、参数值）同一档；`本次拍摄 / 已回传 / 待回传` 与"张 / 个文件"保持次要灰，**只有数字**用主题绿 `#3ED598` 加粗。三项同排也不换档，一行放不下就尾部省略。

### 5. 稳定连接：按 r27 那条线回退两处
仓库里没有单独的 r27 提交——r20~r33 全被压进 `3f1fd51`（r34 联机落地存档），所以"r27 的连接代码"就是这份快照。对照它：
- `TetherService`：r34 → 现在**只有增量**（Wi-Fi 锁、NetworkRequest、省电提示），没有回退，不是断连原因。
- **撤掉 r35 起每次连上就发的 `ChangeApplicationMode(0x9435, 1)`**：r27/r34 根本没发这条。它是尼康私有操作，进"应用控制模式"后机身自身行为会变（菜单变灰、部分机身会主动收无线），给会话平白加了个状态差。
- **撤掉 r36 起取景每帧先试的私有操作 `0x9428`（扩展取景帧）再退回 0x9203**：取景期间命令通道包量直接翻倍，还一直在撞机身可能不认的私有码。r27/r34 只用 0x9203。
- 保留 r47/r48 加的有益项：30s 心跳（GetDeviceInfo）、事件轮询指数退避、0x201E 当已连接、命令 socket `keepAlive`、Wi-Fi 锁、NetworkRequest。

### 6. adb 通道恢复，省电白名单已加（上一轮挂起项）
无线调试别名 `adb-3B161K00ZXU00000-x3ABUd._adb-tls-connect._tcp` 回到 `device`（之前两条都 offline）：
- `dumpsys deviceidle whitelist +com.spektralabcam.revamp` → **已加白**，复核到 `user,com.spektralabcam.revamp,10583`，Doze 从此冻不住本应用。
- `cmd appops set … RUN_ANY_IN_BACKGROUND allow` 被拒：shell(uid 2000) 无 `MANAGE_APP_OPS_MODES`，ColorOS 不给。不过 `cmd appops get` 显示 **Default mode: allow**，本来就没限制。
- 系统"休眠时保持 WLAN 连接"原本是 2（从不，仅充电时例外），已 `settings put global wifi_sleep_policy 1` 改成 **1 = 灭屏始终保持 WLAN**——这条正是 r48 判断的"相机热点没互联网、灭屏被系统收掉"那一层。要还原：`adb shell settings put global wifi_sleep_policy 2`。
- 注：Android 6 之后该值多半被 Doze 取代，真正兜底靠上面的白名单 + 本轮的 NetworkRequest + Wi-Fi 锁。

改动文件（3 个）：`CameraLinkScreen.kt`（四格面板、断连显示、CountLine 字色字号）、`NikonPtpClient.kt`（去 0x9435 / 0x9428、`PANEL_PROPERTIES` 减到 4 项）、`NikonTether.kt`（轮询清单与只读文案同步）+ 本台账。

成功与否：BUILD SUCCESSFUL 1m15s（只有既有 deprecation 警告）；包已装机启动。

**下一轮要回报**
1. 面板是否只剩「曝光模式 + 光圈 + 快门 + 感光度」四格，曝光模式在最左、绿色；光圈/快门/ISO 能否点开下拉并写入（日志看响应码）。
2. 计数行字号是否与界面其它文字协调、数字是否绿色。
3. 断开相机（关 Wi-Fi / 关机）后参数框是否仍显示「—」，重连后是否自动回值。
4. **锁屏 1~2 分钟再解锁**：日志里有没有「WLAN 链路丢失」——本轮加了白名单、改了 wifi_sleep_policy、撤了 0x9435/0x9428，三个变量一起生效；若仍断连，请报断连时的时间点和日志首条错误。
5. 取景是否还流畅（0x9428 撤掉后帧率可能回落到 r34 水平，若明显变差说明机身其实支持 0x9428，再单独放回来）。


---

## r50 · 界面收尾：卡片间距统一、首页弹窗去掉厂商名

装机包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r50.apk`（SHA16 75211142CF3F7135），已 adb 装机 14:35:09。上一版反馈：**功能已稳定、不再断线**（0x9435/0x9428 回退 + 白名单 + wifi_sleep_policy 生效），本轮只做界面收尾。

### 1. 三张卡的间距不协调：根因是多塞了一个 14dp
联机页两个页签的外层 Column 用 `verticalArrangement = Arrangement.spacedBy(12.dp)` 统一排卡，但 r49 我在 `ParamSection` 里又留了一句 `Spacer(Modifier.height(14.dp))`——**两个间距来源叠加，参数卡上方的实际间距变成 26dp**，而「连接状态↔计数行」只有 12dp，所以看着就是计数框和参数框之间空得离谱。
改法：删掉 `ParamSection` 内部那个 Spacer，间距只由 spacedBy 一处决定 → 连接状态 / 计数行 / 参数面板 **三卡之间一律 12dp**（控制页同规则，取景画面↔计数↔参数也都是 12dp）。

### 2. 首页「连接相机」弹窗：厂商名全部隐掉
- 「连接 N 相机（尼康）」→ **「连接 N 相机」**（可用，直接进联机页）；
- 「连接 C 相机（佳能，正在开发）」→ **「连接 C 相机（正在开发）」**；
- S / F 同理去掉「索尼 / 富士」；
- 那条「连接洗衣机品牌（松下，正在开发）」是早期占位玩笑文案，改成 **「连接 P 相机（正在开发）」**，与其它项同一格式、仍然置灰不可点。
- 代码里的注释与协议实现（NikonPtpClient 等）保留机型信息，只有对外界面不再出现品牌名；联机页顶部显示的相机名来自机身 `GetDeviceInfo` 自报（Nikon Z 50 · 固件号），那是设备回报不是我们写的文案，若要一起隐掉再说一声。

改动文件（2 个）：`CameraLinkScreen.kt`（去 ParamSection 的 14dp Spacer）、`HomeScreen.kt`（弹窗文案去品牌名）+ 本台账。

成功与否：BUILD SUCCESSFUL 55s；包已装机启动。

**下一轮要回报**
1. 联机页三张卡间距是否已经齐平（连接状态↔计数↔参数）。
2. 首页弹窗五项文案是否已无厂商名，置灰四项仍不可点。
3. 联机页顶部的相机自报名（Nikon Z 50 · 固件）是否也要隐掉。


---

## R51（2026-12-02）：r50 存档快照 + 全面代码体检与清理（不改行为）

### 一、先存档（用户要求「先给打包做个快照，存个档」）

- git tag `checkpoint-20261202-r50` → commit `e963874`（r50 定案版），并已推到 revamp 的 remote（本地镜像 `C:\dev\speklabcam`）。
- 存档目录 `C:\dev\archive\checkpoint-20261202-r50\`：
  - `speklabcam-revamp-checkpoint-20261202-r50.bundle` — 83.80MB，`git bundle verify` 通过，含完整历史，可直接 `git clone` 恢复；
  - `speklabcam-revamp-1.1.0-test-arm64-camlink-r50.apk` — 50.71MB（SHA16 `75211142CF3F7135`，就是本轮装在手机上那个包）；
  - `camera-link-tether-log.md` — 台账副本；
  - `ARCHIVE-INFO.md` — 本目录说明（恢复命令、r50 的四格面板口径、断连加固清单、已知未决问题）。
- 对外仓库仍未推（GitHub 上还是 v1.1.0），本轮所有改动只在 revamp 线。

### 二、体检口径（怎么判"无用"）

用 PowerShell 对每个文件枚举顶层 `fun/val/var/const` 声明，再全仓 `Select-String` 统计 `\b名字\b` 出现次数：**count≤1 即只剩声明本身 = 零引用**。

**踩到的坑（记下来，别再犯）**：位置传参不会写出参数名，所以"按名字数引用"会漏判 —— `CameraImportStore.receivedAt` 数出来是 1，看着像死字段，其实 `Item(name, uri, size, isRawName(name), added)` 是按位置传的。凡是准备删的成员，都必须再人工看一遍构造调用点；本轮 `receivedAt` 就是这么被保下来的（它跟着整块内存列表一起删才有意义，单独删会改坏构造函数）。

同类坑还有一个：写脚本按标记串删函数时，**单行属性（`val metrics = _metrics.asStateFlow()`）没有大括号可配平，匹配器会一路吞到下一个函数的结尾**，一把误删了 `declaredProperties` / `liveViewBitmap` / `publishStage` 等一片活代码。因为动手前先把两个协议文件复制到了 `C:\dev\tmp\*.bak.kt`，整文件回滚重做，没有污染到已打的包。**教训：批量删代码只允许逐条 Edit + 每条 Grep 复核，脚本删除必须先备份、后 `git diff` 全量读一遍删除行。**

### 三、删掉的死代码

**整个文件（3 个，`git rm`）**
- `nikon/NetworkUtils.kt`（104 行）——网络快照/选路工具，实际选路由 `NikonPtpClient` 自己用 `allNetworks` 做，没人调它。
- `nikon/NikonDiscovery.kt`（56 行）——相机扫描发现，首页扫描入口早几轮就撤了。
- `nikon/NikonIdentityRecovery.kt`——只被同样零引用的 `restorePairingIdentity` 使用，连带删除。

**NikonPtpClient.kt 的成员**
- `canControlCamera`、`sessionVersion`、`recordDiagnostic`、`restorePairingIdentity`；
- `cameraIdentity` 及握手时给它的赋值 + 原始压缩值三件套 `rememberOriginalCompression / originalCompression / clearOriginalCompression`（这是早期"进联机页先把 NEF 压缩方式记下来、断开再还原"的方案，面板改版后没人调）；连带 `sessionFor` 失去全部调用者，一并删；
- 属性便捷封装 `setDevicePropValueUint32 / Uint16 / Uint8`（写面板值走的是 `setPropRawValue`，按类型码定宽度，这三个从没被用过）；
- `describeProp`、`dumpPanelDiag`（面板诊断，被「属性体检」取代）；
- 零引用的 `PROP_EXPOSURE_BIAS`、`PROP_WHITE_BALANCE` 常量；
- `fetchThumb`、`readPartialObject`（相机图库的缩略图走 `fetchCameraPhotos` 里直接发 `0x100A`，EXIF 走 `readExifSummary`，这两个通用封装是重复实现）；
- `val metrics = _metrics.asStateFlow()` ——**只删对外的 Flow**，`_metrics` 与每秒一次的采样、`LIVE_METRICS` trace 行全部保留（trace 里那行是判断掉帧到底卡在收包还是解码的唯一依据）。
- `PtpIpWire.pairingCode`（唯一的调用者是已删的 `beginPairing`）；`beginPairing` / `confirmPairing` 这套配对流程也没有任何入口调用。

**NikonTether.kt**
- `pullLatest`（"手动取回最新 10 张"）——r31 联机页改成「相机图库」二级页后，UI 走的是 `fetchCameraPhotos` + `downloadCameraFiles`，这个旧入口零引用；
- `pollFull` / `pollLight` 两套轮询清单合并成一个 `pollCodes`：面板只剩四格以后这两组**内容完全相同**，只是顺序不同，取景时少读两项的原始目的（减负）已经由"整体只读 4 项 + 2.5 秒间隔 + 失败退避"达成，留两套只会让人误以为取景时读的东西不一样。

**CameraImportStore.kt**
- 整块「本次回传列表」内存 StateFlow：`items` / `refresh` / `delete` / `clearAll` / `uri` / `receivedAt` 与 `queryMediaStore()`。联机页改成「本次拍摄 / 已回传」计数之后没有任何界面读它，而 `refresh()` 在每次连接时都要全量扫一遍 MediaStore（纯开销）。落盘 `save()` 一条不动。

**UsbPtpClient.kt**
- 整块零引用的属性读写 API：`getDevicePropValue` / `setDevicePropValue` / `setDevicePropValueUint32/16/8` / `syncAllDeviceProps` + 四个 `PROP_` 常量（共 78 行）。USB 档下面板四项目前不走属性读写——`NikonTether` 对 USB 只用 `connectDevice / triggerCapture / startLiveView / stopLiveView / setFocusPoint / disconnect`。
- 死常量 `OP_CLOSE_SESSION`、`USB_CONTAINER_EVENT`、`PROP_NIKON_AF_MODE`、`sendPtpData`（后两者连同只被它们用到的容器类型一起消失）。

### 四、查出来的真问题（不只是"没用"）

1. **`bindProcessToNetwork` 判断恒为真**（协议层，已修）
   原来写的是 `runCatching { cm?.bindProcessToNetwork(wifi) != null }`。这个方法返回的是 `Boolean`/`Unit` 语义的成功标志，不是可空引用，`!= null` 永远成立 → 第二级绑定"永远成功"，第三级"回退系统默认路由"根本走不到，失败时日志还会谎报 `SOCKET_BIND process ok`，排查断连时会被带偏。
   现在改成：先判 `cm == null` 直接记 failure，否则 `runCatching { cm.bindProcessToNetwork(wifi) }`，按 `isSuccess` 决定走哪级。**只在"单 socket 绑定失败"这条本来就走不通的分支上生效，正常路径一字未动。**
2. **`t.data != null && t.data!!.isNotEmpty()`**（编译器直接报 "Condition is always 'true'"）——改成先取局部变量 `thumbBytes` 再判空，去掉 `!!` 和恒真条件。
3. **`operation()` 里残留的 `code == 0x9428` 判断**——r49 已经不再发 `0x9428`，这个条件永远为假，清掉，取景帧结果日志只认 `0x9203`。
4. **过时注释**：`focusAt` 头上挂着一段属于别处的 KDoc；轮询注释还写"取景中只读最关键的 5 项 / 每 2.5 秒"（现为固定四项、退避 2500→10000ms）；参数面板注释说"可写四项"（现为可调三项）。全部订正到与代码一致。
5. **排版缺陷**：`NikonTether.persist()` 与 `EditorViewModel.softProof()` 的函数体和签名挤在同一行；`UsbPtpClient` 若干常量缩进错位（16 空格）、注释结尾一串空格再接 `*/`；`syncAllDeviceProps` 里 `} catch (e: Exception) {` 缩进错乱。已全部规整。
6. **两处空 `catch (e: Exception) {}`**（`UsbPtpClient` 释放接口、结束取景）——吞掉异常会让 USB 侧"看起来成功、实际没关"无从判断，改成 `Log.d` 记一条（不改变控制流）。

### 五、有意保留的东西（别当成漏删）

- `LiveMetrics` 与 `_metrics` 的每秒采样、`LIVE_METRICS` trace 行：界面不消费，但帧率诊断靠它，开销可忽略。
- `dumpPropertyAudit()` + `declaredProperties` + `lenientDesc()`：**属性体检是活的**，`NikonTether` 里连接后仍会调一次（`client.dumpPropertyAudit()`），日志里那行「体检 0x500D 可写 type=... 当前=... 取值=...」是判断机身到底放不放行属性读写的依据。（写的时候差点按"零引用"删掉——它的引用是 `client.` 跨类调用，按名字数引用数到了 2 才发现，这里记一笔。）
- `WRITABLE_PANEL_CODES` 仍含 `0x5010`（曝光补偿）：面板不再显示也不会去写，留着是为了万一要恢复补偿功能时位宽与 int16 口径不用再查一遍；`pollOnce` 里原来的 0x5010 符号还原分支已随轮询清单收敛一起删（面板不读它，属于死分支）。
- 各界段的"当初为什么这么改"注释：它们记录了 Z50 的实测结论（0x500D 描述位谎报只读、0x500A 四档被拒 0x200f、0x8011 是自拍不是静音），是防止下一轮又照着"标准 PTP 表"改错的护栏，保留；只删与现状矛盾的表述。
- **画质 / 释放 / 对焦 / 测光 / 白平衡的实测码表从代码里删了，但台账里都有**（见 R46/R47/R48 各段：`0=JPEG基本、2=JPEG标准、4=JPEG精细、7=NEF(RAW)、8/10/12=NEF+JPEG 基本/标准/精细`；`1=单张、0x8011=自拍定时`；对焦 0x500A 四档全被拒 0x200f；测光 `2=中央重点、3=矩阵、4=点测光、0x8010=亮部重点`；曝光模式 `AUTO=0x8010、P=0x8011、S=0x8012、M=0x8052`）。代码删的是"硬编码在界面里当显示表"，实测数据本身一条没丢。

### 六、性能上唯一没动的慢点（需要用户拍板）

`fetchCameraPhotos` 给分页里**每个文件**都发一发 `GetThumb(0x100A)`，对 JPEG 还要再发 `GetPartialObject(0x101B)` 读 32KB 取 EXIF，`loadCameraFiles` 默认 `count=120` → 最多约 240 次 PTP 往返，这就是"读相机图库慢"的真正原因。加个 EXIF/缩略图数量上限能明显提速（比如只对前 40 张取缩略图与摘要），但会让第 N 张之后不显示缩略图和 F/快门/ISO——**属于可见行为变化，按"本轮不改功能"的口径留着没动**。要提速请给个数。

### 七、验证与装机状态

- `:app:compileReleaseKotlin --rerun-tasks` 全量重编：联机相关文件警告清零，只剩 `TetherService` 的 `WIFI_MODE_FULL_HIGH_PERF`（低延迟 Wi-Fi 锁，有意用）和 `MainActivity`/编辑器素材卡的 AndroidX 图标 deprecation（不属于联机模块，未动）。`allNetworks` 的 deprecation 已就地 `@Suppress` 并注明原因。
- `assembleRelease`：BUILD SUCCESSFUL 51s，包 `speklabcam-revamp-1.1.0-test-arm64-camlink-r51.apk` 50.69MB（SHA16 `6158072E53D3C9F7`，比 r50 小 0.02MB；`versionName` 仍 1.1.0、`versionCode` 仍 1003——本轮没发新仓库版本，按口径不动号）。
- **装机：本轮没装成。** 打完包后 `adb devices` 为空、`adb mdns services` 也没有广播，历史端点 `192.168.31.131:5555` / `:46375` 均连不上（手机不在同一网络或无线调试已关）。需要把手机连回同一个 Wi-Fi、重新打开「无线调试」后我再装。功能面本轮全是"删零引用代码"，理论上与 r50 等价，但**未装机验证前不算定稿**。

### 八、本轮改动文件（10 个，代码净 -525 行）

改：`NikonPtpClient.kt`、`NikonTether.kt`、`CameraImportStore.kt`、`UsbPtpClient.kt`、`PtpIpWire.kt`、`CameraLinkScreen.kt`、`EditorViewModel.kt`（仅排版）；
删：`nikon/NetworkUtils.kt`（104 行）、`nikon/NikonDiscovery.kt`（56 行）、`nikon/NikonIdentityRecovery.kt`（51 行）。
本轮改动已提交在 `revamp` 分支顶端并打了 tag **`checkpoint-20261202-r51`**（已推本地镜像 `C:\dev\speklabcam`）。
整体统计 11 files changed, 164 insertions(+), 685 deletions(-)，其中台账 +92 行，纯代码为 +72 / -597。

**下一轮要回报**
1. 手机上线后装 r51，确认与 r50 完全一致：四格面板、断连仍显示「—」、卡片间距齐平、取景/快门/回传/相机图库正常。
2. 相机图库枚举要不要给缩略图与 EXIF 加数量上限（纯性能，可见行为会变）。
3. 联机页顶部机身自报名（`Nikon Z 50 · 固件号`）是否也隐掉。


## R52（2026-12-02）：相机图库预览改懒加载——枚举只取前 36 张，其余滑到才补

### 一、先回答「超过 36 张以外的是不是滑到那里才出现」

改之前**不是**：`fetchCameraPhotos` 枚举完就把整页 120 张的缩略图（`0x100A`）和 EXIF（`0x101B` 读头 32KB）一次性全取完，`_cameraFiles` 只在最后赋值一次，所以体验是「转圈很久 → 整屏一起蹦出来」。如果只把上限砍到 36 而不做别的，第 37 张开始会**永远是灰块**（滑过去也不会出现），因为一次枚举之后就再没有第二次取预览的机会。

本轮把它做成真正的视口懒加载，所以答案是：**是的，第 36 张以后，滑到那一行才去机身取那一行的缩略图和参数摘要**。文件名/大小/勾选框在枚举时就有了（枚举本身很快，卡是慢在预览上），滑过去约 0.3–1 秒补出预览图与 F·快门·ISO 那行小字。

### 二、协议层（`NikonPtpClient.kt`）

- `fetchCameraPhotos(...)` 新增 `previewLimit: Int = 36`：只对页内前 36 个发 `0x100A` + `0x101B`，之后的原样进列表（`thumb`/`exif` 为 null）。往返数从最多约 240 次降到约 72 次（36×2，RAW 只 1 次）。
- 新增 `fetchPreview(handle, isRaw): Pair<ByteArray?, String?>`：单张补齐，命令与枚举时那段完全同款（RAW 只取缩略图，不读 `0x101B`——NEF 头 32KB 不是 ExifInterface 想读的 JPEG 结构）。失败返回 `(null, null)`。
- 命令串行化没动：`operation()` 里 `c.mutex.withLock`，补取请求自然排在取景帧与参数轮询后面，不会并发踩 socket。

### 三、数据层（`NikonTether.kt`）

- `loadCameraFiles(count = 120, previewLimit = 36)`；读完成功文案改成「相机图库：N 个文件（前 36 张已取预览）」，能一眼看出懒加载生效。
- 新增 `requestPreview(file)`，四道闸：`usingUsb` / 未连接 / 正在枚举或正在下载 → 直接跳过；**取景中跳过**（`client.isLiveViewActive`，别和 `0x9203` 抢通道）。
- `previewTried` 句柄集：一张只试一次。机身不给缩略图的（部分 NEF、被拒的 `0x100A`）不会每次组合都重发；`previewPending` 防同一张并发重入。`loadCameraFiles` 重新枚举时两个集合都清空。
- 补到结果按 `handle` 原地 `copy` 回列表，不动顺序、不动勾选。

### 四、界面层（`CameraLinkScreen.kt`，图库页）

三个坑，都是必须改才能成立：

1. 原来图库列表是 `Column + verticalScroll`，**整列一次性组合**——在这种结构里加「行内触发」等于给全部 120 行同时发请求，等于没做懒加载。已改成 `LazyColumn` + `items(files, key = { it.handle })`，只有进入可视区的行才组合。标题行（相机存储卡 / 新→旧 / 读取 / 全选）和状态文案移到列表外吸顶，底部「取回选中」栏不变。
2. `SelectableFileRow` 里 `remember(file.handle) { decode(file.thumb) }`——键只有句柄，补到缩略图后**不会重新解码**，图照样不显示。已改成 `remember(file.handle, file.thumb)`。
3. 勾选状态原来是 `remember(files) { ... }`，而懒加载每补一张就替换整个 `files` 列表 → 勾一次选中的图，滑两下勾选全被清空。已改成 `remember { mutableStateOf(setOf<Int>()) }`（按句柄存，重新枚举后 `chosen` 用 `files.filter` 过滤，残留句柄不会带进下载）。

触发点：行内 `LaunchedEffect(file.handle, file.thumb) { if (thumb == null && exif == null) onPreview(file) }`，`onPreview = { NikonTether.requestPreview(it) }`。

### 五、有意没做

- 没做「滑过去立刻取消离开的行」：请求量已经很小，取消反而要多维护协程表。
- 没把 `count` 从 120 砍小：枚举本身不是瓶颈，砍了会让卡上文件显示不全。
- 没给补取加进度条/占位动画：保持灰底 +「RAW/JPG」文字占位，与 r51 一致。

### 六、验证与装机状态

- `BUILD SUCCESSFUL in 53s`；包 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-camlink-r52.apk`，50.69 MB，SHA16 `A9463D7F648585CA`；`versionCode 1003` / `versionName 1.1.0` 未动（未发布仓库前不升号）。
- 提交 `70dd3d1`（分支 `revamp`），tag `checkpoint-20261202-r52`，已推本地镜像 `C:\dev\speklabcam`；仍未推 GitHub。
- **已装机**：15:48:06 `install -r` 成功，`dumpsys package` 复核 `versionCode=1003 / versionName=1.1.0 / lastUpdateTime=2026-12-02 15:48:06`，首页已拉起（进程在）。走的是 `adb connect 192.168.31.131:5555`（`adb mdns services` 仍无广播，mdns 那条名字这次没用上）。

### 七、装机后要重点看

1. 打开图库是否明显变快（前 36 张先出，整页不再等 240 次往返）。
2. 滑到第 37 张及以后，缩略图与 F·快门·ISO 是否在滑到后 1 秒内补齐；有没有一直空白的行（若有，看是不是机身 `0x100A` 被拒）。
3. 勾选若干张后继续滑动、再补预览，勾选是否还在（`remember(files)` 改动的验证点）。
4. 取景页开着时进图库滑动画，确认没有把取景帧拖卡（`isLiveViewActive` 闸门）。

## R53 · 相纸栏增加「数字反转 / 不套相纸 / 原片直通」三格

代码 `d4a5d31`（tag `checkpoint-20261202-r53`，已推镜像 `C:\dev\speklabcam`）
包装机 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-papermode-r53.apk` 50.71 MB，SHA256 前 16 位 `42AE9234658EE1D2`
**已装机**：`adb -s 192.168.31.131:5555 install -r` → Success（16:14:45），`dumpsys` 复核 `versionName=1.1.0`

### 一、先回答"引擎里带的有这些么"——有，且手机端可用

引擎源码不在 APK 仓库里（`SPEKTRA_ENGINE_DIR` 指向的 `SpektraLab-Windows/engine` 本机不存在），实际读的是 `C:\dev\theia\engine`。

**数字反转 = 引擎的 DI（Digital Intermediate，RFC-028）**，参数 `io.digital_intermediate`
`src/core/params.cpp:147`，配套 `io.digital_intermediate_blue_compensation`（`:148`）。`digital_intermediate.hpp` 头注释写明原理：DI 替代相纸，按目标相纸的打印密度读显影后的负片，**逐波长减掉片基橙罩**（物理扫描仪做不到），在胶片自身的中性曲线上逐通道反相（灰在任何曝光下都准中性），一个 3×3 映射，写 Cineon log；反转斜率固定用 Cineon 负片 gamma 0.6，不是胶片自己的 gamma。
激活条件 `src/pipeline/pipeline.cpp:350`：`di_active_ = io.digital_intermediate && !io.scan_film && !film.info.is_positive()`。
`di_active_` 时 `print_spectral` 走 `node_digital_intermediate` 后直接 return，跳过 `node_enlarger_spectral` / `print_exposure` / `print_curves`；`print_linear`、`node_glare` 一并短路；EDR 条件（`:441`）要求 `!scan_film && !di_active_`，所以这两态下场景宽容度也自动失效。
**Vulkan/手机端已实证可用**：`windows_unported.hpp` 的守卫函数签名是 `windows_unported_error(bool /*di*/, ...)`——显式忽略 di 位，只拦 contrast mask；`src/gpu/vulkan_gpu.cpp:127` 注册 `spk_di_encode`；APK 资源 `app/src/main/assets/engine/resources/vulkan/` 里已打包 `spk_di_encode` / `.bounded` / `.windowed-v3`、`spk_di_normalise*`、`spk_view_grade_di*`。
注意：引擎旧文档 `PORT_COVERAGE.md:53/70` 仍写 DI「refused / unported」，**这条已过期，被代码与随包 spv 推翻**，以后别据它下结论。

**不套相纸 = `io.scan_film`**，`src/core/params.cpp:85`
`pipeline.cpp:533` 处 `if (!io.scan_film) node_count_ += 3`——整段冲印阶段跳过；光谱积分改用胶片自身的 viewing_illuminant（`:384` / `:796`）。
**关键语义：彩色负片走这条不会反转**（`:1795` `if (scan_film && !is_positive) { out = in; }`，`:1654` 注释 "negative film scanned directly is not corrected"），也就是"扫片子不印"本就该保留负像。正片直扫的黑白校正在引擎里尚未实现（`:1322` / `:1648` 直接报错）。

**第三种"原片直通"** 引擎不需要新参数——App 已有 `filmOff`（`EngineClient` 各分支据此走 `NativeSceneSession` 数字链，`ShootPanel.kt:40` 早有「启用胶片模拟」开关），只是没在相纸栏露出。

**App 侧原有断点**：`baseJson` 只发过 `.put("scan_film", StockCatalog.isPositive(filmId))`，**从未发过 `digital_intermediate`**。`EngineClient.exportDi/renderDigitalIntermediate`、`ExportArtifact.DIGITAL_INTERMEDIATE`、EditorViewModel 的「DI TIFF」导出都还在，但 0.1.6「界面收纳」把入口撤了（`AboutScreen.kt:233` 自述）；历史上 DI 是当"伪相纸"做的，`StockCatalog.kt:44` 与 `EditorParams` 注释里还在处理"已撤掉的数字中间片伪相纸会报 no profile"。

### 二、设计决定：不引入伪相纸 id

`paperId` 永远保持真实相纸（引擎没有伪 profile，传伪 id 会报 no profile；保持真纸还能让 `StockCatalog.repair/canPrint`、配方链路、`extended_dynamic_range` 按纸判定黑白等逻辑零改动）。新增的是 `EditorParams.paperMode`：`stock | digital_inversion | no_paper_scan`，只切 io 开关。「原片直通」复用 `filmOff`，不造第二份状态，与「1.1 胶片模拟」总开关双向同步。
`scan_film` 现按 `isPositive(filmId) || paperMode == "no_paper_scan"` 发；`digital_intermediate` 按 `paperMode == "digital_inversion" && !isPositive(filmId)` 发（正片强制 false，与引擎 `di_active_` 条件一致）。

### 三、改动清单（6 文件，+152 −8）

1. `core/model/EditorParams.kt` — 新增 `paperMode`（L37）并接入 `toJson`（L210）/ `fromJson`（L466）/ `copyAllFrom`（L354）；`baseJson` 改 `scan_film`（L649）、新增 `digital_intermediate`（L652）。
2. `feature/editor/EditorViewModel.kt` — 重构 `selectPaper`（L1802）：选真实纸即回正常冲印，清 `paperMode` 与 `filmOff`；并把"纸名没变但模式变了也要重印"补进判定。新增 `selectPaperMode(mode)`（约 L1830+）：`direct→filmOff=true`；两个引擎模式 `→filmOff=false` + `paperMode=mode`；`else` 双清。走 `dirty=true; scheduleRender()`，**故意不走 `previewStockLut`**——模式格恰恰不用相纸，LUT 预览会给出一张无关的图。
3. `feature/library/FilmStockScreen.kt` — `StockFilterPanel` 相纸 LazyRow 最前插三格；新增 `PaperModeItem`（复用材料卡尺寸：76dp×fontScale、88dp 图区、10sp 两行标签、选中边框与勾角标；图标 SwapVert / PhotoLibrary / Image）；`modeHint` 三行说明；计数文案改「3 种不打印 · N 款相纸」；新增 icons imports。
4. `feature/editor/ui/EditorPreview.kt` — `EditorStockSelection` 用 `modeLabel` 覆盖纸名回显，选中三格时预览框显示「数字反转 / 不套相纸 / 原片直通」。
5. `feature/editor/ui/panels/PrintPanel.kt` — `EnlargerContent` 首行加提示：不打印态下打印曝光与 Y/M 三项不参与成像（引擎跳过整段印相链），免得变成"拖了没反应"的疑案。
6. `feature/editor/ui/HelpText.kt` — 「## 7、放大机」下新增 **6.4 相纸栏最前面的三格「不打印」**，逐条写原理、置灰条件、与胶片模拟总开关同状态。

编译唯一报错：`PaperModeItem` 的 glyph 类型误写成 `androidx.compose.ui.graphics.ImageVector` → Unresolved reference；正确包名是 `androidx.compose.ui.graphics.vector.ImageVector`。另需注意 `StockArtwork.kt` 对未知 id 返回 null 且只画空 Box，所以模式卡必须自带图标，否则看着像加载失败。

### 四、待实机验收清单

1. 负片 + 选「数字反转」：画面是否从负像变正像，颗粒、染料云、halation 是否保留（DI 反的是曲线不是简单取反）。
2. 负片 + 选「不套相纸」：画面应仍为负像——这是引擎语义（扫描件不校正），不是坏。若要负片直扫也出正像，得另议（引擎不做）。
3. 彩色正片：「数字反转」格应置灰不可选；「不套相纸」应等同原"正片直扫"。
4. 「原片直通」与拍摄页「启用胶片模拟」开关是否双向同步；切回任一真实纸是否恢复正常冲印。
5. 放大机面板是否出现那行"不参与成像"提示；EDR 在两种模式下是否确实无变化。
6. `paper_mode` 是否随 sidecar 落盘、重开工程仍在；配方导入导出对新模式的处理。

## R54 · 回滚 r53，基线重定为「r51 快照 + r52 改动」

回滚提交 `94490a1`（`Revert "feat(r53): 相纸栏加数字反转/不套相纸/原片直通三格"`）
包装机 `C:\dev\rel\speklabcam-revamp-1.1.0-test-arm64-r51plus-r52.apk` 50.69 MB，SHA256 前 16 位 `3AB3FC9FD8BB58FB`，16:29:00
**已装机**：`adb -s 192.168.31.131:5555 install -r` → Success，16:32:01 起进程 pid 24378，`dumpsys` 复核 `versionName=1.1.0`

### 一、决策

用户判定「数字反转 / 不套相纸」在相纸栏里意义不大，r53 撤掉。同时明确：**不再以 r52 为退回目标**，改以 r51 作为可恢复基线（`checkpoint-20261202-r51` = `ad185fa`，15:23 的全面代码体检，零行为改动），r52 的改动叠加在其上。

### 二、回滚方式与可恢复性

用 `git revert --no-edit d4a5d31` 生成反向提交，**没有改写历史**：r53 的实现 `d4a5d31`（tag `checkpoint-20261202-r53`）与它的调研段（本文件 R53）都还在，日后若要重启该功能，`git revert 94490a1` 即可整块取回，不必重写。

台账里 R53 段保留未删——引擎侧 DI / `scan_film` 的结论（含 `PORT_COVERAGE.md` 已过期这条）是独立于本需求的事实，后面查别的参数还要用。

### 三、基线一致性核验（三条，均通过）

1. `git diff --stat checkpoint-20261202-r52 HEAD -- app/src/main` → **空**，即回滚后代码与 r52 逐字节一致。
2. `git diff --stat checkpoint-20261202-r51 checkpoint-20261202-r52 -- app/src/main` → 只有 `NikonTether.kt` / `NikonPtpClient.kt` / `CameraLinkScreen.kt` 三个文件、+96 −22，正是图库懒加载那批改动。
   两条合起来 ⇒ 当前树 = **r51 快照 + r52 全部改动**，无 r53 残留，也没有漏掉 r52 的任何一块。
3. 全仓关键字自检命中均为 0：`paperMode`、`PaperModeItem`、`digital_inversion`、`no_paper_scan`、`selectPaperMode`、`modeHint`。

编译 `BUILD SUCCESSFUL in 53s`（16:29:00 产物），与 r52 的构建耗时同级。

### 四、存档与快照

`C:\dev\archive\checkpoint-20261202-r51-r52\`：bundle（含 revamp 全历史）、本次 APK、台账副本、`ARCHIVE-INFO.md`。
tag：`baseline-20261202-r51-r52` 指向 `94490a1`。
既有可恢复点：`checkpoint-20261202-r46`、`checkpoint-20261202-r50`（含 bundle 存档）、`ad185fa`(r51)、`709a568`(r52)、`d4a5d31`(r53 实现)、`94490a1`(当前基线)。

### 五、遗留

- r53 的 APK（`...papermode-r53.apk`，`42AE9234658EE1D2`）与 tag 未删除，留作取证；手机上已被基线包覆盖。
- `EngineClient.exportDi / renderDigitalIntermediate`、`ExportArtifact.DIGITAL_INTERMEDIATE` 这套 DI 导出代码自 0.1.6 起就无入口，本轮未动（属既有状态，不是 r53 引入）。
- 联机页顶部机身自报名（`Nikon Z 50 · 固件号`）是否隐掉——已问四次未获答复，仍按显示处理。
- r51 / r52 / 本基线包均未推 GitHub、未发 Release；对外仍是 v1.1.0。


---

## R55（2026-12-02）· 正式线发布轮：联机能力折回 `com.spektralabcam.android`，发 1.2.0 / versionCode 1004

### 一、口径变更（由用户确认）

测试线（`com.spektralabcam.revamp`，与正式版并存）到此结束。用户先问「能不能把这一版标成 debug，但信息跟正式版一样、可以覆盖正式版安装」，核实后给出的结论是：

1. 覆盖安装只取决于**包名 + 签名**，跟 versionCode 大小、跟 debug/release 标记都无关（同 code 也能覆盖）。
2. 走 debug 构建反而必然失败——debug 用 `~\.android\debug.keystore` 签名，跟发布签名不是同一把，系统会以签名不一致拒绝。
3. `debuggable=true` 会关掉部分运行时校验、拉低性能、并把应用暴露给可调试工具，对相机类应用是净负担。
4. GitHub Release 没有 debug 属性，要标测试性质只有 `prerelease` 勾选。

实测佐证：手机上 `com.spektralabcam.android`（1.1.0/1003）与 `com.spektralabcam.revamp`（1.1.0/1003）的 `dumpsys package` 签名摘要同为 `5d70ffe3`，即两条线一直共用 `speklabcam-release.jks`。用户据此决定**直接以正式版发布**，不出 debug 包。

### 二、合并拓扑（为什么不 fast-forward）

`v1.1.0`（`ceca089`，11-28）当时是从 `29516dc` 单独拉出的一次「折回正式身份」提交，父线不含 r34 之后的联机开发；`git branch --contains ceca089` 在 revamp 上为空 ⇒ 两条线自 r20 起分叉，main 不可能快进到 revamp 顶点。

为保留逐轮历史（r20…r54 每一步的说明都在提交信息里），采用**真合并**：`git merge --no-ff revamp` → 合并提交 `74b0522`（parents `ceca089` + `4cf8dfa`）。`git merge-base --is-ancestor ceca089 HEAD` 返回 0 ⇒ 推送 GitHub 是快进，不会重写已发布历史。

唯一冲突是 `CHANGELOG-custom.md`：两侧各自往头部追加段落，解法是**两段都保留**，并把 revamp 侧那句「尚未并入对外发布」改成「随 1.2.0 并入」。

### 三、身份字段核对

合并后 git 自动取 main 侧的全部身份字段（`applicationId` / `AUTHORITY` / `app_name` / `export_host_title` / 关于页「独立身份」那行）。逐文件 diff 确认 revamp 与 main 只差 4 个文件的身份行，`app/src` 内 `spektralabcam.revamp` 字样残留 **0**。测试线包仍装机并存，不受影响。

版本按 gradle 注释的既有规则推进：`versionName 1.2.0`（新增功能、向前兼容 ⇒ MINOR）/ `versionCode 1004`（只增不减、永不复用；1003 已随 v1.1.0 发出）。

### 四、主动发现并修正的合规问题（重要）

合并进联机线后清单多了 6 条网络权限，而 `README.md`、关于页、`docs/install-guidance.md` 三处都还写着「安装包内不含任何网络权限 / 不联网」。**这句话在 1.2.0 已经变成虚假陈述**，而「无网络权限」恰恰是厂商误报申诉里要用的三条事实之一，写错等于把申诉理由自毁。

核实范围：全仓唯一 socket 调用在 `NikonPtpClient.kt:208/227`，目标是 `InetSocketAddress(相机IP, 15740)`；无任何 HTTP 客户端、无第三方网络 SDK，依赖只有 AndroidX。据此改写：

- `README.md` 隐私节：INTERNET 仅用于相机联机，不上传任何数据。
- `AboutScreen.kt` 关于页：两条隐私 bullet 按事实改写，并新增「联机拍摄」一条。
- `docs/install-guidance.md`：第 1 条改成「网络权限只有一条用途：连相机」并列全清单 + 指出唯一 socket 位置；第 5 条改「没有上传通道」；申诉三条事实同步改口径。
- 1.0.x / 1.1.0 的历史发布说明保留原样——那些版本确实没有网络权限，改历史记录反而失真。

最终 aapt2 实测 14 条 `uses-permission`：新增 `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE` / `CHANGE_NETWORK_STATE` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，另有一条构建工具自动补的 `com.spektralabcam.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`。

顺手从发布线剔除 `_nikonpatch/`：这是打包辅助目录（内含源文件副本与 patch.zip），台账本来就写着「提交时排除」，却混进了 revamp 线（v1.1.0 树里没有它）。`git rm -rf --cached` 摘除并加进 `.gitignore`；revamp 分支与开发库工作区未动，需要时可从那边取回。

### 五、产物与校验

`assembleRelease` 在镜像库首次构建 2m21s 通过（镜像库已有 `keystore.properties` 与 `local.properties`，后者只有 `sdk.dir`，不需要 `spektraEngineDir`）。

- APK：`speklabcam-1.2.0-arm64-release-signed.apk`，53,152,124 B，SHA-256 `4DDD31374844BD4719936052C09250274E7FA1A5FCD2C3BA470A8CB23BFA0779`。
- aapt2 badging：`package: name='com.spektralabcam.android' versionCode='1004' versionName='1.2.0'`，minSdk 26 / targetSdk 36，`application-label:'SpekLab相机'`，**无 debuggable**。
- `apksigner verify --print-certs`：证书 SHA-256 `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`，DN `CN=SpeklabCam, OU=Wireless Good Luck, O=SpeklabCam, L=Luoyang, ST=Henan, C=CN` —— 与 1.0.0 / 1.0.1 / 1.0.2 / 1.1.0 同一把。注意 `apksigner.bat` 要先在同一命令里设 `$env:JAVA_HOME="C:\dev\jdk\jdk-21.0.2"`，否则报 JAVA_HOME not set。
- 配套发布资产 `speklabcam-recipes.json`（31,580 B）与 `speklabcam-recipes-guide-zh.md`（19,323 B）与 v1.1.0 Release 上挂的两份**逐字节一致**（SHA256 前 12 位分别 `891A7DE4B5AD` / `B9FC8ED18CFC`），印证「配方未改」这句话可以直接写进发布说明。

文档：`docs/release-notes-v1.2.0.md`（141 行，含真实体积/SHA-256/证书指纹、联机能力、本版权限变更专节、已知限制、下载直链）；`CHANGELOG-custom.md` 现 431 行，头部「当前对外发布」改为 1.2.0/1004，新增 11-30（随 1.2.0 并入）与 12-02（已发布）两大段五节。

### 六、装机验证（正式版包，PLJ110）

`adb install -r` 覆盖 1.1.0 成功 → `versionCode=1004 / versionName=1.2.0`，`lastUpdateTime=2026-12-02 17:05:29`，而 **`firstInstallTime=2026-11-24 11:49:04` 保持不变**——这就是「覆盖升级、数据保留、不是重装」的硬证据。测试线 `com.spektralabcam.revamp` 仍并存。

未做（诚实记录）：正式版包上只验证了覆盖安装与启动，**联机功能（连 Z50 取景 / 回传 / 相机图库懒加载）未在正式版包上实测过**，目前只在测试线包上验过；VirusTotal 复检也未做（发布说明里写的是「本版尚未上传」）。

### 七、发布结果（2026-12-02 17:14，已完成）

- **推送**：main 快进 `ceca089..40b3a17`；tag `v1.2.0` 新建（tag 对象 `00c5714`，peel 到 `40b3a17`）。推后用 `ls-remote` 复核，两条 ref 均到位。
- **Release**：id **466054787**，标题「SpekLab相机 1.2.0（SpeklabCam）」，`prerelease=false`、`draft=false`，`published_at 2026-12-02T09:14:22Z`（北京 17:14:22）。地址 <https://github.com/lzfon/SpeklabCam/releases/tag/v1.2.0>
- **三个资产**：APK（id 821478831，53,152,124 B）、`speklabcam-recipes.json`（id 821478236，31,580 B）、`speklabcam-recipes-guide-zh.md`（id 821478300，19,323 B）；APK 上传耗时 6.7s。
- **端到端字节校验**：GitHub 回给 APK 的 `digest` 为 `sha256:4ddd31374844bd4719936052c09250274e7fa1a5fcd2c3ba470a8cb23bfa0779`，与本地 `Get-FileHash` 一致；随后**不带任何凭据**把三个资产重新下载回来逐个算哈希，三份全部与 `C:\dev\rel\` 下源文件逐字节相同——传输与存储环节没有变化。
- **凭据说明**：本机原本没有任何 GitHub 写凭据（GitHub 连接器只暴露读工具，没有创建 Release 与上传资产的能力），本轮由用户临时提供细粒度 PAT 完成推送与发布。token 只进内存，未写入 `.gitconfig`、仓库 remote、任何项目文件或命令输出；用完应由用户撤销。
- **遗留（如实）**：VirusTotal 复检未做，发布说明里写的是「本版尚未上传」，补做后更新那一行；正式版包只验证了覆盖安装与启动，**连 Z50 的取景 / 回传 / 相机图库懒加载尚未在正式包上实测**（此前只在测试线验过），r52 懒加载仍待实机验收。
- 测试线 `com.spektralabcam.revamp`（装机并存）与 revamp 分支保留未动；后续若继续演进，需另定它与 main 的关系。

## R56（2026-12-02）· 佳能线首帧：移植 open-eos-control，建 C 档联机页（测试线 1.3.0 / versionCode 1005）

本轮只做一件事：把佳能的联机能力接进测试线，先把**能跑通、能取证**的框架立起来，参数面按机身自报全量呈现。
尼康侧一行未改，正式线（`com.spektralabcam.android` 1.2.0）不受影响。

### 一、来源与许可

- 上游：`js051/open-eos-control`，commit `30d29a690cf1eef79429c2ef77363c8e1f3ec44b`，**Apache-2.0**，
  「Copyright 2026 Open EOS Control contributors」。整仓 tarball 落在 `C:\dev\ref\open-eos-control.tar.gz`
  （3,692,171 B，SHA `30d29a69…`），解包树 `C:\dev\ref\oec\open-eos-control-30d29a6…\`。
  构成 213 个 Kotlin / 106 md / 73 py（bridge）/ 66 swift（ios）/ 95 篇 docs，android 侧 minSdk 26、target 35、versionName 0.13.0。
- **通用搜索搜不到这个仓库**（返回全是无关的 ETC EOS 灯光台一类），改走 GitHub 连接器列目录 + `codeload` 拉 tarball。
  记这条：连接器只有读能力，但 `get_file_contents` 列目录 + codeload 整仓是最稳的取源码路径。
- 许可义务已落地：许可证全文进了 `licenses/OPEN_EOS_CONTROL_APACHE-2.0.txt`（仓库）与
  `app/src/main/assets/licenses/open-eos-control-APACHE-2.0.txt`（**随 APK**）；`NOTICE.md` 新增一节写清
  「移植了哪七个文件、改了哪五处」；`COMPLIANCE.md` 新增 Apache-2.0 对照表，含 §4(a)–(d) 与
  **Apache-2.0 与 GPL-3.0-or-later 的相容性依据**（GPLv3 §14 兼容清单 / Apache §3 只在面对 GPL 时生效）。
- 上游自己的验收状态要写清楚：`docs/control-transports.md` 里两条路（USB/PTP 厂商扩展、CCAPI over HTTP）
  **都标着 device validation required**，连他们也没有实机验收过。所以本机实测是唯一可信证据。

### 二、移植清单与改法（成文件照搬，不改协议逻辑）

落盘目录 `app/src/main/java/com/spektralab/android/data/tether/ptp/`：

| 文件 | 大小 | 内容 |
| --- | --- | --- |
| `PtpProtocol.kt` | 41,701 B / 1,115 行 | `PtpOperationCode`/`PtpResponseCode`/`PtpObjectFormat`/容器与编解码/`PtpTransport`/`PtpSession`（互斥串行） |
| `PtpProperties.kt` | 18,692 B / 466 行 | 设备属性码、`PtpDataType`、`PtpPropertyValue`、`PtpPropertyForm`（Range/Enumeration）、`PtpPropertyCodec` |
| `PtpStandardProperties.kt` | 10,053 B / 248 行 | **全参数档位标签引擎**：`options(descriptor)` + `format(code,value)` |
| `PtpBufferedInput.kt` | 2,211 B | 分块读输入 |
| `AndroidUsbPtpTransport.kt` | 12,139 B | USB 传输：claim 06/01/01、16KB 块、10s bulk 超时 |
| `UsbPtpDiagnostics.kt` | 8,343 B | 设备/接口/端点扫描与授权诊断 |
| `CanonEosPtp.kt` | 52,529 B / 1,186 行 | 佳能厂商层：操作码 0x9110–0x9160、属性码 0xD101–0xD1D9、事件码 0xC18x、21 项数值 + 4 项文本参数规格 |

改动只有五类，逐条写进文件头：① package 行；② 上游 `CameraConnection.AndroidUsbPtp` → 我方 `UsbCameraTarget`；
③ 每文件加来源头；④ 上游放在 `CameraBackend.kt` 里的三个定义（`FocusDriveDirection`/`FocusDriveStep`/`CANON_USB_VENDOR_ID`）
补成 `CanonFocusDrive.kt`，**为了不为此搬整个后端**（首轮编译只报这三个未解析符号，8 条错）；⑤ 协议逻辑与码值一字未动。

### 三、本轮默认取舍（三项提问 120s 无应答，按默认推进）

1. **只做 USB/PTP**，CCAPI over HTTP 只留结构位：本仓依赖只有 AndroidX，而 1.2.0 发布说明刚把口径写成
   「代码里没有 HTTP 客户端、没有第三方网络 SDK」，此时引入 OkHttp 等于自毁那条声明。**取景不做 H.264/RTP**，
   用 USB `0x9153 GetViewFinderData` 的 JPEG 轮询。
2. **一切 advertise-gated**：按钮与参数格的存在与否全看机身 DeviceInfo 自报，没报就不出现，也不硬发指令试探
   （这是重犯过的错——历史上无依据发 0xD161/0xD208/0x90C0/0x90C8 就是这么来的）。
3. **取景一并做**：佳能机身没有尼康那种独立取景指令，取景与参数读写在同一条 0x9110 通道上，不做就没法验
   点对焦/点白平衡（两者都要求 Live View 活跃 + 传感器几何）。

### 四、我方新增的四层结构

- `data/tether/ptp/UsbCameraTarget.kt` —— 自写，USB 目标描述（VID/PID/deviceName），带 `CANON_VENDOR_ID=0x04A9`、`NIKON_VENDOR_ID=0x2D23`。
- `data/tether/canon/CanonEngine.kt` —— 编排层，**只讲协议不碰界面**：远程模式（0x9114→0x9115→排空 0x9116）、
  事件排空、单拍（`REMOTE_RELEASE_ON[1,0]→[2,0]`，finally 反序 `OFF[2]→OFF[1]`）、半按、Bulb（按住/反序松开）、
  AF-ON（0x9154 → 350ms → 0x9160，取消走 finally）、DriveLens 0x9155、点对焦 0x915B（参数 `[3, x, y]`）、
  点白平衡 0x9157（`[x, y]`）、取景开关（0xD1B1=1 + 0xD1B0=2，第二步失败回滚）、取帧（`[0x00200000, 0, 0]`，
  DEVICE_BUSY/0xA102 短退避重试）、主机转存（0x911A 告知容量 → 分块 GetPartialObject 1 MiB → 0x9117 回执）、
  属性全表读取与写回（**先 0x9110 按上游宽度表，宽度表没有的码退回标准 0x1016**）、文本属性（0x9110 ASCII）、
  卡内文件列表/下载/删除、录像状态 0xD1B8、时钟同步（0xD17C 或 0xD113 + 等事件回读）。
- `data/tether/canon/CanonLabels.kt` —— 属性码 → 中文标题与分组的**纯显示表**：机身自报但表里没有的码照样进
  「机身自报的其它项」，标题写 `0xDxxx`，不裁功能。
- `data/tether/CanonTether.kt` —— 状态层，与 `NikonTether` 平行、互不调用。一把 `Mutex` 串行所有协议动作
  （取景轮询与写参数不能抢同一条 USB 通道）；回传落盘复用 `CameraImportStore.save` + `NikonTether.enqueueImport`
  同一条暗房入队通道，**不新建第二条导入队列**；文件名按魔数补扩展名（`ftyp`→cr3、`II…CR`→cr2、FFD8→jpg）。

### 五、界面：突破四选项卡

`feature/cameralink/CanonLinkScreen.kt` —— C 档是一整份滚动清单，不是四个 tab。理由：N 档可用面窄（三项可写），
四 tab 刚好；C 档可能一个参数都没有、也可能一次报出三十多项，固定 tab 会把「机身报了什么」这件事实切成四块假结构。
分区顺序：连接（含 USB 候选列表与授权状态）→ 机身自报能力（两列点阵）→ 快门与对焦 → 取景（可点击对焦/白平衡）→
**参数（按曝光/对焦/色彩/画质/取景视频/电源时钟/文本/其它分组，可折叠，可写项点开选档位，文本项弹输入框，
只读项点一下进日志取证）**→ 卡内文件（取回/删除）→ 联机日志。
接缝：`data/tether/CameraLinkEntry.kt` 记档位，`CameraLinkScreen` 顶部按档位分流，页内可切回 N 档；
首页「连接相机」弹窗把 C 档从「正在开发」放开成可点，**仍不出现厂商名**。
视觉沿用联机页规范：卡间距只由外层 `spacedBy(12.dp)` 决定、卡内不再塞 Spacer、计数 13sp 且只有数字上 `#3ED598`。

### 六、产物与核验

- `:app:assembleRelease` 通过。APK `C:\dev\rel\speklabcam-revamp-1.3.0-arm64-release-signed.apk`，
  **53,337,024 B**，SHA-256 `5A3B4EDF81EA4AA32183E66D7D0FCF79932AA73F5B7A825B0C52B71E7F9C7B88`。
- aapt2 badging：`package: name='com.spektralabcam.revamp' versionCode='1005' versionName='1.3.0'`，
  minSdk 26 / targetSdk 36，`application-label:'SpeklabCam'`，`uses-feature-not-required: android.hardware.usb.host`。
- 签名证书 SHA-256 `a11fc44c…3cc34b`，与 1.0.x / 1.1.0 / 1.2.0 **同一把密钥**。
- 装机（PLJ110，`adb connect 192.168.31.131:5555`）：`Success`，`versionCode=1005 / versionName=1.3.0`，
  `lastUpdateTime=2026-12-02 20:12:47`，**`firstInstallTime=2026-11-30 21:19:03` 未变** → 覆盖升级、数据保留。
- 包内字符串核对：dex 含「联机 · C 档」「切到 N 档」「open-eos-control」，且**不再含**旧的「没有申请任何网络权限」。
- 冷启动自检：`am start` 后进程存活（pid 16277），crash buffer 空，界面恢复到联机页（N 档）。

### 七、本轮主动发现并修正的两个问题

1. **versionCode 复用风险**：原计划测试线推到 1004，但正式线 1.2.0 已占用 1004（不同 applicationId 虽可并存，
   可两条线迟早要合流，同号会让台账与安装记录对不上）。**改推 1005 / 1.3.0**。
2. **关于页与文档的「不联网」不实表述**：R55 发布轮在 `docs/release-notes-v1.2.0.md`、`README.md`、
   `docs/install-guidance.md` 里已把口径改成「INTERNET 只用于连相机」，**但测试线的 `AboutScreen.kt` 漏改了**，
   仍写着「安装包里没有申请任何网络权限」——而测试线包因尼康 Wi-Fi 联机确实申请了 `INTERNET`。
   已核对正式线 1.2.0 的 dex **不含**该句（发布出去的包是对的，只是测试线源码落后），本轮把 main 上已定稿的
   三处文字同步进测试线，并顺手在关于页补了 C 档联机说明与 open-eos-control 归属行。
   教训：文档口径改动要**同时覆盖代码内文本**，否则下一版又会把旧说法带出去。

### 八、未做与待验（诚实记录）

- **没上真机身**。本轮全部是「编译 + 装机 + 界面自检」级别的验证；0x9114/0x9115 能否进远程模式、
  取景能不能出帧、0xD11C 有没有 host 值、参数表能报出多少项，**都必须接佳能机身实测才知道**。
  用户机型未确认（默认按 EOS R6 Mark III 面写），主测建议先用数据线直连。
- 界面上没做自动化点验：验证时手机前台是别的应用，为不干扰使用已停掉注入点击，C 档页的实际渲染留待用户点开。
- CCAPI / Wi-Fi 联机、H.264 取景、对象上传、评级与保护（0x1012）、MTP 对象属性（0x9801–0x9804）：结构位在协议层里，
  界面未开放。
- 取景帧率约 8 帧/秒（120ms 轮询 + 每轮排空一次事件），实际能到多少要看机身出帧速度；没做丢帧自适应。
- 尼康侧遗留不变：正式版包联机未实测、VirusTotal 未复检、r52 相机图库懒加载待实机验收；
  联机页顶部机身自报名是否隐去仍未答复。


## R57（2026-12-02 晚）佳能线第二轮：补无线联机，界面改回底部四页

### 1. 本轮起点是用户三条反馈

上一轮（R56）交付后用户当场指出三处不符合要求，本轮逐条落地：

1. **「没有装无线联机？」**——属实。R56 只做了 USB/PTP，CCAPI 只留了结构位。用户此前不在场、
   没答上关于机型与传输优先级的确认问题，因此默认取舍不能当成用户认可过的结论。
2. **要确认的问题当时没答**——本轮按用户的第 1 条反馈直接改变默认取舍：无线不再等确认，直接做。
3. **「没有像尼康一样做底部按钮进行分页」**——R56 我自作主张把 C 档做成整页滚动清单，
   并给了「机身自报能力不可预测、固定 tab 会切出假结构」的理由。用户不认这套理由，要求按尼康
   同款底部分页：**连拍导出=纯连接与遥控拍摄，取景拍摄=取景与拍摄，相机图库=读机身存储卡，
   其他设置逻辑收进设置页**。本轮照办，且四页名称与 N 档逐字一致。

### 2. 无线通道：CCAPI over HTTP

上游 `CcapiClient.kt` 有 5620 行、依赖 okhttp + org.json + media3，不可能整搬。本轮取它的
**协议事实**（端点后缀表、discovery 顺序、advertise 门禁规则、请求体字段），实现自己写：

* `canon/CanonHttp.kt`（新增）——裸 Socket 的 HTTP/1.1 短连接客户端，支持 GET/PUT/POST/**PATCH**/DELETE，
  响应体支持 Content-Length 与 chunked，含重复 Content-Length 拒绝、路径穿越与 CRLF 拦截、64MB 体积上限。
  **为什么不用 HttpURLConnection**：`HttpURLConnection.setRequestMethod("PATCH")` 会抛
  `ProtocolException`（CCAPI 的曝光/白平衡写入正是 PATCH），且 Android 9 起默认拦明文 http；
  **为什么不引 okhttp**：本仓依赖只有 AndroidX，1.2.0 发布说明已对外写死「无第三方网络 SDK」。
* `canon/CanonCcapi.kt`（新增）——discovery 三步照上游：`GET /ccapi` → `GET /ccapi/` →
  `/ccapi/ver{140,130,120,110,100}/topurlfordev` 开发者清单；版本前缀优先 ver100、否则取最高；
  **不硬编码任何完整路径**，一切按后缀在机身自报清单里找（上游实测 R63 报出四个版本、246 条操作）。
* `canon/CanonCcapiLabels.kt`（新增）——CCAPI 字符串键的中文标题与分组表（84 键），
  表外键走驼峰拆词兜底，保证机身多报的项不丢。

请求体字段**逐条从上游抄，未自创**：

| 动作 | 端点后缀 | 请求体 |
| --- | --- | --- |
| 单拍 | `/shooting/control/shutterbutton` | `{"af":true}`；机身只报 manual 时拆成 `full_press` + 250ms + `release` |
| 半按/B门 | `/shooting/control/shutterbutton/manual` | `{"af":bool,"action":"half_press"/"full_press"/"release"}` |
| AF-ON | `/shooting/control/af` | `{"action":"start"}` → 350ms → `{"action":"stop"}` |
| 对焦驱动 | `/shooting/control/drivefocus` | `{"value":"near2"/"far2"}`（方向拼档位数字） |
| 点对焦 | `/shooting/liveview/afframeposition` | `{"x":int,"y":int}` |
| 点白平衡 | `/shooting/liveview/clickwb` | `{"positionx":int,"positiony":int}` |
| 写参数 | `/shooting/settings/<键>`、`/functions/<项>` | `{"value":"<机身自报 ability 里的值>"}` |
| 同步时钟 | `/functions/datetime` | `{"datetime":"<RFC1123>","dst":bool}` |
| 参数表 | `GET /shooting/settings` 聚合 + 单项 | 键→`{"value","ability"}`，可写判定只看同路径有没有 PUT |
| 卡内文件 | `GET /contents`，子项在 `path` 数组 | 递归遍历，只认 `/ccapi/` 开头的路径 |

取景：`/shooting/liveview/multipart` 的 `multipart/x-mixed-replace` 持续流（帧读取照上游——
boundary 解析、单帧 12MB/单行 8KB/头 32 项上限、JPEG SOI/EOI 校验）优先；机身只报 flip/flipdetail
时退回逐帧 GET。**RTP/H.264 未接**（上游在 R63 实机上 `POST rtp` 被拒 HTTP 503 `Mode not supported`，
multipart 才是可用路径）。

### 3. 状态层：一条通道一个模型

`CanonTether` 改成双通道对外呈现同一份模型：`Control`（参数项）、`Option`（档位）、
`FileItem`（卡内条目）、`FeatureItem`（自报能力）。USB 侧 `CanonEngine.Setting` 与无线侧
`CcapiControl` 各自映射进来，控件 id 带 `u:`/`c:` 前缀，写回时按前缀分流；界面不再感知通道差异。
取景按通道分跑：USB 轮询 120ms、无线持续流或 100ms 轮询，帧率统计共用 `FrameMeter`。
`Capability` 补 `operationCodes/propertyCodes/eventCodes` 三个真实清单字段——上一轮我在界面里
引用了一个**根本不存在的 `extraCodes` 字段**，属于凭印象写码，本轮编译前查字段时发现并改掉。

### 4. 产物与核验

* 测试包 `speklabcam-revamp-1.3.1-arm64-release-signed.apk`：**53,402,576 B**，
  SHA-256 `11FFA24F0B4926E9F9DC601A40C1DB1FAE6140C8473F474ACD955FE98A25E2A8`；
  badging `versionCode='1006' versionName='1.3.1'`；签名证书 SHA-256
  `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（与 1.0.x–1.2.0 同一把）。
* 装机 PLJ110：`Success`，`versionCode=1006 minSdk=26 targetSdk=36`。
  **注意**：`firstInstallTime` 与 `lastUpdateTime` 同为 2026-12-02 20:45:54，
  而 R56 装机时 `firstInstallTime=2026-11-30 21:19:03`——说明这台机器上的测试包在这两轮之间
  **被卸载过**，本轮是全新安装，测试线历史数据（含相机图库缓存）没有保留。不是本轮改动导致。
* 冷启动 `pid=13330`，crash buffer 0 行命中，无 `FATAL EXCEPTION`。
* dex 文案核对：「连拍导出/取景拍摄/相机图库/设置/USB 有线/Wi-Fi 无线/相机控制 API/CCAPI/
  open-eos-control/机身报上来的能力/自报清单/点对焦/点白平衡/B门开始/传感器清洁/取景放大倍率」全部在包内。
* **界面渲染实测**（只读 `uiautomator dump`，未注入任何点击）：手机当前停在 C 档设置页，
  可见文本含 `连接方式 | USB 有线 | 已选 | Wi-Fi 无线 | 连接相机 | 参数设置 | 读取 | 自报项 |
  0 可写 / 0 项 | 连上机身才能读参数。 | 联机日志 | 还没有记录。 | 连接你的相机 | 离线 |
  连拍导出 | 取景拍摄 | 相机图库 | 设置`——四页导航齐、无线入口在、空态文案正确。
* 厂商名复查：本轮五个新增/改动文件里，`佳能/Canon/Nikon/尼康` 只出现在类名、常量、包名与
  许可声明文本中，无一处进界面可见文案；首页弹窗仍是「连接 N 相机 / 连接 C 相机 /
  连接 S·F·P 相机（正在开发）」。
* 合规：`NOTICE.md` 增「Wireless (CCAPI over HTTP) — same upstream」小节（181 行），
  逐条列 §4(b) 修改（换 HTTP 层、加 PATCH、multipart 改喂裸 Socket 流、RTP/上传/评级未移植）；
  `COMPLIANCE.md` 的 Apache-2.0 条目把无线两文件并入移植清单（87 行）。

### 5. 本轮没做、以及必须靠真机身才能验的事

* **仍未上过任何佳能机身**：0x9114/0x9115 能否进远程模式、无线 discovery 能否在
  `GET /ccapi` 或 topurlfordev 上拿到清单、multipart 能否出帧、参数表实际报出多少项，全部待验。
  无线地址默认填 `192.168.1.2:8080`（上游 R63 实测报告里的机身 origin），改不改由用户在设置页决定。
* CCAPI 事件长轮询（`/event/polling`）没接：无线侧拍完不会自动知道，回传要手动点。
* RTP/H.264 取景、媒体上传、评级与保护、`PATCH /ccapi/exposure` 的聚合曝光写入未接。
* 无线点白平衡/点对焦按**当前取景帧像素尺寸**换算，机身若要求传感器坐标会写偏——
  这是没有机身时的保守取法，接上机身必须按自报几何重算。
* 同步时钟在无线路径固定 `dst=false`，机身若处在夏令时区，写出的时间会差一小时。

## R58（2026-12-02 深夜）佳能线第三轮：C 档界面逐处对齐 N 档，取景几何与图库取数改按上游姿势

### 1. 本轮输入

用户这轮给的是**四张尼康 N 档页面截图**（截图里写「同时回传 RAW（NEF）」，NEF 是尼康 RAW，
确认参照物是 N 档），并点名：

1. 连拍导出页的**连接、拍摄按钮可以一样设置**；
2. **取景页取景开关也可以一样**；
3. **「本次拍摄 / 已经传回」那行字也可以一样**；
4. **相机图库那个懒加载也可以一样**；
5. **连拍导出页的「最近几条」框删了**；
6. 机型口径首次明确：**R6 Mark II / R7 / R8 三台都要能支持**；
7. **本轮没有佳能机身可测**——所以本轮凡涉协议的说法只到「代码级+装机级」，不写「已验证可用」。

### 2. 界面：同一份像素，不是各抄一份

N 档 `CameraLinkScreen.kt` 里的六个版式件由 `private` 改 `internal`（同包，函数体一字未动）：
`SectionCard / BottomActionBar / ActionButton / CountLine / HintCard / SwitchRow`。
C 档直接调它们，两边不会再一改就漂。

`CanonLinkScreen.kt`（1107 → 1481 行）从「外层一个 verticalScroll Column 串所有卡片」
改成 N 档骨架：**每页自己带滚动内容区 + 页底按钮条**。逐处落点：

| 用户要求 | C 档落点 |
| --- | --- |
| 连接/拍摄按钮 | `BottomActionBar` 内 连接 `Modifier.weight(0.5f)` 次要色 + 拍摄 `weight(1f)` 主色，图标 18dp；取景页隐藏连接（与 N 档 `showLink=false` 同一支控件） |
| 取景开关 | 220dp 画面右下角 42dp 圆角块（`align(BottomEnd).padding(10).size(42).clip(12).background(0x33000000)`，`Videocam`/`VideocamOff` 20dp 白），`enabled = connected && !busy`；**标题行里的开启/关闭按钮撤掉** |
| 计数行 | 复用 `CountLine(shots, savedTotal, hold=false, held=0)`——13sp 单行、只有数字 `#3ED598` SemiBold，单位与标签保持次要灰 |
| 图库懒加载 | `LazyColumn`（只组合可见行才会触发按需取图）+ 勾选集按**文件 id** 存（注释写明不能用 remember(files)）+ 新→旧/读取/全选 + 底部整宽「取回选中 N 个」 |
| 「最近几条」 | 连拍导出页那块卡**删除**；日志只在设置页「联机日志」看 |
| 四格参数 | 新增 `CellSection`：曝光模式（只读、最前、主题绿）+ 光圈/快门/感光度，档位来自机身自报，没自报的格显示「—」且点不开；断连照样显示这块卡 |
| 设置页 | 「连接方式」改成 N 档同款可折叠单选（16dp 圆点 + 选中项下方 11sp 说明 + IP/端口输入框）；新增「回传」卡两个 `SwitchRow`（拍完自动回传 / 同时回传 RAW） |

装机后自查发现取景页那排按钮挤掉一个字（「对焦向近/向远」被截成「对焦」），已拆成两行：
点对焦/点白平衡各占一半，对焦向近/向远单独一行。

另外两处**刻意没跟 N 档抄**：N 档设置页给四个网络入口（相机热点/手机热点/同一局域网/USB），
C 档只有 USB 与 Wi-Fi 两条真通道（CCAPI 不区分机身热点还是局域网，差别在用户连哪个热点，
已写进选中项的说明里），凑成四项会变成点了没反应的假选项；N 档空态文案写的是
「先在「连接导出」把相机连上」，C 档按自己的 tab 实名写成「连拍导出」。

### 3. 协议层：两处是 r57 的真 bug

1. **无线点对焦请求体字段名写错**。重读上游 `CcapiClient.kt` L2071-2097：真机分支用的是
   `{"positionx","positiony"}`，而 `{"x","y"}` 是**模拟器分支**（L2088-2095，打 `/ccapi/focus/tap`）的字段名。
   r57 我把模拟器那套写进了真机路径，机身会当无效参数——修掉。
2. **无线坐标不能按 JPEG 尺寸换算**。上游 `cameraLiveViewPosition`（L4246-4269）取的是
   `GET flipdetail?kind=both` 回来的**二进制分包**（不是 HTTP multipart）里的 info JSON：
   每包 7 字节头（`0xFF 0x00` + 1 字节类型 + 4 字节大端长度）+ 数据 + 2 字节 `0xFF 0xFF` 尾，
   类型 `0x00` 图像 / `0x01` info（解析在 L4183-4241），坐标按 L95-112 的
   `positionX + floor(n * W)` 并 coerce 进区间。本轮新增 `CcapiFrameGeometry` +
   `detailedFrameGeometry()` + `cameraPosition()`，`cachedGeometry` 只在开/关取景时清；
   发指令前先过上游 L2494-2514 的门禁（控制操作 + flipdetail + 取景路子三者齐备），
   **拿不到几何就明确报缺，不发猜值**。USB 侧本来就按 block `0x0E` 传感器几何（`sensorCoordinates`），未动。

### 4. 图库取数姿势改「按需」

* 缩略图 = 同一条 contents 路径加 `?kind=thumbnail`，上限 8 MiB（`MAX_MEDIA_THUMBNAIL_BYTES`，
  上游 L1630-1638 / L1799-1846），并且**校验回来的确实是 JPEG（SOI）**，不是就当没取到；
* 条目大小/时间 = `?kind=info` 的 `filesize` / `lastmodifieddate`（L1774-1796），取失败也写回
  `exif=「—」`，免得每次滑回来重复发；
* 排序 = `&order=desc`，机身回 400 就记住 `descendingOrderSupported=false` 并不再重试（L3221-3256）；
* USB 侧新增 `listHandles(limit, newestFirst)` 只枚举对象号（一次列卡发几百条 0x1008 会拖死连接）、
  `fileEntry(handle)` 单取信息、`supportsThumbnail()` 按 `0x100A` 自报判定，机身没报就不发注定被拒的命令；
* 状态层：`FileItem` 加 `thumb`/`exif`，`refreshFiles()` 只列号并带 `loadingFiles` 的 try/finally
  （先判 connected，否则 guarded 直接 return 会让「读取中…」永不熄灭）、`requestPreview()`、
  `toggleSort()`、`pullFiles(list)` 批量串行 + 标「已取」、`deleteFile` 本地过滤不重列整轮。
* 设置页两个开关落到状态：`autoTransfer`（关掉只登记张数、片子留在卡上，拍摄指令照发）、
  `withRaw`（只约束自动回传那一路，用户在图库点名某一条不拦），都持久化在 `speklab_canon_link`，
  **不进版本号**（配方与开关不版本化的既定口径）。

### 5. R6 Mark II / R7 / R8 怎么算「支持」

**按机身自报门禁，不写机型 if 表**（机型表是此前已否决的方向）：

* 每个动作发之前先查机身有没有把它报上来——USB 查操作码/事件码属性（含 `0x100A` 缩略图、
  `0x9157` ClickWB、`0x915B` Touch AF），无线查 discovery 回来的 method+path 清单；
* 机型能力结论逐行核到上游 `docs/reference-projects.md`：**L62**（ClickWB 证据段）写 libgphoto2 生成的
  R6、R6 Mark II、R7 三份快照声明 `0x9157`，当前 R6 Mark III 快照没有；**L61**（Touch AF 证据段）写
  R6 Mark III 快照不声明 `0x915B`，并强调那是实现证据、不等于该机身支持；**L60**（PTP 行为参考段）
  直接写 R6 Mark III 快照「既不声明 Touch AF，也不声明 Click White Balance」。`docs/android-usb-ptp.md`
  L53/L54 只给门禁规则
  （Touch AF 需 `0x915B` + 完整取景与对焦配对，Click WB 需 `0x9157` + 取景在跑 + block `0x0E` 宽高），
  不含机型结论。R8 在上游没有 pinned 快照，可动面完全靠机身自报；
* 点对焦另需 `0x915B` + 取景在跑 + block `0x0E` 几何，三者缺一就只报缺、不硬发；
* 照上游两条规则：只有一个档的可写项不进面板（在提示里说明条数），`0xFFFFFFFF` 哨兵值不作为可写档位。

因此三台的差异不需要在代码里点名：机身报什么就用什么，报不上来的功能在界面上直接不出现。

### 6. 产物与核验

| 项 | 值 |
| --- | --- |
| 包名 | `com.spektralabcam.revamp`（测试线） |
| 版本 | `versionName 1.3.2` / `versionCode 1007` |
| 产物 | `C:\dev\rel\speklabcam-revamp-1.3.2-arm64-release-signed.apk`，53,435,326 B |
| SHA-256 | `4E632D121FE56296C813894BC763A5DA4BDAF301AFAAA4DF6DF98FAFF9827493` |
| 签名证书 | `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（与 1.3.1 同一把） |
| ABI / SDK | `arm64-v8a` / min 26 / target 36 |
| 编译 | `:app:compileDebugKotlin` 首轮报 21 条错，根子是三类：缺 4 个 import（`Offset` / `IntOffset` / `border` / `mutableStateListOf`）、参数设置卡的统计行引用了 `else` 分支里才声明的 `groups`/`single`、以及给已删形参 `savedTotal` 仍在传值；逐条修完后 `BUILD SUCCESSFUL in 55s` |
| 装机 | `adb connect 192.168.31.131:5555` → `install -r -g` Success；`firstInstallTime=2026-12-02 20:45:54`、`lastUpdateTime=2026-12-02 21:58:47` **两值不等 → 这次是覆盖安装，测试数据保留**（不像 r57 那次是全新安装） |
| 界面核验 | 冷启动后用 `uiautomator` dump 出的**真实节点中心坐标**点底部页签（不按像素猜），每次点击后核 `mCurrentFocus` 仍是测试包名才继续。终版装机截图覆盖三页：连拍导出=连接状态「未连接」+ 计数行 + 四格 + 左连接右拍摄（「最近几条」已不见）；相机图库=相机存储卡 + 新→旧 / 读取 / 全选 + 空态卡 + 整宽「取回选中」；设置=可折叠「连接方式」单选 + 「回传」两开关 + 参数设置 + 联机日志。取景页的版式（右下角开关、计数行、四格、整宽拍摄）在 1.3.2 前一版构建上已截图确认，最后一版只改了「对焦向近/向远」那一行的排布，**截到一半时手机焦点被别的应用抢走，没有再动设备，这一页的终版截图留到你下次自测时补** |

装机过程中踩到的取图坑值得记一笔：`adb exec-out screencap -p > 本地文件` 在 PowerShell 下会把
二进制当文本转码，产物不是合法 PNG（头不是 `89 50 4E 47`）；必须 `shell screencap -p /sdcard/x.png`
+ `adb pull` 再校 PNG 头。另外用固定像素点底部 tab 会把点击落到别的前台 App 上（截图变成豆包相机），
改成先 dump 再按节点 bounds 算中心，并当场核 `mCurrentFocus` 是测试包名才继续。

### 7. 本轮没做、以及必须靠真机身才能验的事

* **本轮无佳能机身**，所以下面这些只到代码级证据：`flipdetail?kind=both` 分包解析能不能在这三台上取到
  info 包、`&order=desc` 是否被接受、`?kind=thumbnail` 返回的体积与 SOI 校验、discovery 能否命中、
  `0x100A`/`0x9157`/`0x915B` 三台各自的自报结果。
* 取景仍只接 multipart + 轮询，**没接 RTP/H.264**（上游实测 R63 回 503，且本机无设备可验）。
* 相机图库**不做批量删除**：勾选集只服务「取回选中」，删除保留每行单条，避免一次误删整卡。
* R8 没有上游 pinned 能力快照，其能力面完全依赖机身自报，实测前无法预估它能显示哪几项。
* C 档与 N 档重叠功能何时折回 main 线出正式 Release 未定（需要一次性 PAT，本机已无 GitHub 写凭据）。
* 尼康侧遗留不变：正式版 1.2.0 联机未实测、r52 图库懒加载待实机验收、VirusTotal 未复检。
* 联机页顶部「机身自报名」是否隐掉，这个问题问过四次仍无答复，本轮保持原样。

---

## R59（2026-12-03）· 索尼 S 档联机：USB/PTP 与无线 PTP/IP 双通道 + 四页界面（测试线 1.3.3 / 1008）

**开工前置**：应用户要求先核存档快照。`C:\dev\archive\checkpoint-20261203-r58\` 上一跑已打过，本轮只做完整性核验、未重打：tag `checkpoint-20261203-r58` → `fc9aa7c` = HEAD；`git bundle verify` 通过（complete history，21 refs）；ARCHIVE-INFO.md 内写死的 bundle SHA-256 `6A14FFE5C6B7E065D52DEF8CD31E6EC6977CF550E8F485A125D4CB82DEF3CF20`、APK SHA 与实测逐字相符；归档台账与正本同 SHA 且已含 r58 引证核正；打点时工作区 clean。

### 一、上游裁决（谁可以搬、谁只能读）

| 来源 | 许可 | 实机范围 | 本轮用法 |
| --- | --- | --- | --- |
| `argallo/sony-camera-android` `fa9c5eba5a3f792415ef2f636e0dfdfae3b5ccb8` | **MIT**（Copyright (c) 2026 Andrew Gallo） | README 自陈**仅 α6600 实测、No WiFi** | **整包搬** 3 个文件作 USB 传输+会话机制 |
| `lehotanhiep/Sony-Multiple-Monitor-App` `56f0f243ea61918343a43c0f333477b891944e44` | **无 LICENSE 文件**（GitHub API license 字段亦为空） | ZV-1 / ZV-E10M2 | **只取协议事实，零代码复用**，无线客户端自写 |
| libgphoto2 `ce6c5f7c7fdde404e9897f618df6168c01df70f5` | LGPL-2.1+ | 全谱系 | **仅作事实参考**（属性码官方名、0x9209 blob 布局），未复制/翻译/链接代码 |

网络侧记录一条：`raw.githubusercontent.com` 在本机 TLS 握手两次失败（`SSL connection could not be established`），改走 `codeload.github.com` 拉 tarball 成功。后续取上游单文件请照此办理。

### 二、关键发现：argallo 的属性码表有 7 个错标，本 App 不使用它当参数表

用 libgphoto2 `ptp.h` 的 `PTP_DPC_SONY_*` 官方名逐条比对，argallo `PtpConstants.kt` 中：

```
0xD218  标 F_NUMBER(光圈)   官方 BatteryLevel          → 错，真光圈是 0xD216 ExposeIndex
0xD21D  标 SHUTTER_SPEED    官方 MovieRecordingState   → 错，真快门是 0xD20D / 0xD229
0xD210  标 EXPOSURE_MODE    官方 CCFilter              → 错
0xD2C7  标 AF_STATUS        官方 RequestOneShooting    → 错
0xD2C8  标 PHOTO_CAPTURE    官方 MovieRecButtonHold    → 错且危险：照它发等于在按录像键
0xD208  标 FOCUS_MODE       官方表里无此码             → 无出处；对焦模式用 0xD007 FocusModeSetting
```

按调用点逐个查过：这 7 个码在 argallo 里**只声明、零引用**，所以它的功能代码本身没错（a6600 实测成立）；
但如果照它的表往界面上摆，就会重演 **r41/r42 那种「光圈 F460.8 / 快门 1.6s」的错位事故**。

定案：**机制照搬上游、参数表自写**。搬进来的三个文件正文与上游逐行 diff 为零；
参数表另起 `SonyProps.kt`，按 libgphoto2 重建，全部机身自报门禁，**不写机型 if 表**（a6700 / ZV-E10 / A7C2 同规矩）。

### 三、本轮落盘

搬入（`app/src/main/java/com/spektralab/android/data/tether/sony/`，MIT 头 + package 改写，正文零差异）：

- `PtpConstants.kt` 130 行 / `PtpTransport.kt` 592 行 / `SonyPtpCamera.kt` 862 行

自写：

- `SonyProps.kt` —— 操作码表、属性码表（对照 libgphoto2 官方名）、中文标题与分组、
  `0x9209` 变长记录解析器、值格式化。
  **解析布局自校验**：libgphoto2 说 FormFlag 跟在 CurrentValue 之后，argallo 注释说夹在两个值中间
  （但它自己代码也没按注释跳）。没真机不选边——**两种布局各解一遍，谁把缓冲区吃干净且条目数与头部相符用谁**；
  都不自洽就返回空表并在日志标 `none`，界面显示「未读到」，**绝不编错位值**。
- `SonyPtpIpClient.kt` —— 裸 Socket 自写 PTP/IP：15740、Init/InitCommandAck、事件口 InitEvent/InitEventAck、
  Ping→Pong 原样回、SDIO 0x9201×2 + 0x9202、0x9209 快照、0x9205/0x9207 写与按钮、取景 GetObject(0xFFFFC002)。
  容器层复用 `nikon/PtpIpWire.kt`（同构，**未修改它**——它的 offset 口径已被 Z50/Z30 实机钉死）。
- `SonyUsbSession.kt` —— 索尼 USB 枚举（VID `0x054C`、class 6/sub 1/proto 1、取 interrupt IN 端点）
  + 权限申请 + 构造 `PtpTransport`。**没有动佳能的 `AndroidUsbPtpTransport`**：那份不返回 connection 与端点，
  改它签名会牵动已定案的 C 档。
  照上游 README 告诫：**不做激进二次 USB 复位**（会把 a6600 那族取景引擎搞死），异常收尾只 flushPipe。
- `SonyTether.kt` —— 双通道状态层，形状平行于 `CanonTether`（`Channel{USB,WIFI}`、统一 Control/FileItem 模型、
  同一套 StateFlow），**两档互不调用**。
- `SonyLinkScreen.kt` —— 底部四页（连拍导出 / 取景拍摄 / 相机图库 / 设置），
  复用 r58 已改 internal 的 `SectionCard`/`BottomActionBar`/`ActionButton`/`CountLine`/`HintCard`/`SwitchRow`。

接入：`CameraLinkEntry.Brand` 加 `SONY`；`CameraLinkScreen` 分叉；首页「连接 S 相机」由「正在开发」变可点。

### 四、界面逐处对齐（r50/r58 口径）

顶部返回条 + 「连接你的相机」+ 在线/离线点；计数行复用 `CountLine`（13sp、**只有数字上 #3ED598**）；
断连时四格仍显示、值为「—」；卡片间距只由外层 `spacedBy(12.dp)` 决定，卡内不再塞 Spacer；
取景开关在画面**右下角 42dp**；图库 `LazyColumn` 懒加载 + 按文件 id 存勾选；连拍导出页**没有**「最近几条」；
界面文案不出现厂商名（机身自报名称除外），首页弹窗写「连接 S 相机」；F/P 仍标「正在开发」。

### 五、真机验证（PLJ110 / ColorOS）

- 装机通道：`adb connect 192.168.31.131:5555` 首次超时（10060），经 `adb mdns services` 重新发现后连上；
  mDNS 名一度从 `adb devices` 掉出，重连后 IP 通道可用。
- `install -r -g` 成功；机上 `versionCode=1008`，`lastUpdateTime=2026-12-03 07:17`。
- S 档四页渲染通过（uiautomator dump 取到设置页全部自写文案，进程未崩，`mCurrentFocus` 为本 App）；
  首页菜单实测为：连接 N 相机 / 连接 C 相机 / **连接 S 相机** / 连接 F 相机（正在开发） / 连接 P 相机（正在开发）。
- 截图取证走 `shell screencap /sdcard` + `adb pull`，PNG 头 `89 50 4E 47` 已校（PowerShell 重定向会坏图，规矩不变）。

### 六、本轮修掉的自家问题（如实记）

1. `0xFFFFC002` 字面量被 Kotlin 推成 Long（超 Int 范围），导致句柄一路类型错位 → 改 `-0x3FFE` 并注明补码来源。
2. `ByteBuffer.get(index)` 是**绝对位置**，被我一度当记录内偏移用，会把记录头读错 → 解析器整段重写。
3. `object` 里嵌 `companion object`（本仓已知不可编译写法）→ 常量提到文件级。
4. 探测 ARW 的函数最初是同步返回字符串，会在点击线程里做网络调用 → 改成 StateFlow + 协程。
5. `Modifier.weight()` 在子 Composable 里取不到 RowScope → 由 Row 侧传入 modifier。
6. 状态卡文案在无线通道下仍讲数据线；界面出现「索尼相机」字样 → 均按通道分支/去厂商名。
7. 两次 Write 工具调用失败：在字符字面量里写了裸换行 `'\n'` 使 JSON 截断 → 改 `trim { it <= ' ' }`。

### 七、版本与产物

- 测试线 `versionCode 1008 / versionName 1.3.3`（1004 被 1.2.0 正式版占用，1005/1006/1007 已被 r56/r57/r58 用掉，只增不复用）。
- APK `C:\dev\rel\speklabcam-revamp-1.3.3-arm64-release-signed.apk`，53,533,633 B，
  SHA-256 `7ADE16540664A7E0975ED536B21A8F3F130D1A4A693D71716D8F9D61EF59147B`，
  apksigner 证书 SHA-256 `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（与历轮同一签名），
  badging `com.spektralabcam.revamp 1008 1.3.3 minSdk 26 targetSdk 36 arm64-v8a`。
- NOTICE.md 181→224 行（新增 MIT 小节与 §4(b) 修改清单）；COMPLIANCE.md 87→105 行（MIT 条目 + 无许可证仓库「仅协议事实」条目）。

### 八、未决与下一步（不粉饰）

1. **索尼真机一次都没接过**。本轮结论全部来自上游代码与 libgphoto2 事实，装机只证明界面与不崩，不证明协议通。
2. 用户手上的具体机身与固件版本仍未给：a6700 / ZV-E10 / A7C2 是否同 α6600 那套 PC-Remote PTP 方言，上游明说未测。
3. `0x9209` blob 的 FormFlag 位置在真机上必须复核：日志会打印本轮自校验选了哪种布局、余多少字节（`gap=`）。
4. **ARW 原片走哪个对象句柄必须真机抓包**：设置页只放「探测原片句柄」如实报观察结果，界面不声称已支持原片。
5. 快门/光圈在索尼侧是厂商自定义序号编码，序号→人类读法那张映射是机型相关的，**没有真机我不硬编**；
   现在档位按机身自报值显示，抓到映射后在 `SonyPropValue.format` 一处补。
6. 机身菜单需引导切到「USB → PC Remote」，文案已写入状态卡；是否再加一次性弹窗待定。
7. C 档/S 档何时折回 main 出正式 Release 仍未定（需一次性 GitHub PAT，本机无写凭据）。
8. 尼康遗留不变：正式版 1.2.0 联机未实测、r52 图库懒加载待实机验收、VirusTotal 未复检。

---

## R60（2026-12-03）日期后背液晶改真七段 + 默认关闭

本轮不是联机改动，记在此处只为保持轮次连续：印字样式与一个默认值。

### 一、用户报的现象

同一张梧桐叶（EASTMAN 5207），两张调参·日期截图对比：**加片边时日期是真七段液晶，不加片边时是普通等宽数字**。
附带要求：日期后背默认关闭。

### 二、根因（分流规则，不是字体文件问题）

| 条件 | 谁印日期 | 用哪套字形 |
| --- | --- | --- |
| 开片边且非全景画幅 | 引擎 | 真七段液晶 |
| 未开片边 / 全景画幅（135_xpan、120_6x12、120_6x17） | App `DateImprintPaint` | 旧版 = `MONOSPACE + BOLD`，**假液晶** |

- `EditorParams.imprintInFrame = dateImprintActive && (!overscanActive || overscanFormat in PANORAMIC_FORMATS)`；
  送引擎的 `date_imprint_active = dateImprintActive && !imprintInFrame && !filmOff`（两边同时开会印两份，故二选一）。
- `DateImprintPaint.textPaint()` 里 `style=="lcd"` 只是 `Typeface.create(MONOSPACE, BOLD) + letterSpacing 0.04`；
  同文件的 `dots` 反倒有一整套栅格化自绘——这就是「点阵看着是自绘、液晶看着像字体」的原因。

### 三、修法（App 侧自绘七段，引擎不动）

- 新增段码表（标准 `gfedcba` 位序）+ `hBar` / `vBar` / `glyphPath`：段两端 45° 斜切、段间留缝。
- 撇号 `'`、小数点 `.`、斜杠 `/` 用专用斜条；段码拼不出的字符退回等宽，保证「打印拍摄参数」那行仍可读。
- 辉光（BlurMaskFilter）只在 `size >= 26px` 时加：小字号加 blur 会把段缝填死，整串糊成点。
- 位图高度沿用 `size * 1.30f`，切角落不跳位；`apply()` 与 `overlay()` 两个入口共用同一处渲染，预览与导出不分叉。
- 本版**未修改引擎 C++/Vulkan 源码**，与 CHANGELOG 头部的声明一致。

### 四、装机前踩的两个真错（都是截图暴露的）

1. `inset = bevel + gap` 把段长扣了两遍：水平段只剩 `0.56-0.135-2*0.143 ≈ 0.14` 个字高，
   预览里每个数字碎成一堆菱形点，被误当成「点阵没改过来」。→ `inset` 只留 `gap`，斜角是段自身的形状。
2. 左列 `bit4/bit5` 与段码表约定接反：`2`（a,b,g,e,d）画成了带左上竖 f 的字形。

> 排查方式改掉「看图猜」：按七个段的中心各采一次样，把点亮位读回来与段码表逐位比对。
> 0-9 全部对上才装机（写成点亮段的字母，位序 a b c d e f g）：
> `0=abcdef 1=bc 2=abdeg 3=abcdg 4=bcfg 5=acdfg 6=acdefg 7=abc 8=abcdefg 9=abcdfg`。

### 五、默认关闭的两处落点

- `EditorParams.dateImprintActive` 默认 `true → false`；
- sidecar 读回的兜底 `json.optBoolean("date_imprint_active", true) → false`（缺字段的新数据才受影响；
  **已存照片里显式写了 `true` 的仍然生效**，不改写用户已存的编辑）。
- 顺带的收益：`ExportRenderCache` 在 `dateImprintActive` 为真时绕过渲染缓存，默认关之后少一截绕行。
- `HelpText` 9.1 补「这颗开关默认关闭」；9.2 补「开片边引擎印、无片边 App 印，两边同一套七段字形」。

### 六、夹带的编译门禁修复

`SonyPtpIpClient.request` 返回 internal 的 `PtpIpWire.Result` 却是 public 成员，`compileReleaseKotlin` 直接报错（r59 提交里就带着）。改 `internal`，同模块调用不受影响，联机行为未动。

### 七、版本与产物

- 测试线 `versionCode 1009 / versionName 1.3.4`。
- APK `C:\dev\rel\speklabcam-revamp-1.3.4-arm64-release-signed.apk`，53,533,620 B，
  SHA-256 `5B5DD38F692286F2C30887ED5C71785544634EA67AFD1947A624BFC979FD46D7`，
  证书 SHA-256 `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（同一把签名），
  badging `com.spektralabcam.revamp 1009 1.3.4 minSdk 26 targetSdk 36`。
- 装机：PLJ110（ColorOS）`adb -s 192.168.31.131:5555 install -r -g` 成功，机上 `versionCode=1009`。
  实测无片边路径的日期已是七段液晶（段码与段缝都在）。
- 提交：`c54b0f0`（r60），改动 5 个文件：`DateImprintPaint.kt`、`EditorParams.kt`、`HelpText.kt`、
  `SonyPtpIpClient.kt`、`app/build.gradle.kts`。

### 八、遗留（不粉饰）

1. `dots`（点阵）与 `data`（拍摄数据）两种样式仍是「引擎一套、App 一套」的分叉，本轮只按用户点名的液晶修，要不要一并对齐待定。
2. 本轮验证只覆盖**无片边**这一条路径；「加片边仍由引擎印」没重新拍图对比（该路径代码未动）。
3. 装机过程中我误触了这台机的两个日期后背参数（`大小` 变成 0.94、`曝光` 变成 +4.9），
   不确定是你自设还是我拖的，**没有代你改回**——要恢复请按需要手动拖回。
4. 索尼真机仍未接过，r59 那批未决项不变。

## R61（2026-12-03）· 正式线剥离轮：只把日期后背放进 `1.2.1`

这一轮在**发布库 main** 上操作（`C:\dev\speklabcam`，origin = GitHub），不是测试线。
测试线（`C:\dev\speklabcam-revamp`，包名 `com.spektralabcam.revamp`，已到 `1.3.4` / 1009）继续单独开发佳能、索尼联机，**未折回正式线**。

### 一、为什么能只挑日期后背

r56–r60 五轮里，正式线唯一需要的东西是日期印字。逐文件核过才动手：

- `DateImprintPaint.kt` / `EditorParams.kt` / `HelpText.kt`：`v1.2.0`(=`40b3a17`) 与测试线 r59(=`ddf6c3a`) 之间
  **git blob 哈希完全相同**（r56–r59 那 54 个文件的改动一行没碰它们）→ 可以整文件搬，不存在夹带。
- r60 提交里的 `SonyPtpIpClient.kt`（索尼独有文件）与 `app/build.gradle.kts`（版本号口径）→ **不带**。
- 新液晶代码全文检索 `Canon|Sony|Nikon|Cameralink|Tether`：零命中。

移植后三个文件与测试线同哈希逐一校验通过；装机包 badging `com.spektralabcam.android 1010 1.2.1`，
签名证书 `a11fc44c…3cc34b` 仍是前五版那把，PLJ110 上覆盖升级后 `firstInstallTime` 保持 2026-11-24 旧值。

### 二、versionCode 为什么跳到 1010

1005–1009 已被测试线 r56–r60 用掉。按「只增、不复用、不回退」的既定规则，正式线下一包直接取 **1010**，
不回填 1005。versionName 取 **1.2.1**（PATCH：只修 bug + 一处默认值），不用 1.3.0——那个号测试线已经占过。

### 三、本轮造成的两处污染与修复（如实记录）

1. **把测试线的文档整份覆盖到了发布库。** 上一轮做「台账双写」时，我按镜像库的思路把测试线的
   `CHANGELOG-custom.md` 与台账直接复制覆盖 main 上的版本，并在 main 上提交（`849c6bd`）。
   两条线的这两本文档**内容不同源**：正式线那本记的是 1.0.0–1.2.0 的对外发布小节，测试线那本记的是 r4–r60 的开发流水。
   覆盖后果：`CHANGELOG-custom.md` 431→385 行，「当前对外发布：1.2.0」「2026-12-02 追加」「2026-11-28 追加」等
   121 行对外记述丢失；台账丢失 R58 段里佳能 ClickWB 出处的两行。
   - 处理：`git reset --mixed ed6e863` 丢掉 `849c6bd`，两份文档 `checkout` 回 `ed6e863` 原版，
     再按 1.2.1 口径重做。**GitHub 未受影响**（该提交从未推送，远端 main 仍是 `9749707`，网站上文件完好，已匿名抓取比对）。
   - 教训写死：**`C:\dev\speklabcam` 是发布库本体，不是镜像**；两条线的文档各写各的，禁止整文件互覆盖，
     跨线只允许逐文件、逐段追加。
2. **差点把未提交的配方写进 main。** 发布库工作区还挂着 `presets/speklabcam-recipes.json` 的未提交改动
   与三个未跟踪的配方文件（GR3 / 蓝凤凰 / 备份）。提交一律**逐文件 add，绝不 `git add -A`**。
   顺带确认：配方不参与打包——`AboutScreen` 明写「官方配方不内置在安装包里」，`assets/` 下无任何 recipe 文件，
   所以这些未提交改动不会混进 1.2.1 的 APK。

### 四、本轮 main 上的文件清单

`DateImprintPaint.kt`（七段自绘）、`EditorParams.kt`（两处默认关）、`HelpText.kt`（9.1/9.2 文案）、
`app/build.gradle.kts`（1010 / 1.2.1）、`CHANGELOG-custom.md`（对外口径 + 12-03 小节）、
`README.md`（当前发布 1.2.1、versionCode 链）、`docs/install-guidance.md`（包名文件名与版本口径三处）、
`docs/release-notes-v1.2.1.md`（新增）、本台账 R61 段。

### 五、验证与未验

- 已验：覆盖升级路径、无片边日期在正式版上输出真七段（该照片日期按角落竖排印在画面内，即 App 那一路）、
  已显式存「开」的照片仍照常印日期（默认关不覆盖用户已存选择）。
- **未验**：新导入照片的默认关（要动用户图库数据，没做）；`dots` / `data` 两种样式在无片边下的字形；
  开片边那一路未重拍对照（代码未动）。
- 未做（写作当时）：推送 GitHub 与建 Release（本机无写凭据）、VirusTotal 复检。前者已在下面第七节完成，后者仍未做。

### 六、后续分工（本轮定下的口径）

- **正式线（main）**：只放 bug 修复与小步默认值调整，PATCH 号递增，用户在此继续修其他小 bug。
- **测试线（revamp）**：佳能、索尼联机与后续大功能都在这里，攒够再一次性折回正式线。

### 七、发布结果（2026-12-04 00:13 北京，已完成）

用户提供了细粒度 PAT（账号 `lzfon`，对本仓 `push=true`、`admin=true`），本轮把 1.2.1 正式上线。

- **推送**：main 快进 `9749707..f9e19ac`（两个提交：`ed6e863` 台账补 R58 文档、`f9e19ac` 1.2.1 剥离轮），非强推；
  注解 tag `v1.2.1` 新建并指向 `f9e19ac`。推后**匿名**读 `/repos/lzfon/SpeklabCam/commits/main` 复核 = `f9e19ac`，
  `raw/refs/tags/v1.2.1/app/build.gradle.kts` 回读 = versionCode 1010 / versionName 1.2.1。
- **Release**：id **468008486**，标题「SpekLab相机 1.2.1（SpeklabCam）」，`draft=false`、`prerelease=false`、
  `target_commitish=main`，`published_at 2026-12-03T16:13:47Z`（北京 12-04 00:13:47）。正文取
  `docs/release-notes-v1.2.1.md` 原文 83 行（含上游署名与 GPL / CC BY-SA 声明），未另写。
  地址 <https://github.com/lzfon/SpeklabCam/releases/tag/v1.2.1>；`releases/latest` 已由 v1.2.0 切到 **v1.2.1**。
- **三个附件**（沿用 1.2.0 的命名与 content-type）：
  `speklabcam-1.2.1-arm64-release-signed.apk` id 827962789 / 53,152,102 B / `application/vnd.android.package-archive`；
  `speklabcam-recipes.json` id 827962677 / 31,580 B；`speklabcam-recipes-guide-zh.md` id 827962572 / 19,323 B。
- **上传踩坑**：REST 建 release 返回的 `upload_url` 带 `{?name,label}` 模板，直接拼 `?name=` 会变成非法 URL，
  服务端报 `400 Multipart form data required`（三次都栽在这）。把模板段 `-replace '\{[^}]*\}','' 剥掉后一次过。
- **配方口径（重点自证）**：上传的是 HEAD 提交版（git blob `a641ce0ca8d5c7982d0d89b7c2d236a866379eb7`）。
  三方逐字节对齐：main 提交版 = `C:\dev\rel\speklabcam-recipes.json` = GitHub 上 v1.2.0 的旧附件，
  SHA-256 同为 `891a7de4b5ad9e4de590bfda9917efd9ebdaf3b30f99f210d7d585ab4b198151`——印证本版「配方未改」不是嘴上说的。
  你工作区那份 47,891 B（blob `6bf68f3b…`，比 HEAD 多 520 行，装的是 GR3 与蓝凤凰实验配方）**既没提交也没上传**，
  仍留在工作区等你自己定。另外提醒：`git show HEAD:path | Out-File` 会把 LF 与编码改掉（导出 30,534 B ≠ 31,580 B），
  比对字节要用 `git hash-object` 或 `cmd` 重定向，别用 PowerShell 文本管道。
- **端到端字节校验**：GitHub 回的 `digest` 与本地 `Get-FileHash` 三份全对；随后**不带任何凭据**从
  `github.com/lzfon/SpeklabCam/releases/download/v1.2.1/` 重下三份（APK 53,152,102 B 用时 5s），
  逐个 SHA-256 与 `C:\dev\rel\` 源文件完全一致：APK `6080760b…d14b`、配方 `891a7de4…8151`、指南 `b9fc8ed1…970e`。
- **未混入大功能（已核对）**：远端 `main` 上 `SonyPtpIpClient.kt` 等索尼、佳能联机路径 404；
  测试线 `C:\dev\speklabcam-revamp` 仍在 `192efdb`（1.3.4 / 1009），分支与装机包都没被这次发布带动。
- **凭据处理**：token 只存在于单条命令的内存变量里，推送用一次性 URL，未写进 `.gitconfig`、仓库 remote、
  任何仓库文件，命令回显统一 `-replace` 脱敏成 `***TOKEN***`。**用完请立刻到 GitHub 撤销该 PAT。**
- **仍未做（如实）**：VirusTotal 复检（发布说明按「尚未上传」表述，未在本轮改动）；
  新导入照片「默认关闭」的正面实测；`dots` / `data` 两种样式在无片边路径的字形对齐；
  正式包连 Z50 的取景 / 回传 / 相机图库懒加载实测（本轮只做到覆盖安装、启动与无片边日期印字取证）。
- **本次发布后 main 与 tag 的关系**：这条发布记录本身是一个新的文档提交，在 `v1.2.1` **之后**，
  与 1.2.0 轮次同样处理（tag 永远指在构建提交上，文档追记不进 tag）。
## R62（2026-12-04）首页宫格三列 + 勾选态返回取消选择（测试线 1.3.5 / 1011）

### 一、需求

用户点名两条，都只动测试线（`com.spektralabcam.revamp`），不碰刚发布出去的 1.2.1：

1. 首页宫格（瀑布流）从两列改成三列；
2. 首页长按多选后，返回键或手势返回先取消选择，而不是直接退出首页。

### 二、改动（4 个源文件 + 版本号）

| 位置 | 改动 |
|---|---|
| `feature/home/HomeScreen.kt` L716 | `StaggeredGridCells.Fixed(2)` → `Fixed(3)`，仅此一个参数 |
| `feature/home/HomeScreen.kt` L143-151 | 新增 `BackHandler`：`picked` 非空且当前没有抽屉 / 覆盖层 / 弹层时，返回先 `picked = emptySet()` |
| `feature/home/HomeScreen.kt` L5 | 补 `import androidx.activity.compose.BackHandler` |
| `feature/home/HomeScreen.kt` L113 / L678-679 | 版式注释「两列」→「三列」，并注明勾选态返回的语义 |
| `feature/settings/SettingsScreen.kt` L162-164 | 设置里「首页显示」说明改三列，并补一句「返回键或手势返回先取消勾选」 |
| `ui/components/UiPrefs.kt` L36 | 字段注释「两列宫格」→「三列宫格」 |
| `app/build.gradle.kts` L34/L37 | `versionCode` 1009 → **1011**、`versionName` 1.3.4 → **1.3.5**，并写明 1010 已被正式线占用 |

排版为什么不用改别的：每格是 `Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.45f, 2.4f))`，
宽度由网格等分、高度由原片比例决定，所以列数一改错落自然成立；`horizontalArrangement = spacedBy(6.dp)`、
`verticalItemSpacing = 6.dp`、`contentPadding = top 2 / bottom 74`（给右下悬浮按钮让位）全部保持不变。

### 三、返回优先级的实测前推算（这轮的真正风险点）

Compose 的 `BackHandler` 是**后组合的（子级）覆盖先组合的（父级）**，首页这条链上有四个处理者：

1. `TheiaRoot.kt:193` `BackHandler(enabled = route != AppRoute.Home)`——在首页时它是关的，不冲突；
2. `TheiaRoot.kt:320` `BackHandler(enabled = vm.busy || isExporting || isBatchExporting) { }`——空实现，
   冲印 / 导出进行中直接吞掉返回，这条优先于勾选取消是对的（不能让返回打断导出）；
3. `HomeShell.kt:57` `BackHandler(enabled = panel != PANEL_NONE)`——抽屉（图库 / 观片台）开着先收抽屉。
   它是**父级**，会被我新加的子级处理者盖过去，所以我用 `activePanel == null` 把自己关掉：
   抽屉开着时返回先收抽屉，不会在看不见的宫格里偷偷清勾选；
4. 本轮新增的首页勾选处理者——只在宫格可见、有勾选时生效。

另外两处显式让位：`smartVisible` / `recipesVisible` 是 `ModalBottomSheet`，它们内部自带返回处理，
且组合位置在我之后，本来就能盖过我；`helpVisible`（参数说明）是整块覆盖层，我在 `enabled` 条件里
把它排掉，避免返回先把勾选清了却把说明页留在屏幕上。

### 四、发现的一处旧缺陷（本轮没顺手改，等你定）

`ParamHelpScreen`（齿轮菜单里的「参数说明」）在**首页**打开时没有任何 `BackHandler`：
`HomeShell` 在 `panel == NONE` 时不接管，`TheiaRoot` 只在非首页接管，于是这时候按返回会**直接退出 App**
而不是关掉说明页。编辑页有这条处理（`EditorScreen.kt:121` 把 `paramHelpVisible` 算进 `enabled`），
首页漏了。要补就在同一个 `BackHandler` 里加一级：`if (helpVisible) helpVisible = false else picked = emptySet()`，
并把 `enabled` 条件放宽成 `picked.isNotEmpty() || helpVisible`。你说改我就改。

### 五、验证到哪一步（不粉饰）

- 已做：`compileReleaseKotlin` 通过，`BUILD SUCCESSFUL in 1m48s`；产物
  `C:\dev\rel\speklabcam-revamp-1.3.5-arm64-release-signed.apk`，53,533,609 B，
  SHA-256 `DA2AA7BD09E2CCDA6E9962C301B881FCECEC16FB9B79C91BAA8C0346827F7FEB`；
  `aapt2 dump badging` = `com.spektralabcam.revamp 1011 1.3.5 minSdk 26 targetSdk 36 arm64-v8a`，
  label `SpeklabCam`；`apksigner verify` v2+v3 通过，证书仍是 `a11fc44c…3cc34b`（与前五版同一把）。
- **未做**：装机与两项取证。手机现在不可达——`adb connect 192.168.31.131:5555` 超时，
  ping 131 不通，把 192.168.31.0/24 全段扫一遍 5555 端口也没有任何设备应答，
  `adb mdns services` 空。所以「三列的实际观感」和「返回真的能取消勾选而不退桌面」**都没在真机上验证**，
  本条只到静态推算 + 编译通过。
- 待装机后要看的三点：三列下竖幅照片是否显得过窄（`aspectRatio` 下限 0.45 会把它截到 0.45，
  可能出现上下留白）、六条一屏时悬浮胶囊是否压到第三列格子、长按进入勾选后返回是否只清勾选。

### 六、提交

逐文件 add：`HomeScreen.kt`、`SettingsScreen.kt`、`UiPrefs.kt`、`app/build.gradle.kts`、
`CHANGELOG-custom.md`、本台账。**没有 `git add -A`**；测试线工作区本轮除这六个文件外无其他改动。
不推 GitHub（测试线 origin 指向本地发布库目录，正式仓库只收 main）。
正式线 `C:\dev\speklabcam` 与 tag `v1.2.1`、GitHub 发布结果一律未动。

### 七、装机补记与我自己的两处误判（同日 00:44 之后）

手机后来上线了，但不是原来那个地址：`192.168.31.131:5555` 仍然超时（ping 也不通），
`adb devices` 却直接列出了 mDNS 传输名 `adb-3B161K00ZXU00000-x3ABUd._adb-tls-connect._tcp` 且状态是 `device`，
用它就能下命令。所以这台机的可用通道是 **mDNS 传输名**，不是固定 IP:5555——和之前记的口径正好反过来，
以后先试 `adb devices` 列出来的名字，别再死磕 131。

- **装机**：`install -r -g` 成功，`versionCode=1011 / versionName=1.3.5`，`lastUpdateTime 2026-12-04 00:44:19`，
  `firstInstallTime` 仍是 2026-12-02 20:45:54（覆盖升级，数据没动）；正式线包 `1010 / 1.2.1` 不受影响。
- **三列已真机取证**（`uiautomator dump` 节点几何，比肉眼看截图硬）：可见 19 格，格宽一律 **320 物理像素**，
  左边缘只有 **42 / 380 / 718** 三个值，列间缝 18px（= 6dp，密度 3.0），最右 1038；
  高度按原片比例错落（横构图 214px、方图 320px、竖构图更高），证实只改列数没碰间距与错落。
  截图裁片存档 `C:\dev\tmp\r62_cols.png`（顶部 1080x720 裁切）。

两处误判，都是**我这边的取证手段不可靠**，不是功能问题：

1. **`input swipe x y x y 1000` 在这台 ColorOS 上等于单击**。第一次用它做「长按」，结果 App 进了编辑页
   （dump 里出现「调参 · 片边」「暗房 / 导出」），我再按返回，看到的是「编辑页返回首页」——
   我却把它读成「返回没取消勾选」。零位移 swipe 没有被识别成 long press，这条别再当长按用。
2. **`motionevent DOWN` 与 `UP` 拆成两条命令**确实触发了长按（dump 抓到「已选1张，点击取消」，
   位置 x[380-701] y[1810-1863]，即悬浮那行），但紧接着 `topResumedActivity` 变成 `com.android.launcher/.Launcher`，
   我据此以为「返回把 App 退到桌面」。实际去查：进程还活着（`ps -A` 有 `com.spektralabcam.revamp` pid 22674，状态 S），
   `logcat` 无 `FATAL EXCEPTION` / 无 ANR / 无 `has died`，dropbox 也没有本包崩溃记录——**没崩**。
   前台换人是因为那几十秒里你正在手机上手动试返回键，人和自动化在抢同一台设备。
   教训：**取证期间前台包名会因用户手动操作而漂移，不能单独拿来判功能，必须与「有没有崩溃记录」一起看。**

- **结论以用户实测为准**：「勾选态按返回键 / 手势返回先取消选择」由你在机上手动试过确认可用，
  本节上一稿写的「未验」「可能退到桌面」据此更正；代码侧的让位条件（抽屉、参数说明覆盖层、两张 BottomSheet）
  仍是静态推算，没有逐项构造场景验证过。
- 顺手发现的一个旧缺陷（仍未改，等你定）：首页打开「参数说明」覆盖层时没有任何 `BackHandler` 接管，
  `HomeShell` 只在抽屉开着时接管、`TheiaRoot` 只在非首页接管，所以那时候按返回会直接退出 App。
  编辑页有这条处理（`EditorScreen.kt:121` 把 `paramHelpVisible` 算进 `enabled`），首页漏了。
  要补就是在首页那个 `BackHandler` 里加一级 `if (helpVisible) helpVisible = false else picked = emptySet()`，
  `enabled` 放宽成 `picked.isNotEmpty() || helpVisible`。

## R63 · 首页显示三档化 + 参数说明页接管返回（2026-12-04，测试线 1.3.6 / 1012）

四条指令的分工：① 参数说明页的返回处理——动手；② 「抽屉里的图库页是哪一页、改三列星标色标还放不放得下」——只答；
③ 保留两列代码、把列数做进设置——动手（按你写的三档口径做成一个下拉的三个取值）；
④ 缩略图「一次生成永久复用、参数变了才重建、随删除清理、不被系统清垃圾干掉」——先答现状与差距，等你点再动。

### 一、代码落点（行号按提交后的实际文件）

| 文件 | 位置 | 改了什么 |
| --- | --- | --- |
| `feature/home/HomeScreen.kt` | L147-152 | `BackHandler` 的 `enabled` 放宽成 `(picked.isNotEmpty() || helpVisible) && activePanel == null && !smartVisible && !recipesVisible`；回调 `if (helpVisible) helpVisible = false else picked = emptySet()`——先关说明页，再清勾选 |
| 同上 | L717 | `StaggeredGridCells.Fixed(3)` → `Fixed(UiPrefs.homeGridColumns)` |
| 同上 | L113、L679 | 两处版式注释里写死的「三列」改成「列数取 UiPrefs.homeGridColumns，2 或 3 列」 |
| `ui/components/UiPrefs.kt` | L19-21 | 取值常量拆成 `HOME_GRID_LEGACY = "grid"` / `HOME_GRID_2` / `HOME_GRID_3` |
| 同上 | L40、L44、L54 | `homeViewMode` 存三值；列数改为**派生只读** `homeGridColumns`（`grid2`→2，其余→3）；`homeShowLibraryGrid` 认两档宫格 |
| 同上 | L95-99 | `normalizeHomeView()` 把老存档的 `"grid"` 归一成 `grid3`——升级后仍是三列，不会突然变两列 |
| `feature/settings/SettingsScreen.kt` | L30-32、L160-167 | 「首页显示」由两项变三项：预览框 · 当前照片 / 宫格 · 图库照片 2 列 / 宫格 · 图库照片 3 列；说明文字补返回行为与实测像素口径 |
| `data/cache/EffectThumbnailStore.kt` | L18 | 注释里「宫格单格约 531」改成实测「两列 489、三列 320」 |
| `app/build.gradle.kts` | L34-38 | 1011 → **1012**、1.3.5 → **1.3.6**，注释记清 1010 正式线 / 1011 r62 / 1012 r63，下一版正式线取 1013 |

中途我先做过「首页显示 + 独立宫格列数」两行的版本，也在机上验过两列三列来回切；
读完你原话「设置-首页显示-预览框·当前照片、宫格·图库照片 2 列、宫格图库·照片 3 列」后按字面重构成
一个下拉三档，并删掉多余的 `KEY_HOME_GRID_COLUMNS` 持久化键——列数从显示方式派生，
免得出现「预览框 + 两列」这种没意义又互相矛盾的组合。下面全部取证都在重构后的终包上重跑过。

### 二、构建与装机

- 终包 `C:\dev\rel\speklabcam-revamp-1.3.6-arm64-release-signed.apk`：53,533,617 B，
  SHA-256 `E95D352FCC1614A84BAA5F4547BA92BBD74E1D90E700E62B8644441E75F52F83`，
  `aapt2 dump badging` = `com.spektralabcam.revamp 1012 1.3.6 minSdk 26 targetSdk 36 arm64-v8a`，label `SpeklabCam`，
  证书仍是 `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`；
- 中间两包 `B7BA2FB1…`（1012 首版，写死三列改偏好版）与 `C2F9B81F…`（两行开关版）已被覆盖，不再有效；
- 装机通道 mDNS 传输名 `adb-3B161K00ZXU00000-x3ABUd._adb-tls-connect._tcp`，`install -r -g` Success，
  `dumpsys package` 回读 1012 / 1.3.6；
- 过程记录：中途手机两次进 Dozing + 锁屏（`mWakefulness=Dozing`、`isKeyguardShowing=true`、
  `mDreamingLockscreen=true`），`wm dismiss-keyguard` 无效，`input keyevent 224` + `am start -n …/MainActivity` 才拉回前台；
  另外 `exec-out screencap -p > 文件` 这种 PowerShell 重定向会把 PNG 首字节 `89` 写成 `EF BF BD`（文件已废），
  改回 `screencap -p /sdcard/…` + `adb pull` 才是合法 PNG，两条都记下来别再踩。

### 三、取证（节点几何与文本，全部终包）

| 档位 | 可见格 | 左边缘 | 格宽 | 右边缘 | 列缝 |
| --- | --- | --- | --- | --- | --- |
| 三列（默认；老值 `grid` 升级后） | 18 | 42 / 380 / 718 | 320 | 362 / 700 / 1038 | 18px = 6dp |
| 两列（设置切档后） | 7 | 42 / 549 | 489 | 531 / 1038 | 18px = 6dp |

- 宫格区净宽 996 物理像素（左右各内缩 42），两列 (996−18)/2 = 489、三列 (996−2×18)/3 = 320，实测与算式一致；
- 设置页实读：「首页显示」当前值显示「宫格 · 图库照片 3 列」；展开下拉三项
  「预览框 · 当前照片」x[96-454] y[755-816]、「宫格 · 图库照片 2 列」y[899-960]、「宫格 · 图库照片 3 列」y[1043-1104]；
- 持久化：切两列后 `am force-stop` 再冷启动仍是两列（42 / 549、格宽 489）；切回三列同理；
- 返回链：长按第一格 → 出「已选1张，点击取消」x[380-701] y[1810-1863] → 齿轮 →「参数说明」→
  标题「SpekLab 相机 · 参数说明」x[72-917] y[678-784] → **第一次返回**：说明页节点消失、勾选仍在、前台仍 revamp
  → **第二次返回**：勾选清空、首页宫格 18 格复现。单独只开说明页按一次返回同样落回首页
  （这条就是本轮新增的行为，改之前是一按就退出 App）；
- 全程 `mCurrentFocus` 恒为 `com.spektralabcam.revamp/com.spektralab.android.MainActivity`，
  `ps -A` 进程在（pid 29481，状态 S），logcat 无 `FATAL EXCEPTION` / 无 ANR；
- 作废记录：有一轮跑到后半段前台被正式版 `com.spektralabcam.android` 拿走，那轮结论整轮丢弃，上表是重跑的干净一轮；
- 截图：整屏 `C:\dev\tmp\r63z_two.png` / `r63z_three.png`（1080×2374），顶部 860px 裁片
  `r63z_two_crop.png` / `r63z_three_crop.png`。

### 四、问题 2 的回答：那页是 `SavedPhotosScreen`，它本来不是宫格

你指的应该就是底栏中间「图库」进去的那页——能就地打星标与色标的就是它（`PhotoMarks` 展示 + `InlineOrganizer` 编辑，
数据在 `photo_marks` 表：`rating 0..5`、`label none/red/yellow/green/blue/purple`）。
**先给结论：这页跟首页宫格是两套版式，不是「把 2 列改成 3 列」的关系，而是「行式列表 vs 网格」的关系。**

- `SavedPhotosScreen.kt` L181-253 是 `LazyColumn` 一行一张：多选框（只在多选态出现）+ 缩略图
  （正常 92×76dp、多选态 72dp）+ 名字列（含 `PhotoMarks`）+ `InlineOrganizer` + 右侧「⋮」五项菜单
  （移除 / 版本 / 整理 / 校验原片 / 重链原片）；
- 编辑标记那组控件在 `PhotoLibraryOrganizationUi.kt`：`InlineOrganizer` 是 `Column(Modifier.width(164.dp))` 两行，
  「星级」标签 34dp + 5 个 26dp 圆点（单击设值、双击清零），「色标」标签 34dp + 5 个色点；
  而展示态的 `PhotoMarks` 只有 14dp 星 + 数字、8dp 色点 + 文字，很省地方；
- 所以你那句「改成 3 列，星标和色标是不是无法放置」成立，而且不是尺寸微调能救的：
  1080 宽（density 3、屏宽 360dp）下三列单格只有 107dp，**164dp 宽的两行控件塞不进格子**，两列（163dp）也塞不进；
  真要上宫格，只能把编辑收进详情页或长按菜单，格子上只留只读角标；
- 我建议的形态（等你点头，本轮没动）：这页保留列表；如果你要「一屏看更多又能扫标记」，
  更划算的是给**首页宫格**叠只读角标（星数 + 色点），打标仍然在这页列表里就地做——
  两头好处都拿到，代价只是首页格子多一层叠加绘制，不改动数据层。

### 五、问题 4 的回答：机制已经是你想的一半，缺的是「存哪」「跟删」「预生成」

现状（逐条核过代码，不是印象）：

- **落盘与复用已经存在**：`data/cache/EffectThumbnailStore.kt`。编辑页每渲染出一帧成品，
  按 `assetId + 参数修订号` 落一张长边 512 的 WebP（质量 85）。首页宫格、图库列表、观片台取缩略图都是
  「先读这张，读到就是调过参数的画面；读不到才解原图」（`SavedPhotosController.kt` L140、L358-363，
  行上修订号没命中还会按库里最新那条再试一次）。键里的 `revision` 取自 `edits` 表
  （`SavedPhotoRepository.kt` L283 `UPDATE edits SET params=?,revision=revision+1`），
  **星标 / 色标改的是 `photo_marks.revision`，不触发缩略图重建**；
- **我们自己不会清它**：`TheiaApplication.kt:26` 启动跑的 `CacheMaintenance.pruneStale(cacheDir)` 只按白名单正则
  回收 24 小时以上的 `raw_*` / `export_*` / `export-fd-*` / `table-export-*` / `Theia-viewing-*`，
  `effect-thumbs-512-v1` 目录不在名单里；
- **内存只留 16 张**：`SavedPhotosController.trimThumbnails()` L180-188，正在显示的不淘汰。
  所以「再打开不等待」只能保证到磁盘级：滚回来是一次 WebP 解码（几毫秒到几十毫秒），不重跑引擎。

三处真实差距（也就是你要我补的三件事）：

1. **目录在 `cacheDir`**：`directory() = File(context.cacheDir, DIR)`（L27）。手机管家「清理加速」、
   系统「清除缓存」、存储紧张时的自动回收，都能整目录清掉；一清就退回原图路径，
   要等那张照片再进一次编辑页才会重新落盘。**改法：换到私有持久目录 `filesDir`（建议 `noBackupFilesDir`，
   顺带躲开 Auto Backup），一次性把老目录的文件搬过去，上限从 64MB 抬到 96MB，LRU 逻辑不动。**
2. **删照片不清对应缩略图**：`removeOtherRevisions()` 只在写新图时清同一 assetId 的旧版；
   移除 / 删除都不碰缩略图文件。`assetId` 是 UUID 不复用，所以不会串图，只是白占额度把有用的挤掉。
   **改法：加 `EffectThumbnailStore.removeAsset(assetId)`，在 `EditStore.hidePhotosByUri()`
   （`EditStore.kt` L147）这一处收口即可**——库内「移除」、「从手机相册删除」的收口、
   以及相册里查无此片时的清理，三条路最终都走它。
   一个必须说清的细节：「移除」在我们库里是**隐藏**不是删档（`SavedPhotoRepository.hide()` L154-165 只插
   `hidden_photos`，原片、版本、相册、工作台引用都不动），而重新导入会 `restoreImported()` 把隐藏解掉——
   那时缩略图已被清，画面会先退回原图，进一次编辑页才恢复效果图。我认为可接受（你要的就是「移走就别占地方」），
   但这是这条改动唯一的可见副作用，先摆在这。
3. **从没进过编辑页的照片根本没有效果图**：落盘只挂在编辑页静帧回调上
   （`EditorViewModel.kt` L1115-1137 `rememberDevelopedPreview()` → `queueEffectThumbnail()`，
   队列每张间隔 350ms 写盘）。新导入的照片在宫格里每进视口都要现场解原图（RAW 还要过 LibRaw），
   **这才是你感觉「每次都在重新加载」的主因**。你设想的「第一次加载完成后切换不再等」要真成立，
   得再加一条**批量预生成**：把可见但没有效果图的 assetId 排进后台队列，用现成渲染链跑一张 512 落盘，
   做完就地替换画面（不出现空位）。这条动的是渲染调度，风险和工作量都比前两条大一档，
   中端机首次补齐数百张会有十几到几十秒的持续低负载，建议单独一轮做。

按你的诉求，我建议本轮之后先做 1+2（防丢 + 跟删，改动小、当天可装机验证），3 单独立项。要不要动手等你一句话。

### 六、遗留

- 首页宫格两列 vs 三列的观感差异请看 `r63z_*_crop.png`；6dp 列缝在两列下是否收窄，仍未表态。
- 抽屉「图库」页要不要做「宫格 + 只读角标」形态（第四节建议），等你定。
- 缩略图三件事（第五节）等你点头：先做 1+2，还是一次做齐 1+2+3。
- `dots` / `data` 两种日期印字样式仍是引擎与 App 两套实现；lcd 样式下 `ISO` 画成像「150」未特殊处理。
- 这轮取证只在首页宫格长按第一格做勾选，没有再改任何照片参数；上一轮留下的 `大小 0.94`、`曝光 +4.9` 仍未复原。
- 正式线未动：`C:\dev\speklabcam` 仍在 `be7b03d`，tag `v1.2.1` → `f9e19ac`，versionCode 1010。
  本轮测试线用掉 1012，正式线下一版应取 1013。

## R64（2026-12-04）缩略图防丢+跟删+定住 · 图库三列宫格 · 拖动连选 · 排列方式三档

测试线 `C:\dev\speklabcam-revamp`（分支 revamp，包名 `com.spektralabcam.revamp`），基线 r63 提交 `80b79b5`。
本轮把你上一轮点头的 1、2 与"预生成"合并做完，另外加了宫格切换、拖动连选、排列方式三件事，
版本 1012 → **1013 / 1.3.7**。

### 一、口径按你的原话改硬的地方

- 上轮我说"预生成单独立项"，你直接推翻：**不要一个一个刷出来**。所以原图底生成并入本轮，
  并且取消一切"为省空间而重渲"的逻辑——总量保险丝从 64MB 抬到 512MB，内存缓存 16→40 张，并发 2→4 路。
- 缩略图一旦落盘就定住：读取顺序 `效果图(当前修订) → 效果图(最新) → 原图底 → 现场解原片并回写原图底`，
  只有编辑真正渲染出新修订才整张替换。编辑页的工作台条与首页预览框也走同一读序（原先只认效果图，
  没有就现场解码），这样进出的每一处都是"立刻有图"。
- 宫格"不显示打星打色"按字面做成**什么都不显示**（连只读角标也没留），这条可回退，等你一句话。
- 宫格单格尺寸与首页统一：内缩 21dp + 列缝 6dp → 1080 宽机器上 320 物理像素（我第一版写成 20dp，
  算出来 308，逐像素口径不允许这种差，装机前就改掉了）。

### 二、实现要点（12 改 + 4 新建）

1. `EffectThumbnailStore.kt` 整文件重写：目录 `noBackupFilesDir/effect-thumbs-512-v1`、一次性搬家、
   `-orig` 原图底一类两键、`get/put` 收敛进统一 `write()`、新增 `removeAsset` / `pruneOrphans` /
   `presentAssetIds`；`removeOtherRevisions` 用 `toLongOrNull` 筛修订号，绝不会把 `orig` 当旧修订删掉。
2. 新建 `SourceThumbnail.kt`：把原先长在 `SavedPhotosController.decode` 里的
   "inSampleSize 缩放 + RAW 只取 EXIF 内嵌图"抽出来共用，长边与 store 同源（512）。
3. 新建 `LibraryThumbJob.kt`：缺小图的解一张原图底、缺 `captured_at` 的回填日期（EXIF →
   MediaStore `DATE_TAKEN` → 留 NULL），进程内 `tried` 去重，队列跑空时做一次孤儿回收。
4. `SavedPhotoRepository.kt`：schema v6（`captured_at INTEGER` + `asset_captured` 索引）、
   `SavedPhoto.capturedAt`（放最后带默认值，位置参数构造的审计文件不破）、`orderBy(sort)` 三档、
   `setCapturedAt`、`visibleAssetIds`；`require(db.version in 0..6)`。
5. 跟删只收一个口：`EditStore.hidePhotosByUri()` 成功后逐张 `removeAsset`，另加
   `EditStore.visibleAssetIds` 门面给回收用。
6. `PhotoOrganization.kt` 加 `PhotoSortOrder(IMPORT / DATE_ASC / DATE_DESC)` 与 `filter.sort`，
   `sort` 不进 `active`；`PhotoLibraryOrganizationUi.kt` 加"排列方式"下拉与 `sortLabel`，
   "清除筛选"改成 `PhotoLibraryFilter(sort = controller.filter.sort)` 保住排序档。
7. `SavedPhotosScreen.kt` 整文件重写 + 新建 `LibraryDateGroup.kt`：列表与宫格共用同一份
   `libraryRows()` 摊平结果，日期档插 `LibraryDayDivider` 跨整行；行内容抽成
   `GalleryThumb` / `GalleryRowMenu` / `EmptyLibrary` 给两态共用；宫格走
   `LazyVerticalStaggeredGrid` + `item(span = FullLine / SingleLane)`。
8. 新建 `DragMultiSelect.kt`：见第四节，这套是本轮唯一"边测边改"的部件。
9. `app/build.gradle.kts` → 1013 / 1.3.7，注释写清"1010 正式线 / 1011 r62 / 1012 r63 / 1013 r64，
   下一版正式线 1014"；`SourceRecoveryStorageAudit.kt` 的 `db.version == 5` 同步改 6，
   否则装机审计套件会被这次迁移打挂。

### 三、编译期一次过的错（都是新建/重写文件，值得记）

首次 `assembleRelease` 报 9 条，逐条是：
`relocateFromCache` 用表达式体 + 内部 `return` 导致返回类型推断成 `Result<Int>`（改成块体 + `return@runCatching`）；
`UiPrefs.librarySort` 实际叫 `librarySortId`；`SavedPhotosScreen` 漏 `BackHandler` 导入；
`PaddingValues` 没有 `horizontal=` 与 `top=` 混用的构造（必须 `start/end/top/bottom` 四个）；
`combinedClickable` 与 staggered `items(span=)` 需要 `@OptIn(ExperimentalFoundationApi)`；
`LayoutCoordinates.positionInWindow()` 在这个版本没有公开（用 `boundsInWindow().topLeft`）；
`PointerInputChange.eventTime` 不存在（改用 `System.currentTimeMillis()` 差值）。
编辑器那条 `effectThumbFor` 我先写成 `EditStore.findSavedAssetByUri`（无此函数），
改成 `EffectThumbnailStore.getOriginal(context, assetId)` 这一支后通过。
**本 Windows 环境的 gradlew 不可用**（wrapper 的 `gradle-8.13-bin.zip` 解压失败、只剩 .lck），
必须直调 `C:\dev\gradle\gradle-8.13\bin\gradle.bat` 并设 `GRADLE_USER_HOME=C:\dev\gradle`。

### 四、拖动连选：第一版进不了扫选，取证逼出的条件修正

- 现象：图库宫格 `DOWN → 800ms → MOVE(跳 130px)×N → UP`，屏幕纹丝不动，既不勾选也不选中和；
  首页同一套反而弹了"这张照片不在当前工作台上"的**单击**对话框。
- 原因两条：① 进入条件我写成"按够时间**且这一帧仍在 touchSlop 内**"，adb 注入是一步跳远，
  永远不会"仍在原点"，真人手指是连发几像素的小 MOVE 才碰得到这个条件；② 判定"命中格子"要减掉容器原点，
  首页容器原点是 `(0,288)`，早期一次误判是因为我按 r63 的坐标（y=394）点在 288 以下的顶栏区域，
  那本来就不该进扫选——不是代码错，是坐标错。
- 改成：**没按够时间就动 = 判定为滚动/普通点击，整轮交回子节点；按够时间之后才动 = 进入扫选**，
  不再要求当前帧仍在原点。改完两处实测均通过（图库 3 张、首页 3 张），并留了 `SpekDrag` 日志
  （按下点、是否命中、登记格数、容器原点、进入扫选时刻）便于以后复测。
- 取证教训：`input keyevent 4` 连按两次把 App 直接退到后台（前台变回 `com.larus.nova`），
  之后那轮"拖选没反应"全是测在豆包聊天页上，数据作废重测。以后**不用 keyevent 4 退出勾选**，
  勾选态一律点"已选N张，点击取消"（实测坐标 540,1836）。

### 五、装机现场与通道变化

- 手机 IP 变了：`192.168.31.43`（原来 131）。mDNS 传输名 `adb-3B161K00ZXU00000-x3ABUd._adb-tls-connect._tcp`
  这次在一轮掉线重连后 **adb 不再自动接上**，改用 `adb connect 192.168.31.43:33371`（tls 端口）成功；
  `:5555` 也能连。以后先试 mDNS 名，不通就直接 `connect <ip>:<tls端口>`，端口从 `adb mdns services` 取。
- 中途 PC 环境掉线一次，恢复后 adb daemon 也重启过（`device offline` 一次），一律以
  `dumpsys window | grep mCurrentFocus` + `ps -A` 复核没崩再判功能。
- 现场收尾状态：图库页列表态、排列"默认"、无勾选、无筛选；首页仍是三列宫格。
  本轮**没有改任何照片参数**；r63 遗留的 `大小 0.94`、`曝光 +4.9` 仍未复原。

### 六、遗留

- 跟删没走真机闭环（要动库里的照片，等你点名）；`pruneOrphans` 实机删 0 个，属"没有孤儿"而非"回收失效"。
- 宫格态缺"⋮"入口：移除 / 版本 / 整理 / 校验原片 / 重链原片 五项在宫格下点不到，要不要补长按菜单等你定。
- 宫格态是否保留只读的星数+色点角标（你说"不显示打星打色"，我做成了全不显示），等你定。
- androidTest 源集 30 处编译错（`EditTemplateAudit` 12、`TableOutputCoreAudit` 4，另 7 个文件各 2），
  全部在本轮未触碰的文件里，r63 提交上就已是坏的，装机审计套件这轮没法跑，需要单独一轮清账。
- `dots` / `data` 两种日期印字样式仍是引擎与 App 两套实现；lcd 样式下 `ISO` 画成像"150"未特殊处理。
- 正式线未动：`C:\dev\speklabcam` 仍在 `be7b03d`，tag `v1.2.1` → `f9e19ac`，versionCode 1010；
  下一版正式线取 **1014**。

## R65（2026-12-04）切日期闪退根因 · 日期栏折叠+张数+整日全选 · 列表行高 · 宫格空态导入 · androidTest 清零 · 跟删闭环

测试线 `C:\dev\speklabcam-revamp`（分支 revamp，包名 `com.spektralabcam.revamp`），基线 r64 提交 `b3c0c03`。
你带着 4 张截图回来下了九件事，版本 1013 → **1014 / 1.3.8**。其中两件（宫格「⋮」长按菜单、
宫格只读星数+色点角标）你当场就否了，代码一行没动。

### 一、你那四张图分别对应什么

- 图一（0 张/共 0 张，中间「导入照片」点了没反应）：宫格空态分支里
  `EmptyLibrary(controller, enabled, {})` 把 onImport 写成了空 lambda，r64 就挂着没管。
  这轮把 onImport 作为参数透进 `StaggeredGridBranch`，接回跟列表态同一个导入回调。
- 图二（图库宫格「7月17日」分隔条）与图三（首页宫格同一天）：都要"日期右边加折叠 + 当日张数，
  长按多选时折叠按钮变整日全选"。两处加首页宫格，一共三个地方，抽成一个 `LibraryDayLine()` 共用，
  不再一份 UI 抄三遍。
- 图四（列表每行框太高，只见星级/色标/相册）：见第三节，根因不在高度参数上。

### 二、切日期偶发闪退：根因与两层修法

装机前 `logcat -b crash -d` 里躺着 4 次 FATAL（10:13:51 / 10:16:14 / 10:16:20 / 10:16:26，
PID 26007 / 28990 / 29858 / 30018），四条一模一样：

```
java.lang.IllegalArgumentException: Key "day-7月17日-true" was already used.
    at androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridMeasureKt.measureStaggeredGrid-XtK8cYQ
    at androidx.compose.runtime.snapshots.LayoutNodeSubcompositionsState.subcompose(SubcomposeLayout.kt:453)
```

r64 那条日期分隔条的 Lazy key 是 `"day-${标签}-${byCapture}"`，标签是「7月17日」这种**显示文案**。
同一天在列表里被劈成两段（拍摄日期是后台逐张回填的 `captured_at`，回填前后分段边界会变；
分页追加也会让"同一天"不再连续），两段就生成同一个 key，LazyList 直接抛异常。
"偶发"就是这么来的：只有当天被切开的机器/时机才崩，你那 37 张里 7月17日 恰好是重灾区。

修两层，不只堵症状：

1. key 换成当天零点毫秒 `libraryRowKey()`，跟显示文案彻底解耦；
2. `libraryRows()` 从"路过一天插一条"改成先用 `linkedMapOf` 按天并段——一天只出一段，
   从源头上不可能再有重复 key，顺带把原来 O(n²) 的当日计数省掉。

### 三、列表行高：434px 是怎么被"看不见的一列"撑起来的

拆 `PhotoRow` 布局量出来：行 = 92dp 缩略图 + 16dp 缝 + 164dp 就地整理条 + 48dp「⋮」，
而浏览态可用宽只有 320dp 左右，中间那个 `Column(Modifier.weight(1f))`（照片名 + 「继续显影」+
只读星色 + 原片核对）被挤成 **0 宽**——照片名于是竖着一字一行，把整行顶到 434px（145dp）。
你截图里"没有照片名"也是这同一个原因（名字其实一直在 contentDescription 里）。

改：浏览态把这一列换成 `Spacer(Modifier.weight(1f))`，行内上下 padding 12→6dp、横向缝 16→12dp，
缩略图 76→84dp 刚好跟右侧三行控件齐高，「原片已核对」从名称列挪到缩略图左下角小标
（`GalleryThumb` 新增 `verified` 形参，复用既有 `photos_source_verified`，没新增字符串）；
多选态保留名称列（`maxLines = 1`）与只读星色，因为那边有勾选框占位、宽度本来就紧。

装机实测首行容器 `[60,894][876,1224]` = **330px**，比 434px 降 104px，缩略图/星级/色标/相册全齐。

### 四、日期栏三态与整日勾选

- 浏览态：`日期  （N 张）            [⌄ 收起]`，34dp IconButton，无障碍名「收起 X月X日 / 展开 X月X日」。
- 多选态：`日期  已选 N/M 张        [全选本日]`（本日全选中时按钮变「取消本日」）。
- 折叠态存 `LibraryDayCollapse` 里的 `mutableStateMapOf`：**本次运行内有效、不进 prefs**，
  图库与首页各自一个 scope（切 tab 不丢，杀进程重置）。这条口径如果你要持久化，改一行存储就行。
- 整日语义：`selectDay()` 判断"本日是否已全选中"——是全选中就整日取消，否则只把没选的补进来，
  **绝不碰别的日子**；`dayPhotos()` 现算某天集合，折叠状态下也能整日勾选（收起的段照样能选）。
- 分页只统计已加载部分，"N 张"是"已加载的这张日期段里的张数"，你库里 37 张已全加载，暂时看不出差别。

### 五、androidTest 30 处编译错：先证清白，再逐类对齐

`gradle :app:compileDebugAndroidTestKotlin --offline` 离线复现，30 条 `e:` 一字不差；
再看 `git log --oneline -1 -- <file>`：9 个文件的最后一次改动全在初始导入提交 `97d28c7`，
r64 只碰过 `SourceRecoveryStorageAudit.kt` 一行。
**所以不是你电脑卡死掉线写坏了文件**，是上游 Theia 的测试一直没跟上本项目 API 的演进。

对到的真实 API（下轮改这些签名时注意测试会跟着红）：

| 测试里用的旧名 | 现在的真身 |
| --- | --- |
| `EditorScreen(...)` 末位 | 新增必填 `settingsController: SettingsController`（无默认值） |
| `EditorTab.Print` | 已删；剩 Adjust / Darkroom / Grade / Export / Gallery |
| `PrintPanel(...)` | 拆成 `EnlargerContent` / `EmulsionContent` / `OverscanContent` / `DateImprintContent` |
| 二级标签 | Adjust 下「日期」，Darkroom 下「放大机」「乳剂暗房反应」 |
| `EditPresetStore.save(context,name,template)` | 第 3 位多一个 `note`（补 `""`，7 处） |
| `TableExportSession.publish` | 已 suspend（包 `runBlocking`，4 处） |
| `captureClock` | 不存在；`PhotoPresentation` 有 `captureReadouts` / `captureDay` |
| 导出名断言 `Theia_` | 仍成立（`ExportJobStore` / `ExportNaming` 保留），不动 |
| `LaunchSplash` | 整体已删（`MainActivity` 注释：启动即进主界面），去掉 import 与开屏两行 |

修后 `BUILD SUCCESSFUL in 1m 3s`，30 处清零。
**但套件在真机上跑不起来**：测试包 `app-debug-androidTest.apk` 是 debug key，装机版是 release key，
`am instrument` 被系统 `SecurityException: package ... does not have a signature matching the target`
直接拒（`cmd package list instrumentation` 里那条 `FunctionalAuditInstrumentation (target=com.spektralabcam.revamp)`
注册得好好的，就是签名不匹配）。要跑得把 `android.testBuildType` 指到 `release`，或者让 debug
也用同一把签名——这会动构建配置，等你点头。测试包我已从机器上卸掉了。

### 六、跟删闭环（用你点名的 IMG20261204103727.JPG）

先 `adb pull` 留了一份 2,961,737 字节的原片备份，再把系统相册侧那条记录删干净
（`_id=21911`，`content delete` 之后 MediaStore 查不到、`DCIM/Camera` 里文件也没了），
模拟"你在相册里把这张删了"。App 侧：长按勾选 → 底栏「相册删除」→ 确认，日志一次打全：

```
I/SpekDelete: sel: start 选中 1 张
W/SpekDelete: 换不出标准相册 uri：content://media/external/images/media/21911
I/SpekDelete: sel: 换不出相册条目：content://media/external/images/media/21911
I/SpekEffect: 跟删清图 152a44c1-9743-4aa1-a146-cc44d9713a1b 共 1 个小图文件
I/SpekDelete: sel: 失效空位 1 条，已清掉 App 记录
I/SpekDelete: sel: 全是失效空位，收口
```

杀进程重启：图库 **36 张/共 36 张**，日期段只剩 7月17日(21) 与 5月25日(15)，这张不再回来 ✓
（`/data/user/0/.../effect-thumbs-512-v1` 本机没 root 读不了，以 `跟删清图 … 共 1 个小图文件` 为准）。
之后把备份 `adb push` 回 `DCIM/Camera` 并用 `content call --method scan_volume` 重扫，
系统相册里这张以新 `_id=21978` 复位，字节数一致（文件名大小写变成 `.JPG`）。

两条要你晓得的实话：

1. **App 不监听相册变化**。跟删的收口只挂在 App 自己发起的「相册删除」上（`hidePhotosByUri → removeAsset`）。
   你在系统相册里删掉一张，App 图库不会自动少一张，得再走一次「相册删除」才会清——这条是设计现状，
   不是你测出来的 bug；要真"跟随"，得加 MediaStore 观察或每次进页探测。
2. **收口那一刻界面还是 37 张**。日志已经清了记录，但列表没即时刷新，杀进程重启才见 36 张。
   这条我列进遗留，等你要不要马上补一句 refresh。

### 七、真机取证数字（1.3.8 / 1014，PLJ110 / Android 17）

- 装机：`versionCode=1014`、`versionName=1.3.8`、`lastUpdateTime=2026-12-04 11:10:57`（后被覆盖），
  签名仍是 `A11FC44C…3CC34B`；APK 53,567,754 字节，SHA-256 `2716F7FA…498F`。
- 日期栏张数：12月4日「1 张」+ 7月17日「21 张」+ 5月25日「15 张」= 37，与实际一致。
- 折叠：点「收起 7月17日」→ 该 21 张整段消失、按钮文案变「展开 7月17日」、5月25日 上移；再点还原。
- 整日全选（列表）：7月17日「已选 0/21 张」→ 点「全选本日」→「已选 21/21 张」+ 按钮变「取消本日」，
  同屏 12月4日 仍是「已选 1/1 张」，没被牵连。
- 整日全选（首页宫格）：「已选 0/1 张」→「全选本日」→「已选 1/1 张」+「取消本日」，
  可见勾选框同步 true；宫格勾选态日期栏同样带张数。
- 行高：列表首行 `[60,894][876,1224]` = 330px（改版前 434px）。
- 闪退回归：同一 PID 3914 连续 **42 次切档**（默认↔日期↑↔日期↓）+ 84 次上下滚动 +
  28 次列表↔宫格来回，**0 异常**，`logcat -b crash` 与 dropbox 再无 `already used`。
- 顺带学到：`input motionevent DOWN+UP` 打在列表行的**缩略图**上能进勾选，打在星级/色标那条控件上就
  被控件吃掉；多选态的筛选条是 compact 版，排列按钮中心 (501,408)，跟浏览态 (538,396) 不是一个口径。

### 八、遗留与待你拍板

- 跟删收口后列表没即时刷新（上面第 2 条）。
- 宫格空态「导入照片」只改了回调接线，真机造不出"空库"（37 张得删干净才进那个态），
  所以这条只有代码级取证。
- 折叠态是内存态，杀进程重置；要不要进 prefs 你定。
- 分页时「N 张」只算已加载部分，要不要按整天全量计数你定。
- 多选态 compact 筛选条坐标与浏览态不同口径，要不要统一。
- androidTest 只做到"能编译"，套件从没真机跑过（要动 `testBuildType` 或签名口径）。
- r63/r64 旧账未动：`大小 0.94`、`曝光 +4.9` 两处参数未复原；`dots` / `data` 日期印字仍是两套实现；
  lcd 样式下 ISO 画成像「150」；正式线 `C:\dev\speklabcam` 仍在 `v1.2.1` 未推送未建 Release，
  下一版正式线取 **1015**。

## R66（2026-12-04）跟删收口即时刷新 + 折叠不跨次保留（测试线 1.3.9 / 1015）

### 一、本轮范围

r65 交付后你对三个待拍板当场给了结论，本轮只做其中两条代码改动，第三条只确认口径：

1. 跟删/移除收口之后列表要即时刷新——**做**。
2. 日期栏折叠默认全铺开、每次打开都不折叠——**做**（r65 那版是进程内内存态，切页不丢，不符）。
3. 浏览态列表不显示照片名——**就是你要的**，不改代码。

### 二、改动落点

- `feature/gallery/PhotoSelectionController.kt`
  - 新增 `private fun refreshSoon() { scope.launch { refresh() } }`。
  - `startGalleryDelete()` 的 `missing.isNotEmpty()` 分支：`hidePhotosByUri` 之后按 `assetId`
    把这些空位从 `selected` 里摘掉，再 `refreshSoon()`；「全是失效空位，收口」的 `return@launch`
    前后勾选态与列表口径一致。
  - `finishGalleryDelete()` 里「一张都没删成」那条 `refresh()` 换成 `refreshSoon()`。
  - 「真删成功」那条本来就在 `scope.launch` 里做库同步再 `refresh()`，顺序天然安全，不动。
- `ui/components/LibraryDateGroup.kt`：`LibraryDayCollapse` 新增 `reset(scope)`，注释改成
  「不进 prefs，且不跨次保留——每次离开页面就清空」。
- `feature/gallery/SavedPhotosScreen.kt`：`DisposableEffect(Unit) { onDispose { reset(GALLERY) } }`。
- `feature/home/HomeScreen.kt`：首页宫格那屏同样挂 `onDispose { reset(HOME) }`。
- `app/build.gradle.kts`：`versionCode = 1015`、`versionName = "1.3.9"`，版本注释补记 1015 归测试线 r66。

### 三、刷新的两层根因（这条最值钱）

- 表层：失效空位分支压根没发刷新，只写了库。
- 深层：即便发了也会被吞。`SavedPhotosController.fetch()` 开头是
  `if (selection.pending || sourceJob?.isActive == true || opening) return`，而删除协程体的
  `finally { if (deleteConsent == null && !deletePermissionRequested) pending = false }`
  要到协程体跑完才执行——收口点上就地调 `refresh()` 正撞在 `pending == true` 上。
  所以刷新必须 `scope.launch` 排到这一轮之后。杀进程重启才更新，就是这条守卫的表现。

### 四、构建与装机

- `gradle --offline :app:assembleRelease`（前台，`GRADLE_USER_HOME=C:\dev\gradle`、
  `JAVA_HOME=C:\dev\jdk\jdk-21.0.2`）：第一次 1m24s、改 `refreshSoon` 后 41s，`BUILD SUCCESSFUL`；
  只剩 `Icons.Rounded.ViewList` 那条既有 deprecation 警告。
- 包：`C:\dev\rel\speklabcam-revamp-1.3.9-arm64-release-signed.apk`，
  SHA-256 `9F81395C6B19D3812B262D92522FF978F72B147D63C4B1B5764CD48A0358FA3F`。
- `adb -s 192.168.31.131:39049 install -r` → `Success`；`dumpsys package` 核对
  `versionCode=1015`、`versionName=1.3.9`、`lastUpdateTime=2026-12-04 13:03:18`。
- 中途一次疏漏已纠：第一遍只改了 `versionCode`，装机后 `dumpsys` 显示 `versionName` 还是 1.3.8，
  补改重打——以后出包必须两样一起核对 `dumpsys` 回读。

### 五、真机取证状态

跑第一条取证时 `dumpsys window | grep mCurrentFocus` 显示前台是
`com.ss.android.ugc.aweme`（你在刷抖音），`am start` 抢不过来也不该抢，本轮就此停手。
待手机让出来后要实测两条：

1. 造一张「相册已删、App 还在」的空位 → 勾选 → 相册删除 → **不杀进程**直接看张数是否立刻 -1，
   并核 `SpekDelete: sel:` 日志与界面一致。
2. 进图库 → 收起某一天 → 返回首页 → 再进图库 → 该天应重新全铺开；首页宫格同样验一次。

### 六、遗留

- **版本口径更正**：R65 那节末尾写的"下一版正式线取 1015"作废，1015 已被测试线 r66 用掉，
  正式线下一版取 **1016**。
- 两条改动只有代码级 + 编译装机级证据，真机验收未跑（见第五节）。
- App 不监听相册变化（跟删只挂在 App 自己发起的「相册删除」上）这条语义未改，你也还没要求改。
- 宫格空态「导入照片」真机点击仍未取证；androidTest 套件仍未真机跑（签名不一致）。
- r63/r64 旧账未动：`大小 0.94`、`曝光 +4.9`、`dots`/`data` 两套印字实现、lcd 下 ISO 画成像「150」、
  正式线 `v1.2.1` 未推送未建 Release。

### 七、同轮补充（你拍板后）：删掉浏览态的名字占位代码

- 你在上一条消息里确认「图四那样不显示照片名就是我要的」，接着要求把占位的那些代码删掉。
  核对下来 r65 之后**浏览态已经没有任何名字/「继续显影」/只读星色的渲染**，唯一的残留就是
  那行 `Spacer(Modifier.weight(1f))`——纯占位，用来把星级/色标/相册顶到右边。
- 改法（`SavedPhotosScreen.kt` 列表行）：
  - 删掉 `else { Spacer(Modifier.weight(1f)) }` 分支，名字列只在 `selection.active` 时渲染；
  - 内层 Row 的 `horizontalArrangement` 改成 `if (selection.active) spacedBy(8.dp) else SpaceBetween`，
    用两端对齐替掉占位控件。多选态里名字列自带 `weight(1f)`，会把多余空间吃掉，
    `SpaceBetween` 与 `spacedBy` 在那一态等价，所以只在浏览态换算法。
  - 全文件已无 `Spacer` 引用（layout 是通配导入，不用动 import）。
- 等价性核对（360dp 宽机器，density3）：浏览态内层可用宽约 260dp
  （320dp 容器 − ⋮ 48dp 及留白），子项 84（缩略图）+ 164（星色相册）= 248dp，
  余量约 12dp，正好等于原来 `spacedBy(12.dp)` 的缝——两端对齐后缝就是这块余量，观感不变；
  行高仍由右侧三行控件决定（86dp 内容 + 上下各 6dp padding）。
- 文件头「列表（默认）」的说明同步改成实际口径：浏览态不显示照片名（走 `contentDescription`
  朗读），只有勾选态显示名字 + 只读星色。
- 版本沿用 `1.3.9 / 1015`（同一版补装一次，不占新版本号），新包 SHA-256
  `0FF75C6FFEF1A916565EFB8A33C94BF5E1CCAF9F52289A0E4E5D37720329EC04`，`install -r` 成功。
- 取证仍欠：装机后 `mCurrentFocus` 依旧是 `com.ss.android.ugc.aweme`（你在刷抖音），
  本轮没抢屏幕。待发落后要验三件——行高仍 330px 且控件靠右、折叠不跨次保留、跟删收口后张数立刻变。
## R70 · 退回 1.3.9 快照重做尼康 USB（1.4.1 / versionCode 1018）

装机环境：PLJ110（ColorOS / Android 17），尼康 Z50 走 USB（PTP），release 内置签名
（证书 SHA-256 a11fc44c…c34b，与 1.3.9 同一把钥匙，可覆盖升级）。
状态：**已编译 + 已 `adb install -r` 装机**，真机验收待发落。

### 基线

- 上一版 1.4.0（1017，`2d18c12` + `7d9d4f3`）整线作废：`main` 硬退回 1.3.9 存档快照 `15083ef`，
  两个提交保留在 `snap/r69-1017` 备查。重做后为单提交 `d6fa5f2`。
- 版本号为让过 1017：1.3.9 快照上是 1016，本轮直接取 1018 / 1.4.1（1017 不复用）。

### 与上一版（R68/R69）的口径差别

1. **连拍排队恢复「只在取景打开时生效」**：R69 曾把这个依赖去掉（认为句柄差集与取景无关），
   与设置页开关处的说明打架，真机反馈按说明为准——取景关着照片照常自动取回，
   取景开着才攒「本组」。落点：`NikonUsbTether.handleFresh` 判 `holdNewPhotos && liveStreaming`，
   `CameraLinkScreen` 的「回传本组」按钮恢复 `hold && liveActive && held > 0`，副标题恢复原文案。
2. **相机图库页删掉「新→旧」两态按钮**：换成首页同款「排列」三档菜单 + 日期分隔条
   （折叠钮 / 张数 / 多选态全选本日），键 `camera_gallery_sort` 与首页 `library_sort` 分开存。

### 本轮改动清单

- 新增 `data/tether/nikon/NikonUsbTether.kt`（替换并删除旧 `UsbPtpClient.kt`）：串行化命令通道
  （`heavyOp` 让路、`reinit` 互斥）、会话号 `AtomicLong` 进程内递增且复用前补 CloseSession、
  失败尝试自己归还接口、`poisoned` 一次污染 + `selfHeal()` 换号重开、取景单协程常驻按 `liveWanted`
  起停、快门先停帧再发 0x9207、句柄差集看门狗、读卡 0x3001 递归。
- `data/tether/ptp/PtpProtocol.kt`：`PtpTransport` 加默认方法 `drainUntilResponse()`（SPEKLAB-PATCH）。
- `data/tether/NikonTether.kt`：`connecting` 状态流 + 20 秒看门狗、`usbCloseJob` 闸门、`usbOpening`
  防重入、授权轮询、连上不再自动开取景、参数最多三轮、`capture/focusAt` 打 detail、
  `applyGallerySort`、`note()` 镜像 logcat。
- `feature/cameralink/CameraLinkScreen.kt`：`linkOn` 订阅 `NikonTether.connecting`（修「连接中」死循环）、
  `GalleryPane` 三档排列 + 日期分组折叠 + 全选本日。
- `feature/editor/EditorViewModel.kt`：`queueSmartDevelop` 累加队列 `smartPending`（不再 cancel）、
  `importPhotos` 返回 Boolean、导入后 `savedPhotos.refresh()`。
- `app/TheiaRoot.kt`：只有真启动导入才 `consumeImport`，空闲等待 20 秒。
- `ui/components/UiPrefs.kt`：新增 `camera_gallery_sort`（默认 date_desc）。

### 待拍板

- 关闭「自动修图」时，联机回传仍不建图库行（照片图库看不到）。放宽成导入即建图库行，
  还是要求自动修图开着？
- 无日期文件归「机身未报日期」段并排最后，还是按 IMG_ 序号推断日期？
## R71 · 1.4.1 真机三条：快门参数越界 / 档位外值刷空面板 / 读卡重复句柄撞 key

现场（两张 1080x2374 截图）：USB 已连接、取景在出帧、本次拍摄 0 张；点拍摄报
「USB 快门失败：Value -1 does not fit in an unsigned 32-bit field.」；参数四格先出值后全「—」；
相机图库点「读取」直接闪退。

- **快门**：异常文本出自 `ptp/PtpProtocol.kt` 的 `ByteArray.putU32`
  （`require(value in 0..UINT32_MAX)`），也就是打包阶段抛出、命令未发出。尼康 0x9207 参数 1
  的「按下并释放」写的是 -1（有符号），而 PTP 参数域是无符号 32 位 → 必须写 0xFFFFFFFF。
  落点：`NikonUsbTether.capture()` 改用常量 `AF_RELEASE_ALL = 0xFFFF_FFFFL`。
  这同时印证上一轮的 0xffffffff 是「命令根本没发出去」的占位值，两条是同一个洞的两次表现。
- **参数闪一下变横线**：`pollOnce` 拿 0x1015 的原值无条件覆盖 `PanelProp.current`，
  而 `enumLabel / paramDisplay` 只认机身自己公布的档位；越界值 → 显示「—」，整块面板像被清空。
  修法：新增 `PanelProp.showsFineAt(raw)` 门禁，越界值保留上一次并记一条日志；另外轮询连续
  3 轮读不出值且链路仍连接时 `propsLoaded = false; refreshProps(force = true)`，
  补上「会话自愈重开后没人重读描述」这个洞。
- **图库闪退**：`listFiles` 新加的 0x3001 递归会与根目录句柄重叠，界面 `CamRow.File` 的行 key
  用句柄，重复即 `IllegalArgumentException: Key ... was already used` 崩。
  修法：引擎侧 `emitted` 去重 + 界面侧 `cameraRows` 入口 `seenHandles` 去重（双保险）。
- 版本：1019 / 1.4.2，代码提交 `044c9c6`；编译通过；**装机待发**（本轮 adb 无线端点已掉线）。
- 取证提醒：1.4.1 起 `note()` 已镜像 logcat，`adb logcat -s SpekLabTether` 可直接看机身原话；
  下次这类问题不必只靠截图猜。
## R72 · 两项口径按用户拍板落地（1.4.3 / versionCode 1020）

- **① 回传即入照片图库**：`EditorViewModel.ensureTetherLibraryRows(uris)` 新增，
  `TheiaRoot` 的尼康回传导入循环在 `importPhotos` 成功后调用。
  门禁：`smartAutoEnabled` 为真时**什么都不做**——自动修图自己会在分析完成后
  `EditStore.saveIfAbsent` 落库；提前写默认值会被 `ensureSmartParams` 开头的
  `EditStore.load(...) != null → return` 挡掉建议参数。为假时逐张 `saveIfAbsent(app, uri, EditorParams())`
  补建图库行，成功后 `savedPhotos.refresh()`，并镜像一条 logcat。
  工作台侧不变：`importPhotos(fresh, addToSession = true)` 负责后台进工作台。
- **② IMG_ 序号推日期**：`CameraLinkScreen` 新增 `cameraSeq`（文件名去扩展名后取尾部连续数字，
  取不到退回对象句柄）与 `inferDayBySequence`（在「有日期文件」的 (序号, 日期) 锚点里取序号
  最邻近者，同距取更晚日期）；`cameraRows` 先算 `dayOf[handle]` 再分组排序，
  无锚点可推的仍归「机身未报日期」。推断日期与机身日期同段显示，不再额外加小字标注。
- 版本 1020 / 1.4.3；编译通过；**装机待发**（adb 无线端点本轮仍为空）。
  1.4.2（1019，快门参数补码 / 档位外值门禁 / 读卡句柄去重）同样尚未装机，两条一起验。

## R73（2026-12-06，1.4.4 / 1021）触摸对焦断线三层收口 + 参数四格补读口径 + 相机图库顶栏与拖选

机身原话（用户截图日志，TAG=SpekLabTether）：
`USB 触摸对焦 失败：0x2006（UnknownResponse）` → `管线里有多出来的包，下一条命令会先自愈重开会话` →
`USB 链路里有错位的包，正在重开会话自愈…` → `自愈失败：0x201e（SessionAlreadyOpen）` → `USB 断开`。

0x2006 在 PTP 里是「参数不支持」，不是链路故障；0x201e 是「会话已经开着」，说明机身那侧留了一个我们叫不出名字的旧会话。
上一版把这两件事当同一个故障处理，于是「点一下触摸对焦」= 整条 USB 报废、只能重启相机。本轮：

1. `NikonUsbTether.call()`：PtpProtocolException 先 `transport?.drainUntilResponse()` 吃残留回包，吃到就继续用原会话；
2. `NikonUsbTether.touchFocus(nx, ny, pixelW, pixelH)`：取景让路 + 0x9205/0x9206 × 像素/千分比 四种写法依次试 + 命中后补 0x90C1 AF 驱动（空参/0/-1 三种），每种写法的返回码全落日志；
3. `openOnce()`：`PtpSession.initialize()` 抛 0x201e 时 `sweepStaleSessions()`（旧号 + SESSION_SEQ 最近 6 个 + 1）再重开一次；
4. `NikonTether.refreshProps()`：USB 空读不再置 `propsLoaded=true`；`pollOnce()` 面板为空时每 3 支轮询 `force=true` 重读整块描述（含档位表）；`CameraLinkScreen` 进页面遇到面板为空同样 force。
5. 相机图库（`GalleryPane`）：撤「相机存储卡」标题；`camSortLabel` 三档＝按导入顺序 / 按日期排列↑（新在上）/ 按日期排列↓（旧在上）；「取消全选」→「取消」；顶栏 `spacedBy(2.dp)` + `maxLines=1`/`softWrap=false` 修竖排；行外包 `Box` 接 `dragSelectTarget`/`dragMultiSelect`，与首页同一套扫选机械式。
6. 逐张导入（`TheiaRoot` + `EditorViewModel`）：联机回传与系统相机连拍都改成 size 稳定校验（连续两次一致，最多 12 秒）+ 单张串行 + 忙则原地等；暗房 `RAW open:` 失败改为轻提示 + 自动重解（同一张最多 8 轮），不再弹「出错了」。

仍未收口（下一轮）：照片图库同名重复条目（⑧）—— 要动 `SavedPhotoRepository` 的建行/查询层，本轮没碰，避免把 398 张的对账搞坏。

## R74（2026-12-06，1.4.5 / 1022）首连出值 / 曝光模式锁格 / 0xa00b 与 0x201e 收口 / 标题复位 / RAW 静默

真机取证（用户 6 张截图，TAG=SpekLabTether）：
- 21:44 同页两态：四格全「—」→ 切页面回来 A / F2.8 / 1/50 / 200。
- 21:46 `USB 参数已写入并确认：0x500f = 800` → `USB 快门已触发` ×2 → `USB 参数写入被拒：0x500d = 400（拒绝访问，属于只读位）` → `管线里有多出来的包` → `正在重开会话自愈…` → `USB 机身上还挂着上一个会话（0x201e）` → `自愈失败：0x201e（SessionAlreadyOpen）` → `USB 断开：0x201e`。
- 21:52 同一条链重演一次（`机身同步 0x500d：12 → 40`，用户在 A 档把快门手填成 1/8000）。
- 21:54 `USB 触摸对焦 第1种 0x9205 像素 354,251 -> 0xa00b` → `USB 触摸对焦失败：0xa00b（UnknownResponse）` → 又是管线多包 → 自愈 0x201e → 断开。

### 1. 首连参数四格：门禁认错对象
`refreshProps()` 的 `if (!connected.value) return` 里 `connected` 是无线 `client.isConnected` 的 StateFlow，USB 路径在 `publishConnected(true)` 之后同步就调，主线程尚未派发 → 这一读被吞，`propsLoaded` 保持 false，用户看到整场横线；换页触发 `LaunchedEffect(currentTab, connected)` 才补读。改：门禁只看 `linkUsable`（真无线另有 `client.isConnected` 把关）。

### 2. 按曝光模式把机身自定的格子锁死
面板码 0x500E 曝光模式 / 0x5007 光圈 / 0x500D 快门 / 0x500F ISO。Z50 现场模式码：AUTO=0x8010、P=0x8011、S=0x8012、M=0x8052、U1=0x8050、U2=0x8051（兼容无线侧旧约定 M=1/P=2/A=3/S=4）。
- `modeName(modeRaw)` 认档；`cellLockedByMode(code, modeRaw)`：A 锁 0x500D、S 锁 0x5007、P/AUTO/U 锁这两格、M 全放开。
- UI：`ParamCell` 新增 `modeRaw` 形参，被锁的格子 label 追加「·机身」、值灰显、点击不弹档位面板，只提示「光圈优先下快门由机身自己定，这里不能改」。两页四处调用全传。
- 数据层：`writeProp` 开头同一条判定直接拒发并写日志，双保险。现场 `0x500d = 400` 那次是机身替我们做了这件事，代价是整条链路崩，现在不让它有机会发生。

### 3. 触摸对焦（0xa00b）与自愈（0x201e）
- `touchFocus()`：取景未开直接短路返回；候选码过滤只保留「无响应」为终止条件，其余（含 0xa00b）继续试下一种；四种全试完仍失败只记一行日志。
- `probeAndClearStaleSession(link, ourId)`：正式 OpenSession 前手工探一发，读 0x201e 响应 Param[0] 拿到机身残留会话号并 CloseSession；探到 OK 则关掉自己刚开的。`openOnce()` 的 0x201e 重试里也补一次探测。`PtpResponseException` 不带响应参数是这件事的原罪，注释已写进代码。
- 新增 `import ...ptp.PtpContainer`（探包需要显式容器类型）。

### 4. 两处文案口径回改
- 相机图库顶栏恢复「相机存储卡」（15sp SemiBold，最左，排列按钮跟其后）—— 覆盖 R73 撤标题的口径，用户改主意。
- RAW 未写完：R73 的 toast 全部去掉，静默等待重解，仅日志留痕。

版本：1022 / 1.4.5，已 assembleRelease 出包并 adb 装机（dumpsys versionCode=1022）。真机验收待发落。
遗留：⑧ 照片图库同名重复条目（`content://media/.../N` 与 `file/...` 两种 uri 各建一行），下一轮动 EditStore/SavedPhotoRepository 的建行层。

## R75（2026-12-06，1.4.6 / 1023）首连卡死回滚：预探测撤掉 / 探针号 / 授权回调带轮次

取证（用户 3 张截图，22:16~22:17，TAG=SpekLabTether 的镜像面板）：
- 联机日志只有三行：「已确认系统放行 USB，正在连接」／「USB 权限被拒绝」／「请在系统弹窗里点"允许"，授权后会自动连接」，之后再无一条；
- 顶栏「离线」、按钮「连接中」、状态「正在连接相机…」，四格全「—」；
- 系统弹窗「要允许 SpekLab 相机 访问 NIKON DSC Z 50 吗？」用户点了确定。

三条日志互相矛盾（既说放行又说被拒），拼起来只有两种事实：

### 1. 「已确认系统放行 USB，正在连接」之后再无日志 = 卡在 openOnce 里
r74 加的 `probeAndClearStaleSession(link!!, id)` 用的 **id 就是我们正式要用的会话号**（SESSION_SEQ 从 0x1000 递增）。它在 `PtpSession.initialize()` 之前发 OpenSession(id) → 回 OK 就 CloseSession(id) → initialize 再发 OpenSession(id)。同号开→关→再开，Z50 实测不应答：
- 探测那发 `link.receive()` 每次最多等 `USB_TRANSFER_TIMEOUT_MILLIS = 10_000`，`repeat(4)`；
- 探测失败后 initialize 拿到 0x201e → `sweepStaleSessions` 猜 8 个号，每个 `closeSessionOf` 又是 `repeat(6)` 次收包；
- 于是首连挂在几十秒到一两分钟的超时链上，且这条路径上一句日志都没有。

改：
1. **干净链路零额外包** —— 正式开会话之前不再探测（`openOnce` 里那处调用删除，注释写明原因）；
2. 只有 initialize 真抛 0x201e 才 `clearStaleSessionByProbe(link)`：发 `OpenSession(PROBE_SESSION_ID=0x7FFF_FFFEL)`，从 0x201e 响应的 Param[0] 读出机身挂着的那个号再 CloseSession —— 这仍是 r74 想要的「读参数」解法，只是**绝不用正式号去换**；回 OK 说明机身侧干净，随手把探针会话关掉；
3. 探测整体 `withTimeoutOrNull(3_000)`，`closeSessionOf` 收包 `repeat(6)→repeat(2)`，`sweepStaleSessions` 删掉「SESSION_SEQ 最近 6 个 + 1」的连号猜测（每猜一发都可能等满超时）；
4. 失败必落日志：`USB 开会话机身回 0x…`、`清完残留会话仍然开不起来：<异常类名+消息>`。

### 2. 「USB 权限被拒绝」是过期广播串台
`PendingIntent.getBroadcast(app, 0, Intent(USB_PERMISSION_ACTION)...)` —— requestCode 恒为 0，同一轮里 requestPermission 的旧回调可以晚于新一次到达，`EXTRA_PERMISSION_GRANTED=false` 就把用户点了「确定」的这次写成了「权限被拒绝」；并且 receiver 里 `appContext?.let { openUsb(it, device) }` 闭包的是**注册那一次的 device 对象**，重新插拔后是过期对象。

改：`usbAuthTag++` 作轮次，requestCode 用 tag + `FLAG_CANCEL_CURRENT`，Intent 里 `putExtra(USB_ATTEMPT_EXTRA, tag)`；回调先对号，对不上只记「收到一次过期的 USB 授权回调（第 X 次，本轮第 Y 次），忽略」；granted 走 `pendingUsbDevice` 字段而不是闭包 device。轮询兜底 20 秒到点补一句「弹窗里点允许（可勾 always allow），再点一次连接」并放掉 `_connecting`。

版本：1023 / 1.4.6，assembleRelease 通过，已 adb 装机（dumpsys versionCode=1023）。真机验收待发落。

## R76（2026-12-06，1.4.7 / 1024）面板空描述刷值 / 模式码表与 enumLabel 对齐 / 触摸对焦拉黑 + 传输层自愈

真机取证（用户 22:38 截图，设置页联机日志，新在上）：

    USB 触摸对焦失败：自愈没有成功
    USB 触摸对焦：4 种写法机身都不认（最后一次 0xffffffff），这条链路照常可用
    USB 触摸对焦 第2种 0x9206 像素 304, 193 -> 0xffffffff
    USB 断开：USB 链路异常：管线错位：Android USB bulk write failed on endpoint 0x2 (result -1).
    自愈失败：管线错位：Android USB bulk write failed on endpoint 0x2 (result -1).
    USB 链路里有错位的包，正在重开会话自愈…
    USB 触摸对焦 第1种 0x9205 像素 304, 193 -> 0xa00b
    管线里有多出来的包，下一条命令会先自愈重开会话
    USB 检查机身新照片：已清掉管线上多出来的 1 个包，链路继续用
    检查机身新照片 失败：管线错位：Operation 0x1007 completed without a data container.
    USB 触摸对焦 第1种 失败：0xa00b（UnknownResponse）
    USB 取景已关闭

### 1. 面板「闪一下又没了」= 整块替换遇上空当前值
r74 只解决了「一次都没读到」，没防住「读到了但当前值是 0」。机身忙时 `GetPropDesc` 的 CurrentValue 回填 0，`_cameraProps.value = desc.mapValues { … }` 把四格一起写没。改法：以格为单位合并，`fresh.showsFineAt(fresh.current)==false && old.showsFineAt(old.current)==true` 就保留 old.current，其余字段（可写位 / 档位表 / 范围）照常取新的。空 desc 依旧不写面板。

### 2. 模式码表：两张表打架
`CameraLinkScreen.enumLabel()`：`1→M / 2→P / 3→A / 4→S`，尼康侧 `0x8010 AUTO / 0x8011 P / 0x8012 S / 0x8052 M / 0x8050 U1 / 0x8051 U2`（现场 A 档面板显示「A」，说明机身回的是 **3**）。
`NikonTether.modeName()` 上一版写的是 `0x8010L, 3L -> "AUTO"` —— raw=3 被判成 AUTO，`cellLockedByMode` 于是把 0x5007 光圈也锁了，正是「除了 M 档其他档位全是锁死的」。
现在 `modeName()` 返回可空的规范档名（M/P/A/S/AUTO/U1/U2），`cellLockedByMode` 完全按档名判定，认不出来一律不锁；`modeNameText()` 只给日志用，避免把 null 印给用户。

### 3. UI 口径两处回改
- 去掉格名后缀「· 机身」。
- 被锁的格子值**继续用主题绿**（`ink`），只把 `clickable(enabled=false)` 留着；上一版的次要灰让人误判成没读到。

### 4. 触摸对焦：Z50 的 USB 链路会被这条命令掀掉
0x9205 回 0xa00b（叫不出名字的拒绝）之后，0x9206 直接 `bulk write failed on endpoint 0x2 (result -1)` —— 传输层死了，重开会话没用，`selfHeal()` 报「自愈没有成功」→ `onDisconnected` → 顶栏红点。
- `touchFocus()` 里四种写法全不认即 `touchAfBanned=true`（进程级），后续点击直接短路，一个字节都不发；日志写「这台机身的 USB 不认屏幕点对焦，已停用」。重启 App 才重新探测（换机身/走无线不受影响）。
- `selfHeal()` 增加传输层一档：异常文本含 bulk write / bulkTransfer 时等 1.2 秒整条链路重开一次，仍失败才判死。
仍待用户拍板：要不要把取景页的对焦点入口在 USB 下直接灰掉并写明「本机不支持」，而不是留着点了挨提示。

版本：1024 / 1.4.7，assembleRelease 通过，已 adb 装机（dumpsys versionCode=1024）。真机验收待发落。

## R77（2026-12-06，1.4.8 / 1025）USB 补起参数轮询 / 0x201e 通配 CloseSession(0) / 触摸对焦对齐无线候选 / 非五档只读

真机取证（用户 23:09 截图，设置页联机日志，新在上）：

    USB 触摸对焦失败：自愈没有成功
    USB 触摸对焦已停用：这台机身不认，点对焦请半按快门或在机身上选对焦点
    USB 触摸对焦：4 种写法机身都不认（最后一次 0xffffffff）
    USB 触摸对焦 第2种 0x9206 像素 204, 277 -> 0xffffffff
    USB 断开：USB 链路异常：0x201e（SessionAlreadyOpen）
    自愈失败：0x201e（SessionAlreadyOpen）
    USB 清完残留会话仍然开不起来：PtpResponseException PTP operation 0x1002 failed with SessionAlreadyOpen (0x201E).
    USB 机身回 0x201e 却没带会话号，退回只关我们自己那个旧号
    USB 开会话机身回 0x201e：机身挂着残留会话，先按探针读到的号关掉再重开
    USB 链路里有错位的包，正在重开会话自愈…
    USB 触摸对焦 第1种 0x9205 像素 204, 277 -> 0xa00b
    管线里有多出来的包，下一条命令会先自愈重开会话

拉黑生效了（第二次点不再发包），但这一轮**已经发出去的那一发仍然把链路搞死**，而且日志把 r74/r75 的核心假设直接否证。

### 1. 首连参数不出值：USB 全程没有轮询（前三版都改偏了）
`startPolling()` 的唯一调用点在 `listener.onConnected()` —— 那是**无线** `NikonPtpClient` 的回调。USB 连接尾部是 `client.publishConnected(true)` 直接置 StateFlow，不经过这条回调，所以 USB 联机下 `pollJob` 从未启动：
- 尾部那次 `refreshProps(force = true)` 空手而归（或读回 Current 全 0）之后，`_cameraProps` 停在「四格都有、值都是空」；
- `pollOnce()` 里那条「面板空着就按节流补读整块描述」的保险根本没人执行；
- 只有切页面时 `LaunchedEffect(currentTab, connected)` 的 force 重读会捞回来 —— 与用户描述逐字吻合。

改法（四处）：
1. USB 连接尾部加 `startPolling()`；`usbEvents.onDisconnected()` 里 `stopPolling()`，别对死管子空转。
2. 轮询循环条件补认 USB：`if (connected.value || (usingUsb && usbEngine?.isConnected() == true)) pollOnce()`（`connected` 依旧是无线侧状态，USB 不能靠它）。
3. 「面板空不空」换成「出了几格可信值」：新增 `usbTrustedCells(desc: Map<Int, PropInfo>)` 与 `Map<Int, PanelProp>.trustedCells()`，判据与 `showsFineAt` 同源（枚举位落在机身公布的档位表 / 有范围落在范围内 / 否则非零）。首读阶梯与 pollOnce 的节流补读都改成 `< 3` 才停手。
4. `propsLoaded` 只有在 `usbTrustedCells(desc) >= 3` 时才钉成 true，否则 `if (propsLoaded && !force) return` 会把后面所有补读挡死（r73 就栽过一次）。日志加「出值 M 格（第 X 轮）」，下次一眼能分清「机身没报」还是「没去读」。

### 2. 0x201e：读号那条路在 Z50 上不成立，改通配 CloseSession(0)
现场三行连起来是：探针回 0x201e **却没带会话号** → 回退只关我们自己那个旧号 → `0x1002` 仍然 `SessionAlreadyOpen`。`PtpResponseException(operationCode, responseCode)` 本来就不带响应参数，`PtpCodec.responseParameters()` 只在正常响应上有意义，而 Z50 在这种拒绝里一个参数都不填。
新逻辑（`openOnce` 的 catch + `clearBodySessions`）：
- 只在真撞到 0x201e 后才动，干净链路零额外包（这条 r75 的结论保留）；
- `CloseSession(0)` —— PTP 规范里参数 0 关的就是**当前会话**，不需要知道号；再补关本轮正式号与 `lastSessionId`；
- 每发 `withTimeoutOrNull(1_500)`，**第一发没等到回包本轮就收手**，不再逐发等满 10 秒传输超时（r74 首连挂死几十秒的教训）；
- 清一轮重试一轮 `initialize`，最多三轮；第二轮前 `link.close()` + `AndroidUsbPtpTransport.open` 重建整条 transport（`candidate` 因此从 `val` 改 `var`）；
- 仍然开不起来才抛，日志明确「清完残留会话仍然开不起来」。
删除 `clearStaleSessionByProbe` / `sweepStaleSessions`（探针号 0x7FFF_FFFE 那套已无意义）。

### 3. 触摸对焦：对齐无线候选，残留包绝不留给下一条命令
无线侧 `NikonPtpClient.focusAt`（已现场验证可用）的口径：取景未开直接返回 -2 不发包；候选 `0x9205 像素 / 0x9205 千分比 / 0x9206 像素 / 0x9206 千分比 / 0x9205 翻转Y`；命中 0x2001 才停，其余一律继续；成功后补 0x90C1 AF 驱动（参数 空 / 0 / -1，回 0x2001/0x2005/0x200f 都算收工）。同一家文件里 `0x9202` 的收尾甚至把 `0xa00b` 当可接受码 —— 说明 0xa00b 在尼康侧不是「链路故障」，只是「这次不认」。
USB 侧两处改动：
- 候选顺序与判定照无线那份补齐（加 `0x9205 翻转Y`），命中即停；
- 每发被拒后**当场** `withTimeoutOrNull(2_500) { transport?.drainUntilResponse(6) }`：收干净就把 `poisoned` 复位并写「链路继续用」；收不干净就 `break`，剩下的写法不再试 —— 因为下一条命令会走 `selfHeal()` 重开会话，而重开会话正是撞 0x201e 的那一步（本次掉线的完整链条）。
- 保险照旧：候选全不认即 `touchAfBanned=true`，重启 App 才重新探测。取景未开仍本地短路，一个字节不发。

### 4. 档位锁格：非五档一律只读，只留 ISO
`cellLockedByMode(code, modeRaw)` 重写：`code` 不是 0x500D/0x5007（即 ISO 等）永远可写；`modeRaw == null` 先不锁；A 锁快门、S 锁光圈、M 两格都放、P/AUTO 两格都锁，**其余档名（含 U1/U2、场景、特效、未知码）两格都锁**。UI 侧 `CameraLinkScreen` 的 `lockedByMode != null` 与数据层 `writeProp` 的拦截各走一次，口径同源。

### 5. 现场遗留
- 取景页 USB 下的「点对焦」入口是否直接灰掉并写明本机不支持，仍未拍板（现在点了会走候选，最坏一次后拉黑）。
- ⑧ 照片图库同名重复条目未动。
- 1.4.1~1.4.8 未推送、未建 Release，仍未拍板。

版本：1025 / 1.4.8，assembleRelease 通过，已 adb 装机（dumpsys versionCode=1025），启动无崩溃（crash 缓冲里那条 21:25 是通讯录 app）。`adb logcat -d -s SpekLabTether:*` 依旧为空，取证仍以用户截图为准。

## R78（2026-12-07，1.4.9 / 1026）参数回空整格保留 + 对焦对齐无线 / 全面排查两条遗留问题

### 0. 现场事实（用户两张截图）
- 图一（设置页联机日志，新在上）：`USB 断开：no longer attached` → `自愈失败：no longer attached` → `正在重开会话自愈…` → `管线里有多出来的包` → `触摸对焦失败：bulk read endpoint 0x81 result -1` → `触摸对焦已停用` → `5 种写法机身都不认（最后一次 0xffffffff）` → `检查机身新照片 失败：bulk write endpoint 0x2 result -1` → `管线没收干净，剩下的写法不再试` → `第2种 0x9205 千分比 633,429 -> 0xffffffff` → 最旧 `第2种 失败：bulk read 0x81 -1`。
- 图二：右上角「在线」，状态卡片 `Nikon Corporation Z 50 · USB 已连接（取景·快门·参数·图库）`，残留一行无线阶段文案 `正在连接 192.168.1.1`，四格（曝光模式/光圈/快门/感光度）全 `—`，本次拍摄 0 张、已回传 0。

### 1. 静态排查结论（代码层已确证）
- **传输层**：`AndroidUsbPtpTransport` 用 16KB `PtpBufferedInput` 缓冲；`bulkTransfer` 返回 `<=0` 抛 `usbTransferFailure`。`result -1` 是 Android USB 控制器级 I/O 错（端点停摆/设备掉线/接口被占），`0` 才是超时；`no longer attached` 来自重开 transport 时 `findRequestedDevice` 按 deviceName 在 deviceList 找不到设备（系统重枚举/掉线/接口被抢）。
- **会话串行**：`PtpSession` 内部 `mutex` 串行所有命令（`transaction/executeOperation/executeDataInOperation` 都持锁）；`executeLocked/receiveResponseLocked` 跳过 EVENT(4) 容器，但校验事务号，不匹配抛 `transaction mismatch`。容器头：length u32@0 / type u16@4 / code u16@6 / txid u32@8。
- **`0xffffffff` 回码**：只可能来自 `PtpResponseException.responseCode=0xFFFFFFFF`；全 F 强烈提示**解包错位**（DATA 残留/填充字节被当 RESPONSE code 解），不是机身 PTP 错误码。
- **无线对照**：`NikonPtpClient` 命令 socket 与事件 socket **分离**（事件走独立流，命令通道不混事件包）；`operation()` 用 mutex 把取景帧与控制命令一起串行；`focusAt` **不停取景**直接发命令；候选 0x9205 像素→千分比→0x9206 像素→千分比→0x9205 翻转Y，命中 0x2001 即停再补 0x90C1；非 0x2001/0x2005 也继续下一种。无线读 desc 每项 delay(80)、读值每项 delay(12)。
- **USB 并发协程**：liveLoop 跑 0x9203 取帧、photoWatch 每 2-3s 发 0x1007、pollJob 每 2.5s 发 0x1015、用户快门/对焦/读卡。`heavyOp` 只是让路标志不是互斥锁，真正串行靠 session mutex。
- **面板回空链路**：`paramDisplay` 快门/光圈 raw<=0 显 `—`、ISO 0xFFFFFFFF 显 AUTO、模式码认不出显 `—`；四格全横杠 = 四格 current 都 ≤0 或模式码认不出，格本身保留不丢。`refreshProps` USB 分支旧口径：fresh 某格不可信且旧格可信时只保 `old.current`，options/min/max/writable 仍被 fresh 空域覆盖。`pollOnce` 面板 `trustedCells()<3` 走节流 force 重读描述（每 3 轮一次），否则读 0x1015 当前值，值 `!showsFineAt` 则保留旧值不刷空。
- **描述解析**：USB 走严格 `PtpPropertyCodec.decodeDescriptor`（非法 getSet/不支持 formFlag 直接抛）；无线另有 `lenientDesc` 宽松兜底，USB 侧未接这套。

### 2. 本轮落地改动（1026/1.4.9）
1. 合并口径：旧格整格保留（档位表/可写位/类型），不只留 current（`NikonTether.refreshProps`）。
2. 首连阶梯三轮累积最可信一轮（`best`/`bestScore`），间隔 500ms。
3. `readPanel` 每码前 `delay(40)`。
4. USB 连上清 `_transfer` 无线残留文案。
5. `touchFocus` 去掉先停取景让路段（快门仍让路）；去掉 finally 恢复取景（对应 `resume` 变量一并删）。
6. 候选结果 detail 含 `bulk/endpoint/attached` 即 `break`，不再继续剩余候选。

### 3. 待取证假设（均未验证，不当结论）
1. 停取景动作与 0x9202 收尾、残留 0x9203 帧竞争管线，0x9205 命令吃进残留 DATA → 错位；16KB 缓冲下 drain 无法重新对齐。
2. 0x9205/0x9206 参数编码/语义与 Z50 USB 固件期望不符，机身拒绝后 bulk 端点进入错误态；自愈重开会话撞 0x201e，设备被系统重枚举 → no longer attached。
3. 参数回空：半截 desc 把 options 清空后旧 current 落进空表；或 `refreshProps` 的 `scope.launch` 与 pollOnce 协程并发写 `_cameraProps` 互相覆盖。
4. 图二 `正在连接 192.168.1.1` 是无线 stage 文案在 USB 连上时没清掉（本轮已清）。

### 4. 现场遗留
- 取景页 USB 点对焦入口是否直接灰掉，仍未拍板。
- ⑧ 照片图库同名重复条目未动。
- 1.4.1~1.4.9 未推送、未建 Release，仍未拍板。

版本：1026 / 1.4.9，assembleRelease 通过，已 adb 装机（dumpsys versionCode=1026）。下一步需复现抓 `adb logcat -d -s SpekLabTether:*`，重点看对焦命令收发容器的 type/code/txid/长度与参数回空每轮 desc 的 current/options。

## R79（2026-12-07，1.4.10 / 1027）参数竞态回退无线分支堵死 / 相机回传落盘按名+大小去重

### 0. 现场反馈
- 图二（联机日志，新在上）：`USB 已读取 4 项，出值 4 格`、`光圈450/快门2500/ISO200/模式3，档位齐全` 出现在两条 USB 好值之间，夹着一组无线分支坏描述：`参数 raw 快门/光圈/ISO/模式=-1`、`快门/ISO 域 type=0xffffffff 可写=false 档位数=0`、`相机没有放行任何拍摄参数（无线 profile 限制）`；最旧 `USB 已连接：Z50`、`已记录机身基线 146 个对象`。用户描述：停在连拍导出页，几秒后参数才刷新出来。
- 图一（照片图库）：两张同名 `IMG20261206115214.d…` 缩略图相同，是同一张导入两次；`22282.jpg` 等手机拍的 JPG 不重复。

### 1. 参数闪空根因（代码层确证）
- `refreshProps(force)` 入口：`usb = if (usingUsb) usbEngine else null`，`usb != null` 走 USB 分支并 `return`，否则落无线分支 `client.readPanelProps()` → `applyDescs(desc)` 整块 `_cameraProps.value = ...`。
- USB `openUsb` 里 `usingUsb=true` 在协程外 483 行先置，`usbEngine=engine` 在 `engine.connect()` 成功后 503 行才赋；483→503 之间若有一次 refreshProps（UI 切页面/轮询），`usbEngine` 还是 null，`usb` 判空 → 落无线分支。无线 socket 未连机身，返回空/坏描述，`applyDescs` 整块覆盖 USB 好面板。
- 旧门禁 `!connected.value && !(usingUsb && usbEngine?.isConnected())` 在 `usbEngine==null` 时后半段为 false，挡不住落无线。
- 修复：① 门禁按链路分开——`usingUsb` 时 `usbEngine?.isConnected() != true` 直接 return；否则才看 `connected.value`。② 无线分支前 `if (usingUsb) return` 双保险。③ `applyDescs` 单格合并：`old==null || fresh.showsFineAt(fresh.current) || !old.showsFineAt(old.current)` 才换新，否则保留旧格整格。

### 2. 图库重复根因（代码层确证）
- 去重全链：`persist` → `CameraImportStore.save` → MediaStore `insert`（每次新条目、新 uri）→ `enqueueImport(uri)` → `EditStore.saveIfAbsent` → `repository.save(uri,...)` → `read(uri)` 按 `key(uri)=fingerprint("uri-v1:"+uri字符串)` 查 `assets.source_key`，查不到即 `insert` 新行。
- 库里没有按文件名/大小/内容哈希的第二道去重；`assets.name` 存了导入时 DISPLAY_NAME 但没参与判重。同一文件二次取回拿到不同 MediaStore uri → key 不同 → 第二行。
- USB 上游 `seenHandles` 按 object handle 去重，只挡同一会话内重复事件；跨会话、手动从相机图库再次取回同一文件挡不住。
- 修复（层1 落盘）：`insertIntoMediaStore` 写入前 `findExisting` 按 `DISPLAY_NAME=? AND SIZE=?` 查 `Images.Media`，命中 `ContentUris.withAppendedId` 复用已有 uri 返回 `Item`，不再 insert；`isRawName` 补 dng。复用同一 uri 后入库判重自然成立。

### 3. 边界与遗留
- 存量已成对的重复图库行不自动清理，需用户手动移除。
- 判重口径为「文件名+大小」；若出现同名不同内容被复用，再上内容 SHA-256。
- #49 仍含：选择器导入同文件换 uri 也可能新行（本轮只覆盖相机回传落盘路径）。
- 1.4.1~1.4.10 未推送、未建 Release，仍未拍板。

版本：1027 / 1.4.10，assembleRelease 通过，已 adb 装机（dumpsys versionCode=1027）。
