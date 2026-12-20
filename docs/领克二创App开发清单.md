# 领克二创 App 开发清单

> 目标：复刻截图里的原生 Android 客户端（Kotlin + Jetpack Compose），数据来自官方云端接口，UI 全部自绘。
> 用法：按阶段推进，每完成一项勾掉；每个阶段末尾有「验收」，过了再进下一阶段。
> **进度（2026-12-20 05:18 真机确认）：v0.13.2 完成 —— 按用户截图框选的坐标，车辆位置改为模糊显示：卡片不显示精确经纬度与地点名（`Geo.fuzzy` 约 1 km 网格中心 + z=15 + 高德 `scl=2` 无注记底图），仅显示「位置已模糊 · 约 1 km 范围」，主动点「打开地图」仍传精确坐标用于寻车；`versionCode 17 / 0.13.2`，页脚 v0.13.2，APK 约 11.5MB。此前（2026-12-20 04:56）：v0.13.1 完成 —— 按用户要求把车模退回最初的 30 帧纯实拍（12°/帧，`assets/car360/00–29.webp`，1.1MB，全部原始实拍、不用光流插值帧），但「那些字体还是不需要的」：卡片顶部车型文字与底部车窗/车门/后备箱胶囊保持不显示；**车牌仍是用户指定的 LYNK & CO 字标**（回退用的是当时贴好字标的 `tools/car360_src30/` 30 帧）。删掉 v0.13.0 的吸附逻辑与 360 帧素材（`COUNT=30`、`ANGLE_PER_FRAME=12`、`frameForAngle(deg)=floorMod(deg/12,30)`、两位补零 assetName，惯性按 30 帧换算 `FLING_MAX=42 帧/秒`/`FLING_MIN=1.2 帧/秒`）；`CarModel` 角度读数 `frame×12`；`versionCode 16 / 0.13.1`，页脚 v0.13.1，APK 约 12MB（比 21.3MB 小 9.3MB）；真机验证冷启动 84° 静止、甩动停 108°（实拍帧）、停稳后截图一致，84°/000° 牌照字标清晰，截图 `c3_v131_home_84.png`、`c4_v131_stop_108.png`、`c5_v131_frame000_plate.png`。此前（2026-12-20 04:44）：v0.13.0 完成 —— 用户反馈「滑动完视角模型有点烂掉」，定位为停在光流插值帧（原素材只有 30 张实拍、12°/帧，跨 12° 视差与自遮挡让插值帧扭曲）；方案 A：拖动/惯性仍用 360 帧顺滑，滑停后 160ms 内 easeOutCubic 吸附到最近原始实拍帧（12° 倍数 30 档），静止画面永远清晰。`Car360.ORIG_STEP = 12`、`SNAP_MS = 160f`，帧时钟改两阶段 `LaunchedEffect(active, flingId)`，松手/点击打断惯性也触发吸附、拖动立即取消吸附；`versionCode 15 / 0.13.0`，页脚 v0.13.0，APK 约 21.3MB；真机验证停在 096° / 072°（均 12 倍数）、停稳后两张截图像素一致，截图 `c0_v13_home_84.png`、`c1_v13_stop_096.png`、`c2_v13_stop_072.png`；诊断对比图 `c_360_interp_zoom.png`、`c_360_interp_72_84.png`。此前（2026-12-20 04:34）：v0.12.2 完成 —— 首页车模升到 360 帧（1°/帧）：原 30 帧（12°/帧，`tools/car360_src30/`）用双向 DIS 光流插值生成 `assets/car360/000–359.webp`（`tools/make_360_frames.py`，就近帧作前景 + 另一方向补洞，约 9.9MB；第 84 帧 = 原第 7 帧，默认视角仍 84°）；`Car360` 帧数 360、LRU 36 帧、单消费者解码器（最新目标帧优先、±1…±8 预取）、惯性按 360 帧换算（封顶 504 帧/秒）；卡片去掉顶部「LYNK & CO · 2023款 · 360° 实拍 / 03+ Racing 四驱版」两行文字和底部「车窗 / 车门 / 后备箱」状态胶囊，只留车模 + 落锁/车控 + 右下角「拖动旋转」/角度读数；松手后惯性减速、停在哪一帧就停在哪不回弹；APK 约 21.3MB；`versionCode 14 / 0.12.2`；真机截图 `a5_home_s.jpg`、`b1_stop_card.png`、`b2_home_final.png`。此前（2026-12-20 04:20）：v0.12.1 完成 —— 车模默认视角改为 84°（第 7 帧）并关掉自动旋转（不拖就固定不动，惯性帧时钟只在松手带速度时启动）；30 帧实拍图里的「汽车之家」牌照抹成白底再统一贴上 `LYNK & CO` 字标（`tools/remove_plate.py` 洪泛+Laplace 补全去字、`tools/apply_plate_logo.py` 单应透视贴字标；24 帧有牌照，9/10/11/24/25

## 阶段 0 · 准备与环境

- [ ] 准备一个**小号**：官方 App 里把车辆共享给这个小号，二创 App 用小号登录，避免单点登录互踢（v0.4 实测登录用的是本人主账号，小号迁移待做）
- [ ] 安装 Android Studio（最新稳定版）、JDK 17
- [x] 搭抓包环境：`tools/` 下已装 platform-tools(adb 37) + mitmproxy，真机无线调试配对、CA 证书经系统 UI 安装成功
- [x] 通读参考仓库的协议/签名文档：`tools/API_DOCUMENTATION.md`（lynkco-assistant v4.3.1 实机逆向，76KB）
- [x] 签名参数确认：GRIC secret / AES key / AES IV 已从协议文档取得，432 条抓包 `X-SIGNATURE` 100% 复现，**无需 native 提取、无需模拟器/WSL2/Frida**
- [x] 验收替代项：脚本已直连云端拿到实时车况（HTTP 200 / `code=0`），见 `领克车况字段映射.md`

## 阶段 1 · 协议打通（先用 Python / Postman，不写 App）

- [x] UAA 登录：手机号 + 验证码（含极验滑块处理），拿 accessToken / refreshToken —— **App v0.4 已实现并真机实测通过（2026-12-20 01:28）**：`LoginScreen.kt` + `UaaClient.kt`（手机号 → GT4 滑块 WebView → `validateCaptcha` → `sendSms` → 短信验证码 → `mobileCodeLogin`）→ `accessCode` → `GricAuth` 换 GRIC JWT/refreshToken → 存 `TokenStore`。实测 UAA token 有效期 30 分钟、refreshToken 30 天；已修坑：GT4 需 `apiServers` 数组、POST 必须 `ByteArray.toRequestBody` 避免 OkHttp 加 charset 致 403、`result` 后的 `close` 事件不能重置阶段。工具 `tools/token_renew.py` 保留作自检与 PC 端兜底
- [x] 用 accessCode 换 GRIC 的 RS256 JWT，记录过期时间与续期方式 —— `GricAuth.getTokenByAccessCode` 实测换到 RS256 JWT（`brand=LYNKCO`，有效期以 token 内 `exp` 为准），新 JWT 请求 `status/latest` HTTP 200 `code=0`；`TokenRenewer.ensureFresh` 实测（`--ez forceRenew true`）：GRIC refreshToken 直刷成功、新 JWT 写回（refreshToken 约 30 天）；距过期 <24h 自动续，401 强制续期重试。UAA 链兜底分支未单独实测
- [x] GRIC 实时车况：21 个白名单请求头 + HMAC-SHA256 签名 + AES-128-CBC 加密 VIN，拿到 JSON（`tools/lynkco_client.py`）
- [x] 字段盘点：81 个字段已对应到截图模块，见 `领克车况字段映射.md`
- [x] 控车指令抓包：解锁/上锁、空调开关与温度、寻车/闪灯、车窗、座椅加热/通风、座舱通风、极速降温/升温，共 12 类 + 轮询流程，见 `领克控车指令速查.md`；引擎启动按要求未抓
- [ ] 控车指令"用脚本发一次"：抓包阶段均由官方 App 操作完成，脚本发送留到阶段 5
- [x] 验收（读）：脚本能读一次车况；解锁并轮询到状态翻转已在官方 App 实测，脚本侧留到阶段 5

## 阶段 2 · Android 工程骨架 ✅ 已完成（2026-12-20 00:37）

- [x] 新建工程 `LynkCoApp/`：minSdk 26 / compileSdk 35，Kotlin 2.0.21，Compose BOM 2024.12.01 + Material 3，AGP 8.7.3 + Gradle 8.9
- [x] 依赖：OkHttp 4.12（Android 自带 javax.crypto，无需 BouncyCastle）、coroutines-android；`settings.gradle.kts` 配阿里云 Maven 镜像
- [x] 包结构：`data/`（GricSigner、SessionStore、LynkApi、VehicleRepository）、`domain/`（VehicleState）、`ui/`（HomeScreen、EnergyScreen、theme）
- [x] Python 签名器翻成 Kotlin（`GricSigner.kt`），真机实测云端 HTTP 200，签名结果被服务端接受
- [x] `allowBackup=false`、`usesCleartextTraffic=false` 已设；token 暂在 `assets/session.json`，正式版改为 Keystore 存储
- [x] 验收：`assembleDebug` 编译成功，`adb install` 到一加 15，首页显示"云端"实时数据、详情页字段全部一致
- [x] 后台 WorkManager 轮询、StateFlow 重构已在阶段 3 完成；Navigation Compose 仍用单 Activity 内 `screen` 状态切换（含系统返回键处理）

## 阶段 3 · 只读页面 + 状态管理 ✅ 已完成（2026-12-20 01:05，真机验证）

- [x] `VehicleState` 模型 + Repository + StateFlow：`ui/MainViewModel.kt` 持有 `StateFlow<MainUiState>`（state/offline/fromCache/error/refreshing/pending/phase/result/confirmTarget/skipConfirm/toast），`MainActivity` 只做渲染与生命周期驱动
- [x] 「车况与能源」详情页：续航/油量、四轮胎压 + 温度、门窗/机盖/尾门/充电口、总里程、位置、距下次保养；阶段 3 新增门锁（四门/尾门）、电子手刹、冷却液温度/液位、机油/刹车油/玻璃水位、后排座椅加热通风、后窗除霜
- [x] 展示 `updateTime`（「数据更新于 MM-dd HH:mm:ss（刚刚 / N 分钟前）」），超过 15 分钟标「车辆休眠，数据为上次上报」并变琥珀色；缓存/样本/云端来源分别标注
- [x] 轮询策略：前台 60s（`repeatOnLifecycle(STARTED)`，退后台自动停）；后台 WorkManager 每 15min（`StatusWorker`，写缓存 + 关键字段变化发通知）；首页与详情页均支持下拉刷新（`PullToRefreshBox`）
- [x] 缓存：`StatusCache`（SharedPreferences 存最近一次成功 JSON），冷启动秒开 → 云端覆盖；网络失败回落缓存而非离线样本
- [ ] 验收：详情页数值与官方 App 一致（已与实测抓包字段逐项核对；官方 App 未再打开并排比对）
- 已知：Android 13+ 通知权限首次启动会弹系统授权框；后台轮询 15 分钟为 WorkManager 最小周期，且国产 ROM 可能进一步延迟

## 阶段 4 · 首页复刻（v0.5 主体完成，2026-12-20 01:43 真机验证）

- [x] 主题：背景 `#0A0A0A`、卡片 `#151515`、圆角 20dp、大数字 56sp、绿色状态点（`theme/Theme.kt`）
- [x] 顶部：昵称 + 续航/油量 + 状态行（已落锁 · 坐标 · 车内温度）+ 数据时间/相对时间/来源/休眠滞后 + 刷新/登录
- [x] 车模区：俯视矢量车（`ui/CarModel.kt`，Canvas 自绘）—— 绿色/琥珀外发光表示锁状态，四门开启摆出琥珀门板、四侧窗/天窗/后备箱/机盖开启高亮、空调开启座舱蓝光；顶部锁状态胶囊、底部车窗/车门/后备箱胶囊；点击打开「更多车控」；预留后续换真 3D 模型
- [x] 四宫格快捷按钮：解锁/上锁/空调切换/寻车（四宫格，哨兵本车无能力已删除）
- [x] 座舱与空调卡（车内温度 / PM2.5 / 空调/加热/通风摘要 + 状态灯）
- [x] 车辆位置地图卡（v0.13.2 模糊化）：高德公开**不含注记**瓦片 `scl=2&style=7`、z=15（无需 Key，`data/AmapTiles.kt` 内存+磁盘缓存，key 加 `no-label/` 与旧缓存隔离），WGS84→GCJ-02 纠偏后由 `Geo.fuzzy` 吸附到约 1 km 网格中心（`data/Geo.kt`），ColorMatrix 暗色化，中心绿点只代表公里级区域；**不显示精确经纬度、不显示地点名**，左下角为「位置已模糊 · 约 1 km 范围」+ 相对时间 + © 高德地图；点击 `androidamap://viewMap` 打开高德时仍用精确坐标（`geo:` 兜底）
- [x] 通栏「车况与能源」摘要（胎压 · 里程 · 电压）
- [x] ~~双列入口：哨兵模式、行车影像、蓝牙钥匙、车机生态 LKStore~~ → **已删除**（2026-12-20 本车无这些配置，首页卡片与 `VehicleState.strangerMode`、详情页哨兵字段一并移除）
- [x] 车模（v0.13.1）：2023 款 03+ Racing 四驱版真车实拍 360° 序列帧 —— 30 帧（12°/帧，全部原始实拍、不用光流插值），`Car360` 默认 84° 固定、拖动旋转 / 松手惯性减速停在实拍帧，画面始终清晰、不自动转；牌照 LYNK & CO 字标；卡片无车型文字、无底部状态胶囊；不做改装
- [ ] 可选：顶部天气与逆地理地址（需高德/腾讯开放平台 Key）
- [x] 验收：真机截图 `tools/shots_stage7/05_home_car_map.png`、`06_home_map.png`、`07_car_sheet.png`，与截图布局/视觉一致

## 阶段 5 · 控车 ✅ 已完成（2026-12-20 00:53，真机实测）

- [x] 指令封装：`ControlCommand.kt` 按 `领克控车指令速查.md` 实现 12 类抓包指令（解锁/上锁、寻车/闪灯、一键透气/全开/关窗、空调 15.5°C/28.5°C/关闭、主驾加热/通风、座舱通风）；副驾加热/通风按主驾参数对称推断（确认框标注「推断」，未实测）
- [x] `ControlRepository.kt`：下发 → 取 `sessionId` → 每 2.5s 轮询 `queryProcessResult` 直到 `description` 出现 → 轮询 `status/latest` 校验翻转（最多 4 次 ≈ 8s）→ 失败/超时回滚；实测翻转耗时约 3 秒
- [x] 乐观更新 + 二次确认（可勾「下次不再提醒」，`control.skip_confirm`）+ 结果横幅/Toast（成功绿、失败红并提示已回滚）
- [x] 首页四宫格（解锁/上锁/空调切换/寻车）、「更多车控」底部面板、详情页快捷控车；执行中横幅 + 按钮禁用 + 阻止轮询覆盖
- [x] 真机实测（一加 15）：解锁（已落锁→未落锁，`verified=true`）→ 上锁（→已落锁，`verified=true`）→ 关闭车窗（已是目标状态，直接成功）→ 闪灯（无状态校验，`checkStatus=false` 分支）；结束时车辆已落锁、门窗全关、空调关闭
- [ ] 错误处理补充：token 失效 → 重新登录（App 内登录页 + 401 自动续期/重试已实现并实测，见阶段 1）；风控退避重试未做；**失败回滚已在真车触发**（2026-12-20 01:04 上锁指令 35 秒内未收到 `description`，界面红色横幅「等待车辆响应超时（35 秒内未确认）」并回滚，云端复核车辆仍已落锁）
- 提示：T-Box 休眠时指令受理后 `description` 可能迟迟不回（实测一次 35s 超时），此时并非一定失败，重新下发常可唤醒；可考虑后续把 `QUERY_MAX_ATTEMPTS` 或提示文案调优

## 阶段 6 · 增强（按需）

- [x] 车模：转台序列帧（v0.13.1 回到最初 30 帧 12°/帧纯实拍，`Car360`；不再用光流插值帧，画面始终清晰）；可选更高清/更多角度实拍帧或 glTF + SceneView/Filament
- [ ] 地图卡：高德/腾讯地图 SDK 静态图 + 逆地理编码
- [x] **行程签到 / Co 币**：UAA 签到与积分接口 —— **v0.6 已实现并真机实测（2026-12-20 01:51）**：`MemberScreen.kt` + `MemberRepository.kt` + `UaaClient.kt` 扩展（原生渠道 203760416 签名 + KeyVault `X-Signature`）；首页底部入口卡 → 账号卡（Co 积分/能量体/等级/过期提示）、每日签到（立即签到 / 已签到）、月度日历（已签绿点/今日描边）、里程碑（还差 N 天/已达成）、积分与资产明细；实测今日签到成功 `rewardEnergyNumber=2`、连续签到 6→7 天、能量体 584→586、日历 20 日点亮。v0.7 补充「分享热爱」：`MemberScreen` 新增分享卡，原生 `getShareCode` → H5 `shareReporting`，真机实测能量体 586→588（+2）、Co 积分 75→80（+5）。v0.8 全自动：`data/AutoSign.kt`（`AutoSignRunner` + `AutoSignWorker`）每天后台每 12h 自动检查并完成签到与分享、打开 App 静默补跑、完成后通知，无需手动点击。v0.9 定时与通知：`data/AutoSignSchedule.kt`（`AutoSignPrefs` + `AutoSignScheduler`）签到页「自动签到 · 总开关」Switch + 每天开始时间（24 小时制双列滚轮弹窗 `WheelColumn`：时 00–23 / 分 00–59 上下滑动自动吸附居中，LazyColumn + rememberSnapFlingBehavior，默认 08:00），WorkManager 单次任务链 `auto_sign_task`：到点执行，成功排明天同一时间，失败每 30 分钟重试并每次发状态栏通知（成功 id 7001 / 失败 id 7002，互相清除，点击通知进签到页）；关闭开关即取消任务并停发通知。未做：补签、其他积分任务、领券
- [ ] 桌面小组件：Glance
- [ ] 推送：国内 FCM 不可用，做前台轮询或接厂商推送
- [ ] 蓝牙钥匙：最后做，本地 BLE（参考 `LynkCoPassiveKey`）
- [ ] 可选 Docker 后端：密钥托管、token 续期、后台轮询、推送；前端只换 `baseUrl`

## 风险与合规

- [x] 密钥已确认，但仍不进 git、不进截图、不发群；`tools/capture/` 含 token，属敏感目录
- [ ] 单点登录：正式版只用小号跑二创 App，官方 App 照常使用
- [ ] 官方发版可能换 key 或加加固，预留重新核对流程
- [ ] 车模图、logo 有版权：自用，不公开分发 APK
- [ ] 只控自己的车；接口报 401/403/业务码时做好提示与降级

## 已产出成果

| 文件 | 内容 |
|---|---|
| `领克二创App开发清单.md` | 本清单 |
| `领克控车指令速查.md` | 控车端点、轮询、12 类指令、地图页、状态对照 |
| `领克签名密钥链路分析.md` | 密钥、21 头白名单、待签串规则、密钥链路结论 |
| `领克Token续期方案.md` | UAA/GRIC 两条续期链、UAA 域名 pin 实测结论、refreshToken 获取途径、工具用法 |
| `tools/token_renew.py` | Token 续期工具（UAA H5 签名 + GRIC v2.1），`--selftest` 已对线上接口自检通过 |
| `领克车况字段映射.md` | 81 个字段到截图模块的映射、实时性说明、实现要点 |
| `tools/lynkco_client.py` | 最小只读客户端原型（可运行） |
| `tools/verify_signature.py` | 签名器 + 432 条抓包全量验证 |
| `LynkCoApp/`                                          | Android 工程源码（Kotlin + Compose + ViewModel/StateFlow + WorkManager），见 `LynkCoApp/README.md`；v0.13.1：应用名「LYNK」+ 双色拉丝 Logo 图标（`tools/make_icon_lynk.py`，`mipmap-*` 自适应/圆形/圆角）；首页 30 帧（12°/帧）实拍展厅车模（`Car360`：`assets/car360/00–29.webp`、默认 84° 不自动转 + 拖动旋转 + 惯性停在实拍帧，卡片无车型文字与状态胶囊）；牌照换 LYNK & CO 字标，`tools/remove_plate.py` + `tools/apply_plate_logo.py`；`CarModel` 展厅卡片，已去掉改装）；v0.13.2：车辆位置地图卡模糊化（`Geo.fuzzy` 约 1 km 网格 + z=15 + 高德 `scl=2` 无注记瓦片，不显示精确经纬度/地点名，主动打开高德仍用精确坐标）；v0.10：底部导航 5 窗口左右滑动（`AppShell`/`VehicleScreen`/`ControlScreen`/`CabinScreen`/`MemberScreen`）+ 再按一次退出 + 仿官方车辆状态页 + 12 类控车、下拉刷新、缓存秒开、后台轮询与变化通知、内置 UAA 登录与自动续期、高德瓦片暗色地图卡、自动签到总开关 + 每天开始时间 + 成败通知 + 失败每 30 分钟重试并通知、自动分享热爱与 Co 币（`AutoSign` / `AutoSignSchedule`；`MemberScreen`/`MemberRepository`/`UaaClient` 原生渠道 + KeyVault 签名 + H5 分享上报）；已删本车没有的哨兵/行车影像/蓝牙钥匙/LKStore 入口 |
| `LynkCoApp/app/build/outputs/apk/debug/app-debug.apk` | 已装到手机的 debug APK（v0.13.2，约 11.5MB，含 30 帧实拍素材与调试凭据，勿外传）                                                                                                                                                                                           |
| `tools/shots_stage6/` | 阶段 3 真机截图：首页新鲜度标注、下拉刷新指示器、详情页、待执行横幅、超时回滚 |
| `tools/shots_stage7/`                                 | 截图：01–04（v0.4 登录入口/登录页/滑块/登录后首页）、05–07（v0.5 车模/地图卡/更多车控）、10–14（v0.6 首页底部签到入口/签到页/签到后日历与里程碑）、27–30（v0.7 分享热爱卡/分享完成 +2 能量体 +5 积分）、31（v0.8 全自动签到/分享页面）、32–47（v0.9 总开关卡/时间表盘弹窗/成功与失败状态栏通知/关闭开关/点通知进签到页）、48–56（v0.9 双列滚轮时间弹窗：初始 08:00、滑动到 10:01 吸附、滑回 08:00、确认后页面）、61–68（v0.10 首页/车况轮胎/车况发动机舱/车控/座舱/首页地图/再按一次退出/登录覆盖层）、74/78/80（v0.11 首页 3D 车模+尾翼/改装车库面板/系统应用详情图标）、84–90（v0.12 LYNK 实拍 360° 展厅车模：首页/拖动/惯性/纵滑不误转/切页/桌面图标与放大）、9a/99（v0.12.1 默认 84° 静止卡片 + 牌照 LYNK & CO 字标 + 拖动多角度）、a5/b1/b2（v0.12.2 360 帧车模：默认 84° 首页、停在 026° 卡片、无文字无状态胶囊）、c_360_interp_*（v0.13.0 插值帧失真诊断对比）、c0/c1/c2（v0.13.0 默认 84° 首页、甩动停 096°、慢拖停 072° 吸附原实拍帧）、c3/c4/c5（v0.13.1 默认 84° 首页、甩动停 108° 纯实拍、000° 牌照 LYNK & CO 字标）、c6/c7（v0.13.2 真机最终版：首页与地图卡，无注记底图、左下角不显示坐标）、c8（本地模拟的无注记瓦片最终效果预览） |
| `tools/toolchain/` | 本地工具链：JDK 17、Gradle 8.9、Android SDK 35（约 1.2GB） |
| `tools/capture/` | 抓包原始样本（含 token，勿外传） |

## 参考仓库

| 用途 | 仓库 |
|---|---|
| Compose 原生客户端 + UAA/GRIC 协议文档 | `STlxx-lin/lynkco-assistant` |
| 国内 HA 只读集成、签名机制说明 | `hotkong/lynkco_cn` |
| UAA 密钥提取 / 青龙签到（本方案已不需要） | `lingco795/LynkCoHelper-QingLong` |
| 控车指令参考（吉利银河，同源后端） | `suyunkai/geely-galaxy-assistant` |
| 蓝牙钥匙 / 无感进入 + 官方 App 逆向报告 | `BanShan-Alec/LynkCoPassiveKey` |
| 签到/抓包脚本 | `HH1F/lynkco-autosign`、`Cokelce/lynkco-daily` |
