SpekLab相机（SpeklabCam）v1.3.9 · 2026-12-05

**This is a modified version (fork) of Theia.** 现作者 / maintainer：**无限好运**
GitHub：<https://github.com/lzfon/SpeklabCam> ｜ 抖音（更新与安装教程）：<https://v.douyin.com/r0yaZLMMTU8/>

上游与素材：Theia by deepspyder <https://github.com/deepspyder/theia>（基线 v0.1.8，GPL-3.0-or-later）；
色彩引擎与胶片档案 spektrafilm by Andrea Volpato <https://github.com/andreavolpato/spektrafilm>（CC BY-SA 4.0）；
佳能 EOS 的 USB/PTP 协议代码移植自 open-eos-control <https://github.com/js051/open-eos-control>（Apache-2.0）。
本 fork 与上述作者无隶属或背书关系。完整借用清单见 `NOTICE.md`，逐条义务对照见 `COMPLIANCE.md`，
改动内容与日期见 `CHANGELOG-custom.md`。

这是一个 **MINOR 版**：主线第一次带上**佳能、索尼两家相机的联机拍摄**，图库侧把三列宫格、按住拖动连选、
日期栏折叠与排列三档一并落地。**影像算法、配方文件、编辑数据与侧车格式一律未改**，
老照片的调色结果与 1.2.1 完全一致；引擎 C++/Vulkan 一行没动，仍是上游官方预编译产物。

---

### 版本与源码对应

- versionName：`1.3.9`（干净短号；上游基座另行标注 Theia v0.1.8）
- versionCode：`1016`（1000 → … → 1010 为 1.2.1；1011–1015 由独立测试线占用，正式版因此取 1016）
- 源码 tag：**`v1.3.9`**（与下面这个 APK 同一次构建，满足 GPL「随安装包提供对应源码」）
- 包名：`com.spektralabcam.android`，签名证书与 1.0.0–1.2.1 **完全一致**，
  所以老用户**直接装这个包就是覆盖升级**，编辑历史、侧车、我的配方、相册分组、设置全部保留，不用卸载。

### 安装包与校验

- 文件：`speklabcam-1.3.9-arm64-release-signed.apk`（arm64-v8a，53,583,755 B）
- APK SHA-256：`012AACF2D0A09748ECBD582B4FFEC4A1345D6BAAA21B06455AA775490768255D`
  - 核对：Windows `certutil -hashfile 文件名 SHA256`；macOS / Linux `shasum -a 256 文件名`
- 签名证书 SHA-256：`a11fc44c9763819df767060ad9a415da537fb1dff9f3bbfa3beeb393713cc34b`（与前六版同一把钥匙）
  - 核对：`apksigner verify --print-certs 文件名`（App 内「菜单 → 关于」也直接显示这串）
- badging：`package: name='com.spektralabcam.android' versionCode='1016' versionName='1.3.9'
  minSdkVersion='26' targetSdkVersion='36' native-code: 'arm64-v8a'`
- 附件：`speklabcam-recipes.json`（31,580 B，SHA-256 `891A7DE4B5AD9E4DE590BFDA9917EFD9EBDAF3B30F99F210D7D585AB4B198151`，
  与 1.2.0 / 1.2.1 同一份，未改）、`speklabcam-recipes-guide-zh.md`（19,323 B，
  SHA-256 `B9FC8ED18CFCD5BF2E3DC4D3D3960B12E18C298A33828596C54BC3C203E1970E`）
- VirusTotal 报告：本版尚未上传，补上后在此更新。

---

### 本版改了什么

#### 1. 相机联机：从一家扩到三家

- **佳能（C 档）**：USB 有线按机身自报的能力渲染界面——遥控快门、半按、Bulb、AF-ON、镜头微调、取景、
  点对焦、卡内文件取回与删除，以及机身报出来的可写参数；无线走 CCAPI（机身 Wi-Fi）。
- **索尼（S 档）**：USB（PTP）与无线（PTP-IP）双通道，取景、遥控快门与回传。
  **JPEG 是保证项**；ARW 原片走探测，能不能取到由机身决定，代码里如实记日志，不假装已支持。
- 尼康（N 档）与前两版一致：USB / 相机热点 / 同网 Wi-Fi 三种接法。
- 三家共用前台服务保活；新增 `POST_NOTIFICATIONS`，只在进入联机页时申请一次，拒绝不影响任何功能。

#### 2. 图库与首页

- 三列宫格与列表双视图：宫格只放画面（单击进工作台、长按进勾选、按住拖动连选），
  打星与色标回列表；单格 320 物理像素，与首页宫格同一口径。
- 日期分隔可折叠、带张数、支持整日全选；排列方式三档并持久化；折叠不跨次保留，离开再进就是全铺开。
- 缩略图小图仓换到 `noBackupFilesDir/effect-thumbs-512-v1`，落盘即定住不再重渲
  （保险丝 512 MB / 内存 40 张 / 并发 4）；跟删与移除收口到同一条路径，列表张数立刻更新。

#### 3. 发布前自检改掉的两处真错

- 索尼 USB 首次连接：授权广播注册缺 `RECEIVER_NOT_EXPORTED`，targetSdk 36 在 Android 14+
  会抛 `SecurityException` 又被 `runCatching` 吞掉，用户点了「允许」App 永远收不到回调。已与佳能/尼康写法对齐。
- Android 13+ 缺 `POST_NOTIFICATIONS`：联机保活那条通知不显示、状态不可见，现已声明并按需申请。

---

### 已知边界（如实记录）

- **Adobe / Lightroom 转档的尼康 DNG**：编辑器预览四边可能出现彩色肋条或竖线（解码边界与镜头校正的边界处理），
  诊断进行中，**本版未修**；原始 NEF 与手机 DNG 不受影响。
- 索尼只保证 JPEG 回传；佳能与索尼联机仅在有限机型上做过真机验证，断连恢复仍在打磨。
- 仪器化测试覆盖有限，宫格多选、跟删收口刷新、日期折叠等路径以真机验证为准。
- **从测试线（`com.spektralabcam.revamp`）切过来的用户**：两个包名不同，会并存安装，数据不自动迁移；
  正式使用请装这个 `.android` 包。

---

### 从源码构建

与 1.2.x 相同：`gradle assembleRelease`（本仓 release 已内置签名配置，密钥不入库）。
产物路径 `app/build/outputs/apk/release/app-release.apk`。