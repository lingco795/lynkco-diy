package com.lynkco.diy.data

import org.json.JSONObject
import java.util.Base64

/** 轻量 JWT 读取：只解析 payload 字段，不验签。 */
object Jwt {
    private fun payload(token: String?): JSONObject? {
        if (token.isNullOrEmpty()) return null
        val parts = token.split('.')
        if (parts.size < 2) return null
        return runCatching {
            JSONObject(String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8))
        }.getOrNull()
    }

    fun expMs(token: String?): Long {
        val exp = payload(token)?.optLong("exp", 0L) ?: 0L
        return if (exp in 1 until 100_000_000_000L) exp * 1000 else exp
    }

    /** GRIC JWT payload 里的 deviceId（36 位 UUID），用作 X-DEVICE-ID */
    fun deviceId(token: String?): String = payload(token)?.optString("deviceId", "").orEmpty()

    /** GRIC JWT payload 里的 brand（如 LYNKCO） */
    fun brand(token: String?): String = payload(token)?.optString("brand", "").orEmpty()
}
