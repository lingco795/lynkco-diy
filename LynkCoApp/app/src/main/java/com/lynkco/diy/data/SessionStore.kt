package com.lynkco.diy.data

import android.content.Context
import org.json.JSONObject
import java.util.UUID

/**
 * 会话头组装（开源通用版）：
 * - assets/session.json 只提供公共设备/应用头，不含任何账号凭据或车辆标识。
 * - 登录后：AUTHORIZATION 取 TokenStore 中未过期的 GRIC JWT；X-DEVICE-ID 取 JWT payload 的 deviceId；
 *   X-VEHICLE-* 取登录后从本人账号车辆列表拉取并持久化的 VIN/品牌/车系。
 * - 未登录：返回空 headers，View 层据此显示登录引导，不发起任何车辆请求。
 * 注意：token 明文保存在私有 SharedPreferences，正式产品应迁移到 Android Keystore。
 */
object SessionStore {
    data class Session(val headers: Map<String, String>, val vin: String, val loggedIn: Boolean)

    private fun readBase(context: Context): Map<String, String> = runCatching {
        val text = context.assets.open("session.json").bufferedReader().use { it.readText() }
        val h = JSONObject(text).getJSONObject("headers")
        val map = LinkedHashMap<String, String>()
        h.keys().forEach { map[it] = h.getString(it) }
        map
    }.getOrDefault(emptyMap())

    /** 换票/续期用的公共头（不含 AUTHORIZATION 与车辆上下文头） */
    fun baseHeaders(context: Context): Map<String, String> = readBase(context)

    /** 未登录时的设备号：本机随机 UUID（36 位），仅用于占位，登录后会被 GRIC JWT 里的 deviceId 覆盖 */
    private fun fallbackDeviceId(context: Context): String {
        val store = TokenStore(context)
        store.gricDeviceId()?.let { return it }
        val id = UUID.randomUUID().toString()
        // 不持久化随机值：登录后以 JWT 里的 deviceId 为准；这里仅避免换票时头缺失
        return id
    }

    /** 业务请求头：登录后组装完整 GRIC 头；未登录返回 loggedIn=false 且 headers 为空 */
    fun load(context: Context): Session {
        val base = readBase(context)
        val store = TokenStore(context)
        val token = store.gricAccessToken()
        val vin = store.vin().orEmpty()
        if (token.isNullOrEmpty() || vin.isEmpty() || Jwt.expMs(token) <= System.currentTimeMillis() + 60_000) {
            // 未登录 / token 失效但尚无车辆上下文：交给 ViewModel 触发续期或引导登录
            return Session(emptyMap(), vin, false)
        }
        val h = LinkedHashMap(base)
        h["AUTHORIZATION"] = token
        h["X-DEVICE-ID"] = store.gricDeviceId().takeIf { !it.isNullOrEmpty() } ?: Jwt.deviceId(token).ifEmpty { fallbackDeviceId(context) }
        h["X-VEHICLE-IDENTIFIER"] = GricSigner.encryptVin(vin)
        store.vehicleBrand()?.takeIf { it.isNotEmpty() }?.let { h["X-VEHICLE-BRAND"] = it }
        store.vehicleSeries()?.takeIf { it.isNotEmpty() }?.let { h["X-VEHICLE-SERIES"] = it }
        store.tspPlatform()?.takeIf { it.isNotEmpty() }?.let { h["X-TSP-PLATFORM"] = it }
        return Session(h, vin, true)
    }

    /** token 已登录但车辆上下文未就绪（刚登录、正在拉车辆列表）时也视为已登录，用临时空 VIN 头 */
    fun isLoggedIn(context: Context): Boolean {
        val t = TokenStore(context).gricAccessToken()
        return !t.isNullOrEmpty() && Jwt.expMs(t) > System.currentTimeMillis()
    }

    fun sampleJson(context: Context): String = runCatching {
        context.assets.open("sample_status.json").bufferedReader().use { it.readText() }
    }.getOrDefault("")
}
