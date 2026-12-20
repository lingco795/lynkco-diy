package com.lynkco.diy.data

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lynkco.diy.domain.VehicleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 后台车况轮询（WorkManager 最小周期 15 分钟）：
 * 拉一次 status/latest → 写入 StatusCache → 与上一帧对比，关键字段变化时发通知。
 * 车 T-Box 休眠时 updateTime 不变，此时不会重复通知。
 */
class StatusWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val session = SessionStore.load(applicationContext)
        if (session.headers.isEmpty()) return@withContext Result.success()
        val cache = StatusCache(applicationContext)
        val old = cache.read()?.let { runCatching { VehicleState.fromJson(it) }.getOrNull() }
        val api = LynkApi(session.headers, session.vin)
        val renewer = TokenRenewer(applicationContext)
        try {
            var json: String = try {
                api.fetchStatus()
            } catch (e: Exception) {
                // 401（JWT 过期）时强制续期后重试一次
                if (e.message?.contains("HTTP 401") == true && renewer.ensureFresh(api, force = true)) {
                    api.fetchStatus()
                } else {
                    throw e
                }
            }
            val fresh = VehicleState.fromJson(json)
            cache.write(json)
            if (old == null) {
                Log.i(TAG, "first poll ok updateTime=${fresh.updateTime}")
            } else if (old.updateTime != fresh.updateTime) {
                Log.i(TAG, "poll ok updateTime ${old.updateTime} -> ${fresh.updateTime} locked=${fresh.locked} winClosed=${fresh.windowsClosed}")
                Notifier.notifyChanges(applicationContext, old, fresh)
            } else {
                Log.i(TAG, "poll ok, no new report (T-Box sleeping?) updateTime=${fresh.updateTime}")
            }
            Result.success()
        } catch (e: IOException) {
            Log.w(TAG, "poll network error: ${e.message}")
            Result.retry()
        } catch (e: Exception) {
            Log.w(TAG, "poll failed: ${e.message}")
            Result.success()
        }
    }

    companion object {
        private const val TAG = "LynkWorker"
        const val UNIQUE_NAME = "status_poll_15m"

        fun enqueue(context: Context) {
            runCatching {
                Notifier.ensureChannel(context)
                val req = PeriodicWorkRequestBuilder<StatusWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                    )
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
            }.onFailure { Log.w(TAG, "enqueue failed: ${it.message}") }
        }
    }
}
