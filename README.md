# LYNK DIY — 领克车联网第三方 Android 客户端（二创学习版）

一个用 Kotlin + Jetpack Compose 编写的领克（LYNK & CO）第三方 Android App，直连吉利 GRIC 云端，实现车况查看、远程控车、车辆位置、每日签到等功能。**本项目仅用于个人学习与二创研究，与吉利/领克官方无关。**

> ⚠️ **重要声明**
> - 本项目逆向了吉利/领克私有云端接口，仅供技术研究与个人自用。请勿用于商业用途、大规模分发或任何违反服务条款的行为。由此产生的账号风控、服务中断等后果由使用者自行承担。
> - **本项目不含任何个人凭据、车架号（VIN）、手机号、坐标或真实车牌**。所有示例数据均为脱敏假值。你必须使用**自己的领克账号**登录才能使用。
> - **本项目不含任何签名密钥**。GRIC/UAA 的白盒密钥需使用者自行从官方 App 提取并在本地配置（见下方「密钥配置」）。源码、脚本与文档均以占位符表示。
> - 接口与签名算法可能随官方 App 更新而失效，届时本项目也会不可用。

---

## 功能

| 功能 | 说明 |
|---|---|
| 车况查看 | 车门锁、车窗、电量/油量、里程、车内温度、胎压等，缓存秒开 + 云端刷新 + 休眠唤醒 |
| 远程控车 | 落锁/解锁、车窗、后备箱、空调等，二次确认 + 乐观更新 + 结果校验 |
| 车辆位置 | 高德公开瓦片（无需 Key），约 1 km 网格模糊化，不显示精确经纬度 |
| 360° 车模 | 30 帧真车实拍序列帧，拖动旋转 + 惯性衰减 |
| 会员中心 | Co 积分、成长值、每日自动签到与失败重试 |
| 后台轮询 | WorkManager 每 15 分钟拉一次车况，变化通知 |

## 快速开始

### 1. 环境
- Android Studio / JDK 17 / Android SDK 35
- 一台已安装领克官方 App、且账号下绑定了车辆的手机

### 2. 构建
用 Android Studio 打开 `LynkCoApp/`，等待 Gradle 同步后直接运行 `app` 到手机。
或命令行：

```bash
cd LynkCoApp
./gradlew :app:assembleDebug      # Windows 用 gradlew.bat
```

> 仓库使用阿里云 Maven 镜像加速。若路径含中文导致 AGP 报错，在 `gradle.properties` 加一行 `android.overridePathCheck=true`。

### 3. 密钥配置（必做）
项目**不附带任何签名密钥**。编译前需在仓库根目录创建 `secrets.properties`：

```bash
cp secrets.properties.example secrets.properties
# 编辑 secrets.properties，把每个 <...> 占位符换成你从官方 App 提取的真实值
```

需要配置 6 项：`GRIC_APP_SECRET`、`GRIC_AES_KEY`、`GRIC_AES_IV`、`UAA_H5_SECRET`、`UAA_NATIVE_SECRET`、`UAA_APP_SIGNATURE`。

- `secrets.properties` 已被 `.gitignore` 忽略，**不会上传**；模板 `secrets.properties.example` 可提交。
- 密钥留空时 App 仍能编译，但对应签名在运行时不可用。
- `scripts/` 下的 Python 脚本读取同一份文件；也可通过**同名环境变量**覆盖（优先级更高），便于 CI/本机不落盘。

### 4. 登录
首次打开会自动弹出登录页。输入你自己的领克账号手机号 → 完成滑块验证 → 短信验证码。登录成功后 App 会：
1. 用你账号的 GRIC JWT 拉取你名下的车辆列表（`favorite-vehicles`）；
2. 自动选取默认车辆的 VIN / 车系，绑定到后续所有请求；
3. 开始拉车况。凭据只保存在本机 `SharedPreferences`，**不会上传**。

> 账号需要已绑定车辆并开通车联网服务。若登录或拉取车辆失败，请检查账号状态与网络。

---

## 目录结构

```
.
├── LynkCoApp/                 # Android 工程（Kotlin + Compose）
│   └── app/src/main/
│       ├── assets/
│       │   ├── session.json        # 公共请求头模板（无凭据）
│       │   ├── sample_status.json  # 脱敏车况样本
│       │   └── car360/00–29.webp   # 30 帧车模素材（已换字标）
│       └── java/com/lynkco/diy/
│           ├── data/               # 网络、签名、token、车辆目录、缓存
│           ├── ui/                 # Compose 页面与组件
│           └── domain/             # 状态模型
├── secrets.properties.example # 密钥配置模板（可提交）
├── secrets.properties         # 本机真实密钥（被 gitignore，绝不提交）
├── docs/                      # 协议分析与开发文档（脱敏，密钥以占位符表示）
│   ├── API_DOCUMENTATION.md       # 接口协议总览
│   ├── 领克签名密钥链路分析.md
│   ├── 领克Token续期方案.md
│   ├── 领克车况字段映射.md
│   ├── 领克控车指令速查.md
│   └── 领克二创App开发清单.md
├── scripts/                   # 抓包/签名/素材处理辅助脚本（Python）
│   └── secret_config.py           # 统一读取密钥（环境变量 / secrets.properties）
└── tools_assets/              # 图标与车模原始素材（供再创作）
```

## 核心链路（供二创参考）

1. **登录**：手机号 + 极验 GT4 + 短信码 → UAA token → accessCode → GRIC JWT（`docs/API_DOCUMENTATION.md` §3）。
2. **车辆绑定**：登录后用无 `X-VEHICLE-*` 头的 `favorite-vehicles` 拉取本人车辆 VIN —— 这一步解开了「要先有 VIN 才能拿 VIN」的循环依赖。
3. **签名**：GRIC v2.1，`X-SIGNATURE = Base64(HMAC-SHA256(APP_SECRET, stringToSign))`，见 `data/GricSigner.kt`。
4. **车况/控车**：带完整车辆头访问 GRIC，签名逻辑见 `data/LynkApi.kt`。

## 已知限制

- 逆向接口不稳定，官方更新可能导致失效。
- token 明文存于私有 `SharedPreferences`，正式产品应迁移到 Android Keystore。
- 地图使用高德公开瓦片，模糊化仅保护展示层；主动点「打开地图」会传精确坐标给高德用于寻车。
- 车模为 30 帧实拍（12°/帧），非 3D 模型。

## 许可

本项目采用 MIT License，详见 [LICENSE](LICENSE)。**注意**：MIT 仅覆盖你自己编写的代码，不授予任何吉利/领克商标、接口或数据的使用权。

## 致谢

感谢开源社区对 Android 逆向与 Compose 的分享。本项目站在前人的分析之上，望后来者继续完善。
