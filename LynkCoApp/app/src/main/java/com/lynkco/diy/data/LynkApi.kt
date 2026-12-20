package com.lynkco.diy.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 吉利 GRIC 云端访问封装；车况与控车共用 GricSigner 与同一套请求头。 */
class LynkApi(
    baseHeaders: Map<String, String>,
    vin: String,
) {
    @Volatile
    private var baseHeaders: Map<String, String> = baseHeaders
    @Volatile
    private var vin: String = vin

    /** 登录/续期成功后替换 AUTHORIZATION，无需重建 Api/Repository */
    fun updateAuthorization(token: String) {
        baseHeaders = LinkedHashMap(baseHeaders).apply { put("AUTHORIZATION", token) }
    }

    /** 登录成功后填入本人车辆上下文（VIN + 设备号 + 车辆标识头），无需重建 Api/Repository */
    fun updateVehicle(vin: String, headers: Map<String, String>) {
        this.vin = vin
        val h = LinkedHashMap(baseHeaders)
        h.putAll(headers)
        baseHeaders = h
    }

    /** 当前是否已装配好车辆上下文（VIN 非空） */
    fun hasVehicle(): Boolean = vin.isNotEmpty()

    companion object {
        const val STATUS_URL =
            "https://gric-hf-api.geely.com/ms-vehicle-status/api/v2.0/vehicle/status/latest?latest=&target=new"
        const val CONTROL_URL =
            "https://gric-hf-api.geely.com/ms-remote-control/api/v1.0/remoteControl/control"
        const val QUERY_URL =
            "https://gric-hf-api.geely.com/ms-remote-control/api/v1.0/remoteControl/queryProcessResult"
        const val HB_URL =
            "https://gric-hf-api.geely.com/ms-app-online-center/api/v2.0/app/hb"
    }

    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 每次请求重新生成 nonce/timestamp/X-VEHICLE-IDENTIFIER 并计算签名 */
    fun signedHeaders(method: String, url: String, body: String = ""): Map<String, String> {
        val h = LinkedHashMap(baseHeaders)
        h["X-API-SIGNATURE-NONCE"] = UUID.randomUUID().toString()
        h["X-TIMESTAMP"] = System.currentTimeMillis().toString()
        if (vin.isNotEmpty()) h["X-VEHICLE-IDENTIFIER"] = GricSigner.encryptVin(vin)
        h["X-SIGNATURE"] = GricSigner.sign(method, url, h, body)
        return h
    }

    private fun execute(req: Request): String {
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(200)}")
            return text
        }
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).get().apply {
            header("User-Agent", "okhttp/3.12.6")
            signedHeaders("GET", url).forEach { (k, v) -> header(k, v) }
        }.build()
        return execute(req)
    }

    /** 拉取最新车况 */
    fun fetchStatus(): String = get(STATUS_URL)

    /** 下发控车指令，body 为 ControlCommand.body() 生成的 JSON 字符串（同样参与签名） */
    fun postControl(body: String): String {
        val req = Request.Builder().url(CONTROL_URL)
            .post(body.toRequestBody("application/json; charset=UTF-8".toMediaType())).apply {
                header("User-Agent", "okhttp/3.12.6")
                signedHeaders("POST", CONTROL_URL, body).forEach { (k, v) -> header(k, v) }
            }.build()
        return execute(req)
    }

    /** 轮询控车指令执行结果（sessionId 来自 postControl 的响应） */
    fun queryProcessResult(sessionId: String): String = get("$QUERY_URL?sessionId=$sessionId")

    /**
     * APP 心跳；[wakeUp] = true 时云端会唤醒休眠的 T-Box，让车辆重新上报车况（官方 App 同款接口）。
     * 车辆休眠时 status/latest 的 updateTime 不会变，需要先唤醒再等新数据。
     */
    fun heartbeat(wakeUp: Boolean, ts: Long = 0L): String {
        val body = "{\"deviceType\":1,\"enableWakeUp\":$wakeUp,\"hbType\":1,\"ts\":$ts}"
        val req = Request.Builder().url(HB_URL)
            .post(body.toRequestBody("application/json; charset=UTF-8".toMediaType())).apply {
                header("User-Agent", "okhttp/3.12.6")
                signedHeaders("POST", HB_URL, body).forEach { (k, v) -> header(k, v) }
            }.build()
        return execute(req)
    }
}
