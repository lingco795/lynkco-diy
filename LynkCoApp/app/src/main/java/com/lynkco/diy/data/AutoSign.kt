package com.lynkco.diy.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.lynkco.diy.MainActivity
import com.lynkco.diy.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次自动签到/分享的结果（供页面与通知展示） */
data class AutoTaskResult(
    val date: String,
    val signedNow: Boolean,
    val sharedNow: Boolean,
    val energyBefore: Int,
    val energyAfter: Int,
    val pointBefore: Int,
    val pointAfter: Int,
    val summary: String,
    val after: MemberData?,
    /** 云端确认：今日签到与分享热爱均已完成 */
    val done: Boolean,
)

/**
 * 每日自动任务：今日未签到 → 自动签到；未分享热爱 → 自动分享并等待能量体到账。
 * 云端状态为准（已完成的步骤跳过），进程内 Mutex 串行。
 * 每次尝试结束都会写结果并发状态栏通知：成功 → 今日不再重复；失败 → 由 AutoSignScheduler 每 30 分钟重试并再次通知。
 */
object AutoSignRunner {
    private const val TAG = "LynkAuto"
    private const val PREFS = "auto_task"
    private const val KEY_DATE = "last_date"
    private const val KEY_SUMMARY = "last_summary"
    private const val KEY_TIME = "last_time"
    internal const val CHANNEL_ID = "daily_task"
    private const val CHANNEL_NAME = "每日签到与分享"
    private const val NOTIFY_ID_OK = 7001
    private const val NOTIFY_ID_FAIL = 7002
    /** 两次真实尝试的最小间隔：避免冷启动时页面与后台 Worker 对同一次失败背靠背重复尝试 */
    private const val MIN_ATTEMPT_GAP_MS = 5_000L
    private val mutex = Mutex()

    /** 上次自动完成记录：(云端日期, 摘要, 完成时间毫秒) */
    fun lastRecord(context: Context): Triple<String, String, Long> {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Triple(
            p.getString(KEY_DATE, "").orEmpty(),
            p.getString(KEY_SUMMARY, "").orEmpty(),
            p.getLong(KEY_TIME, 0L),
        )
    }

    private suspend fun <T> safeCall(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    /**
     * 检查云端并自动补做今日任务，结束后统一发状态栏通知（成功或失败）。
     * 返回 null：今日已成功过 / 刚尝试过（冷却中），本次无需再跑。
     * @param onPhase 进度回调（在 IO 线程触发，界面侧需自行切主线程）
     */
    suspend fun runIfNeeded(context: Context, onPhase: ((String) -> Unit)? = null): AutoTaskResult? =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val app = context.applicationContext
                val todayKey = AutoSignPrefs.today()
                if (AutoSignPrefs.successDate(app) == todayKey) {
                    Log.i(TAG, "already done today ($todayKey), skip")
                    return@withContext null
                }
                val lastTry = AutoSignPrefs.lastTryAt(app)
                val now = System.currentTimeMillis()
                if (lastTry > 0 && now - lastTry in 0 until MIN_ATTEMPT_GAP_MS) {
                    Log.i(TAG, "recent attempt ${now - lastTry}ms ago, skip")
                    return@withContext null
                }
                AutoSignPrefs.markAttempt(app)

                val repo = MemberRepository(app)
                if (!repo.hasLogin()) {
                    return@withContext fail(app, todayKey, "尚未登录，无法自动签到")
                }
                val before = safeCall { repo.load() }.getOrElse {
                    Log.w(TAG, "load failed: ${it.message}")
                    return@withContext fail(app, todayKey, "读取云端状态失败：${it.message ?: "网络异常"}")
                }
                if (before.signedToday && before.shareDone) {
                    val summary = "今日签到与分享已完成"
                    AutoSignPrefs.markSuccess(app, todayKey)
                    notifyResult(
                        app, true, "今日签到与分享已完成",
                        "$summary，无需重复操作\nCo 积分 ${before.point} · 能量体 ${before.growth}",
                    )
                    onPhase?.invoke("今日已完成")
                    Log.i(TAG, "cloud already done: $todayKey")
                    return@withContext AutoTaskResult(
                        before.today.ifEmpty { todayKey }, false, false,
                        before.growth, before.growth, before.point, before.point,
                        summary, before, true,
                    )
                }

                var signedNow = false
                var sharedNow = false
                var shareTitle = ""
                val errors = ArrayList<String>()

                if (!before.signedToday) {
                    onPhase?.invoke("正在自动签到…")
                    safeCall { repo.signIn() }
                        .onSuccess { signedNow = true; Log.i(TAG, "auto sign-in ok") }
                        .onFailure { errors.add("签到"); Log.w(TAG, "auto sign-in failed: ${it.message}") }
                }
                if (!before.shareDone) {
                    onPhase?.invoke("正在自动分享热爱…")
                    safeCall { repo.shareArticle() }
                        .onSuccess {
                            if (it.ok) {
                                sharedNow = true
                                shareTitle = it.title
                                Log.i(TAG, "auto share ok id=${it.articleId} title=${it.title}")
                            } else {
                                errors.add("分享")
                                Log.w(TAG, "auto share rejected: ${it.message}")
                            }
                        }
                        .onFailure {
                            errors.add("分享")
                            Log.w(TAG, "auto share failed: ${it.message}")
                        }
                }

                if (!signedNow && !sharedNow) {
                    val msg = if (errors.isEmpty()) "今日无需重复签到" else "自动${errors.joinToString("、")}失败"
                    return@withContext fail(app, todayKey, msg)
                }

                // 分享的能量体/积分有几秒异步到账；只签到则短暂等待后刷新
                if (sharedNow) {
                    onPhase?.invoke("等待能量体到账…")
                    delay(4_500)
                } else {
                    delay(1_200)
                }
                var after = safeCall { repo.load() }.getOrNull() ?: before
                if (!(after.signedToday && after.shareDone)) {
                    // 能量体到账偶有延迟，最多再确认两次，避免误报失败
                    for (i in 0 until 2) {
                        if (after.signedToday && after.shareDone) break
                        delay(2_500)
                        safeCall { repo.load() }.getOrNull()?.let { after = it }
                    }
                }

                val done = after.signedToday && after.shareDone
                if (!done) {
                    val missing = ArrayList<String>()
                    if (!after.signedToday) missing.add("签到")
                    if (!after.shareDone) missing.add("分享热爱")
                    val msg = if (errors.isNotEmpty()) {
                        "自动${errors.joinToString("、")}失败，${missing.joinToString("、")}未完成"
                    } else {
                        "${missing.joinToString("、")}尚未确认到账"
                    }
                    return@withContext fail(app, todayKey, msg)
                }

                val dEnergy = after.growth - before.growth
                val dPoint = after.point - before.point
                val parts = ArrayList<String>()
                if (signedNow) parts.add("自动签到完成")
                if (sharedNow) parts.add("分享热爱完成" + if (shareTitle.isNotEmpty()) "《${shareTitle.take(12)}》" else "")
                if (errors.isNotEmpty()) parts.add("${errors.joinToString("、")}失败")
                val delta = ArrayList<String>()
                if (dEnergy > 0) delta.add("能量体 +$dEnergy")
                if (dPoint > 0) delta.add("Co 积分 +$dPoint")
                val summary = parts.joinToString("，") + if (delta.isEmpty()) "" else "（${delta.joinToString("、")}）"

                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DATE, after.today.ifEmpty { todayKey })
                    .putString(KEY_SUMMARY, summary)
                    .putLong(KEY_TIME, System.currentTimeMillis())
                    .apply()
                AutoSignPrefs.markSuccess(app, todayKey)

                val title = when {
                    signedNow && sharedNow -> "今日自动签到与分享完成"
                    signedNow -> "今日自动签到完成"
                    else -> "今日自动分享完成"
                }
                val text = summary + "\nCo 积分 ${before.point}→${after.point} · 能量体 ${before.growth}→${after.growth}"
                notifyResult(app, true, title, text)
                onPhase?.invoke("完成")
                Log.i(TAG, "auto task done: $summary")
                AutoTaskResult(
                    after.today.ifEmpty { todayKey }, signedNow, sharedNow,
                    before.growth, after.growth, before.point, after.point,
                    summary, after, true,
                )
            }
        }

    /** 记录失败、发失败通知（点击可进签到页），返回 done=false 的结果 */
    private fun fail(app: Context, todayKey: String, msg: String): AutoTaskResult {
        AutoSignPrefs.markFailure(app)
        val n = AutoSignPrefs.failCount(app)
        val text = buildString {
            append(msg)
            append("\n今日第 $n 次失败 · 30 分钟后自动重试，成败都会再通知")
            append("\n点击打开 App 查看，可在签到页关闭自动签到")
        }
        Log.w(TAG, "auto task failed (#$n): $msg")
        notifyResult(app, false, "自动签到未完成 · 30 分钟后重试", text)
        return AutoTaskResult(todayKey, false, false, 0, 0, 0, 0, msg, null, false)
    }

    private fun notifyResult(app: Context, ok: Boolean, title: String, text: String) {
        if (!Notifier.canNotify(app)) {
            Log.w(TAG, "notification skipped (no permission / notifications disabled)")
            return
        }
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "自动签到与分享热爱的结果通知：成功、失败都会通知，点击打开签到页"
                },
            )
        }
        // 成功通知清掉失败通知；失败通知覆盖之前的成功通知
        runCatching { nm.cancel(if (ok) NOTIFY_ID_FAIL else NOTIFY_ID_OK) }
        val intent = Intent(app, MainActivity::class.java).apply {
            putExtra("openMember", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            app, 7001, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vehicle)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setCategory(if (ok) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (ok) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(app).notify(if (ok) NOTIFY_ID_OK else NOTIFY_ID_FAIL, n)
        }.onFailure { Log.w(TAG, "notify failed: ${it.message}") }
    }
}

/** 后台单次任务：执行一次自动签到/分享（内部会发成功/失败通知），结束后按结果排下一次 */
class AutoSignWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        if (!AutoSignPrefs.isEnabled(app)) {
            Log.i(TAG, "worker skip: auto disabled")
            return Result.success()
        }
        try {
            AutoSignRunner.runIfNeeded(app)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "worker run failed: ${e.message}")
        }
        // 成功 → 排到明天同一时间；失败 → 30 分钟后重试（每轮都通知）
        AutoSignScheduler.sync(app)
        Log.i(TAG, "worker finished, next scheduled")
        return Result.success()
    }

    companion object {
        private const val TAG = "LynkAuto"
    }
}
