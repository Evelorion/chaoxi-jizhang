package com.aline.jier.jier

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * 通知监听。
 *
 * 这一层只做三件事：**先存原文、再入队、然后立刻返回**。
 * 不加载模型、不做网络、不做重活 —— 所以它不会被系统判成卡顿，也不会丢通知。
 *
 * "抓不全"的三处修法都在这里：
 * 1. 不再用十几个写死的包名当门槛（见 [SourceRegistry] / [NotificationSourcePolicy]）：
 *    不认识的 App 只要内容像一笔钱也照收；
 * 2. 断线重连时会补捞状态栏里还挂着的支付通知（[onListenerConnected]）；
 * 3. 同一条通知被系统重复投递时按指纹去重，避免同一笔记两次。
 */
class LedgerNotificationListenerService : NotificationListenerService() {
    private companion object {
        const val TAG = "JierAutoCapture"

        /** 重连时只补捞最近半小时内的通知，太久远的宁可不猜。 */
        const val CATCH_UP_WINDOW_MS = 30 * 60 * 1000L
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "listener connected")
        runCatching { catchUpMissedNotifications() }
            .onFailure { Log.w(TAG, "catchUp failed", it) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "listener disconnected, requesting rebind")
        // 有些系统会把监听服务停掉，但不会自动重连；这里主动要一次。
        runCatching {
            requestRebind(ComponentName(this, LedgerNotificationListenerService::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        runCatching { considerNotification(posted, fromCatchUp = false) }
            .onFailure { Log.w(TAG, "considerNotification failed", it) }
    }

    /** 断线期间状态栏里可能还挂着支付通知，连上就补一次。 */
    private fun catchUpMissedNotifications() {
        val active = activeNotifications ?: return
        val cutoff = System.currentTimeMillis() - CATCH_UP_WINDOW_MS
        active
            .filter { it.postTime >= cutoff }
            .sortedBy { it.postTime }
            .forEach { item ->
                runCatching { considerNotification(item, fromCatchUp = true) }
            }
    }

    private fun considerNotification(sbn: StatusBarNotification, fromCatchUp: Boolean) {
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            return
        }

        val texts = readNotificationTexts(notification)
        if (texts.merged.isBlank()) return

        val decision = NotificationSourcePolicy.decide(
            applicationContext,
            sbn.packageName,
            texts.merged,
        )
        if (!decision.accepted) {
            return
        }

        // 同一条通知被系统重投（更新、分组刷新）时不再重复处理。
        val dedupeKey = sbn.key.orEmpty()
        val fingerprint = "${texts.merged}|${MoneyParser.extract(texts.merged)?.amount}"
        if (!NotificationDedupe.shouldProcess(applicationContext, dedupeKey, fingerprint)) {
            return
        }

        val profileId = resolveProfileId(sbn)
        Log.d(
            TAG,
            "dispatch package=${sbn.packageName} profile=$profileId source=${decision.source} " +
                "catchUp=$fromCatchUp reason=${decision.reason}",
        )

        // 第一步：先原样存下这条通知，后面的解析和 AI 都基于它。
        // 解析失败、应用被系统杀掉，原文都还在。
        val rawId = RawNotificationStore.append(
            context = applicationContext,
            packageName = sbn.packageName,
            title = texts.title,
            body = texts.body,
            profileId = profileId,
            postedAtMillis = sbn.postTime,
        )

        val capture = NotificationParser.parse(
            packageName = sbn.packageName,
            profileId = profileId,
            title = texts.title,
            body = texts.body,
            postedAt = sbn.postTime,
            titleBig = texts.titleBig,
            conversationTitle = texts.conversationTitle,
            subText = texts.subText,
            summaryText = texts.summaryText,
            sourceOverride = decision.source,
        )

        if (capture == null) {
            val paymentish = NotificationSourcePolicy.looksLikePayment(texts.merged)
            RawNotificationStore.markStatus(
                applicationContext,
                rawId,
                if (paymentish) "needs_amount" else "unparsed",
                if (paymentish) {
                    "格式较模糊，交由本地 AI 大脑后台深度辨识"
                } else {
                    "非真实交易或营销通知，已忽略"
                },
            )
            if (paymentish) {
                Log.d(TAG, "needs amount -> waking AI Brain rescue package=${sbn.packageName} profile=$profileId")
                val ctx = com.aline.jier.jier.ai.AiBrainStore.loadContext(applicationContext)
                if (ctx.autoCaptureEnabled) {
                    CaptureDrainService.start(applicationContext, 1)
                }
            }
            return
        }

        RawNotificationStore.markStatus(
            applicationContext,
            rawId,
            "parsed",
            if (capture.currency == MoneyParser.DEFAULT_CURRENCY) {
                capture.scenario
            } else {
                "${capture.scenario} · ${capture.currency}"
            },
        )
        handleNotificationEvent(capture)
    }

    private fun handleNotificationEvent(event: NotificationEvent) {
        var resolvedCapture = NotificationCorrelationStore.findMatchingCapture(applicationContext, event)
        if (event.amount != null) {
            var capture = resolvedCapture?.let { CaptureLinking.mergeCapture(it, event) }
                ?: CaptureLinking.createCapture(event)
            val pendingMatches =
                NotificationCorrelationStore.consumeMatchingPendingEvents(applicationContext, capture)
            pendingMatches.forEach { pendingEvent ->
                capture = CaptureLinking.mergeCapture(capture, pendingEvent)
            }
            AutoCaptureStore.upsert(applicationContext, capture)
            NotificationCorrelationStore.upsertRecentCapture(applicationContext, capture)
            Log.d(
                TAG,
                "captured source=${capture.source} profile=${capture.profileId} " +
                    "currency=${capture.currency}",
            )
            wakeAiBrainDrain()
            return
        }

        if (resolvedCapture != null) {
            val updatedCapture = CaptureLinking.mergeCapture(resolvedCapture, event)
            AutoCaptureStore.upsert(applicationContext, updatedCapture)
            NotificationCorrelationStore.upsertRecentCapture(applicationContext, updatedCapture)
            Log.d(TAG, "enriched source=${event.source} profile=${event.profileId} item=${updatedCapture.itemName}")
            wakeAiBrainDrain()
            return
        }

        // 即使暂时没找到已关联 capture，也要保存 pending 并尝试唤醒 AI 大脑结合 RawNotificationStore 前后文整理
        NotificationCorrelationStore.enqueuePendingEvent(applicationContext, event)
        Log.d(
            TAG,
            "pending source=${event.source} profile=${event.profileId} kind=${event.eventKind}",
        )
    }

    private fun wakeAiBrainDrain() {
        val pending = AutoCaptureStore.pendingCount(applicationContext)
        if (pending <= 0) return
        val ctx = com.aline.jier.jier.ai.AiBrainStore.loadContext(applicationContext)
        if (ctx.autoCaptureEnabled) {
            CaptureDrainService.start(applicationContext, pending)
        }
        CaptureBacklogNotifier.notifyPending(applicationContext, pending)
    }

    private data class NotificationTexts(
        val title: String,
        val titleBig: String,
        val conversationTitle: String,
        val subText: String,
        val summaryText: String,
        val body: String,
    ) {
        val merged: String
            get() = listOf(title, titleBig, conversationTitle, subText, summaryText, body)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .trim()
    }

    private fun readNotificationTexts(notification: Notification): NotificationTexts {
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val titleBig = extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString().orEmpty()
        val conversationTitle =
            extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val summaryText = extras?.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString().orEmpty()
        val infoText = extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString().orEmpty()
        val tickerText = notification.tickerText?.toString().orEmpty()
        val textLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.map { it?.toString().orEmpty().trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

        val body = buildString {
            append(extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
            val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            if (bigText.isNotBlank() && !contains(bigText)) {
                append(' ')
                append(bigText)
            }
            textLines.forEach { line ->
                if (!contains(line)) {
                    append(' ')
                    append(line)
                }
            }
            listOf(subText, summaryText, infoText, tickerText).forEach { extra ->
                if (extra.isNotBlank() && !contains(extra)) {
                    append(' ')
                    append(extra)
                }
            }
        }.trim()

        return NotificationTexts(
            title = title.replace('\n', ' ').trim(),
            titleBig = titleBig.replace('\n', ' ').trim(),
            conversationTitle = conversationTitle.replace('\n', ' ').trim(),
            subText = subText.replace('\n', ' ').trim(),
            summaryText = summaryText.replace('\n', ' ').trim(),
            body = body,
        )
    }

    private fun resolveProfileId(sbn: StatusBarNotification): Int {
        val userText = sbn.user?.toString().orEmpty()
        return try {
            ProfileIdResolver.parse(userText) ?: run {
                Log.e(TAG, "profile parse fallback package=${sbn.packageName} rawUser=$userText")
                0
            }
        } catch (error: Throwable) {
            Log.e(
                TAG,
                "profile parse crash-safe fallback package=${sbn.packageName} rawUser=$userText",
                error,
            )
            0
        }
    }
}
