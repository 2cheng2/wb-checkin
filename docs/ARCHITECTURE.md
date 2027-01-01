# 架构与省电原理（Architecture）

## 设计目标

把「每天零点做一次 HTTP 请求」这件事的常驻成本压到最低，让进程 99.9% 的时间处于无事可做的状态，同时保证熄屏、锁屏、Doze 下依然能准时执行。

## 模块分工

| 类 | 职责 | 是否常驻 |
| --- | --- | --- |
| `MainActivity` | 浏览器 OAuth 登录、系统权限引导、展示 UI；登录窗口期每 2 秒轮询一次 token 端点（最长 10 分钟） | 否，退到后台即 `finish()` |
| `BlueprintView` | 一个自定义 `View` 绘制全部页面（登录、仪表盘、历史） | 随 Activity 存亡 |
| `AgentService` | 前台服务，挂一条 `IMPORTANCE_LOW` ongoing 通知；处理通知栏「刷新积分」 | 是（仅服务与通知，无线程循环） |
| `Scheduler` | 计算下一个本地零点（`00:00:03`）并注册 `RTC_WAKEUP` 单次闹钟 | 否，纯静态工具 |
| `CheckinReceiver` | 接收零点闹钟、开机完成、时间/时区变化；触发签到逻辑 | 仅广播到达时存活数秒 |
| `Engine` | 串行化签到状态机：防并发、重试计数、最终失败落账、补签判断、token 过期处理 | 否，单次方法调用 |
| `WorkBuddy` | `HttpURLConnection` 封装 OAuth、刷新、签到、余额接口；401 时自动刷新一次并重试 | 否，用完即 `disconnect()` |
| `Notifier` | 渠道注册与通知文案生成（静音、无震动、不亮屏、非全屏） | 按需调用 |
| `Store` | `SharedPreferences` 读写凭证、余额缓存、最近 180 条历史记录 | 按需读写 |

## 每日调度链

```text
授权完成 / 服务启动
      │
      ▼
Scheduler.schedule() ──► setExactAndAllowWhileIdle(RTC_WAKEUP, 次日 00:00:03)
      │                                （无精确闹钟权限时降级为 setAndAllowWhileIdle）
      ▼
0 点到来（熄屏/Doze 也会触发）
      │
      ▼
CheckinReceiver.onReceive()
      │  goAsync() + 临时 PARTIAL_WAKE_LOCK（120s 超时上限）
      ▼
Engine.runScheduledCheckin()
      ├─ 今天已成功？ ──► 跳过签到，直接 Scheduler.schedule() 排明天
      ├─ 授权已过期？ ──► 取消闹钟并提醒重新登录
      ├─ 发起签到 POST /billing/meter/daily-checkin
      │    ├─ 成功 / 已签 ──► 查询积分、写入历史（每天最多一条该状态记录）、排明天
      │    └─ 失败 ──► 重试计数 < 2：安排 +3min / +10min 单次闹钟重试
      │                重试达上限：写一条失败历史，并直接排明天零点
      ▼
finally：释放 WakeLock，goAsync().finish()，进程回归休眠
```

### 为什么不用周期闹钟 / JobScheduler / 轮询服务？

- `setRepeating` 在 Doze 下不准，且跨天时区变化后容易漂移；
- 周期 `JobScheduler` 最小间隔被系统限制为 15 分钟，为了卡零点往往仍要在后台做时间比对；
- 常驻循环 + 定时 sleep 需要进程一直活着且容易被厂商清理；
- **单次闹钟链**每次执行后立刻把下一天的闹钟交给系统 `AlarmManager`，自己完全退出，功耗和内存开销最小。

## 如何做到不吵醒用户

1. 不使用系统时钟 App 的闹钟 intent，也不发 `setFullScreenIntent`；
2. 通知渠道为 `IMPORTANCE_LOW`，并显式关闭声音、震动和指示灯；
3. 所有更新都设置 `setOnlyAlertOnce(true)` 与 `setOngoing(true)`，更新通知不会发出提示音；
4. 后台执行全程不点亮屏幕、不弹出 Activity。

## 内存占用的来源与削减

- 关闭 `android:hardwareAccelerated="false"`，避免软件矢量界面触发 GPU 纹理上传与硬件加速图层缓存（实测关闭后 PSS 明显下降）。
- 不使用任何第三方库、图片解码库或字体文件；所有图形为代码内矢量线条。
- 离开应用时 `MainActivity` 主动 `finish()`，使进程内不再持有 `Activity` / `ViewRootImpl` / 绘制缓存。
- 因此「只挂通知服务」的纯后台状态实测 `PSS ≈ 7.1 MB`，其中 Java 堆分配量仅约 1.5 MB。
