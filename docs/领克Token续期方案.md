# 领克 Token 续期方案（2026-12-20 调研与工具）

## 一、现状

- App 与 `lynkco_client.py` 用的 `AUTHORIZATION` 是 GRIC RS256 JWT，**有效期以 token 内 `exp` 为准（约 7 天）**；`assets/session.json` 只含公共请求头模板，不含任何 token。
- 续期需要「refreshToken」。手头的抓包只有 GRIC 业务请求（车况、控车），不含任何登录/刷新请求，也没有 refreshToken。
- 实测（2026-12-20 01:07–01:10）：官方 App 的 **UAA 域名无法被 mitmproxy 解密** —— `app-services.lynkco.com.cn`、`app-api-gw-toc.lynkco.com` 均报 `Client TLS handshake failed … does not trust the proxy's certificate`（App 自带信任策略，不信任用户 CA）；开着代理时官方 App「我的」页会退化成「点击登录」，关闭代理后立即恢复正常（本人账号仍在线）。
  → **UAA 的登录响应、UAA token/refreshToken 都抓不到**；GRIC 域名（`gric-api` / `gric-hf-api`）仍可正常拦截。

## 二、两条续期链（已实现于 `tools/token_renew.py`）

```
A. GRIC 直刷（最短）
   POST https://gric-api.geely.com/ms-midground-user/api/v1.0/user/auth/refresh/token
        body {"refreshToken":"<gric_refresh_token>"}      （GRIC v2.1 签名，无需 AUTHORIZATION）
        → data.accessToken + data.refreshToken + 过期时间

B. UAA 链（需要 UAA refreshToken 或有效 UAA token）
   GET  https://app-services.lynkco.com.cn/auth/login/refresh?refreshToken=..&deviceId=..
        （AliCloud H5 渠道签名，X-Ca-Key=204644386）
        → data.centerTokenDto.token / refreshToken
   GET  /auth/oauth2/access-code?scope=openid&state=vehiclenet      （头 token: bearer...）
        → data.accessCode
   POST https://gric-api.geely.com/ms-midground-user/api/v1.0/user/auth/get/token
        body {"authCode":"<accessCode>","identityType":"1"}         → 新 GRIC JWT
```

### 签名自检（`python tools/token_renew.py --selftest`，已通过）

- **UAA H5 签名**：`GET /auth/v1/security/config?type=GEE_TEST_V4`（头 tenantId=569001643002）→ HTTP 200 `code=success`，返回与文档相同的 captchaId `c0c2cbf62cbea3fab121d32a6389585a`。
- **GRIC v2.1 签名（ms-midground-user 域）**：用假 authCode 调 `user/auth/get/token` → 返回业务错误 `{"code":"code 已过期"}`（不是签名/403 错误），说明新域名的 POST 签名被服务端接受。

## 三、怎么拿到 refreshToken（按可行性排序）

1. **趁官方 App 自动刷新 GRIC JWT 时抓包（推荐，零改动）**
   - GRIC 域名可拦截；官方 App 在 JWT 临近/到达过期（12-24 02:01 前后）冷启动时会调 `auth/refresh/token` 或 `auth/get/token`，该请求的 body 里就有 `refreshToken`，响应里同时给出新的 accessToken + refreshToken。
   - 做法：PC 开 `mitmdump -s tools/capture_addon.py --listen-port 8080`，手机 `settings put global http_proxy <PC局域网IP>:8080`，打开官方 App 进「爱车」页停留 1–2 分钟即可；之后关代理（`:0`）。
   - 抓到后：`python tools/token_renew.py --gric-refresh-token <抓到的值> --apply`，并把新值记到 `tokens.json`；此后每次过期前用 `tokens.json` 里的最新 refreshToken 滚动续期（约 30 天，每次刷新都会返回新 refreshToken）。
2. **在官方 App 里重新登录一次**（用户自己操作短信验证码 + 滑块）—— 但 UAA 域名被 pin，抓不到登录响应，**对抓包无帮助**；除非用第 3 条自建登录页。
3. **自研 App 内置 UAA 登录（已实现并于 2026-12-20 01:28 真机实测通过，App v0.4）**
   - 实现：`ui/LoginScreen.kt` 三阶段（手机号 → 极验 GT4 滑块 WebView → 短信验证码），`UaaClient.kt`（H5 渠道签名 + `securityConfig` + `validateCaptcha(scene=mobileLoginSendsms)` + `sendSms` + `mobileCodeLogin` + `refresh` + `accessCode`），`GricAuth.kt`（accessCode 换 GRIC JWT、refreshToken 直刷），`TokenStore.kt`（本机存 UAA/GRIC token 与 refreshToken、随机 deviceId），`TokenRenewer.kt`（距过期 <24h 自动续期：GRIC refreshToken → UAA refresh → accessCode → GRIC 新 JWT；401 强制续期并重试）。
   - 实测结果（本人账号，H5 key `204644386` 全程可用，无需原生 key/appcode）：拖滑块 → `validateCaptcha` → `sendSms` 短信到达 → 输验证码 → `mobileCodeLogin` HTTP 200（UAA token 30 分钟、refreshToken 约 30 天）→ `accessCode` HTTP 200 → `GricAuth.getTokenByAccessCode` 成功换到 GRIC JWT（`brand=LYNKCO`，有效期以 token 内 `exp` 为准）→ 写入 `TokenStore`。新 JWT 请求 `status/latest` HTTP 200 `code=0`。
   - 续期实测：`adb shell am start -n com.lynkco.diy/.MainActivity --ez forceRenew true` → `LynkAuth: GRIC refresh ok accessExp=...`、`LynkToken: GRIC 直刷成功`、`force renew renewed=true`，随后车况拉取成功。UAA 链兜底（②）未单独实测。
   - 踩坑（已在代码修复）：① GT4 页面必须传 `args.apiServers: ["captcha4.geely.com"]`（数组、不带协议），否则 `gt4.js` 提前 return 报 `callNative` undefined；② POST 必须用 `ByteArray.toRequestBody("application/json")`，`String.toRequestBody` 会被 OkHttp 自动加 `; charset=utf-8` 导致 AliCloud 网关重算验签报 403 Invalid Signature；③ `result` 后页面还会发 `close`，校验/发短信期间必须忽略，否则直接被打回手机号页；④ 测试期间 PC 与手机时钟偏差约 15s 对网关时间戳无影响。

## 四、工具用法

```bash
cd tools
./venv/Scripts/python.exe token_renew.py --selftest
# 抓到 GRIC 刷新结果后：
./venv/Scripts/python.exe token_renew.py --gric-refresh-token <jwt> --apply
# 若拿到 UAA refreshToken：
./venv/Scripts/python.exe token_renew.py --uaa-refresh-token <bearer...> --device-id <deviceId> --apply
```

- `--apply` 会把新 JWT 写回 `LynkCoApp/app/src/main/assets/session.json`（APK 重新打包后生效）；`tokens.json` 留档最新 token/refreshToken（敏感，勿外传）。
- `tools/lynkco_client.py` 已改为优先读 `assets/session.json`，`--apply` 后 Python 端立刻用新 token。
- 工具只做换票，不会修改车辆状态。

## 五、兜底：如果 refreshToken 也失效/未登录时

- App 首页会显示「云端刷新失败：HTTP 401…（显示上次缓存）」并回落到缓存/离线样本（阶段 3 已实现），不会崩溃。
- 临时恢复：用 mitmproxy 抓一次官方 App 的任意 GRIC 请求（车况），把 `AUTHORIZATION` 头替换进 `assets/session.json` 后重新 `assembleDebug` 安装即可（即重新做一次当前 `session.json` 的生成方式）。

## 六、App 内登录与续期（v0.4）

- 入口：首页顶栏「登录 / 重新登录」；若云端返回 401，错误行会出现「去登录 ›」。
- 流程：输入手机号 → 点「获取验证码」（拉极验配置）→ 拖动滑块 → 自动 `validateCaptcha` + `sendSms` → 输入短信验证码 → 点「登录」→ `mobileCodeLogin` → 存 UAA token/refreshToken（`TokenStore`，SharedPreferences `tokens`）→ `accessCode` → GRIC `get/token` → 存 GRIC access/refreshToken 并立即用于请求。登录状态保存在本机，重启 App 仍有效。
- 自动续期：`TokenRenewer.ensureFresh()` 在前台拉取、后台 Worker、登录后都会尝试；GRIC token 剩余 <24h 时用 refreshToken 换新，失败则走 UAA refreshToken 链；请求 401 会强制续期并重试一次。日志过滤：`adb logcat -s LynkToken:* LynkAuth:* LynkUaa:*`。
- 强制续期自测（真实消费一次 refreshToken 并写回新 token，已验证通过）：
  ```bash
  adb shell am start -n com.lynkco.diy/.MainActivity --ez forceRenew true
  # 日志应出现 LynkAuth: GRIC refresh ok accessExp=... / LynkToken: GRIC 直刷成功
  ```
- 验证登录是否成功落盘：`adb shell run-as com.lynkco.diy cat shared_prefs/tokens.xml`（debug 包可读；敏感）。
- 退出登录/清理：清除 App 数据或卸载重装即可（`clearAuth()` 仅清 token 字段）。
