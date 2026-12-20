package com.lynkco.diy.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** 签到里程碑（getTaskList 一项） */
data class SignMilestone(val name: String, val process: Int, val reward: String)

/** 「分享热爱」执行结果 */
data class ShareResult(val ok: Boolean, val articleId: String, val title: String, val message: String)

/** 签到与 Co 币页面快照 */
data class MemberData(
    val name: String,
    val mobile: String,
    val point: Int,
    val expirePoint: Int,
    val expireDate: String,
    val incomePoint: Int,
    val growth: Int,
    val levelName: String,
    val couponCount: Int,
    val medalCount: Int,
    /** 云端返回的今天 yyyy-MM-dd */
    val today: String,
    val signedToday: Boolean,
    val continueDays: Int,
    val signCardNumber: Int,
    val year: Int,
    /** 1-12 */
    val month: Int,
    /** 本月每天是否已签到（日 → 已签） */
    val calendar: Map<Int, Boolean>,
    val monthSignedCount: Int,
    val milestones: List<SignMilestone>,
    /** 能量任务「分享热爱」（taskId=10/1006）今日是否已完成 */
    val shareDone: Boolean,
    val fetchedAt: Long,
) {
    val mobileMasked: String
        get() = if (mobile.length == 11) mobile.take(3) + "****" + mobile.takeLast(4) else mobile
    val monthLabel: String get() = "$year 年 $month 月"
}

private fun JSONObject.intOf(key: String): Int {
    val s = optString(key, "")
    return s.toDoubleOrNull()?.toInt() ?: optInt(key, 0)
}

/**
 * 签到 / Co 积分 / 能量体数据源（UAA）。
 * 读接口走 H5 渠道 204644386；写签到走原生渠道 203760416 + KeyVault 动态签名（§5.1）。
 */
class MemberRepository(context: Context) {
    private val store = TokenStore(context)
    private val uaa = UaaClient()

    fun hasLogin(): Boolean = !store.uaaRefreshToken().isNullOrEmpty() || !store.uaaToken().isNullOrEmpty()

    /** 确保 UAA token 新鲜（30 分钟有效）；过期 / 无则用 refreshToken 换新并写回 TokenStore */
    private fun ensureUaaToken(): String {
        val now = System.currentTimeMillis()
        val cur = store.uaaToken()
        val exp = store.uaaExpireAt()
        if (!cur.isNullOrEmpty() && (exp <= 0L || exp - now > 60_000L)) return cur
        val rt = store.uaaRefreshToken() ?: error("UAA 登录已过期，请重新登录")
        val dto = uaa.refresh(rt, store.deviceId())
        store.saveUaa(dto.token, dto.refreshToken ?: rt, dto.expireAt, dto.refreshExpireAt)
        Log.i("LynkMember", "UAA token refreshed exp=${dto.expireAt}")
        return dto.token
    }

    suspend fun load(): MemberData = withContext(Dispatchers.IO) {
        val token = ensureUaaToken()
        // 核心：今日签到状态 + Co 积分；其余字段失败可降级
        val day = uaa.signDayInfo(token)
        val energy = uaa.memberEnergy(token)
        val all = runCatching { uaa.memberAllCount(token) }.getOrNull()
        val info = runCatching { uaa.userInfo(token) }.getOrNull()
        val expire = runCatching { uaa.memberExpire(token) }.getOrNull()
        val growth = runCatching { uaa.memberGrowth(token) }.getOrNull()
        val cont = runCatching { uaa.signContinue(token) }.getOrNull()
        val shareDone = runCatching {
            val raw = uaa.energyTaskRaw(token)
            findAnyTaskDone(raw.opt("data") ?: raw, setOf(10, 1006)) == true
        }.getOrDefault(false)

        val milestones = runCatching {
            val arr = uaa.signMilestones(token) ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val reward = o.optJSONArray("rewardContent")?.let { a ->
                    (0 until a.length()).joinToString("、") { a.optString(it) }
                }.orEmpty()
                SignMilestone(o.optString("taskName"), o.optString("taskProcess").toIntOrNull() ?: 0, reward)
            }
        }.getOrDefault(emptyList())

        // 当前月签到日历
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val last = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val prefix = String.format(Locale.US, "%04d-%02d-", y, m)
        val calendar = runCatching {
            val map = uaa.signCalendar(
                token,
                String.format(Locale.US, "%04d-%02d-01", y, m),
                String.format(Locale.US, "%04d-%02d-%02d", y, m, last),
            )
            val out = LinkedHashMap<Int, Boolean>()
            val keys = map.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = map.optJSONObject(k) ?: continue
                val date = obj.optString("date", k)
                if (date.startsWith(prefix)) {
                    val d = date.takeLast(2).toIntOrNull() ?: continue
                    out[d] = obj.optInt("signStatus", 0) == 1
                }
            }
            out
        }.getOrDefault(emptyMap())

        val lvl = growth?.optJSONObject("accountLevelVo")
        MemberData(
            name = info?.optString("displayName").orEmpty().ifEmpty { "领克车主" },
            mobile = info?.optString("mobile").orEmpty().ifEmpty { store.mobile().orEmpty() },
            point = energy.intOf("point"),
            expirePoint = energy.intOf("expirePoint"),
            expireDate = expire?.optString("expriedDate").orEmpty(),
            incomePoint = energy.intOf("incomePoint"),
            growth = lvl?.intOf("growth") ?: all?.intOf("growth") ?: 0,
            levelName = lvl?.optString("name").orEmpty(),
            couponCount = all?.intOf("couponCount") ?: 0,
            medalCount = all?.intOf("medalCount") ?: 0,
            today = day.optString("date"),
            signedToday = day.optInt("signStatus", 0) == 1,
            continueDays = cont?.intOf("continueDays") ?: 0,
            signCardNumber = cont?.intOf("signCardNumber") ?: 0,
            year = y,
            month = m,
            calendar = calendar,
            monthSignedCount = calendar.values.count { it },
            milestones = milestones,
            shareDone = shareDone,
            fetchedAt = System.currentTimeMillis(),
        )
    }

    /**
     * 执行「分享热爱」：① 探索广场挑最新文章（失败用兜底 id） ② 原生签名 getShareCode
     * ③ H5 签名 shareReporting（businessNo 必须与 shareCode 的文章 id 一致）
     * 注意：接口返回 success 不代表一定加分（每日上限），由页面比较签到前后成长值/积分判断。
     */
    suspend fun shareArticle(): ShareResult = withContext(Dispatchers.IO) {
        val token = ensureUaaToken()
        var articleId = DEFAULT_SHARE_ARTICLE_ID
        var title = ""
        // ① 优先从探索首页文章流动态取最新一篇（square/index2 已全是动态，不再使用）
        val latest = runCatching {
            val items = uaa.articleList(token).optJSONObject("queryResult")?.optJSONArray("items")
            val o = items?.optJSONObject(0)
            val id = o?.optString("id").orEmpty()
            if (id.isNotEmpty()) id to o?.optString("title").orEmpty() else null
        }.getOrNull()
        if (latest != null) {
            articleId = latest.first
            title = latest.second
        }
        Log.i("LynkShare", "article id=$articleId title=$title")

        val codeResp = uaa.shareCode(token, articleId, store.deviceId())
        val code = codeResp.optString("code")
        val shareCode = codeResp.optString("data")
        if ((code != "success" && code != "200") || shareCode.isEmpty()) {
            val m = codeResp.optString("message").ifEmpty { codeResp.optString("msg") }.ifEmpty { codeResp.toString().take(200) }
            error("申请分享码失败：$m")
        }
        Log.i("LynkShare", "shareCode ok=${shareCode.take(8)}…")

        val rep = uaa.shareReporting(token, shareCode, articleId)
        val rcode = rep.optString("code")
        val rmsg = rep.optString("message").ifEmpty { rep.optString("msg") }
        val ok = rcode == "success" || rcode == "200" || rcode == "0" ||
            listOf("已分享", "已领取", "今日已", "已结束").any { rmsg.contains(it) }
        ShareResult(ok, articleId, title, rmsg.ifEmpty { "code=$rcode" })
    }

    /**
     * 执行今日签到：
     * ① 新版安全版 /sign/upgrade/secured（原生渠道 + KeyVault 动态签名；code=40002 时重新拉密钥重试一次）
     * ② 仍失败回落旧版 /sign/upgrade（原生渠道 + use_security）
     */
    suspend fun signIn(): JSONObject = withContext(Dispatchers.IO) {
        val token = ensureUaaToken()
        var lastMsg: String? = null

        val r1 = runCatching { uaa.signInSecured(token) }
        val d1 = r1.getOrNull()
        if (d1 != null && isOk(d1)) return@withContext d1
        lastMsg = if (d1 != null) msgOf(d1) else r1.exceptionOrNull()?.message

        if (d1?.optString("code") == "40002") {
            Log.w("LynkMember", "SIGN_IN secret rotated (40002), retrying with fresh secret")
            val d2 = runCatching { uaa.signInSecured(token) }.getOrNull()
            if (d2 != null && isOk(d2)) return@withContext d2
            if (d2 != null) lastMsg = msgOf(d2)
        }
        Log.w("LynkMember", "secure sign failed ($lastMsg), trying legacy /sign/upgrade")

        val d3 = runCatching { uaa.signInLegacy(token) }.getOrNull()
        if (d3 != null && isOk(d3)) return@withContext d3
        if (d3 != null) lastMsg = msgOf(d3)

        error("签到失败：${lastMsg ?: "未知错误"}")
    }

    companion object {
        /** 兜底文章 id（真实抓包样本，探索广场取不到文章时使用） */
        private const val DEFAULT_SHARE_ARTICLE_ID = "2075054309774663680"

        /** 递归查找 taskId 命中且 taskStatus==1 的任务 */
        private fun findAnyTaskDone(obj: Any?, ids: Set<Int>): Boolean {
            when (obj) {
                is JSONObject -> {
                    val tid = obj.optString("taskId", "").toIntOrNull()
                    if (tid != null && tid in ids && obj.optInt("taskStatus", 0) == 1) return true
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        if (findAnyTaskDone(obj.opt(keys.next()), ids)) return true
                    }
                }
                is JSONArray -> for (i in 0 until obj.length()) {
                    if (findAnyTaskDone(obj.opt(i), ids)) return true
                }
            }
            return false
        }

        /** up/api 系列成功：code == "200" 且 success == true（Kotlin 块注释会嵌套，路径别带斜杠星号） */
        private fun isOk(r: JSONObject): Boolean =
            r.optString("code") == "200" && r.optBoolean("success", true)

        private fun msgOf(r: JSONObject): String =
            r.optString("message").ifEmpty { r.optString("msg") }.ifEmpty { "code=${r.optString("code")}" }
    }
}
