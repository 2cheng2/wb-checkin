# 构建指南（Building）

项目不依赖 Gradle 或 AndroidX，任何装有标准 Android SDK 命令行工具的机器都可以在几十秒内构建完成。

## 环境要求

1. **JDK 17 或更高版本**（含 `javac`、`jar`、`keytool`）。
2. **Android SDK**：
   - Platform：`android-34`（推荐；与较老的 Debian/Ubuntu aapt2 2.19 也兼容）
   - Build-tools：34.x（提供 `d8`、`zipalign`、`apksigner`）
   - `aapt2`（build-tools 自带或系统包管理器安装）
3. `python3` 或 `zip`（可选；两者都没有时脚本会自动用 JDK 自带 `jar uf` 合并 dex）。

## 快速构建（本机测试）

```bash
export ANDROID_HOME=/path/to/android-sdk   # 例如 ~/Android/Sdk
./build.sh
```

产物：`build/WBCheckin.apk`。

- 不指定签名变量时，脚本会自动创建或使用本机 `~/.android/debug.keystore`（Android 标准 debug 密钥）签名，可直接安装测试：

  ```bash
  adb install -r build/WBCheckin.apk
  ```

## 发布签名（Release）

**不要把你的正式签名 `.jks` 文件或密码提交进仓库。** 用环境变量把密钥交给构建脚本即可：

```bash
export WB_KEYSTORE=/path/outside/repo/my-release.jks
export WB_KEYSTORE_PASS='你的密钥库密码'
export WB_KEY_ALIAS='你的别名'
export WB_KEY_PASS='你的密钥密码'   # 可省略，默认与密钥库密码相同

./build.sh
# 产物：build/WBCheckin.apk（v2/v3 签名）
```

如需生成一个全新的发布密钥（只在你本机执行一次）：

```bash
keytool -genkeypair -keystore ~/my-wb-release.jks \
  -alias wbrelease -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=My WB Checkin Release"
```

> 提示：Android 覆盖升级要求**前后签名密钥一致**。一旦公开分发正式包，请妥善备份你的正式密钥文件，仓库只会忽略 `*.jks` / `*.keystore`。

## 环境变量一览

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `ANDROID_HOME` | 自动探测 `~/Android/Sdk` 等标准路径 | Android SDK 根目录 |
| `BUILD_TOOLS_VERSION` | `34.0.0` | 使用的 build-tools 版本目录 |
| `ANDROID_JAR` | `$ANDROID_HOME/platforms/android-34/android.jar` | 编译用平台 jar |
| `AAPT2` / `D8` / `ZIPALIGN` / `APKSIGNER` | 自动探测 | 手动指定各工具二进制路径（ARM64 交叉环境很实用） |
| `VERSION_CODE` / `VERSION_NAME` | `1` / `1.0.0` | 构建版本号覆盖 |
| `WB_KEYSTORE` 等 | 未设置（走 debug 签名） | 发布签名配置 |

## 常见问题

- **`aapt2: RES_TABLE_TYPE_TYPE entry offsets overlap`**：你正在用 aapt2 2.19（Debian/Ubuntu 包）链接 `android-35/36` 的 `android.jar`。请改用 `platforms/android-34/android.jar`（默认即如此）。
- **ARM64 Linux / 手机上 `zipalign: cannot execute`**：Google 官方 build-tools 里的 `zipalign`/`aapt2` 是 x86_64 程序。脚本会自动检测无法运行的二进制并回退到 `PATH` 中可运行的 ARM64 版本；也可通过 `AAPT2=/path/aapt2 ZIPALIGN=/path/zipalign ./build.sh` 显式指定。
