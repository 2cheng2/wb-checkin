# WB 自动签到（WB Check-in）

一个只有 **49 KB** 的 WorkBuddy 每日零点自动签到安卓应用。
纯 Java + 原生 Canvas 自绘界面，**无 WebView、无 AndroidX、无第三方库、零轮询**。

<p>
  <img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="MIT License" />
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3ddc84.svg" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/APK%20size-%E7%BA%A6%2049%20KB-orange.svg" alt="APK size ~49 KB" />
  <a href="https://github.com/2cheng2/wb-checkin"><img src="https://img.shields.io/badge/GitHub-wb-checkin-white.svg" alt="GitHub" /></a>
</p>

> 项目仓库：https://github.com/2cheng2/wb-checkin  
> 非官方第三方工具，与腾讯或 WorkBuddy 无隶属关系。仅供个人学习交流使用，请遵守 WorkBuddy 服务条款。

## 为什么它不一样

很多自动签到工具靠后台定时器每分钟轮询、常驻无障碍或亮屏悬浮窗保活，既耗电又容易被系统杀掉。
本应用把这件事压缩成一句话：**每天只被系统唤醒一次，签到完立刻睡回去。**

| 指标 | 实测参考值 | 说明 |
| --- | --- | --- |
| **APK 体积** | **约 49 KB**（48.6 KiB） | 不到普通 App 的千分之一；装包不占存储 |
| **纯后台常驻内存** | **约 7.1 MB PSS** | 只跑通知栏前台服务、0 个 Activity 时 `dumpsys meminfo` 实测（Java 堆约 1.5 MB，Native 堆约 1.6 MB） |
| **打开界面时内存** | **约 23–30 MB PSS** | 软件 Canvas 绘制，关闭硬件加速，无 GPU 纹理缓存 |
| **日常唤醒次数** | **1 次 / 天** | 零点一次 `RTC_WAKEUP` 精确唤醒；没有后台定时轮询 |
| **空闲 WakeLock** | **0** | 仅网络请求期间临时持锁（上限 120 秒），结束立即释放 |
| **运行权限** | **无需 Root / 无障碍 / 悬浮窗** | 标准 Android 权限即可 |

> 上述内存与体积数据来自 Android 手机实机测量，实际数值会因 ROM、系统版本和运行状态略有浮动。

## 核心功能

1. **多账号管理与同时签到（v1.1.0+，v1.1.1 起不限账号数量）**
   - 一个应用可添加任意多个 WorkBuddy 账号（国内版 / 国际版可混搭），仪表盘顶部一键切换；
   - 每天 00:00 闹钟**依次为每个账号自动签到**，单个账号失败 / 授权过期不影响其他账号；
   - 每个账号独立的余额、今日状态、重试计数与历史记录（历史条目标注所属账号）；
   - 「账号管理」页支持添加 / 切换 / 删除（删除需二次点按确认），凭证依旧全部只存本机。
2. **全自动零点签到**
   - 每天本地时间 `00:00:03` 自动签到（延后 3 秒确保跨过日期边界），熄屏、Doze 休眠下也会触发。
   - **自动重试**：失败只在 +3 分钟、+10 分钟重试，最多 2 次，绝不无限重试耗电。
   - **错过补签**：零点时手机关机或进程不在？下次开机、联网状态恢复或打开应用时自动补签当天。
   - **自动续排**：每次执行后自动安排次日零点；监听开机、时区/时间修改、覆盖安装，闹钟永不掉队。
   - **Token 自动刷新**：登录一次后凭证自动续期；只有服务端彻底拒绝刷新时才提示重新授权。
3. **手动刷新积分**
   - 应用内「刷新积分」按钮，或直接点**通知栏上的「刷新积分」**（不用打开界面）。
   - 支持个人账号（含多额度包汇总）与企业账号额度查询；国际版与国内版分别支持。
4. **签到历史账本**
   - 本地保留最近 **180 条**签到记录：日期时间、成功 / 已签 / 失败状态、服务端返回信息、当时积分余额、触发来源（自动 / 开机补签 / 追赶补签）。
   - 所有历史只存在本机应用私有目录，不上传任何服务器。
5. **通知栏保活与隐藏界面**
   - 登录后离开应用（回桌面、锁屏、切走）会**自动结束界面 Activity**，只留下低优先级、静音、无震动的常驻通知与轻量前台服务。
   - 通知栏实时显示今日结果、积分余额或下次签到状态；点通知可随时回到界面，不会在多任务卡片里留下一堆窗口。
6. **国风黑白蓝图界面**
   - 单文件自定义 `View` 绘制：黑底蓝图网格、双线机械图框、零点倒计时刻度盘、等宽积分大数字与朱红「已签」印章。

## 下载安装（Releases）

- 前往 [Releases](../../releases) 下载最新版 `WBCheckin-v1.0.0-release.apk`（约 49 KB）。
- 每个发布包都附 SHA-256 校验值，安装前请核对；发布包使用专用发布密钥签名（证书主体 `CN=WB Checkin, O=wb-checkin contributors`，不含任何个人身份信息）。
- **隐私承诺**：APK 内不含任何令牌、账号数据、构建机器路径或统计 SDK；安装后所有凭证只保存在应用私有目录。想自行验证？用 `unzip -p WBCheckin-v1.0.0-release.apk classes.dex | strings | grep -E "http|token"` 即可复查，DEX 中出现的域名只有 WorkBuddy 三个官方地址。
- 注意：Release 包使用专用发布密钥签名；如果你之前安装过其他签名的测试版本，需要先卸载再安装。

## 快速开始

### 安装与授权

1. **获取 APK**：在 Releases 下载已签名安装包，或按 [docs/BUILD.md](docs/BUILD.md) 自行构建（几十秒即可出包）。
2. **打开应用**，点击「国内版登录」或「国际版登录」：
   - 应用会自动调起浏览器打开官方授权页，**不需要在应用里输入 WorkBuddy 密码**；
   - 浏览器授权完成后切回应用（或稍等片刻），应用会自动完成凭证获取。
3. **首次权限引导**（只需允许一次）：
   - 允许「通知」权限（用于显示常驻状态与保活）；
   - 允许「闹钟和提醒 / 精确闹钟」权限（用于 0 点准时唤醒，不会响铃）；
   - 允许「忽略电池优化」（降低国产 ROM 查杀后台的概率）。
4. **国产 ROM 附加建议**（如 MIUI / HyperOS、ColorOS、OriginOS）：
   - 在系统「应用信息」里把本应用的省电策略设为「无限制」，并允许「自启动」。
   - 首次登录成功后，应用会自动检查当天是否已签到并补签一次。

### 日常使用

- 授权完直接按 **Home 键**回桌面即可。界面会关闭，通知栏留下一条静默状态通知。
- 想知道积分多少：看通知栏，或点通知上的「刷新积分」。
- 想看历史：点通知栏打开应用 →「签到历史」。

## 它是怎么做到省电和小内存的？

详细设计见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)，核心要点：

- **一次一闹钟链**：每次只向系统注册下一次零点的 `setExactAndAllowWhileIdle(RTC_WAKEUP)`，没有循环定时器、没有 `Handler` 轮询、没有 `JobScheduler` 周期任务。
- **短时唤醒执行**：唤醒接收器用 `goAsync()` 在后台线程完成 HTTP 请求并立即结束；临时 `PARTIAL_WAKE_LOCK` 随请求结束马上释放。
- **常驻服务零循环**：前台服务只负责挂一条 `IMPORTANCE_LOW` 静音 ongoing 通知（`setOnlyAlertOnce(true)`），内部没有任何循环或定时器。
- **离开即销毁界面**：后台只保留服务进程（0 个 Activity），因此纯后台内存只有约 7 MB 量级。
- **零第三方依赖**：不用 OkHttp、不用 Gson、不用 Compose、不用 WebView；网络用系统 `HttpURLConnection`，JSON 用系统 `org.json`，UI 用原生 `Canvas`。

## 权限清单

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 官方 OAuth 登录、签到与积分接口请求 |
| `POST_NOTIFICATIONS` | 显示常驻状态通知（Android 13+ 需用户授权） |
| `SCHEDULE_EXACT_ALARM` | 每天 00:00 精确唤醒签到（静默执行，无铃声） |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 承载常驻状态通知的前台服务 |
| `WAKE_LOCK` | 仅在网络请求期间短暂唤醒 CPU（≤120 秒） |
| `RECEIVE_BOOT_COMPLETED` | 开机后自动恢复闹钟并补签当天 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 引导用户允许电池优化豁免 |

**不申请的权限**：Root、无障碍、悬浮窗（`SYSTEM_ALERT_WINDOW`）、读取通讯录/短信/相册、设备管理员、精确位置、读取其他应用数据。

## 隐私说明

- 登录凭证（Access Token / Refresh Token）与历史记录仅保存在应用私有存储的 `SharedPreferences` 中，不写入公共存储、不备份到云端（`allowBackup=false`）。
- 应用只连接 WorkBuddy 官方域名（`copilot.tencent.com`、`www.codebuddy.cn`、`www.workbuddy.ai`），没有任何第三方统计、广告或上报 SDK。
- 卸载应用即彻底清除本地凭证与记录。

## 自行构建

不需要 Gradle，不需要 Android Studio。只要有 JDK 17+、Android SDK (platform android-34, build-tools) 和 `bash`：

```bash
./build.sh
# 输出：build/WBCheckin.apk（默认使用本机 debug 密钥签名，可直接 adb install 测试）
```

详细环境准备与正式发布签名说明见 [docs/BUILD.md](docs/BUILD.md)。

## 目录结构

```text
.
├── AndroidManifest.xml
├── build.sh                       # 纯命令行构建脚本（aapt2/javac/d8/apksigner）
├── res/                           # 主题、颜色、矢量图标
└── src/com/wbcheckin/app/
    ├── MainActivity.java          # 唯一 Activity：OAuth 登录引导、权限申请、通知回调
    ├── BlueprintView.java         # 自绘黑白蓝图 UI（登录页 / 仪表盘 / 历史账本）
    ├── WorkBuddy.java             # HTTP 层：OAuth、token 刷新、签到、余额查询
    ├── Engine.java                # 签到状态机：幂等、防重复、有限重试、开机补签
    ├── Scheduler.java             # 每日零点一次性闹钟调度与取消
    ├── CheckinReceiver.java       # 闹钟 / 开机 / 时间变更广播接收 + 临时 WakeLock
    ├── AgentService.java          # 只挂常驻通知的前台服务（无轮询循环）
    ├── Notifier.java              # 低优先级静音通知与渠道定义
    └── Store.java                 # SharedPreferences 状态与 180 条历史上限存储
```

## 开源协议与致谢

- 本项目采用 [MIT License](LICENSE) 开源。
- WorkBuddy 接口路径与请求头约定参考了 [xc3qaq/WorkBuddy-Hub-Android](https://github.com/xc3qaq/WorkBuddy-Hub-Android)（MIT License），完整署名见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 接口为 WorkBuddy 客户端自用接口而非公开开放 API；上游若调整接口或风控策略，本项目可能需相应适配。因使用本工具产生的任何账号风险由使用者自行承担。
