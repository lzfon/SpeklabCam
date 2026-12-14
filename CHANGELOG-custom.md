# 本版改动记录（SpekLab相机 · 无限好运）

本文件按 GPL-3.0-or-later 第 2(c) 条要求，标注本工程为**修改版**及其主要改动。

- 上游：Theia（deepspyder），https://github.com/deepspyder/theia ，基线 v0.1.8（提交 `2841a3a`）。
- 引擎内核：沿用上游官方预编译产物与同步资源，本版**未修改引擎 C++/Vulkan 源码**；引擎素材按上游 CC BY-SA 4.0 / 相应许可继续署名共享（见 NOTICE.md）。
- 本版分发的每一个 APK，其完整对应源代码始终发布于本仓库。

## 应用名称与包名

- 显示名：「SpekLab相机」（`strings.xml` app_name），工程名 SpeklabCam。
- applicationId：早期为兼容覆盖安装与已有编辑数据保留上游的 `com.spektralab.android`；
  2026-11-23 起改为独立包名 `com.spektralabcam.android`，以便与原版 Theia 并存安装，
  作者本机旧包数据已用 `run-as` + tar 全量迁移进新包（编辑历史、配方、设置均在）。
- Java/Kotlin 包名 `com.spektralab.android` 与上游版权头保持不变。

## LUT 试验分支（2026-12-10）

- 分支 `feat/lut-coreswap`，包名 `com.spektralabcam.lut`，应用名「SpekLab相机 LUT」，独立签名库
  （`C:\dev\speklabcam-lut-keystore`），与主线 `com.spektralabcam.android` 可在同一台手机并存安装。
  本线版本计数器与主线互不相干：`versionCode` 从 1 起，`versionName` 带 `-lut.N` 后缀。
- LUT 三维表内核换成像素工坊安卓版 `engine/Lut.kt` 的纯 JVM 实现（落在 `core/color/Lut3D.kt`）：
  `LutParser` 认 `.cube/.3dl/.vlt`、`DOMAIN_MIN/MAX`、`LUT_3D_INPUT_RANGE`，尺寸缺失时按样本数开立方反推，
  12/16 位整数按最大值归一；`LutInstance` 先按 domain 归一再三线性插值，按强度与原色线性混合。
  不写 native、不查纹理、通道间无空间邻域采样。
- LUT 时机收到调色链末端：CPU 逐像素路径在 `gradeAt` 收尾，native 行缓冲在 `nativeRows`/`nativeArgbRows`
  出口收尾，每条路径只作用一次，避免显示条带与导出走 native 时漏挂或重复挂。
- 界面沿用 1.4.22–1.4.38 那套 LUT 模式（设置页工作模式开关、智能显影面板换 LUT 库、菜单隐藏项、
  首页悬浮簇显 LUT 名），**不带**该线的测光校正 / 宽容度 / 降噪 / SpotSuppress。
- 1.4.44-lut.2：53,634,349 B，SHA-256 `5533F39CAD893164A1024B8437A8B4033E2508719C874928C9F948D6E39E5B20`。
- 1.4.44-lut.3：恢复旁路 RAW 的自动测光校正（1.4.33 那套 App 层测光，本分支先前按「不带 1.4.22–1.4.38」口径整块排除，
  导致 RAW 进门发灰）。面板挂在「调色 → 测光」，排在「影调」左边：自动测光校正开关（默认开）+ 测光方法三档 + 读数。
  三档共用同一次测量：均衡测光 = p1–p99 截尾几何平均锚中灰 0.184；保护高光 = 在其基础上要求 p99 落到 0.90 以下（取更暗）；
  保护阴影 = 要求 p1 抬到 0.006 以上（取更亮）；三档均限幅 ±3EV。增益只接 `autoMetering && filmOff && ProPhoto 线性源`
  三条同时成立，胶片段仍由引擎自己测光，两套不叠加。53,650,751 B，SHA-256 `8600EE427A1038FA908F73BFFC2D639E123C324CCA728D9AACF017627EAE856B`。
- 1.4.44-lut.4：测光面板去掉说明段，只留开关、方法下拉与读数；测光药丸改为「RAW + 数字旁路」双重门控，
  开胶片模拟时调色菜单不再出现测光（胶片段由引擎测光，面板本是空操作）。53,650,737 B，
  SHA-256 `937CC464526EDEF15F893F7E9AA9FA28C42E959D39CA3441EEFE52AC47BA75BE`。
- 1.4.44-lut.5：测光面板删掉读数行（连同上版已删的说明段，面板只剩开关 + 方法下拉，不再报「+3.00 EV」）；
  智能显影页两处标题去掉「当前模式：」前缀，直接显示「智能配方」/「LUT 滤镜」。工具箱按 1.4.25 口径改造，
  且只在 LUT 模式生效：删掉「编辑配方」入口，「复制配方」改「复制调色」；复制页标题随模式变「复制调色」，
  勾选组限定为 调色/曲线/色彩/暗角/构图/片边 六组（默认勾前四组），隐藏配方名称、自定义描述、
  「复制并保存为我的配方」三项。胶片模拟模式仍保留原「编辑配方」+「复制配方」与存为配方开关，口径不变。
  53,651,160 B，SHA-256 `645811CDCBA53837746F64374F58D68A625F8617C02586B6305DC863E2E3721A`。

## 版本口径（2026-11-24 重新定义）

- 对外版本号用语义化 SemVer 2.0：`MAJOR.MINOR.PATCH`；`versionName` **只用干净短号**（`1.0.0`），不带 `+` 后缀——
  手机「应用信息」与商店详情会原样显示这一串，加了尾巴会让人以为是构建号。上游基座（Theia v0.1.8）单独写在关于页、本文与 Release 正文里。
- `versionCode` 从 **1000** 起，每发一个包 +1，只增不减、永不复用。
- git tag 用干净短号（`v1.0.0`），不带 `+` 与上游信息。
- 内部调试号（v87、v88 …）只用于协作记录，不进 tag、不进 Release 标题、不写进 App。
- 首发定为 **1.0.0（versionCode 1000）**；此前所有内部开发版本一律收回为开发记录，不再对外引用。
- 当前对外发布：**1.2.1（versionCode 1010）**，tag `v1.2.1`，2026-12-03。PATCH 版，只动日期后背两处：
  没开片边时「液晶数字」印成普通等宽字体（现在开不开片边都是同一套七段段码）、日期后背改为**默认关闭**
  （要印日期自己开一次；之前显式存过「开」的照片不受影响）。**影像算法、配方文件、侧车格式、联机功能一律未改**，
  老照片的调色结果与 1.2.0 一致，老用户直接覆盖安装，数据全留。
  **佳能、索尼联机仍只在独立测试线**（包名 `com.spektralabcam.revamp`），未进本版。
  明细见下面「2026-12-03 追加」与 `docs/release-notes-v1.2.1.md`。
  上一版 1.2.0（versionCode 1004，2026-12-02）MINOR 版：新增**尼康 Z50 相机联机**
  （USB 有线 / 相机热点 Wi-Fi / 同网段 IP 三种接法，支持取景、遥控快门、连拍排队、拍完自动回传进暗房、
  相机内图库按需取预览），另含图库勾选真删相册原图、裁剪与片边合并、联机页与首页界面收口、一批断连加固；
  该版因联机新增 `INTERNET` 等六条网络相关权限（仅用于与相机建立 PTP/IP 会话，代码内无任何上传通道），
  隐私表述已在 README、关于页与 `docs/install-guidance.md` 同步改写，见「2026-12-02 追加」。
  上一版 1.1.0（versionCode 1003，2026-11-28）MINOR 版：界面重排（首页与底栏、编辑页三层菜单与控制条、
  图库计数行）加一批行为与数据安全修正（单击不再清空工作台、缩略图显示成品效果图、直方图改开根号刻度、
  工作台默认不再自动收起），见「2026-11-28 追加」。
  再上一版 1.0.2（versionCode 1002，2026-11-26）只修两个 bug（RAW 被当位图导出只出内嵌预览小图、
  相册名不回显并补「未分组」筛选）。
- 配方 JSON **不编版本号**：固定一个文件名 `presets/speklabcam-recipes.json`，内容改了就直接改它，历史交给提交记录，不跟着 App 发版另开 `-v2`。
  顶层 `kind` 是 app 判定「是不是本软件配方文件」的格式标识（`version: 1` 是内部存储格式字段，导入时不校验），都不表示配方的迭代版本。
- 完整规则表见 [README.md](README.md#版本规则)。

## 渠道与合规边界

- 作者渠道：抖音「无限好运」<https://v.douyin.com/r0yaZLMMTU8/>；源码仓库 <https://github.com/lzfon/SpeklabCam>。
  这两个链接是**联系方式**，不是许可的附加条款；再分发时可换成你自己的联系方式，
  但上游版权声明、许可证全文与 CC BY-SA 素材的署名要求必须原样保留（见 NOTICE.md）。
- 各品牌手机的安装风险提示与申诉路线、自证清白的核对方法，集中在 [docs/install-guidance.md](docs/install-guidance.md)。

## 主要修复

- 曝光补偿失效：引擎自动测光会归一化掉手动 EV，现改为客户端按 2^EV 叠加（冲印页滑轨与智能偏移同时生效）。
- 导出文件名丢失：Android 照片选择器返回的是脱敏替身 URI（纯数字 id）。修复链＝选择器 path 段识别 + `MediaStore.getMediaUri` 映射回真实媒体 + `setRequireOriginal` 读未脱敏 EXIF + MediaStore 反查/时间尺寸兜底；映射 API 门槛由 34 修正为 30。
- 导出 GPS 丢失：系统仅在「导入那一刻」允许读原图位置。现于打开选择器**之前**申请 ACCESS_MEDIA_LOCATION，导入时抓取并存入本地位置库（GeoTagStore），导出时三路合并写回 EXIF。
- 拍 RAW 自动导入报「Unsupported file format」：只收录 MediaStore 已写完（IS_PENDING=0、大小>0、文件头可辨）的条目，并延迟补扫同一次拍摄的 RAW。
- 导出照片在相册显示的拍摄时间比实际快 8 小时（晚上拍、相册显示次日凌晨）：EXIF 的日期时间字符串本身不带时区标记，系统媒体库按 UTC 记账。现导出时①向媒体库显式写入 DATE_TAKEN（按原片本地时间换算的毫秒值）；②为 JPEG/PNG/HEIF/TIFF 四条导出路径补齐 EXIF 时区偏移标签 OffsetTime(0x882A)/OffsetTimeOriginal(0x9011)/OffsetTimeDigitized(0x9012)，原片若已带偏移则照抄原值；日期时间字符串本身不改写。

## 主要新增

- 冲印页：胶片模拟总开关（关掉直接数字调色）；胶片前曲线（EV 坐标，作用于胶片模拟之前）。
- 调色页：垂直/水平透视校正（±30°，带整组重置）。（原「成片裁切」独立入口已于 2026-11-30 并入源图裁剪，见文末）
- 预览：全屏预览双指缩放（1–6 倍，可回正）；预览右上角悬浮工具点（前后对比/全屏/收起）。
- 设置：默认胶片/相纸真正生效并与自动显影分工（具体型号＝锁定材料，自动＝交给智能选片）；预览质量、渲染缓存、诊断报告导出。
- 导出：HEIF（sRGB 8bit）、TIFF Deflate、色域四选（sRGB/Display P3/Adobe RGB/ProPhoto，写 ICC）、自定义长边/短边/像素总数、文件命名模板、导出配方（保存/管理）。
- 配方：我的配方重命名/删除/导入/导出（JSON，同名更新、新名新增）。
- 其它：跨会话撤销重做、批量导出、RAW 白平衡预设与拍摄值沿用、日期后背、片边、诊断与中文错误提示。
- 标记：编辑页新增「标记」一级页签，与图库共用同一份组织记录——1–5 星标、五色色标、待删除软标记；图库列表内联星标/色标/待删切换与相册归属，整理弹窗与筛选新增「待删除」条件，复用既有多选、App 内隐藏与原图真删闭环。

## 界面隐藏（代码保留）

DI TIFF、软打样、高清预览、原尺寸细节（效果细节）四个低使用价值入口已从界面移除；相关实现仍保留在源码中，可随时恢复。

## 交互约定

- 长按预览查看原图，松手恢复；
- 滑轨（含曲线点位滑轨）右侧图标＝单条复位；
- 所有失败给中文明确反馈；版本号只增不减以保留用户数据。

## 2026-11-23 追加（开发期记录，并入 1.0.0 发布）

### 导出成片时间被算错 8 小时（跨到第二天）

EXIF 的日期时间字符串本身不带时区标记，媒体库会按 UTC 记账，导致相册显示比实际拍摄时间快 8 小时（晚上拍、显示次日凌晨）。修复：

- JPEG / PNG / HEIF / TIFF 四条导出路径都补齐 `OffsetTime`(0x882A) / `OffsetTimeOriginal`(0x9011) / `OffsetTimeDigitized`(0x9012)；原片自带偏移时照抄原值，时间字符串本身不改写；
- 写入媒体库时显式提供 `DATE_TAKEN`（按原片本地时间换算的毫秒值），批量导出与中断任务重放同样按各自原片取值。

### 导出页与提示

- 去掉「已导出到相册」浮层提示（含中断任务重放那条），批量完成提示保留；
- 导出页改为四栏折叠结构（文件格式 / 保留信息 / 导出配方 / 高级设置），折叠箭头用主题色，折叠后标题右侧显示当前取值摘要；四个格式选项按要求不折叠；
- 删除底部「导出到相册 · 会话不是永久图库」一行说明。

### 与上游区分的独立标识

- `applicationId`：`com.spektralab.android`（上游）→ `com.spektralabcam.android`，本版 APK 与原版 Theia 可在同一台手机并存安装；`EditVersionProvider` 的 authority 同步调整；
- Gradle 根工程名：`Theia` → `SpekLabCam`；
- 构建脚本不再写死作者本机的引擎路径，改为 `local.properties` / Gradle property 的 `spektraEngineDir`（默认使用随仓库附带的上游预编译 `libspektralab.so`）；
- Java/Kotlin 包名 `com.spektralab.android` 与全部上游版权头保持不变（改动风险低、便于继续跟进上游）；
- 发布版改用发布者自建签名密钥签名；`keystore.properties`、`*.jks`、`local.properties` 一律不进仓库。

### 文档

- `README.md` 重写为本版门面，上游原文保留为 `docs/README.upstream.zh.md` / `docs/README.upstream.en.md`；
- 新增 `COMPLIANCE.md`，逐条对照 GPL-3.0-or-later 与 CC BY-SA 4.0 的署名、源码提供、修改声明义务。

## 2026-11-24 追加（1.0.0 首发口径，对外发布用这一版）

- **版本号重新定义**：对外只用语义化版本，首发 `1.0.0`、`versionCode = 1000`；此前开发期间的版本号收回为内部记录，不再对外引用
  （数据兼容：包名与签名不变，覆盖安装无损）。
  `versionName` 不带 `+theia-v0.1.8` 这类后缀——手机「应用详情」会原样显示它；上游基座改为在关于页单独一行标注。
- **关于页重写**（`feature/about/AboutScreen.kt`）：把 README 的项目介绍搬进 App，新增「与上游的区别（特色功能）」逐条对照、
  「上游与借用的开源项目」全清单（Theia / spektrafilm / SpektraLab 色彩代码 / libspektralab.so / AndroidX·Compose / LibRaw /
  Resource Han Rounded / Lucide / LLVM OpenMP / volk / stb / Liberation 字体，各自许可标注）、作者渠道（GitHub + 抖音）、
  正式签名证书 SHA-256 指纹与自证方法（哈希、权限、自行编译）；版本号改为运行时从安装包读取，界面上不会再出现写死的版本。
  排版调整：源码仓库块紧跟在抖音介绍之后；标题改「本版作者」；副标题不再附加版本限定词；版本区显示「上游内核 Theia v0.1.8」独立一行。
- **官方配方公开**：新增 `presets/speklabcam-recipes-v1.json`（8 支：港片 6 + 《山河故人》2）与 `docs/recipes.md`（逐支详细说明）。
  安装包仍然**不内置任何配方**（`BuiltinPresets.seeds()` 返回空表），配方一律由用户下载后自行导入。
  这些数值为本版作者手工调定，未复制上游任何 profile / LUT / .3fr 数值；仓库内不含任何剧照、海报或影片画面。
- **新增 `docs/install-guidance.md`**：各品牌安装风险提示的成因（含 2026 年 Google ADV 与小米侧载校验）、分品牌继续安装步骤、
  哈希与签名核对、VirusTotal 与逐厂商误报申诉渠道、长期解法（ADV 注册 / 厂商应用验证 / APP 备案 / 商店上架）与时间预期。
- **README 与 NOTICE**：仓库地址定为 `https://github.com/lzfon/SpeklabCam`，作者署名统一为「无限好运」，
  并明确个人渠道链接只是联系方式、不构成许可附加条款；新增「版本规则」「官方配方」「隐私」「安装」四节；NOTICE 增写配方文件的授权与"不含剧照"声明。
- 签名证书的 DN 字段（`CN=SpeklabCam, OU=Wireless Good Luck`）为已固化信息，改名需换密钥、会导致老用户无法覆盖升级，因此保持不变；
  对外署名一律以 README / NOTICE / 关于页为准。
- **文档措辞统一**：`NOTICE.md` / `CHANGELOG-custom.md` / `COMPLIANCE.md` 里旧的自称用词一律改为「本版 / 修改版」，
  与关于页口径一致。纯文档改动，不影响 1.0.0 安装包，也不移动 tag `v1.0.0`。

## 2026-11-24 追加二（已发布 · 随 `1.0.1` / versionCode 1001，tag `v1.0.1`）

- **修复：日期后背把「导入当天」当成拍摄日期。**
  现象：当天导入的照片，印出来的是今天而不是实际拍摄日期；把日期后背关掉再打开才显示正确。
  根因：`EditorViewModel.openPhoto()` 里先对临时 `params` 调了一次 `DateImprintMetadata.applyTo()`，
  随后 `params` 又被「恢复侧车」或「新建默认参数」整对象替换掉，填进去的日期跟着一起被丢弃；
  字段于是为空，`EditorParams.effectiveDateText()` 的「空 = 退回系统当天」兜底生效，印的就是今天。
  关掉再打开会调用 `setDateImprintEnabled(true)` → 再次 `applyTo()`，这次作用在最终 `params` 上，所以看起来"动一下就对了"。
  改动：① `openPhoto()` 把 `applyTo()` 挪到 `params` 定稿之后、`seedHistory()` 之前（撤销栈与侧车从第一帧起就带正确日期）；
  ② `resetAll()`（重置全部参数）同样补一次 `applyTo()`，避免重置后退回当天；
  ③ EXIF 完全没有拍摄日期时（部分 RAW 解析失败、元数据被聊天工具剥掉），退回相册记录的 `DATE_TAKEN`，
  两者都读不到才用系统当天——绝不拿文件修改时间冒充拍摄日期；
  ④ 参数说明（`HelpText` 9.1）同步这一取数顺序。
  本条随 `1.0.1`（tag `v1.0.1`）发布；`v1.0.0` 那个 APK **不含**本修复，用旧包的用户装上 1.0.1 即可。


## 2026-11-24 追加三（已发布 · 随 `1.0.1` / versionCode 1001，tag `v1.0.1`）

- **片边随机身份重做：相机种子 / 过片种子 / 画幅编号统一成「0 = 随机，1-N = 按设定输出」。**
  - 相机种子、过片种子：滑轨 0..999，默认 0。0 = 这一张在 1..999 里随机一套磨损；拖回 0 再随机一次；
    手动停在 1..999 就按这个数输出（同一颗机身的磨损可复现）。
  - 画幅编号：滑轨 0..36，默认 0。0 = 这一张在 1..36 里随机一号；手动停在 1..36 按设定输出。
  - **删除**原来的「按导入数量整卷 36 帧自动递增」与「手动画幅编号」开关（`overscanFrameNumberAuto` 那套预排逻辑一并移除）。
  - 随机到的那一号会写进侧车（`overscan_frame_number_auto` / `overscan_camera_seed_auto` / `overscan_frame_seed_auto`），
    所以预览看到什么、导出就是什么；老侧车里没这三项时，用照片 uri 派生的稳定身份补齐，重开照片不会换一套磨损。
  - 「同步设置到其它照片」不再搬运这三号，否则全组照片会变成同一套磨损、同一个编号。
- **批量导出的片边重新编号。** 点「导出所选照片」不再直接开跑：先统计这批勾选里有多少张开了片边，
  弹框告知「勾选 N 张，其中 M 张带片边」并预览编号方案，带片边的按勾选顺序从 01 开始连号、排到 36 回到 01 继续，
  不带片边的不参与；点「开始导出」才把新号写进各照片自己的参数并开始导出，点「取消」什么都不改。
  单张导出不受影响，仍按这一张自己的「随机 / 手动」结果输出。
- **参数说明同步**：`HelpText` 8.10 / 8.11 重写为新口径。
- 本节与下一节（2026-11-25）一起随 `1.0.1`（tag `v1.0.1`）发布；`v1.0.0` 那个 APK **不含**这两节改动。


## 2026-11-25 追加一（已发布 · 随 `1.0.1` / versionCode 1001，tag `v1.0.1`）

接上一节的两点收口：名称改回、批量重编号改成显式开关。

- **名称：「画幅编号」改回「帧号」。** 冲印页片边栏的滑轨标题、参数说明 8.10、批量导出确认框、代码注释全部统一为「帧号」，
  与栏目标题「胶片格式 · 齿孔 · 雾化 · 漏光 · 帧号」一致；`overscan_frame_number` 这一字段名不变（侧车兼容）。
- **批量重编号改为显式开关，默认关闭。** 导出页（批量）在「导出所选照片」按钮上方新增开关「带片边照片按帧号顺序导出」：
  - **关闭（默认）**：点「导出所选照片」直接按每张照片自己的设定导出，不统计、不改写任何参数；
  - **打开**：点按钮才先统计带片边的张数，弹框确认后把这几张按勾选顺序从 01 连号（排到 36 回到 01 继续），
    不带片边的不参与。
  上一节里「批量导出必做重编号」的行为就此取消，重编号不再默默改写用户手动设过的号。
- **打开该开关时，相机种子与过片种子一并强制按 1 输出**（`EditorParams.SEQUENTIAL_SEED`）：
  整批同一颗机身、同一次扫描，连起来的片边才接得上；不带片边的照片两颗种子不动。
  改写落在各照片自己的侧车里，导出后重开照片看到的就是新号与种子 1。
- **确认框文案定稿**（标题「片边连续帧号」）：
  > 勾选 x 张，其中 y 张带片边。
  > 这 y 张按勾选顺序从 01 开始连号，排到 36 回到 01 继续；不带片边的 z 张不参与重新编号。
  > 重新编号会覆盖这些照片原设定帧号。
  原先的逐张编号预览（`#3→02`）按定稿文案删除。
- **导出页四栏默认全部收起**（文件格式 / 保留信息 / 导出配方 / 高级设置），点标题展开；
  四个格式按钮仍常显在栏头外，切格式不需要先展开。
- **配方与这三项的关系明确化**：仓库 `presets/` 里 8 支自带配方经核对**一个 `overscan_*` 键都没写**，
  而 `EditGroup.LOCAL_FIELDS` 本来就把 `overscan_frame_number` / `overscan_camera_seed` / `overscan_frame_seed`
  排除在配方携带范围之外；本轮再在「套用我的配方」路径上显式把这三项复位为 0（= 这一张自己随机），
  避免旧版本按整卷预排留下的非 0 值在套完配方后继续挂着。
- **参数说明同步**：8.10 / 8.11 改名为「帧号」并补上开关与新口径；「四、导出与配方」第 1 节、第 12 节（折叠结构）同步；
  `docs/help-params.md` 一并更新（该文件此前还停留在「自动 / 手动画幅编号 / 重置编号」的旧描述）。
- 本节随 `1.0.1`（tag `v1.0.1`）发布，即本条所在这一版的正式包。

## 2026-11-25 追加二（仓库数据与口径修正 · 不升 App 版本）

本轮只动 `presets/`、`docs/`、`README.md`、`NOTICE.md`、`COMPLIANCE.md` 与本文件，**未改任何 Kotlin / C++ 代码，不重打 APK，版本号保持 `1.0.1` / versionCode `1001`**。

- **配方文件改名**：`presets/speklabcam-recipes-v1.json` → `presets/speklabcam-recipes.json`（`git mv`，历史仍可追）。
  按新口径配方不编版本号，`-v1` 这类尾巴以后不再出现；仓库内所有引用（README / NOTICE / COMPLIANCE / docs/recipes.md /
  两份历史 release notes）已同步。
- **第 7 支 山河故人·冰河烟花 的数据修正**：查证到该场是**白天**（1999 段春节，黄河浮冰滩上点烟花），据此改为
  `kodak_vision3_250d`、测光 `protect_highlights`、光晕 2.8 → 1.6、散射 0.8 → 0.55、提升 2EV → 1.2EV、DIR 0.90 → 1.00。
  此前仓库里发布的始终是修正前的旧值（500T + 中央重点），与作者手机里已生效的配方不一致，本轮补齐。
- **8 支 note 全部换成带「适用环境 / 慎用」的新版**：原 note 只写了一句影片画面描述，没提示什么场合会翻车；
  同时补 `best_for` / `avoid` 两个数组字段（app 解析时安全忽略，供人与工具看）。
- **`docs/recipes.md` 同步**：速查表第 7 行的材料 / 测光 / 光晕 / DIR 四列改为新值；第 7 节详解按白天取景重写
  （含「光晕 2.8 会把天空糊住」那条避坑建议改成 1.6 口径）；顶部删掉「配方规范版本」的说法，改成「配方不编版本号」。
- **口径冲突修正**：`COMPLIANCE.md` 发布自查清单第 2 条原文要求 `+theia-vX.Y.Z` 标注上游基座，与 `README.md`
  「`versionName` 不带任何后缀」互相矛盾，按后者改正；自查清单新增第 8 条：改配方只动 `presets/` 与 `docs/recipes.md`，
  不新建带版本号的配方文件，不因为改了配方就升 App 版本，且 note 里的读数必须与 `template.values` 逐条核对。
- **校验依据**：按 app 契约（`EditPresetController.importPresets` 只认顶层 `kind = spektralab-edit-presets`，
  逐条走 `EditPreset.fromJson`，字段越界或枚举非法即整条跳过）核对 8 支——七组必填字段齐全、`note` 均 ≤120 字、
  材料与素材目录一致，仅 1 条有意为之的提示（英雄本色用 2393 高反差相纸）；
  note 中的材料 / 测光 / 颗粒 / 光晕 / DIR / 打印读数与 `template.values` 实际值 8/8 一致。
- **待办（需要网页操作）**：GitHub Release 页上的附件仍叫 `SpeklabCam-recipes-v1.json`（1.0.0 与 1.0.1 两页都挂过），
  下次编辑 Release 时删掉旧附件、改挂与仓库同名的 `speklabcam-recipes.json`，别让两份内容不同的文件并存误导用户。


## 2026-11-26 追加（已发布 · 随 `1.0.2` / versionCode 1002，tag `v1.0.2`）

只修两个 bug，不改影像算法、不动配方文件、不动编辑数据与侧车格式。

### 1. RAW 被当成位图导出，只出内嵌预览的小图

- **现象**：Lightroom 由尼康 NEF 转档的 `20260806-Z50_4245.DNG`（真 RAW 5600×3728 / 20.7MP）导出成 1066×744 的 JPG，
  片边、机身、镜头、拍摄时间全对，只有画面是 DNG 内嵌预览放大后的尺寸。
- **根因**：`RawDecoder.isRaw()` 只看文件名扩展名，而系统相册选择器给的 `DISPLAY_NAME` 并不可靠——
  ColorOS 会把这颗 `.dng` 报成以 `.jpg` 结尾的名字（字节仍是完整的 21MB DNG），vivo 常直接给相册行号（`1000125791.tiff`）。
  名字判成位图 → 走 `ImageDecoder / BitmapFactory` → Android 只交 DNG 里的预览图（1024×683），加完片边正好 1066×744。
- **修法：改为文件头优先。** `isRaw()` 先读文件前 64KiB，找 TIFF 魔数（`II*\0` / `MM\0*`）加 DNG 版本标签 `50706`，
  命中即按 RAW 处理——改扩展名、报假名字一律失效；只有头部读不出 RAW 时才退回扩展名判断。
  `RAW_EXTENSIONS` 补 `tif` / `tiff`（vivo 实测按行号命名的 RAW 能走通并输出全尺寸）。
- **两处兜底**：`ExportSourceDecoder.open()` 即使拿到的是「按位图」的判定（例如复用了旧任务的导出凭据），
  只要文件头是 TIFF/DNG 就自动改走 RAW；`refuseRawContainer()` 留作最后一道护栏——
  万一仍以位图路径解出 DNG/NEF 容器，**直接报错也不把内嵌预览当成品导出**。
- **验证**（同一颗文件、同一台 ColorOS 机型 A/B）：旧包 1066×744 / 282,396 B → 新包 **5820×4062 / 11,775,496 B**
  （= RAW 全幅 5600×3728 加当前配方片边），EXIF 机身 `NIKON Z 50`、拍摄时间 `2026:08:06 16:56:15` 原样保留。
  本包内置 LibRaw 能解 `compression=7 / photometric=32803` 的无损 JPEG 压缩 DNG，**不需要退回「先在 Lightroom 导未压缩 DNG」**。
- **已知遗留（仅显示层）**：图库与照片信息读尺寸走 `SourceProbe` + `BitmapFactory`，对 DNG 仍显示内嵌预览的尺寸；
  不影响导出成品，留待下版。

### 2. 照片图库：相册名不回显 + 新增「未分组」筛选

- **相册名回填**：照片行的「相册」格以前冷启动一律显示「选择相册」，只有点开过相册菜单才刷出真名。
  根因不在显示逻辑，而在页内归属表 `inlineMembership` 初始为空、仅靠菜单展开时回填。
  现在 `SavedPhotoRepository.page()` 一次带回整页的 `memberships()`——**没有归属任何相册的资产也返回空集合**，
  防止取消分组后旧名字赖在缓存里；控制器新增 `primeInlineMembership()`，进页面与翻页时预热。
- **「未分组」筛选**：`PhotoLibraryFilter` 新增 `ungroupedOnly`，与 `albumId` 互斥（同时给出即抛 `ALBUM_FILTER_CONFLICT`）；
  查询侧加 `NOT EXISTS (album_members)`；页面新增 `ungroupedCount`；相册下拉改成「全部照片 / 未分组 / 各相册」三档，
  带勾选圆点与各自张数，选中未分组时按钮文案即显示「未分组」。
- **验证**（ColorOS 机型，293 张 / 4 个相册）：菜单计数自洽（未分组 1 + 127 + 38 + 86 + 41 覆盖 293 张）；
  选「未分组」显示「1 张匹配，共 293 张」，只剩 `IMG20261122171652.dng` 且该行相册格正确为「选择相册」；
  **冷启动一次没点开过相册菜单**，首屏与翻页后每行相册格都直接是「山西 8-6 手机」。

### 另：上一版调试记录里的一处更正

「批量导出 RAW 受 `MAX_INPUT_EDGE=4096` 限制」的判断**作废**：同机器导入 50 颗同类型 DNG 后，
单张原始尺寸与批量导出均正常；当时不落文件用的是从未保存过参数的一张，命中的是 `TABLE_EXPORT_RAW_UNEDITED`，
与输入边长上限无关。

## 2026-11-28 追加（已发布 · 随 `1.1.0` / versionCode 1003，tag `v1.1.0`）

MINOR 版：界面重排 + 行为与数据安全修正。**未改影像算法、未改配方文件、未改编辑数据与侧车格式**，
引擎 C++/Vulkan 源码一行没动，仍用上游官方预编译产物。逐条用户向描述见 `docs/release-notes-v1.1.0.md`。

### 1. 数据安全：单击一格不再清空工作台

- `EditorViewModel.openPhotos(listOf(uri))` 会把 `photos` 整组替换并立刻 `persistWorkbench()` 覆盖存档，
  首页宫格、首页瀑布流、图库三处单击都走这条路：10 张的工作台点一下就只剩 1 张，且没有回头路。
- 现在分三层：这张已在工作台上 → 只 `selectPhoto` 切换；工作台空着 → 直接打开；
  这张不在工作台上 → 挂起请求并弹框问「追加至工作台 / 新建工作台（替换当前 N 张）/ 取消」
  （`WorkbenchJoinDialog.kt`，首页路由与图库路由共用同一个挂起状态，不会弹两层）。

### 2. 缩略图显示已渲染的成品（方案 A）

- 新增 `data/cache/EffectThumbnailStore.kt`：`cacheDir/effect-thumbs-512-v1/`，
  文件名 `<assetId>-<revision>.webp`，WEBP quality 85，总量 64MB LRU，同一张照片写入后清掉它的旧修订号文件。
- 首页宫格、照片图库、观片台的格子优先取这张效果图，取不到才解原片。
- 三个故障的修法都写在这里：落盘条件从「参数 JSON 逐字相等」（RAW / 智能显影下恒不成立）改成手势判据；
  失效从「先删再取」改成「到了才替换」；从「单个 600ms 去抖任务、切照片就取消」改成
  「静帧一到先复制一张 ≤512 小图排队，后台串行写，写完主动让列表失效重取」。
- `SavedPhotosController.cancelThumbnail` 的记账错位修正：位图仍留在 16 张内存缓存时不能把它的修订号记录删掉，
  否则该行滚出屏幕期间改了参数，回到视口会命中缓存短路、又查不到记录，旧效果图一直挂着。
- 图库原片解码目标 384 → 512（`THUMB_EDGE`，与 `EffectThumbnailStore.MAX_EDGE` 同值）。

### 3. 默认值与一次性对齐

- `UiPrefs.workbenchAutoHide` 出厂默认由 true 改 false（工作台不再闲置自动收起）；
  直方图、首页显示方式这两项代码默认本来就正确，问题在老设备 SharedPreferences 存的是被手动切过的旧值。
- `UiPrefs.attach()` 加一次性对齐（`KEY_DEFAULTS_SYNCED` / `DEFAULTS_SYNC = 1`），只覆写
  `workbench_auto_hide=false`、`preview_histogram=true`、`home_view_mode=preview` 三项，之后不再覆盖用户选择。
- 关于页、设置页、参数说明里与这三项默认值矛盾的文案同步改正。

### 4. 直方图刻度

- `HistogramView` 由线性 `bins[i]/maxCount` 改为开根号刻度，并补「数组不足 256 桶直接不画」的兜底
  （线性刻度下主峰吃掉全部高度，其余 255 桶压成贴底一条线，看上去像没画；那条 0 高度分支还可能越界崩）。

### 5. 首页重排与编辑页菜单（改版区间）

- 底栏三格（图库 / Speklab / 观片）、首页齿轮菜单、悬浮簇（智能配方显示当前配方名 + 导入 + 拍摄）。
- 首页两形态可切换：预览框 · 当前照片（默认，新增 `EditorViewModel.sessionPreview()` 读工作台存档，
  效果图优先、否则解原片，都在后台线程；读不到才退回相机引导）/ 宫格 · 图库照片（两列错落，长按勾选批量放入）。
- 编辑页三层菜单、控制条一排到底、工具菜单图标改自绘线框工具箱 `ic_spk_toolbox`；
  照片条与「放入」条并入计数行、多选态整条可点、恢复入口并入计数行。

### 6. 权限闸门与界面收纳

- `TheiaRoot.withMediaLocation()`：`SDK_INT < 29` 直接放行。`ACCESS_MEDIA_LOCATION` 是 Android 10 才有的权限，
  低版本问了只会被拒，还白弹一次窗。
- 低使用率入口（数字中间片、DI TIFF、软打样、高清预览、效果细节检查）从界面撤下，实现代码全部保留。

### 7. 体检清理

- Android Lint 全量（2 errors / 106 warnings / 30 hints，逐条复核）+ Kotlin 编译告警 + 孤儿资源/孤儿函数扫描。
- 删除 10 项无引用资源（4 条 strings、2 条 colors、4 个 drawable 文件；启动图标实际引用的
  `ic_launcher_foreground` 未动）与 9 个零调用函数（`ChoiceStrip`、`SectionLabel`、`StockDropdown`、
  `WideMenuBoard`、`dismissMessage`、`toggleCollapsed`、`previousPhoto`、`saveResult`、`resizeRaw`）；
  测试与工具入口（`capabilities`、`getParams`、`warmUp`、`renderForExport` 等）全部保留。
- 删掉一条惰性偏好链路（`autoCollapseSections` / `setAutoCollapse` / `KEY_AUTO_COLLAPSE`）：有存储、有读取，
  但设置页没有开关、composition local 也从未被提供，用户永远改不动。
- 修掉 lint 里唯一的 Error 级代码问题（`PhotoLibraryOrganizationUi` 计数行的 SuspiciousIndentation）；
  `thumbnailDispatcher` 补 `@OptIn(ExperimentalCoroutinesApi::class)`。
- 复核为误报、未动：`StaticFieldLeak` ×2（构造里已用 `applicationContext`）、`UsableSpace` ×7
  （全部用的就是 `usableSpace` / `availableBytes`）；`UseKtx` 77 条属风格性，未扫。

### 8. 正式版身份（本版从改版测试线收回）

- 界面改版在独立测试线（包名 `com.spektralabcam.revamp`、显示名 SpeklabCam）上完成真机验证后，
  发布时逐项收回正式版口径：`applicationId` 回 `com.spektralabcam.android`（`EditVersionProvider`
  的 authority 随 `${applicationId}` 一起回到 `com.spektralabcam.android.editversions`）、
  `app_name` 回「SpekLab相机」、`export_host_title` 回「SpekLab相机 正在冲印」、关于页那句测试线说明按 1.0.2 原文恢复。
- 签名仍用同一把 `speklabcam-release.jks`（证书 SHA-256 `a11fc44c…3cc34b`），
  已在装有 1.0.2 的真机上以 `pm install -r` 实测覆盖成功，编辑数据、侧车、配方、设置全部保留。

## 2026-11-30 追加（改版测试线 r4–r19 开发期记录，随 `1.2.0` 并入对外发布）

### 图库：勾选照片真删手机相册原图

- 图库多选后分两档：**移除**＝只在本 App 隐藏记录；**相册删除**＝经系统确认后把原图从手机相册删掉（Android 10 起；自有照片静默删，他人或系统的条目弹系统授权框，用户拒绝则整批不删）。
- 真机实测口径：相册返回的代理 uri，路径尾号就是 MediaStore 的 `_id`；标准相册 uri 上 **`date_taken` 不可投影查询**（带上它会把整笔查询问崩，一个字段都取不到），因此同图校验只用「编号 → 真实 uri → 尺寸 / 路径 / 文件大小」判定。
- 系统授权框点「允许」后由系统自己完成删除，App 再调 delete 会抛 SecurityException 但记录已经没了——成败一律以**删后复查那一行还在不在**为准，不看 delete() 的返回值。
- 选择器的「失效空位」（索引里挂着、原图早没了）：导入时直接拦下并说明原因；在图库里点到空位自动清掉本 App 的记录，不再抛英文 `FileNotFoundException`。
- 删除成功后同步：本 App 图库记录置隐藏，编辑工作台连带清理（含效果图缩略图缓存），下次进编辑页即空态，重启不复活。

### 裁剪与片边合并

- 裁切统一在源图裁剪完成，片边（含门径）按**裁剪后的成像区**计算，所见即所得；旧的「裁成片」页面与存档分支已撤下。
- 比例菜单新增「门径」吸附档，横竖比例同组可切；片边关闭时，旧存档里的门径参数照旧生效，下拉标签退回「自定义」。

### r15 清理轮（不改行为）

- 删除 6 处未使用 import、1 个孤儿函数（`EditorViewModel.convertToBitmap`）；修复 `CropGeometry` 里一段首尾相接、被当成普通注释吞掉的破损 KDoc。
- 统一代理地址取编号的口径（`MediaSourceUri.pickerMediaId`，相册删除与导入共用一份实现）；选择器游标为空时不再误判成空位（改为 fail-open，绝不错杀正常导入）。
- 相册删除成功分支去掉一次多余刷新，避免列表先闪一下旧数据；整条工作台原图全部丢失时状态彻底复位；重新导入的原片自动解除「已删」标记，不至于永久打不开。

### r16 图库底部消息条撤下

- 图库多选后，页面底部不再把「已删 N 张 / 已移除 / 已加相册 / 跳过空位」等成功提示与「失败 / 授权 / 权限 / 取消 / 同步失败」等错误以列表文本挂出来；控制器内部的 message / error 状态保留为纯内部态，删除流程与居中确认弹窗不变。

### r17 编辑器冗余 Toast 清理

- 去掉两条一般不会出现、参考意义不大的底部 Toast：导入时「已跳过 N 张失效空位」、工作台「已从当前展厅移除；原始照片未删除」；`removePhotoFromSession` 随之去掉 `announce` 形参与调用点传参。
- 导出完成、配方保存/改名/删除、白平衡、软打样等其余操作反馈 Toast 保留；真正出错仍走居中弹窗提示。

### r18 图库其余底部状态文本撤下

- 图库列表底部不再渲染另外四组状态文本：校验/重链成功提示、会话读取错误、列表加载失败（连同「重试」按钮）、分组错误（连同「取消」按钮）；控制器内部对应字段与赋值流程保留为纯内部态，空态判断与删除/分组流程不变。
- 顺带清掉已无引用的字符串 `photos_retry`（重试）。

### r19 图库错误改走居中弹窗

- 列表加载失败、工作台会话读取失败、分组错误三处错误，改走与编辑器同款的居中 AlertDialog（标题「出错了」+ 文案 +「确定」），不再以列表底部文本/按钮呈现；控制器补 `dismissError` / `dismissSessionError` 清空方法，原有错误态赋值与流程不变。

## 2026-12-02 追加（已发布 · 随 `1.2.0` / versionCode 1004，tag `v1.2.0`）

MINOR 版：主线是**尼康 Z50 联机拍摄**整套落地（独立测试线上 r34–r52 的成果折回正式身份），
外加图库真删相册原图、裁剪与片边合并、界面收口与一批断连加固。
**未改影像算法、未改配方文件、未改编辑数据与侧车格式**；引擎 C++/Vulkan 源码一行没动，仍用上游官方预编译产物。
逐条用户向描述见 `docs/release-notes-v1.2.0.md`；联机的逐轮调试过程（含机身实测的失败与回退）完整留在
`docs/camera-link-tether-log.md`。

### 1. 相机联机（PTP/IP + USB 有线）

- 新增 `data/tether/`：`NikonTether`（会话与状态机）、`TetherService`（前台服务常驻）、
  `nikon/NikonPtpClient`（PTP 命令层）、`nikon/PtpIpWire`（IP 线上包帧）、`nikon/UsbPtpClient`（USB 分支）、
  `nikon/NikonPhotoEvents`（0x9207 事件）、`nikon/NikonTrace`（可导出的联机日志）、`CameraImportStore`。
- 三种接法：USB 有线、相机自己的热点（默认 `192.168.1.1`）、同一局域网手填 IP；端口 15740，
  `command` / `events` 两条 TCP 通道分开建，socket 逐条 `bindSocket` 绑到 Wi-Fi 网络
  （`wifi.socketFactory` 在 Android 13+ 的国产 ROM 上会直接抛异常，已改法）。
- 取景走标准私有操作 `0x9203`；r36 曾每帧先试 `0x9428` 再退回，实测无收益且拖慢首帧，已撤。
- 遥控快门、连拍排队（先暂存不回传，停止后手动取）、拍完自动把成片送进暗房工作台，
  回传文件落公共目录 `Pictures/SpeklabNikon`（不占私有目录，换机与排障都能直接看到）。
- 机身参数：**可写白名单**为光圈 `0x5007`、快门 `0x500D`（100µs 单位、4 字节小端）、感光度 `0x500F`；
  曝光补偿 `0x5010` 协议层允许写（面板已撤下），档位按机身枚举、限 ±5EV；
  曝光模式 `0x500E` **只读回显**（机身自报，写会被拒），画质 7 档同样按机身枚举 ordinal 标定。
- 相机内图库：`GetStorageIDs 0x1004` → 逐存储 `GetObjectHandles 0x1007`（不同固件对 parent/format 要求不同，逐个试）
  → `0x100A` 取缩略图、非 RAW 再 `0x101B` 读头 32KB 取 EXIF。**r52 改懒加载**：枚举后只给前 36 张取预览，
  其余滑到视口才单张补取（`requestPreview`，一张只试一次，取景与下载期间不抢 `0x9203` 通道），首屏往返数从约 240 降到约 72。
- 断连加固：前台服务 + WakeLock + 常驻 Wi-Fi `NetworkRequest`（防锁屏收网）、重连不再风暴化
  （r29 修 `EPERM` 绑定与重连风暴）、断连时参数框保留显示「—」而不是消失。
- 属性写入按机身上报的描述位判定，**不再拿描述里的只读位当可写门禁**（r48 修：那样会把机身实际可写的档误判为不可写）；
  单项写后回读校验，响应码写进可导出的联机日志。

### 2. 图库与裁剪

- 勾选照片支持**真删手机相册原图**：自有照片静默删，他人或系统的条目走系统授权框；
  成败一律以「删后复查那一行还在不在」为准（ColorOS 上系统批准后 App 再 delete 会抛 SecurityException 但行已没了）。
  代理 uri 路径尾号即 MediaStore `_id`；标准相册 uri 上 `date_taken` 不可投影查询（带上会把整笔查询问崩）。
- 选择器的「失效空位」导入时拦下并说明，点到空位自动清掉本 App 记录，不再抛英文 `FileNotFoundException`。
- 裁剪统一在源图完成，片边（含门径）按裁剪后的成像区计算；比例菜单加「门径」吸附档，横竖同组可切。
- 图库与编辑器的错误提示改走与编辑器同款的居中弹窗，撤下底部文本条与冗余 Toast。

### 3. 权限变化（本版唯一的隐私面变动）

- 清单新增：`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、
  `CHANGE_NETWORK_STATE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。用途只有联机与保持联机通道，
  全仓唯一的 socket 调用在 `NikonPtpClient`，目的地址是相机自己的 IP；无第三方网络库、无上传接口。
- 因此 README「隐私」、关于页「手机提示风险时，怎么核对」与 `docs/install-guidance.md` 里原先那句
  「安装包内不含任何网络权限」已按事实改写；1.0.x 与 1.1.0 的历史发布说明保留原表述不改（那些版本确实没有）。

### 4. 界面与工程

- 联机页重构为底部四 tab + 二级菜单，设置独立成页；首页加相机品牌入口（文案统一写「正在开发」，
  不出现厂商名）；卡片间距只由外层 `spacedBy(12.dp)` 决定。
- r51 一轮全面体检与清理（零行为改动）：死代码、重复逻辑、性能与隐患逐条复核后删除。
- 发布线剔除 `_nikonpatch/`（打包辅助目录，含一份源文件副本与 `patch.zip`，从未属发布物，已进 `.gitignore`）。

### 5. 正式版身份

- 联机与界面改版在独立测试线（包名 `com.spektralabcam.revamp`、显示名 SpeklabCam）上完成真机验证后收回正式版口径：
  `applicationId` 回 `com.spektralabcam.android`、`EditVersionProvider` 的 authority 随 `${applicationId}`
  回 `com.spektralabcam.android.editversions`、`app_name` 与 `export_host_title` 回「SpekLab相机」。
- 签名仍是同一把 `speklabcam-release.jks`（证书 SHA-256 `a11fc44c…3cc34b`），装有 1.1.0 的真机实测覆盖成功，
  编辑历史、侧车、配方、设置全部保留。
- 开发过程记录：`docs/camera-link-tether-log.md` 记到 R54 段（含一次已回滚的相纸栏改造，仅留档不外发）。

## 2026-12-03 追加（已发布 · 随 `1.2.1` / versionCode 1010，tag `v1.2.1`）

PATCH 版，只动「日期后背」一处功能。改动全部落在 App 侧 Kotlin，**引擎 C++/Vulkan 源码与素材一行未动**，
影像算法、相纸与色彩配方、编辑数据与侧车格式、相机联机功能、权限清单均未变。

### 1. 日期后背「液晶数字」：没开片边时也印真七段

- 现象：同一张片、同样选「液晶数字」，开片边是七段液晶，没开片边变成普通等宽数字。
- 成因（本版修复前的事实）：日期印字有两套画法——`EditorParams.imprintInFrame` 为真（开片边且非全景画幅）时
  整条交给引擎印，为假（没开片边、以及 135_xpan / 120_6x12 / 120_6x17 全景画幅）时由 App 的
  `DateImprintPaint` 按像素画；而 App 这一路把 `style=="lcd"` 只做成了
  `Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)` 加一点字距，并没有段码逻辑。
- 修改：`DateImprintPaint.kt` 新增段码表与七段自绘（`segmentsOf` / `hBar` / `vBar` / `glyphPath` /
  `slantBar` / `renderLcd`），`render()` 开头分流到 `renderLcd`；`textPaint()` 去掉 lcd 的 BOLD 特例。
  段两端 45° 斜切、段间留缝；`'` `.` `/` 用专用斜条；段码拼不出的字符退回等宽（保住「打印拍摄参数」那行可读）；
  辉光仅在字号 ≥26px 时施加。预览 `apply()` 与逐行流式 `overlay()` 两个入口共用同一处渲染，导出不分叉。
- 段码位序按标准 `gfedcba`（bit0=a 上、1=b 右上、2=c 右下、3=d 下、4=e 左下、5=f 左上、6=g 中），
  0–9 逐位以「按段中心采样回读点亮位」的数值方式核对通过后才出包。
- 未处理：`dots`（点阵）与 `data`（拍摄数据）两种样式同样存在两套画法的差别，本版未一并对齐（已在 release-notes 记下）。

### 2. 日期后背默认关闭

- `EditorParams.dateImprintActive` 默认值 `true → false`；sidecar 读回时缺字段的兜底
  `optBoolean("date_imprint_active", true → false)` 一并改，保证新导入与缺字段的老数据都默认关。
- **已显式存过 `true` 的照片保持开启**，本版不改写用户已存的编辑记录；相机配方 `presets/*.json` 里
  本就不含这个键，因此配方不会把它固化或回滚；用户自存的编辑模板（FRAME 组）会带这个值，属预期。
- 文案：`HelpText.kt` 9.1 补「这颗开关默认关闭」，9.2 补「液晶样式在两种片边状态下是同一套七段字形」。

### 3. 与测试线的关系（本次为选择性移植，非合并）

- 上述改动来自独立测试线 r60（提交 `c54b0f0`，测试线 `1.3.4` / versionCode 1009，包名 `com.spektralabcam.revamp`）。
- 移植到正式版的只有三个文件：`DateImprintPaint.kt`、`EditorParams.kt`、`HelpText.kt`。
  这三个文件在 `v1.2.0` 与测试线 r59（`ddf6c3a`）之间**逐文件哈希相同**，
  因此整文件移植不会夹带任何测试线内容；移植后与测试线同文件哈希一致（已逐一校验）。
- r60 的另两个文件**没有**进正式版：`SonyPtpIpClient.kt`（索尼线独有，正式版不存在该文件）、
  `app/build.gradle.kts`（版本号与包名各走各的口径）。
- **佳能（r56–r58）与索尼（r59）联机功能未进本版**，仍在测试线上做线下验证。
- versionCode 从 1004 跳到 **1010**：1005–1009 已被测试线占用，按「只增不复用」规则不回收。

### 4. 验证

- 覆盖升级实测（PLJ110 / ColorOS）：装前 `1004 / 1.2.0`，装后 `1010 / 1.2.1`，
  `firstInstallTime` 仍为 2026-11-24 旧值（走的是升级路径，不是重装）；测试线包 1009 不受影响。
- 无片边路径实测：工作台里一张未加片边的照片，日期 `'26 11 28` 按角落竖排印在画面内左下角，
  字形为分离的七段段块、段缝清晰——即 App 这一路已输出真液晶。
- 已存开着的照片实测：该照片日期仍照常印出，印证「显式存过 `true` 的照片不受默认关闭影响」。
- 产物：`speklabcam-1.2.1-arm64-release-signed.apk`，53,152,102 B，
  APK SHA-256 `6080760BD9A4A3CC20AA31C79F36D58D1CC45960D8E6DE569B02084750EBD14B`，
  签名证书 SHA-256 `a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（与前五版同一把），
  badging `com.spektralabcam.android 1010 1.2.1 minSdk 26 targetSdk 36 arm64-v8a`。
  逐条用户向说明见 `docs/release-notes-v1.2.1.md`。
- **已发布（2026-12-04 00:13 北京）**：main 快进 `9749707..f9e19ac`，注解 tag `v1.2.1` 上线。
  Release **id 468008486**「SpekLab相机 1.2.1（SpeklabCam）」，`draft=false`、`prerelease=false`、`target_commitish=main`，
  `published_at 2026-12-03T16:13:47Z`，地址 <https://github.com/lzfon/SpeklabCam/releases/tag/v1.2.1>，`releases/latest` 已指向本版。
  三项附件沿用 1.2.0 的命名与类型：APK 53,152,102 B、`speklabcam-recipes.json` 31,580 B、`speklabcam-recipes-guide-zh.md` 19,323 B。
  其中配方经三方逐字节比对（main 提交版 = 本地发布副本 = 线上 v1.2.0 旧附件，SHA-256 `891a7de4…`），坐实「配方未改」；
  工作区那份含 GR3 / 蓝凤凰实验配方的 47,891 B 版本**未提交也未上传**。
  零凭据重下三份附件逐个算 SHA-256，全部与本地源文件一致；过程与遗留明细见台账 R61 第七节。
- 尚未做：VirusTotal 复检。
> 说明：r20–r55 的逐项改动记在 `docs/camera-link-tether-log.md`（联机与图库改版全程台账，
> 每轮含产物、校验值与被否掉的方向）。本文件只留对外分发必须标注的关键条目。

### r56 佳能联机首帧（USB/PTP）

- 从开源项目 [open-eos-control](https://github.com/js051/open-eos-control)（commit
  `30d29a690cf1eef79429c2ef77363c8e1f3ec44b`，**Apache-2.0**）移植七个 PTP / 佳能厂商协议文件到
  `data/tether/ptp/`；只改包名、连接目标类型与补三个上游留在 `CameraBackend.kt` 里的声明，
  **操作码、属性码、载荷编解码一字未改**。来源头逐文件标注，改动清单见 `NOTICE.md`。
- 新增自写的编排层 `canon/CanonEngine.kt`、显示表 `canon/CanonLabels.kt`、状态层
  `CanonTether.kt` 与界面 `CanonLinkScreen.kt`；回传复用既有暗房导入队列，不新建第二条。
- 首页「连接 C 相机」由不可点改为可进；界面上仍不出现任何厂商名。
- 尼康一侧代码未改动。

### r57 佳能无线联机（CCAPI）+ C 档界面改回底部四页

- 无线通道（CCAPI over HTTP）落地：`canon/CanonHttp.kt`（本仓自写的裸 Socket HTTP/1.1，
  支持 PATCH）、`canon/CanonCcapi.kt`（端点表与 discovery，照上游 `CcapiClient.kt` /
  `CcapiMultipartLiveView.kt` 的协议事实，**不硬编码任何完整路径**，机身没自报就不发）、
  `canon/CanonCcapiLabels.kt`（84 个设置键的中文标题与分组，表外键走驼峰拆词兜底）。
  未引入 okhttp / media3 / coil / kotlinx.serialization，依赖仍只有 AndroidX。
- C 档界面改回与 N 档同款的底部四页：**连拍导出**（纯连接与遥控拍摄）、**取景拍摄**（取景与快门、
  点对焦/点白平衡）、**相机图库**（读机身存储卡）、**设置**（连接方式 USB 有线 / Wi-Fi 无线、
  参数全量分组、机身自报清单、联机日志）。四页名称与 N 档逐字一致；上一版自定的整页滚动清单撤掉。
- 状态层合并成单通道模型：`CanonTether` 对外只给 `Control`/`Option`/`FileItem`/`FeatureItem`，
  USB 与无线各自映射进来，控件 id 以 `u:`/`c:` 前缀分流写回。
- 版本：`versionCode` 1005 → **1006**，`versionName` 1.3.0 → **1.3.1**；签名沿用同一把密钥。

### r58 C 档界面逐处对齐 N 档 + 取景几何与图库取数改按需

- 六个共用版式件（`SectionCard` / `BottomActionBar` / `ActionButton` / `CountLine` / `HintCard` /
  `SwitchRow`）由 `private` 改 `internal`，C 档直接调用——两档从此是**同一份像素**，不再各抄一份互相漂。
- C 档四页重排成 N 档骨架（每页自带滚动内容区 + 页底按钮条）：底部连接/拍摄按钮比例与图标一致、
  取景开关移进画面右下角、计数行复用 `CountLine`、相机图库改 `LazyColumn` 勾选式懒加载 +
  新→旧/读取/全选 + 整宽「取回选中」；连拍导出页的「最近几条」卡删除。
- 修掉 r57 两处真 bug：无线点对焦请求体字段名（真机是 `positionx/positiony`，之前照模拟器分支写成了 `x/y`）、
  无线点击坐标不再按 JPEG 尺寸换算，改取 `flipdetail?kind=both` 二进制分包里的机身自报取景几何，
  且先过「控制操作 + flipdetail + 取景路子」三重门禁，拿不到就明确报缺、不发猜值。
- 机身存储卡改按需取数：缩略图 `?kind=thumbnail`（上限 8 MiB、须校验 SOI）、条目大小与时间
  `?kind=info`、排序 `&order=desc`（机身回 400 就记住不再重试）；USB 侧只枚举对象号、
  缩略图按 `0x100A` 自报决定发不发。
- 设置页新增「回传」两开关（拍完自动回传 / 同时回传 RAW），持久化在 `speklab_canon_link`，不升 App 版本。
- 机型口径 R6 Mark II / R7 / R8 走**机身自报门禁**，不写机型 if 表。本轮无佳能机身可测，
  协议改动只有代码级与装机级证据。
- 版本：`versionCode` 1006 → **1007**，`versionName` 1.3.1 → **1.3.2**；签名沿用同一把密钥。

### r59 索尼 S 档联机：USB/PTP 与无线 PTP/IP 双通道

- 有线：从 **MIT** 许可的 `argallo/sony-camera-android`（提交 `fa9c5eba5a3f792415ef2f636e0dfdfae3b5ccb8`，
  Copyright (c) 2026 Andrew Gallo）整包搬入 `PtpConstants.kt` / `PtpTransport.kt` / `SonyPtpCamera.kt` 三个文件，
  正文与上游逐行一致，改动仅限 package 行与来源头（NOTICE.md 按 MIT §4 逐条列明）。
  上游自陈仅在 α6600 实测、且不支持 Wi-Fi。
- **上游属性码表不可用作参数表**：以 libgphoto2 `ptp.h` 的 `PTP_DPC_SONY_*` 官方名逐条裁决，
  发现 argallo 有 7 个码标错（`0xD218` 实为电量而非光圈、`0xD21D` 实为录像状态而非快门、
  `0xD2C8` 实为录像按钮而它标成拍照——照它发等于去按录像键，`0xD208` 官方表里根本没有该码）。
  这 7 个码在上游只声明零引用，故其功能代码本身成立；我们的参数表另写 `SonyProps.kt`，
  光圈取 `0xD216`、快门取 `0xD20D/0xD229`、对焦模式取 `0xD007`。
- 无线：**自写** `SonyPtpIpClient.kt`（裸 Socket，未引入任何第三方 SDK）。协议事实取自
  `lehotanhiep/Sony-Multiple-Monitor-App`，该仓库**无 LICENSE 文件**，因此**零代码复用**，
  只取端口 15740、包类型、Init/InitEvent 握手时序与操作码（另有 libgphoto2 侧印证）。
  容器层复用既有 `PtpIpWire`，未修改它。
- `0x9209` 属性快照的 FormFlag 位置两家说法冲突，无真机不选边：**两种布局各解一遍，取自洽者**，
  都不自洽则返回空表并在日志标 `none`——宁可显示「未读到」，不重演 r41 的错位值。
- 界面：新增 S 档底部四页（连拍导出 / 取景拍摄 / 相机图库 / 设置），与 N 档逐处对齐
  （复用同一组 internal 版式件、取景开关右下角 42dp、计数行只有数字上主题绿、
  图库懒加载、连拍导出页无「最近几条」、界面不出现厂商名）。
  首页「连接 S 相机」由「正在开发」改为可点。
- 机型口径：a6700 / ZV-E10 / A7C2 一律**机身自报门禁**，不写机型 if 表。
- 合规：NOTICE.md 增 MIT 小节（含修改清单）与「无许可证仓库仅作协议事实来源」说明；
  COMPLIANCE.md 同步两条；libgphoto2 仅作事实参考，未复制/翻译/链接其 LGPL 代码。
- 验证：PLJ110 装机通过，四页渲染与首页菜单实测通过；**索尼真机尚未接过**，
  ARW 原片句柄、快门/光圈序号映射、快照布局选择均待真机复核（详见台账 R59 未决项）。
- 版本：`versionCode` 1007 → **1008**，`versionName` 1.3.2 → **1.3.3**；签名沿用同一把密钥。

### r60 日期后背「液晶数字」改真七段自绘 + 默认关闭

- 现象（用户两张同图对比）：同一张片，开片边时日期是七段液晶，不开片边时退化成普通等宽数字。
- 根因：分流规则本身——开片边（且非全景画幅）时日期整条交给引擎印，无片边 / 全景画幅由 App 的
  `DateImprintPaint` 按像素印；而它把 `style=="lcd"` 只做成了 `Typeface.MONOSPACE + BOLD`，
  根本没有段码逻辑（同文件里 `dots` 反倒是自绘的）。所以不是字体没加载，是两套实现本来就不一样。
- 修法：在 App 侧补一套七段自绘，**不动引擎**（本版仍未修改引擎 C++/Vulkan 源码）。
  段位按标准 `gfedcba`；每段两端 45° 斜切、段间留缝；`'` 撇号 / `.` / `/` 走专用斜条；
  段码拼不出的字符退回等宽，保证「打印拍摄参数」那一行仍可读；
  辉光只在 `size >= 26px` 时才加，小字号加 blur 会把段缝填死。
- 中途两个真错（装机截图才暴露）：
  1. 段长扣了 `bevel + gap` 两次，水平段只剩约 0.15 个字高，预览里每个数字糊成一堆菱形点，看着像点阵；
  2. 左列 bit4 / bit5 与段码表约定接反，`2` 画成了带左上竖的字形。
  → 改成按七个段中心采样、把点亮位读回来与段码表逐位比对（0-9 全对）再装机。
- 默认值：日期后背默认关闭——`EditorParams` 的字段默认值与 sidecar 缺字段时的兜底一并改 `false`；
  已存照片的 sidecar 里显式写了 `true` 的仍然生效，不改写用户已存的编辑。
  副产物：日期后背开着会绕过渲染缓存（`ExportRenderCache`），默认关之后这条绕行少一截。
- 文档：`HelpText` 9.1 补「这颗开关默认关闭」，9.2 补「开片边引擎印、无片边 App 印，两边同一套七段字形」。
- 顺带修编译门禁：`SonyPtpIpClient.request` 返回 internal 的 `PtpIpWire.Result` 却是 public，
  `compileReleaseKotlin` 拒绝；改 `internal`，同模块调用不受影响。
- 验证：PLJ110 覆盖安装 1.3.4/1009，无片边路径实测已是七段液晶（装机截图存档）；
  加片边路径本轮未改，仍由引擎印。
- 未决：`dots`（点阵）与 `data`（拍摄数据）两种样式同样存在「引擎一套、App 一套」的分叉，
  本轮只按用户点名的液晶处理，另两种要不要一并对齐待定。
- 版本：`versionCode` 1008 → **1009**，`versionName` 1.3.3 → **1.3.4**；签名同一把密钥。

### r62（2026-12-04）首页宫格改三列 + 勾选态返回先取消选择

- 首页瀑布流列数 **2 → 3**（`HomeScreen.kt` 里 `HomeLibraryWaterfall` 的 `StaggeredGridCells.Fixed(3)`）。
  每格仍是 `fillMaxWidth() + aspectRatio(原片比例，夹在 0.45~2.4)`，宽度自动等分；没有改间距
  （横竖都还是 6dp）与内边距（上 2dp、下 74dp 给悬浮按钮让位），也没动错落逻辑。
- 清晰度顺带核过：1080 宽的机器上单格从约 531 物理像素降到约 350，仍小于效果图缓存的长边目标
  512（`EffectThumbnailStore`），所以三列不会变糊，缓存也无需重建。
- 勾选态返回：首页新增一个 `BackHandler`——长按宫格进入勾选后，**返回键与手势返回先清空勾选**，
  与点悬浮那行「已选 N 张，点击取消」走同一个出口（`picked = emptySet()`），不再直接退到桌面。
  三种情况明确让位、不抢返回：左右抽屉面板开着（该先收面板，由 `HomeShell` 处理）、参数说明覆盖层
  开着、智能配方与配方两张 `ModalBottomSheet` 开着（弹层自己管返回）。
- 文案同步四处「两列 → 三列」：`HomeScreen.kt` 头部版式注释与 `HomeLibraryWaterfall` 注释、
  `SettingsScreen.kt` 首页显示那节说明（并补一句返回可取消勾选）、`UiPrefs.kt` 的字段注释。
- 版本：`versionCode` 1009 → **1011**，`versionName` 1.3.4 → **1.3.5**。1010 不占——正式线 1.2.1
  已经用掉 1010，两条线共用这一个只增不减的计数器，测试线直接跳 1011。
- 验证：`com.spektralabcam.revamp` 1011 / 1.3.5 已覆盖装机（PLJ110，Android 17，`firstInstallTime` 保持 12-02，属升级非重装）。
  三列由界面节点几何实测：格宽一律 320 物理像素、左边缘只有 42 / 380 / 718 三个值、列间缝 18px（6dp），
  单屏可见 18 格且高度错落；效果图缓存长边 512 仍大于格宽，缩略图未变糊。
  「勾选态按返回先取消选择」由用户在机上手动实测确认可用（返回键与手势返回同一回调）。

### r63（2026-12-04）首页显示改成三档可选 + 参数说明页接管返回

- 首页宫格列数从写死改成可选项，按你列的三档进设置：**设置 → 首页 → 首页显示**
  一个下拉里三选一：「预览框 · 当前照片」「宫格 · 图库照片 2 列」「宫格 · 图库照片 3 列」。
  两列代码路径完整保留，随时可切回。
- `UiPrefs.homeViewMode` 取值由 `preview / grid` 扩成 `preview / grid2 / grid3`，列数不再是独立偏好，
  而是从显示方式派生（`homeGridColumns` 只读：`grid2` 出 2，其余出 3），避免两个开关互相矛盾。
  老存档里只有一个 `"grid"` 的，读进来一律归一成 `grid3`，等于维持 r62 的三列现状，不会升级后突然变两列。
- `HomeLibraryWaterfall` 的 `StaggeredGridCells.Fixed(3)` → `Fixed(UiPrefs.homeGridColumns)`；
  格宽、错落比例、6dp 间距、上下内边距全未动，两列三列共用同一套几何。
- 顺带更正 r62 里的像素口径：宫格区左右各有 42 物理像素内缩，净宽 996，所以**两列单格 489、三列单格 320**
  （r62 写的「531 降到 350」是按 1080 全宽估的，没算这 84 像素）；效果图长边 512 因此两列下仍略大于显示尺寸、三列下富余更多。
- 参数说明覆盖层接住返回：首页那个 `BackHandler` 的 `enabled` 放宽成 `(picked.isNotEmpty() || helpVisible)`，
  回调里排优先级——**先关参数说明页，再清勾选**。这条补的是 r62 台账里记下的那个旧缺陷
  （说明页开着时没有任何 `BackHandler` 接管，`HomeShell` 只管抽屉、`TheiaRoot` 只管非首页，
  所以那时候一按返回直接退出 App；编辑页早把 `paramHelpVisible` 算进 `enabled`，首页漏了）。
- 文案同步：设置页首页那节说明重写（含列数差异与返回行为），`UiPrefs` 字段注释、`HomeScreen` 头部版式注释、
  `HomeLibraryWaterfall` 注释里所有「三列」表述改成「两列 / 三列可选」。
- 验证（1.3.6 / 1012 覆盖装机后在 PLJ110 上逐档实测，全程前台均为 `com.spektralabcam.revamp`）：
  三列基线——格宽一律 320 物理像素、左边缘 42 / 380 / 718、一屏 18～21 格；
  切两列——格宽 489、左边缘 42 / 549、右边缘 531 / 1038、列缝 18px（6dp），一屏 7 格；
  两列下 `am force-stop` 再冷启动仍是两列（偏好已持久化）；升级前那条 `"grid"` 老值冷启动落成三列。
  返回链——长按进勾选（「已选1张，点击取消」）→ 开参数说明 → 第一次返回只关说明页、勾选保留 →
  第二次返回清空勾选并停在首页宫格；单独开说明页按返回同样回到首页。
- 未做（等你定）：抽屉「图库」那页（能就地打星标 / 色标的 `SavedPhotosScreen`）本轮未动，
  它本来是一行一张的列表不是宫格；效果图缩略图仍存 `cacheDir`、删除照片时仍不清对应缩略图文件，
  方案与结论写在台账 R63。
- 版本：`versionCode` 1011 → **1012**，`versionName` 1.3.5 → **1.3.6**；签名同一把密钥
  （`a11fc44c…3cc34b`）。1010 仍是正式线 1.2.1 占用，下一版正式线应取 1013。

### r64（2026-12-04）缩略图防丢+跟删+定住不动、图库宫格、拖动连选、排列方式

- 缩略图仓搬家（防丢）：`EffectThumbnailStore` 目录由 `cacheDir/effect-thumbs-512-v1` 改为
  **`noBackupFilesDir/effect-thumbs-512-v1`**（系统清缓存、"清除数据"之外的自动回收都碰不到它）。
  第一次访问时把老目录里已有文件逐个 `renameTo` 进新目录（改名失败退化成复制再删），空壳目录删掉，
  只跑一次并在日志打 `搬家完成 → noBackupFilesDir/effect-thumbs-512-v1`。
- 小图"渲染出来就定住"，不再一格格刷：同一目录同一命名规则多加一类**原图底** `$assetId-orig.webp`，
  没进过编辑页的照片从导入起就先生成一张原图基准小图并定死在盘上；读取顺序
  **效果图(当前修订) → 效果图(最新) → 原图底 → 现场解原片并回写原图底**。
  编辑渲染出新图才整张替换，不再为省空间反复重渲：总量上限 64MB → **512MB**（只当保险丝）、
  内存缓存 16 → 40 张、并发 2 → 4 路，另加后台补齐队列 `LibraryThumbJob`（一次一张、间隔 200ms，
  同一需求进程内只试一次），图库页与首页宫格共用。
- 跟删：照片从库里移除（三条路——库内移除、相册真删收尾、查无此片清理——最终都收敛在
  `EditStore.hidePhotosByUri()` 一处），隐藏成功后逐张 `EffectThumbnailStore.removeAsset()` 清掉
  该 assetId 的所有小图文件，日志打 `跟删清图 <id> 共 N 个小图文件`；队列跑空时再补一次
  `pruneOrphans(keep = 全部在库 assetId)` 兜底清孤儿。可见副作用写进注释：移除即隐藏，
  重新导入会解隐藏，那时小图已被清，会先退回原图显示，直到重新编辑渲染。
- 图库页（`SavedPhotosScreen`）新增**三列宫格切换**：顶栏一个图标按钮（无障碍名
  "切换成三列宫格" / "切换成列表显示"），**默认列表显示**，选中的形态持久化在
  `UiPrefs.gallery_view_mode`（`list` / `grid3`）。宫格态格子里**只有画面**——不放星级/色标、
  不放就地整理条、不放文字；单击进工作台、长按进勾选、底栏与列表态完全同一个
  `PhotoSelectionBar`，切换只改图片显示区域，列表态的打星打色照旧。
  宫格几何与首页对齐：左右各内缩 21dp、列缝 6dp，1080 宽机器上单格净宽同样 **320 物理像素**。
- **按住拖动连着勾选**（`DragMultiSelect.kt`）：条目把自己的窗口矩形登记进 `DragSelectState`，
  外层容器在 `PointerEventPass.Initial` 上先于子节点看事件——按下后**原地按住超过系统长按时长**
  才开始扫选，进入扫选那一帧不消费（让条目自己的长按把第一张正常选上），此后每个事件全部消费
  （所以列表不会被顺带滚走、子节点也拿不到未消费指针）；`onEnter` 语义是"只加不减"。
  图库列表、图库宫格、首页宫格三处都接上了，首页拖选时顶部浮一条"拖动中：经过的照片会被选"。
- **排列方式**：筛选条左侧新增一个下拉按钮，短标「默认 / 日期↑ / 日期↓」，三档菜单写全
  「按导入先后与编辑先后」「按日期排列 · 早到晚」「按日期排列 · 晚到早」，选中档持久化在
  `UiPrefs.library_sort`。默认档排序语句与历史完全一致（`e.updated_at DESC`）；日期档按
  `COALESCE(captured_at, updated_at)` 排，并在列表与宫格里**每天前插一条跨整行的日期分隔标注**
  （读不到拍摄日期的那组标"按入库日期"）。排列方式不算筛选，不进"清除筛选"的判定，
  "清除筛选"与首页宫格的重置都改成保住用户当前那一档排序。
- 拍摄日期落库：schema **v6**，`ALTER TABLE assets ADD COLUMN captured_at INTEGER` + `asset_captured` 索引，
  回填优先读 EXIF `DateTimeOriginal`，读不到再查 MediaStore `DATE_TAKEN`，都没有就留 NULL；
  只在值真变时写。星标/色标走 `photo_marks.revision`，不会触发小图重建。
- 版本：`versionCode` 1012 → **1013**，`versionName` 1.3.6 → **1.3.7**；签名仍是同一把密钥
  （`a11fc44c…3cc34b`）。测试线用掉 1013，下一版正式线取 1014。
- 验证（1.3.7 / 1013 覆盖装机，PLJ110 / Android 17，全程前台均为 `com.spektralabcam.revamp`）：
  冷启动 `logcat` 连续打 `put <id>-orig …B src=512x342` 与 `原图底落盘 <id>`，约 400ms 一张，
  补齐后再杀进程冷启动，图库列表页 5 秒截屏已是三行缩略图全部成形（含带片边的效果图），
  没有图一那种灰占位；`SpekEffect` 一次都没再重渲既有小图。
  宫格切换实测：顶栏按钮无障碍名在两态间正确互变，宫格态节点树里"星级"命中 0 个、列表态 5 个，
  两态共用底栏；宫格态长按进勾选后顶栏按钮隐藏、底栏出"全选/移除/相册删除/加入相册/观片台"。
  拖动连选实测：图库宫格"按住 800ms 再横穿两行"勾中 3 张（绿勾+绿描边）；首页宫格同样勾中，
  浮动提示"已选3张，点击取消"、底栏换成"上次工作台 / 加入工作台"。日志
  `SpekDrag: 按下 local=(160,272) 命中=true 格数=21 容器原点=(42,288)` → `进入扫选`。
  排列方式实测：三档菜单逐项文案与节点坐标齐备，切"日期↓"后按钮短标变「日期↓」、
  宫格与列表都出现跨整行的「11月29日」分隔，切回「默认」分隔条消失、排序回到 31 张原顺序。
- 未做 / 遗留：跟删那条只做代码与日志收口，**没有真机走过"移除一张→看日志→重导入"闭环**
  （要走就得动你库里的照片，等你点名哪张）；`pruneOrphans` 这次实机删了 0 个文件（没有孤儿），
  所以"回收"只在日志层面备好；宫格态没有"⋮"菜单，移除/版本/整理/校验原片/重链原片五项
  在宫格下无入口（要不要补长按菜单等你定）；androidTest 源集仍有 30 处编译错，
  集中在本轮未触碰的 9 个审计文件，属 r63 之前就存在的旧账。

### r65（2026-12-04）切日期闪退根因、日期栏折叠+张数+整日全选、列表行高、宫格空态导入、androidTest 清零

- **切日期排序偶发闪退（根因定位）**：`logcat -b crash` 抓到 4 次同一句
  `java.lang.IllegalArgumentException: Key "day-7月17日-true" was already used`，栈顶
  `LazyStaggeredGridMeasureKt.measureStaggeredGrid` → `LayoutNodeSubcompositionsState.subcompose`。
  r64 宫格日期分隔条的 Lazy key 用的是「显示标签 + byCapture」，同一天一旦被劈成不连续的两段
  （拍摄日期后台回填、分页追加后顺序与标签不再一致）就会撞 key 直接崩，这就是"偶发"的来源。
  两层修：① key 换成当天零点毫秒（`libraryRowKey()`），不再依赖显示文案；
  ② `libraryRows()` 从"路过一天插一条"改成先用 `linkedMapOf` 按天并段，一天只出一段，
  从源头杜绝重复 key，顺带把 O(n²) 的当日计数省掉。
- **日期栏（图库列表 / 图库宫格 / 首页宫格三处共用新封装 `LibraryDayLine()`）**：
  日期右侧加该日张数「N 张」；浏览态最右是 34dp 折叠按钮（ExpandLess/ExpandMore，
  无障碍名「收起 X月X日 / 展开 X月X日」）；长按多选态整条换成「已选 N/M 张」+ TextButton
  「全选本日 / 取消本日」。折叠态放 `LibraryDayCollapse`（`mutableStateMapOf`，本次运行内有效、
  不进 prefs，图库与首页分 scope）；整日勾选口径：本日已全选中就整日取消，否则只补齐未选的，
  不动别的日子（`dayPhotos()` + `selectDay()`）。
- **宫格空态「导入照片」失效**：宫格分支里 `EmptyLibrary(controller, enabled, {})` 把 onImport
  传成了空 lambda（r64 遗留项），已把 onImport 作为参数透进 `StaggeredGridBranch` 接回真实导入回调。
  首页宫格空态本来只有文案没有按钮，靠右下悬浮簇导入，不受这条影响。
- **列表每行过高**：434px（145dp）的真凶是中间那个名称列——浏览态下 92dp 缩略图 + 16dp 缝 +
  164dp 就地整理条 + 48dp「⋮」已经超过 320dp 可用宽，名称列被挤成 0 宽，照片名一字一行竖排
  把整行撑高（你截图里看不见照片名就是这个原因）。改法：浏览态该列换成 `Spacer(weight(1f))`，
  行内上下 padding 12→6dp、横向缝 16→12dp，缩略图 76→84dp 与右侧三行控件齐高，
  「原片已核对」改贴缩略图左下角小标（`GalleryThumb` 新增 `verified` 形参，复用既有
  `photos_source_verified`，没新增字符串）；多选态保留名称列（maxLines=1）与只读星色。
- **androidTest 源集 30 处编译错清零**：离线 `:app:compileDebugAndroidTestKotlin --offline` 完整复现
  同样 30 条 `e:`；`git log --oneline -1 -- <file>` 显示这 9 个文件最后一次改动都在初始导入提交
  `97d28c7`，r64 只碰过其中一行 → 结论是上游 Theia 测试没跟上本项目 API 演进的旧账，
  **与电脑卡死掉线无关**（掉线没写坏任何文件）。逐类对齐的真实 API 现状：`EditorScreen(...)` 末位
  新增必填 `settingsController`（无默认值）；`EditorTab` 已无 `Print`，剩 Adjust/Darkroom/Grade/Export/Gallery；
  `panels/PrintPanel.kt` 里 `PrintPanel` 已拆成 `EnlargerContent`/`EmulsionContent`/`OverscanContent`/
  `DateImprintContent`；二级标签为「日期」「放大机」「乳剂暗房反应」；`EditPresetStore.save` 多一个
  `note` 形参（补 `""` 共 7 处）；`TableExportSession.publish` 已 suspend（包 `runBlocking` 4 处）；
  `captureClock` 不存在，改用 `captureReadouts`/`captureDay`，断言改成「拍摄时间」含 `16:42`；
  `LaunchSplash` 整体已删（启动即进主界面），`TheiaBrandAudit` 去掉该 import 与开屏两行，
  导出名仍是 `Theia_` 前缀所以其余断言不动。修后 `BUILD SUCCESSFUL in 1m 3s`，30 处清零。
  **套件没在真机跑起来**：测试包是 debug key、装机版是 release key，`am instrument` 被系统直接
  `SecurityException: ... does not have a signature matching the target` 拒掉；要跑得把
  `testBuildType` 指到 release 或让 debug 也用同一把签名，这一步等你点头再做。
- **跟删真机闭环（按你点名的 IMG20261204103727.JPG）**：先把系统相册侧那条 MediaStore 记录
  （_id=21911）连文件一起删掉，模拟"相册里已经没了"；App 侧长按勾选 → 底栏「相册删除」→ 确认，
  日志一次打全：`SpekDelete: sel: start 选中 1 张` → `换不出标准相册 uri：content://media/external/images/media/21911`
  → `SpekEffect: 跟删清图 152a44c1-9743-4aa1-a146-cc44d9713a1b 共 1 个小图文件`
  → `sel: 失效空位 1 条，已清掉 App 记录` → `sel: 全是失效空位，收口`。杀进程重启后图库
  36 张/共 36 张，日期段只剩 7月17日(21) 与 5月25日(15)，这张不再回来 ✓。原片已用备份
  `adb push` 放回 `DCIM/Camera` 并 `content call --method scan_volume` 重扫，系统相册里它以
  新 _id=21978 复位（文件名大小写变成 `.JPG`，内容字节一致）。
  **两个要注意的点**：① 这条链只在 App 自己发起「相册删除」时收口——App 不监听相册变化，
  在系统相册里删掉照片后，App 图库不会自动少一张，得走一次「相册删除」才会清；
  ② 收口那一刻界面仍显示 37 张（列表没即时刷新），重启才对，这条列为可改进项。
- 版本：`versionCode` 1013 → **1014**，`versionName` 1.3.7 → **1.3.8**；
  APK `speklabcam-revamp-1.3.8-arm64-release-signed.apk`，53,567,754 字节，
  SHA-256 `2716F7FACA98C7FB6BAE7CFCE6BF815EB314C0BE22C9C304FE795A443F2F498F`，签名仍是同一把密钥
  （`a11fc44c…3cc34b`）。测试线用掉 1014，**下一版正式线取 1015**。
- 验证（PLJ110 / Android 17，1.3.8 覆盖装机，versionName 实测 1.3.8）：
  日期栏张数 12月4日「1 张」+ 7月17日「21 张」+ 5月25日「15 张」= 37，与实际张数一致；
  点「收起 7月17日」→ 该 21 张整段消失、按钮文案变「展开 7月17日」、5月25日 上移，
  再点还原；切档、切宫格/列表、来回滚动后折叠态仍保住。整日勾选实测：勾选态下 7月17日
  「已选 0/21 张」点「全选本日」→「已选 21/21 张」且按钮变「取消本日」，同屏 12月4日 仍是
  「已选 1/1 张」没被牵连；首页宫格同样实测（「已选 0/1 张」→「全选本日」→「已选 1/1 张」）。
  行高实测：列表首行容器 `[60,894][876,1224]` = **330px**，比改版前 434px 降 104px，
  缩略图 / 星级 / 色标 / 相册三行控件全部完整可见。
  切日期排序压力回归实测：同一进程（PID 3914）连续 **42 次切档**（默认↔日期↑↔日期↓ 循环）+
  84 次上下滚动 + 28 次列表↔宫格来回切换，**0 次异常**，`logcat -b crash` 与 dropbox 里
  再没有 `Key ... was already used`，全程 `mCurrentFocus` 都是本应用——装机前那 4 次必崩的
  同一条路径已经压不出问题。跟删闭环日志与重启后 36 张见上面那条。
- 未做 / 遗留：宫格「⋮」长按菜单（移除/版本/整理/校验原片/重链原片）与宫格只读星数+色点角标
  按你的口径都不做，宫格仍只放画面；宫格空态导入按钮改的是回调接线，真机没造得出"空库"
  （库里 37 张，删干净才能进那个态），所以只做了代码级取证；多选态的筛选条是 compact 版，
  按钮坐标与浏览态不同口径；折叠态目前是内存态（杀进程重置），要不要持久化等你定；
  跟删收口后列表即时刷新没跟上（上面第 ② 点）；r63/r64 旧账未动：`大小 0.94`、`曝光 +4.9`
  两处参数未复原，`dots`/`data` 日期印字仍是两套实现，lcd 下 ISO 画成像「150」，
  正式线 v1.2.1 仍未推送未建 Release。

### r66（2026-12-04）跟删/移除收口即时刷新、日期折叠改成不跨次保留（1.3.9 / 1015）

- 跟删即时刷新（你拍板"要即时刷新"）：`startGalleryDelete()` 的「失效空位」分支原来只写库
  （`EditStore.hidePhotosByUri`）就 `return@launch`，一次刷新都不发——这就是上一轮日志明明清了、
  界面还挂 37 张的第一层原因。现在补上「按 assetId 把空位从勾选里摘掉 + 收口刷新」，
  `finishGalleryDelete()` 里「一张都没删成」那条也一并走同一个口径。
- 第二层根因更关键：`SavedPhotosController.fetch()` 开头有 `if (selection.pending) return` 的守卫，
  而 `pending` 要等协程体的 `finally` 才落回 false——**就地调 `refresh()` 会被这道守卫直接吞掉**。
  所以新增 `refreshSoon()`（`scope.launch { refresh() }`），把这次刷新排到收口走完之后再执行。
  这条也顺带解释了 r65 里"删除成功路径"为何偶尔同样不刷。
- 折叠口径按你的拍板改：`LibraryDayCollapse` 加 `reset(scope)`，图库页（GALLERY）与首页宫格（HOME）
  各挂 `DisposableEffect(Unit) { onDispose { reset(...) } }`——离开那一屏就清空，每次打开都全铺开；
  仍然不进 prefs、也不串到另一屏。同一次浏览里列表↔宫格来回切不会把折叠抖掉。
- 浏览态列表不显示照片名：确认这就是你要的口径（只在多选态留名称列），r65 的实现维持不动；
  原来 434px 的锅确实是那列被挤成 0 宽、把照片名竖排撑高，不是高度参数写错。
- 版本：测试线 `1.3.9 / 1015`，包 `C:\dev\rel\speklabcam-revamp-1.3.9-arm64-release-signed.apk`，
  已 `install -r` 成功（`lastUpdateTime` 13:03:18）。版本号计数器两线共用，1015 被测试线用掉，
  **正式线下一版改取 1016**。
- 未真机取证：跑取证时手机前台是抖音（`com.ss.android.ugc.aweme`），没占屏幕硬来；
  「删除后张数立刻变」「收起后离开再进全铺开」两条等你让出手机再实测。

- 补充（同轮，你确认「浏览态不显示照片名就是想要的」之后）：把浏览态那行**替名字列占位的
  `Spacer(Modifier.weight(1f))` 删掉了**——行内不再有任何"留着以后显示"的占位控件，改成
  `horizontalArrangement = Arrangement.SpaceBetween` 直接撑出「缩略图靠左、星级/色标/相册靠右」，
  观感与 r65 完全一致（行高仍 330px）。多选态的照片名 + 只读星色维持显示（那是你要的口径），
  文件头「列表（默认）」那行说明也改成实际口径：浏览态不显示名字，名字走 contentDescription。
  重打包仍是 `1.3.9 / 1015`（同一版本号补一次装机），新包 SHA-256
  `0FF75C6FFEF1A916565EFB8A33C94BF5E1CCAF9F52289A0E4E5D37720329EC04`。

## 2026-12-05 追加（已发布 · 随 `1.3.9` / versionCode 1016，tag `v1.3.9`）

MINOR 版：把测试线 r56–r66 的成果整体折回正式身份（`com.spektralabcam.android`），
主线首次带上**佳能 C 档联机**与**索尼 S 档联机**，同时落地图库三列宫格 / 拖动连选 / 排列三档、
日期栏折叠与整日全选、缩略图防丢与跟删收口即时刷新。**未改影像算法、未改配方文件与侧车格式**；
引擎 C++/Vulkan 一行没动，仍是上游官方预编译产物。逐轮过程见 `docs/camera-link-tether-log.md`。

### 1. 相机联机：从一家扩到三家

- 佳能（C 档）：移植 open-eos-control（Apache-2.0）的七个 USB/PTP 协议文件，自写编排层与显示表；
  USB 有线按机身自报能力渲染，无线走 CCAPI（手写短连接 HTTP/1.1，CCAPI 的写入要用 PATCH，
  `HttpURLConnection` 不支持）。遥控快门、半按、Bulb、AF-ON、镜头微调、取景、点对焦、
  卡内文件取回与删除。
- 索尼（S 档）：USB（PTP）与无线（PTP-IP）双通道，取景、遥控快门与回传；**JPEG 是保证项，
  ARW 走探测并如实记日志，未宣称已支持**。
- 三家共用 `TetherService` 前台判活，新增 `POST_NOTIFICATIONS`（联机保活那条通知）。

### 2. 图库与首页

- 三列宫格与列表双视图共用 `libraryRows` + `PhotoSelectionBar`；宫格只放画面（单击进工作台、
  长按进勾选、按住拖动连选），打星打色标回列表；单格 320 物理像素与首页同口径。
- 日期分隔可折叠、带张数、整日全选；排列三档持久化；折叠不跨次保留，离开再进全铺开。
- 缩略图小图仓落到 `noBackupFilesDir/effect-thumbs-512-v1`，落盘即定住不重渲（保险丝 512 MB /
  内存 40 张 / 并发 4），跟删唯一收口到 `EditStore.hidePhotosByUri → removeAsset`。

### 3. 本轮发布前自检改掉的两处真错

- 索尼 USB 首次连接：授权广播注册缺 `RECEIVER_NOT_EXPORTED`，targetSdk 36 在 Android 14+
  抛 `SecurityException` 又被 `runCatching` 吞掉，用户点了「允许」App 永远收不到回调。
  现与佳能/尼康写法对齐（`ContextCompat.registerReceiver` + `PendingIntent.setPackage`）。
- Android 13+ 缺 `POST_NOTIFICATIONS`：联机保活的通知不显示、状态不可见。已在清单声明，
  并在进入联机页时申请一次（拒绝不拦功能）。

### 4. 已知边界（如实记录）

- Adobe/Lightroom 转档的尼康 DNG，编辑器预览四边可能出现彩色肋条/竖线（RAW 解码与镜头校正的
  边界处理），诊断进行中，**本版未修**。
- 索尼只保证 JPEG；佳能/索尼联机仅在有限机型上真机验证；CCAPI 与 PTP-IP 的断连恢复仍在打磨。
- 仅在真机上验证过的路径：宫格多选、跟删收口刷新、日期折叠；仪器化测试覆盖有限。

### 发布记录（2026-12-05）

- 推送：`main` `be7b03d..39074e0`（含合并提交 `893fb39` 与发布说明 `39074e0`），标签 `v1.3.9` 指在构建提交 `893fb39` 上
  （文档追加不进 tag，与 1.2.0 / 1.2.1 同一口径）。
- Release：`id 470125052`，<https://github.com/lzfon/SpeklabCam/releases/tag/v1.3.9>，`releases/latest` 已指向本版。
- 附件三项，上传后服务端 digest 与本地逐字节一致：
  - `speklabcam-1.3.9-arm64-release-signed.apk` 53,583,755 B，SHA-256 `012AACF2D0A09748ECBD582B4FFEC4A1345D6BAAA21B06455AA775490768255D`
  - `speklabcam-recipes.json` 31,580 B，SHA-256 `891A7DE4B5AD9E4DE590BFDA9917EFD9EBDAF3B30F99F210D7D585AB4B198151`（与 1.2.0 / 1.2.1 同一份）
  - `speklabcam-recipes-guide-zh.md` 19,323 B，SHA-256 `B9FC8ED18CFCD5BF2E3DC4D3D3960B12E18C298A33828596C54BC3C203E1970E`
- 自检结论：`clean assembleRelease` / `assembleDebugAndroidTest` 均通过，`lintVitalRelease` 无致命项；
  证书 SHA-256 仍为 `a11fc44c…3cc34b`，老用户覆盖升级；本仓无 JVM 单元测试，验证仍以真机为准。
- 尚未做：VirusTotal 复检；从测试线 `com.spektralabcam.revamp` 切到正式包的数据迁移（两包并存，不自动迁移）。
## 2026-12-06 追加（未发布 · 1.4.1 / versionCode 1018，已编译 + 已装机 PLJ110）

**基线重置**：上一轮 1.4.0（versionCode 1017，提交 2d18c12 + 7d9d4f3）按你的要求整体作废，
main 退回 1.3.9 的存档快照（15083ef），改动在快照之上重做为单个提交 d6fa5f2；
作废的两个提交保留在分支 `snap/r69-1017` 上，随时可回看，不再参与发布线。
版本号从 1016 直接跳到 1018（1017 已被那个包占过，按「只加 1、永不复用」的规矩不再回用）。

### 尼康 USB 联机：与无线功能对等

- 旧的 `UsbPtpClient`（只能取景 + 快门）删除，换成新引擎 `data/tether/nikon/NikonUsbTether.kt`，
  复用本仓通用 PTP 栈（`ptp/PtpProtocol.kt` + `ptp/AndroidUsbPtpTransport.kt`，佳能/索尼同一套）。
  USB 档现在与无线一样：读写拍摄参数（0x1014/0x1015/0x1016）、读相机图库
  （0x1004→0x1007→0x1008→0x100A/0x1009）、按快门（0x9207）、取景（0x9201/0x9203/0x9202）、
  触摸对焦（0x9206）、新照片自动回传。
- 新照片识别用**对象句柄差集**看门狗，不依赖 PTP 中断事件（尼康部分机身不发 ObjectAdded，
  中断端点还会跟取景抢链路）；连上时先记机身基线，之后多出来的句柄才算新片。
- 读卡补了关联对象（0x3001 目录）递归下钻，最多三层——机身只把 DCIM 回成一个文件夹时，
  不递归就一张都读不出来。

### 本轮六类真机问题

1. **点连接一直「连接中」，要点第三下才连上**：根因是旧 connectDevice 开头先 disconnect，
   释放动作被异步扔进另一个协程掐死刚建立的新会话；界面那侧「连接中」是局部
   `rememberSaveable`，永不回退。现在 `NikonTether` 出 `connecting` 状态流 + 20 秒看门狗，
   界面只订阅它；`usbOpening` 防重入。
2. **首次授权要点第二次**：ColorOS 上 USB 授权广播可能不回调，补 400ms 轮询
   `UsbManager.hasPermission`（最多 20 秒）兜底，点一次允许就自己连上。
3. **断开再连参数全「—」、必须重启相机**：`PtpSession` 会话号永远是 1，且 disconnect 把
   CloseSession 异步后置——新会话先开、旧会话的关闭后到把它关掉，机身侧留死会话。
   现在会话号进程内递增、复用前先对旧号补发 CloseSession、失败的尝试自己归还已 claim 的
   USB 接口、openUsb 开头先 join 上一轮收尾（最多 8 秒）。
4. **快门报 0xffffffff**：那不是机身码，是 `Integer.toHexString(-1)`（会话没开成或抛的不是
   PTP 响应异常）。命令现在返回 `CommandOutcome(ok, code, detail)`，报错带真实原因；
   取快门先把帧流停稳再发 0x9207（取景在跑时抢同一条 bulk 管线常回 0x2019 并留响应相），发完接回取景。
5. **关掉取景后图库读不出、断开连不回**：`stopLiveView` 从别的协程往帧流中间插 0x9202，
   帧协程被取消时停在「数据相已读、响应相未读」，滞留容器让之后每条命令都报错且永不自愈。
   现在取景起停只由一支常驻协程按意图位 `liveWanted` 执行；管线错只标一次污染并在下一条命令前
   换号重开会话自愈；`PtpTransport` 加默认方法 `drainUntilResponse()`（SPEKLAB-PATCH）把滞留容器读干净。
6. **自动取回没进照片图库**：图库那条行是自动修图落库（`ensureSmartParams`→`EditStore.saveIfAbsent`）
   时才建的，而 `queueSmartDevelop` 每次导入都 cancel 上一张，连拍时一张都跑不完。
   现在队列改累加（`smartPending`），不再互相取消；`importPhotos` 返回 Boolean，
   TheiaRoot 只有真启动了才 `consumeImport`（空闲等待放宽到 20 秒）；导入后强制 `savedPhotos.refresh()`。
   落盘仍然进 MediaStore 自定义桶，所以「工作台 + 照片图库 + 系统相册自定义路径」三处都有。

### 口径修正（与上一版的差别）

- **取景默认关闭**：连上不再自动开取景，要看画面自己到「控制与取景」页点开。
- **连拍排队只在取景打开时生效**（按设置页开关处说明执行，上一版擅自放宽了，这次改回来）：
  取景关着 → 拍摄的照片照常自动取回；取景开着 → 只记在机身，攒够后一键「回传本组」。
  「回传本组」按钮条件恢复为 `hold && liveActive && held > 0`，副标题同步。
- **相机图库页去掉「新→旧」那个按钮**，换成与首页一致的「排列」三档菜单
  （按导入顺序 / 日期 旧→新 / 日期 新→旧，独立存档键 `camera_gallery_sort`，默认日期新→旧）；
  按日期排序时插日期分隔条——日期栏右侧折叠按钮 + 当天张数，长按多选态同一位置变「全选本日 /
  取消本日」，折叠位离开页面即清空，全部复用首页那套 `LibraryDayDivider` / `LibraryDayCollapse`。
  尼康不回日期（`GetObjectInfo` 返回 0）的文件不插假日期，单独收到最后一段「机身未报日期」按机身顺序排。

### 取证

- `note()` 同步镜像到 logcat（TAG `SpekLabTether`）：`adb logcat -s SpekLabTether` 现场可抓。

### 已知边界

- 图库行仍由自动修图（或手动保存）创建：关掉「自动修图」时，回传照片进工作台与系统相册，
  照片图库里还是没有。要不要放宽成导入即建图库行，等你拍板。
- USB 侧 bulkTransfer 超时 10 秒不可中断，极端卡死时自愈要等这一发超时走完。
## 2026-12-06 追加（未发布 · 1.4.2 / versionCode 1019，编译通过；装机待发）

1.4.1 真机三条反馈的定位与修法：

1. **快门仍报错，但报错文字换成 `Value -1 does not fit in an unsigned 32-bit field.`**：
   这条异常来自本仓 PTP 打包处的 `putU32` require（`ptp/PtpProtocol.kt`），命令根本没到机身——
   尼康 0x9207 的「按下并释放」参数原话是有符号 -1，而 PTP 参数域一律按无符号 32 位编码。
   改成补码等价写法 `AF_RELEASE_ALL = 0xFFFF_FFFFL` 发出。**上一条 0xffffffff 与此条同源**：
   前一版是命令没发出去被记成 -1 再 hex 出来，这一版已经把原因如实报出来了。
2. **四个参数闪一下又变「—」**：第一轮 0x1014 描述拿到的是机身自己列出的档位值（认得出档名），
   2.5 秒后那轮 0x1015 报回一个**不在它自己档位表里**的数，界面查不到档名就刷成「—」。
   现在 `pollOnce` 先过 `showsFineAt`（枚举位必须落在 options 里、范围位落在 min..max、
   两者都没有的只认非零），不合格的原始值不覆盖上一次的好值，并在日志里点名是哪一位。
3. **相机图库一读取就闪退**：读卡新加的关联目录（0x3001）递归与根目录句柄可能报同一个对象，
   界面按 handle 当 LazyColumn 的 key，撞 key 就是 `Key ... was already used` 直接崩。
   引擎侧（`emitted`）与界面侧（`cameraRows` 入口 `seenHandles`）各加一道按句柄去重。
4. 顺带：轮询连续三轮问不出值而链路还在（多半是刚自愈重开过会话）就把参数描述整块重读一次，
   自愈后面板会自己回来，不用重连。

装机：本轮手机无线调试端点已掉线（`adb devices` 为空），没有直推；包体
`C:\dev\rel\speklabcam-1.4.2-arm64-release-signed.apk`，
SHA-256 `FDD574C9C055CD2BB8D777E5F571205A2DB773135137B71E34FF4C48FF0DD381`，
签名与前几版同一把钥匙（证书 SHA-256 `a11fc44c…c34b`），可直接覆盖 1018。
## 2026-12-06 追加（未发布 · 1.4.3 / versionCode 1020，编译通过；装机待发）

两个等你拍板的口径按你的答复落地：

1. **联机回传的照片当场进「照片图库」**（同时照旧在后台进工作台）：
   原来那一行只在自动修图分析落库（`EditStore.saveIfAbsent`）时才建，所以关掉自动修图、
   或分析被打断，照片图库里就一直缺这几张。新增 `EditorViewModel.ensureTetherLibraryRows(uris)`，
   由 `TheiaRoot` 在联机导入成功后调用——**自动修图开着时不抢跑**（提前写默认值会让
   `ensureSmartParams` 把已存在记录当成结果直接返回，建议参数反倒套不上去），
   只在自动修图关闭时补一条默认记录并 `savedPhotos.refresh()`。
2. **机身不回日期的那批按 IMG_ 序号推日期**：相机图库页分组时，
   `dateModified == 0` 的文件取「文件名尾部序号最邻近的那张有日期文件」的日期顶上
   （`cameraSeq` + `inferDayBySequence`）；同一次拍摄的 JPG/NEF 序号相同，自然并进同一天；
   距离相等取更晚的那天（连拍里没日期的那张通常是后写入的）。
   整卡一张有日期的都没有时不猜，退回「机身未报日期」那一段。

装机：本轮手机无线调试端点仍然掉线（`adb devices` 空），未直推。包体
`C:\dev\rel\speklabcam-1.4.3-arm64-release-signed.apk`，
SHA-256 `3659539F96EAAFE13854D06391A9BF2838E6B97704010C51847C8F580D69C9CC`，
签名与前几版同一把钥匙（`a11fc44c…c34b`），可直接覆盖 1018 / 1019。

## 1.4.4 / 1021（r73，2026-12-06）USB 触摸对焦不再断线 + 参数四格补读 + 相机图库顶栏改造与拖选 + 逐张导入

用户据 9 张真机截图提的九条里，本轮落地 ①②③④⑤⑥⑦⑨，⑧（照片图库同名重复条目）留下一轮单独动数据层。

- **触摸对焦不再把整条 USB 打挂（①②⑥⑦）**：现场链路是 0x9206 回 `0x2006`（参数不支持）→ 管线错位 → 自愈重开撞上 `0x201e SessionAlreadyOpen` → 自愈失败 → 全线断开，只能重启相机。现在三层一起收：
  1. `call()` 读到错相容器时，先用 `drainUntilResponse()` 把多出来的包吃掉，吃干净就不算污染，不重开会话；
  2. `touchFocus()` 改成取景先让路（与快门同口径），再按无线侧那套候选写法依次试：0x9205 像素 → 0x9206 像素 → 0x9205 千分比 → 0x9206 千分比，命中再补一发 0x90C1 AF 驱动；机身回 0x2002/0x2005/0x2006 只算「这种写法不对」，换下一种，绝不升级成链路故障；
  3. `OpenSession` 被拒 `0x201e` 时先 `sweepStaleSessions()`：把旧会话号、进程内整段序号、历史版本用过的 1 逐个补发 CloseSession 再重开，不再直接判死。
- **参数四格不再整场是横线（⑤）**：根因不是读不到，而是 `refreshProps()` 一失败也把 `propsLoaded` 钉成 true，之后所有「补读一次描述」都被 `if (propsLoaded && !force)` 挡回去，而轮询只问当前值、面板没有档位表它压根不开口。现在空读不置位、`pollOnce` 见面板空着按节流（每 3 支轮询）强制重读整块描述、进页面时面板为空也直接 `force=true`。
- **相机图库顶栏（③④）**：撤掉同一行的「相机存储卡」标题；排列按钮文案改成「按日期排列↑」（新在上，就是原来的「日期 新→旧」）/「按日期排列↓」（旧在上）/「按导入顺序」；「取消全选」改成「取消」；顶栏给 `spacedBy(2.dp)` 且每个文案锁 `maxLines=1 / softWrap=false`，按钮再不会被挤成一列竖字。
- **相机图库拖动连续选择（③④）**：接首页同一套 `DragMultiSelect` 机械式（按住够 `longPressTimeout` 之后才动才进扫选、提前移动整轮交回子节点），扫过哪一行勾上哪一行。
- **回传/连拍导入改逐张（⑨）**：联机回传与系统相机连拍都不再一批齐进暗房 —— 每张先等 MediaStore 里 size 连续两次一致（最多 12 秒）再导入，导入被忙挡住就原地等下一轮（最多 20 秒），办完一张才碰下一张；暗房侧 `RAW open:` 类失败不再弹「出错了」，改成轻提示 + 1.5 秒后自动重解，同一张最多 8 轮，实在解不开才给原来的提示。

## 1.4.5 / 1022（r74，2026-12-06）首连参数立刻出值 + 按曝光模式锁死机身自定的格子 + 触摸对焦不再一点就掉线 + 相机存储卡标题复位 + RAW 静默等待

用户据 6 张真机截图（21:44~21:54）提的 5 条全部落地。

- **刚连上参数四格是横线，切页面回来才有值**：根因是 `NikonTether.refreshProps()` 开头那句 `if (!connected.value) return` —— `connected` 是无线侧那条 StateFlow，USB 连接尾部紧接着调用时主线程还没把它派发成 true，这一读被白白挡掉；切页面回来靠 `LaunchedEffect(currentTab, connected)` 才补读成功。现在门禁只看引擎自己的 `linkUsable`（真无线那条另有 `client.isConnected` 把关），USB 一连上四格当场出值。
- **按曝光模式锁格**（用户判词：「我是光圈优先，是不能调整快门速度的，但快门没有锁定可以手动设置，这个逻辑不通导致崩溃掉线了。让应用识别拍摄模式，不能手动设置时就锁死，根据相机自己的参数确定。」）：`cellLockedByMode()` 按 0x500E 曝光模式判定 —— A 档锁快门、S 档锁光圈、P/AUTO（含场景与 U 档）两格都锁，M 档全放开。被锁的格子在「连拍导出」和「取景拍摄」两页都灰显、右侧标「机身」二字、点击只出提示不再下发；数据层 `writeProp` 同步拦一道，就算 UI 漏了也不会再往机身写它不认的值（现场日志 `USB 参数写入被拒：0x500d = 400` → 管线错位 → 自愈撞 0x201e → 断开，这条链从源头掐断）。
- **触摸对焦不再一点就掉线**：现场是第 1 种写法 `0x9205 像素 354,251` 回 `0xa00b` 就 break，四种写法只试了一种，接着管线残留包 → 自愈 → 0x201e → 断开。本轮三处收口：取景没开着直接短路返回（机身只在取景中认这条命令）；候选码过滤只把「压根没回包」当终止条件，0xa00b 这类叫不出名字的拒绝改判「这种写法不对，试下一种」；四种全不认只在日志写一行「这条链路照常可用」，不再牵连其它功能。
- **0x201e 的真解法**：PTP 机身在 SessionAlreadyOpen 响应的 Param[0] 里回传的是它手里那个**已存在的会话号**，而 `PtpResponseException` 只有码、不带参数，所以永远猜不到号。现在正式 OpenSession 之前先用 transport 手工探一发（自己带交易号发 OpenSession、自己收容器），探到 0x201e 就照它给的号补 CloseSession 再开；探到 OK 说明会话干净，把自己刚开的关掉让 `PtpSession.initialize()` 正式开。原来的 `sweepStaleSessions` 猜号降级成兜底。
- **相机图库顶栏**：按用户新口径恢复「相机存储卡」标题，原样式原位（15sp 半粗、排在最左），排列按钮紧跟其后；三档文案与拖选保持上一轮不变。
- **RAW 没写完**：去掉所有轻提示，只静默等待重解（日志留痕），不再有任何弹窗或 toast。

## 1.4.6 / 1023（r75，2026-12-06）修 1.4.5「点连接直接连不上」：撤掉会话预探测 + USB 授权回调收口

这一版是回滚性质的修复 —— 1.4.5 引入的「正式开会话前先探一发」把首连搞死了。

- **首连卡在「正在连接相机…」不动**：r74 那个探测用的是**我们正式要用的会话号**，等于 OpenSession(id) → CloseSession(id) → 再 OpenSession(id)。Z50 面对同一个号的开→关→再开不应答，而那发收包要等满 10 秒超时、失败后还要走猜号清扫（一串号每个都可能等满超时），整条首连就挂在那里几十秒到一两分钟，日志一条都不出（现场 22:16~22:17）。现在：干净链路**不多发任何一个包**，探测只在机身真回 0x201e 之后做，并且改用远离 SESSION_SEQ 的**探针会话号**（0x7FFFFFFE），每段收发都带 3 秒硬超时，探不到就放弃；清扫不再猜一串连号。
- **点了「确定」还被记成「USB 权限被拒绝」**：授权 PendingIntent 的 requestCode 一直是 0，上一轮那次授权（哪怕回的是拒绝）会在这一轮才飘回来串台。现在每次授权都带轮次号（requestCode 递增 + FLAG_CANCEL_CURRENT，Intent 里塞 attempt），回调对不上号就只记一句「过期的授权回调，忽略」；广播不再闭包 device（重新插拔后那是过期对象），改读当前待授权设备。
- **等不到授权不再干挂着**：20 秒轮询兜底到点给明确一句「弹窗里点『允许』（可勾 always allow），再点一次连接」并把「连接中」状态放掉。
- **开会话失败必须有话**：0x201e 现场会把机身回的码原样写进日志，清完残留仍开不起来时把异常类名与消息也写进日志，不再出现「卡住但一句都没有」。

## 1.4.7 / 1024（r76，2026-12-06）参数被空描述刷掉 / A 档误锁光圈 / 锁定格配色 / 触摸对焦学到不认就停用

用户 22:38 的截图把三件事同时摊开：连上后参数**闪一下又没了**（切页面回来又出现）、光圈和快门**两格都被锁**、点对焦**四种写法都不认还断线**。逐条对到代码行：

- **参数闪一下消失**：不是上一版那个 `connected` 门禁，是 `refreshProps()` 的 USB 分支**整块替换**面板 —— 机身忙的那一轮 `GetPropDesc` 回上来的当前值是 0（压根没填），旧写法把四个格子一起刷成「—」；切页面回来触发重读才又出现。现在按格合并：新描述这一格的当前值不可信（过不了机身自己公布的档位表）就留着上一轮那个好值，档位表 / 可写位照常更新，并写一行「这轮描述里当前值不像话」。
- **A 档为什么把光圈也锁了**：`modeName()` 里 raw=3 被写成「AUTO」，而界面那张 `enumLabel()` 表里 3 是「A」—— 两张表不一致，于是光圈优先被判成 P/AUTO 那一类，两格一起锁。现在 `modeName()` 与 `enumLabel()` 同一张码表，锁格口径严格按拍板：**A 只锁快门、S 只锁光圈、P/AUTO 两格都锁、M 与 U1/U2 全放开、认不出来的码全放开**（拦错一格的代价就是「手机改了→机身回 400→管线错位→掉线」）。
- **格名后面不要「· 机身」**：按用户口径去掉，锁没锁只体现在点不点得开。
- **锁定格的颜色**：上一版刷成次要灰，看上去像没读到值；现在**照旧用主题绿**，只是不弹档位列表。
- **触摸对焦不再一点就断线**：现场 0x9205 像素回 `0xa00b`、0x9206 连写都写不进去（`Android USB bulk write failed on endpoint 0x2 (result -1)`），链路就此判死。机身对这条 vendor 命令的反应就是掀链路，光记日志不顶用 —— 现在**四种写法全被拒就立即拉黑**：本进程内再点一下只回一句「这台机身的 USB 不认屏幕点对焦，已停用」，一个字节都不发（重启 App 会重新探测一次，换机身/换无线不受影响）。
- **自愈多一档**：`describe` 里带 bulk write / bulkTransfer 的失败属于传输层被甩，隔 1.2 秒整条链路重开一次再判死；会话级重开救不了这种情况。

## 1.4.8 / 1025（r77，2026-12-06）首连参数不出值的真根因是 USB 没起轮询 / 0x201e 改通配关会话 / 触摸对焦照无线侧收口 / 非五档一律只读

用户 23:09 的截图否证了两条上一版写死的假设，并给出第三条拍板口径。四条都对到代码行：

- **首连参数四格「—」（已第 3 次提）真根因不在门禁、也不在合并**：`startPolling()` 只挂在**无线**那条 `onConnected()` 回调里，USB 走的是 `client.publishConnected(true)` 直接置状态，**从来没起过轮询**。于是连接尾部那一次 `GetPropDesc` 一旦空手而归（机身还没醒透），或者四项描述齐全而 Current 全是 0，之后就没有任何人会再读一遍 —— 用户「切一下页面再切回来就出值」走的正是 `CameraLinkScreen` 里 `LaunchedEffect(currentTab, connected)` 那次 force 重读。r74 改的 `connected` 门禁与 r76 改的按格合并都在治别的地方。
  现在：① USB 连接尾部补 `startPolling()`，轮询判据同时认 USB 链路（`connected.value || (usingUsb && usbEngine?.isConnected())`），USB 断开时 `stopPolling()`；② 补读判据从「面板是否为空」改成「USB 四格里有几格拿到**可信当前值**」（新增 `usbTrustedCells` / `PanelProp.trustedCells`，口径与 `showsFineAt` 一致），首读阶梯与每三支轮询的节流补读都按这个判据走，`propsLoaded` 也只有出够三格才钉成 true。日志补上「已读取 N 项拍摄参数，出值 M 格（第 X 轮）」。
- **0x201e 自愈**：r74/r75 赌「0x201e 响应的 Param[0] 里带着机身挂着的会话号」，现场明确否证 —— 探针那发同样只回 0x201e、**一个参数都没带**（日志「机身回 0x201e 却没带会话号」），回退去关我们自己的旧号也没用，`0x1002` 照样 `SessionAlreadyOpen` → 自愈失败 → USB 断开。改按 PTP 规范的**通配口径**：`CloseSession(0)` 关的就是「当前会话」本身、与号无关，再补关本轮正式号与上一轮旧号；每清一轮重试一次 `initialize`，最多三轮，第二轮前把 transport 整条推倒重建（重新要接口）—— 号关不干净多半是管线本身错位。每一发限 1.5 秒，第一发就没等到回包本轮立刻收手，避免回到 r74 那种首连挂几十秒。删掉探针与猜连号那两套（`clearStaleSessionByProbe` / `sweepStaleSessions` → `clearBodySessions`）。
- **触摸对焦照无线那份已验证的实现收口**：无线侧 `NikonPtpClient.focusAt` 的候选是 **0x9205 像素 → 0x9205 千分比 → 0x9206 像素 → 0x9206 千分比 → 0x9205 翻转Y**，命中 0x2001 即停，之后补一发 0x90C1 驱动 AF；USB 侧原来少了「翻转Y」这一发，且每发被拒后**把管线上多出来的包留给下一条命令**，于是「对焦 → 污染 → 下一条命令自愈重开会话 → 撞 0x201e → 整条 USB 判死」。现在候选顺序与判定完全对齐无线，并且每发被拒**当场**收残留包（`drainUntilResponse`，限 2.5 秒）：收干净就不算污染，收不干净就停在这里不再往下发 —— 对焦失败绝不再拖垮链路。四种写法全被拒即拉黑的保险照旧保留。
- **档位锁格口径收严（用户拍板：「一旦这个参数机身上是不能设置的，我在手机设必错误并掉线」）**：只有 **A / S / M / P / AUTO** 五档的参数手机能跟着设；**其余一切档位**（场景、特效、夜景、U1/U2，以及认不出来的模式码）光圈与快门**一律锁死，只留 ISO 可调**，值照常回显机身。上一版对未知档位「一律不锁」方向是反的。档位还没读到（null）仍先不锁，免得刚连上那半秒整块变灰。

## 1.4.9 / 1026（r78，2026-12-07）参数回空按格整格保留 / 首连阶梯取最优 / 对焦对齐无线不停取景 / 传输层坏即停候选

现场两张截图：① 触摸对焦报错后整条 USB 掉线；② 连上后参数四格闪一下又消失，切页面刷新才出现。前几轮局部修补未根治，本轮按无线对照链路重新静态排查后落地以下改动；对焦掉线的协议层根因仍待现场 logcat 佐证。

- **参数回空（按格合并修口径）**：上一版「新格不可信就留旧值」只保留了 `current`，旧格的**档位表 / 可写位 / 数据类型**仍被这一轮 fresh 的空域覆盖 —— 于是旧 current 落进空 options，界面照样算不出档位、显示横杠。现在新格不可信时**旧格整格原样保留**（含 options/min/max/step/writable/dataType），只有新格可信才整体换新。
- **首连阶梯取最优一轮**：原来三轮 `readPanel` 后用最后一轮的结果，后面读到更差的一轮会把前面好值覆盖。改为累积 `best`：哪一轮可信格数最多就留哪一轮；轮询间隔 800ms 缩到 500ms。
- **读描述逐项喘息**：`readPanel` 每读一个属性前 `delay(40)`（无线侧每项 80ms），降低机身忙时回半截包的概率。
- **清无线阶段残留文案**：USB 连上后把 `_transfer` 里无线阶段留下的「正在连接 192.168.1.1」清掉（图二那行残留）。
- **对焦对齐无线：不再先停取景让路**：无线侧 `NikonPtpClient.focusAt` 在帧流中间直接发命令、不停取景；USB 上一版却先把 `liveWanted=false` 等取景停下再发，停取景收尾的 `0x9202` 与对焦命令抢同一根 bulk 端点，残留帧容易把命令顶错位。对焦改为取景中直接发（快门 `0x9207` 仍保留停取景让路，0x2019 教训不变）。
- **传输层已坏当场收手**：候选结果 detail 命中 `bulk` / `endpoint` / `attached`（bulk read/write -1、端点停摆、设备已脱离）立即 `break`，不再把剩余候选一发发出去撞自愈重开会话、把整条链路判死。

### 仍待现场取证（未写成结论）
- `0xffffffff` 回码强烈提示解包错位（DATA 残留/填充字节被当 RESPONSE 头解），但错位容器的类型/事务号/长度还没拿到现场 trace；`0x9205/0x9206` 参数编码是否与 Z50 USB 固件期望一致也待核对。
- 自愈/0x201e 会话清扫路径本轮未动。

## 1.4.10 / 1027（r79，2026-12-07）参数闪空堵死无线回退分支 / 二次取回同一文件落盘去重

现场两条反馈：① 连上后参数四格闪一下消失，停在连拍导出页，几秒后才刷新出来；② 照片图库同一张相机照片导入两次，只出现在 RAW 上（手机拍的 JPG 不重复）。触摸对焦本轮确认已实现。

- **参数闪空：竞态下走了无线分支，被空/坏描述整块刷面板**。日志里那几条 `参数 raw=-1`、`type=0xffffffff`、`没有放行参数（无线 profile 限制）` 来自 `refreshProps` 的**无线分支**（`client.readPanelProps()`），而不是 USB 读取。USB 连接的竞态窗口里引擎还没就绪时，一次 refreshProps 落进无线分支，无线 socket 此刻不代表机身，`applyDescs` 又整块替换 `_cameraProps`，于是 USB 刚读到的好值被空描述盖成横杠，轮询几秒后再补回来。
  现在：① 分支从严——`usingUsb` 时只认 USB 引擎，未就绪直接等下一轮，**绝不回退无线 client**；无线分支前再加一道 `if (usingUsb) return` 双保险。② `applyDescs` 改成按格合并：新格不可信就保留旧格整格（档位表/可写位/类型），与 USB 分支同一口径，任何一轮空描述都不再整块刷空面板。
- **关于「能不能连上就直接出参数」**：机身刚连上要走一轮 `GetPropDesc` 四项，这个物理读取省不掉（几百 ms 到 1~2 秒）。但之前「消失几秒」不是读取慢，而是上面那条坏描述把好值冲掉了；堵死后 USB 首轮读到可信值就稳定显示，不会再先出好值再被刷空。
- **图库重复：去重键只有 MediaStore uri，二次取回必然新行**。图库 `assets.source_key` 是按 uri 字符串指纹算的；同一机身文件被取回第二次（自动回传后又在相机图库手动取回、或事件重复派发），落盘时 `CameraImportStore.save` 每次 `insert` 一条新 MediaStore 条目、拿到新 uri，按 uri 去重就判成两张。
  现在落盘前先按 `DISPLAY_NAME + SIZE` 查已有条目，命中复用其 uri，不再 insert 第二份物理文件；复用同一 uri 后 `saveIfAbsent` 自然判重，不会再出第二行。RAW/JPG 同走这条，手机相册选择器导入不受影响。
- **存量重复行不自动清理**：本轮只挡新增，图库里已经成对的旧重复记录仍需手动移除。

### 仍待现场复核
- 落盘去重按「文件名+大小」匹配：机身序号文件名唯一，大小一致即同一文件；若后续发现同名不同内容被误判复用，再升级成内容 SHA-256 判重。
- 参数首轮读取速度、是否还有其他协程并发写 `_cameraProps`，待这版联机日志复核。

## 1.4.14 / 1031（2026-12-07）观片台二轮改版：齿轮聚合菜单 / 信息缩略图点按呼出 / 幻灯片轮播

- **墙幕（图一）**：关灯底由深绿改回近黑（night 0xFF161616、film 0xFF262626）；删顶栏放大镜；撤销/重做/保存整栏与底部缩放工具条取消；「观片台项目 / 导入照片 / 导出观片台」并入标题栏右侧主题绿齿轮下拉；开关灯左移并带「开灯/关灯」文字；「N 张照片」挪左下角，缩放百分比仅在画布非 100% 时右下角浮显。
- **沉浸观片（图二）**：删放大镜与「左右轻扫·双击放大」提示栏；三点菜单换齿轮，菜单项仅留「在暗房编辑 / 从观片台移除」，删照片信息开关与分享预览图；底部照片信息栏与缩略图条默认隐藏，点画面同时呼出/收回。
- **轮播放映**：照片下方中间「播放」按钮（LocalMovies 图标），默认每张 2s；齿轮菜单内播放时间滑轨 1–5s（0.5s 步进）；翻页由 ToneGenerator 双段短 PIP 合成机械咔哒；播到末张自动停、不循环；手动左右滑照常，翻页后轮播重新计时。

## 1.4.15 / 1032（2026-12-07）沉浸页播放交互二轮：齿轮转绿 / 放映机图标 / PCM 机械快门声 / 单击暂停

- 齿轮设置图标由白色改主题绿；播放按钮图标换 Videocam（机身带镜头），播放中不再切暂停图标与文字，按钮恒显「播放」。
- 播放按钮固定在照片信息栏与底部缩略图条之间，信息栏/缩略图显隐都不改变其位置；单击图片即暂停轮播（同时照旧呼出/隐藏信息栏）。
- 翻页咔哒弃用 ToneGenerator 蜂鸣，改 AudioTrack 合成 22050Hz 双段 PCM：前段高频噪声+2.2kHz 短振荡（拨杆释放），后段 110Hz 低频衰减闷响（落片），总时长约 130ms。

## 1.4.16 / 1033（2026-12-07）播放按钮随播放态隐藏 / 修复翻页音效无声

- **按钮显隐状态机**：点「播放」开始轮播后，播放按钮图标与文字隐藏；播放中点画面暂停并呼出暂停态按钮、信息栏与缩略图条；再点画面隐藏。按钮行保留固定高度占位，显隐不挪动布局。暂停态按钮显示暂停图标与「暂停」，点击继续播放。
- **音效无声根因**：上一版 AudioTrack 用静态模式，每次播放前先调 stop()，新建未播放的 track 抛异常被 
unCatching 吞掉，同一块里的 write/play 被跳过，等于从没出声。改为老式构造 + MODE_STREAM：缓冲取 max(PCM 长度, getMinBufferSize)，已在播放态就不重复 stop；咔哒/闷响幅度上调到 0.8 / 0.6。

## 1.4.17 / 1034（2026-12-07）机械快门音效 + 四行照片信息栏

- **音效改老式机械快门**：PCM 合成由翻页拨杆声改为单反快门「咔—嗒」双击——第一击 16ms 内高频金属脆响（3.8kHz 振荡 + 白噪声瞬态，快衰减），间隙约 18ms，第二击低频 92Hz 闷撞叠 1.4kHz 金属余振、开头一记中频啪，总时长约 150ms。
- **信息栏改四行**：第 1 行文件名；第 2 行 格式 · 分辨率 · 拍摄时间；第 3 行 焦段 · 光圈 · 快门 · ISO；第 4 行 拍摄设备型号。EXIF 分别解析（补读快门 TAG_EXPOSURE_TIME，<1s 显示 1/n s）；缺字段的整行不显示。字号沿用原 titleMedium / labelMedium，四行颜色统一主题绿（深底 amber 亮绿）。

## 1.4.18 / 1035（2026-12-07）信息栏下移去遮挡 / 移除翻页音效

- **信息栏移出图片浮层**：四行照片信息原来叠在图片底部渐变上，压住画面；改为图片区下方、播放按钮上方的独立固定面板，实色近黑底，呼出时占独立高度，不再遮挡照片、播放按钮与缩略图条。
- **删除翻页音效**：移除 SlideClicker 整套 PCM 合成代码、AudioTrack/AudioManager/LocalContext 等引用；本应用音效均为程序合成，无 raw 音频资源文件，清理后无残留。

## 1.4.19 / 1036（2026-12-08）测光判定阈值重定 + 移除中央重点

- **保高光（highContrast）**：由「span>0.75 或 近白溢出>4%」收紧为「span>0.88 **且** 近白溢出>7%」，另加独立旁路：近白溢出>12%（整片过曝大亮场）即使反差不大也判保高光。避免个别灯点/小片天空就把整体压黑。
- **护阴影（lowLight）**：由「median<0.24 且 死黑>30%」放宽为「median<0.28 且 死黑>25%」，兼顾偏暗夜景，又不至于把带灯光的画面提得高光溢出。
- 其余画面归均衡。
- **删除中央重点（center）**：该档位原本只是手动下拉的空标签、引擎无对应加权算法；从测光下拉选项、标签映射、模板允许值集合、帮助文档中移除；存量已保存的 center 在回读时归一成 balanced；preset 配方 json 里的 center 一并改为 balanced。

## 1.4.20 / 1037（2026-12-08）设置页撤下缓存/诊断入口 + 菜单参数说明前移 + 图库顶栏精简

- **设置页删除「缓存」「诊断」两节**：渲染缓存预算选择、已用/项数/预算统计、清空渲染缓存按钮，以及导出诊断报告按钮与其说明，从设置正文撤下；底层缓存复用与诊断报告采集代码保留，仅不再在设置页暴露入口。
- **齿轮菜单顺序调整**：「参数说明」从菜单末位移到「中断的任务」与「设置」之间；首页与编辑页齿轮菜单同一套顺序（中断的任务 → 参数说明 → 设置 → 关于）。
- **照片图库顶栏精简**：撤下浏览态「选择」文字入口（多选态仍保留「取消」出口）；删除顶栏刷新图标，列表仍在回到前台时自动刷新。长按 / 拖动连选进入多选的路径不变。

## 1.4.21 / 1038（2026-12-08）图库下拉刷新 + 首页参数说明整页独立覆盖

- **图库下拉刷新**：列表 / 宫格顶部下拉即重拉，条目变化与效果图预览一并刷新；刷新时退出多选，相册选择、星级 / 色标筛选、未分组 / 未评分条件与排列方式一并回到出厂默认（全部照片、按导入序）。
- **首页参数说明改整页覆盖**：参数说明页从首页内容区提到 Scaffold 之外，作为整块覆盖层盖住首页顶栏与底部导航，与编辑页参数说明页同一形态；返回手势 / 返回箭头先关说明页。

## r81 + r82（2026-12-08，1.4.21/1038 基线上的整理，**未取号未出包**）静态审计台账落地

依据「1.4.21 基线全量只读审计」台账，把「零风险清理」与「P2 修复」两档分两个提交落地。版本号为推进到 1.4.22 / 1039 需先解决「实机现装 1054 不能降级覆盖」的取号问题（见下），本轮只改代码不出包。

### 提交 A（`13f64de`）零风险清理 · 38 文件 +17 / −564

- **删除三个整文件（无任何引用）**：`feature/editor/ui/DetailWorkspace.kt`（81 行）、`data/export/TablePhotoRenderer.kt`（54 行）、`data/library/EditHistoryRepository.kt`（185 行，含从未建表的 `edit_history_heads` / `edit_history_steps`，顺带消除两处字符串内插 SQL 疑点）。
- **删除七处死声明**：`EditorViewModel.openFullDetail`（76 行）、`EditorViewModel.saveTiff`（10 行）、`CameraLinkScreen.cameraSortLabel`、`SonyPtpCamera.extractLargestJpeg`（40 行）、`SonyPtpCamera.setControlDeviceA16`、`AndroidUsbPtpTransportFactory`、`fun interface PtpTransportFactory`。
- **删除未用 import 74 处 / 27 文件**（保守判据：符号在正文含注释与字符串里 0 次出现；`getValue/setValue/provideDelegate` 运算符代理与通配 import 一律不动）。
- **Material 图标 AutoMirrored 迁移 9 处**：`Icons.Rounded.ArrowBack / ArrowForward / Sort / RotateLeft / RotateRight` → `Icons.AutoMirrored.Rounded.*`，涉及 AboutScreen、CurveEditor、GradePanel、PhotoLibraryOrganizationUi、SavedPhotosScreen、LightTableProjectUi；其中两文件走的是 `icons.rounded.*` 通配导入，补了三条显式导入。已核验 material-icons-extended 1.7.6 的 aar 内 6 个图标的 `automirrored/rounded` 变体均存在。
- **保留项**（台账 P4，非遗漏）：`UsbPtpDiagnostics.kt` 整文件（NOTICE.md:123 与 docs/camera-link-tether-log.md:1163 登记在案，且 #53 USB 排查要用）、`PtpObjectFormat`、`ExportCoordinator.hasIsolatedHost`、`TiffWriter.kt`（被 5 个以上数学回归用例当参考实现）。
- 引擎资产不动：162 个「未见引用」的 `.spv` / `.cube` 里 52 个文件名直命中 `libspektralab.so` 字符串表，其余由 .so 内 `spk_` / `bounded` / `windowed-v3` / `DI view` / `.spv` 片段拼名加载，**禁止按未引用删除**。

### 提交 B P2 修复与零风险加固

- **A1 观片台导出**：`TableOutputController.update` 原先在协程里回读可变的 `request!!`，关闭弹层置空后触发 NPE；改为调用时取本次快照 `planned`，协程内不再回读字段。
- **A2 中性白平衡取样**：`NeutralPickController` 对 `readCameraInfo` 返回值做 `info!!.copyOfRange(0,9) / (9,13)`，短数组直接越界；改为 `size >= 13` 前置判定，缺信息走既有「无法读取原片，请重试」可见提示（不再 NPE）。
- **A3 PTP 事件刷屏**：`PtpProtocol` 的 GET_OBJECT / `executeLocked` / `receiveResponseLocked` 三处循环都是 `EVENT -> continue` 且无上限，机身连发事件会持锁死转（与遗留 #53 同源风险）。新增 `MAX_PTP_EVENT_CONTAINERS = 64` 事件配额，超配额抛 `PtpProtocolException`，回传不再无限挂住。
- **A5 工作台改宽**：`FilmCanvasState.width()` 原用 `photoSizes.getValue(key)`，键不在当前场景即抛 `NoSuchElementException`；`size.width` 为 0 时还会产出 Infinity。改为键缺失/尺寸退化直接忽略（不产生空撤销步），并保留对用户输入区间的 `require`。
- **A6 工作台存档回读**：`Saver.restore` 原来裸取 `values[0..4]`，旧版本存档被截断即越界；改 `getOrNull(...) ?: 默认值`（zoom 1f、平移 0f、空 positions / order）。
- **A7 编辑版本并发**：`EditVersionRepository.current()` 在默认版本分支 `list(assetId).first()`，与并发删除撞上即崩；改 `firstOrNull() ?: throw IllegalStateException("EDIT_VERSION_CHANGED")`，沿用既有「版本已变更」语义。
- **A10 系统服务判空 6 处**：`NikonTether.connectUsb`（USB 服务为 null 时改为 publishStage「系统 USB 服务不可用」+ 日志早退，不再 NPE 让按钮"点了没反应"）、`AndroidUsbPtpTransport.open`（抛 `PtpProtocolException` 说明原因）、`UsbPtpDiagnostics` 两处、`SonyUsbSession`（`requireNotNull` 带原因）、`RenderAdmission.check`（拿不到 ActivityManager 就跳过内存准入，不误伤）、`TheiaApplication`（改安全转接，null 时按原逻辑跳过后台维护）。
- **A9 原生返回类型**：`NativeSceneSession.preview / export` 的 `nativeRender(...) as SpkResult / as NativeRenderResult` 改 `as?` + 明确异常 `NATIVE_RENDER_TYPE`。
- **A4 除零复核改判**：`ToneCurve` 构造为 private 且 `fromJson` 走 `of()` 的 `MIN_GAP` require，相邻点 x 不可能相等 → 台账原判为误报，不改动；`NeutralWhiteBalance.imagePoint` 补 `width/height <= 0` 兜底（极小视图下 scale 下溢会让分母归零）。
- **A8 空判复核改判**：`GalleryDelete.consent`（上游 248 行已 `targets.isEmpty()` 早退）、`CameraLinkScreen.inferDayBySequence`（504 行已 `anchors.isEmpty()` 早退）、`TheiaRoot.readableImageHeader`（`head` 为 12 字节定长且 399 行已判 `read < 4`）三处均为误报，不改动。
- **E1 备份规则**：新增 `res/xml/data_extraction_rules.xml`（API 31+）与 `res/xml/backup_rules.xml`（API ≤30），Manifest 挂上两个属性。排除项只放**可再生产物**：`filesDir/engine`（每次启动由 `prepareResources` 从 assets 重新解压覆盖）与 `getExternalFilesDir/Pictures`（成品已入系统相册）。与台账原建议的偏差及理由：**不排除 `databases/`** —— 配方库 / 编辑版本 / 相册分组都在 SQLite 里，是用户资产唯一载体，排除等于换机丢配方；`cache` 与 `no_backup` 在 Auto Backup 中本就默认不备份（且官方合法 domain 只有 `file|database|sharedpref|external|root|device_*`，写 `cache` 会被解析器拒绝）。
- **G1 边到边**：`MainActivity` 的 `window.statusBarColor / navigationBarColor` 在 API 35+ 已失效（系统强制边到边，原写法是空操作）；改用 `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(rgb(21,21,21)))`，图标明暗随 dark 样式一并声明，删掉冗余的 `WindowCompat.getInsetsController` 手工置位。观感与 `Theme.Theia` 现有 `statusBarColor=@color/theia_background` / `windowLightStatusBar=false` 保持一致。
- **C4 参数键集守护**：新增用例 `app/src/androidTest/.../ParamsKeyParityAudit.kt` 并在 runner 注册 `-e audit params-key-parity`。它按四个参数状态（默认 / 胶片颗粒放印 / 裁剪几何 / 调色测光片边）比对 `toJson()`（侧车 106 键）与 `deltaJson()`（即私有 `baseJson()`，引擎 74 键），把当前允许不对称的键名固化成 `ENGINE_ONLY` 18 项 + `SIDECAR_ONLY` 50 项白名单（56 键共有）；新增参数只写进一份清单即 FAIL，共有键的取值口径差异只汇总打印不判失败。运行：`adb shell am instrument -w -e audit params-key-parity com.spektralabcam.android.test/com.spektralab.android.FunctionalAuditInstrumentation`（注意 `applicationId` 是 `com.spektralabcam.android`，`namespace` 才是 `com.spektralab.android`）。**本轮只验证编译，未实机跑**（设备仍装 1054，1.4.21 的测试 APK 无法对旧版目标包做仪表化）。
- **F5 静默失败补日志（零风险半边）**：只加日志、不改判定与文案口径 —— `NikonTether` 参数轮询读空时记一次「参数读取失败原因：异常类型: 信息」（连续失败只记首轮，避免刷屏）、USB 写参数抛错记原因（**#53 参数回空的第一手取证点**）；`SonyTether` 快门后取图与 ARW 探测抛错记原因；`EditStore.hidePhotosByUri` 解析不出 URI 记 warn。其余 300+ 处 `runCatching` 属探测型降级（null 即走回退路径），保留现状。
- **F1 / F4 复核改判**：`CanonTether:265` / `NikonTether:440` 都是**注册成功后才置标志位**，注册抛异常时标志仍为 false、下次自然重试，台账「标志位不会回滚」的判断写反了 → 不改动；`EditorViewModel.onCleared` 的引擎 close 挂在全新 `CoroutineScope(SupervisorJob())` 上，没有任何东西会取消它，包 `NonCancellable` 是空操作，而改 `runBlocking` 会引入主线程 ANR 风险 → 不改动。
- **编译告警清零**：`SonyPtpCamera.waitAndDownloadCapturedImage` 里 `beforeHandles != null` 恒真（该值来自 `?: emptySet()`）已删。至此 `:app:compileReleaseKotlin` 在 `--rerun-tasks` 下的 15 条告警全部消除（图标弃用 8 条 + 恒真 1 条 + 其余随死代码删除消失）。

### 验证与未做项

- `:app:compileReleaseKotlin` 与 `:app:compileDebugAndroidTestKotlin` 均 BUILD SUCCESSFUL，86 个既有 androidTest 用例未被破坏。
- `:app:assembleRelease --offline --rerun-tasks` 全量出包通过（2m43s）：APK 53,601,146 B（51.12 MB），SHA-256 `ED89401AD4D540703DE0E24FB25E6446B43049C310019A6D86CE6D2769DE5794`，`versionCode=1038 / versionName=1.4.21` 未动。**该包不能装进现装 1054 的 PLJ110**（同签名不可降级），仅作构建与资源验证留证。
- 主源码 Kotlin 告警 **15 条 → 3 条**：剩余 3 条全部是台账里判定保留的项 —— `TetherService.kt:55/57` 的 `WIFI_MODE_FULL_HIGH_PERF`（G2，标为择机改低延迟双写）与 `SpkResult.kt:21` 的 `inline` 提示（P4，判定收益不足以改动）。
- 台账里标为「择机 / 不要混做 / 不予处理」的项本轮有意未动：C2（联机页与 `EditorViewModel`↔`ExportSourceDecoder` 的 Orientation→Matrix 表 33 组跨文件重复）、F2（liveview 每帧新建 Bitmap 改 `inBitmap` 复用）、G2（`WIFI_MODE_FULL_HIGH_PERF` 低延迟双写）、C5（R8 收缩）、D 组字体子集与体积、B2（`UsbPtpDiagnostics` 保留）。
- 待拍板后取号出包：实机现装 1054 同签名不可降级覆盖，要么先卸载重装 1.4.21 基线（会丢配方、编辑侧车与自定义 LUT 库），要么在基线上继续推进、下包直接取 1.4.22 / 1039 之后的新号。

## 1.4.38 / 1056（2026-12-09）审计基线覆盖升级包

- **来源线**：main（`fa39cc8`，r81 清理 + r82 P2 修复后的 1.4.21 审计基线），**不含** `archive/1.4.37-1054-spot-points` 分支上 1.4.22→1.4.37 的 LUT 全链 / 自动测光 / 宽容度 / 库存空项来回 / `SourceDenoise` / `SpotSuppress` / `previewTier` / `fullTier` 等功能实验内容；这些文件在本线工作树中不存在（`LutController.kt` / `LutResolver.kt` / `LutLibrary.kt` / `Lut3D.kt` / `SourceDenoise.kt` / `SpotSuppress.kt` 均无）。
- **取号**：versionCode 1038→**1056**（须高于设备上一版 1055 才能同签名覆盖），versionName 1.4.21→**1.4.38**；除版本号外无代码改动。
- **签名**：证书 SHA-256 `A1:1F:C4:4C:97:63:81:9D:F7:67:06:0A:D9:A4:15:DA:53:7F:B1:DF:F9:F3:BB:FA:3B:EE:B3:93:71:3C:C3:4B`，与设备包及发布库一致。
- **装机**：无线 adb（`192.168.31.131:5555`）`install -r -g` Success；手机端 `versionCode=1056 / versionName=1.4.38`，`firstInstallTime=2026-11-24 11:49:04` 未变，配方 / 编辑侧车 / 自定义库保留。
- 产物 `app/build/outputs/apk/release/app-release.apk`，53,601,145 B，SHA-256 `D2E2F3A1CCDF98C327687DB0B0AD62F7F6B7F0248A2C1E2994AB25003385B796`；归档 `C:\dev\rel\speklabcam-1.4.38-arm64-release-signed.apk`。
- **留档说明**：此前曾从 archive 功能线误出一版 1055/1.4.38（53,630,833 B，SHA-256 `9A0F77D6CACC0A4AB862C6B4D7C5EE5B20CEC4BCCB11EA36AFCB2C619C3F8694`，分支 `release/1.4.38-1055`，commit `fddbe8d`），已被本包覆盖；rel 目录留档为 `speklabcam-1.4.38-1055-archive-line.apk`，勿再装机。
- F5 维持原样（不补界面提示）；#49 图库同名重复、#53 USB 对焦掉线已确认关闭。
- 遗留：main 审计基线与 archive 功能线尚未合并；1.4.1~1.4.38 未推送、未建 Release。

## 1.4.39 / 1057（2026-12-09）暗房代班：回传即拍即出的自动冲印流水

- **功能**：首页相机链接菜单最上方新增「暗房代班」开关（≤4 字）。开启瞬间把当前「导入后自动显影」口径、选中的智能配方（系统自带 / 我的配方）、手动胶片与相纸、调参 / 暗房 / 调色各级参数、测光口径、整份导出规格与导出目录快照持久化到 `filesDir/auto-mode.json`（原子写 `.tmp` 再改名）；之后回传 / 拍摄的照片按这份冻结快照逐张自动显影 → 自动导出，微单联机与手机本机拍摄两路都接。
- **显影口径**（快照内 `autoDevelop`）：
  - 自动显影**开**：有选中配方走 `recommendWithRecipe`，无配方走 `recommend` 按选中影调；
  - 自动显影**关**：套用开启时冻结的胶片 / 相纸与各级参数；测光开关打开时按画面分析（高反差 → 保高光、低光 → 保阴影、其余 → 平衡）自动选测光方法，关闭则沿用冻结值；已有侧车（手动 / 历史编辑）优先保留，不被自动口径覆盖。
- **流水节拍**：内存队列上限 **15** 张，张间间隔 **0.5s**；处理走 `EngineTaskQueue` 的 `batch-export` 档（EXPORT 优先级）并占 `:render` 进程租约，与前台预览 / 手动导出互斥等待，不抢引擎；队列空即释放租约。
- **去重**：已出片的源 uri 身份写入 `done` 列表（上限 500，满则滚动保留最新）；重复回传 / 重复入队均不再二次显影导出；队列满时照片留在待导入队列下一轮重试，不静默丢片。
- **JPG 处置**：自动模式下非 RAW（nef/nrw/dng/cr2/cr3/crw/arw/rw2/raf 等）回传图落 `filesDir/auto-jpg` 私有目录，**不进照片图库、不进工作台**；只对 RAW 跑自动显影导出。尼康 / 佳能 / 索尼三路 persist 与索尼 capture/pullFiles 均按此走。
- **工作台**：开启自动模式瞬间清空当前工作台（侧车 / 会话持久化同步复位），之后自动流水不落工作台。
- **保活**：开启即起 `TetherService` 前台服务（PARTIAL_WAKE_LOCK + FULL_LOW_LATENCY WifiLock + TRANSPORT_WIFI NetworkRequest + `START_STICKY` + `stopWithTask=false`），前台 / 后台 / 锁屏息屏 / 切其他应用接电话看微信都保持回传与流水；进程重启后若快照 `enabled=true`，init 阶段自动恢复前台服务，流水等下一张回传再启动。关闭自动模式后停止接新片、清空内存队列、持久化 `enabled=false`；任一品牌联机仍连着时不停保活服务，由各自 disconnect 收口。
- **改动文件**：
  - 新增 `data/auto/AutoModeStore.kt`（快照 / 选项 JSON 往返 / done 去重表）；
  - `feature/editor/EditorViewModel.kt`（`arm/disarm/enqueueAuto/startAutoDrain/processAutoPhoto/resolveAutoParams`、服务启停、init 恢复、队列常量并入既有 companion）；
  - `data/tether/CameraImportStore.kt`（`savePrivate`、`isRaw`、RAW 扩展名扩充）；
  - `data/tether/NikonTether.kt`、`data/tether/CanonTether.kt`、`data/tether/sony/SonyTether.kt`（armed 非 RAW 私有落盘分支）；
  - `data/tether/TetherService.kt`（通知文案随 armed 切「自动冲印进行中」/「尼康联机拍摄中」）；
  - `app/TheiaRoot.kt`（联机轮询与系统相机两路 armed 接 `enqueueAuto`，队列满不消费）；
  - `feature/home/HomeScreen.kt`（菜单最上方「暗房代班」Switch 项 + 分隔线）；
  - `app/build.gradle.kts`：versionCode 1056→**1057**，versionName 1.4.38→**1.4.39**。
- **装机取证**：无线 adb `install -r -g` Success；`versionCode=1057 / versionName=1.4.39`，`firstInstallTime=2026-11-24 11:49:04` 未变、既有数据保留；monkey 拉起后进程存活，logcat 无 FATAL / AndroidRuntime。
- 产物 53,601,143 B，SHA-256 `3851159E4A84BBAA4570340BE2370BAED140F22585AF0EA46660F5506F400E2B`；归档 `C:\dev\rel\speklabcam-1.4.39-arm64-release-signed.apk`。
- **已知边界**：系统相机拍下的 JPG 仍先由系统相机写进系统相册，自动模式下只是不进本 App 工作台 / 图库，没有搬进私有目录；索尼本就 JPG-only，armed 时落私有但无 RAW 可导；快照里 `exportDir` 字段留档，实际导出目录仍读导出目录持久化偏好。
- 遗留：main 基线与 archive 功能线尚未合并；1.4.1~1.4.39 未推送、未建 Release；自动流水协程挂 viewModelScope，进程被系统回收后的完整恢复路径需真机后台长跑复核。

## 1.4.40 / 1058（2026-12-09）RAW/JPG 配对规则修正 + 原图统一落 SpeklabRaw + 导出目录冻结

- **背景**：1.4.39 现场实测——手机只认 RAW、JPG 不自动显影；相机单出 JPG 回传后进不了图库也不显影；RAW+JPG 双格式时成对 JPG 既没进图库也没存进私有目录。按用户口径修正如下。
- **配对规则**（`EditorViewModel.onAutoArrive`）：
  - 联机相机按「去扩展名同名」归堆：**RAW+JPG 成对**时只显影 RAW，同名 JPG 保留原图、不进 App 照片图库、不进显影链；**单出 JPG / 单出 RAW** 都直接进自动显影链；JPG 先到时等 `AUTO_PAIR_WAIT_MS=1200ms` 的短配对窗口，超时仍无同名 RAW 即按单出 JPG 处理，槽位超时自清。
  - **系统相机（手机）**：手机出不了同名 RAW+JPG 成对，JPG 与 RAW 一律直接入显影链，不做配对旁路。
- **原图落盘**：所有回传原图（RAW / JPG）一律写 MediaStore 公共目录 `Pictures/SpeklabRaw`（原 `Pictures/SpeklabNikon`）；删除 1.4.39 的 `filesDir/auto-jpg` 私有暂存分支与 `savePrivate`。尼康 / 佳能 / 索尼三路 persist 统一走 `CameraImportStore.save`，索尼 armed 图也进待导入队列参与配对判定。
- **导出目录冻结**：开启自动模式时把所选导出目录一并冻结进快照（`frozenExportDir`），自动流水出片按冻结目录发布，不再跟随运行时目录偏好变化；未选目录时回落到当前目录偏好。
- **改动文件**：
  - `data/tether/CameraImportStore.kt`：桶名改 `SpeklabRaw`，删 `savePrivate` / 未用 `File` 导入，RAW 扩展名与 MIME 补全；
  - `feature/editor/EditorViewModel.kt`：`onAutoArrive` 配对槽位 + `pairBasename` + `frozenExportDir`，arm/disarm 维护槽位与冻结目录，`exportPublisher` 自动模式优先用冻结目录；
  - `data/tether/NikonTether.kt`、`data/tether/CanonTether.kt`、`data/tether/sony/SonyTether.kt`：去掉 armed 非 RAW 私有分支，统一落 `SpeklabRaw` 并入队；
  - `app/TheiaRoot.kt`：联机轮询与系统相机两路改走 `onAutoArrive`，新增 `probeShot`（读文件名 + `RawDecoder.isRaw` 判定）；
  - `app/build.gradle.kts`：versionCode 1057→**1058**，versionName 1.4.39→**1.4.40**。
- **装机取证**：USB adb `install -r -g` Success；`versionCode=1058 / versionName=1.4.40`，`firstInstallTime=2026-11-24 11:49:04` 未变；拉起后进程存活，logcat 无 FATAL / AndroidRuntime。
- 产物 53,617,526 B，SHA-256 `3D96790566782621B8F445A26482C6483AA63A3228C5F0256CFDBFF60B79D598`；归档 `C:\dev\rel\speklabcam-1.4.40-arm64-release-signed.apk`。
- **已知边界**：成对 JPG 写入系统 MediaStore（系统相册可见），只是不写 App 图库行、不进显影链；索尼本就 JPG-only，按单出 JPG 入链；进程被系统回收后的完整恢复路径仍待真机后台长跑复核。
- 遗留：main 基线与 archive 功能线尚未合并；1.4.1~1.4.40 未推送、未建 Release；4 个 presets json 仍未跟踪。

## 1.4.41 / 1059（2026-12-09）双格式配对竞态修复：成批分组 + 就绪窗口 + 落稳判型 + 双路去重

- **背景**：1.4.40 现场实测手机拍摄、相机单 RAW、单 JPG 回传/导入/显影均正常；RAW+JPG 双格式两次结果不一致——第一次两张都进图库与 `Pictures/SpeklabRaw` 但都没显影；第二次两张都进图库，却出了 3 个成片、来源分不清。判定为时序竞态而非固定分支走错：固定 1.2s 配对定时器不看 RAW 是否写盘落完，RAW 大、下载写盘慢于窗口时 JPG 被先判成孤片放行；配对槽位只在内存、跨轮询批次可能丢失；文件半截时读文件头判型可能翻转；事件回调与轮询两条 persist 入口可能重复持久化/入队。
- **配对重构**（`EditorViewModel`）：
  - 取消「每张 JPG 一条 1200ms 定时器」的槽位机制，改为按去扩展名同名归堆的 `autoArrivals` 缓冲；同批内成对（同名既有 RAW 又有 JPG）立即收口，**只入 RAW 进显影链，同名 JPG 全程不写 App 图库侧车、不显影**；
  - 未成对的组由防抖清扫协程 `schedulePairSweep` 在最后一片到达后安静 `AUTO_PAIR_SETTLE_MS=2500ms` 再收口，窗口内仍孤片的单出 JPG / 单出 RAW 才按正常片入链；窗口随时被新到对端打断重计，不再干等固定时长；
  - `autoDoneSet` 把已出片身份缓存在内存，入队前先查内存去重，不再每次入队重读 `auto-mode.json`；`autoPendingSet` 做队列内快速去重，出队同步移除。
- **落稳判型**（`TheiaRoot.probeShot`）：文件名 + 类型判定前先读两次文件大小，间隔 250ms 且大小相等、>0 才视为落完；未稳定则本轮留在待导入队列下一轮再判，避免半截 RAW 读头失败翻转成 JPG。手机与联机两路都走该稳定判定。
- **persist 双路去重**（`NikonTether`）：事件回调 `onAutoFileReceived` 与轮询 `onPhotoReady` 两条入口按「规范化文件名 + 字节数」记入 `recentPersisted`，重复投递同一帧直接跳过持久化与入队；重连时清空该表。
- **改动文件**：
  - `feature/editor/EditorViewModel.kt`：配对槽位 `PairSlot` 替换为 `AutoArrival` 归堆 + 成批收口/防抖清扫，done/pending 内存集合，常量 `AUTO_PAIR_WAIT_MS` 改 `AUTO_PAIR_SETTLE_MS=2500L`；
  - `app/TheiaRoot.kt`：`probeShot` 返回 `Triple(name,isRaw,stable)`，两路未稳定不消费；
  - `data/tether/NikonTether.kt`：`recentPersisted` 去重集 + connect 清空；
  - `app/build.gradle.kts`：versionCode 1058→**1059**，versionName 1.4.40→**1.4.41**。
- **装机取证**：无线 adb `install -r -g` Success；`versionCode=1059 / versionName=1.4.41`，`firstInstallTime=2026-11-24 11:49:04` 未变；monkey 拉起后进程存活（pid 8116），logcat 无 FATAL EXCEPTION / AndroidRuntime；签名 SHA-256 `a11fc44c…3713cc34b` 与上一版一致。
- 产物 53,617,523 B，SHA-256 `F5F83215E1FE8A9F000F849ADDFF8CC4424339DE0640586BC7D579F5306DBABD`；归档 `C:\dev\rel\speklabcam-1.4.41-arm64-release-signed.apk`。
- **已知边界**：成对 JPG 仍写系统 MediaStore（系统相册可见），只是不写 App 图库行；索尼 JPG-only 按单出入链；第三张成片的确切来源需真机双格式复测结合导出文件名与 logcat 复核；进程被系统回收后的完整恢复路径仍待后台长跑。
- 遗留：main 基线与 archive 功能线尚未合并；1.4.1~1.4.41 未推送、未建 Release；4 个 presets json 仍未跟踪。

## 1.4.42 / 1060（2026-12-09）「自动冲印」按钮文案更名 + 主线发布前核验

- **文案更名**：首页联机菜单置顶开关的名称由「暗房代班」改为「自动冲印」（`HomeScreen.kt`）；同步清理代码注释里的旧别名，功能口径不变。
- **发布口径**：GitHub 上一公开版本为 1.3.9。本次随主线发布的内容仅包含已测试通过的两段——1.4.0~1.4.21（USB 联机重做、参数竞态与图库收口、r80/r81/r82 审计清理与 P2 修复）与 1.4.39~1.4.41（自动冲印流水、RAW/JPG 配对规则、双格式竞态修复）；1.4.22~1.4.38 的 LUT 全链 / 自动测光 / 宽容度 / SourceDenoise / SpotSuppress / previewTier / fullTier 等功能实验未通过测试，**不合并主线**，保留在 archive 分支。
- **改动文件**：`feature/home/HomeScreen.kt`（开关标题文案）；`feature/editor/EditorViewModel.kt`、`data/auto/AutoModeStore.kt`（注释别名清理）；`app/build.gradle.kts`：versionCode 1059→**1060**，versionName 1.4.41→**1.4.42**。
- **核验**：main 树不含 `LutController/LutResolver/LutLibrary/Lut3D/SourceDenoise/SpotSuppress` 等 LUT 功能线 Kotlin 源码；待推送 19 个提交均属上述两段已测试范围；离线编译通过，签名与既有证书一致。
- 遗留：archive 功能线仍不合并；4 个 presets json 仍未跟踪；进程被系统回收后的完整恢复路径待后台长跑复核。

## 1.4.43 / 1061（2026-12-09）USB 触摸对焦连发 0x2019 掉线修复

- **背景**：真机取证（PLJ110 + Z50，logcat `SpekLabTether`）：单发、300ms 以上间隔点对焦回 `0x2001`；150ms 左右连发时第 3 发在上一发 AF 驱动刚回 2ms 即进机身，回 `0x2019 DeviceBusy`。旧逻辑把忙态当「写法不认」继续扫候选，残余包清不掉就进程拉黑 `touchAfBanned`、触发自愈重开会话，取景关闭后未重新拉起，预览留黑。
- **修复**（`NikonUsbTether.kt`）：
  - 点对焦串行闸：`focusMutex` + `focusBusy` + `pendingFocus`，同一时刻只放一发点对焦进机身；上一发未完成时新来的触点只保留最后一个，不叠命令；闸口内按到达顺序补处理排队触点；
  - 忙态单列：`0x2019 DeviceBusy` 不换候选、不标污染、不拉黑，退避 `FOCUS_BUSY_BACKOFF_MS=400ms` 后用同一命令同一触点重试一次，仍忙即收手；
  - 硬拒绝才扫尾：只有 `HARD_REJECT_CODES`（0x2002/0x2005/0x2006/0x200f/0x201d/0xa00b）计入「写法不认」，全部候选失败后才置 `touchAfBanned`；传输层坏（bulk/endpoint/attached）或无响应直接收手；
  - 沉降间隔：一发成功驱动 AF 后留 `FOCUS_SETTLE_MS=300ms` 再放开闸口；
  - 自愈后重拉取景：`selfHeal()` 两处 `openOnce` 成功分支后，若 `liveWanted` 为真调 `startLiveWorker()` 重新拉起取景（内部有 `liveJob?.isActive` 守卫）。
- **改动文件**：`data/tether/nikon/NikonUsbTether.kt`；`app/build.gradle.kts`：versionCode 1060→**1061**，versionName 1.4.42→**1.4.43**。
- **装机核验**：无线 adb `install -r` Success；`versionCode=1061 / versionName=1.4.43`，`firstInstallTime=2026-11-24 11:49:04` 未变；签名 SHA-256 `a11fc44c…3713cc34b` 一致；离线编译 BUILD SUCCESSFUL，拉起后进程存活（pid 11296），logcat 无 FATAL / FileNotFoundException。
- 第二包产物 53,617,526 B，SHA-256 `69834429504243EB83176D9F277FF701A64594853AE59372D19C9A214E76540B`。
- **第三包（pendingLock 竞态收口）**：补「排空后、放开 busy 前」触点落单竞态——`pendingLock` 守护 `focusBusy ↔ pendingFocus` 配对判定，`finally` 同锁捞回漏网触点补派；产物 53,617,534 B，SHA-256 `DE1E761A3772EBA69CA8F406B37F40246676DD5BB906393CC275B155B7471527`；归档 `C:\dev\rel\自动冲印\speklabcam-1.4.43-arm64-release-signed.apk`。真机六连发全 `0x2001`，pid 14505 存活无 FATAL / USB close。
- **打包注意**：`generateMaterialCatalog` 生成 `assets/engine/material-catalog.json`（`StockCatalog.load` 启动必读），出包不能再 `-x generateMaterialCatalog`，否则首启动 `FileNotFoundException` 闪退。
- **待真机复测**：单发、1s/0.5s/0.3s 间隔、150ms 快连发；观察 `0x2019` 是否退避重试成功、是否还出现拉黑 / 取景关闭 / 自愈起不来；拉风箱主体忙态窗口更宽，退避阈值留待真机再调。
- 遗留：main 与 archive 未合并；4 个 presets json 仍未跟踪；进程回收恢复待后台长跑。

## 1.4.44 / 1062（2026-12-09）点对焦坐标空间修正 + 冲印通知进度改造

- **点对焦坐标错位修正**（`data/tether/nikon/NikonUsbTether.kt`）：
  - 定性：`0x9205 ChangeAfArea` 认活动传感器整幅像素空间；旧实现把归一坐标乘到预览帧 640×424 像素，数值偏小，机身把对焦点系统性摆到左上；自动区域/主体追踪模式机身忽略传入点自选主体，表面「没错」。
  - 取景帧前导头解析 Whole Size：`probeWholeSize()` 在 `0x9203` 帧里 JPEG 起始位置之前找头，偏移 16/20 按大端/小端、宽高互换各试一种，尺寸落在 400..10000、长宽比 1.2..2.1 才采纳；第一帧解析后缓存 `wholeW/wholeH`，断连重连时清零重探。
  - 候选顺序：`0x9205 传感器像素`（Whole Size 映射，坐标钳进 0..whole）→ `0x9205 千分比` → `0x9205 预览像素`（旧兜底）→ `0x9206 像素` → `0x9206 千分比` → `0x9205 翻转Y`。
  - 帧头取不到合法尺寸时兜底 DX 静态 `3984×2240`，并在联机日志打一行实际采纳的尺寸 / 头字节，便于真机核对；镜像 X 翻转暂未接（待确认机身镜像状态）。
- **冲印前台通知改造**（`engine/host/ExportNotification.kt` 新建；`RenderHostService.kt`；`feature/editor/EditorViewModel.kt`；`strings.xml`）：
  - 去掉原固定正文「保持原始画质处理照片，可返回应用查看进度」（`export_host_working` 串已删）；标题保留「SpekLab相机 正在冲印」。
  - 批量队列：正文 `第几张/总张数，当前照片%`，进度条按当前照片百分比走；单张导出 / 重发 / 自动冲印逐张模式：正文只显示当前完成百分比；进度未就绪时不定态进度条、不挂占位文案。
  - 主进程三条路径（单张 `export()`、批量 `batchExport()`、自动 `processAutoPhoto`）进度回调接入通知更新，结束/finally 收回通知；批量进度回调原先忽略的单张 percent 现已取用。
- **改动文件**：`data/tether/nikon/NikonUsbTether.kt`；`engine/host/ExportNotification.kt`（新）；`engine/host/RenderHostService.kt`；`feature/editor/EditorViewModel.kt`；`res/values/strings.xml`；`app/build.gradle.kts`：versionCode 1061→**1062**，versionName 1.4.43→**1.4.44**。
- **装机核验**：离线编译 BUILD SUCCESSFUL；无线 adb `install -r` Success；`versionCode=1062 / versionName=1.4.44`，`firstInstallTime=2026-11-24 11:49:04` 未变；拉起后进程存活（pid 21659），logcat 无 FATAL / FileNotFoundException / StockCatalog。
- 产物 53,617,075 B，SHA-256 `BEECDBBE56FD09395657342F9D4C36582B4CC12A3ECFB4BD0B850B7AA27B7273`；归档 `C:\dev\rel\自动冲印\speklabcam-1.4.44-arm64-release-signed.apk`。
- **待真机复测**：① 联机取景后看日志「取景帧 Whole Size …」/「兜底 3984×2240」一行，确认帧头是否存在、宽高偏移与字节序；② 点屏幕中心/四角，机身后背对焦点应与触点同位，仍偏左上则回贴日志与对比照继续校准兜底尺寸；③ 批量导出看通知 `x/y，%` 与进度条，单张/自动冲印看只显 `%`。
- 遗留：0x9206 按 libmtp 标注为 AfDriveCancel（无参），本仓候选表仍带坐标，待复核；23:19 自愈重开 `openDevice` 返 null 的重开失败路径尚未加固；main 与 archive 未合并；4 个 presets json 仍未跟踪。

## 1.4.45 / 1063（2026-12-10）LUT 试验分支 lut.1–lut.5 并入主线

- **口径**：主线 1.4.44（`422e5d7`）内容一字未改；把 `feat/lut-coreswap`（`e8f0dcf`）五笔提交里**与 LUT 有关的实现**整段合进来（`8e18e56`，`--no-ff`）。分支身份不并入：包名仍是 `com.spektralabcam.android`、应用名仍是「SpekLab相机」、签名仍是 `a11fc44c…3713cc34b`、关于页「独立身份」文案保持主线口径、`-lut.N` 版本后缀不带到主线。
- **并入的内容**：
  - LUT 三维表内核换成像素工坊纯 JVM 实现（`core/color/Lut3D.kt` 新建：`LutTable`/`LutParser`/`LutInstance`，认 `.cube/.3dl/.vlt`、`DOMAIN_MIN/MAX`、`LUT_3D_INPUT_RANGE`，缺失尺寸按样本数开立方反推）；`data/local/LutLibrary.kt`、`engine/LutResolver.kt`、`feature/editor/LutController.kt` 新建。
  - LUT 收尾统一挂三处出口：`gradeAt` 末端、`nativeRows`、`nativeArgbRows`，每条路径只作用一次；`applyLutToPixels` 改每次新建局部数组，去掉共享 `lutScratch`（双线程条带会写坏）。
  - 工作模式：`UiPrefs.MODE_LUT` + 设置页「工作模式」开关；LUT 模式下智能显影面板换成 LUT 库、菜单隐藏项、首页悬浮簇显 LUT 名；`EditorParams` 增 `lutId`/`lutAmount`（含 `toJson`/`copyAllFrom`/`fromJson` 三处序列化）。
  - 旁路 RAW 自动测光校正：`EditorParams.autoMetering`（默认 true，键 `auto_metering`）、`EditorViewModel.measureMeteringEvs`（256px 采样、Rec.709 Y、p1–p99 截尾几何平均锚中灰 0.184、±3EV 限幅），三档方法 balanced / protect_highlights / protect_shadows 共用同一次测量；增益只在 `autoMetering && filmOff && 输入为 ProPhoto RGB` 三条同时成立时计入，胶片段仍由引擎自己测光。
  - 面板：`GradePanel.MeteringGradeContent` 挂在「调色 → 测光」，排在「影调」左边，只有「自动测光校正」开关 + 「测光方法」下拉（说明段与读数行均已按 lut.4/lut.5 口径删掉）；`EditorMenu` 测光药丸门控为 `currentIsRaw && params.filmOff`，开胶片模拟时不出。
  - 工具箱按 1.4.25 口径改造且只在 LUT 模式生效：去「编辑配方」、「复制配方」改「复制调色」；复制页标题随模式变，勾选组限定 调色/曲线/色彩/暗角/构图/片边（默认前四组），隐藏名称/描述/「复制并保存为我的配方」三项；胶片模式仍是原「编辑配方」+「复制配方」+ 存为配方开关。
  - 文案：智能显影页两处标题去掉「当前模式：」前缀，只显示「智能配方」/「LUT 滤镜」。
- **冲突处理**：仅 `app/build.gradle.kts` 冲突（applicationId / versionCode / versionName 三行），解为主线身份 + 新版本号；`strings.xml`、`EditorViewModel.kt` 自动合并后已核对两侧改动共存（1.4.44 的 Whole Size 映射与 `ExportNotification` 进度改造均在）。
- **改动文件**：新增 `core/color/Lut3D.kt`、`data/local/LutLibrary.kt`、`engine/LutResolver.kt`、`feature/editor/LutController.kt`；改动 `ColorPipeline.kt`、`EditorGrade.kt`、`EditorParams.kt`、`EditTemplate.kt`、`EditVersion.kt`、`EditorViewModel.kt`、`TheiaRoot.kt`、`ui/AdjustmentWorkspace.kt`、`ui/EditToolsSheet.kt`、`ui/EditorMenu.kt`、`ui/EditorNavigation.kt`、`ui/EditorPreview.kt`、`ui/EditorScreen.kt`、`panels/GradePanel.kt`、`panels/ShootPanel.kt`、`home/HomeScreen.kt`、`settings/SettingsScreen.kt`、`smartdevelop/SmartDevelopUi.kt`、`ui/components/UiPrefs.kt`、`res/values/strings.xml`；`app/build.gradle.kts`：versionCode 1062→**1063**，versionName 1.4.44→**1.4.45**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,650,263 B，SHA-256 `16729838D9C7F78E16841E27E11ABF67982728B204F23E6B393F918718C222C2`；`aapt` 核对 `com.spektralabcam.android` / `1063` / `1.4.45` / 「SpekLab相机」；`apksigner` 证书 `a11fc44c…3713cc34b`。归档 `C:\dev\rel\speklabcam-1.4.45-lut-merged.apk`。
- **待真机复测**：① 智能配方模式走一遍原流程，确认 1.4.44 的点对焦定位与冲印通知进度未回退；② 设置里切到 LUT 模式，导入 `.cube` 看预览无亮点、显示条带与导出都套得上 LUT；③ LUT 模式下「调色 → 测光」只有开关+方法下拉、开胶片模拟时测光药丸消失；④ 工具箱只剩「裁剪/重置/复制调色」，复制调色页无名称/描述/存为配方三块，勾选项只有六组。
- 遗留：lut 分支 `feat/lut-coreswap` 保留做对照，未删；main 与 archive 仍未合并；4 个 presets json 仍未跟踪。

## 1.4.46 / 1064（2026-12-10）修复导出成片未带 LUT 效果

- **根因**：LUT 在 `Grade` 末尾统一收尾叠加（`gradeAt` 末端 `applyLut`、`nativeRows`/`nativeArgbRows` 末端 `applyLutToSamples/Pixels`），预览路径不走身份闸门所以能看到 LUT；但导出链路判断「是否需要过调色」时，`ColorPipeline.Grade.isIdentity` 只核对白平衡/曝光/对比度/亮度/高光/阴影/黑白点/饱和度/色彩平衡/曲线/色彩调节/混色器/色轮/暗角，**没有计入已挂载的 `lut` 与 `lutAmount`**。LUT 模式下胶片/相纸被中性化、各级滑块归零，于是 `isIdentity=true`，四条导出行写入器走直通快路、完全绕过挂 LUT 的收尾方法：`Rgba16Strips.kt`（JPEG/PNG 流式条带，`Rgba16Bitmap.convert` 复用）、`FinishedRgba16Source.kt`（全画幅裁剪）、`OutputConvertedSource.kt`（色彩空间转换层）、`TiffWriter.kt`（`grade?.takeUnless { it.isIdentity }` 把 grade 置空）。结果是预览有 LUT、导出成片没有。
- **改动**：
  - `ColorPipeline.kt`：`isIdentity` 在既有全中性条件之外追加 `&& (lut == null || lutAmount <= 0f)`。无 LUT 时谓词仍为 identity，行为不变；挂了非零 LUT 时四条导出行都走带 LUT 收尾的 `gradeAt/nativeRows/nativeArgbRows`。`grade()` 私有身份早退分支不带 LUT，但被外层 `gradeAt` 包了 `applyLut`，无需改。
  - `engine/host/RenderHostService.kt`：`onStartCommand` 开头补 `LutResolver.attach(applicationContext)`。宿主是独立 `:render` 进程，`TheiaRoot` 的 Compose 初始化跑不进去，`LutResolver.app` 为 null；当前三条 VM 导出（单张/批量/自动）`publish` 均为 null、在主进程 IO 编码未暴露，但宿主 ENCODE 阶段（`publish != null` 分支）会解析不到表，先补上这层加固。
- **序列化核对**：`EditSnapshot` 直接封 `EditorParams.toJson()`，`lut_id`/`lut_amount` 在参数序列化与反序列化里都有，快照不丢 LUT 选择；`EditorGrade.from` 与预览 `grade()` 都经 `LutResolver.resolve(p.lutId)` 取表；自定义 `.cube` 落 `filesDir/luts/<id>.cube`、索引 `luts.json`，同 UID 跨进程可读。
- **改动文件**：`engine/ColorPipeline.kt`、`engine/host/RenderHostService.kt`；`app/build.gradle.kts`：versionCode 1063→**1064**，versionName 1.4.45→**1.4.46**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,650,236 B，SHA-256 `50755E6D96C35E20082A7BCFDD4AECEE724B2D5F98C0546ACB0CD6729E3C3E91`；`aapt` 核对 `com.spektralabcam.android` / `1064` / `1.4.46` / 「SpekLab相机」；`apksigner` 证书 `a11fc44c…3713cc34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.46-arm64-release-signed.apk`。
- **待真机复测**：LUT 模式挂一张 `.cube`，导出一张成片，与预览/原片三方对照，成片应带 LUT 调色；JPEG/PNG/TIFF 三种格式与单张/批量/自动三条路径都在谓词修正覆盖范围内。
- 遗留：尼康点对焦坐标错位未闭环；冲印通知进度改造待目视验收；main 与 archive 未合并；4 个 presets json 仍未跟踪；进程回收恢复待后台长跑。

## 1.4.47 / 1065（2026-12-10）复制调色分组补 LUT 滤镜、日期样式独立成组、默认全选

- **需求**（LUT 模式「复制调色」菜单）：① 之前复制不带套用的 LUT 滤镜；② LUT 模式不能套片边，末项「片边与日期样式」应只保留日期；③ 两种模式菜单除「构图与旋转」外默认全选。
- **改动**：
  - `core/model/EditTemplate.kt`：`EditGroup` 新增 `LUT("lut", setOf("lut_id", "lut_amount"))`（排在光线之前）与 `DATE("date", …date_imprint_*)`；LUT 模式用 `DATE` 取代胶片链路的 `FRAME`，只复制日期后背、不带 overscan 片边字段。`lut_amount` 入 0..100 取值校验。
  - 默认集合：胶片配方 `DEFAULT` 除 `GEOMETRY` 外全选（`FRAME` 随配方走，剔除新增的 `LUT/DATE`）；数字调色 `LUT_COPY_DEFAULT = LUT_COPY_GROUPS - GEOMETRY`，即 LUT 滤镜/光线/曲线/颜色/暗角/日期样式默认全选，构图与旋转默认不选。
  - `EditToolsSheet.kt`：可见分组按模式过滤（胶片模式隐藏 `LUT/DATE`，数字调色模式只显示 `LUT_COPY_GROUPS`）；新增两组的文案与图标映射（LUT→Filter，DATE→CalendarMonth）；分组提示语改为「构图与旋转默认不选」。
  - `strings.xml`：新增 `edit_group_lut`「LUT 滤镜」、`edit_group_date`「日期样式」。
- **复制链路**：`capture`/`applyTo` 按组字段通用搬移，`lut_id`/`lut_amount` 走既有快照序列化通道，无需另写迁移；同机自定义 `.cube` 随参数带到目标照片。
- **改动文件**：`core/model/EditTemplate.kt`、`feature/editor/ui/EditToolsSheet.kt`、`res/values/strings.xml`；`app/build.gradle.kts`：versionCode 1064→**1065**，versionName 1.4.46→**1.4.47**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。产物 53,651,059 B，SHA-256 `6D66B1B9BF52E87D49EDB1FB65D5AFD492E0B663E55D4D13A1C0DDC72F28488A`；`aapt` 核对 `com.spektralabcam.android` / `1065` / `1.4.47` / 「SpekLab相机」；`apksigner` 证书 `a11fc44c…3713cc34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.47-arm64-release-signed.apk`。
- **待真机复测**：① LUT 模式复制调色菜单首项为「LUT 滤镜」（在光线之上），勾上后目标照片带上同一 LUT 与强度；② 末项显示「日期样式」，不带片边选项；③ 两种模式进菜单时除「构图与旋转」外均为勾选；④ 胶片模式配方菜单不出现 LUT 滤镜/日期样式两组。
- 遗留：1.4.46 导出 LUT 成片效果待三方对照；尼康点对焦坐标错位未闭环；通知进度待目视验收；4 个 presets json 仍未跟踪。

## 1.4.48 / 1066（2026-12-10）拉直旋转改走会话绑定单应矩阵，按 Lightroom 口径填满裁剪

- **需求**：旋转/拉直后按原图比例自动裁掉空角（口径 A：填满、接受边缘少量被裁）；滑杆拖动实时重算；结果写回编辑参数并随 sidecar 持久化。
- **根因**：原生 `node_geometry` 把斜旋转落进与裁剪框同尺寸的固定画布，仿射映射外的源区域按零填充（Vulkan zero-fill），旋转后四角留空边；引擎 `.so` 不可重编，固定画布内没有填满缩放档位。
- **改动**：复用既有透视校正的会话绑定通道（`NativeSceneSession` 打开时把 3×3 逆单应矩阵随源像素一起交给 `spk_open`，预览与导出同一条链路）：
  - `core/geometry/Perspective.kt`：`make` 增加 `rotationDeg` 参数，正向链扩为 `K·Rθ·Rx·Ry·K⁻¹`；填满沿用既有四角入源二分搜索 `fill`，保证输出四角都能在源图内取到样、不再出空角。`preview` 同步把旋转传给裁剪工作区位图，所见即所得。
  - `engine/NativeSceneSession.kt`：`Binding` 增 `rotation` 字段，`required` 计入非零旋转；解析 `android_rotation`（限 -45..45）；`engineJson` 剥离 `android_*` 与 `geometry_rotation_deg`，避免绑定矩阵与引擎几何节点各转一次。`open` 把透视+拉直合并后的逆矩阵传给原生打开。
  - `core/model/EditorParams.kt`：`baseJson` 在非零旋转时附 `android_rotation`；`geometry_rotation_deg` 仍写引擎 JSON，仅绑定会话路径剥离。
  - `feature/editor/EditorViewModel.kt`：进裁剪工作区时把 `rotationDeg` 一并交 `Perspective.preview`。
- **改动文件**：`core/geometry/Perspective.kt`、`engine/NativeSceneSession.kt`、`core/model/EditorParams.kt`、`feature/editor/EditorViewModel.kt`；`app/build.gradle.kts`：versionCode 1065→**1066**，versionName 1.4.47→**1.4.48**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,651,050 B，SHA-256 `F43F91FD231523ECDD302DB66F8DB1EBBDB198D2A9B16C173727FA7122FF4E73`；`aapt` 核对 `com.spektralabcam.android` / `1066` / `1.4.48` / 「SpekLab相机」；`apksigner` 证书 `a11fc44c…3713cc34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.48-arm64-release-signed.apk`。
- **真机预览复测（PLJ110，1.4.48/1066）**：扶梯场景拖滑杆到 +13.4°、+29.6°、-34.3°，画面随拖动实时重算、四边满幅、四角无零填充黑边，中心构图随角度放大（填满裁剪生效）；复位回 +0.0° 构图复原；logcat 无 FATAL / AndroidRuntime 异常。
- **用户出片闭环（实测通过）**：① 拉直后导出成片与预览一致、无空角；② 退出程序再打开，上次旋转角度仍在；③ 重新调角度或复位都会从原图重新计算旋转/填满裁剪，再次导出仍与预览一致，应用重启后每次都能从原图重算。
- **裁剪回写结论（方案 A 维持）**：不把填满后的中心裁剪显式回写 `cropX/Y/W/H`——只持久化 `rotationDeg`，填满缩放作为派生变换每次开图/重渲染时由 `Perspective.make` 实时重算；实测预览、导出、重启、复位四条链路一致，旧裁剪框无需改写。
- **组合场景回归（实测通过）**：旋转叠加手动自由裁剪、旋转叠加透视校正，表现与纯拉直一致，预览/导出对齐、无跳变无空角；90° 转向、翻转未回退。拉直填满链路至此全部闭环。
- 遗留：顺/逆时针方向按日常使用直觉，若后续发现镜像反向再翻 Rθ 的 sin 符号；尼康点对焦坐标错位未闭环；1.4.46 导出 LUT 三方对照挂账；4 个 presets json 仍未跟踪。

## 1.4.49 / 1067（2026-12-11）复制调色目标默认空选，不再预选其余全部照片

- **背景**：批量导出复测中，用户反馈未点「复制调色 / 复制编辑设置」，成片却出现跨片效果。静态排查：批量导出链路本身不调用任何跨片写入；唯一活着的跨片入口是编辑页复制调色（`previewEditTransfer → applyEditTransfer → saveBatch`），需两步确认、导出期间被 `canTransferEdits` 禁用。
- **发现的易误触点**：复制调色进入目标页时，默认把除当前片外的其余照片**全部预选**为待套用对象（`chooseTemplate(copy = true)`）；导出页按钮文案是「复制编辑设置」，实际打开的正是这套默认全选的复制面板，容易被误认为导出时自动同步。
- **改动**：`feature/editor/ui/EditToolsSheet.kt`：`chooseTemplate` 复制到其他照片时 `targetKeys` 由「其余全部照片」改为**空列表**；用户需在目标页逐行勾选，或手动点「全选」后才会套用。目标页原有的全选 / 清空 / 逐行勾选保持不变；单张套配方（`copy = false`）仍只作用当前片。
- **改动文件**：`feature/editor/ui/EditToolsSheet.kt`；`app/build.gradle.kts`：versionCode 1066→**1067**，versionName 1.4.48→**1.4.49**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,651,044 B，SHA-256 `7BB2A087C98DB1C28A56A91B83FFF08E1012CE36B970D43EC1DB2E8D95AC19A0`；设备核对 `com.spektralabcam.android` / `1067` / `1.4.49`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.49-arm64-release-signed.apk`。
- **待真机复测**：不进复制面板直接批量导出，确认各片只出自己的 LUT / 测光；若目标片仍丢 LUT 或 JPG 过曝，则问题在侧车落盘时机或成片 Grade 曝光重建（`EditorGrade.from` 未带 `exposureEv / meterEv`），另行定位。

## 1.4.50 / 1068（2026-12-11）批量导出按片重测光，成片 Grade 补回手动补偿与测光 EV

- **背景**：两组受控 A/B 复测（JPG+RAW、两 RAW）证实：批量导出时**当前片用内存实时参数，其余每张读自己侧车快照**，不存在跨片复制；LUT 等持久字段随侧车正确保留。唯独旁路 RAW 的自动测光校正只缓存在开图会话内存（`meteringEvs`），不落侧车，批量目标片既不重走开图、导出链路也不再测光，于是目标片丢掉测光增益；同时成片 `EditorGrade.from` 曝光只取 `gradeExposure`，手动补偿 `exposureEv` 与测光 `meterEv` 在成片里同样被丢。
- **改动**：
  1. 测光算法从 ViewModel 抽到共享对象 `engine/AutoMetering.kt`（三档 EV：均衡 / 保护高光 / 保护阴影，±3EV 限幅，口径与预览一致），预览与导出共用。
  2. 导出协调器 `ExportCoordinator.run` 在冻结请求前，对满足「RAW + `autoMetering` + `filmOff`」的片子半分辨率解码线性源**按片重测**一次测光 EV；解码 / 测光失败回 0 不阻断导出，取消异常原样上抛。
  3. `ExportFrameRequest` 新增 `meterEv` 字段（schema 6→7，旧任务反序列化回 0），随请求冻结到成片；本地兼容路径与隔离 host 编码路径都读这个值。
  4. `EditorGrade.from` 曝光指数改为 `gradeExposure + exposureEv + meterEv`，与预览 `grade()` 同口径；手动曝光补偿在成片里不再丢失。
- **改动文件**：`engine/AutoMetering.kt`（新增）、`feature/editor/EditorViewModel.kt`、`core/model/ExportFrameRequest.kt`、`data/export/ExportCoordinator.kt`、`engine/EditorGrade.kt`、`data/export/FinishedPhoto.kt`；`app/build.gradle.kts`：versionCode 1067→**1068**，versionName 1.4.49→**1.4.50**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,651,051 B，SHA-256 `1DEDED1BD9DCA768DBB48DAF96C9EB184C1E9A8231796BD9EE0BF3FF185D4427`；设备核对 `com.spektralabcam.android` / `1068` / `1.4.50`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.50-arm64-release-signed.apk`。
- **待真机复测**：两 RAW（一张挂 LUT + 测光、一张都关）分别在两个窗口批量导出，目标片应带上自己的测光校正；单张导出手动曝光补偿应生效。JPG 目标片过曝属另一处独立问题（侧车胶片残留未中性化 / host 会话残留两候选），本版未动，继续挂账取证。

## 1.4.51 / 1069（2026-12-11）旁路目标片进导出前补胶片中性化 + 导出参数审计日志

- **背景**：1.4.50 装机复测未闭环——旁路/LUT 模式下目标 RAW 仍丢测光校正、JPG 目标片仍过曝；胶片模拟模式正常。1.4.50 的按片重测光与 Grade 补 EV 已接通到代码，但运行时取值是否如预期、侧车是否残留胶片字段，release 包不可 run-as、缓冲日志已轮转，缺现场证据。
- **改动**：
  1. data/export/ExportCoordinator.kt：目标片参数取出后，若 ilmOff（数字旁路/LUT）则与开图会话 openPhoto 一致先 
eutralizeFilmForLut()，清掉侧车可能残留的胶片库存/颗粒/光晕/预闪/放大曝光/滤色偏移/宽容度/EDR/滤镜，几何、片边、日期、调色、曝光保留；中性化后重新冻结快照进请求。
  2. 协调器与 FinishedPhoto.prepare 各加一条 SpkExport 只读审计日志：逐片打出 raw/filmOff/autoMetering/method/autoExposure/exposureEv/gradeExposure/printExposure/preflash/latitude/halation/edr/filter/shift/film/paper/lut/lutAmt/meterEv，以及成片 grade 曝光指数。
- **改动文件**：data/export/ExportCoordinator.kt、data/export/FinishedPhoto.kt；pp/build.gradle.kts：versionCode 1068→**1069**，versionName 1.4.50→**1.4.51**。
- **编译**：gradle :app:assembleRelease --offline BUILD SUCCESSFUL（未排除 generateMaterialCatalog）。产物 53,651,048 B，SHA-256 FFB35D3E9ABD2CAC054DA6C4BC4A150E235F3C2D77BC0C8B55538A70E1717246；设备核对 com.spektralabcam.android / 1069 / 1.4.51。归档 C:\dev\rel\自动冲印\speklabcam-1.4.51-arm64-release-signed.apk。
- **待真机复测取证**：清空日志后在旁路模式各跑一遍两 RAW、JPG+RAW 批量导出，回读 SpkExport 审计行，核对目标片 meterEv 是否非 0、胶片残留字段是否已清零；若 RAW 仍暗而日志 meterEv=0，再查重测光解码是否被吞；若 JPG 仍过曝而日志残留字段已清，转向 host 会话状态残留。

## 1.4.52 / 1070（2026-12-11）批量导出目标片在 LUT 模式下补胶片中性化兜底（取证定位）

- **取证**：临时把 release 置为 `isDebuggable=true`（读完私有库即还原），run-as 拉取 `filesDir/export-jobs/*.json` 导出台账与 `photo-library/saved-photos.db` 侧车。台账逐片冻结了 raw/filmOff/autoMetering/method/meterEv 与完整 edit。
- **根因**：06:56 那批目标片（飞机 RAW `IMG20261129141811.dng`、建筑 JPG `IMG20261210094344.jpg`）请求里 `film_off` 缺省（false）、挂的是上一轮胶片模式残留配方（`kodak_vision3_250d` + `kodak_2383`，颗粒/光晕/眩光/DIR/片边全开，无 LUT），`meter_ev=0`。批量导出目标片走 `EditStore.load` 直读侧车，**没有复刻 openPhoto 在 LUT 模式下的 `neutralizeFilmForLut()` 兜底**；协调器又只在已 `filmOff=true` 时才中性化、测光门控也要求 `filmOff`。于是残留胶片配方的目标片被带进 native 胶片链路（胶片库存 + 相纸 + 颗粒光晕片边），旁路测光被跳过：RAW 偏暗偏色、JPG 过曝裁切。后续 07:09 批次侧车已被开图会话中性化落盘，同片就恢复正常，佐证是侧车残留路径而非成片 Grade 链路问题。
- **改动**：`feature/editor/EditorViewModel.kt` `batchExport()`：批量取快照时，若当前为 LUT 模式（`UiPrefs.isLutMode`），对 `EditStore.load` 读回的目标片参数就地 `neutralizeFilmForLut()`（与开图会话 2715 行同口径，几何/片边/日期/调色/曝光/LUT 选择保留）；缺记录兜底 `ensureSmartParams` 一路同样中性化后再 `EditSnapshot.capture`。胶片模式不动侧车配方。
- **改动文件**：`feature/editor/EditorViewModel.kt`；`app/build.gradle.kts`：versionCode 1069→**1070**，versionName 1.4.51→**1.4.52**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。本包为**可调试审计包**（`isDebuggable=true`，体积 60,733,734 B，SHA-256 `D0F40726988322EDB216522BF961D02641938B23A3B0C6D79CB50E9FAEA9B110`），已装机 PLJ110（1070 / 1.4.52，flags 含 DEBUGGABLE）。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.52-arm64-release-signed.apk`。
- **挂账**：① 最终发布前必须把 `isDebuggable` 还原为 false 并重测体积 / 哈希；② 组二竖幅建筑 RAW 测光本就关闭（`auto_metering=false`，meterEv=0），其暗剪影是否符合胶片模式口径，仍需同片胶片模式对照才能判定；③ TableExportSession（联系表）目标片侧车未走本次 LUT 中性化，待评估；④ 4 个 presets json 仍未跟踪，提交只走显式路径。
- **待真机复测**：LUT 模式下把「胶片模式时存过配方的老片」与当前片一起批量导出，确认目标片进旁路、不再带胶片库存/颗粒/光晕/片边，RAW 目标片带上测光校正、JPG 目标片不过曝；回读 `SpkExport` 审计行核对 filmOff=true、残留字段清零。

## 1.4.58 / 1077（2026-12-11）导出开始 / 完成 / 失败横幅提醒（后台化第一批）

- **背景**：后台化分批实施，第一批只做通知横幅。原有常驻进度通知（`theia-export`，LOW）保持不变；用户不下拉通知栏也要能确认任务已经开始运行，结束或失败时有横幅提示。真正的后台服务化（熄屏 / 锁屏 / 切应用 / 来电不中断）与桌面角标留到后续批次。
- **改动**：
  1. `engine/host/ExportNotification.kt`：新增独立横幅渠道 `theia-alert`（IMPORTANCE_HIGH 但静音、不震动、暂不挂角标），三个槽位开始 109 / 完成 110 / 失败 111；提供 `alertStart / alertDone / alertFail` 接口。完成、失败自动收起开始条；`cancel()` 只清常驻进度条与开始条，完成 / 失败横幅保留在通知栏供回看。
  2. `feature/editor/EditorViewModel.kt`：单张导出、失败重试、自动冲印、批量导出、联系表五条链路在开始 / 成功 / 失败节点接横幅；取消（`ExportCancelled` / `CancellationException`）不弹失败横幅。自动冲印取到第一张才弹开始条，本轮出片 `>0` 才弹完成条，单张失败跳过、不弹失败横幅。
  3. `res/values/strings.xml`：新增「导出提醒」渠道名与「开始冲印 / 冲印完成 / 冲印未完成」三个标题。
- **改动文件**：`engine/host/ExportNotification.kt`、`feature/editor/EditorViewModel.kt`、`res/values/strings.xml`、`app/build.gradle.kts`：versionCode 1076→**1077**，versionName 1.4.57→**1.4.58**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,669,152 B，SHA-256 `AC115DA638B5C5D7DAE0B3E2C5ED224AB9DF3B4434EBD1F63DB6BEE067217B74`；设备核对 `com.spektralabcam.android` / `1077` / `1.4.58`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.58-arm64-release-signed.apk`。
- **待真机复测**：分别跑单张导出 / 批量导出 / 自动冲印 / 联系表，确认开始时顶部弹静音横幅、完成弹「冲印完成」、失败弹「冲印未完成」；取消导出不弹失败横幅；横幅点击能回主界面。新渠道 `theia-alert` 在首次跑导出时懒建。
- **挂账**：后台流水服务化（第二批，核心高风险）、联机保活对齐（第三批）、桌面角标剩余张数口径（出一张减一、清零消除）未做；4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.59 / 1078（2026-12-11）后台化第二批 B1：编排迁出 viewModelScope + 主进程保活前台服务

- **背景**：第一批只补了通知横幅。本批解决「切应用 / 锁屏息屏 / 来电时主进程被冻结或 CPU 休眠，导出编排协程被取消」的问题。此前六条导出 / 冲印链路的编排协程全部挂 `viewModelScope`，ViewModel 随界面销毁即被取消；主进程也没有业务级常驻作用域或保活前台服务（`:render` 渲染进程的 RenderHostService 只保像素渲染，不承载编排）。
- **改动**：
  1. `engine/host/BackgroundScope.kt`（新）：进程级常驻作用域单例，`SupervisorJob() + Dispatchers.Main.immediate`，调度口径沿用原 `viewModelScope` 默认的 Main.immediate；`launch` 回传 `Job` 以接 `invokeOnCompletion`。不随 Activity / ViewModel 销毁而取消。
  2. `engine/host/ExportService.kt`（新）：主进程保活前台服务。引用计数 `AtomicInteger`，`begin` 计数 +1 并 `startForegroundService`，`end` 计数 -1、归零释锁自停；持 PARTIAL WakeLock（`SpekLab:Export`，非参考计数）；前台通知复用常驻进度渠道 `theia-export` / id 106，类型按 SDK 分支 mediaProcessing（35+）/ dataSync（29–34）/ 直接 startForeground（以下）。`begin`/`end` 包 `runCatching`，后台受 FGS 启动限制时退化为不保活，不中断链路。
  3. `AndroidManifest.xml`：注册 `engine.host.ExportService`，`exported=false`，`foregroundServiceType="mediaProcessing|dataSync"`，`stopWithTask="false"`。
  4. `feature/editor/EditorViewModel.kt`：单张导出、失败重试、联系表、自动冲印、批量导出、`runExportAction`（DI/尺寸/色彩空间等导出动作）六条链路由 `viewModelScope.launch` 迁到 `BackgroundScope.launch`；每条链路在拉取渲染宿主成功后 `ExportService.begin(app)`，任务完成（`invokeOnCompletion` 或 finally）`ExportService.end(app)` 配对。
- **改动文件**：`engine/host/BackgroundScope.kt`（新）、`engine/host/ExportService.kt`（新）、`AndroidManifest.xml`、`feature/editor/EditorViewModel.kt`、`app/build.gradle.kts`：versionCode 1077→**1078**，versionName 1.4.58→**1.4.59**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,669,174 B，SHA-256 `C9C9A8BF5850867D04F99702491469FF601BB5B9921CFC2BCEAE671D80A7A211`；设备核对 `com.spektralabcam.android` / `1078` / `1.4.59`，arm64-v8a，非 debuggable（flags=0x0），证书 SHA-256 `a11fc44c…34b`，firstInstallTime 2026-11-24 11:49:04 不变，POST_NOTIFICATIONS granted=true。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.59-arm64-release-signed.apk`。
- **待真机复测**：分别跑单张导出 / 批量导出 / 自动冲印 / 联系表 / DI 动作，任务进行中切到别的应用、锁屏息屏、切回、来电话（有线联机相对稳，无线联机受基带/Wi-Fi 共存影响另说），确认编排继续推进、常驻进度条与横幅不中断、完成后保活服务自停；取消链路通知与横幅口径与第一批一致。
- **B1 边界（未做，留后续批次）**：块内仍引用 ViewModel 上的引擎会话、预览线性图、当前 URI、侧车参数、exif 与取消标志；若 Activity 被系统回收销毁，`onCleared` 仍会关引擎，在跑导出不能跨销毁续跑——会话与状态上移到进程级属 B2；台账未完成条目的进程重启自动续跑、联机 PTP 单例与保活对齐属 B3；桌面角标剩余张数口径未做。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.60 / 1079（2026-12-11）后台化 B1.5：前台类型对齐 dataSync + startForeground 容错 + 后台限制引导通知

- **取证结论**：B1 复测批量导出切后台 / 换应用 / 锁屏后挂起、回界面才继续。现场 dumpsys：两进程 AOSP 层 `isFrozen=false`、`cached=false`、adj=200、procState=FGS，前台服务与 WakeLock 均成立；但 `mCurSchedGroup=2`（后台调度组，前台服务本该在组 1）、ColorOS `mUxState=1`，且本应用不在电池优化白名单；两进程全部线程睡眠、CPU≈0。判断主因是 ColorOS 后台行为限制把「无可见界面的前台服务」丢入后台调度组降频，主线程上的跨进程回调被延迟派发；应用层 Main 回调耦合为放大因素。用户手动在「设置 > 电池 > 省电设置 > 应用耗电管理」把 SpekLab 设为「完全允许后台行为」后，批量导出（锁屏 / 切应用 / 刷抖音）、自动冲印、相机联机复测全部通过，链路本身无硬阻塞。非回归：自动冲印 drain 首版起就挂 viewModelScope，后台化本就欠账。
- **改动**：
  1. 前台类型统一为 `DATA_SYNC`：`ExportService` 与 `RenderHostService` 的 35+ 分支由 `MEDIA_PROCESSING` 改为 `DATA_SYNC`（与已验证可后台保持调度的联机 TetherService 一致；mediaProcessing 在 Android 14+ 可见性 / 启动限制更严）。Manifest 两个服务的 `foregroundServiceType` 同步去掉 `mediaProcessing`，只留 `dataSync`。
  2. `startForeground` 包 `runCatching` + `Log.w`：偶发被框架拒绝时不再抛崩服务，留日志排查（此前 ExportService `startForegroundCount:0`，疑似调用未被框架计入且无容错）。
  3. 后台限制一次性引导通知：`ExportService.onStartCommand` 用 `PowerManager.isIgnoringBatteryOptimizations` 检测，未放行则发通知（id 112，走 `theia-export` 渠道，autoCancel，只发一次，SharedPreferences `export/battery_hint_sent` 标记）；深链优先 `ACTION_APPLICATION_DETAILS_SETTINGS`（包名 data），解析不到回退 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`；检测异常按已放行处理，不打扰。
- **改动文件**：`engine/host/ExportService.kt`、`engine/host/RenderHostService.kt`、`AndroidManifest.xml`、`res/values/strings.xml`（新增 `export_battery_hint_title / export_battery_hint_body`）、`app/build.gradle.kts`：versionCode 1078→**1079**，versionName 1.4.59→**1.4.60**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,670,109 B，SHA-256 `215AADCE0D388EC76B7E815D4E092A6B6244ECF5B9BF034B3A4D8D41A04C3F20`；设备核对 `com.spektralabcam.android` / `1079` / `1.4.60`，arm64-v8a，非 debuggable（flags=0x0），证书 SHA-256 `a11fc44c…34b`，firstInstallTime 2026-11-24 11:49:04 不变，POST_NOTIFICATIONS granted=true。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.60-arm64-release-signed.apk`。
- **待真机复测**：保持「完全允许后台行为」，复跑批量 / 自动冲印 / 联机，确认前台通知仍挂、完成后服务自停；在未放行（智能优化）状态下首次跑导出，确认只弹一次引导通知、点击能跳到应用耗电详情页；切后台后不再出现回界面才续跑。
- **本批保守未做（留后续）**：回包 / 绑定回调从主线程 Looper 挪独立 HandlerThread、BackgroundScope 编排脱离 Main 调度器（改动面大、当前放开限制后复测已通过，待受限机型复测再上）；B2 引擎会话 / 预览像素 / 参数侧车 / 取消标志上移进程级、导出与预览恢复解耦；B3 台账未完成条目进程重启续跑、联机保活对齐；桌面角标剩余张数口径。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.61 / 1080（2026-12-11）后台受限引导横幅改走 alert 渠道 + 恢复单次锁

- **背景**：1.4.60 复测一次性引导通知几次都没见到。dumpsys 定位根因：引导条原走 `theia-export` 渠道（mImportance=3、mShowBanner=false），只在通知栏静默、不弹 heads-up；能弹横幅的 `theia-alert`（importance=4、showBanner=true）没被用上。另取证：ColorOS「完全允许后台行为」不写进 AOSP Doze 白名单，`isIgnoringBatteryOptimizations` 在设备上仍返回 false，若不做单次锁，会在已放行后每次任务都重复弹横幅打扰。
- **改动**：
  1. `engine/host/ExportNotification.kt`：新增 `ALERT_BATTERY=112` 槽位；`alertBatteryHint(context, contentIntent, body)` 走 `theia-alert` 高重要性横幅渠道（静音、不挂角标），autoCancel、onlyAlertOnce=false；`dismissBatteryHint(context)` 放行后收起旧引导条。
  2. `engine/host/ExportService.kt`：受限分支改调 `alertBatteryHint`（不再走静默 export 渠道）；恢复一次性单次锁（SharedPreferences `export` / `battery_hint_sent_v2`，作废旧 v1 锁，避免 release 非 debuggable 下 run-as 清不掉旧锁导致横幅永不弹出）；已放行调 `dismissBatteryHint`；检测异常按已放行处理，不打扰。
- **改动文件**：`engine/host/ExportNotification.kt`、`engine/host/ExportService.kt`、`app/build.gradle.kts`：versionCode 1079→**1080**，versionName 1.4.60→**1.4.61**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,670,125 B，SHA-256 `5BD48BB93A5830777446EAB565F3724CB965199BE3DFB75EDE27E493EDDA6429`；设备核对 `com.spektralabcam.android` / `1080` / `1.4.61`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`，firstInstallTime 2026-11-24 11:49:04 不变。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.61-arm64-release-signed.apk`。
- **待真机复测**：把后台档位切回「智能优化后台运行」，跑一次批量导出，确认顶部弹「后台冲印可能被系统暂停」横幅、点击能跳到应用详情 / 电池优化页；再切回「完全允许后台行为」跑导出，旧引导条收起、不重复弹。
- **硬边界（不变）**：ColorOS「智能优化 / 限制后台」档位把前台服务丢入后台调度组降频，标准 API 读不到、应用层无法内部对抗；前台服务 + WakeLock + dataSync 已是应用侧上限，只能靠横幅引导用户手动选「完全允许」。
- **挂账**：TetherService 自带引导通知仍走 LOW 渠道（同样不弹横幅，本轮未动）；B2 引擎会话 / 状态上移进程级；B3 台账自动续跑 + 联机保活对齐；桌面角标剩余张数口径。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.62 / 1081（2026-12-12）B3-1 联机服务对齐加固：startForeground 容错 + 引导改横幅渠道

- **背景**：B1.5 给导出 ExportService 补过的两道加固，联机 TetherService 漏了：① `startForeground` 未包容错，偶发被框架拒绝会抛崩服务；② 联机省电引导通知走 `tether` 渠道（IMPORTANCE_LOW、showBanner=false），只在通知栏静默、不弹顶部横幅，和 1.4.61 修复前的导出引导同一问题。B3-2（台账中断条目进程重启自动续跑）、B3-3（联机进程死后自动重连）按既定口径挂账：断线只通知不自动重连，强杀后未完成条目仍需手动重试。
- **改动**：
  1. `engine/host/ExportNotification.kt`：抽出通用 `alertHint(context, notificationId, title, body, contentIntent)`，走高重要性 `theia-alert` 横幅渠道、静音、不挂角标；`alertBatteryHint` 改为复用该方法（槽位 112 不变）。
  2. `data/tether/TetherService.kt`：`startForeground` 包 `runCatching` + `Log.w(TAG, ...)`，偶发被拒不崩服务；省电引导通知（槽位 108）改走 `ExportNotification.alertHint`（theia-alert 横幅），深链仍为电池优化设置页；引导单次锁键名换 `battery_hint_sent_v2`，作废旧锁；补 `TAG` 常量。常驻联机通知（槽位 107）仍走 `tether` LOW 渠道静默刷新。
- **改动文件**：`engine/host/ExportNotification.kt`、`data/tether/TetherService.kt`、`app/build.gradle.kts`：versionCode 1080→**1081**，versionName 1.4.61→**1.4.62**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,670,109 B，SHA-256 `F963D2B6277104C110129E798D59AA23829383CE79BCF15B2F0A6A4866B4CDD9`；设备核对 `com.spektralabcam.android` / `1081` / `1.4.62`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`，firstInstallTime 2026-11-24 11:49:04 不变。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.62-arm64-release-signed.apk`。
- **待真机复测**：未放行省电列表下进入联机，确认顶部弹「联机在锁屏后容易被断开」横幅、点击跳电池优化页；联机常驻通知静默刷新；联机中切后台/锁屏保活不中断（沿用 B1 已验证口径）。
- **挂账**：B3-2 台账中断条目自动续跑（进程强杀/崩溃后回应用户手动重试）；B3-3 联机 PTP 单例进程死后自动重连（口径：断线只通知）；B2 系列（引擎会话/预览像素上移）暂缓；桌面角标剩余张数口径未做。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.63 / 1082（2026-12-12）桌面角标：批量导出剩余张数

- **背景**：B2 系列其余项（引擎会话/预览像素上移）暂缓；本批只补通知层角标。需求：批量导出时桌面 launcher 图标角标显示剩余未出片张数，出一张减一，清零后角标消除。纯通知层增量，不改导出 / 自动冲印 / 联机 / 保活链路。
- **改动**：
  1. `engine/host/ExportNotification.kt`：`theia-export` 渠道显式 `setShowBadge(true)`；`update()` 在批量模式（current/total 非空）算剩余 `total - current + 1`（当前这张仍算未完成），常驻通知 106 `setNumber(剩余)`；逐张模式不挂数字；`buildProgress` 增加 `badgeNumber` 入参，剩余为 0 不设数字。任务结束 `cancel(106)` 移除通知，角标随之消除。
  2. 自动冲印为动态流水、无固定总数，本批角标只保留红点，剩余数字口径后续再补。
- **改动文件**：`engine/host/ExportNotification.kt`、`app/build.gradle.kts`：versionCode 1081→**1082**，versionName 1.4.62→**1.4.63**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL（未排除 `generateMaterialCatalog`）。产物 53,670,105 B，SHA-256 `68D510DFDC8A184B224296E8B13F140EFA49BCB0462FA9BB17203C9DE87C17B8`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.63-arm64-release-signed.apk`。**装机核验待设备在线**（本轮 mdns/USB 均未枚举到设备）。
- **待真机复测**（与 1.4.62 B3-1 一起）：批量导出 N 张，桌面图标角标先显示 N，每出一张减一，全部完成后角标消除；逐张导出不挂数字；launcher 不支持自定义数字时至少显示红点（角标数字显示随厂商 launcher 能力而定）。
- **挂账**：自动冲印剩余张数角标数字；B3-2 台账自动续跑、B3-3 联机自动重连；B2 系列暂缓。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.64 / 1083（2026-12-12）常驻通知标题去掉应用名

- **背景**：真机复测反馈，通知栏常驻进度条标题「SpekLab相机 正在冲印 3/7」里应用名重复、太长；要求只留「正在冲印 x/y xx%」与进度条。桌面角标在这台 ColorOS 上仍未显示，本轮先收口标题，角标根因继续取证。
- **改动**：
  1. `res/values/strings.xml`：`export_host_title` 由「SpekLab相机 正在冲印」改为「正在冲印」；ExportService / RenderHostService / ExportNotification 三处常驻通知共用该文案，一处收敛。
  2. 批量进度正文仍为「x/y，xx%」，进度条不变；开始/完成/失败横幅标题（开始冲印 / 冲印完成 / 冲印未完成）不动。
- **改动文件**：`res/values/strings.xml`、`app/build.gradle.kts`：versionCode 1082→**1083**，versionName 1.4.63→**1.4.64**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。产物 53,670,100 B，SHA-256 `03C36E42F42F6F6C751360B4D1B897FC1ED6B1F8E90E8870E9FFF98CFD6E5C4D`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。已装机 PLJ110，firstInstallTime 2026-11-24 11:49:04 不变。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.64-arm64-release-signed.apk`。
- **角标取证（进行中）**：全局 `notification_badging=1`（开）；`theia-export` 渠道 `mShowBadge=true`，但常驻通知为 ongoing 前台服务通知，疑被 ColorOS 桌面排除在角标聚合外；`mSupportNumBadge=false` 为全机型渠道默认字段，非个例。待任务进行中实时抓 active notification 核验；备选：另发一条非 ongoing 辅助通知承载 badge 数字，或放宽常驻通知 ongoing 标志。
- **挂账**：桌面角标剩余张数在本台 ColorOS 的最终落地；自动冲印剩余张数口径；B3-2/B3-3；B2 系列暂缓。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.65 / 1084（2026-12-12）移除桌面角标 + 终态完成/失败声音震动提醒

- **背景**：真机复核后决定放弃桌面角标功能（ColorOS 桌面不对该 ongoing 前台通知聚合，数字/红点均不出），回退 1.4.63 全部角标代码；同时需求：单张导出、批量导出、自动冲印、观片台等任务完成或失败时，给声音或震动提醒，开始横幅仍静默。
- **改动**：
  1. `engine/host/ExportNotification.kt`：删除角标口径——`theia-export` 渠道不再 `setShowBadge`；`update()` 去掉剩余张数计算，`buildProgress` 去掉 `badgeNumber` 入参与 `setNumber`。
  2. 新增终态提醒渠道 `theia-done`（IMPORTANCE_HIGH、`DEFAULT_NOTIFICATION_URI` 默认通知音、震动 `longArrayOf(0,150)`、不挂角标）；`alertDone` / `alertFail` 改走该渠道；`alertStart` 与后台受限引导 `alertHint` 仍走静音 `theia-alert`。`postAlert` 增加渠道入参。
  3. `AndroidManifest.xml`：补 `android.permission.VIBRATE`。
  4. `res/values/strings.xml`：新增 `export_done_channel`「冲印完成提醒」。
- **改动文件**：`engine/host/ExportNotification.kt`、`AndroidManifest.xml`、`res/values/strings.xml`、`app/build.gradle.kts`：versionCode 1083→**1084**，versionName 1.4.64→**1.4.65**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。产物 53,670,541 B，SHA-256 `15A2CCAD8EC4B998B6E9BD145FDF5713F6F11ECA871BBC683DEC5494CDC41644`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`，VIBRATE 权限已入包。已装机 PLJ110，firstInstallTime 2026-11-24 11:49:04 不变。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.65-arm64-release-signed.apk`。
- **待真机复测**：①跑一次批量导出/自动冲印，完成时弹横幅并响音 + 短震动；失败（可制造内存不足/取消外异常）同样提醒；②开始横幅、后台受限引导横幅仍静音不震；③桌面图标不再有任何角标/红点。提醒音与震动可在系统「冲印完成提醒」渠道里单独关。
- **挂账**：B3-2 台账自动续跑、B3-3 联机自动重连；B2 系列暂缓；自动冲印剩余张数口径（随角标一并取消）。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.69 / 1088（2026-12-12）修复自动冲印连拍大 RAW 抢读半截导致丢片

- **背景**：开启自动冲印后用手机相机连拍，横幅提示张数多于导出相册成片，每轮丢片。经 1.4.66/1085、1.4.67/1086、1.4.68/1087 三轮诊断包真机取证：连拍的三张 DNG 全部解码失败（`RAW open: Unsupported file format or not RAW file`），JPG 正常；事后核对原图完整无损（约 12.9–14.1MB、`is_pending=0`），确认是写盘途中被抢读，不是坏片。
- **根因**：
  1. 接片 `probeShot` 用 MediaStore `_size` 列判稳，ColorOS 写入期间该列刷新滞后，两轮读到同一个初始大小（约 2.4–2.7MB）即误判「已写完」放行，入队后立刻解码读到半截 DNG，文件头像 RAW 但数据不全，LibRaw 判格式不支持。
  2. 失败回队后 500ms 就被立刻翻回重试，两次重试都挤在头 2 秒内，大 RAW 十几 MB 还没写完；排得靠前的片反复抢读失败被丢，排得靠后的等到写完才成功。
  3. 计数口径：失败/跳过片也被计入「本轮已出 N 张」，横幅虚报张数；开启自动模式时未复位上一次导出残留的取消标志。
- **改动**：
  1. `app/TheiaRoot.kt` `probeShot`：判稳数据源由 MediaStore `_size` 改为文件 fd 的 `fstat` 真实字节长度（`openAssetFileDescriptor` → `Os.fstat(st_size)`，取不到回退 `declaredLength`）；500ms 一轮、最多 12 轮（约 6 秒），连续两轮真实长度一致才判稳放行；轮询间隔由 400ms 放宽到 500ms。
  2. `app/.../EditorViewModel.kt` drain：解码/打开失败且非用户取消时，回队尾按递增退避等待——首次 1.5s、第二次 3.5s；退避窗口内该片留在队尾先办其他片，到点再回来；重试上限 2 次，超次才记「自动冲印跳过一张」；仅 `result.isSuccess` 才计入完成张数。新增 `autoRetries` 计数表与 `autoRetryUntil` 退避时刻表，关闭自动模式时一并清空。
  3. `armAutoMode()` 开启时复位 `exportCancelRequested = false`，避免首片被旧取消状态误判。
- **改动文件**：`app/src/main/java/com/spektralab/android/app/TheiaRoot.kt`、`app/src/main/java/com/spektralab/android/feature/editor/EditorViewModel.kt`、`app/build.gradle.kts`：versionCode 1087→**1088**，versionName 1.4.68→**1.4.69**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL，已剥离本轮全部 `SpkAuto` 临时探针日志。干净包 53,670,540 B，SHA-256 `8126F312431A3FB0ACE52FBDDFE86C77D96EC136BB7198017724081342519742`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。已装机 PLJ110，归档 `C:\dev\rel\自动冲印\speklabcam-1.4.69-arm64-release-signed.apk`。
- **真机复测**：连拍 3 张 RAW + 3 张 JPG，6 张全部入队并出片，probe 读到的 DNG 均为 12.8–13.3MB 完整大小，无重试、无失败堆栈，横幅张数与导出目录成片一致。
- **挂账**：#139 尼康 Z50 点对焦坐标空间（部分收口）；7 个候选未引用字符串；自动快照 autoDevelop 未按 LUT 关断；B3-2/B3-3、B2 系列暂缓；1.4.58–1.4.68 各诊断/过渡包尚未推 GitHub Release（远端最新仍 v1.4.57）。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.70 / 1089（2026-12-12）修复自动冲印期间点进图库编辑页交叉等待卡死

- **背景**：开启自动冲印后，冲印进行中点了一下照片图库的照片进入编辑页、很快退出，随后应用卡死、自动冲印停摆。release 包非 debuggable，`kill -3`/`run-as` 被拒、logcat 业务日志关闭，现场线程栈无法补抓，结论来自源码静态审查。
- **根因（AB-BA 死锁）**：
  1. 自动冲印 drain 在 `startAutoDrain()` 内 `engineTasks.onEngine("batch-export")` 持有引擎队列整批事务（`EngineTaskQueue` 单并发串行），循环内等待 `busy || isExporting || isBatchExporting || isApplyingEdits` 空闲后才处理下一片。
  2. 用户点图库照片走 `openPhoto(uri)`：入口未检查自动冲印状态，先置 `busy = true`，再向同一队列 `onEngine { ... }` 排队，要等批次事务释放队列才能进入；而 `busy = false` 只能由该排队块跑完后的回调置回。
  3. 交叉等待：drain 持有队列不释放、等 `busy == false`；`openPhoto` 排队等队列释放；两边互相持有对方需要的资源，形成死锁，表现为冲印停摆、编辑页转圈、应用卡死。`EngineTaskQueue` 类注释本身已警告事务不得递归 acquire 本队列。
- **改动**：
  1. `openPhoto` 入口在 `invalidatePhotoWork()`/置 `busy` 之前拦截：`autoRunning` 为真时追加「自动冲印进行中，请稍候再打开照片」并 `return`，冲印期间不碰工作台、不置 busy、不排队。
  2. `openPhotos`、`addPhotos`、`selectPhoto`、`importPhotos` 入口条件统一补 `|| autoRunning`，避免在开图前先切换工作台列表。
  3. drain 避让条件剥离 `busy`，改为只等 `isExporting || isBatchExporting || isApplyingEdits`：`busy` 是前台预览占用标志，纳入等待正是循环依赖的另一半；队列串行互斥本身已防并发，预览 busy 不应阻塞冲印。
- **改动文件**：`app/src/main/java/com/spektralab/android/feature/editor/EditorViewModel.kt`、`app/build.gradle.kts`：versionCode 1088→**1089**，versionName 1.4.69→**1.4.70**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。干净包 53,670,538 B，SHA-256 `C81C90654D695BE969E4B4FECFF69B4D5382A2557FD00B28810655B03D38B984`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。已装机 PLJ110，归档 `C:\dev\rel\自动冲印\speklabcam-1.4.70-arm64-release-signed.apk`。
- **复测口径**：自动冲印进行中点图库照片进编辑页，应被拦截提示「自动冲印进行中，请稍候再打开照片」，工作台不被切换、不排队；冲印继续推进不卡死；冲印结束后可正常开图。
- **挂账**：#139 尼康 Z50 点对焦坐标空间；7 个候选未引用字符串；自动快照 autoDevelop 未按 LUT 关断；B2/B3 台账；1.4.58–1.4.69 各包是否补推 GitHub Release 待拍板。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.71 / 1090（2026-12-12）冲印拦截补可见 Toast；后台受限引导改会话内一次

- **背景**：1.4.70 复测确认交叉等待已消除、冲印不被打断，但两处体验待收口：①冲印中点图库照片被拦下后没有任何可见提示——`openPhoto` 拦截里用的是只写内部调试日志的 `append()`，其余四入口连日志都没加；②「完全允许后台」引导横幅装过一次后永久不再弹，原因是单次锁持久化在 SharedPreferences。
- **改动**：
  1. `EditorViewModel.kt`：新增私有 `notifyAutoBusy()`，经既有主线程 `toast()` 弹短提示「自动冲印进行中，请稍候再打开照片」；`openPhoto`、`openPhotos`、`addPhotos`、`selectPhoto`、`importPhotos` 五处 `autoRunning` 拦截改调 `notifyAutoBusy()`（仍不置 busy、不排队、不切工作台；本轮为轻补，UI 层导航未拦，点进去仍是空编辑页）。`importPhotos` 在 autoRunning 时提示后返回 `false`。
  2. `engine/host/ExportService.kt`：后台受限引导单次锁由持久化 `SharedPreferences`（`export` / `battery_hint_sent_v2`）改为 companion 内 `@Volatile` 进程内标志 `batteryHintSent`，进程存活只弹一次，不写磁盘；进程重启后重新评估。删除 `PREFS` / `KEY_HINT_SENT` 常量。
  3. `data/tether/TetherService.kt`：联机省电引导同款持久锁（`tether` / `battery_hint_sent_v2`）一并改为进程内 `@Volatile` 标志，口径与导出服务对齐；清理未用的 `Context` import。
- **改动文件**：`app/src/main/java/com/spektralab/android/feature/editor/EditorViewModel.kt`、`app/src/main/java/com/spektralab/android/engine/host/ExportService.kt`、`app/src/main/java/com/spektralab/android/data/tether/TetherService.kt`、`app/build.gradle.kts`：versionCode 1089→**1090**，versionName 1.4.70→**1.4.71**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。干净包 53,670,529 B，SHA-256 `362C6C42869E8D91039384FBA28954BF2251406EECCDDF80843ECF802D45F883`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。已装机 PLJ110，归档 `C:\dev\rel\自动冲印\speklabcam-1.4.71-arm64-release-signed.apk`。
- **复测口径**：①冲印进行中点图库照片，应弹短 Toast 提示、冲印继续不卡死；②杀掉应用重开、后台档位仍受限时，跑一次导出应能再看到后台放行引导横幅；同一进程内重复跑不重复弹。
- **挂账**：拦截后 UI 层仍会跳空编辑页（未拦导航）；#139 尼康 Z50 点对焦坐标空间；7 个候选未引用字符串；自动快照 autoDevelop 未按 LUT 关断；B2/B3 台账。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.72 / 1091（2026-12-12）拆除 RAW+JPG 同名配对旁路：回传什么格式都直接入链冲印

- **背景**：此前自动冲印按同名把 RAW+JPG 归堆，成对只取 RAW、JPG 旁路；慢回传时 NEF 超过配对兜底窗口才进堆，JPG 被当孤片先收口入链，偶发双份冲印。权衡后改为机身只拍单格式（纯 RAW 或纯 JPG），应用侧不再做同名配对与旁路。
- **改动**：
  1. 拆除配对旁路：`EditorViewModel.kt` 删除 `autoArrivals` 暂存堆、`pairSweepJob` 清扫协程、`AutoArrival` 数据类、`flushGroup`/`schedulePairSweep`/`pairBasename` 与 `AUTO_PAIR_SETTLE_MS`(2500ms) 兜底窗口；`onAutoArrive` 瘦身为去重后直入 `enqueueAuto`。已出片去重集合 `autoDoneSet`、冲印队列、失败重试退避保留不动。
  2. 稳判保留、类型判定移除：`TheiaRoot.kt` 的 `probeShot` 只保留 fstat 读真实字节、连续两轮一致判写完（500ms 一轮、最多 12 轮≈6s 上限不变），去掉内部 `RawDecoder.isRaw` 类型判定，返回值由 Triple 简化为 Boolean。
  3. 删除两段 1500ms 凑齐等待：联机批量等待、手机路二次扫描等待一并移除；回传片逐张判稳后直接入链。
- **行为口径**：自动冲印下回传什么格式都入显影链、进照片图库、落公共目录。若机身仍设为 RAW+JPG，两张都会冲印、双份出片，应用不再旁路同名 JPG（需在机身上改回单格式）。手机本机拍摄路直入链、不进配对堆的原有口径不变。
- **改动文件**：`app/src/main/java/com/spektralab/android/feature/editor/EditorViewModel.kt`、`app/src/main/java/com/spektralab/android/app/TheiaRoot.kt`、`app/build.gradle.kts`：versionCode 1090→**1091**，versionName 1.4.71→**1.4.72**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。干净包 53,670,540 B，SHA-256 `38B2EA209E12D0329C743798168D3004C9206D98A048A9A51277921DB926E4CA`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。已装机 PLJ110（versionCode 1091 / 1.4.72），归档 `C:\dev\rel\自动冲印\speklabcam-1.4.72-arm64-release-signed.apk`。
- **复测口径**：联机单 RAW / 单 JPG 逐张入链冲印；回传片都进图库与公共目录；不再有 2.5s 兜底挂起，单张出片更快；大 RAW 仍等写完再解码，不抢读半截文件。
- **挂账**：#139 尼康 Z50 点对焦坐标空间；7 个候选未引用字符串；自动快照 autoDevelop 未按 LUT 关断；B2/B3 台账。4 个 presets json 仍未跟踪，提交只走显式路径。

## 发布前静态审计（2026-12-13，不改版本号、不出新包）

- **口径**：本轮只做注释/文档收口，影像算法、联机、冲印、导出行为一律未改；对外发布仍以 1.4.72 / 1091 归档包为准。
- **清理**：`data/tether/CameraImportStore.kt` 两段类/函数注释仍描述已拆除的「同名 RAW+JPG 成对旁路」，改为 1.4.72 新口径——回传什么格式都落公共目录、由上层自动流水直入链，不做同名归堆；仅改注释，无代码逻辑改动。
- **静态复核**：404 个 strings 键逐一核对全部有引用，无死字符串；配对层残留符号（autoArrivals/pairSweep/AutoArrival/flushGroup/AUTO_PAIR_SETTLE_MS 等）零引用；无注释掉的代码块、无 TODO/FIXME 待办标记；联机协议诊断日志成体系保留。离线编译 `:app:assembleRelease --offline` BUILD SUCCESSFUL，lintVital 通过。
- **旧挂账复核结论**：
  - #139 尼康点对焦：主路径 0x9205 按帧头 whole 空间换算 + AF 框内缩已实测对位通过，主问题闭环；另留两个轻量尾巴另立挂账。
  - 「7 个未引用字符串」：本轮脚本复核零死项，划掉。
  - 「autoDevelop 未按 LUT 关断」：三处 `!isLutMode` 把关（2707/2970/3171）与 `neutralizeFilmForLut` 出口兜底早在 1.4.57 落地，旧挂账过时，划掉。
- **仍挂账**：0x9206 误用候选退回待确认 0x9205 稳定后删除；兜底 Whole Size 仍为 16:9 静态值、缺 3:2 候选与 X 镜像复核（待取证包对照）；B2-a/B2-b 进程级会话上移暂缓；B3-2 台账中断续跑、B3-3 联机断线自动重连；冲印拦截后 UI 层仍可能跳空编辑页（导航未拦）。4 个 presets json 仍未跟踪，提交只走显式路径。

## 1.4.74 / 1093（2026-12-15）修复全新安装后选图导入 / 拍摄回传报错弹窗

- **背景**：1.4.73 全新安装后两条导入链路必现弹窗——系统选择器选图导入报「这 1 张在手机相册里已经不存在了：那是系统照片选择器留下的空位，原图早已被删，没有可导入的图」；拍摄回传自动导入报「无法恢复图库记录，请重新导入。原片和编辑未更改」。覆盖升级安装不复现。
- **根因**：
  1. 「无法恢复图库记录」（标记功能引入的 DB 迁移回归）：全新安装沿 0→6 阶梯建表时，建表脚本（`PhotoOrganizationRepository.createSchema`）已直接带上 `photo_marks.flagged` 列与 `marks_flagged` 索引；v6→v7 迁移分支又无条件 `ALTER TABLE photo_marks ADD COLUMN flagged` / `CREATE INDEX marks_flagged`，重复创建抛「重复列 / 重复索引」，首次开库失败，被导入链路兜底成该报错。老库（停在 v6、无该列）走 ALTER 正常，故升级安装不复现，仅全新安装必现。
  2. 「原图已不存在」（既有选择器判据误杀）：`pickerSlotIsLive` 用选择器代理地址尾号裸查 Images 表判空位；PhotoPicker 临时授权 / 权限被过滤 / 新照片尚未索引到图片表时查不到行，真实照片被误判成已删除空位。
- **改动**：
  1. `data/library/SavedPhotoRepository.kt`：v6 迁移分支幂等化——`PRAGMA table_info(photo_marks)` 先取列名集合，`flagged` 不存在才 `ALTER ADD COLUMN`；索引改 `CREATE INDEX IF NOT EXISTS marks_flagged`。老库升级、全新安装两条路径兼容。
  2. `core/model/MediaSourceUri.kt`：`pickerSlotIsLive` 在 Images 表查不到后回退 Files 表；两张表都查不到再 `openInputStream` 读选择器副本前 16 字节，能打开读到字节即视为活图，只有副本也读不出才算真空位；各步 `runCatching` 默认放行，判据不可靠时不误杀正常导入。
- **改动文件**：`app/src/main/java/com/spektralab/android/data/library/SavedPhotoRepository.kt`、`app/src/main/java/com/spektralab/android/core/model/MediaSourceUri.kt`、`app/build.gradle.kts`：versionCode 1092→**1093**，versionName 1.4.73→**1.4.74**。
- **编译**：`gradle :app:assembleRelease --offline` BUILD SUCCESSFUL。干净包 53,676,792 B，SHA-256 `0CB6B1DF518BF6089335759B432E604B7F2C0E892A346D534E0E5ECEF0692A22`，arm64-v8a，非 debuggable，证书 SHA-256 `a11fc44c…34b`。归档 `C:\dev\rel\自动冲印\speklabcam-1.4.74-arm64-release-signed.apk`。
- **复测口径**：卸载后全新安装，选图导入与拍摄回传自动导入均不再弹「已不存在 / 无法恢复图库记录」；标记记录（星级 / 色标 / 待删）在全新库 v7 下读写正常。
- **挂账**：未入库图仅禁用+提示、未做入库后补写；页签名「标记」与图标待确认；筛选弹窗全称 chip 未改；既有主线挂账（0x9206 候选、兜底 Whole Size 16:9、B2-a/B2-b、B3-2/B3-3、拦截后跳空编辑页）保留。4 个 presets json 仍未跟踪，提交只走显式路径。



