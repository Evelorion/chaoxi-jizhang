package com.aline.jier.jier

import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterFragmentActivity() {
    private val vaultCipher by lazy { VaultCipher() }
    private val localModelDownloads by lazy { LocalModelDownloadBridge(applicationContext) }
    private val privacyPrefs: SharedPreferences by lazy {
        getSharedPreferences(PRIVACY_PREFS, MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        applyScreenCaptureAllowed(loadScreenCaptureAllowed())
    }

    override fun onResume() {
        super.onResume()
        AppVisibility.setForeground(applicationContext, true)
    }

    override fun onPause() {
        AppVisibility.setForeground(applicationContext, false)
        super.onPause()
    }

    override fun getRenderMode(): RenderMode {
        return RenderMode.texture
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, VAULT_CRYPTO_CHANNEL)
            .setMethodCallHandler(::handleCrypto)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, AUTO_CAPTURE_CHANNEL)
            .setMethodCallHandler(::handleAutoCapture)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, WINDOW_PRIVACY_CHANNEL)
            .setMethodCallHandler(::handleWindowPrivacy)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, MODEL_DOWNLOAD_CHANNEL)
            .setMethodCallHandler(::handleModelDownload)
    }

    private fun handleModelDownload(call: MethodCall, result: MethodChannel.Result) {
        // 这个自检不需要模型编号，必须放在下面取 modelId 之前。
        // （之前放在 when 里面，取不到 modelId 会先抛错，导致所有手机都被误判成“不支持”。）
        if (call.method == "canRunLocalAi") {
            val available = runCatching {
                System.loadLibrary("llama_jni")
                true
            }.getOrElse { error ->
                android.util.Log.w(
                    "JierAutoCapture",
                    "canRunLocalAi=false: ${error.message}",
                )
                false
            }
            android.util.Log.d("JierAutoCapture", "canRunLocalAi=$available")
            result.success(available)
            return
        }
        runCatching {
            val modelId = call.argument<String>("modelId") ?: error("缺少模型编号")
            when (call.method) {
                "start" -> localModelDownloads.start(
                    modelId,
                    call.argument<String>("url") ?: error("缺少下载地址"),
                    call.argument<String>("alternateUrl"),
                    call.argument<String>("title") ?: "千问模型",
                )
                "query" -> localModelDownloads.query(modelId)
                "cancel" -> {
                    localModelDownloads.cancel(modelId)
                    null
                }
                else -> throw IllegalArgumentException("未支持的方法：${call.method}")
            }
        }.onSuccess(result::success).onFailure {
            result.error("model_download_failed", it.message ?: "模型下载操作失败", null)
        }
    }

    private fun handleCrypto(call: MethodCall, result: MethodChannel.Result) {
        val payload = call.argument<String>("payload")
        val passphrase = call.argument<String>("passphrase")
        if (payload.isNullOrBlank() || passphrase.isNullOrBlank()) {
            result.error("invalid_args", "payload 或 passphrase 为空。", null)
            return
        }

        runCatching {
            when (call.method) {
                "encryptLedger" -> vaultCipher.encrypt(payload, passphrase)
                "decryptLedger" -> vaultCipher.decrypt(payload, passphrase)
                else -> throw IllegalArgumentException("未支持的方法：${call.method}")
            }
        }.onSuccess(result::success).onFailure {
            result.error("crypto_failed", it.message ?: "加密通道失败。", null)
        }
    }

    private fun handleAutoCapture(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "isNotificationAccessEnabled" -> result.success(isNotificationListenerEnabled())
            "openNotificationAccessSettings" -> {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                result.success(null)
            }
            // 后台不处理账单，多半是被系统的省电策略冻住了。
            // 这里只负责把用户送到"电池优化"页面，不替他做任何决定。
            "openBatteryOptimizationSettings" -> {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(intent) }
                    .onFailure {
                        startActivity(
                            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                result.success(null)
            }
            // 通知来源：认识的 App + 用户确认过的 App + 见过的陌生 App。
            "listNotificationSources" -> {
                result.success(notificationSourcesSnapshot())
            }
            "setNotificationSourceEnabled" -> {
                val packageName = call.argument<String>("packageName").orEmpty()
                val enabled = call.argument<Boolean>("enabled") ?: true
                NotificationSourcePolicy.setEnabled(applicationContext, packageName, enabled)
                result.success(notificationSourcesSnapshot())
            }
            "markRawNotificationStatus" -> {
                val id = call.argument<String>("id").orEmpty()
                val status = call.argument<String>("status").orEmpty()
                val note = call.argument<String>("note").orEmpty()
                RawNotificationStore.markStatus(applicationContext, id, status, note)
                result.success(null)
            }
            "fetchPendingAutoRecords" -> {
                result.success(AutoCaptureStore.peek(applicationContext).map { it.toMap() })
            }
            "acknowledgeAutoRecords" -> {
                val records = call.argument<List<Map<String, Any?>>>("records").orEmpty()
                AutoCaptureStore.acknowledge(applicationContext, records)
                result.success(null)
            }
            // 通知原文收件箱：核对“收到的原文 → 记成了什么”
            "fetchRawNotifications" -> {
                val limit = call.argument<Int>("limit") ?: 60
                result.success(
                    RawNotificationStore.peek(applicationContext, limit).map { it.toMap() }
                )
            }
            "clearRawNotifications" -> {
                RawNotificationStore.clear(applicationContext)
                result.success(null)
            }
            // #15 后台常驻：队列还有货时把进程留住，让 Flutter 侧继续消化
            "startCaptureDrain" -> {
                val pending = call.argument<Int>("pending") ?: 0
                CaptureDrainService.start(applicationContext, pending)
                result.success(true)
            }
            "stopCaptureDrain" -> {
                CaptureDrainService.stop(applicationContext)
                result.success(true)
            }
            "autoCaptureStats" -> {
                val stats = RawNotificationStore.stats(applicationContext).toMutableMap()
                stats["pendingCount"] = AutoCaptureStore.pendingCount(applicationContext)
                stats["pendingDroppedTotal"] =
                    AutoCaptureStore.droppedTotal(applicationContext)
                stats["notificationAccessEnabled"] = isNotificationListenerEnabled()
                stats["sourceCount"] = NotificationSourcePolicy.seen(applicationContext).size
                result.success(stats)
            }
            else -> result.notImplemented()
        }
    }

    private fun handleWindowPrivacy(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "setScreenCaptureAllowed" -> {
                val allowed = call.argument<Boolean>("allowed") ?: false
                val persist = call.argument<Boolean>("persist") ?: true
                runOnUiThread {
                    if (persist) {
                        persistScreenCaptureAllowed(allowed)
                    }
                    applyScreenCaptureAllowed(allowed)
                }
                result.success(null)
            }
            "isScreenCaptureAllowed" -> result.success(loadScreenCaptureAllowed())
            else -> result.notImplemented()
        }
    }

    private fun loadScreenCaptureAllowed(): Boolean {
        return privacyPrefs.getBoolean(KEY_ALLOW_SCREENSHOTS, true)
    }

    private fun persistScreenCaptureAllowed(allowed: Boolean) {
        privacyPrefs.edit().putBoolean(KEY_ALLOW_SCREENSHOTS, allowed).apply()
    }

    private fun applyScreenCaptureAllowed(allowed: Boolean) {
        if (allowed) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun notificationSourcesSnapshot(): List<Map<String, Any?>> {
        val seen = NotificationSourcePolicy.seen(applicationContext).associateBy { it.packageName }
        val known = SourceRegistry.all().map { app ->
            mapOf(
                "packageName" to app.packageName,
                "label" to app.label,
                "source" to app.source,
                "known" to true,
                "trusted" to false,
                "enabled" to NotificationSourcePolicy.isEnabled(applicationContext, app.packageName),
                "capturedCount" to (seen[app.packageName]?.count ?: 0),
                "lastSeenMillis" to (seen[app.packageName]?.lastSeenMillis ?: 0L),
            )
        }
        val strangers = NotificationSourcePolicy.seen(applicationContext)
            .filter { !SourceRegistry.isKnown(it.packageName) }
            .map { item ->
                mapOf(
                    "packageName" to item.packageName,
                    "label" to item.label,
                    "source" to SourceRegistry.SOURCE_OTHER_PAY,
                    "known" to false,
                    "trusted" to item.trusted,
                    "enabled" to NotificationSourcePolicy.isEnabled(applicationContext, item.packageName),
                    "capturedCount" to item.count,
                    "lastSeenMillis" to item.lastSeenMillis,
                )
            }
        return known + strangers
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expected = ComponentName(
            this,
            LedgerNotificationListenerService::class.java
        ).flattenToString()
        return enabledListeners.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private companion object {
        const val VAULT_CRYPTO_CHANNEL = "com.aline.jier/vault_crypto"
        const val AUTO_CAPTURE_CHANNEL = "com.aline.jier/auto_capture"
        const val WINDOW_PRIVACY_CHANNEL = "com.aline.jier/window_privacy"
        const val MODEL_DOWNLOAD_CHANNEL = "com.aline.jier/model_download"
        const val PRIVACY_PREFS = "jier_window_privacy"
        const val KEY_ALLOW_SCREENSHOTS = "allow_screenshots"
    }
}
