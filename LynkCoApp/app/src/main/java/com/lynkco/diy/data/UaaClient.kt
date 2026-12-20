package com.lynkco.diy.data

import android.os.Build
import android.util.Base64
import android.util.Log
import com.lynkco.diy.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 领克 UAA 网关（app-services.lynkco.com.cn）客户端：AliCloud H5 渠道签名（X-Ca-Key 204644386）。
 * 已实测：security/config、sendSms、mobileCodeLogin 网关验签均通过（业务错误而非 403）。
 * 协议见 tools/API_DOCUMENTATION.md §2.1、§3.1–3.8；参考实现 tools/token_renew.py。
 */
class UaaClient {

    data class SecurityConfig(
        val resourcePath: String,
        val captchaId: String,
        /** 极验 apiServer，如 https://captcha4.geely.com */
        val apiServer: String,
    )

    data class TokenDto(
        val token: String,
        val refreshToken: String?,
        val expireAt: Long,
        val refreshExpireAt: Long,
    )

    companion object {
        const val BASE = "https://app-services.lynkco.com.cn"
        /** 个人中心 / 积分 / 签到 / 任务网关 */
        const val GW = "https://app-api-gw-toc.lynkco.com"
        private const val H5_KEY = "204644386"
        // 密钥来自本地 secrets.properties（经 BuildConfig 注入），不在源码硬编码
        private val H5_SECRET = BuildConfig.UAA_H5_SECRET
        /** 原生 Android 渠道（仅签名/签到等强风控接口放行，见 API_DOCUMENTATION §2.1.1） */
        private const val NATIVE_KEY = "203760416"
        private val NATIVE_SECRET = BuildConfig.UAA_NATIVE_SECRET
        private const val TENANT = "569001643002"
        const val APP_VERSION = "4.3.1"

        /** 待签串：METHOD / Accept / Content-MD5(空) / Content-Type / Date(空) / X-Ca-* 四行 / path?sortedQuery */
        private fun signHeaders(method: String, pathWithQuery: String, contentType: String = "application/json"): LinkedHashMap<String, String> {
            val ts = System.currentTimeMillis().toString()
            val nonce = UUID.randomUUID().toString()
            val accept = "*/*"
            val toSign = buildString {
                append(method.uppercase()).append('\n')
                append(accept).append('\n')
                append('\n')
                append(contentType).append('\n')
                append('\n')
                append("X-Ca-Key:").append(H5_KEY).append('\n')
                append("X-Ca-Nonce:").append(nonce).append('\n')
                append("X-Ca-Signature-Method:HmacSHA256").append('\n')
                append("X-Ca-Timestamp:").append(ts).append('\n')
                append(pathWithQuery)
            }
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(H5_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            }
            val sig = Base64.encodeToString(mac.doFinal(toSign.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            return linkedMapOf(
                "Accept" to accept,
                "Content-Type" to contentType,
                "X-Ca-Key" to H5_KEY,
                "X-Ca-Nonce" to nonce,
                "X-Ca-Signature-Method" to "HmacSHA256",
                "X-Ca-Timestamp" to ts,
                "X-Ca-Signature" to sig,
                "X-Ca-Signature-Headers" to "X-Ca-Key,X-Ca-Signature-Method,X-Ca-Nonce,X-Ca-Timestamp",
            )
        }

        private fun qs(query: Map<String, String>): String =
            query.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

        private fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }

    private val client = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()

    private fun request(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        token: String? = null,
        body: JSONObject? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        contentType: String = "application/json",
        base: String = BASE,
        logTag: String = "LynkUaa",
    ): JSONObject {
        val pq = if (query.isEmpty()) path else "$path?${qs(query)}"
        val h = signHeaders(method, pq, contentType)
        if (token != null) h["token"] = token
        h.putAll(extraHeaders)
        // 坑（API_DOCUMENTATION §2.1）：String.toRequestBody 会被 OkHttp 自动加上 "; charset=utf-8"，
        // 导致网关按实际 Content-Type 重新验签报 403 Invalid Signature；必须用 ByteArray 保持精确的 application/json
        val rb = if (method == "POST") (body ?: JSONObject()).toString().toByteArray(Charsets.UTF_8).toRequestBody(contentType.toMediaType()) else null
        val req = Request.Builder().url(base + pq).method(method, rb).apply {
            h.forEach { (k, v) -> header(k, v) }
        }.build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val redacted = if (path.contains("mobileCodeLogin") || path.contains("refresh"))
                text.replace(Regex("\"(token|refreshToken|cepToken|svcToken)\":\"[^\"]{12,}\"")) { m ->
                    "\"${m.groupValues[1]}\":\"***\""
                }
            else text
            val caErr = resp.header("X-Ca-Error-Message").orEmpty()
            Log.i(logTag, "$method $path -> HTTP ${resp.code} ${if (caErr.isEmpty()) "" else "caErr=$caErr "}${redacted.take(700)}")
            if (!resp.isSuccessful) error("UAA HTTP ${resp.code}: ${caErr.ifEmpty { text }.take(200)}")
            return JSONObject(text)
        }
    }

    /**
     * 原生 Android 渠道（X-Ca-Key=203760416，SWGeelyCode）：AliCloud 签名 + 可选 KeyVault 场景动态签名 X-Signature。
     * 校验向量见 API_DOCUMENTATION §2.1.1（离线/真机均验证）。仅用于 /sign/… 与 /app/signature/secret 等强风控接口。
     */
    private fun nativeRequest(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        token: String? = null,
        bodyBytes: ByteArray? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        dynamicSignature: ((ts: String, nonce: String) -> String?)? = null,
        logTag: String = "LynkMember",
    ): JSONObject {
        val pq = if (query.isEmpty()) path else "$path?${qs(query)}"
        val ts = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString()
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(Date())
        val md5: String
        val ct: String
        if (bodyBytes != null) {
            md5 = Base64.encodeToString(MessageDigest.getInstance("MD5").digest(bodyBytes), Base64.NO_WRAP)
            ct = "application/json; charset=utf-8"
        } else {
            md5 = ""
            ct = "application/x-www-form-urlencoded; charset=utf-8"
        }
        val signed = sortedMapOf(
            "x-ca-appcode" to "SWGeelyCode",
            "x-ca-key" to NATIVE_KEY,
            "x-ca-nonce" to nonce,
            "x-ca-timestamp" to ts,
        )
        if (token != null) signed["token"] = token
        val toSign = buildString {
            append(method.uppercase()).append('\n')
            append("application/json; charset=utf-8").append('\n')
            append(md5).append('\n')
            append(ct).append('\n')
            append(date).append('\n')
            signed.forEach { (k, v) -> append(k).append(':').append(v).append('\n') }
            append(pq)
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(NATIVE_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        }
        val sig = Base64.encodeToString(mac.doFinal(toSign.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        val h = linkedMapOf(
            "Accept" to "application/json; charset=utf-8",
            "Content-Type" to ct,
            "Date" to date,
            "X-Ca-Appcode" to "SWGeelyCode",
            "X-Ca-Key" to NATIVE_KEY,
            "X-Ca-Nonce" to nonce,
            "X-Ca-Timestamp" to ts,
            "X-Ca-Signature" to sig,
            "X-Ca-Signature-Headers" to signed.keys.joinToString(","),
            "Ca_version" to "1",
            "User-Agent" to "ALIYUN-ANDROID-UA",
        )
        if (md5.isNotEmpty()) h["Content-MD5"] = md5
        if (token != null) h["token"] = token
        dynamicSignature?.invoke(ts, nonce)?.let { h["X-Signature"] = it }
        h.putAll(extraHeaders)
        val rb = bodyBytes?.toRequestBody(ct.toMediaType())
        val req = Request.Builder().url(GW + pq).method(method, rb).apply {
            h.forEach { (k, v) -> header(k, v) }
        }.build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val caErr = resp.header("X-Ca-Error-Message").orEmpty()
            Log.i(logTag, "$method $path [native] -> HTTP ${resp.code} ${if (caErr.isEmpty()) "" else "caErr=$caErr "}${text.take(700)}")
            if (!resp.isSuccessful) error("UAA(native) HTTP ${resp.code}: ${caErr.ifEmpty { text }.take(200)}")
            return JSONObject(text)
        }
    }

    /** §3.1 极验 GT4 配置 */
    fun securityConfig(): SecurityConfig {
        val r = request(
            "GET", "/auth/v1/security/config",
            query = mapOf("type" to "GEE_TEST_V4"),
            extraHeaders = mapOf("tenantId" to TENANT),
        )
        val d = r.optJSONObject("data") ?: error("极验配置响应异常: ${r.toString().take(160)}")
        val path = d.optString("resourcePath")
        val id = d.optString("captchaId")
        val api = d.optString("apiServer").ifEmpty { "https://captcha4.geely.com" }
        if (path.isEmpty() || id.isEmpty()) error("极验配置缺少 resourcePath/captchaId")
        return SecurityConfig(path, id, api)
    }

    /** §3.2 极验结果二次核验 → 返回 certifyId（= lotNumber） */
    fun validateCaptcha(
        lotNumber: String,
        passToken: String,
        genTime: String,
        captchaOutput: String,
        scene: String = "mobileLoginSendsms",
    ): String {
        val body = JSONObject()
            .put("passToken", passToken)
            .put("lotNumber", lotNumber)
            .put("genTime", genTime)
            .put("captchaOutput", captchaOutput)
            .put("scene", scene)
        val r = request(
            "POST", "/auth/v1/security/geeTestV4/validate",
            body = body,
            extraHeaders = mapOf("tenantId" to TENANT),
        )
        val d = r.optJSONObject("data")
        val code = r.optString("code")
        val pass = d?.optBoolean("pass", true) ?: true
        val cert = d?.optString("certifyId").orEmpty().ifEmpty { lotNumber }
        if (code != "success" || !pass) error("滑块校验未通过: ${msg(r)}")
        return cert
    }

    /** §3.4 发送登录短信验证码 */
    fun sendSms(mobile: String, certifyId: String) {
        val body = JSONObject().put("challenge", certifyId).put("mobile", mobile)
        val r = request(
            "POST", "/auth/login/sliding/sendSms",
            body = body,
            extraHeaders = mapOf("tenantId" to TENANT),
        )
        if (r.optString("code") != "success") error("发送验证码失败: ${msg(r)}")
    }

    /** §3.5 手机号 + 短信验证码登录（参数全走 query，body 固定 {}） */
    fun mobileCodeLogin(mobile: String, verificationCode: String, deviceId: String): TokenDto {
        val q = linkedMapOf(
            "deviceType" to "ANDROID",
            "appVersion" to APP_VERSION,
            "hardwareDeviceId" to deviceId.take(16),
            "mobile" to mobile,
            "deviceModel" to Build.MODEL.ifEmpty { "PLK110" },
            "deviceId" to deviceId,
            "verificationCode" to verificationCode,
        )
        val r = request(
            "POST", "/auth/login/mobileCodeLogin",
            query = q,
            body = JSONObject(),
            extraHeaders = mapOf("certifyid" to ""),
        )
        if (r.optString("code") != "success") error("登录失败: ${msg(r)}")
        val dto = r.optJSONObject("data")?.optJSONObject("centerTokenDto") ?: error("登录响应缺少 centerTokenDto")
        val t = parseDto(dto)
        if (t.token.isEmpty()) error("登录响应缺少 token")
        return t
    }

    /** §3.7 UAA token 刷新 */
    fun refresh(refreshToken: String, deviceId: String): TokenDto {
        val r = request(
            "GET", "/auth/login/refresh",
            query = linkedMapOf("refreshToken" to refreshToken, "deviceId" to deviceId),
            extraHeaders = mapOf("OAUTH" to "false", "x-requireToken" to "false"),
        )
        if (r.optString("code") != "success") error("UAA 刷新失败: ${msg(r)}")
        val dto = r.optJSONObject("data")?.optJSONObject("centerTokenDto") ?: error("UAA 刷新响应缺少 centerTokenDto")
        return parseDto(dto)
    }

    /** §3.8 用 UAA token 换 OAuth2 accessCode */
    fun accessCode(uaaToken: String): String {
        val r = request(
            "GET", "/auth/oauth2/access-code",
            query = linkedMapOf("scope" to "openid", "state" to "vehiclenet"),
            token = uaaToken,
        )
        val code = r.optJSONObject("data")?.optString("accessCode").orEmpty()
        if (r.optString("code") != "success" || code.isEmpty()) error("获取 accessCode 失败: ${msg(r)}")
        return code
    }

    // ---------- 会员 / Co 积分 / 每日签到（v0.6，API_DOCUMENTATION §4–§5.1） ----------

    private fun dataOf(r: JSONObject, what: String): JSONObject =
        r.optJSONObject("data") ?: error("$what 响应异常：${msg(r)}")

    /** 用户信息（displayName / mobile / avatarUrl） */
    fun userInfo(token: String): JSONObject =
        dataOf(request("GET", "/auth/user/info", token = token, base = BASE, logTag = "LynkMember"), "用户信息")

    /** 个人资产总览：pointBalance / growth / couponCount / medalCount … */
    fun memberAllCount(token: String): JSONObject =
        dataOf(request("GET", "/app/setUp/all/count", token = token, base = GW, logTag = "LynkMember"), "资产总览")

    /** Co 积分账户：point / expirePoint / incomePoint */
    fun memberEnergy(token: String): JSONObject =
        dataOf(request("GET", "/app/energy/myEnergy", token = token, base = GW, logTag = "LynkMember"), "Co 积分")

    /** Co 积分过期信息：expriedDate / point */
    fun memberExpire(token: String): JSONObject =
        dataOf(request("GET", "/app/energy/expire", token = token, base = GW, logTag = "LynkMember"), "积分过期")

    /** 能量体（成长值）：accountLevelVo.growth / name */
    fun memberGrowth(token: String): JSONObject =
        dataOf(request("GET", "/app/energy/my/growth", token = token, base = GW, logTag = "LynkMember"), "能量体")

    /** 今日签到状态：date / signStatus(0 未签 1 已签) */
    fun signDayInfo(token: String): JSONObject =
        dataOf(request("GET", "/up/api/v1/user/sign/day/info", token = token, base = GW, logTag = "LynkMember"), "今日签到状态")

    /** 连续签到天数与补签卡数：continueDays / signCardNumber */
    fun signContinue(token: String): JSONObject =
        dataOf(request("GET", "/up/api/v1/userReward/getContinueDaysAndSignCard", token = token, base = GW, logTag = "LynkMember"), "连续签到")

    /** 月度签到日历：{"yyyy-MM-dd": {date, signStatus}} */
    fun signCalendar(token: String, startDate: String, endDate: String): JSONObject {
        val body = JSONObject().put("startDate", startDate).put("endDate", endDate)
        return dataOf(
            request("POST", "/up/api/v1/user/sign/sign/info", token = token, base = GW, body = body, logTag = "LynkMember"),
            "签到日历",
        )
    }

    /** 签到里程碑任务列表（taskName / taskProcess / rewardContent[]） */
    fun signMilestones(token: String): JSONArray? =
        request("GET", "/up/api/v1/userReward/getTaskList", token = token, base = GW, logTag = "LynkMember").optJSONArray("data")

    /** 拉取 SIGN_IN 场景动态密钥（原生渠道） */
    private fun signSecret(token: String): String {
        val r = nativeRequest("GET", "/app/signature/secret", token = token, extraHeaders = mapOf("X-Scene-Code" to "SIGN_IN"))
        val s = r.optJSONObject("data")?.optString("secret").orEmpty()
        if (r.optString("code") != "success" || s.isEmpty()) error("获取签到动态密钥失败：${msg(r)}")
        return s
    }

    /** 新版安全签到（>=4.3.0）：KeyVault 动态签名 X-Signature，与 AliCloud 头复用同一 ts/nonce */
    fun signInSecured(token: String): JSONObject {
        val secret = signSecret(token)
        return nativeRequest(
            "POST", "/up/api/v1/user/sign/upgrade/secured",
            token = token,
            bodyBytes = "{}".toByteArray(Charsets.UTF_8),
            extraHeaders = mapOf("use_security" to "true"),
            dynamicSignature = { ts, nonce ->
                sha256Hex("$ts|$nonce|{\"path\":\"/sign/upgrade/secured\"}|SIGN_IN|$secret")
            },
        )
    }

    /** 旧版签到入口（兜底） */
    fun signInLegacy(token: String): JSONObject = nativeRequest(
        "POST", "/up/api/v1/user/sign/upgrade",
        token = token,
        bodyBytes = "{}".toByteArray(Charsets.UTF_8),
        extraHeaders = mapOf("use_security" to "true"),
    )

    // ---------- 分享热爱任务（v0.7，参考 tools/ql/.../lynkco_share.py） ----------

    /** 探索首页文章流（原生渠道）：data.queryResult.items[0] 含 id/title，用于分享时动态取最新文章 */
    fun articleList(token: String): JSONObject {
        val r = nativeRequest(
            "GET", "/app/explore/home-page/v3/list",
            token = token,
            query = mapOf("pageNum" to "1", "pageSize" to "5"),
            logTag = "LynkShare",
        )
        return r.optJSONObject("data") ?: error("探索文章列表异常：${msg(r)}")
    }

    /** 申请分享码 shareCode（原生渠道 203760416 + 风控头 risk_request_info / sweet_security_info） */
    fun shareCode(token: String, articleId: String, deviceId: String): JSONObject {
        val isShare = "lynkco%3A%2F%2Fwx%2F%3FrouteUrl%3D%2Fpages%2Fexploration%2Farticle%2Findex.js%3Fid%3D$articleId"
        val contentUrl = "https://h5.lynkco.com/app-h5/dist/web/pages/exploration/article/index.html?id=$articleId&isShare=$isShare"
        val risk = JSONObject()
            .put("openTimeStamp", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date()))
            .put("shareContentType", 1)
            .put("shareContentURL", contentUrl)
        val security = JSONObject()
            .put("appVersion", APP_VERSION).put("platform", "android").put("battery", "100")
            .put("isCharging", "4").put("isSetProxy", "true").put("isUsbDebug", "false")
            .put("isMockLocation", "false").put("isRoot", "false")
            .put("appSignature", BuildConfig.UAA_APP_SIGNATURE)
            .put("channel", "%E5%90%89%E5%88%A9").put("screenResolution", "2400*1080")
            .put("brand", Build.BRAND.ifEmpty { "google" })
            .put("model", Build.MODEL.ifEmpty { "sdk_gphone64_arm64" })
            .put("geelyDeviceId", deviceId)
            .put("os", "android").put("osVersion", Build.VERSION.RELEASE)
            .put("androidVersion", Build.VERSION.SDK_INT.toString())
            .put("networkType", "WIFI").put("ip", "").put("wifiName", "").put("wifiSignalLevel", "-50")
            .put("isLbsEnabled", "true").put("lbsLatitude", "").put("lbsLongitude", "").put("deviceToken", "")
        val extra = linkedMapOf(
            "risk_type" to "1",
            "risk_request_info" to risk.toString(),
            "sweet_security_info" to security.toString(),
            "os" to "13",
            "svcsid" to token,
            "appversion" to APP_VERSION,
            "appVersionCode" to APP_VERSION,
            "appVersionName" to APP_VERSION,
            "publicPlatform" to "android",
        )
        return nativeRequest("GET", "/app/v1/task/getShareCode", token = token, extraHeaders = extra, logTag = "LynkShare")
    }

    /** 上报分享完成（H5 签名 204644386；Origin/Referer 必须为 h5.lynkco.com） */
    fun shareReporting(token: String, shareCode: String, articleId: String): JSONObject {
        val body = JSONObject()
            .put("businessNo", articleId)
            .put("eventData", JSONObject().put("firstClassification", "文章").put("secondClassification", ""))
        return request(
            "POST", "/app/v1/task/shareReporting",
            token = token,
            query = mapOf("shareCode" to shareCode),
            body = body,
            base = GW,
            extraHeaders = mapOf("Origin" to "https://h5.lynkco.com", "Referer" to "https://h5.lynkco.com/"),
            logTag = "LynkShare",
        )
    }

    /** 能量体任务集合原始响应（用于读取「分享热爱」taskId=10/1006 完成状态） */
    fun energyTaskRaw(token: String): JSONObject =
        request("GET", "/up/api/v1/user/collection/detail/energy", token = token, base = GW, logTag = "LynkMember")

    private fun parseDto(o: JSONObject): TokenDto = TokenDto(
        token = o.optString("token"),
        refreshToken = o.optString("refreshToken").ifEmpty { null },
        expireAt = o.optLong("expireAt", 0L),
        refreshExpireAt = o.optLong("refreshExpireAt", 0L),
    )

    private fun msg(r: JSONObject): String =
        r.optString("message").ifEmpty { r.optString("msg") }.ifEmpty { "code=${r.optString("code")}" }
}
