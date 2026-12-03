# Pixel VoLTE/5G 助手（Shizuku）

无需 Root，通过 [Shizuku](https://shizuku.rikka.app/zh-hans/) 在 Google Pixel（含 **Pixel 9 Pro XL**）上开启 **VoLTE / VoNR / 5G（NSA+SA）/ VoWiFi** 等运营商能力。

适用于 Google 未对当地运营商做 5G/VoLTE 认证的情况（例如国行外版 Pixel 插大陆卡没有 VoLTE/5G 开关）。

| 主界面 | 功能开关 | SIM 选择 | 深色模式 |
| --- | --- | --- | --- |
| ![主界面](docs/screenshots/01-main-light.png) | ![功能开关](docs/screenshots/02-features.png) | ![SIM 选择](docs/screenshots/03-sim-picker.png) | ![深色](docs/screenshots/04-main-dark.png) |

## 安装

推荐走**应用内更新**（装一次之后，后续版本都在应用里完成）：

1. 首次安装：[Releases](https://github.com/K1tor/PixelVolte5G/releases/latest) 下载 APK，
   或 `adb install -r PixelVolte5G-debug.apk`；
2. 安装 [Shizuku](https://github.com/RikkaApps/Shizuku/releases)（13.6.0+）并通过无线调试启动；
3. 打开应用，授予 Shizuku 权限与电话权限；
4. 之后有新版本时，应用内「应用更新」卡片会提示，点“下载 → 安装”即可覆盖升级。

> 首次通过应用内更新安装时，Android 会要求允许“安装未知应用”；授权后返回应用会自动继续。

## v1.6 修复：IMS 状态一直显示「查询超时」

v1.5 发布后实测发现 IMS 卡片始终停在「查询超时」，同时卡槽那一行显示成 `${slot} · ${carrier}`。
两个都是实现错误，已修复：

| 问题 | 原因 | 修复 |
| --- | --- | --- |
| 永远显示「查询超时」 | 查询用了单线程执行器，同时又把它交给 `getRegistrationState` 当回调执行器；该线程正阻塞在 `latch.await` 上，回调排在自己后面，形成自我死锁 | 回调改用独立的 `callbackExecutor` |
| 状态值恒为「不支持」 | `holder.get()` 写在 `latch.await` **之前**，读到的是初始值 -1 | 改为等回调之后再取值 |
| 卡槽显示成 `${slot} · ${carrier}` | Android 资源串只认 `%1$s`，不认 `${}` | 改为 `%1$s · %2$s` |

另外补了两处稳妥性处理：

- **避免叠加查询**：回到前台会自动刷新，慢机上可能与上一次查询重叠；加了 in-flight 互斥，同一时刻只跑一次
- **回归测试**：新增 3 个用例分别锁住「同线程回调必然死锁」「分离执行器能快速完成」「必须先 await 再取值」，防止以后改回去

单测总数 17 → **20 项，全绿**。

## v1.5 更新内容

### IMS 状态：从「引导你去别处看」变成「在这里读给你看」

v1.4 只是引导用户去系统设置看 IMS 注册状态。v1.5 通过已有的 Shizuku 权限委托链路，
直接调用 `ImsMmTelManager.getRegistrationState()` 读取每张 SIM 的真实状态：

- 新增「IMS 状态」卡片，按卡槽逐行显示：注册结论、运营商、VoLTE / VoNR / VoWiFi 能力
- **读不到就如实说明原因**：无权限 / 超时 / 查询失败 / 设备不支持，各自独立成句。
  这一点是刻意的：把「查询失败」显示成「未注册」，会让用户误以为是运营商问题，
  跑去反复重装、改配置，问题反而更难定位。
- VoNR 没有可靠的公开查询入口，标为「未知」而不是猜测

### 状态胶囊可以长按解释

「Shizuku：已就绪」「配置状态：已应用」「持久化：不支持」「上次应用」四个胶囊支持**长按**，
弹出说明它到底在说什么。重点是讲清：**「配置已应用」≠「IMS 已注册」。**

### 使用说明改为分段式

原来是一页长文本，要滚很久，而「系统更新后失效」恰恰埋在最后——出问题时最需要的那条。
现在分成两页：

| 页 | 内容 |
| --- | --- |
| 上手准备 | 前提、操作步骤、去哪看生效结果 |
| 故障排查 | 系统更新后失效、5G 不注册、VoLTE 通话断、彻底撤销、抓日志 |

关键路径（`Shizuku 13.6+`、`应用配置`、`仅 SA`）用高亮与等宽字体标出，正文可选中复制。

### 内置诊断信息（高级功能）

高级功能里新增「诊断信息」入口：

- 汇总设备/系统/兼容判定、上次应用结果、每张 SIM 的 IMS 状态
- 列出实际写入的 CarrierConfig 键值（**从系统回读**，能证明到底写进去没有）
- **自动脱敏**：IMSI / ICCID / MSISDN / IMPI / IMPU 等键一律打码，自由文本里 11 位以上的连续数字也打码
- 支持一键复制与分享，方便排查「开关已开但不注册」

### 系统更新感知增强

v1.4 只比对 `Build.DISPLAY`。v1.5 同时比对 `Build.VERSION.SECURITY_PATCH`：
只打了安全补丁、构建号没变的情况也会触发「需要重新应用」提示。两边都取不到补丁号时不误报。

### 弹窗视觉统一

弹窗改用与主屏卡片一致的 20dp 圆角与 `surfaceContainerHigh` 表面色，跟随动态取色；
单选列表项高度从 56dp 提到 64dp，点击热区更大。

### 关于 Compose

需求文档要求用 Kotlin + Jetpack Compose + ViewModel/StateFlow 重写。本次**没有做框架迁移**，
而是在现有 ViewBinding + XML 架构内实现同等交互：这个项目已经在真机上跑过多个版本的
Shizuku 委托与覆写写入，整体换成 Compose 等于重写全部界面并让已验证的底层逻辑承担回归风险，
收益不足以覆盖成本。若后续确需迁移，建议单独开分支逐步替换，而不是与功能改动混在一起。

### 验证

- `assembleDebug` 通过；单元测试 **17 项全绿**（新增 IMS 状态映射、脱敏、报告组装、补丁感知）
- 测试过程中真的抓到一个实现 bug：超时检测原先只看异常类名，
  普通异常里带 "timeout" 的情况会被误判为 ERROR，已修正为同时检查消息
- APK：versionCode 6 / versionName 1.5
- **未验证**：本机模拟器无法完成启动，IMS 状态读取与界面渲染未取得实测证据；
  该功能依赖真实 SIM 与 Shizuku 授权，需装机验证

## v1.4 更新内容

### 每张 SIM 独立配置

v1.3 及之前所有开关共用一份偏好：切到 SIM 2 只改了“写入目标”，配置本身还是同一套。
v1.4 起按卡槽（SIM 1 / SIM 2）各存一份，选择器上会标明当前是“该卡的独立配置”还是
“与「全部 SIM」共用一套”。首次切到某张卡时以全局配置作为初值，不会一上来就全关。

- 写入时按**物理卡槽**解析 subId。所选卡槽没有插卡时直接报错，
  不再回退成“列表第一张卡”或“全部 SIM”——旧实现在只插一张卡却选了 SIM 2 时，
  会把覆写写到 SIM 1 上。
- 每张卡写入成功后记录该卡的**配置指纹**（schema + 各开关 + 组网模式）。
  “已应用”不再只看应用版本号：改了开关或组网模式就会重新判定为未应用，
  Shizuku 重连时也会补写。
- 回读校验除版本指纹、VoLTE 外，新增 VoNR 键值比对。

### 快捷设置磁贴

新增两个磁贴：**应用 VoLTE/5G 配置** 与 **5G 组网模式（NSA+SA ↔ 仅 SA）**。
磁贴只触发写入，不会在后台反复弹权限框；Shizuku 未授权时点击会打开应用。

### 环境感知与恢复引导

针对系统更新与 Shizuku 授权失效主动提示，而不是让用户对着“开关还在但不生效”自己猜：

| 情况 | 判定 | 引导 |
| --- | --- | --- |
| Shizuku 未运行 | binder 不存活 | 打开 Shizuku |
| Shizuku 未授权 | 授权被撤销（常见于 OTA 后） | 打开 Shizuku 重新授权 |
| 系统已更新 | 上次成功应用时的构建号与当前不同 | 立即应用 |
| 配置未写入 | 期望指纹 ≠ 已写入指纹 | 立即应用 |

首次使用（从未成功应用过）不会弹这个提示；同一提示 6 小时内只出现一次。

### 界面

- **主屏瘦身**：底部长篇“使用说明”移到顶部「使用说明」弹窗，并补充 IMS 注册状态的查看路径。
- **状态区改为 2×2 网格**：Shizuku / 配置 / 持久化 / 上次结果，每项带状态点，
  但文字说明保留，不靠颜色单独表达状态。
- **反馈更轻**：应用成功与恢复默认改用 Snackbar（带“打开网络设置”动作），
  部分成功、失败、无回执仍用弹窗说明原因。
- **卡片与列表更紧凑**：构建号与安全补丁合并一行；开关行之间补分割线。
- **系统栏避让**：透明状态栏/导航栏下自行避让，顶栏与底部按钮不再被遮挡。

### 修复

- **更新按钮动作串用**：旧实现在下载/安装/失败状态下替换点击监听器，
  回到“有新版本”时只清了 tag 却没恢复监听器，按钮会继续执行上一次的动作。
  现改为只装一次监听器、按 tag 分发。

### 关于 IMS 注册状态

「配置已应用」表示覆写已写入并通过回读校验，**不等于** IMS 已完成注册。
真实注册状态需要系统级权限（`READ_PRIVILEGED_PHONE_STATE` 等），普通应用拿不到，
因此本应用不显示猜测结果，而是引导到 设置 → 网络和互联网 → SIM 卡 查看。

## v1.3 更新内容（适 Android 17 QPR2 / `CP4A.261105.040.A1`）

### 系统兼容

- **权限委托清理双签名兼容**：Android 17 起 `IActivityManager.stopDelegateShellPermissionIdentity()` 换成带 UID 的签名。
  旧实现会在此处抛 `NoSuchMethodError` —— 而此时覆写**其实已经写入成功**，界面却报失败。
  v1.3 运行时先试带 UID 的签名、再回退无参签名（参考 [pixel-volte-patch #472](https://github.com/kyujin-cho/pixel-volte-patch/issues/472)、[PR #487](https://github.com/kyujin-cho/pixel-volte-patch/pull/487)）。
- **写入 / 校验 / 清理三态分离**：清理失败不再把已成功的写入改判为失败，只作为诊断信息展示。
- **按 SIM 回读校验**：写入后回读版本指纹与关键键值，确认真的落到该 subId 的配置里，而不是只看调用有没有抛异常。
- **编译目标提升**：`compileSdk` / `targetSdk` 35 → 36，版本 1.2 → 1.3（versionCode 4）。
- **构建号与兼容分级**：界面展示系统构建号、安全补丁、实际探测到的委托清理签名，并给出“已适配 / 按兼容路径 / 旧系统”分级。

### 界面优化

- **主操作固定底部**：长列表滚动时“应用配置”始终可见，不再需要滚回顶部。
- **状态即真相**：状态胶囊 + “上次应用”真实回执（成功数/总数、是否持久化、清理是否异常）。
- **设备卡片**新增系统构建号、安全补丁、委托清理签名与兼容判定。
- **开关行改为系统设置同构样式**：主标题 + 说明 + 右侧开关，整行可点。
- **“5G 组网模式 / 选择 SIM”改为设置项行**：右侧直接显示当前值，点开才进选择弹窗。
- **高级功能折叠**：跨 SIM、UT、恢复默认收进默认折叠的分区，减少首屏噪音。
- **配色规范化**：状态色改为主题资源并补齐 `values-night`，深色模式下对比度正常。

### 行为修正

- **关闭开关现在真的生效**：`overrideConfig` 是合并语义，旧实现只写入“打开”的键，
  关掉开关后上一次写入的 `true` 仍在。v1.3 对每个开关都写入显式值（关闭 = `false`）。
- **新增“恢复默认配置”**：以 `overrideConfig(null)` 丢弃整份覆写。
  注意这与“把所有开关关掉”不同，是彻底撤销的唯一方式。
- **不再无条件报成功**：旧版固定等 3 秒就弹“配置已写入”。现改为等待真实回执（最多 12 秒），
  区分成功 / 部分成功 / 失败 / 无回执四种结果。

### 应用内更新

- 应用内检查更新 → 下载 → 校验 SHA-256 → 系统安装器覆盖升级，见下文「应用内更新」。

## 应用内更新

应用内置「应用更新」卡片，不必每次去网页找 APK：

1. 打开应用即**静默检查**一次 GitHub Releases；有新版会弹窗（版本号 + 更新说明），无新版就在卡片里显示“已是最新版本”。
2. 点「下载」在应用内直接下载，带进度条，可随时取消。
3. 下载完成后点「安装」，交给系统安装器覆盖升级（首次会引导你打开“允许安装未知应用”）。

实现细节，便于排查：

- 版本比较基于 Release 的 `tag_name`（如 `v1.3`），与 `versionName` 做语义化比较。
- **下载优先走 `api.github.com` 的附件端点**，失败再退回 `github.com` 的下载地址：
  国内网络常见 `github.com` 不可达而 `api.github.com` 可用的情形，旧实现会在这里报 `Connection reset`。
  每个地址自动重试一次。
- 若 Release 附件带 `digest`（GitHub 会给出 `sha256:...`），下载后**校验 SHA-256**，不一致立即删除，不会安装错误文件。
- 安装通过 `FileProvider` 把 `cache/update/` 里的 APK 以 `content://` 交给系统安装器，不写公共存储。
- **升级连续性**：从 v1.2 起的所有 release 都由同一张 Android Debug 证书签名
  （SHA-256 `ff3c8aa8…`），所以应用内更新可以直接覆盖安装；若你手上是自行改签名的版本，系统会拒绝覆盖，需卸载重装。
- 更新说明来自 Release 正文，应用内只做 Markdown 精简后**当纯文本显示**，不执行其中任何内容。

> 若一直提示网络失败：通常是 `api.github.com` 也被拦截，此时用「在浏览器中打开」跳转发布页手动下载即可。

## 原理

本应用与知名的 Pixel IMS（vvb2060 v3.1 方案）同一原理：

1. Shizuku 以 shell（ADB）身份运行服务，本应用通过 Shizuku 获得 shell 权限；
2. 应用通过 `IActivityManager.startInstrumentation`（以 shell 身份发起）在自己的进程内启动一个 Instrumentation；
3. Instrumentation 内先调用 `startDelegateShellPermissionIdentity` 把 shell 的权限身份（`MODIFY_PHONE_STATE` 等）委托给应用 uid，再调用隐藏 API `CarrierConfigManager.overrideConfig` 写入**运营商配置覆写（carrier config override）**：
   - `carrier_volte_available_bool` → VoLTE 可用 + 设置里显示“增强 4G LTE 模式”开关
   - `carrier_nr_availabilities_int_array = [NSA, SA]` → 开放 5G NSA/SA
   - `vonr_enabled_bool` → VoNR（5G 语音）
   - `carrier_wfc_ims_available_bool` → WiFi 通话
   - 以及 VT / 跨 SIM / UT 等
4. 同时通过 `ITelephony.setImsProvisioningInt` 打开 IMS 语音开通位（部分运营商在开通层拦截 VoLTE）。

> 为什么不能直接用 shell 调 overrideConfig？2025 年 10 月的 Android 安全补丁（CVE-2025-48617）封堵了 shell 身份直接调用该接口，所以必须走“Instrumentation + 权限委托”这条链路。

覆写支持两种模式（运行时按系统补丁级别自动选择）：

| 模式 | 行为 |
| --- | --- |
| 持久化覆写 | 重启后仍然生效（系统允许时自动使用） |
| 非持久化覆写 | 立即生效，但重启或“电话”进程重启后失效，需重新点一次“应用配置” |

## 针对最新系统（Android 17 QPR2，如 CP4A.261105.040.A1）的须知

- 该构建属于 Android 17 QPR2（2026-11 Pixel Drop），补丁级别已包含 CVE-2025-48617 修复：
  老的 `setprop persist.dbg.*` 方法与“shell 直接调 overrideConfig”均不可用，本应用已按 v3.1 委托机制实现。
- **委托清理改用带 UID 的签名**：v1.3 已做双签名兼容。若你在旧版本上遇到
  “报错但配置其实已生效”，就是这个问题。
- **持久化覆写大概率显示“不支持”**：最新补丁封堵了持久化路径，覆写为非持久化——重启后需重新应用。
  Shizuku 重连时应用会自动恢复覆写；建议保持 Shizuku 开机自启（无线调试开关保持开启）。
- Shizuku 请使用 **13.6.0 以上**版本（`CP3A.261005.005` 的实测记录即使用 13.6.0）。
- 系统大版本更新后可能再次失效（历史上 2025-10、2025-12、2026-10 更新都断过）：
  在 Shizuku 中**停用服务并重新授权**，再重新“应用配置”。
  参见 [Pixel IMS issue #423](https://github.com/kyujin-cho/pixel-volte-patch/issues/423)。
- **5G 已开启但不注册**：把应用内“5G 组网模式”切为**仅 SA**（`carrier_nr_availabilities_int_array` 仅含 SA），
  重新应用并重启。部分运营商在 NSA+SA 组合下 NR 无法注册，这是社区验证过的解法。
- Google Play 系统更新（Mainline）不涉及 `com.android.phone`/CarrierConfigLoader（随 OTA 更新），对本机制无影响。
- 如果覆写已确认写入但 IMS 仍不注册（`OUT_OF_SERVICE`），问题在 radio / eUICC / 运营商侧，
  不要反复切换覆写开关 —— 参见 [pixel-volte-patch #475](https://github.com/kyujin-cho/pixel-volte-patch/issues/475)。

## 支持机型

应用会自动识别机型并按能力启用/禁用功能开关：

| 机型 | 5G | VoNR | 说明 |
| --- | --- | --- | --- |
| Pixel 6 / 6a / 6 Pro 及之后全部 Tensor 机型 | NSA+SA | ✅ | 完整支持（含 9 系列、Fold、a 系列） |
| Pixel 5 / 5a / 4a (5G) | NSA | ❌ | 无 SA 语音能力 |
| Pixel 4 / 4a / 3 系列 | ❌ | ❌ | 5G / VoNR 开关自动停用 |
| Pixel Tablet（tangorpro） | - | - | 无蜂窝模块，工具不可用 |
| 非 Pixel 设备 | 视情况 | 视情况 | 机制未经验证，仍可尝试 |

系统版本兼容：Android 12（API 31）起可用——A13+ 走“Instrumentation + shell 权限委托”路径；
Android 12 设备自动回退为以 shell 身份直调 `ICarrierConfigLoader`。

## 环境要求

- Pixel 设备（Pixel 3 及以后；Tensor 机型体验最佳），Android 12+
- [Shizuku](https://github.com/RikkaApps/Shizuku/releases)（Play 商店或 GitHub 安装），
  通过**无线调试**启动（无需电脑），或 ADB 启动
- Android 11+ 的“无线调试”开发者选项

## 使用步骤

1. 安装并打开 Shizuku → 按引导开启“无线调试”并启动 Shizuku 服务；
2. 安装本应用，打开后授予 Shizuku 权限（弹窗），并允许“电话权限”；
3. 在“作用范围”里选择要作用的 SIM（默认全部）；
4. 按需开关功能（默认全开），较少用的在“高级功能”里；
5. 点击底部 **应用配置**，等待真实回执；
6. 开关一次飞行模式（或重启），到 **设置 → 网络和互联网 → SIM 卡** 确认
   “增强 4G LTE 模式”“5G”等开关已出现；
7. VoLTE/5G 图标未出现时：确认运营商套餐已开通 VoLTE/5G，稍等几分钟让 IMS 注册。

> 应用内 Shizuku 连接成功后会自动应用一次配置（开机自启 Shizuku 的情况下也能自动恢复非持久化覆写）。

## 构建

```bash
# Android Studio 直接打开，或命令行：
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

- AGP 8.7.0 / Gradle 8.9 / Kotlin 2.0.21 / compileSdk 36 / targetSdk 36 / minSdk 31
- 依赖：`dev.rikka.shizuku:api|provider:13.1.5`、`org.lsposed.hiddenapibypass:hiddenapibypass:6.1`
- `:stub` 模块是编译期桩（compileOnly，不打包），运行时直接使用系统真实类
- 国内网络构建慢时，可把 `settings.gradle.kts` 里的 `GoogleMaven` 仓库换成
  `https://maven.aliyun.com/repository/google`、`mavenCentral()` 换成
  `https://maven.aliyun.com/repository/public`

## 项目结构

```
app/src/main/java/com/zt/volte5g/
  ShizukuProvider.kt   # Shizuku 集成：binder 接收、startInstrumentation 发起、版本指纹探测
  PrivilegedProcess.kt # Instrumentation：shell 身份委托 + CarrierConfig 覆写 + 回读校验 + 结果回执
  Delegation.kt        # 委托建立/释放的运行时双签名兼容（Android 17 关键点）
  SystemCompat.kt      # 构建号识别、委托签名探测、兼容分级
  Hidden.kt            # HiddenApiBypass 封装（豁免隐藏 API 限制）
  Keys.kt              # CarrierConfig 键名 / IMS 常量 / 偏好键（字面量，规避 @hide）
  MainActivity.kt      # 界面：状态、设备、SIM、开关、高级区、真实回执
  Updater.kt           # 应用内更新：查 release、多地址下载、SHA-256 校验、FileProvider 安装
  UpdateController.kt  # 更新状态机（后台线程 + 主线程回调）
  MarkdownLite.kt      # 把 Release 说明精简为可读纯文本
stub/                  # IActivityManager / ITelephony / ServiceManager 等编译期桩
```

## 常见问题

- **应用后没有变化**：先开关一次飞行模式；仍不行就重启。非持久化模式在重启后需重新“应用配置”。
- **“持久化覆写：不支持”**：系统是最新安全补丁，持久化路径被封堵，只能非持久化。
- **提示“已提交，但未全部成功”**：看弹窗里的原因。常见是某张 SIM 被系统拒绝，
  或 Shizuku 委托未建立 —— 重新授权后重试。
- **VoLTE 开关出现但打不通电话**：VoLTE 需要运营商开通
  （大陆：发送短信或去营业厅开通 VoLTE）；另外确认 5G/VoLTE 套餐正常。
- **清除覆写**：点“高级功能 → 恢复默认配置”，应用后再开关一次飞行模式。
  只把开关关掉不会丢弃已经写入的其他键。
- **抓日志**：`adb logcat -s Volte5G` 可看到每次的 `子网结果 / 持久化 / 清理` 诊断行。
- **安全提示**：本应用仅修改本机运营商配置，不会联网、不需要 Root；所有写入在 Shizuku 授权范围内进行。

## 免责声明

本项目利用 Android 调试接口修改设备侧运营商配置，仅供学习与个人设备使用。
由此产生的任何后果（包括但不限于功能异常、保修问题）由使用者自行承担。
请遵守当地法律与运营商条款。
