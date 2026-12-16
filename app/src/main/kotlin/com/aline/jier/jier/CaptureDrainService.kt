package com.aline.jier.jier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import com.aline.jier.jier.ai.AiBrainStore
import com.aline.jier.jier.ai.AiNotificationBrain
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.engine.DevicePowerPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 本地 AI 大脑后台消化服务：
 * 通知到达后即刻唤醒本服务，在独立后台协程中驱动 [AiNotificationBrain] 完成语义整理、
 * 商户归一化、规则纠正与四道防线校验，并将消化结果安全暂存至 [AiBrainStore]；
 * 无论主界面是否打开或账本是否锁定，都能实时消化通知并在完成后自动退出，不浪费电量。
 */
class CaptureDrainService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var drainJob: Job? = null
    private val aiEngine by lazy { LocalAiEngine(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chaoxi:ai-brain-drain").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pending = intent?.getIntExtra(EXTRA_PENDING, AutoCaptureStore.pendingCount(applicationContext)) ?: 0
        val foregroundOk = runCatching {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(pending), type)
        }.isSuccess
        if (!foregroundOk) {
            Log.w("ChaoxiAiBrainService", "startForeground unavailable, continuing via notification fallback")
        }
        launchBrainDigest()
        return START_NOT_STICKY
    }

    private fun launchBrainDigest() {
        if (drainJob?.isActive == true) return
        drainJob = serviceScope.launch {
            try {
                while (true) {
                    val plan = DevicePowerPolicy.currentPlan(applicationContext, manualInteractive = false)
                    val digested = AiNotificationBrain.digestPendingQueue(
                        context = applicationContext,
                        aiEngine = aiEngine,
                        powerPlanOverride = plan,
                    )
                    if (digested.isNotEmpty()) {
                        sendBroadcast(
                            Intent(ACTION_BRAIN_DIGESTED).setPackage(packageName)
                        )
                    }
                    val remainingAfter = AutoCaptureStore.pendingCount(applicationContext)
                    if (remainingAfter <= 0 || digested.isEmpty() || !plan.allowContinuousLoop) break
                    updateNotification(remainingAfter)
                }
            } catch (t: Throwable) {
                Log.w("ChaoxiAiBrainService", "Brain digest error: ${t.message}")
            } finally {
                val left = AutoCaptureStore.pendingCount(applicationContext)
                if (left > 0) {
                    CaptureBacklogNotifier.notifyPending(applicationContext, left)
                } else if (AiBrainStore.peekStagedDecisions(applicationContext).isEmpty()) {
                    CaptureBacklogNotifier.clear(applicationContext)
                }
                stopSelf()
            }
        }
    }

    private fun updateNotification(pending: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(pending))
    }

    override fun onDestroy() {
        drainJob?.cancel()
        serviceScope.cancel()
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }

    override fun onTimeout(startId: Int) {
        CaptureBacklogNotifier.notifyPending(applicationContext, AutoCaptureStore.pendingCount(applicationContext))
        stopSelf(startId)
    }

    private fun buildNotification(pending: Int): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "本地 AI 大脑自动记账",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "收到支付通知后由本地 AI 大脑实时整理分类"
            }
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
            .setContentTitle("知账本地 AI 大脑正在整理账单")
            .setContentText(
                if (pending > 0) "正在语义理解与归类，还有 $pending 条通知" else "即将完成整理",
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
        const val ACTION_BRAIN_DIGESTED = "com.aline.jier.jier.BRAIN_DIGESTED"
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
