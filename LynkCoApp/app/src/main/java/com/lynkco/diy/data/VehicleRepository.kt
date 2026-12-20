package com.lynkco.diy.data

import com.lynkco.diy.domain.VehicleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 数据层：缓存秒开 + 云端拉取 + 失败回落（缓存优先，其次离线样本）；上层只依赖 VehicleState。
 */
class VehicleRepository(
    private val api: LynkApi,
    private val sampleJson: String,
    hasCredentials: Boolean,
    private val cache: StatusCache? = null,
) {
    @Volatile
    private var hasCredentials: Boolean = hasCredentials

    fun setLoggedIn(v: Boolean) { hasCredentials = v }
    data class LoadResult(
        val state: VehicleState,
        /** 非云端实时数据（缓存或样本） */
        val offline: Boolean,
        val error: String? = null,
        /** 来自本地缓存（而非 assets 样本） */
        val fromCache: Boolean = false,
    )

    /** 冷启动秒开：同步读缓存，不访问网络 */
    fun cached(): LoadResult? {
        val json = cache?.read() ?: return null
        return runCatching { LoadResult(VehicleState.fromJson(json), true, null, true) }.getOrNull()
    }

    suspend fun load(useSample: Boolean = false): LoadResult = withContext(Dispatchers.IO) {
        if (useSample || !hasCredentials) {
            return@withContext LoadResult(VehicleState.fromJson(sampleJson), true, "使用离线样本")
        }
        runCatching { api.fetchStatus() }
            .fold(
                onSuccess = { json ->
                    cache?.write(json)
                    LoadResult(VehicleState.fromJson(json), false)
                },
                onFailure = { e ->
                    cached()?.copy(error = e.message ?: "网络错误")
                        ?: LoadResult(VehicleState.fromJson(sampleJson), true, e.message)
                },
            )
    }
}
