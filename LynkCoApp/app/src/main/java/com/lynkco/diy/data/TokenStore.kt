package com.lynkco.diy.data

import android.content.Context
import java.security.SecureRandom

/**
 * 登录态与 token 持久化（SharedPreferences "tokens"）。
 * 正式版应迁移到 Android Keystore 加密存储；当前为私有目录明文，仅自用。
 */
class TokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("tokens", Context.MODE_PRIVATE)

    fun uaaToken(): String? = prefs.getString("uaa_token", null)
    fun uaaRefreshToken(): String? = prefs.getString("uaa_refresh_token", null)
    fun uaaExpireAt(): Long = prefs.getLong("uaa_expire_at", 0L)
    fun uaaRefreshExpireAt(): Long = prefs.getLong("uaa_refresh_expire_at", 0L)
    fun gricAccessToken(): String? = prefs.getString("gric_access_token", null)
    fun gricRefreshToken(): String? = prefs.getString("gric_refresh_token", null)
    fun mobile(): String? = prefs.getString("mobile", null)

    /** GRIC 请求头 X-DEVICE-ID（36 位 UUID，来自 GRIC JWT payload 的 deviceId） */
    fun gricDeviceId(): String? = prefs.getString("gric_device_id", null)

    /** 当前账号名下的车辆上下文：登录后从 favorite-vehicles 拉取并持久化 */
    fun vin(): String? = prefs.getString("vehicle_vin", null)
    fun vehicleBrand(): String? = prefs.getString("vehicle_brand", null)
    fun vehicleSeries(): String? = prefs.getString("vehicle_series", null)
    fun tspPlatform(): String? = prefs.getString("vehicle_tsp_platform", null)

    fun saveVehicle(vin: String, brand: String, series: String, tspPlatform: String) {
        prefs.edit().apply {
            putString("vehicle_vin", vin)
            putString("vehicle_brand", brand)
            putString("vehicle_series", series)
            putString("vehicle_tsp_platform", tspPlatform)
        }.apply()
    }

    /** 本机登录设备号（32 位 hex，与 UAA refreshToken 配对）；首次生成后固定 */
    fun deviceId(): String {
        prefs.getString("uaa_device_id", null)?.let { if (it.length == 32) return it }
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("uaa_device_id", id).apply()
        return id
    }

    fun saveUaa(token: String, refreshToken: String?, expireAt: Long, refreshExpireAt: Long, mobile: String? = null) {
        prefs.edit().apply {
            putString("uaa_token", token)
            if (!refreshToken.isNullOrEmpty()) putString("uaa_refresh_token", refreshToken)
            putLong("uaa_expire_at", expireAt)
            putLong("uaa_refresh_expire_at", refreshExpireAt)
            if (!mobile.isNullOrEmpty()) putString("mobile", mobile)
            putLong("uaa_updated_at", System.currentTimeMillis())
        }.apply()
    }

    fun saveUaaTokenOnly(token: String, expireAt: Long) {
        prefs.edit().putString("uaa_token", token).putLong("uaa_expire_at", expireAt).apply()
    }

    fun saveGric(accessToken: String, refreshToken: String?, accessExpiresAt: Long = 0L, refreshExpiresAt: Long = 0L) {
        prefs.edit().apply {
            putString("gric_access_token", accessToken)
            if (!refreshToken.isNullOrEmpty()) putString("gric_refresh_token", refreshToken)
            putLong("gric_access_expire_at", if (accessExpiresAt > 0) accessExpiresAt else Jwt.expMs(accessToken))
            putLong("gric_refresh_expire_at", refreshExpiresAt)
            putLong("gric_updated_at", System.currentTimeMillis())
            Jwt.deviceId(accessToken).takeIf { it.isNotEmpty() }?.let { putString("gric_device_id", it) }
        }.apply()
    }

    fun clearAuth() {
        prefs.edit()
            .remove("uaa_token").remove("uaa_refresh_token")
            .remove("gric_access_token").remove("gric_refresh_token")
            .apply()
    }

    companion object {
        /** 脱敏展示 token（日志/界面用） */
        fun mask(token: String?): String {
            if (token.isNullOrEmpty()) return "(无)"
            return if (token.length <= 16) "***" else token.take(10) + "…" + token.takeLast(6)
        }
    }
}
