# LynkCoDIY（Android 工程）

这是 [LYNK DIY](../README.md) 的 Android 工程（Kotlin + Jetpack Compose + Material 3，单 Activity）。

- 环境：JDK 17、Android SDK 35、Gradle 8.9（已含 wrapper）、Compose BOM 2024.12.01
- 用 Android Studio 打开本目录即可构建；命令行：`./gradlew :app:assembleDebug`（Windows 用 `gradlew.bat`）
- **构建前必须先配置密钥**：复制仓库根目录的 `secrets.properties.example` 为 `secrets.properties` 并填入你自己的密钥。`app/build.gradle.kts` 会读取它并注入 `BuildConfig`，源码中不含任何明文密钥；该文件已被 gitignore
- 首次打开需用自己的领克账号登录（见顶层 README「快速开始」）
- `app/src/main/assets/session.json` 仅为公共请求头模板，**不含任何账号凭据或车辆标识**
- 车况样本 `sample_status.json` 与车模素材均已脱敏

## 主要源码

- `data/` — 网络与签名（`LynkApi`、`GricSigner`）、UAA 登录（`UaaClient`）、token 续期（`TokenRenewer`）、车辆绑定（`VehicleDirectory`）、缓存（`StatusCache`）、签到（`AutoSign*`）、地图（`Geo`、`AmapTiles`）、WorkManager 轮询（`StatusWorker`）
- `ui/` — Compose 页面（首页、车况、车控、座舱、签到、地图卡、车模、登录）
- `domain/` — 车况状态模型 `VehicleState`

协议分析与开发文档见仓库根目录 `docs/`；辅助脚本见 `scripts/`。
