package com.aline.jier.jier

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

object CaptureLinking {
    private const val UNKNOWN_COUNTERPARTY = "未识别对象"
    private const val PAYMENT_MATCH_WINDOW_MS = 30 * 60 * 1000L
    private const val TRANSFER_MATCH_WINDOW_MS = 45 * 60 * 1000L
    private const val ENRICHMENT_MATCH_WINDOW_MS = 6 * 60 * 1000L
    private const val SHOPPING_FALLBACK_MATCH_WINDOW_MS = 30 * 60 * 1000L

    fun createCapture(event: NotificationEvent, existingId: String? = null): LedgerCapture {
        val amount = event.amount ?: error("amount-bearing event is required to create a capture")
        return LedgerCapture(
            id = existingId ?: stableCaptureId(event),
            title = buildTitle(
                source = event.source,
                scenario = event.scenario,
                merchant = event.merchant,
                counterpartyName = event.counterpartyName,
            ),
            merchant = event.merchant,
            counterpartyName = event.counterpartyName,
            itemName = event.itemName,
            rawBody = event.rawBody.take(420),
            scenario = event.scenario,
            detailSummary = event.detailSummary.take(420),
            amount = amount,
            currency = event.currency,
            entryType = event.entryType,
            channel = event.channel,
            source = event.source,
            capturedAt = event.capturedAt,
            postedAtMillis = event.postedAtMillis,
            confidence = event.confidence,
            defaultCategoryId = event.defaultCategoryId,
            profileId = event.profileId,
            mergeKey = event.mergeKey,
            relatedSources = emptyList(),
        )
    }

    fun mergeCapture(existing: LedgerCapture, event: NotificationEvent): LedgerCapture {
        val promoteEvent = shouldPromoteEvent(existing, event)
        val isCrossShoppingPayment = isCrossShoppingPaymentPair(
            existingSource = existing.source,
            existingRelated = existing.relatedSources,
            eventSource = event.source,
        )
        // 购物+支付跨平台场景：保留支付源作为主扣款来源，购物源记入 relatedSources 并优先取购物商家/商品名
        val primarySource = if (promoteEvent) event.source else existing.source

        val primaryScenario = if (isCrossShoppingPayment) {
            // 购物场景标记为平台支付
            "platformPayment"
        } else if (promoteEvent && event.scenario.isNotBlank()) event.scenario else existing.scenario

        val primaryChannel = when {
            // 跨平台场景：始终用支付源的渠道（微信支付/支付宝/银行卡）
            isCrossShoppingPayment -> {
                val paymentChannel = when {
                    event.source in paymentSources && event.channel.isNotBlank() && event.channel != "other" -> event.channel
                    existing.source in paymentSources && existing.channel != "other" -> existing.channel
                    event.channel.isNotBlank() && event.channel != "other" -> event.channel
                    else -> existing.channel
                }
                paymentChannel
            }
            promoteEvent && event.channel.isNotBlank() -> event.channel
            existing.channel != "other" -> existing.channel
            event.channel.isNotBlank() -> event.channel
            else -> existing.channel
        }

        val primaryMerchant = if (isCrossShoppingPayment) {
            chooseShoppingMerchant(existing.merchant, event.merchant, existing.source, event.source)
        } else {
            chooseMerchant(existing.merchant, event.merchant, promoteEvent)
        }
        val primaryCounterpartyName = if (isCrossShoppingPayment) {
            val shopName = chooseShoppingMerchant(existing.merchant, event.merchant, existing.source, event.source)
            val shopCounterparty = chooseShoppingMerchant(existing.counterpartyName, event.counterpartyName, existing.source, event.source)
            when {
                !isGenericCounterparty(shopCounterparty) -> shopCounterparty
                !isGenericCounterparty(shopName) -> shopName
                else -> chooseCounterpartyName(existing.counterpartyName, event.counterpartyName, promoteEvent)
            }
        } else {
            chooseCounterpartyName(existing.counterpartyName, event.counterpartyName, promoteEvent)
        }

        val relatedSources = buildList {
            if (primarySource != existing.source) add(existing.source)
            addAll(existing.relatedSources)
            if (primarySource != event.source) add(event.source)
        }.filter { it.isNotBlank() && it != primarySource }.distinct()

        val defaultCategoryId = when {
            event.defaultCategoryId == "shopping" -> "shopping"
            existing.defaultCategoryId == "shopping" -> "shopping"
            primarySource in shoppingSources -> "shopping"
            relatedSources.any { it in shoppingSources } -> "shopping"
            else -> event.defaultCategoryId.ifBlank { existing.defaultCategoryId }
        }

        // 币种：谁写了具体币种就听谁的，不能被"没写币种、默认人民币"的那条冲掉。
        val currency = chooseCurrency(existing, event)
        // 买的是什么：电商通知里的商品信息最准，其次才是支付通知里顺带写的。
        val primaryItemName = chooseItemName(
            existing.itemName,
            event.itemName,
            existing.source,
            event.source,
        )
        val postedAtMillis = minOf(existing.postedAtMillis, event.postedAtMillis)
        val capturedAt = Instant.ofEpochMilli(postedAtMillis)
            .atOffset(ZoneOffset.UTC)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

        return existing.copy(
            title = buildTitle(
                source = primarySource,
                scenario = primaryScenario,
                merchant = primaryMerchant,
                counterpartyName = primaryCounterpartyName,
                relatedSources = relatedSources,
                itemName = primaryItemName,
            ),
            merchant = primaryMerchant,
            counterpartyName = primaryCounterpartyName,
            itemName = primaryItemName,
            rawBody = mergeParagraphs(existing.rawBody, event.rawBody).take(720),
            scenario = primaryScenario,
            detailSummary = mergeParagraphs(existing.detailSummary, event.detailSummary).take(720),
            channel = primaryChannel,
            currency = currency,
            source = primarySource,
            capturedAt = capturedAt,
            postedAtMillis = postedAtMillis,
            confidence = maxOf(existing.confidence, event.confidence).coerceAtMost(0.99),
            defaultCategoryId = defaultCategoryId,
            mergeKey = chooseMergeKey(existing.mergeKey, event.mergeKey),
            relatedSources = relatedSources,
        )
    }

    fun matchesCapture(capture: LedgerCapture, event: NotificationEvent): Boolean {
        if (capture.profileId != event.profileId) return false
        val sameType = capture.entryType == event.entryType
        val crossBridgeTypes = !sameType &&
            setOf(capture.entryType, event.entryType) == setOf("expense", "transfer") &&
            hasCrossWalletBankBridge(capture.source, capture.rawBody, event.source, event.rawBody)
        if (!sameType && !crossBridgeTypes) return false

        val delta = abs(capture.postedAtMillis - event.postedAtMillis)
        if (delta > matchWindowMillis(capture, event)) return false

        if (event.amount != null && abs(capture.amount - event.amount) > 0.009) {
            return false
        }
        // 金额一样但币种不同（$5 和 ¥5）绝不能合并成同一笔。
        if (event.amount != null && event.currency != capture.currency) {
            return false
        }

        val keyOverlap = keysOverlap(capture.mergeKey, event.mergeKey) ||
            keysOverlap(capture.counterpartyName, event.counterpartyName) ||
            keysOverlap(capture.merchant, event.merchant)

        if (event.eventKind == "confirmation") {
            return capture.scenario.contains("transfer", ignoreCase = true) && keyOverlap
        }

        val captureHasShoppingContext =
            capture.source in shoppingSources || capture.relatedSources.any { it in shoppingSources }
        val eventHasShoppingContext = event.source in shoppingSources
        val crossSourceMatch = (captureHasShoppingContext && event.source in paymentSources) ||
            (capture.source in paymentSources && eventHasShoppingContext)
        if (captureHasShoppingContext || eventHasShoppingContext) {
            // 购物源+支付源跨平台合并：若均有金额则已校验金额与币种一致；
            // 若购物补充通知无金额（下单确认/发货明细），也在时间窗口内匹配（由 NotificationCorrelationStore 做唯一性收口）
            if (crossSourceMatch && delta <= SHOPPING_FALLBACK_MATCH_WINDOW_MS) {
                return true
            }
            return keyOverlap
        }

        // 微信/支付宝/钱包 <-> 银行卡（如中银香港 BOCHK、BoC Pay+）同一笔消费常同时推送两条通知：
        // 金额、币种一致且在 5 分钟内即视为同一笔，不重复入账。
        if (isComplementaryBankWalletPair(capture.source, capture.relatedSources, event.source) &&
            event.amount != null &&
            delta <= ENRICHMENT_MATCH_WINDOW_MS
        ) {
            return true
        }

        return keyOverlap || delta <= 60 * 1000L
    }

    fun sourceLabel(source: String): String = when (source) {
        "wechat" -> "微信"
        "alipay" -> "支付宝"
        "googlePay" -> "Google Pay"
        "taobao" -> "淘宝"
        "jd" -> "京东"
        "pinduoduo" -> "拼多多"
        "xianyu" -> "闲鱼"
        "bank" -> "银行卡"
        "wallet" -> "数字钱包"
        "otherPay" -> "其他应用"
        else -> "通知"
    }

    fun scenarioLabel(scenario: String): String = when (scenario) {
        "codePayment" -> "收款码付款"
        "codeReceipt" -> "收款码收款"
        "transferPayment" -> "转账支出"
        "transferReceipt" -> "转账收入"
        "merchantPayment" -> "商家付款"
        "merchantReceipt" -> "商家收款"
        "walletPayment" -> "钱包付款"
        "walletReceipt" -> "钱包收款"
        "refund" -> "退款"
        "platformPayment" -> "平台支付"
        "platformRefund" -> "平台退款"
        "receipt" -> "收款"
        else -> "付款"
    }

    fun isPaymentSource(source: String): Boolean = source in paymentSources

    fun isShoppingSource(source: String): Boolean = source in shoppingSources

    private val paymentSources = setOf("wechat", "alipay", "googlePay", "bank", "wallet", "otherPay")
    private val shoppingSources = setOf("taobao", "jd", "pinduoduo", "xianyu")

    private fun stableCaptureId(event: NotificationEvent): String {
        val raw = listOf(
            event.profileId.toString(),
            event.source,
            event.entryType,
            event.amount?.toString().orEmpty(),
            event.mergeKey,
            event.postedAtMillis.toString(),
        ).joinToString("|")
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return hash.joinToString(separator = "") { "%02x".format(it) }.take(24)
    }

    private fun buildTitle(
        source: String,
        scenario: String,
        merchant: String,
        counterpartyName: String,
        relatedSources: List<String> = emptyList(),
        itemName: String = "",
    ): String {
        val displaySource = relatedSources.firstOrNull { it in shoppingSources } ?: source
        val displayTarget = chooseDisplayTarget(displaySource, merchant, counterpartyName)
        val itemSuffix = itemName.trim().takeIf { it.isNotBlank() && !displayTarget.contains(it) }
        return when {
            itemSuffix != null && displaySource in shoppingSources -> "${sourceLabel(displaySource)} · $itemSuffix"
            displayTarget.isBlank() -> "${sourceLabel(displaySource)}${scenarioLabel(scenario)}"
            else -> "${sourceLabel(displaySource)}${scenarioLabel(scenario)} · $displayTarget"
        }
    }

    private fun chooseMerchant(existing: String, incoming: String, promoteIncoming: Boolean): String {
        val existingGeneric = isGenericCounterparty(existing)
        val incomingGeneric = isGenericCounterparty(incoming)
        return when {
            incoming.isBlank() || incomingGeneric -> existing
            existing.isBlank() || existingGeneric -> incoming
            promoteIncoming -> incoming
            incoming.length > existing.length -> incoming
            else -> existing
        }
    }

    /** 商品名：购物来源（淘宝/京东…）写的比支付来源更可信。 */
    private fun chooseItemName(
        existing: String,
        incoming: String,
        existingSource: String,
        incomingSource: String,
    ): String {
        return when {
            existingSource in shoppingSources && existing.isNotBlank() -> existing
            incomingSource in shoppingSources && incoming.isNotBlank() -> incoming
            incoming.isNotBlank() -> incoming
            else -> existing
        }
    }

    private fun chooseCounterpartyName(
        existing: String,
        incoming: String,
        promoteIncoming: Boolean,
    ): String {
        val existingGeneric = isGenericCounterparty(existing)
        val incomingGeneric = isGenericCounterparty(incoming)
        return when {
            incoming.isBlank() || incomingGeneric -> existing
            existing.isBlank() || existingGeneric -> incoming
            promoteIncoming -> incoming
            incoming.length > existing.length -> incoming
            else -> existing
        }
    }

    private fun isGenericCounterparty(value: String): Boolean {
        if (value.isBlank() || value == UNKNOWN_COUNTERPARTY || value == "未识别商户") return true
        val lower = value.lowercase().trim()
        if (lower in setOf(
                "wechat", "wechat pay", "wechatpay", "tenpay", "wxp",
                "财付通", "財付通", "微信支付", "支付宝", "支付寶", "alipay", "alipayhk",
                "boc pay", "boc pay+", "bochk", "中银香港", "中銀香港", "payme", "octopus",
            )
        ) {
            return true
        }
        return value.endsWith("付款") || value.endsWith("收款") || value.endsWith("支付")
    }

    private fun chooseDisplayTarget(
        source: String,
        merchant: String,
        counterpartyName: String,
    ): String {
        val cleanedCounterparty = counterpartyName.takeUnless(::isGenericCounterparty).orEmpty()
        val cleanedMerchant = merchant.takeUnless(::isGenericCounterparty).orEmpty()
        return when {
            source in shoppingSources && cleanedMerchant.isNotBlank() -> cleanedMerchant
            cleanedCounterparty.isNotBlank() -> cleanedCounterparty
            cleanedMerchant.isNotBlank() -> cleanedMerchant
            else -> ""
        }
    }

    private fun shouldPromoteEvent(existing: LedgerCapture, event: NotificationEvent): Boolean {
        if (event.amount == null) return false
        // 购物+支付跨平台场景：不要promote，交给mergeCapture里的专用逻辑处理
        if (isCrossShoppingPaymentPair(existing.source, existing.relatedSources, event.source)) {
            return false
        }
        val existingPriority = sourcePriority(existing.source)
        val eventPriority = sourcePriority(event.source)
        return when {
            eventPriority > existingPriority -> true
            eventPriority < existingPriority -> false
            existing.channel == "other" && event.channel != "other" -> true
            else -> false
        }
    }

    private val walletBridgeKeywords = listOf(
        "wechat", "wxp", "tenpay", "微信", "财付通", "財付通", "alipay", "支付宝", "支付寶", "boc pay",
    )

    private fun isComplementaryBankWalletPair(
        existingSource: String,
        existingRelated: List<String>,
        eventSource: String,
    ): Boolean {
        val existingAll = setOf(existingSource) + existingRelated
        val primaryWalletSources = setOf("wechat", "alipay", "googlePay")
        val bankOrWallet = setOf("bank", "wallet")
        return (existingAll.any { it in primaryWalletSources } && eventSource in bankOrWallet) ||
            (existingAll.any { it in bankOrWallet } && eventSource in primaryWalletSources) ||
            ("bank" in existingAll && eventSource == "wallet") ||
            ("wallet" in existingAll && eventSource == "bank")
    }

    private fun hasCrossWalletBankBridge(
        sourceA: String,
        bodyA: String,
        sourceB: String,
        bodyB: String,
    ): Boolean {
        if (!isComplementaryBankWalletPair(sourceA, emptyList(), sourceB)) return false
        val combined = "$bodyA $bodyB".lowercase()
        return walletBridgeKeywords.any { combined.contains(it) }
    }

    /// 判断是否为购物源+支付源的跨平台配对
    private fun isCrossShoppingPaymentPair(
        existingSource: String,
        existingRelated: List<String>,
        eventSource: String,
    ): Boolean {
        val existingIsShopping = existingSource in shoppingSources || existingRelated.any { it in shoppingSources }
        val existingIsPayment = existingSource in paymentSources || existingRelated.any { it in paymentSources }
        val eventIsShopping = eventSource in shoppingSources
        val eventIsPayment = eventSource in paymentSources
        return (existingIsShopping && eventIsPayment) || (existingIsPayment && eventIsShopping)
    }

    /// 购物场景下优先选择购物源的商家名
    private fun chooseShoppingMerchant(
        existingValue: String,
        incomingValue: String,
        existingSource: String,
        incomingSource: String,
    ): String {
        val existingValid = !isGenericCounterparty(existingValue)
        val incomingValid = !isGenericCounterparty(incomingValue)
        return when {
            // 购物源的值始终优先
            existingSource in shoppingSources && existingValid -> existingValue
            incomingSource in shoppingSources && incomingValid -> incomingValue
            existingValid -> existingValue
            incomingValid -> incomingValue
            else -> existingValue
        }
    }

    private fun sourcePriority(source: String): Int = when (source) {
        "wechat", "alipay", "googlePay" -> 30
        "wallet" -> 28
        "bank" -> 25
        "taobao", "jd", "pinduoduo", "xianyu" -> 20
        "otherPay" -> 10
        else -> 0
    }

    /**
     * 币种取值。
     *
     * 银行通知写"12.34 USD"，微信通知只写"付款成功 12.34"（默认人民币）：
     * 合并时如果按"来源优先级"取微信，就会把美元改回人民币 —— 那是错账。
     * 所以规则是：**明确的外币 > 默认人民币**；两边都是外币时听银行的。
     */
    private fun chooseCurrency(existing: LedgerCapture, event: NotificationEvent): String {
        if (existing.currency == event.currency) return existing.currency
        val fallback = MoneyParser.DEFAULT_CURRENCY
        if (existing.currency == fallback) return event.currency
        if (event.currency == fallback) return existing.currency
        return if (existing.source == "bank") existing.currency else event.currency
    }

    private fun chooseMergeKey(existing: String, incoming: String): String {
        return when {
            incoming.isBlank() -> existing
            existing.isBlank() -> incoming
            incoming.length > existing.length -> incoming
            else -> existing
        }
    }

    private fun matchWindowMillis(capture: LedgerCapture, event: NotificationEvent): Long {
        return when {
            event.eventKind == "confirmation" || capture.scenario.contains("transfer", ignoreCase = true) ->
                TRANSFER_MATCH_WINDOW_MS
            capture.source in shoppingSources || event.source in shoppingSources ->
                PAYMENT_MATCH_WINDOW_MS
            else -> ENRICHMENT_MATCH_WINDOW_MS
        }
    }

    private fun keysOverlap(left: String, right: String): Boolean {
        val normalizedLeft = normalizeKey(left)
        val normalizedRight = normalizeKey(right)
        if (normalizedLeft.isBlank() || normalizedRight.isBlank()) return false
        return normalizedLeft == normalizedRight ||
            normalizedLeft.contains(normalizedRight) ||
            normalizedRight.contains(normalizedLeft)
    }

    private fun normalizeKey(value: String): String {
        return value.lowercase()
            .replace(Regex("""[\s\p{Punct}【】（）()\[\]·|]"""), "")
            .trim()
    }

    private fun mergeParagraphs(vararg parts: String): String {
        return parts
            .flatMap { text -> text.split('\n') }
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .joinToString("\n")
    }
}
