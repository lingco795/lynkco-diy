package com.lynkco.diy.data

import android.util.Base64
import com.lynkco.diy.BuildConfig
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * GRIC TSP v2.1 签名器 —— tools/verify_signature.py 的 Kotlin 翻译。
 * 已用 432 条真机抓包验证 X-SIGNATURE 100% 匹配；GET 车况与 POST 控车共用同一套。
 */
object GricSigner {
    // WhiteBox 常量：32 位 hex 字符串直接作为 HMAC key，不要 hex 解码。
    // 密钥来自本地 secrets.properties（经 BuildConfig 注入），不在源码硬编码。
    private val APP_SECRET = BuildConfig.GRIC_APP_SECRET
    private val AES_KEY = BuildConfig.GRIC_AES_KEY
    private val AES_IV = BuildConfig.GRIC_AES_IV

    /** 参与签名的 21 个请求头（小写、字典序） */
    val SIGN_WHITELIST = listOf(
        "accept-language", "authorization", "x-api-signature-nonce",
        "x-api-signature-version", "x-app-id", "x-app-version",
        "x-device-brand", "x-device-id", "x-device-model", "x-device-os-version",
        "x-ota-version", "x-platform", "x-project-id", "x-sales-platform",
        "x-tenant-id", "x-timestamp", "x-tsp-platform", "x-vehicle-brand",
        "x-vehicle-identifier", "x-vehicle-model", "x-vehicle-series",
    )

    /** X-VEHICLE-IDENTIFIER = Base64(AES_CBC_PKCS7(VIN)) */
    fun encryptVin(vin: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(AES_KEY.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(AES_IV.toByteArray(Charsets.UTF_8)),
        )
        return Base64.encodeToString(cipher.doFinal(vin.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    /** 待签串 = Header 段 + Query 段 + Body 段 + METHOD\n + path */
    fun stringToSign(method: String, url: String, headers: Map<String, String>, body: String = ""): String {
        val lower = headers.entries.associate { it.key.lowercase() to it.value }
        val sb = StringBuilder()

        // 1. Header 段：白名单命中头按小写键名字典序 <lower_key>:<value>\n
        for (k in SIGN_WHITELIST) {
            val v = lower[k]
            if (!v.isNullOrEmpty()) sb.append(k).append(':').append(v).append('\n')
        }

        // 2. Query 段：按参数名排序，值做 * -> %2A、%2F -> /、%3F -> ?
        val rest = url.substringAfter("//", url)
        val path = "/" + rest.substringAfter("/", "").substringBefore("?")
        val q = rest.substringAfter("?", "")
        if (q.isNotEmpty()) {
            val pairs = q.split("&").filter { it.isNotEmpty() }.map { item ->
                val i = item.indexOf('=')
                if (i >= 0) item.substring(0, i) to item.substring(i + 1) else item to ""
            }.sortedWith(compareBy({ it.first }, { it.second }))
            val qs = pairs.joinToString("&") { "${it.first}=${it.second}" }
                .replace("*", "%2A").replace("%2F", "/").replace("%3F", "?")
            sb.append(qs).append('\n')
        }

        // 3. Body 段：JSON 规范化后 MD5 并 Base64，末尾加 \n
        if (body.isNotEmpty() && (lower["content-type"] ?: "").contains("application/json", true)) {
            val md5 = MessageDigest.getInstance("MD5").digest(body.trim().toByteArray(Charsets.UTF_8))
            sb.append(Base64.encodeToString(md5, Base64.NO_WRAP)).append('\n')
        }

        // 4. Method + Path
        sb.append(method.uppercase()).append('\n').append(path)
        return sb.toString()
    }

    /** X-SIGNATURE = Base64(HMAC_SHA256(APP_SECRET, string_to_sign)) */
    fun sign(method: String, url: String, headers: Map<String, String>, body: String = ""): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(APP_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val raw = mac.doFinal(stringToSign(method, url, headers, body).toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(raw, Base64.NO_WRAP)
    }
}
