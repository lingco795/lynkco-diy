package com.lynkco.diy.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * GRIC 换票/续期（ms-midground-user 域，gric-api.geely.com，v2.1 签名，无需 AUTHORIZATION）。
 * §3.9 accessCode → GRIC JWT；§3.10 refreshToken → 新 GRIC JWT。
 */
object GricAuth {
    private const val BASE = "https://gric-api.geely.com"
    const val PATH_GET_TOKEN = "/ms-midground-user/api/v1.0/user/auth/get/token"
    const val PATH_REFRESH_TOKEN = "/ms-midground-user/api/v1.0/user/auth/refresh/token"

    data class Tokens(
        val accessToken: String,
        val refreshToken: String?,
        val accessExpiresAt: Long,
        val refreshExpiresAt: Long,
    )

    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    fun getTokenByAccessCode(accessCode: String, baseHeaders: Map<String, String>): Tokens =
        post(PATH_GET_TOKEN, JSONObject().put("authCode", accessCode).put("identityType", "1"), baseHeaders)

    fun refresh(refreshToken: String, baseHeaders: Map<String, String>): Tokens =
        post(PATH_REFRESH_TOKEN, JSONObject().put("refreshToken", refreshToken), baseHeaders)

    private fun post(path: String, body: JSONObject, baseHeaders: Map<String, String>): Tokens {
        val url = BASE + path
        val payload = body.toString()
        val h = LinkedHashMap(baseHeaders)
        h["Content-Type"] = "application/json; charset=UTF-8"
        h["X-API-SIGNATURE-NONCE"] = UUID.randomUUID().toString()
        h["X-TIMESTAMP"] = System.currentTimeMillis().toString()
        h["X-SIGNATURE"] = GricSigner.sign("POST", url, h, payload)
        val req = Request.Builder().url(url)
            .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .apply {
                header("User-Agent", "okhttp/3.12.6")
                h.forEach { (k, v) -> header(k, v) }
            }.build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("GRIC 换票 HTTP ${resp.code}: ${text.take(200)}")
            val r = JSONObject(text)
            if (r.optString("code") != "0") {
                error("GRIC 换票失败: ${r.optString("message").ifEmpty { r.optString("msg") }.ifEmpty { "code=${r.optString("code")}" }}")
            }
            val d = r.optJSONObject("data") ?: error("GRIC 换票响应缺少 data")
            val access = d.optString("accessToken")
            if (access.isEmpty()) error("GRIC 换票响应缺少 accessToken")
            val exp = parseExp(d, "accessExpiresTimestamp", access)
            val refreshExp = parseExp(d, "refreshExpiresTimestamp", d.optString("refreshToken"))
            android.util.Log.i("LynkAuth", "GRIC ${if (path.endsWith("refresh/token")) "refresh" else "getToken"} ok accessExp=$exp refreshExp=$refreshExp")
            return Tokens(
                accessToken = access,
                refreshToken = d.optString("refreshToken").ifEmpty { null },
                accessExpiresAt = exp,
                refreshExpiresAt = refreshExp,
            )
        }
    }

    private fun parseExp(d: JSONObject, key: String, token: String): Long {
        val v = d.optLong(key, 0L)
        if (v > 0) return if (v < 100_000_000_000L) v * 1000 else v
        return Jwt.expMs(token)
    }
}
