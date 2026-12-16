package com.aline.jier.jier.engine

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.aline.jier.jier.AutoCaptureStore
import com.aline.jier.jier.CaptureDrainService
import com.aline.jier.jier.LedgerCapture
import com.aline.jier.jier.NotificationSourcePolicy
import com.aline.jier.jier.RawNotification
import com.aline.jier.jier.RawNotificationStore
import com.aline.jier.jier.model.AI_FIXED_RULE_TAG
import com.aline.jier.jier.model.AI_TAG
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.CaptureSource
import com.aline.jier.jier.model.CaptureTemplate
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.NEEDS_REVIEW_TAG
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.RULE_TAG
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

data class RuleClassificationVerdict(
    val categoryId: String,
    val matchedRuleKeyword: String? = null,
    val tags: List<String> = emptyList(),
    val confident: Boolean = false,
)

data class AiCaptureFields(
    val title: String? = null,
    val merchant: String? = null,
    val counterpartyName: String? = null,
    val itemName: String? = null,
    val platform: String? = null,
    val categoryId: String? = null,
    val categoryConfidence: Double = 0.0,
    val tags: List<String> = emptyList(),
    val note: String? = null,
    val inferredFields: Set<String> = emptySet(),
    val isRealTransaction: Boolean = true,
)

object ClassificationEngine {

    private val shoppingSources = setOf("taobao", "jd", "pinduoduo", "xianyu")
    private val channelSources = setOf("wechat", "alipay", "googlePay", "wallet")

    private val categoryKeywords = mapOf(
        "food" to listOf("餐", "饭", "奶茶", "咖啡", "麦当劳", "肯德基", "星巴克", "瑞幸", "喜茶", "奈雪", "美团", "饿了么", "海底捞", "食堂", "水果", "外卖", "超市", "盒马"),
        "mobility" to listOf("滴滴", "高德", "打车", "地铁", "公交", "高铁", "火车", "机票", "停车", "加油", "中石化", "中石油", "高速", "ETC", "哈啰", "单车"),
        "shopping" to listOf("淘宝", "天猫", "京东", "拼多多", "闲鱼", "百货", "服饰", "鞋", "数码", "日用品", "快递"),
        "housing" to listOf("房租", "水费", "电费", "燃气", "物业", "宽带", "话费", "联通", "移动", "电信"),
        "health" to listOf("医院", "药店", "药房", "诊所", "挂号", "体检", "牙科", "医疗"),
        "education" to listOf("书店", "课程", "教育", "培训", "学费", "考试", "报名", "得到", "知乎"),
        "entertainment" to listOf("电影", "影院", "游戏", "Steam", "网易云", "QQ音乐", "爱奇艺", "腾讯视频", "哔哩哔哩", "KTV"),
        "digital" to listOf("云服务", "iCloud", "Apple", "App Store", "Google Play", "会员", "服务器", "域名", "AI"),
        "fitness" to listOf("健身", "瑜伽", "游泳", "球馆", "迪卡侬", "运动"),
        "pets" to listOf("宠物", "猫粮", "狗粮", "猫砂", "宠物医院"),
        "travel" to listOf("酒店", "民宿", "携程", "去哪儿", "飞猪", "景区", "门票"),
        "family" to listOf("母婴", "亲子", "家政", "父母", "孩子", "宝宝"),
    )

    fun ruleVerdictForCapture(
        capture: LedgerCapture,
        book: LedgerBook,
    ): RuleClassificationVerdict {
        val haystack = listOf(
            capture.title,
            capture.merchant,
            capture.counterpartyName,
            capture.itemName,
            capture.detailSummary,
            capture.rawBody,
            capture.scenario,
            capture.source,
        ).joinToString(" ").lowercase()

        for (rule in book.customRules) {
            if (!rule.enabled || rule.keyword.isBlank()) continue
            val kw = rule.keyword.trim().lowercase()
            if (haystack.contains(kw)) {
                return RuleClassificationVerdict(
                    categoryId = rule.categoryId,
                    matchedRuleKeyword = rule.keyword,
                    tags = rule.tags,
                    confident = true,
                )
            }
        }

        if (capture.entryType == "transfer") {
            return RuleClassificationVerdict(categoryId = "transfer", confident = true)
        }
        if (capture.entryType == "income") {
            val cat = when {
                haystack.contains("工资") || haystack.contains("薪资") -> "salary"
                haystack.contains("奖金") -> "bonus"
                haystack.contains("投资") || haystack.contains("分红") || haystack.contains("收益") -> "investment"
                else -> "salary"
            }
            return RuleClassificationVerdict(categoryId = cat, confident = false)
        }

        for ((catId, kws) in categoryKeywords) {
            if (kws.any { haystack.contains(it.lowercase()) }) {
                return RuleClassificationVerdict(categoryId = catId, confident = false)
            }
        }

        if (capture.source in shoppingSources || capture.relatedSources.any { it in shoppingSources }) {
            return RuleClassificationVerdict(categoryId = "shopping", confident = false)
        }

        val fallback = capture.defaultCategoryId.takeIf { it.isNotBlank() }
            ?: book.settings.defaultExpenseCategoryId.ifBlank { "daily" }
        return RuleClassificationVerdict(categoryId = fallback, confident = false)
    }

    fun captureSkeleton(capture: LedgerCapture): String {
        val body = capture.rawBody.ifBlank { capture.detailSummary }
            .replace(Regex("""[0-9]+(?:\.[0-9]+)?"""), "#")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(60)
        return "${capture.source}|${capture.entryType}|$body"
    }

    private val knownBankNames = listOf(
        "中银香港", "中国银行(香港)", "中国银行（香港）", "中銀香港", "BOCHK", "BoC Pay",
        "汇丰香港", "汇丰银行", "匯豐", "HSBC", "恒生银行", "恒生銀行",
        "众安银行", "ZA Bank", "Mox Bank", "AlipayHK", "PayMe", "八达通", "Octopus",
        "招商银行", "工商银行", "建设银行", "农业银行", "中国银行", "交通银行",
        "邮储银行", "中信银行", "浦发银行", "民生银行", "光大银行", "兴业银行",
        "平安银行", "广发银行", "花旗银行", "北京银行", "上海银行",
        "宁波银行", "江苏银行", "微众银行", "网商银行",
    )

    private val walletBridgeKeywords = listOf(
        "wechat", "wxp", "tenpay", "微信", "财付通", "財付通", "alipay", "支付宝", "支付寶",
    )

    fun extractFundingAccount(rawBody: String, source: String, channel: String): String {
        val tailMatch = Regex("""(?:尾号|尾號|尾數|ending(?:\s+in)?|card\s*\*{2,4}|••)\s*[*\s]*([0-9]{4})""", RegexOption.IGNORE_CASE)
            .find(rawBody)
        val tail = tailMatch?.groupValues?.getOrNull(1)
        val rawBankName = knownBankNames.firstOrNull { rawBody.contains(it, ignoreCase = true) }
            ?: Regex("""(?:使用|通过|由|从|從)?([\u4e00-\u9fa5]{2,4}[银銀]行)""")
                .find(rawBody)?.groupValues?.getOrNull(1)
        val bankName = when {
            rawBankName == null -> null
            rawBankName.equals("中銀香港", ignoreCase = true) ||
                rawBankName.equals("BOCHK", ignoreCase = true) ||
                rawBankName.contains("中国银行(香港)") ||
                rawBankName.contains("中国银行（香港）") -> "中银香港"
            rawBankName.equals("匯豐", ignoreCase = true) || rawBankName.equals("HSBC", ignoreCase = true) -> "汇丰香港"
            else -> rawBankName
        }
        return when {
            bankName != null && tail != null -> "$bankName ••$tail"
            bankName != null -> bankName
            tail != null -> "${sourceLabel(source, channel)} ••$tail"
            else -> ""
        }
    }

    fun sourceLabel(source: String, channel: String): String = when (source) {
        "wechat" -> "微信"
        "alipay" -> "支付宝"
        "googlePay" -> "Google Pay"
        "taobao" -> "淘宝"
        "jd" -> "京东"
        "pinduoduo" -> "拼多多"
        "xianyu" -> "闲鱼"
        "bank" -> "银行"
        "wallet" -> "钱包"
        else -> when (channel) {
            "wechatPay" -> "微信支付"
            "alipay" -> "支付宝"
            "bankCard" -> "银行卡"
            else -> "其他应用"
        }
    }

    fun mapChannel(raw: String): PaymentChannel =
        PaymentChannel.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PaymentChannel.other

    fun mapEntryType(raw: String): EntryType =
        EntryType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: EntryType.expense

    fun captureCorrelationScore(entry: LedgerEntry, capture: LedgerCapture): Int {
        if (entry.autoProfileId >= 0 && capture.profileId >= 0 && entry.autoProfileId != capture.profileId) return 0
        if (!entry.currency.equals(capture.currency, ignoreCase = true)) return 0
        if (abs(entry.amount - capture.amount) >= 0.01) return 0

        val entrySource = sourceFromEntry(entry)
        val complementaryBankWallet =
            (entrySource in channelSources && capture.source in setOf("bank", "wallet")) ||
                (entrySource in setOf("bank", "wallet") && capture.source in channelSources) ||
                (entrySource == "bank" && capture.source == "wallet") ||
                (entrySource == "wallet" && capture.source == "bank")
        val complementaryShopping =
            (entrySource in channelSources && capture.source in shoppingSources) ||
                (entrySource in shoppingSources && capture.source in channelSources) ||
                (entrySource in shoppingSources && capture.source == "bank") ||
                (entrySource == "bank" && capture.source in shoppingSources)
        val complementary = complementaryBankWallet || complementaryShopping

        val bridgeCombined = "${entry.note} ${entry.merchant} ${capture.rawBody}".lowercase()
        val hasBridgeHint = complementaryBankWallet &&
            walletBridgeKeywords.any { bridgeCombined.contains(it) }

        val sameType = entry.type.name == capture.entryType
        val crossBridgeType = !sameType &&
            hasBridgeHint &&
            setOf(entry.type.name, capture.entryType) == setOf("expense", "transfer")
        if (!sameType && !crossBridgeType) return 0

        var score = 40 // exact amount + currency match

        val diffMs = abs(entry.autoPostedAtMillis - capture.postedAtMillis)
        score += when {
            diffMs <= 60_000L -> 30
            diffMs <= 300_000L -> 25
            diffMs <= 600_000L -> 15
            else -> 0
        }

        if (complementary) score += 25
        if (hasBridgeHint) score += 10

        val capFunding = extractFundingAccount(capture.rawBody, capture.source, capture.channel)
        if (entry.fundingAccount.isNotBlank() && capFunding.isNotBlank() &&
            entry.fundingAccount.takeLast(4) == capFunding.takeLast(4)
        ) {
            score += 20
        }
        return score.coerceAtMost(100)
    }

    private fun sourceFromEntry(entry: LedgerEntry): String = when (entry.sourceLabel) {
        "微信", "微信支付" -> "wechat"
        "支付宝" -> "alipay"
        "淘宝" -> "taobao"
        "京东" -> "jd"
        "拼多多" -> "pinduoduo"
        "闲鱼" -> "xianyu"
        "银行", "银行卡" -> "bank"
        "钱包", "数字钱包" -> "wallet"
        "Google Pay" -> "googlePay"
        else -> when (entry.channel) {
            PaymentChannel.wechatPay -> "wechat"
            PaymentChannel.alipay -> "alipay"
            PaymentChannel.bankCard -> "bank"
            PaymentChannel.googlePay -> "googlePay"
            else -> "otherPay"
        }
    }

    fun applyCaptureToBook(
        book: LedgerBook,
        capture: LedgerCapture,
        aiFields: AiCaptureFields?,
        ruleVerdict: RuleClassificationVerdict,
        usedTemplate: Boolean,
        usedCache: Boolean,
    ): LedgerBook {
        val entries = book.entries.toMutableList()
        val existingIdx = entries.indexOfFirst { it.id == capture.id }
        val mergeIdx = if (existingIdx >= 0) existingIdx else findMergeTargetIndex(entries, capture, book)

        val type = mapEntryType(capture.entryType)
        val channel = mapChannel(capture.channel)
        val fundingAccount = extractFundingAccount(capture.rawBody, capture.source, capture.channel)
        val occurredIso = runCatching {
            Instant.ofEpochMilli(capture.postedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis())
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toString()
        }.getOrElse { Instant.now().toString() }

        // Resolve classification priority: AI final judge (for non-transfer) > cache/template/rule fallback
        // AI auto-confirms entries cleanly without forcing manual review queues.
        val resolvedCategoryId: String
        val isAiFixedRule: Boolean
        val needsReview = false
        val usedPathKey: String

        if (type == EntryType.transfer) {
            resolvedCategoryId = "transfer"
            isAiFixedRule = false
            usedPathKey = "rule"
        } else if (aiFields != null && aiFields.categoryId != null) {
            resolvedCategoryId = aiFields.categoryId
            isAiFixedRule = ruleVerdict.matchedRuleKeyword != null && aiFields.categoryId != ruleVerdict.categoryId
            usedPathKey = if (isAiFixedRule) "ruleFixed" else "ai"
        } else {
            resolvedCategoryId = ruleVerdict.categoryId
            isAiFixedRule = false
            usedPathKey = when {
                usedTemplate -> "template"
                usedCache -> "cache"
                else -> "rule"
            }
        }

        val inferred = mutableSetOf<String>()
        val resolvedTitle = (aiFields?.title?.takeIf { it.isNotBlank() }?.also { inferred += "title" }
            ?: if (capture.itemName.isNotBlank()) "${sourceLabel(capture.source, capture.channel)} ${capture.itemName}" else capture.title)
            .ifBlank { "自动记账" }
        val resolvedMerchant = (aiFields?.merchant?.takeIf { !isGenericEntryLabel(it) }?.also { inferred += "merchant" }
            ?: capture.merchant.takeIf { !isGenericEntryLabel(it) }
            ?: capture.counterpartyName.takeIf { !isGenericEntryLabel(it) }
            ?: sourceLabel(capture.source, capture.channel))
        val resolvedCounterparty = aiFields?.counterpartyName?.takeIf { it.isNotBlank() }?.also { inferred += "counterpartyName" }
            ?: capture.counterpartyName
        if (aiFields?.categoryId != null) inferred += "categoryId"

        val tags = buildList {
            add(sourceLabel(capture.source, capture.channel))
            if (aiFields != null) add(AI_TAG) else if (ruleVerdict.matchedRuleKeyword != null) add(RULE_TAG)
            if (isAiFixedRule) add(AI_FIXED_RULE_TAG)
            if (needsReview) add(NEEDS_REVIEW_TAG)
            addAll(ruleVerdict.tags)
            aiFields?.tags?.take(3)?.forEach { t -> if (t.length <= 6) add(t) }
        }.distinct()

        if (mergeIdx >= 0) {
            val old = entries[mergeIdx]
            val overrides = old.manualOverrideFields.toSet()
            val oldSpecificMerchant = !isGenericEntryLabel(old.merchant)
            val newSpecificMerchant = !isGenericEntryLabel(resolvedMerchant)
            val enrichedItem = aiFields?.itemName?.takeIf { it.isNotBlank() }
                ?: capture.itemName.takeIf { it.isNotBlank() }
            val hasShoppingEnrichment = enrichedItem != null && !old.title.contains(enrichedItem)
            val keepOldDetails = oldSpecificMerchant &&
                !hasShoppingEnrichment &&
                (!newSpecificMerchant || capture.source == "bank")
            val incomingNote = aiFields?.note?.takeIf { it.isNotBlank() }.orEmpty()
            val merged = old.copy(
                title = when {
                    "title" in overrides -> old.title
                    hasShoppingEnrichment -> resolvedTitle.ifBlank { old.title }
                    keepOldDetails && old.title.isNotBlank() && !isGenericEntryLabel(old.title) -> old.title
                    else -> resolvedTitle.ifBlank { old.title }
                },
                merchant = when {
                    "merchant" in overrides -> old.merchant
                    keepOldDetails -> old.merchant
                    newSpecificMerchant -> resolvedMerchant
                    else -> resolvedMerchant.ifBlank { old.merchant }
                },
                counterpartyName = if ("counterpartyName" in overrides) old.counterpartyName else resolvedCounterparty.ifBlank { old.counterpartyName },
                categoryId = when {
                    "categoryId" in overrides -> old.categoryId
                    hasShoppingEnrichment && resolvedCategoryId != "daily" -> resolvedCategoryId
                    old.categoryId !in setOf("daily", "other", "transfer") && resolvedCategoryId in setOf("daily", "other") -> old.categoryId
                    capture.source == "bank" && old.categoryId != "daily" -> old.categoryId
                    else -> resolvedCategoryId
                },
                note = when {
                    incomingNote.isNotBlank() && (hasShoppingEnrichment || old.note.isBlank() || old.note.length < incomingNote.length) -> incomingNote
                    else -> old.note
                },
                fundingAccount = when {
                    old.fundingAccount.isBlank() -> fundingAccount
                    fundingAccount.isNotBlank() && !old.fundingAccount.contains("••") && fundingAccount.contains("••") -> fundingAccount
                    else -> old.fundingAccount
                },
                currency = if (old.currency == "CNY" && capture.currency != "CNY") capture.currency else old.currency,
                tags = (old.tags + tags).distinct(),
                inferredFields = old.inferredFields + inferred,
            )
            entries[mergeIdx] = merged
        } else {
            val newEntry = LedgerEntry(
                id = capture.id,
                title = resolvedTitle,
                merchant = resolvedMerchant,
                counterpartyName = resolvedCounterparty,
                note = aiFields?.note.orEmpty().ifBlank { capture.detailSummary },
                amount = capture.amount,
                currency = Currencies.of(capture.currency).code,
                type = type,
                categoryId = resolvedCategoryId,
                channel = channel,
                occurredAt = occurredIso,
                tags = tags,
                autoCaptured = true,
                sourceLabel = sourceLabel(capture.source, capture.channel),
                fundingAccount = fundingAccount,
                inferredFields = inferred,
                autoMergeKey = capture.mergeKey,
                autoProfileId = capture.profileId,
                autoPostedAtMillis = capture.postedAtMillis,
            )
            entries.add(0, newEntry)
        }

        // Update learning stats
        val pathStats = book.capturePathStats.toMutableMap()
        pathStats[usedPathKey] = (pathStats[usedPathKey] ?: 0) + 1

        val templates = book.captureTemplates.toMutableMap()
        val skel = captureSkeleton(capture)
        val prevTpl = templates[skel]
        templates[skel] = if (prevTpl == null) {
            CaptureTemplate(categoryId = resolvedCategoryId, hits = 1, misses = 0)
        } else {
            prevTpl.copy(hits = prevTpl.hits + 1)
        }

        val merchantCats = book.merchantCategories.toMutableMap()
        if (resolvedMerchant.isNotBlank() && !isGenericEntryLabel(resolvedMerchant) && !needsReview && type == EntryType.expense) {
            val canonicalKey = MerchantCanonicalizer.canonicalize(resolvedMerchant).ifBlank { resolvedMerchant }
            merchantCats[canonicalKey] = resolvedCategoryId
        }

        val linked = linkRefundBindings(entries)
        return book.copy(
            entries = linked,
            capturePathStats = pathStats,
            captureTemplates = templates,
            merchantCategories = merchantCats,
        )
    }

    private fun isGenericEntryLabel(value: String): Boolean {
        val v = value.trim()
        if (v.isBlank()) return true
        val lower = v.lowercase()
        return lower in setOf(
            "未识别商户", "未识别对象", "自动记账", "银行", "银行卡", "钱包", "微信", "微信支付",
            "支付宝", "其他应用", "wechat", "wechat pay", "tenpay", "wxp", "财付通", "財付通",
        )
    }

    private fun findMergeTargetIndex(
        entries: List<LedgerEntry>,
        capture: LedgerCapture,
        book: LedgerBook,
    ): Int {
        val windowMs = 10 * 60 * 1000L
        val candidates = entries.mapIndexedNotNull { idx, entry ->
            if (!entry.autoCaptured) return@mapIndexedNotNull null
            if (abs(entry.autoPostedAtMillis - capture.postedAtMillis) > windowMs) return@mapIndexedNotNull null
            val score = captureCorrelationScore(entry, capture)
            if (score >= 90) idx to score else null
        }
        return candidates.maxByOrNull { it.second }?.first ?: -1
    }

    fun linkRefundBindings(entries: List<LedgerEntry>): List<LedgerEntry> {
        val list = entries.toMutableList()
        val ninetyDaysMs = 90L * 24 * 3600 * 1000
        for (i in list.indices) {
            val refund = list[i]
            if (refund.type != EntryType.income || refund.linkedRefundEntryIds.isNotEmpty()) continue
            val looksLikeRefund = refund.title.contains("退款") || refund.note.contains("退款") || refund.tags.any { it.contains("退款") }
            if (!looksLikeRefund) continue
            val refundMs = refund.autoPostedAtMillis.takeIf { it > 0 } ?: continue
            val targetIdx = list.indexOfFirst { exp ->
                exp.type == EntryType.expense &&
                    exp.currency == refund.currency &&
                    abs(exp.amount - refund.amount) < 0.01 &&
                    (refundMs - (exp.autoPostedAtMillis.takeIf { it > 0 } ?: 0L)) in 0..ninetyDaysMs
            }
            if (targetIdx >= 0) {
                val target = list[targetIdx]
                list[i] = refund.copy(linkedRefundEntryIds = listOf(target.id))
                list[targetIdx] = target.copy(linkedRefundEntryIds = (target.linkedRefundEntryIds + refund.id).distinct())
            }
        }
        return list
    }

    fun learnFromUserCategoryEdit(book: LedgerBook, entry: LedgerEntry, newCategoryId: String): LedgerBook {
        val merchantCats = book.merchantCategories.toMutableMap()
        if (entry.merchant.isNotBlank() && !isGenericEntryLabel(entry.merchant)) {
            val canonicalKey = MerchantCanonicalizer.canonicalize(entry.merchant, entry.title).ifBlank { entry.merchant.trim() }
            merchantCats[canonicalKey] = newCategoryId
            if (canonicalKey != entry.merchant.trim()) {
                merchantCats[entry.merchant.trim()] = newCategoryId
            }
        }
        return book.copy(merchantCategories = merchantCats)
    }
}

class AutoCaptureBridge(private val context: Context) {
    fun isNotificationAccessEnabled(): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any { it.contains(context.packageName) }
    }

    fun openNotificationAccessSettings() {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
    }

    fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
    }

    fun fetchPending(): List<LedgerCapture> = AutoCaptureStore.peek(context)

    fun acknowledge(records: List<LedgerCapture>) {
        if (records.isEmpty()) return
        AutoCaptureStore.acknowledge(context, records.map { it.toMap() })
    }

    fun fetchRawNotifications(limit: Int = 100): List<RawNotification> = RawNotificationStore.peek(context, limit)

    fun clearRawNotifications() = RawNotificationStore.clear(context)

    fun markRawStatus(id: String, status: String, note: String = "") =
        RawNotificationStore.markStatus(context, id, status, note)

    fun listSources(): List<NotificationSourcePolicy.SeenSource> =
        NotificationSourcePolicy.seen(context)

    fun setSourceEnabled(packageName: String, enabled: Boolean): List<NotificationSourcePolicy.SeenSource> {
        NotificationSourcePolicy.setEnabled(context, packageName, enabled)
        return NotificationSourcePolicy.seen(context)
    }

    fun stats(): Map<String, Int> {
        val raw = RawNotificationStore.stats(context)
        return mapOf(
            "pendingCount" to AutoCaptureStore.pendingCount(context),
            "pendingDroppedTotal" to AutoCaptureStore.droppedTotal(context),
            "capturedTotal" to ((raw["capturedTotal"] as? Number)?.toInt() ?: 0),
            "parsedTotal" to ((raw["parsedTotal"] as? Number)?.toInt() ?: 0),
            "needsAmountCount" to ((raw["needsAmountCount"] as? Number)?.toInt() ?: 0),
            "unparsedCount" to ((raw["unparsedCount"] as? Number)?.toInt() ?: 0),
            "sourceCount" to NotificationSourcePolicy.seen(context).size,
        )
    }

    fun updateDrainService(pendingCount: Int) {
        if (pendingCount > 0) {
            CaptureDrainService.start(context, pendingCount)
        } else {
            CaptureDrainService.stop(context)
        }
    }
}
