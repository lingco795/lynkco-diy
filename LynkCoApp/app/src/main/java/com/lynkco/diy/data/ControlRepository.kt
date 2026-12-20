package com.lynkco.diy.data

import com.lynkco.diy.domain.VehicleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 控车执行器：下发 → 拿 sessionId → 每 2.5s 轮询 queryProcessResult → 8 秒内用 status/latest 校验翻转。
 *
 * 关键结论（来自真机抓包）：
 * - 下发返回 code=0 只代表指令被受理，**不代表车端执行**（远程启动超 2 次上限时车端静默拒绝）；
 *   只有 status/latest 字段翻转才算成功。
 * - queryProcessResult 的 data.status 实测恒为 0，description 由空变为「XX指令已发送」即表示指令已下发到车端。
 */
class ControlRepository(private val api: LynkApi) {

    /** 执行阶段，用于界面提示 */
    sealed class Phase {
        data class Sending(val command: ControlCommand) : Phase()
        data class Waiting(val command: ControlCommand, val sessionId: String) : Phase()
        data class Verifying(val command: ControlCommand, val description: String) : Phase()
    }

    data class Outcome(
        val success: Boolean,
        /** 是否经 status/latest 确认字段翻转（寻车/闪灯/此前已是目标状态时为 false） */
        val verified: Boolean,
        val message: String,
        /** 执行后拿到的最新车况；null 表示没拿到（网络/受理失败） */
        val state: VehicleState?,
        /** 失败时是否需要把界面回滚到操作前快照 */
        val rollback: Boolean,
    )

    companion object {
        const val QUERY_INTERVAL_MS = 2_500L
        /** 实测 description 在 9–13 秒出现，给到约 35 秒余量 */
        const val QUERY_MAX_ATTEMPTS = 14
        const val STATUS_INTERVAL_MS = 2_500L
        /** 约 8–10 秒窗口，与官方 App 的回滚节奏一致 */
        const val STATUS_MAX_ATTEMPTS = 4
    }

    suspend fun execute(
        command: ControlCommand,
        before: VehicleState?,
        onPhase: (Phase) -> Unit,
    ): Outcome = withContext(Dispatchers.IO) {
        // ── 1. 下发指令 ──────────────────────────────────────────────
        onPhase(Phase.Sending(command))
        val controlResp = try {
            JSONObject(api.postControl(command.body()))
        } catch (e: Exception) {
            return@withContext Outcome(false, false, "下发失败：${e.message ?: "网络错误"}", null, true)
        }
        val code = controlResp.optString("code")
        if (code != "0") {
            val msg = controlResp.optString("msg").ifEmpty { "业务码 $code" }
            return@withContext Outcome(false, false, "云端拒绝：$msg", null, true)
        }
        val sessionId = controlResp.optJSONObject("data")?.optString("sessionId").orEmpty()
        if (sessionId.isEmpty()) {
            return@withContext Outcome(false, false, "云端未返回 sessionId", null, true)
        }
        onPhase(Phase.Waiting(command, sessionId))

        // ── 2. 轮询指令结果，直到 description 出现 ───────────────────
        var description = ""
        for (attempt in 1..QUERY_MAX_ATTEMPTS) {
            delay(QUERY_INTERVAL_MS)
            val r = runCatching { JSONObject(api.queryProcessResult(sessionId)) }.getOrNull() ?: continue
            val rc = r.optString("code")
            if (rc != "0") {
                val msg = r.optString("msg").ifEmpty { "业务码 $rc" }
                return@withContext Outcome(false, false, "查询指令结果失败：$msg", null, true)
            }
            val data = r.optJSONObject("data") ?: continue
            val desc = data.optString("description")
            val status = data.optInt("status", 0)
            if (desc.isNotEmpty()) {
                if (status != 0) return@withContext Outcome(false, false, "指令执行失败：$desc", null, true)
                description = desc
                break
            }
            if (status != 0) return@withContext Outcome(false, false, "指令执行失败（status=$status）", null, true)
        }
        if (description.isEmpty()) {
            val waitSec = QUERY_MAX_ATTEMPTS * QUERY_INTERVAL_MS / 1000
            return@withContext Outcome(false, false, "等待车辆响应超时（${waitSec} 秒内未确认）", null, true)
        }

        // ── 3. 无需状态校验的指令（寻车 / 闪灯）─────────────────────
        if (!command.checkStatus) {
            val latest = refreshStatus()
            return@withContext Outcome(
                true, false,
                if (latest != null) description else "$description（车况刷新失败，稍后手动刷新）",
                latest, false,
            )
        }

        // ── 4. 下发前已处于目标状态：描述出现即成功，顺带刷新车况 ──
        if (before != null && command.alreadyInTarget(before)) {
            val latest = refreshStatus()
            return@withContext Outcome(
                true, false,
                "$description（车辆此前已是目标状态）",
                latest ?: before, false,
            )
        }

        // ── 5. 轮询 status/latest 校验翻转 ──────────────────────────
        onPhase(Phase.Verifying(command, description))
        var latest: VehicleState? = null
        for (attempt in 1..STATUS_MAX_ATTEMPTS) {
            val s = refreshStatus()
            if (s != null) {
                latest = s
                if (command.verify(s)) {
                    return@withContext Outcome(true, true, "$description · 车况已确认", s, false)
                }
            }
            if (attempt < STATUS_MAX_ATTEMPTS) delay(STATUS_INTERVAL_MS)
        }
        val windowSec = (STATUS_MAX_ATTEMPTS - 1) * STATUS_INTERVAL_MS / 1000
        return@withContext Outcome(
            false, false,
            "$description，但车况 ${windowSec} 秒内未变化（车辆可能休眠，或远程启动已达 2 次上限），已回滚",
            latest, true,
        )
    }

    private fun refreshStatus(): VehicleState? =
        runCatching { VehicleState.fromJson(api.fetchStatus()) }.getOrNull()
}
