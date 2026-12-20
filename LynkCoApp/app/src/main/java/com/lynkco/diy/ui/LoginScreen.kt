package com.lynkco.diy.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lynkco.diy.data.GricAuth
import com.lynkco.diy.data.SessionStore
import com.lynkco.diy.data.TokenStore
import com.lynkco.diy.data.UaaClient
import com.lynkco.diy.ui.theme.Background
import com.lynkco.diy.ui.theme.CardBg
import com.lynkco.diy.ui.theme.Green
import com.lynkco.diy.ui.theme.TextDim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LoginStage { Phone, Captcha, Code }

/** 极验 GT4 页面通过 window.JSInterface.gt4Notify(json) 回调原生 */
private class Gt4Bridge(private val onPayload: (String) -> Unit) {
    @JavascriptInterface
    fun gt4Notify(payload: String) {
        Log.i("LynkLogin", "gt4 -> ${payload.take(800)}")
        onPayload(payload)
    }
}

/**
 * 内置 UAA 登录：手机号 → 极验 GT4 滑块（WebView 内由用户亲手完成）→ 短信验证码 → UAA token
 * → accessCode → GRIC JWT，全部存 TokenStore；之后由 TokenRenewer 自动续期。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    onClose: () -> Unit,
    onSuccess: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { TokenStore(context) }
    val uaa = remember { UaaClient() }

    var mobile by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var stage by remember { mutableStateOf(LoginStage.Phone) }
    var config by remember { mutableStateOf<UaaClient.SecurityConfig?>(null) }
    var busy by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var hint by remember { mutableStateOf("") }

    // 极验回调事件（JS 线程 → Channel → 主线程协程消费）
    val events = remember { Channel<String>(Channel.UNLIMITED) }
    val bridge = remember { Gt4Bridge { events.trySend(it) } }
    val webRef = remember { arrayOfNulls<WebView>(1) }
    val captchaGen = remember { mutableStateOf(0) }

    fun sendSmsAfterCaptcha(lot: String, pass: String, gen: String, out: String) {
        scope.launch {
            busy = true
            verifying = true
            error = null
            hint = "正在校验滑块并发送验证码…"
            Log.i("LynkLogin", "validate+sendSms start mobile=${mobile.take(3)}****${mobile.takeLast(2)} lot=${lot.take(8)}… gen=$gen outLen=${out.length}")
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val cert = uaa.validateCaptcha(lot, pass, gen, out)
                    Log.i("LynkLogin", "validate ok certifyId=${cert.take(10)}…")
                    uaa.sendSms(mobile, cert)
                    cert
                }
            }
            busy = false
            verifying = false
            r.onSuccess {
                Log.i("LynkLogin", "sendSms ok -> Code stage")
                hint = "验证码已发送至 $mobile"
                stage = LoginStage.Code
            }.onFailure {
                Log.w("LynkLogin", "validate/sendSms failed", it)
                error = "滑块校验或发送验证码失败：${it.message}"
                stage = LoginStage.Phone
                hint = ""
            }
        }
    }

    // 消费极验页面回调
    LaunchedEffect(events) {
        for (payload in events) {
            val obj = runCatching { JSONObject(payload) }.getOrNull() ?: continue
            val type = obj.optString("type")
            val data = obj.optJSONObject("data")
            when (type) {
                "ready" -> {
                    val js = "window.jsBridge && window.jsBridge.callback('showBox');"
                    (webRef[0] ?: continue).evaluateJavascript(js, null)
                }
                "result" -> {
                    if (verifying || stage != LoginStage.Captcha) {
                        Log.i("LynkLogin", "duplicate result ignored")
                        continue
                    }
                    val lot = data?.optString("lot_number").orEmpty()
                    val pass = data?.optString("pass_token").orEmpty()
                    val gen = data?.optString("gen_time").orEmpty()
                    val out = data?.optString("captcha_output").orEmpty()
                    if (lot.isEmpty() || pass.isEmpty() || gen.isEmpty() || out.isEmpty()) {
                        Log.w("LynkLogin", "result fields incomplete: ${data?.toString()?.take(200)}")
                        error = "滑块结果字段不完整：${data?.toString()?.take(80)}"
                        stage = LoginStage.Phone
                    } else {
                        sendSmsAfterCaptcha(lot, pass, gen, out)
                    }
                }
                "close" -> {
                    // 极验在 result 之后还会补发 close，正在校验/发短信时不能把阶段打回手机号
                    if (verifying || busy) {
                        Log.i("LynkLogin", "close ignored (verifying=$verifying busy=$busy)")
                    } else {
                        Log.i("LynkLogin", "captcha closed by user")
                        stage = LoginStage.Phone
                        hint = "已取消滑块验证"
                    }
                }
                "error", "fail" -> {
                    Log.w("LynkLogin", "captcha $type: ${data?.toString()?.take(300)}")
                    if (!verifying) {
                        error = "滑块验证失败：${data?.toString()?.take(100) ?: type}"
                        stage = LoginStage.Phone
                    }
                }
                else -> Unit // "get" 等忽略
            }
        }
    }

    BackHandler {
        if (stage == LoginStage.Captcha) {
            stage = LoginStage.Phone
            hint = "已取消滑块验证"
        } else {
            onClose()
        }
    }

    if (stage == LoginStage.Captcha && config != null) {
        val cfg = config!!
        val url = remember(cfg, captchaGen.value) {
            // 页面脚本：query.split('=')[1] → decodeURIComponent → JSON.parse 得到 args；
            // gt4.js 要求 args 至少带 captchaId 与 apiServers（数组，域名不带协议）
            val host = cfg.apiServer.removePrefix("https://").removePrefix("http://").trimEnd('/')
            val argsJson = JSONObject()
                .put("captchaId", cfg.captchaId)
                .put("apiServers", org.json.JSONArray().put(host))
                .toString()
            "${cfg.resourcePath}?args=${URLEncoder.encode(argsJson, "UTF-8")}"
        }
        Column(Modifier.fillMaxSize().background(Background)) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    stage = LoginStage.Phone
                    hint = "已取消滑块验证"
                }) { Text("‹ 取消", color = Green, fontSize = 14.sp) }
                Text("安全验证 · 请完成滑块", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Text(
                "验证由图灵验证码（Geetest）提供，仅用于本次登录",
                color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            addJavascriptInterface(bridge, "JSInterface")
                            webRef[0] = this
                            loadUrl(url)
                        }
                    },
                    update = { wv -> if (webRef[0] !== wv) webRef[0] = wv },
                )
                if (busy) {
                    Box(
                        Modifier.fillMaxSize().background(Color(0xCC000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = Green, strokeWidth = 3.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(hint.ifEmpty { "处理中…" }, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Background)
            .statusBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("‹ 返回", color = Green, fontSize = 14.sp) }
        }
        Text("账号登录", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Light)
        Text(
            "登录一次拿到 refreshToken，之后自动续期；凭据只保存在本机",
            color = TextDim, fontSize = 11.sp,
        )

        Column(
            modifier = Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(20.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = mobile,
                onValueChange = { v -> mobile = v.filter { it.isDigit() }.take(11); error = null },
                label = { Text("手机号") },
                singleLine = true,
                enabled = !busy && stage != LoginStage.Code,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            if (stage != LoginStage.Code) {
                Button(
                    onClick = {
                        if (mobile.length != 11) {
                            error = "请输入 11 位手机号"
                        } else {
                            busy = true
                            error = null
                            hint = "正在准备安全验证…"
                            scope.launch {
                                val r = runCatching {
                                    withContext(Dispatchers.IO) { uaa.securityConfig() }
                                }
                                busy = false
                                r.onSuccess {
                                    hint = ""
                                    config = it
                                    captchaGen.value++
                                    stage = LoginStage.Captcha
                                }.onFailure {
                                    hint = ""
                                    error = "获取极验配置失败：${it.message}"
                                }
                            }
                        }
                    },
                    enabled = !busy && mobile.length == 11,
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF06140E)),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "请稍候…" else "获取验证码", fontWeight = FontWeight.SemiBold) }
            } else {
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter { it.isDigit() }.take(6); error = null },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        busy = true
                        error = null
                        hint = "正在登录并同步车况…"
                        scope.launch {
                            val r = runCatching {
                                withContext(Dispatchers.IO) {
                                    val dto = uaa.mobileCodeLogin(mobile, code, store.deviceId())
                                    store.saveUaa(dto.token, dto.refreshToken, dto.expireAt, dto.refreshExpireAt, mobile)
                                    val acc = uaa.accessCode(dto.token)
                                    val gric = GricAuth.getTokenByAccessCode(acc, SessionStore.baseHeaders(context))
                                    store.saveGric(gric.accessToken, gric.refreshToken, gric.accessExpiresAt, gric.refreshExpiresAt)
                                    gric
                                }
                            }
                            busy = false
                            hint = ""
                            r.onSuccess { gric ->
                                val exp = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(gric.accessExpiresAt))
                                onMessage("登录成功，云端凭据有效期至 $exp")
                                onSuccess()
                            }.onFailure {
                                error = "登录失败：${it.message}"
                            }
                        }
                    },
                    enabled = !busy && code.length >= 4,
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF06140E)),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "登录中…" else "登录并同步车况", fontWeight = FontWeight.SemiBold) }

                TextButton(
                    onClick = { stage = LoginStage.Phone; code = ""; error = null; hint = "" },
                    enabled = !busy,
                ) { Text("手机号填错了 / 重新获取验证码", color = TextDim, fontSize = 12.sp) }
            }
        }

        if (hint.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = Green, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(hint, color = if (busy) Green else TextDim, fontSize = 12.sp)
            }
        }
        error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp) }

        Spacer(Modifier.height(4.dp))
        val curUaa = store.uaaRefreshToken()
        Text(
            buildString {
                append("本机登录态：")
                append(if (curUaa.isNullOrEmpty()) "未登录，请用你自己的领克账号登录" else "已保存 UAA refreshToken（自动续期）")
                append(" · 凭据仅存本机")
            },
            color = TextDim, fontSize = 10.sp,
        )
    }
}
