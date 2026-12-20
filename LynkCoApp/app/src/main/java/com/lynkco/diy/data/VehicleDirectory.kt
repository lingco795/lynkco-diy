package com.lynkco.diy.data

import android.content.Context
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 车辆目录：登录成功后，用本人 GRIC JWT 拉取账号名下的车辆列表（favorite-vehicles）。
 * 关键：该接口在「不带 X-VEHICLE-* 头」时可返回当前 token 对应账号的车辆列表，
 * 从而解开「要先有 VIN 才能拿 VIN」的循环依赖（已实测 HTTP 200）。
 * 取第一辆车（默认车）的 vin / brandCode / seriesCode / tspFramework 持久化，供后续车况与控车请求使用。
 */
class VehicleDirectory(private val context: Context) {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    data class Vehicle(val vin: String, val brand: String, val series: String, val tspPlatform: String, val name: String)

    fun fetchAndSave(): Vehicle {
        val store = TokenStore(context)
        val token = store.gricAccessToken().orEmpty()
        if (token.isEmpty()) error("尚未登录，无法拉取车辆列表")

        val url = "https://gric-api.geely.com/ms-vehicle-core/api/v1.0/vehicle/favorite-vehicles"
        // 公共头 + JWT + 设备号，刻意不含 X-VEHICLE-IDENTIFIER / BRAND / SERIES / TSP-PLATFORM
        val h = LinkedHashMap(
            SessionStore.baseHeaders(context).filterKeys { k ->
                k.uppercase() !in setOf("X-VEHICLE-IDENTIFIER", "X-VEHICLE-BRAND", "X-VEHICLE-SERIES", "X-TSP-PLATFORM")
            }
        ).apply {
            put("AUTHORIZATION", token)
            val dev = store.gricDeviceId().orEmpty().ifEmpty { Jwt.deviceId(token) }
            if (dev.isNotEmpty()) put("X-DEVICE-ID", dev)
            put("X-API-SIGNATURE-NONCE", UUID.randomUUID().toString())
            put("X-TIMESTAMP", System.currentTimeMillis().toString())
        }
        h["X-SIGNATURE"] = GricSigner.sign("GET", url, h)

        val req = Request.Builder().url(url).get().apply {
            header("User-Agent", "okhttp/3.12.6")
            h.forEach { (k, v) -> header(k, v) }
        }.build()
        val text = client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("拉取车辆列表 HTTP ${resp.code}: ${body.take(200)}")
            body
        }
        val obj = JSONObject(text)
        if (obj.optString("code") != "0") error("拉取车辆列表失败: ${obj.optString("msg").ifEmpty { obj.optString("message") }}")
        val arr = obj.optJSONArray("data") ?: error("账号名下没有车辆")
        if (arr.length() == 0) error("账号名下没有已绑定的车辆")
        // 优先取默认车（defaultCarFlag=true），否则第一辆
        var chosen = arr.getJSONObject(0)
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            if (v.optBoolean("defaultCarFlag")) { chosen = v; break }
        }
        val vin = chosen.optString("vin")
        if (vin.isEmpty()) error("车辆信息缺少 VIN")
        val brand = chosen.optString("brandCode", "LYNKCO")
        val series = chosen.optString("seriesCode", "")
        val tsp = chosen.optString("tspFramework", "2")
        val name = chosen.optString("modelName", chosen.optString("itemName", "我的车"))
        store.saveVehicle(vin, brand, series, tsp)
        Log.i("LynkVehicle", "已绑定车辆 vin=${vin.take(6)}… brand=$brand series=$series tsp=$tsp name=$name")
        return Vehicle(vin, brand, series, tsp, name)
    }
}
