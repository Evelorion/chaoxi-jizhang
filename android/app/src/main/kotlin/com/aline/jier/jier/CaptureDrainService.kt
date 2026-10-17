package com.aline.jier.jier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * 自动记账的"后台常驻"服务。
 *
 * 它的作用不是自己跑模型，而是**让 App 进程在切后台/锁屏后不被立刻冻结**：
 * 只要队列里还有待处理的支付通知，就用一个前台服务把进程留住，
 * Flutter 侧的定时器就能继续把队列消化掉；队列空了就自己停掉，不白耗电。
 *
 * 说明清楚边界：这套机制保住的是"进程还活着"这一层；
 * 用户手动「强制停止」或者系统回收进程之后，不会自己复活——
 * 那种场景靠 [CaptureBacklogNotifier] 的提醒把用户叫回来。
 */
class CaptureDrainService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // 整理账单时设备熄屏也尽量别睡过去；只在服务活着期间持有。
        runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chaoxi:capture-drain").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pending = intent?.getIntExtra(EXTRA_PENDING, 0) ?: 0
        startForeground(NOTIFICATION_ID, buildNotification(pending))
        // START_STICKY：被系统杀掉之后，还有队列就让他再起来一次。
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }

    /**
     * Android 15 起 dataSync 类型的前台服务有运行时长上限。
     * 到点必须自己收尾，否则系统会直接抛异常；队列没处理完就交给提醒通知。
     */
    override fun onTimeout(startId: Int) {
        CaptureBacklogNotifier.notifyPending(applicationContext, AutoCaptureStore.pendingCount(applicationContext))
        stopSelf(startId)
    }

    private fun buildNotification(pending: Int): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "自动记账",
                NotificationManager.IMPORTANCE_MIN,
            )
            channel.description = "队列里还有支付通知没整理时显示"
            manager.createNotificationChannel(channel)
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("潮汐账本正在整理账单")
            .setContentText(
                if (pending > 0) "还有 $pending 条通知等着生成账单" else "正在整理账单",
            )
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "chaoxi_capture_drain"
        const val NOTIFICATION_ID = 8801
        const val EXTRA_PENDING = "pending"
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L

        fun start(context: Context, pending: Int) {
            runCatching {
                val intent = Intent(context, CaptureDrainService::class.java)
                    .putExtra(EXTRA_PENDING, pending)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CaptureDrainService::class.java))
            }
            CaptureBacklogNotifier.clear(context)
        }
    }
}
