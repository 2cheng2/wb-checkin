# 参与贡献（Contributing）

欢迎 Issue 和 Pull Request！

## 基本原则

1. **保持极小、极低功耗**：不要引入 WebView、Compose、AndroidX 或第三方网络/JSON 库；不要添加后台轮询定时器。
2. **不要提交敏感文件**：切勿提交 `*.jks`、`*.keystore`、真实 Access Token / Refresh Token、个人账号截图或包含设备隐私的日志。仓库的 `.gitignore` 已默认排除签名文件与构建产物。
3. **最小权限**：新增 Android 权限前请说明必要性，并同步更新 README 权限表。

## 提交代码前自查

- `./build.sh` 能在本机完整编译出可安装 APK；
- 涉及定时或通知逻辑改动时，确认空闲状态下没有新增后台循环、没有常驻 WakeLock；
- 涉及协议或网络请求改动时，说明测试过的账号区域（国内版 / 国际版）与返回结果。

## 提交说明格式

推荐简明描述意图，例如：

```text
Fix retry scheduling after timezone change
Add enterprise quota display to notification
```

## 许可

提交代码即表示你同意以本项目的 [MIT License](LICENSE) 授权你的贡献。若修改了参考自上游 `WorkBuddy-Hub-Android` 的协议实现，请保留相应版权声明。
