package com.lynkco.diy.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lynkco.diy.MainActivity
import com.lynkco.diy.R
import com.lynkco.diy.domain.VehicleState

/**
 * 后台轮询发现车况关键变化时的本地通知（落锁 / 车窗 / 空调 / 后备箱）。
 * 只做提醒，不提供任何操作入口，点击回到首页。
 */
object Notifier {
    private const val CHANNEL_ID = "vehicle_alert"
    private const val CHANNEL_NAME = "车况变化提醒"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "后台轮询发现落锁、车窗、空调、后备箱状态变化时提醒"
            },
        )
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** 对比前后两帧车况，有关键变化时发一条合并通知；无变化则什么也不做 */
    fun notifyChanges(context: Context, old: VehicleState, fresh: VehicleState) {
        val changes = buildList {
            if (old.locked != fresh.locked) add(if (fresh.locked) "车辆已上锁" else "车辆已解锁")
            if (old.windowsClosed != fresh.windowsClosed) {
                add(if (fresh.windowsClosed) "车窗/天窗已全部关闭" else "车窗或天窗未关")
            }
            if (old.preClimate != fresh.preClimate) add(if (fresh.preClimate) "空调已开启" else "空调已关闭")
            if (old.trunkOpen != fresh.trunkOpen) add(if (fresh.trunkOpen == 0) "后备箱已关闭" else "后备箱已打开")
            if (old.allClosed != fresh.allClosed) {
                add(if (fresh.allClosed) "车门/前机盖已全部关闭" else "有车门或前机盖未关")
            }
        }
        if (changes.isEmpty()) return
        notify(context, "车况变化", changes.joinToString(" · "))
    }

    fun notify(context: Context, title: String, text: String) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vehicle)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify((System.currentTimeMillis() / 1000).toInt(), n) }
    }
}
