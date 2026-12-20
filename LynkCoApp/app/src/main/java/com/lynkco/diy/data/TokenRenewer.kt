package com.lynkco.diy.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 自动续期：保证 GRIC JWT 尽量新鲜。
 * 顺序：① GRIC refreshToken 直刷（§3.10）→ ② UAA refreshToken 换 UAA token（§3.7）→ accessCode（§3.8）→ GRIC 换票（§3.9）。
 * 任一步成功即写 TokenStore 并调用 LynkApi.updateAuthorization；失败只记日志不抛给 UI。
 */
class TokenRenewer(private val context: Context) {
    private val store = TokenStore(context)
    private val uaa = UaaClient()
    private val mutex = Mutex()

    /** 返回是否更新了 GRIC token */
    suspend fun ensureFresh(api: LynkApi, force: Boolean = false): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = store.gricAccessToken()
            val exp = Jwt.expMs(current)
            if (!force && !current.isNullOrEmpty() && exp - System.currentTimeMillis() > FRESH_MARGIN_MS) {
                return@withContext false
            }
            val base = SessionStore.baseHeaders(context)
            if (base.isEmpty()) return@withContext false

            // ① GRIC refreshToken 直刷
            val gricRt = store.gricRefreshToken()
            if (!gricRt.isNullOrEmpty()) {
                val r = runCatching { GricAuth.refresh(gricRt, base) }
                r.onSuccess {
                    store.saveGric(it.accessToken, it.refreshToken, it.accessExpiresAt, it.refreshExpiresAt)
                    api.updateAuthorization(it.accessToken)
                    Log.i(TAG, "GRIC 直刷成功 exp=${it.accessExpiresAt}")
                    return@withContext true
                }.onFailure { Log.w(TAG, "GRIC 直刷失败: ${it.message}") }
            }

            // ② UAA refreshToken → UAA token → accessCode → GRIC JWT
            val uaaRt = store.uaaRefreshToken()
            if (!uaaRt.isNullOrEmpty()) {
                val r = runCatching {
                    val dto = uaa.refresh(uaaRt, store.deviceId())
                    store.saveUaa(dto.token, dto.refreshToken ?: uaaRt, dto.expireAt, dto.refreshExpireAt)
                    val code = uaa.accessCode(dto.token)
                    GricAuth.getTokenByAccessCode(code, base)
                }
                r.onSuccess {
                    store.saveGric(it.accessToken, it.refreshToken, it.accessExpiresAt, it.refreshExpiresAt)
                    api.updateAuthorization(it.accessToken)
                    Log.i(TAG, "UAA 链续期成功 exp=${it.accessExpiresAt}")
                    return@withContext true
                }.onFailure { Log.w(TAG, "UAA 链续期失败: ${it.message}") }
            }
            false
        }
    }

    companion object {
        private const val TAG = "LynkToken"
        /** 剩余不足 24 小时即主动续期 */
        const val FRESH_MARGIN_MS = 24 * 3600 * 1000L
    }
}
