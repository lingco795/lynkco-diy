package com.lynkco.diy.data

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 自动签到设置与状态（SharedPreferences: auto_task，与 AutoSignRunner 的 last_record 共存） */
object AutoSignPrefs {
    private const val PREFS = "auto_task"
    private const val KEY_ENABLED = "auto_enabled"
    private const val KEY_HOUR = "auto_hour"
    private const val KEY_MINUTE = "auto_minute"
    private const val KEY_SUCCESS_DATE = "last_success_date"
    private const val KEY_FAIL_COUNT = "fail_count"
    private const val KEY_FAIL_DATE = "fail_date"
    private const val KEY_LAST_TRY = "last_try_at"

    const val DEFAULT_HOUR = 8
    const val DEFAULT_MINUTE = 0

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 总开关：默认开启，保持旧版「每天自动」的行为 */
    fun isEnabled(c: Context): Boolean = p(c).getBoolean(KEY_ENABLED, true)
    fun hour(c: Context): Int = p(c).getInt(KEY_HOUR, DEFAULT_HOUR).coerceIn(0, 23)
    fun minute(c: Context): Int = p(c).getInt(KEY_MINUTE, DEFAULT_MINUTE).coerceIn(0, 59)

    /** 最近一次成功的日期（本地 yyyy-MM-dd），当天不再重复执行 */
    fun successDate(c: Context): String = p(c).getString(KEY_SUCCESS_DATE, "").orEmpty()

    /** 今日已失败次数（跨天自动归零） */
    fun failCount(c: Context): Int =
        if (p(c).getString(KEY_FAIL_DATE, "") == today()) p(c).getInt(KEY_FAIL_COUNT, 0) else 0

    /** 最近一次尝试开始的时间（毫秒） */
    fun lastTryAt(c: Context): Long = p(c).getLong(KEY_LAST_TRY, 0L)

    fun setEnabled(c: Context, enabled: Boolean) {
        p(c).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setTime(c: Context, hour: Int, minute: Int) {
        p(c).edit()
            .putInt(KEY_HOUR, hour.coerceIn(0, 23))
            .putInt(KEY_MINUTE, minute.coerceIn(0, 59))
            .apply()
    }

    /** 一轮尝试开始（记录时间，用于 30 分钟重试间隔与并发去重） */
    fun markAttempt(c: Context) {
        p(c).edit().putLong(KEY_LAST_TRY, System.currentTimeMillis()).apply()
    }

    /** 今日成功：记录日期并清空失败计数 */
    fun markSuccess(c: Context, date: String) {
        p(c).edit()
            .putString(KEY_SUCCESS_DATE, date)
            .putString(KEY_FAIL_DATE, date)
            .putInt(KEY_FAIL_COUNT, 0)
            .apply()
    }

    fun markFailure(c: Context) {
        val cur = p(c)
        val t = today()
        val n = if (cur.getString(KEY_FAIL_DATE, "") == t) cur.getInt(KEY_FAIL_COUNT, 0) + 1 else 1
        cur.edit()
            .putString(KEY_FAIL_DATE, t)
            .putInt(KEY_FAIL_COUNT, n)
            .apply()
    }

    /** 重新开启开关或改时间时重置失败计数，让新设置立即生效 */
    fun resetFailure(c: Context) {
        p(c).edit().putInt(KEY_FAIL_COUNT, 0).apply()
    }

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun timeLabel(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    /** 今天 hour:minute 的毫秒时间戳 */
    fun todayTargetMillis(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

/**
 * 自动签到调度（单次任务链，WorkManager 持久化，清后台/重启后仍有效）：
 * - 每天到设定时间执行一次；
 * - 成功 → 排到明天同一时间；
 * - 失败 → 30 分钟后再执行（每轮都发状态栏通知），直到成功或关闭总开关。
 */
object AutoSignScheduler {
    private const val TAG = "LynkAuto"
    private const val WORK_NAME = "auto_sign_task"
    /** v0.8 旧版 12 小时周期任务名：升级后清掉，统一走新的单次任务链 */
    private const val LEGACY_WORK_NAME = "auto_sign_daily"
    const val RETRY_DELAY_MS = 30 * 60 * 1000L

    /** App 启动 / 登录成功 / 改开关或时间 / 每次执行结束后调用：按当前设置与状态重排下一次 */
    fun sync(context: Context) {
        val app = context.applicationContext
        runCatching {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork(LEGACY_WORK_NAME)
            if (!AutoSignPrefs.isEnabled(app)) {
                wm.cancelUniqueWork(WORK_NAME)
                Log.i(TAG, "auto disabled, work cancelled")
                return@runCatching
            }
            val now = System.currentTimeMillis()
            val today = AutoSignPrefs.today()
            val hour = AutoSignPrefs.hour(app)
            val minute = AutoSignPrefs.minute(app)
            val todayTarget = AutoSignPrefs.todayTargetMillis(hour, minute)
            val successToday = AutoSignPrefs.successDate(app) == today
            val fails = AutoSignPrefs.failCount(app)
            val lastTry = AutoSignPrefs.lastTryAt(app)
            val delayMs = when {
                successToday -> {
                    val next = Calendar.getInstance().apply {
                        timeInMillis = todayTarget
                        add(Calendar.DAY_OF_YEAR, 1)
                    }.timeInMillis
                    (next - now).coerceAtLeast(0L)
                }
                now < todayTarget -> todayTarget - now
                fails > 0 && lastTry > 0 -> (RETRY_DELAY_MS - (now - lastTry)).coerceAtLeast(0L)
                else -> 0L
            }
            val req = OneTimeWorkRequestBuilder<AutoSignWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, req)
            Log.i(
                TAG,
                "auto scheduled in ${delayMs / 1000}s → ${AutoSignPrefs.timeLabel(hour, minute)} " +
                    "(successToday=$successToday, fails=$fails)",
            )
        }.onFailure { Log.w(TAG, "schedule failed: ${it.message}") }
    }
}
