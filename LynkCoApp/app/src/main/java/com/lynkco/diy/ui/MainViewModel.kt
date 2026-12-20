package com.lynkco.diy.ui

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lynkco.diy.data.ControlCommand
import com.lynkco.diy.data.ControlRepository
import com.lynkco.diy.data.LynkApi
import com.lynkco.diy.data.SessionStore
import com.lynkco.diy.data.StatusCache
import com.lynkco.diy.data.TokenRenewer
import com.lynkco.diy.data.TokenStore
import com.lynkco.diy.data.VehicleDirectory
import com.lynkco.diy.data.VehicleRepository
import com.lynkco.diy.domain.VehicleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 整个 App 的单一 UI 状态（阶段 3：从 MainActivity 的散落 mutableStateOf 收敛到 StateFlow） */
data class MainUiState(
    val state: VehicleState? = null,
    /** 当前展示的不是云端实时数据（缓存或离线样本） */
    val offline: Boolean = true,
    /** 数据来自本地缓存而不是 assets 样本 */
    val fromCache: Boolean = false,
    val error: String? = null,
    /** 仅手动下拉刷新时为 true，驱动下拉指示器 */
    val refreshing: Boolean = false,
    /** 车辆休眠时手动刷新：正在唤醒 T-Box 并等待最新上报 */
    val waking: Boolean = false,
    /** 正在执行的控车指令（非空期间禁止重复下发，也阻止轮询覆盖乐观更新） */
    val pending: ControlCommand? = null,
    val phase: ControlRepository.Phase? = null,
    /** 最近一次控车结果横幅 */
    val result: ControlRepository.Outcome? = null,
    val confirmTarget: ControlCommand? = null,
    val skipConfirm: Boolean = false,
    val toast: String? = null,
    val toastSeq: Long = 0L,
    /** 是否已登录（未登录时首页显示登录引导，不发车辆请求） */
    val loggedIn: Boolean = false,
    /** 正在拉取本人车辆列表并绑定（登录后） */
    val bindingVehicle: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val context: Context = app.applicationContext
    private val prefs = context.getSharedPreferences("control", Context.MODE_PRIVATE)
    private val session = SessionStore.load(context)
    private val api = LynkApi(session.headers, session.vin)
    private val cache = StatusCache(context)
    private val loggedIn = SessionStore.isLoggedIn(context)
    private val repo = VehicleRepository(api, SessionStore.sampleJson(context), loggedIn, cache)
    private val controlRepo = ControlRepository(api)
    private val renewer = TokenRenewer(context)
    private val vehicleDirectory = VehicleDirectory(context)

    private val _ui = MutableStateFlow(
        MainUiState(
            skipConfirm = prefs.getBoolean("skip_confirm", false),
            loggedIn = loggedIn,
        ),
    )
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    @Volatile
    private var lastPullAt = 0L

    init {
        // 冷启动秒开：先用上次缓存渲染，随后 onForeground() 拉云端覆盖
        repo.cached()?.let { c ->
            _ui.update {
                it.copy(state = c.state, offline = true, fromCache = true, error = null)
            }
        }
    }

    /** 回到前台：立即拉一次（不受 45 秒节流限制） */
    fun onForeground() {
        viewModelScope.launch { fetch(manual = false) }
    }

    /** 前台每 60 秒调用一次；距上次拉取不足 45 秒则跳过 */
    fun tick() {
        if (System.currentTimeMillis() - lastPullAt < 45_000) return
        viewModelScope.launch { fetch(manual = false) }
    }

    /** 下拉刷新 / 顶部「刷新」按钮：先拉云端；车辆休眠（数据滞后）则唤醒 T-Box 并等待最新上报 */
    fun refresh() {
        _ui.update { it.copy(result = null) }
        viewModelScope.launch {
            val result = fetch(manual = true) ?: return@launch
            if (result.offline || result.error != null) {
                showToast("刷新失败：${result.error ?: "网络异常"}")
                return@launch
            }
            val st = result.state
            if (!st.isStale) {
                showToast("已刷新 · 云端最新 ${st.updatedShort}")
                return@launch
            }
            wakeAndWait(st.updateTime, st.updatedShort)
        }
    }

    private fun showToast(msg: String) {
        _ui.update { it.copy(toast = msg, toastSeq = it.toastSeq + 1) }
    }

    /** 车辆 T-Box 休眠时 updateTime 不变：发 enableWakeUp 心跳唤醒，再轮询等待新上报 */
    private suspend fun wakeAndWait(oldUpdate: Long, oldLabel: String) {
        _ui.update { it.copy(waking = true, refreshing = true) }
        showToast("车辆休眠中，正在唤醒车辆…")
        Log.i(TAG, "wake: hb enableWakeUp=true oldUpdate=$oldUpdate")
        val hb = runCatching { withContext(Dispatchers.IO) { api.heartbeat(wakeUp = true) } }
        hb.onFailure { Log.w(TAG, "wake hb failed: ${it.javaClass.name}: ${it.message}", it) }
        Log.i(TAG, "wake hb resp=${hb.getOrNull()?.take(300)}")
        if (hb.isFailure) {
            _ui.update { it.copy(waking = false, refreshing = false) }
            showToast("唤醒请求失败：${hb.exceptionOrNull()?.message}")
            return
        }
        var tries = 0
        while (tries < WAKE_POLL_MAX) {
            delay(WAKE_POLL_INTERVAL_MS)
            tries++
            if (_ui.value.pending != null) break
            val r = runCatching { repo.load() }.getOrNull() ?: continue
            val st = r.state
            // 必须是真正的新鲜上报（唤醒后 T-Box 先补发旧记录，不能只看 updateTime 变大）
            if (!r.offline && st.updateTime > oldUpdate && !st.isStale) {
                lastPullAt = System.currentTimeMillis()
                Log.i(TAG, "wake ok after ${tries * WAKE_POLL_INTERVAL_MS / 1000}s update=$oldUpdate -> ${st.updateTime}")
                _ui.update {
                    it.copy(
                        state = st, offline = false, fromCache = false, error = null,
                        waking = false, refreshing = false,
                        toast = "已同步最新车况 · 更新 ${st.updatedShort}",
                        toastSeq = it.toastSeq + 1,
                    )
                }
                return
            }
        }
        Log.i(TAG, "wake timeout, still update=$oldUpdate")
        _ui.update { it.copy(waking = false, refreshing = false) }
        showToast("车辆未响应唤醒（等待约 112 秒无新数据），数据仍为 $oldLabel")
    }

    private suspend fun fetch(manual: Boolean): VehicleRepository.LoadResult? {
        if (_ui.value.pending != null) {
            _ui.update { it.copy(refreshing = false) }
            return null
        }
        if (manual) _ui.update { it.copy(refreshing = true) }
        // 到期前 24 小时或有 refreshToken 时先自动续期；失败不影响本次拉取
        runCatching { renewer.ensureFresh(api) }
            .onFailure { Log.w("LynkToken", "auto renew error: ${it.message}") }
        var result = repo.load()
        // 意外 401：强制续期后重试一次
        if (result.error?.contains("HTTP 401") == true) {
            val renewed = runCatching { renewer.ensureFresh(api, force = true) }.getOrDefault(false)
            if (renewed) result = repo.load()
        }
        lastPullAt = System.currentTimeMillis()
        Log.i(
            "LynkStatus",
            "manual=$manual offline=${result.offline} fromCache=${result.fromCache} " +
                "updateTime=${result.state.updateTime} ageMin=${result.state.ageMinutes} err=${result.error}",
        )
        _ui.update { cur ->
            // 拉取期间若用户已发起控车，丢弃这次结果，避免覆盖乐观更新
            if (cur.pending != null) {
                cur.copy(refreshing = false)
            } else {
                cur.copy(
                    state = result.state,
                    offline = result.offline,
                    fromCache = result.fromCache,
                    error = result.error,
                    refreshing = false,
                )
            }
        }
        return result
    }

    /** 用户点击控车入口：未勾选「不再提醒」时先弹二次确认 */
    fun request(cmd: ControlCommand) {
        val cur = _ui.value
        if (cur.pending != null) return
        if (cur.skipConfirm) send(cmd) else _ui.update { it.copy(confirmTarget = cmd) }
    }

    fun dismissConfirm() {
        _ui.update { it.copy(confirmTarget = null) }
    }

    fun confirm(dontAsk: Boolean) {
        val target = _ui.value.confirmTarget ?: return
        if (dontAsk) {
            prefs.edit().putBoolean("skip_confirm", true).apply()
            _ui.update { it.copy(skipConfirm = true) }
        }
        _ui.update { it.copy(confirmTarget = null) }
        send(target)
    }

    /**
     * 登录页成功拿到 GRIC JWT 后：① 拉取本人账号名下车辆列表并绑定 VIN/车系；
     * ② 把 token、车辆上下文装配进 api；③ 打开凭据开关并刷新车况。
     * 车辆列表接口在「不带 X-VEHICLE-* 头」时可用，故不依赖已有 VIN。
     */
    fun onLoggedIn() {
        _ui.update { it.copy(loggedIn = true, bindingVehicle = true, result = null, error = null) }
        viewModelScope.launch {
            val store = TokenStore(context)
            store.gricAccessToken()?.let { api.updateAuthorization(it) }
            val bound = runCatching { vehicleDirectory.fetchAndSave() }.getOrElse { e ->
                Log.w(TAG, "绑定车辆失败: ${e.message}", e)
                _ui.update {
                    it.copy(
                        bindingVehicle = false,
                        error = "登录成功，但拉取车辆失败：${e.message}",
                        toast = "拉取车辆失败：${e.message}",
                        toastSeq = it.toastSeq + 1,
                    )
                }
                return@launch
            }
            // 用刚持久化的车辆上下文重建完整 GRIC 头
            val fresh = SessionStore.load(context)
            api.updateVehicle(bound.vin, fresh.headers)
            repo.setLoggedIn(true)
            lastPullAt = 0
            _ui.update { it.copy(bindingVehicle = false) }
            showToast("已绑定车辆：${bound.name}")
            onForeground()
        }
    }

    /** 退出登录：清除本机凭据，回到未登录态 */
    fun logout() {
        TokenStore(context).clearAuth()
        repo.setLoggedIn(false)
        lastPullAt = 0
        _ui.update {
            it.copy(
                loggedIn = false, bindingVehicle = false, state = null,
                offline = true, fromCache = false, error = null,
                toast = "已退出登录", toastSeq = it.toastSeq + 1,
            )
        }
    }

    /** 调试：adb shell am start -n com.lynkco.diy/.MainActivity --ez forceRenew true 强制续期一次 */
    fun forceRenew() {
        viewModelScope.launch {
            val r = runCatching { renewer.ensureFresh(api, force = true) }
            Log.i("LynkToken", "force renew renewed=${r.getOrNull()} err=${r.exceptionOrNull()?.message}")
        }
    }

    fun consumeToast() {
        _ui.update { it.copy(toast = null) }
    }

    private fun send(cmd: ControlCommand) {
        if (_ui.value.pending != null) return
        val snapshot = _ui.value.state
        _ui.update { cur ->
            cur.copy(
                state = if (snapshot != null) cmd.optimistic(snapshot) else null,
                pending = cmd,
                phase = ControlRepository.Phase.Sending(cmd),
                result = null,
            )
        }
        viewModelScope.launch {
            val outcome = controlRepo.execute(cmd, snapshot) { p ->
                _ui.update { it.copy(phase = p) }
            }
            Log.i(
                "LynkControl",
                "[${cmd.label}] success=${outcome.success} verified=${outcome.verified} rollback=${outcome.rollback} msg=${outcome.message}",
            )
            _ui.update { cur ->
                val newState = when {
                    outcome.state != null -> outcome.state
                    outcome.rollback && snapshot != null -> snapshot
                    else -> cur.state
                }
                cur.copy(
                    state = newState,
                    pending = null,
                    phase = null,
                    result = outcome,
                    offline = if (newState != null && outcome.state != null) false else cur.offline,
                    fromCache = if (outcome.state != null) false else cur.fromCache,
                    error = if (outcome.state != null) null else cur.error,
                    toast = if (outcome.success) "✓ ${outcome.message}" else "✗ ${outcome.message}",
                    toastSeq = cur.toastSeq + 1,
                )
            }
            // 控车后立刻把缓存时间戳更新掉，避免紧接着的 tick 重复拉取
            lastPullAt = System.currentTimeMillis()
        }
    }

    companion object {
        private const val TAG = "LynkStatus"
        private const val WAKE_POLL_INTERVAL_MS = 4_000L
        private const val WAKE_POLL_MAX = 28 // 最多等约 112 秒（实测唤醒后约 75 秒收到新鲜上报）
    }
}
