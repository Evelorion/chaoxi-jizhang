package com.aline.jier.jier

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 队列里堆了账单却没人处理时，用一条普通通知把用户叫回来。
 *
 * 后台推理必须靠 App 进程活着，系统把进程冻结以后没有任何"后台魔法"能替我们跑模型；
 * 与其假装能在黑屏里算完，不如**明确告诉用户"有 N 条等着整理"**，点一下就回来自动记账。
 * 15 分钟内最多提醒一次，不刷屏。
 */
object CaptureBacklogNotifier {
    private const val PREFS_NAME = "jier_capture_backlog_notice"
    private const val KEY_LAST_NOTIFIED = "last_notified_at"
    private const val CHANNEL_ID = "chaoxi_capture_backlog"
    private const val NOTIFICATION_ID = 8802
    private const val MIN_INTERVAL_MS = 15 * 60 * 1000L

    fun notifyPending(context: Context, pending: Int) {
        if (pending <= 0) return
        // App 正在前台时会自己把队列消化掉，不用打扰用户。
        if (AppVisibility.isForeground(context)) return
        if (!canPostNotifications(context)) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_NOTIFIED, 0L)
        if (now - last < MIN_INTERVAL_MS) return

        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannel(manager)
            manager.notify(NOTIFICATION_ID, buildNotification(context, pending))
            prefs.edit().putLong(KEY_LAST_NOTIFIED, now).apply()
        }
    }

    fun clear(context: Context) {
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return true
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "账单待整理提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        channel.description = "收到支付通知但 App 没在运行时提醒你回来整理"
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(context: Context, pending: Int): Notification {
        val openApp = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        return builder
            .setContentTitle("潮汐账本：有新账单待整理")
            .setContentText("$pending 条支付通知已存好，点开自动记账")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
    }
}
